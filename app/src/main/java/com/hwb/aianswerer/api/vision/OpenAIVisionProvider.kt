package com.hwb.aianswerer.api.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenAI 兼容格式的视觉模型 Provider
 *
 * 适用后端（只要符合 OpenAI Chat Completions 多模态格式）：
 *   - DeepSeek V4 (vision)
 *   - OpenAI GPT-4o / GPT-4.1-mini / GPT-5
 *   - 阿里百炼 DashScope (Qwen-VL-Max, OpenAI兼容模式)
 *   - 硅基流动 SiliconFlow
 *   - 智谱 GLM-4V
 *   - 任何自部署 vLLM / Ollama 兼容服务
 *
 * API 格式：
 *   POST {baseUrl}
 *   Body: {
 *     "model": "...",
 *     "messages": [{
 *       "role": "user",
 *       "content": [
 *         {"type": "text", "text": "..."},
 *         {"type": "image_url", "image_url": {"url": "data:image/jpeg;base64,..."}}
 *       ]
 *     }],
 *     "temperature": 0.0,
 *     "max_tokens": 1024,
 *     "response_format": {"type": "json_object"}
 *   }
 */
class OpenAIVisionProvider(
    private val config: OpenAIVisionConfig
) : VisionProvider {

    override val providerId: String = "openai_compat"
    override val displayName: String = "OpenAI 兼容"

    private val gson = JsonUtil.gson
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    override suspend fun analyze(bitmap: Bitmap): Result<VisionFilterResult> = analyzeImages(listOf(bitmap), false)

    override suspend fun analyzeMultiple(bitmaps: List<Bitmap>): Result<VisionFilterResult> = analyzeImages(bitmaps, true)

    private suspend fun analyzeImages(bitmaps: List<Bitmap>, multiPage: Boolean): Result<VisionFilterResult> =
        withContext(Dispatchers.IO) {
            val _start = System.currentTimeMillis()
            try {
                AppLog.enter("VLM", "analyze ${bitmaps.size} images multiPage=$multiPage")
                val imageParts = bitmaps.map { bitmap ->
                    val b64 = encodeBitmap(bitmap)
                    ContentPart(
                        type = "image_url",
                        imageUrl = ImageUrlObj(url = "data:image/jpeg;base64,$b64")
                    )
                }

                val userContent = mutableListOf<ContentPart>()
                userContent.add(ContentPart(type = "text", text = if (multiPage) buildMultiPagePrompt() else buildSystemPrompt()))
                userContent.addAll(imageParts)

                AppLog.d("VLM", "encoded ${bitmaps.size} images, total chars=${imageParts.joinToString { it.imageUrl?.url?.length?.toString() ?: "0" }}")

                val requestBody = OpenAIVisionRequest(
                    model = config.modelName,
                    messages = listOf(
                        OpenAIMessage(role = "user", content = userContent)
                    ),
                    temperature = config.temperature,
                    maxTokens = if (multiPage) 8192 else config.maxTokens,
                    responseFormat = if (config.useJsonMode) {
                        ResponseFormat(type = "json_object")
                    } else null
                )

                val httpRequest = Request.Builder()
                    .url(config.baseUrl)
                    .apply { if (config.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${config.apiKey}") }
                    .addHeader("Content-Type", "application/json")
                    .apply {
                        config.extraHeaders.forEach { (k, v) ->
                            addHeader(k, v)
                        }
                    }
                    .post(gson.toJson(requestBody).toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                AppLog.net("VLM", "request to ${config.baseUrl} model=${config.modelName} images=${bitmaps.size}")
                val response = withTimeout(WITH_TIMEOUT_MS) {
                    val call = client.newCall(httpRequest)
                    suspendCancellableCoroutine { cont ->
                        cont.invokeOnCancellation {
                            AppLog.w("VLM", "call cancelled by timeout")
                            call.cancel()
                        }
                        call.enqueue(object : okhttp3.Callback {
                            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                                AppLog.e("VLM", "onFailure: ${e.message}", e)
                                if (!cont.isCancelled) cont.resumeWithException(e)
                            }
                            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                                AppLog.net("VLM", "onResponse code=${response.code}")
                                if (!cont.isCancelled) cont.resume(response)
                                else response.close()
                            }
                        })
                    }
                }

                response.use { resp ->
                    if (!resp.isSuccessful) {
                        val errorBody = resp.body?.string() ?: ""
                        return@withContext Result.failure(
                            Exception("HTTP ${resp.code}: $errorBody")
                        )
                    }

                    val body = resp.body?.string() ?: ""
                    val chatResp = gson.fromJson(body, OpenAIVisionResponse::class.java)
                    val rawContent = chatResp.choices.firstOrNull()?.message?.contentRaw
                        ?: return@withContext Result.failure(Exception("空响应"))

                    val jsonStr = when (rawContent) {
                        is String -> rawContent
                        else -> gson.toJson(rawContent)
                    }

                    val parsed = parseResponse(jsonStr)
                    AppLog.d("VLM", "${parsed.questionCount}题")
                    // 调试：完整输出 VLM 提取的题目文本（单题/多图模式看 extractedText，多题分离看 questions）
                    AppLog.d("VLM", "[VLM-FULL] mode=$multiPage multiQuestion=${parsed.isMultiQuestion} extractedTextLen=${parsed.extractedText.length}")
                    if (parsed.extractedText.isNotBlank()) {
                        AppLog.d("VLM", "[VLM-FULL] extractedText: ${parsed.extractedText}")
                    }
                    if (parsed.questions.isNotEmpty()) {
                        parsed.questions.forEach { q ->
                            AppLog.d("VLM", "[VLM-FULL] question#${q.index} (${q.text.length}): ${q.text}")
                        }
                    }
                    AppLog.leave("VLM", "analyze", _start)
                    Result.success(parsed.copy(rawResponse = body))
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                // 超时不应取消整个分析协程：转为失败结果，让调用方降级（如 OCR）
                AppLog.e("VLM", "analyze timeout after ${WITH_TIMEOUT_MS}ms, degrading to caller fallback", e)
                Result.failure(Exception("VLM timeout after ${WITH_TIMEOUT_MS}ms"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("VLM", "analyze failed", e)
                Result.failure(e)
            }
        }
    override fun validateConfig(): ConfigValidationResult {
        val errors = mutableListOf<String>()
        if (config.baseUrl.isBlank()) errors.add("API 地址不能为空")
        if (!config.allowEmptyKey && config.apiKey.isBlank()) errors.add("API Key 不能为空")
        if (config.modelName.isBlank()) errors.add("模型名称不能为空")
        return ConfigValidationResult(errors.isEmpty(), errors)
    }

    override fun getConfigDescriptor(): ProviderConfigDescriptor {
        return ProviderConfigDescriptor(
            fields = listOf(
                ConfigField.TextField("baseUrl", "API 地址", "https://api.deepseek.com/v1/chat/completions"),
                ConfigField.TextField("apiKey", "API Key", isPassword = true),
                ConfigField.TextField("modelName", "模型名称", "deepseek-chat"),
                ConfigField.TextField("temperature", "Temperature", "0.0"),
                ConfigField.TextField("maxTokens", "Max Tokens", "1024"),
                ConfigField.SwitchField("useJsonMode", "JSON 模式", "要求模型返回 JSON 格式", true),
            )
        )
    }

    /**
     * 测试API连接
     * 发送一个简单的请求验证配置是否正确
     */
    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 验证配置
            val validation = validateConfig()
            if (!validation.isValid) {
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_incomplete))
                )
            }

            // 构建最简单的测试请求（使用数组格式，兼容视觉API）
            val messages = listOf(
                OpenAIMessage(role = "user", content = listOf(ContentPart(type = "text", text = "hello")))
            )

            val request = OpenAIVisionRequest(
                model = config.modelName,
                messages = messages,
                temperature = 0.0,
                maxTokens = 10
            )

            val httpRequest = Request.Builder()
                .url(config.baseUrl)
                .apply { if (config.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${config.apiKey}") }
                .addHeader("Content-Type", "application/json")
                .post(gson.toJson(request).toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            // 发送请求
            val response = client.newCall(httpRequest).execute()

            response.use { resp ->
                // 检查响应状态
                if (!resp.isSuccessful) {
                    val errorMessage = when (resp.code) {
                        401 -> R.string.error_api_key_invalid
                        403 -> R.string.error_api_forbidden
                        404 -> R.string.error_api_not_found
                        429 -> R.string.error_api_rate_limited
                        500, 502, 503 -> R.string.error_api_server_error
                        else -> null
                    }?.let { MyApplication.getString(it) }
                        ?: MyApplication.getString(
                            R.string.error_http_status_generic,
                            resp.code,
                            resp.message
                        )
                    return@withContext Result.failure(Exception(errorMessage))
                }

                // 验证响应体存在
                val responseBody = resp.body?.string()
                if (responseBody.isNullOrBlank()) {
                    return@withContext Result.failure(
                        Exception(MyApplication.getString(R.string.error_api_empty_response))
                    )
                }

                // 尝试解析响应以验证格式正确
                try {
                    val chatResp = gson.fromJson(responseBody, OpenAIVisionResponse::class.java)
                    if (chatResp.choices.isEmpty()) {
                        return@withContext Result.failure(
                            Exception(MyApplication.getString(R.string.error_api_response_invalid))
                        )
                    }
                } catch (e: JsonSyntaxException) {
                    return@withContext Result.failure(
                        Exception(MyApplication.getString(R.string.error_api_response_error))
                    )
                }

                // 测试成功
                Result.success(MyApplication.getString(R.string.toast_connection_success))
            }

        } catch (e: java.net.UnknownHostException) {
            Result.failure(Exception(MyApplication.getString(R.string.error_api_unknown_host)))
        } catch (e: java.net.SocketTimeoutException) {
            Result.failure(Exception(MyApplication.getString(R.string.error_api_timeout)))
        } catch (e: javax.net.ssl.SSLException) {
            Result.failure(Exception(MyApplication.getString(R.string.error_api_ssl)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val unknownError = MyApplication.getString(R.string.error_unknown)
            Result.failure(
                Exception(
                    MyApplication.getString(
                        R.string.error_connection_test_failed,
                        e.message ?: unknownError
                    )
                )
            )
        }
    }

    // ==================== 私有方法 ====================

    private fun encodeBitmap(bitmap: Bitmap): String {
        val maxSize = config.maxImageWidth  // 最大尺寸限制（宽高都不超过此值）
        var scaled = bitmap

        // 如果宽或高超过最大尺寸，等比缩放
        if (bitmap.width > maxSize || bitmap.height > maxSize) {
            val ratio = minOf(
                maxSize.toFloat() / bitmap.width,
                maxSize.toFloat() / bitmap.height
            )
            val newWidth = (bitmap.width * ratio).toInt()
            val newHeight = (bitmap.height * ratio).toInt()
            scaled = Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
        }

        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, config.imageQuality, baos)

        if (scaled !== bitmap) scaled.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun buildSystemPrompt(): String {
        val custom = com.hwb.aianswerer.config.AppConfig.getCustomVLMPrompt()
        if (custom.isNotBlank()) return custom
        return com.hwb.aianswerer.Constants.getPromptResources().getString(R.string.system_prompt_vlm_single)
    }

    /**
     * 多图模式专用 prompt — 告知模型这是长文分页截图，需合并阅读
     */
    private fun buildMultiPagePrompt(): String {
        val custom = com.hwb.aianswerer.config.AppConfig.getCustomVLMPrompt()
        if (custom.isNotBlank()) return custom
        return com.hwb.aianswerer.Constants.getPromptResources().getString(R.string.system_prompt_vlm_multi)
    }

    private fun parseResponse(jsonStr: String): VisionFilterResult {
        return try {
            gson.fromJson(jsonStr, VisionFilterResult::class.java)
        } catch (e: Exception) {
            // 降级：尝试从非标准JSON中提取
            AppLog.w("VLM", "JSON解析失败，使用降级策略: ${e.message}")
            // 使用简单的方式提取JSON：找到第一个{和最后一个}
            val startIndex = jsonStr.indexOf('{')
            val endIndex = jsonStr.lastIndexOf('}')
            if (startIndex >= 0 && endIndex > startIndex) {
                try {
                    val extracted = jsonStr.substring(startIndex, endIndex + 1)
                    gson.fromJson(extracted, VisionFilterResult::class.java)
                } catch (e2: Exception) {
                    AppLog.w("VLM", "JSON二次解析失败: ${e2.message}")
                    // 解析失败时返回hasQuestions=false，避免垃圾数据被当作有效答题处理
                    VisionFilterResult(
                        hasQuestions = false,
                        questionCount = 0,
                        searchKeywords = ""
                    )
                }
            } else {
                // 无法提取JSON时返回hasQuestions=false
                VisionFilterResult(
                    hasQuestions = false,
                    questionCount = 0,
                    searchKeywords = ""
                )
            }
        }
    }

    companion object {
        // VLM 图片分析为慢请求，超时保持较长（120s），避免误杀正常慢响应；
        // 排队问题由 vlmSemaphore 固定小并发解决，而非缩短超时
        const val READ_TIMEOUT_SEC = 120L
        const val CALL_TIMEOUT_SEC = 130L
        const val WITH_TIMEOUT_MS = 120_000L
        const val CONNECT_TIMEOUT_SEC = 15L
        const val WRITE_TIMEOUT_SEC = 15L
        // M-TOOL: 测试超时与生产单请求超时（READ_TIMEOUT_SEC=120s）对齐，
        //     避免真实尺寸测试图在并发排队时被 30s 短超时误判为限流（假阳性）
        const val TEST_TIMEOUT_SEC = 120L

        @Volatile
        private var instance: OpenAIVisionProvider? = null

        @Volatile
        private var currentConfig: OpenAIVisionConfig? = null

        private val testClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dispatcher(okhttp3.Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 50
                })
                .connectTimeout(CONNECT_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(TEST_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

        /**
         * 获取单例实例，当config变化时自动重建实例
         */
        fun getInstance(config: OpenAIVisionConfig): OpenAIVisionProvider {
            // 检查是否需要重建实例：首次创建或配置变化
            val existing = instance
            if (existing != null && currentConfig == config) {
                return existing
            }
            return synchronized(this) {
                // 双重检查：再次比较配置
                val existingInSync = instance
                if (existingInSync != null && currentConfig == config) {
                    existingInSync
                } else {
                    OpenAIVisionProvider(config).also {
                        instance = it
                        currentConfig = config
                    }
                }
            }
        }

        fun clearInstance() {
            instance = null
            currentConfig = null
        }

        /**
         * 测试视觉模型API并发性能，返回响应时间（毫秒）
         * 使用当前AppConfig中的配置进行测试
         */
        suspend fun testConcurrency(): Result<Long> {
            val config = OpenAIVisionConfig.fromAppConfig()
                ?: return Result.failure(IllegalStateException("未配置可用的视觉模型"))
            return testConcurrency(config)
        }

        /**
         * 生成接近真实录制场景的测试图：720x1280、白色背景 + 题目样式文字。
         * 并发测试必须用真实尺寸的截图负载，100x100 纯色小图会被服务商秒回，
         * 掩盖真实截图（1080x2400）的视觉推理耗时与服务端排队问题。
         */
        private fun buildRealisticTestBitmap(): Bitmap {
            val width = 720
            val height = 1280
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = Color.BLACK
                textSize = 42f
                typeface = android.graphics.Typeface.DEFAULT
            }
            val lines = listOf(
                "1. 以下哪个选项是正确的？",
                "A. 选项一",
                "B. 选项二",
                "C. 选项三",
                "D. 选项四",
                "2. 下列说法错误的是？",
                "A. 甲",
                "B. 乙",
                "C. 丙",
                "D. 丁"
            )
            var y = 120f
            lines.forEach { line ->
                canvas.drawText(line, 60f, y, paint)
                y += 100f
            }
            return bitmap
        }

        /**
         * 测试视觉模型API并发性能，返回响应时间（毫秒）
         * 并发发送 N 个图片分析请求，验证服务商真实并发能力；
         * 限流/排队/超时会在测试中直接暴露，避免录制时才发现
         */
        suspend fun testConcurrency(
            config: OpenAIVisionConfig,
            concurrency: Int = 3,
            allowEmptyKey: Boolean = false
        ): Result<Long> {
            AppLog.d("VLM", "开始测试并发性能, baseUrl: ${config.baseUrl}, model: ${config.modelName}, concurrency=$concurrency")
            return withContext(Dispatchers.IO) {
                try {
                    if (!allowEmptyKey && !config.allowEmptyKey && config.apiKey.isBlank()) {
                        AppLog.e("VLM", "API Key 未配置")
                        return@withContext Result.failure(Exception("视觉模型 API Key 未配置"))
                    }
                    if (config.baseUrl.isBlank() || config.modelName.isBlank()) {
                        return@withContext Result.failure(Exception("视觉模型地址或模型 ID 未配置"))
                    }

                    val startTime = System.currentTimeMillis()
                    val n = concurrency.coerceIn(1, 50)

                    // 生成接近真实录制场景的测试图（720x1280、含题目样式文字），
                    // 使并发测试结果能反映真实截图负载，而非 100x100 纯色小图（小图秒回会掩盖服务端排队）
                    val testBitmap = buildRealisticTestBitmap()
                    val baos = java.io.ByteArrayOutputStream()
                    testBitmap.compress(Bitmap.CompressFormat.JPEG, 75, baos)
                    testBitmap.recycle()
                    val base64 = android.util.Base64.encodeToString(
                        baos.toByteArray(),
                        android.util.Base64.NO_WRAP
                    )
                    val imageContent = ContentPart(
                        type = "image_url",
                        imageUrl = ImageUrlObj(url = "data:image/jpeg;base64,$base64")
                    )

                    // 并发发出 N 个图片分析请求
                    val results = (1..n).map {
                        async {
                            try {
                                val message = OpenAIMessage(
                                    role = "user",
                                    content = listOf(imageContent, ContentPart(type = "text", text = "test"))
                                )
                                val request = OpenAIVisionRequest(
                                    model = config.modelName,
                                    messages = listOf(message),
                                    temperature = config.temperature,
                                    maxTokens = 256
                                )
                                val requestBody = JsonUtil.gson.toJson(request)
                                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                                val requestBuilder = okhttp3.Request.Builder()
                                    .url(config.baseUrl)
                                    .addHeader("Content-Type", "application/json")
                                    .post(requestBody)
                                if (config.apiKey.isNotBlank()) {
                                    requestBuilder.addHeader("Authorization", "Bearer ${config.apiKey}")
                                }
                                config.extraHeaders.forEach { (key, value) -> requestBuilder.addHeader(key, value) }
                                withTimeout(TEST_TIMEOUT_SEC * 1000) {
                                    testClient.newCall(requestBuilder.build()).execute().use { it.code }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                -1
                            }
                        }
                    }.awaitAll()

                    val ok = results.count { it == 200 }
                    val elapsed = System.currentTimeMillis() - startTime
                    AppLog.i("VLM", "testConcurrency: $ok/$n ok, elapsed=${elapsed}ms")
                    return@withContext if (ok == n) {
                        Result.success(elapsed)
                    } else {
                        Result.failure(
                            Exception("并发测试 $ok/$n 成功（并发 $n）——请降低最大并发数，否则录制/答题时可能排队超时")
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e("VLM", "并发测试异常", e)
                    Result.failure(e)
                }
            }
        }
    }
}

// ==================== 配置类 ====================

data class OpenAIVisionConfig(
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val temperature: Double = 0.0,
    val maxTokens: Int = 4096,  // 多题模式需要更多token
    val useJsonMode: Boolean = true,
    val maxImageWidth: Int = 1024,
    val imageQuality: Int = 75,
    val extraHeaders: Map<String, String> = emptyMap(),
    val allowEmptyKey: Boolean = false
) {
    companion object {
        /**
         * 从AppConfig创建配置实例
         */
        fun fromAppConfig(): OpenAIVisionConfig? {
            val route = com.hwb.aianswerer.config.AppConfig.resolveVlmRoute() ?: return null
            return OpenAIVisionConfig(
                baseUrl = route.apiUrl,
                apiKey = route.apiKey,
                modelName = route.modelId,
                temperature = route.modelConfig?.temperature ?: com.hwb.aianswerer.config.AppConfig.getVisionTemperature(),
                maxTokens = route.modelConfig?.maxTokens ?: com.hwb.aianswerer.config.AppConfig.getVisionMaxTokens(),
                useJsonMode = com.hwb.aianswerer.config.AppConfig.getVisionJsonMode(),
                allowEmptyKey = route.providerType.equals("ollama", ignoreCase = true)
            )
        }
    }
}

// ==================== OpenAI 格式序列化模型 ====================

data class OpenAIVisionRequest(
    @SerializedName("model") val model: String,
    @SerializedName("messages") val messages: List<OpenAIMessage>,
    @SerializedName("temperature") val temperature: Double = 0.0,
    @SerializedName("max_tokens") val maxTokens: Int = 1024,
    @SerializedName("response_format") val responseFormat: ResponseFormat? = null
)

data class OpenAIMessage(
    @SerializedName("role") val role: String,
    @SerializedName("content") val content: Any  // String 或 List<ContentPart>
)

data class ContentPart(
    @SerializedName("type") val type: String,
    @SerializedName("text") val text: String? = null,
    @SerializedName("image_url") val imageUrl: ImageUrlObj? = null
)

data class ImageUrlObj(
    @SerializedName("url") val url: String
)

data class ResponseFormat(
    @SerializedName("type") val type: String
)

data class OpenAIVisionResponse(
    @SerializedName("choices") val choices: List<Choice>
) {
    data class Choice(
        @SerializedName("message") val message: ResponseMessage
    )
    data class ResponseMessage(
        @SerializedName("content") val contentRaw: Any?  // String or Any
    )
}
