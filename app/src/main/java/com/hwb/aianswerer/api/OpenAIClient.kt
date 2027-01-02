package com.hwb.aianswerer.api

import android.graphics.Bitmap
import android.util.Base64
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.api.search.WebSearchToolExecutor
import com.hwb.aianswerer.api.vision.ContentPart
import com.hwb.aianswerer.api.vision.ImageUrlObj
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpToolExposure
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.ChatMessage
import com.hwb.aianswerer.models.ChatRequest
import com.hwb.aianswerer.models.ChatResponse
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.models.ResponseFormat
import com.hwb.aianswerer.models.ToolCall
import com.hwb.aianswerer.models.ToolSpec
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OpenAI 兼容 API 客户端。
 *
 * 每次 API 调用都从 AppConfig 一次读取完整的模型路由，
 * 确保用户在设置中修改后下次调用立即生效，无需重启 Service。
 * 流式 SSE 解析、多轮 Tool Calling 循环与诊断测速分别拆至
 * [OpenAIStreamParser]、[OpenAIToolLoop] 与 [OpenAIDiagnostics]。
 */
class OpenAIClient {

    private val answerExtractor = JsonAnswerExtractor(gson)

    private val client: OkHttpClient by lazy {
        buildHttpClient(callTimeoutMs = TimeUnit.SECONDS.toMillis(CALL_TIMEOUT_SEC), readTimeoutMs = TimeUnit.SECONDS.toMillis(READ_TIMEOUT_SEC))
    }

    /**
     * 长读超时客户端 — 专供 dedupeText（长文合并去重）与同模型 VLM 直答，
     * 避免共享 client 的 60s readTimeout 在长流式生成阶段提前超时。
     */
    private val longReadClient: OkHttpClient by lazy {
        buildHttpClient(callTimeoutMs = DEDUPE_TIMEOUT_MS, readTimeoutMs = DEDUPE_TIMEOUT_MS)
    }

    /**
     * ASR requests share the standard API connection pool with tighter timeouts than LLM streaming,
     * while keeping redirects disabled for requests that carry provider credentials.
     */
    internal fun createAsrHttpClient(): OkHttpClient = client.newBuilder()
        .connectTimeout(ASR_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(ASR_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .writeTimeout(ASR_WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
        .callTimeout(ASR_CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun buildHttpClient(callTimeoutMs: Long, readTimeoutMs: Long): OkHttpClient =
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .apply {
                if (com.hwb.aianswerer.BuildConfig.DEBUG) {
                    addInterceptor(HttpLoggingInterceptor().apply {
                        // 使用 HEADERS 级别，避免泄露请求体中的敏感信息
                        level = HttpLoggingInterceptor.Level.HEADERS
                        redactHeader("Authorization")
                    })
                }
            }
            .build()

    /**
     * 分析题目并获取答案（实时读取 AppConfig 配置，支持流式 SSE + Function Calling 联网搜索）。
     */
    suspend fun analyzeQuestion(
        recognizedText: String,
        questionTypes: Set<String> = emptySet(),
        searchContext: String = "",
        systemPrompt: String? = null
    ): Result<List<AIAnswer>> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "analyzeQuestion textLen=${recognizedText.length}")
        try {
            val route = AppConfig.resolveLlmRoute()
            if (route == null) {
                AppLog.e("API", "config invalid")
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_invalid))
                )
            }

            val baseSystemPrompt = if (systemPrompt != null) {
                if (searchContext.isNotBlank()) {
                    buildString {
                        append(systemPrompt)
                        append("\n\n")
                        append(Constants.getPromptResources().getString(R.string.system_prompt_search_header))
                        append('\n')
                        append(searchContext)
                    }
                } else {
                    systemPrompt
                }
            } else {
                Constants.buildSystemPrompt(questionTypes, searchContext)
            }
            val baseUserMessage = Constants.getPromptResources().getString(
                R.string.system_prompt_user_message,
                recognizedText
            )
            val toolSetup = resolveToolSetup(baseSystemPrompt, "analyzeQuestion", messageCount = 2, supportsTools = route.supportsTools)
            val initialMessages = mutableListOf(
                ChatMessage(role = "system", content = toolSetup.systemPrompt),
                ChatMessage(role = "user", content = baseUserMessage)
            )
            val initialTools = toolSetup.tools

            val answerContent = OpenAIToolLoop.runStreamingToolLoop(
                initialMessages = initialMessages,
                initialTools = initialTools,
                maxToolRounds = MAX_TOOL_ROUNDS,
                timeoutMs = WITH_TIMEOUT_MS,
                httpClient = client,
                apiUrl = route.apiUrl,
                apiKey = route.apiKey,
                fallbackQuery = recognizedText,
                logPrefix = "analyzeQuestion",
                webSearchActive = toolSetup.webSearchActive,
                mcpToolsByFunctionName = toolSetup.mcpToolsByFunctionName,
                buildDirectAnswerMessages = { collectedContext ->
                    val forcePrompt = baseSystemPrompt + "\n\n" +
                        MyApplication.getString(R.string.system_prompt_force_direct_answer)
                    val userContent = baseUserMessage + if (collectedContext.isNotEmpty()) {
                        "\n\n【已获取的外部工具与搜索结果（仅供参考，可能不足以作答）】\n$collectedContext"
                    } else ""
                    mutableListOf(
                        ChatMessage(role = "system", content = forcePrompt),
                        ChatMessage(role = "user", content = userContent)
                    )
                },
                buildAssistantToolMessage = { content, toolCalls ->
                    ChatMessage(role = "assistant", content = content, toolCalls = toolCalls)
                },
                buildToolResultMessage = { content, toolCallId ->
                    ChatMessage(role = "tool", content = content, toolCallId = toolCallId)
                },
                buildRequestPayload = { messages, tools ->
                    val params = OpenAIToolLoop.resolveModelParams(route.modelConfig, defaultMaxTokens = 16384)
                    ChatRequest(
                        model = route.modelId,
                        messages = messages,
                        temperature = params.temperature,
                        maxTokens = params.maxTokens,
                        reasoningEffort = params.reasoningEffort,
                        stream = true,
                        tools = tools,
                        toolChoice = if (tools != null) "auto" else null,
                        responseFormat = if (tools == null) ResponseFormat(type = "json_object") else null
                    )
                }
            )

            val sanitizedAnswer = sanitizeToolCallText(answerContent)
            AppLog.d("API", "AI原始响应长度: ${sanitizedAnswer.length}")
            AppLog.d("API", "AI原始完整响应: $sanitizedAnswer")
            val result: Result<List<AIAnswer>> = if (containsToolCallMarkers(answerContent) && sanitizedAnswer.isBlank()) {
                AppLog.w("API", "sanitized tool-call pseudo text is blank, treating as empty answer")
                Result.success(emptyList())
            } else {
                val parsed = answerExtractor.parseJsonAnswers(sanitizedAnswer).toMutableList()
                if (parsed.size == 1) {
                    val ans = parsed[0]
                    if (ans.question == MyApplication.getString(R.string.error_parse_question_failed) &&
                        ans.answer.isNotBlank()
                    ) {
                        parsed[0] = ans.copy(question = recognizedText)
                    }
                }
                Result.success(parsed)
            }

            AppLog.leave("API", "analyzeQuestion", start)
            result
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            AppLog.e("API", "analyzeQuestion timeout after ${WITH_TIMEOUT_MS}ms")
            Result.failure(IOException(MyApplication.getString(R.string.error_llm_timeout)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val msg = e.message ?: ""
            AppLog.e("API", "analyzeQuestion IOException: $msg")
            Result.failure(IOException(OpenAIStreamParser.mapStreamIoErrorMessage(msg)))
        } catch (e: Exception) {
            AppLog.e("API", "analyzeQuestion unexpected: ${e.message}", e)
            Result.failure(Exception(MyApplication.getString(R.string.error_llm_unknown, e.message ?: "未知错误")))
        }
    }

    /**
     * 同模型 VLM 单次多模态直答：一次往返完成识图 + 联网搜索（可选）+ 作答。
     */
    suspend fun analyzeImageQuestion(
        bitmap: Bitmap,
        questionTypes: Set<String> = emptySet(),
        systemPrompt: String? = null
    ): Result<List<AIAnswer>> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "analyzeImageQuestion ${bitmap.width}x${bitmap.height}")
        try {
            val llmRoute = AppConfig.resolveLlmRoute()
            val route = if (AppConfig.isVisionRequested()) AppConfig.resolveVlmRoute() else null
            if (llmRoute == null || route == null || !llmRoute.hasSameTarget(route)) {
                AppLog.e("API", "analyzeImageQuestion config invalid")
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_invalid))
                )
            }

            val base64Image = encodeBitmapToJpegBase64(bitmap)
            val imagePart = ContentPart(
                type = "image_url",
                imageUrl = ImageUrlObj(url = "data:image/jpeg;base64,$base64Image")
            )
            val baseSystemPrompt = systemPrompt ?: Constants.buildSystemPrompt(questionTypes, "")
            val userInstruction = Constants.getPromptResources().getString(
                R.string.system_prompt_vision_direct_user_message
            )
            val toolSetup = resolveToolSetup(baseSystemPrompt, "analyzeImageQuestion", messageCount = 2, supportsTools = route.supportsTools)

            val initialMessages = mutableListOf(
                MultimodalChatMessage(role = "system", content = toolSetup.systemPrompt),
                MultimodalChatMessage(
                    role = "user",
                    content = listOf(ContentPart(type = "text", text = userInstruction), imagePart)
                )
            )
            val initialTools = toolSetup.tools
            val useJsonMode = try { AppConfig.getVisionJsonMode() } catch (_: Exception) { true }

            val answerContent = OpenAIToolLoop.runStreamingToolLoop(
                initialMessages = initialMessages,
                initialTools = initialTools,
                maxToolRounds = MAX_TOOL_ROUNDS,
                timeoutMs = VLM_DIRECT_TIMEOUT_MS,
                httpClient = longReadClient,
                apiUrl = route.apiUrl,
                apiKey = route.apiKey,
                fallbackQuery = null,
                logPrefix = "analyzeImageQuestion",
                webSearchActive = toolSetup.webSearchActive,
                mcpToolsByFunctionName = toolSetup.mcpToolsByFunctionName,
                buildDirectAnswerMessages = { collectedContext ->
                    val forcePrompt = baseSystemPrompt + "\n\n" +
                        MyApplication.getString(R.string.system_prompt_force_direct_answer)
                    val userText = userInstruction + if (collectedContext.isNotEmpty()) {
                        "\n\n【已获取的外部工具与搜索结果（仅供参考，可能不足以作答）】\n$collectedContext"
                    } else ""
                    mutableListOf(
                        MultimodalChatMessage(role = "system", content = forcePrompt),
                        MultimodalChatMessage(
                            role = "user",
                            content = listOf(ContentPart(type = "text", text = userText), imagePart)
                        )
                    )
                },
                buildAssistantToolMessage = { content, toolCalls ->
                    MultimodalChatMessage(role = "assistant", content = content, toolCalls = toolCalls)
                },
                buildToolResultMessage = { content, toolCallId ->
                    MultimodalChatMessage(role = "tool", content = content, toolCallId = toolCallId)
                },
                buildRequestPayload = { messages, tools ->
                    val params = OpenAIToolLoop.resolveModelParams(route.modelConfig, defaultMaxTokens = 16384)
                    MultimodalChatRequest(
                        model = route.modelId,
                        messages = messages,
                        temperature = params.temperature,
                        maxTokens = params.maxTokens,
                        reasoningEffort = params.reasoningEffort,
                        stream = true,
                        tools = tools,
                        toolChoice = if (tools != null) "auto" else null,
                        responseFormat = if (tools == null && useJsonMode) ResponseFormat(type = "json_object") else null
                    )
                }
            )

            val sanitizedAnswer = sanitizeToolCallText(answerContent)
            AppLog.d("API", "analyzeImageQuestion 原始响应长度: ${sanitizedAnswer.length}")
            val result: Result<List<AIAnswer>> = if (containsToolCallMarkers(answerContent) && sanitizedAnswer.isBlank()) {
                Result.success(emptyList())
            } else {
                val parsed = answerExtractor.parseJsonAnswers(sanitizedAnswer)
                val parseErrPlaceholder = MyApplication.getString(R.string.error_parse_question_failed)
                if (parsed.size == 1 &&
                    parsed[0].question == parseErrPlaceholder &&
                    parsed[0].answer == parseErrPlaceholder
                ) {
                    AppLog.w("API", "analyzeImageQuestion 返回非结构化占位结果，按失败返回以触发 OCR 降级")
                    Result.failure(IOException(parseErrPlaceholder))
                } else {
                    Result.success(parsed)
                }
            }

            AppLog.leave("API", "analyzeImageQuestion", start)
            result
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            AppLog.e("API", "analyzeImageQuestion timeout after ${VLM_DIRECT_TIMEOUT_MS}ms")
            Result.failure(IOException(MyApplication.getString(R.string.error_llm_timeout)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val msg = e.message ?: ""
            AppLog.e("API", "analyzeImageQuestion IOException: $msg")
            Result.failure(IOException(OpenAIStreamParser.mapStreamIoErrorMessage(msg)))
        } catch (e: Exception) {
            AppLog.e("API", "analyzeImageQuestion unexpected: ${e.message}", e)
            Result.failure(Exception(MyApplication.getString(R.string.error_llm_unknown, e.message ?: "未知错误")))
        }
    }

    private data class ActiveToolSetup(
        val systemPrompt: String,
        val tools: List<ToolSpec>?,
        val webSearchActive: Boolean = false,
        val mcpToolsByFunctionName: Map<String, McpToolExposure.ExposedMcpTool> = emptyMap()
    )

    /**
     * 解析当前工具模式与 [McpToolPolicy] 策略，并一次性生成请求级 MCP 工具映射快照：
     * - 联网搜索未激活且没有已启用的 MCP 工具时，原样返回基础提示词且 `tools = null`
     * - 联网搜索已激活时附加 web_search；存在已启用 MCP 工具时附加 mcp__* 工具定义
     * - [McpToolPolicy.UNCERTAIN] 时根据是否挂载联网搜索注入匹配的系统提示词约束
     */
    private fun resolveToolSetup(
        baseSystemPrompt: String,
        logPrefix: String,
        messageCount: Int,
        supportsTools: Boolean
    ): ActiveToolSetup {
        val webSearchActive = WebSearchToolExecutor.isToolModeActive(supportsTools)
        val toolPolicy = runCatching { McpServerStorage.getToolPolicy() }.getOrDefault(McpToolPolicy.AUTO)
        val policyNote = if (toolPolicy == McpToolPolicy.UNCERTAIN) {
            runCatching { Constants.buildWebSearchToolPolicyNote(toolPolicy) }.getOrDefault("")
        } else {
            ""
        }
        val mcpSnapshot = if (supportsTools && McpRegistry.isClientReady()) {
            runCatching { McpToolExposure.buildSnapshot(policyNote) }
                .onFailure { AppLog.w("TOOL", "$logPrefix: failed to build MCP tool snapshot: ${it.message}") }
                .getOrNull()
        } else {
            null
        }
        val mcpSpecs = mcpSnapshot?.toolSpecs.orEmpty()
        val mcpToolMap = mcpSnapshot?.toolMap.orEmpty()
        if (!webSearchActive && mcpSpecs.isEmpty()) {
            AppLog.d("TOOL", "$logPrefix: tool mode inactive, answering without tools")
            return ActiveToolSetup(systemPrompt = baseSystemPrompt, tools = null)
        }
        val effectiveTools = mutableListOf<ToolSpec>()
        if (webSearchActive) {
            val baseSpec = Constants.buildWebSearchToolSpec()
            val effectiveSpec = if (policyNote.isNotBlank()) {
                baseSpec.copy(
                    function = baseSpec.function.copy(
                        description = "${baseSpec.function.description} $policyNote"
                    )
                )
            } else {
                baseSpec
            }
            effectiveTools.add(effectiveSpec)
        }
        effectiveTools.addAll(mcpSpecs)
        val effectiveSystemPrompt = if (toolPolicy == McpToolPolicy.UNCERTAIN) {
            val instruction = runCatching {
                if (webSearchActive) {
                    Constants.buildToolPolicyInstruction(toolPolicy)
                } else {
                    Constants.buildMcpOnlyToolPolicyInstruction(toolPolicy)
                }
            }.getOrDefault("")
            if (instruction.isNotBlank()) "$baseSystemPrompt\n\n$instruction" else baseSystemPrompt
        } else {
            baseSystemPrompt
        }
        AppLog.d(
            "TOOL",
            "$logPrefix: tool mode active (policy=${toolPolicy.wireValue}, webSearch=$webSearchActive, mcpTools=${mcpSpecs.size}), " +
                "attaching tools=${effectiveTools.joinToString { it.function.name }} with messages=$messageCount"
        )
        return ActiveToolSetup(
            systemPrompt = effectiveSystemPrompt,
            tools = effectiveTools,
            webSearchActive = webSearchActive,
            mcpToolsByFunctionName = mcpToolMap
        )
    }

    private fun encodeBitmapToJpegBase64(bitmap: Bitmap, maxSize: Int = 1024, quality: Int = 75): String {
        var scaled = bitmap
        if (bitmap.width > maxSize || bitmap.height > maxSize) {
            val ratio = minOf(maxSize.toFloat() / bitmap.width, maxSize.toFloat() / bitmap.height)
            val newW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
            val newH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
            scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (scaled !== bitmap) scaled.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private data class MultimodalChatRequest(
        @SerializedName("model") val model: String,
        @SerializedName("messages") val messages: List<MultimodalChatMessage>,
        @SerializedName("temperature") val temperature: Double = 0.7,
        @SerializedName("max_tokens") val maxTokens: Int? = null,
        @SerializedName("response_format") val responseFormat: ResponseFormat? = null,
        @SerializedName("reasoning_effort") val reasoningEffort: String? = null,
        @SerializedName("stream") val stream: Boolean? = null,
        @SerializedName("tools") val tools: List<ToolSpec>? = null,
        @SerializedName("tool_choice") val toolChoice: String? = null
    )

    private data class MultimodalChatMessage(
        @SerializedName("role") val role: String,
        @SerializedName("content") val content: Any? = null,
        @SerializedName("tool_calls") val toolCalls: List<ToolCall>? = null,
        @SerializedName("tool_call_id") val toolCallId: String? = null
    )

    /**
     * 轻量级调用：判断 OCR 文本中包含多少道题目；失败时返回 -1。
     */
    suspend fun countQuestions(ocrText: String): Int = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "countQuestions")
        try {
            val route = AppConfig.resolveLlmRoute() ?: return@withContext -1

            val request = ChatRequest(
                model = route.modelId,
                messages = listOf(
                    ChatMessage(
                        role = "user",
                        content = Constants.getPromptResources().getString(R.string.system_prompt_count_questions, ocrText)
                    )
                ),
                temperature = 0.0,
                maxTokens = 64
            )
            val body = gson.toJson(request).toRequestBody("application/json; charset=utf-8".toMediaType())
            val httpRequest = Request.Builder()
                .url(route.apiUrl)
                .apply { if (route.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${route.apiKey}") }
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            client.newCall(httpRequest).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext -1
                val responseBody = resp.body?.string() ?: return@withContext -1
                val chatResponse = gson.fromJson(responseBody, ChatResponse::class.java)
                val content = chatResponse.choices.firstOrNull()?.message?.content?.trim() ?: return@withContext -1
                val number = Regex("""\d+""").find(content)?.value?.toIntOrNull()
                AppLog.leave("API", "countQuestions", start)
                number ?: -1
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("API", "判断题目数量失败", e)
            AppLog.leave("API", "countQuestions", start)
            -1
        }
    }

    /**
     * 专职去重 LLM — 将多页识别文本合并去重，输出完整干净的题目材料文本。
     */
    suspend fun dedupeText(rawText: String): Result<String> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "dedupeText textLen=${rawText.length}")
        try {
            val route = AppConfig.resolveLlmRoute()
            if (route == null) {
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_invalid))
                )
            }

            val systemPrompt = Constants.getPromptResources().getString(R.string.system_prompt_dedupe)
            val request = ChatRequest(
                model = route.modelId,
                messages = listOf(
                    ChatMessage(role = "system", content = systemPrompt),
                    ChatMessage(role = "user", content = rawText)
                ),
                temperature = 0.0,
                maxTokens = 16384
            )
            val body = gson.toJson(request).toRequestBody("application/json; charset=utf-8".toMediaType())
            val httpRequest = Request.Builder()
                .url(route.apiUrl)
                .apply { if (route.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${route.apiKey}") }
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            val response = withTimeout(DEDUPE_TIMEOUT_MS) {
                longReadClient.newCall(httpRequest).execute()
            }
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val errorBody = resp.body?.string().orEmpty()
                    return@withContext Result.failure(Exception("HTTP ${resp.code}: $errorBody"))
                }
                val responseBody = resp.body?.string()
                    ?: return@withContext Result.failure(
                        Exception(MyApplication.getString(R.string.error_api_empty_response))
                    )
                val chatResponse = gson.fromJson(responseBody, ChatResponse::class.java)
                val content = chatResponse.choices.firstOrNull()?.message?.content?.trim()
                if (content.isNullOrBlank()) {
                    return@withContext Result.failure(
                        Exception(MyApplication.getString(R.string.error_api_empty_stream))
                    )
                }
                AppLog.i("API", "dedupeText ok: in=${rawText.length} out=${content.length}")
                Result.success(content)
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            AppLog.e("API", "dedupeText timeout after ${DEDUPE_TIMEOUT_MS}ms")
            Result.failure(IOException(MyApplication.getString(R.string.error_llm_timeout)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("API", "dedupeText failed: ${e.message}", e)
            Result.failure(e)
        } finally {
            AppLog.leave("API", "dedupeText", start)
        }
    }

    /**
     * 悬浮窗内多轮追问：流式返回纯文本/Markdown 辅导回复（不使用 JSON 包装）。
     */
    suspend fun askFollowUp(
        originalContext: String,
        history: List<FollowUpTurn>,
        followUpQuestion: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val trimmedQuestion = followUpQuestion.trim()
        AppLog.enter("API", "askFollowUp history=${history.size} qLen=${trimmedQuestion.length}")
        try {
            if (trimmedQuestion.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("追问内容不能为空"))
            }

            val route = AppConfig.resolveLlmRoute()
            if (route == null) {
                AppLog.e("API", "askFollowUp config invalid")
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_invalid))
                )
            }

            val outputLang = try {
                AppConfig.getOutputLanguage().replace(" (VLM)", "").trim()
            } catch (_: Exception) {
                ""
            }
            val systemPrompt = buildString {
                append("你是一位耐心的解题辅导助手。请基于下方原题目与解答，清晰、简洁地回答用户的追问。")
                append("直接输出纯文本或 Markdown 回复，不要使用 JSON 包裹。")
                if (outputLang.isNotBlank() &&
                    outputLang != "中文" &&
                    outputLang != "自动识别" &&
                    outputLang != AppConfig.LANGUAGE_SYSTEM
                ) {
                    append("\n请用${outputLang}回答。")
                }
            }

            val messages = mutableListOf<ChatMessage>().apply {
                add(ChatMessage(role = "system", content = systemPrompt))
                add(ChatMessage(role = "user", content = "【原题目与解答】\n$originalContext"))
                history.forEach { turn ->
                    add(ChatMessage(role = "user", content = turn.question))
                    add(ChatMessage(role = "assistant", content = turn.answer))
                }
                add(ChatMessage(role = "user", content = trimmedQuestion))
            }

            val params = OpenAIToolLoop.resolveModelParams(route.modelConfig, defaultMaxTokens = 4096, fallbackTemperature = 0.7)
            val chatRequest = ChatRequest(
                model = route.modelId,
                messages = messages,
                temperature = params.temperature,
                maxTokens = params.maxTokens,
                responseFormat = null,
                reasoningEffort = params.reasoningEffort,
                stream = true,
                tools = null,
                toolChoice = null
            )

            val request = OpenAIStreamParser.buildStreamingJsonRequest(route.apiUrl, route.apiKey, chatRequest)
            val streamResult = withTimeout(WITH_TIMEOUT_MS) {
                OpenAIStreamParser.awaitStreamContent(client.newCall(request))
            }

            val cleaned = sanitizeToolCallText(streamResult.content).trim()
            if (cleaned.isBlank()) {
                AppLog.w("API", "askFollowUp returned blank content after sanitization")
                return@withContext Result.failure(
                    IOException(MyApplication.getString(R.string.error_api_empty_stream))
                )
            }

            AppLog.leave("API", "askFollowUp", start)
            Result.success(cleaned)
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            AppLog.e("API", "askFollowUp timeout after ${WITH_TIMEOUT_MS}ms")
            Result.failure(IOException(MyApplication.getString(R.string.error_llm_timeout)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val msg = e.message ?: ""
            AppLog.e("API", "askFollowUp IOException: $msg")
            Result.failure(IOException(OpenAIStreamParser.mapStreamIoErrorMessage(msg)))
        } catch (e: Exception) {
            AppLog.e("API", "askFollowUp unexpected: ${e.message}", e)
            Result.failure(Exception(MyApplication.getString(R.string.error_llm_unknown, e.message ?: "未知错误")))
        }
    }

    /**
     * 通用非流式纯文本补全（供本地题库 AI 辅助清洗等结构化转换任务复用主模型路由，强制禁用重定向）。
     */
    suspend fun completeRawText(
        systemPrompt: String,
        userPrompt: String,
        temperature: Double = 0.0,
        maxTokens: Int = 4096
    ): Result<String> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "completeRawText userLen=${userPrompt.length}")
        try {
            val route = AppConfig.resolveLlmRoute()
                ?: return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_invalid))
                )

            val request = ChatRequest(
                model = route.modelId,
                messages = listOf(
                    ChatMessage(role = "system", content = systemPrompt),
                    ChatMessage(role = "user", content = userPrompt)
                ),
                temperature = temperature,
                maxTokens = maxTokens,
                stream = false
            )
            val body = gson.toJson(request).toRequestBody("application/json; charset=utf-8".toMediaType())
            val httpRequest = Request.Builder()
                .url(route.apiUrl)
                .apply { if (route.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${route.apiKey}") }
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            val noRedirectClient = longReadClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

            val call = noRedirectClient.newCall(httpRequest)
            withTimeout(DEDUPE_TIMEOUT_MS) {
                OpenAIStreamParser.awaitCancellable(call).use { resp ->
                    coroutineScope {
                        val finished = AtomicBoolean(false)
                        val cancelWatcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                            try {
                                awaitCancellation()
                            } finally {
                                if (!finished.get()) {
                                    runCatching { call.cancel() }
                                }
                            }
                        }
                        try {
                            if (resp.isRedirect) {
                                return@coroutineScope Result.failure(IOException("HTTP ${resp.code}（重定向已拦截）"))
                            }
                            if (!resp.isSuccessful) {
                                val errorBody = runCatching {
                                    readBoundedUtf8(resp.body, MAX_ERROR_RESPONSE_BYTES)
                                }.getOrDefault("").take(300)
                                return@coroutineScope Result.failure(IOException("HTTP ${resp.code}: $errorBody"))
                            }
                            val responseBody = readBoundedUtf8(resp.body, MAX_RAW_TEXT_RESPONSE_BYTES)
                            if (responseBody.isBlank()) {
                                return@coroutineScope Result.failure(
                                    Exception(MyApplication.getString(R.string.error_api_empty_response))
                                )
                            }
                            val content = extractChatCompletionContent(responseBody)?.trim()
                            if (content.isNullOrBlank()) {
                                return@coroutineScope Result.failure(
                                    Exception(MyApplication.getString(R.string.error_api_empty_stream))
                                )
                            }
                            Result.success(content)
                        } catch (e: IOException) {
                            currentCoroutineContext().ensureActive()
                            throw e
                        } finally {
                            finished.set(true)
                            cancelWatcher.cancel()
                        }
                    }
                }
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IOException(MyApplication.getString(R.string.error_llm_timeout)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("API", "completeRawText failed: ${e.message}", e)
            Result.failure(e)
        } finally {
            AppLog.leave("API", "completeRawText", start)
        }
    }

    /**
     * 快速探测 OpenAI 兼容端点连通性（默认 GET /models），复用共享连接池并禁用重定向。
     * 成功返回响应耗时（毫秒）。
     */
    suspend fun probeEndpoint(
        apiUrl: String,
        apiKey: String,
        path: String = "/models"
    ): Result<Long> = OpenAIDiagnostics.probeEndpoint(client, apiUrl, apiKey, path)

    /**
     * 测试 API 连接，支持传入未保存的配置参数。
     */
    suspend fun testConnection(
        apiUrl: String,
        apiKey: String,
        modelName: String
    ): Result<String> = OpenAIDiagnostics.executeConnectionTest(client, apiUrl, apiKey, modelName)

    /**
     * 测试 API 并发性能，返回响应时间（毫秒）。
     */
    suspend fun testConcurrency(
        apiUrl: String = AppConfig.getApiUrl(),
        apiKey: String = AppConfig.getApiKey(),
        modelName: String = AppConfig.getModelName(),
        concurrency: Int = 1
    ): Result<Long> = OpenAIDiagnostics.executeConcurrencyTest(client, apiUrl, apiKey, modelName, concurrency)

    companion object {
        const val READ_TIMEOUT_SEC = 60L
        const val CALL_TIMEOUT_SEC = 65L
        const val WITH_TIMEOUT_MS = 60_000L
        /** 同模型 VLM 多模态直答单轮超时（对齐 OpenAIVisionProvider 120s） */
        const val VLM_DIRECT_TIMEOUT_MS = 120_000L
        /** 去重 LLM（长文合并）外层超时 — 输出上限 16384 tokens，放宽至 240s */
        const val DEDUPE_TIMEOUT_MS = 240_000L
        internal const val MAX_RAW_TEXT_RESPONSE_BYTES = 2L * 1024 * 1024
        private const val MAX_ERROR_RESPONSE_BYTES = 64L * 1024

        private fun readBoundedUtf8(body: ResponseBody?, maxBytes: Long): String {
            if (body == null) return ""
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw IOException("响应体过大（超过 ${maxBytes / 1024} KB 上限）")
            }
            val source = body.source()
            val buffer = Buffer()
            var totalRead = 0L
            val limit = maxBytes + 1
            while (totalRead < limit) {
                val read = source.read(buffer, minOf(8192L, limit - totalRead))
                if (read == -1L) break
                totalRead += read
            }
            if (totalRead > maxBytes) {
                throw IOException("响应体过大（超过 ${maxBytes / 1024} KB 上限）")
            }
            return buffer.readUtf8()
        }

        internal fun extractChatCompletionContent(rawBody: String): String? {
            if (rawBody.isBlank()) return null
            val root = runCatching { JsonParser.parseString(rawBody) }.getOrNull() ?: return null
            if (!root.isJsonObject) return null
            val choices = root.asJsonObject.get("choices")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return null
            val first = choices.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val msg = first.get("message")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val contentElem = msg.get("content") ?: return null
            if (contentElem.isJsonNull) return null
            if (contentElem.isJsonPrimitive) return contentElem.asString
            if (contentElem.isJsonArray) {
                return contentElem.asJsonArray.mapNotNull { part ->
                    when {
                        part.isJsonPrimitive -> part.asString
                        part.isJsonObject -> part.asJsonObject.get("text")
                            ?.takeIf { it.isJsonPrimitive }?.asString
                        else -> null
                    }
                }.joinToString("")
            }
            return null
        }
        const val CONNECT_TIMEOUT_SEC = 15L
        const val WRITE_TIMEOUT_SEC = 15L
        const val ASR_CONNECT_TIMEOUT_SEC = 10L
        const val ASR_READ_TIMEOUT_SEC = 20L
        const val ASR_WRITE_TIMEOUT_SEC = 15L
        const val ASR_CALL_TIMEOUT_SEC = 25L
        const val TEST_TIMEOUT_MS = 30_000L

        const val MAX_TOOL_ROUNDS = 2

        fun sanitizeToolCallText(content: String): String = OpenAIStreamParser.sanitizeToolCallText(content)

        fun containsToolCallMarkers(content: String): Boolean = OpenAIStreamParser.containsToolCallMarkers(content)

        private val gson = JsonUtil.gson

        @Volatile
        private var instance: OpenAIClient? = null

        fun getInstance(): OpenAIClient {
            return instance ?: synchronized(this) {
                instance ?: OpenAIClient().also { instance = it }
            }
        }

        suspend fun isNetworkAvailable(): Boolean {
            return withContext(Dispatchers.IO) {
                try {
                    val context = MyApplication.getAppContext()
                    val connectivityManager = context.getSystemService(
                        android.content.Context.CONNECTIVITY_SERVICE
                    ) as android.net.ConnectivityManager
                    val network = connectivityManager.activeNetwork ?: return@withContext false
                    val capabilities = connectivityManager.getNetworkCapabilities(network)
                        ?: return@withContext false
                    capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                } catch (_: Exception) {
                    false
                }
            }
        }

        suspend fun <T> retryWithBackoff(
            maxRetries: Int = 2,
            initialDelayMs: Long = 1000,
            block: suspend () -> T
        ): T {
            var currentDelay = initialDelayMs
            repeat(maxRetries) {
                try {
                    return block()
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (it == maxRetries - 1) throw e
                    kotlinx.coroutines.delay(currentDelay)
                    currentDelay *= 2
                }
            }
            throw IllegalStateException("Unreachable")
        }
    }
}
