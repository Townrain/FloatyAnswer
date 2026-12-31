package com.hwb.aianswerer.api.diagnostics

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.api.OpenAIStreamParser
import com.hwb.aianswerer.api.vision.ContentPart
import com.hwb.aianswerer.api.vision.ImageUrlObj
import com.hwb.aianswerer.api.vision.OpenAIMessage
import com.hwb.aianswerer.providers.ResolvedModelRoute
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
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.Buffer
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object ModelConnectivityProbe {
    private const val TIMEOUT_MS = 30_000L
    internal const val MAX_RESPONSE_BYTES = 512L * 1024
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    internal data class ColorSample(val name: String, val encodedJpeg: String)

    // 固定生成的 96 × 96 纯色 JPEG，格式与实际截屏请求一致。自检不读取屏幕或用户文件。
    internal val colorSamples = listOf(
        ColorSample(
            "red",
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCABgAGADASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAb/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFgEBAQEAAAAAAAAAAAAAAAAAAAYH/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAwDAQACEQMRAD8AiwEy3EAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB/9k="
        ),
        ColorSample(
            "blue",
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCABgAGADASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFgEBAQEAAAAAAAAAAAAAAAAAAAUH/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAwDAQACEQMRAD8AjgDcUwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB/9k="
        )
    )

    suspend fun probeText(route: ResolvedModelRoute): Result<Long> =
        probe(route, "Reply with OK.", jsonMode = false, maxTokens = probeMaxTokens(route)) { content ->
            extractText(content)?.isNotBlank() == true
        }

    suspend fun probeImage(
        route: ResolvedModelRoute,
        jsonMode: Boolean,
        sample: ColorSample = colorSamples.random()
    ): Result<Long> {
        val instruction = "What is the dominant color in the image? " + if (jsonMode) {
            "Reply in JSON with a single field named color and its English color name as the value."
        } else {
            "Reply with exactly one word: the English color name."
        }
        val parts = listOf(
            ContentPart(type = "text", text = instruction),
            ContentPart(type = "image_url", imageUrl = ImageUrlObj("data:image/jpeg;base64,${sample.encodedJpeg}"))
        )
        return probe(route, parts, jsonMode, maxTokens = probeMaxTokens(route)) { content ->
            val value = if (jsonMode) parseColorName(content) else extractText(content)
            matchesColor(value, sample.name)
        }
    }

    private fun probeMaxTokens(route: ResolvedModelRoute): Int {
        // Upper bound only: standard models stop in a few tokens, while reasoning models need
        // room for thinking tokens so message.content is not truncated to empty.
        val configured = route.modelConfig?.maxTokens
        return if (configured != null && configured in 1..2048) configured else 2048
    }

    private suspend fun probe(
        route: ResolvedModelRoute,
        prompt: Any,
        jsonMode: Boolean,
        maxTokens: Int,
        validateContent: (JsonElement) -> Boolean
    ): Result<Long> = withContext(Dispatchers.IO) {
        val url = route.apiUrl.toHttpUrlOrNull()
            ?: return@withContext Result.failure(IllegalArgumentException("模型地址必须是有效的 HTTP 或 HTTPS URL"))
        val payload = JsonObject().apply {
            addProperty("model", route.modelId)
            addProperty("max_tokens", maxTokens)
            addProperty("stream", false)
            add("messages", JsonUtil.gson.toJsonTree(listOf(OpenAIMessage("user", prompt))))
            if (jsonMode) {
                add("response_format", JsonObject().apply { addProperty("type", "json_object") })
            }
        }
        val request = try {
            Request.Builder().url(url).apply {
                if (route.apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${route.apiKey}")
            }.post(payload.toString().toRequestBody(jsonType)).build()
        } catch (_: IllegalArgumentException) {
            return@withContext Result.failure(IllegalArgumentException("模型地址或鉴权配置格式无效"))
        }
        val start = System.nanoTime()
        val call = client.newCall(request)
        try {
            withTimeoutOrNull(TIMEOUT_MS) {
                OpenAIStreamParser.awaitCancellable(call).use { response ->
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
                            if (!response.isSuccessful) {
                                val suffix = if (response.isRedirect) "（重定向已拦截）" else ""
                                Result.failure(IOException("HTTP ${response.code}$suffix"))
                            } else {
                                val body = readBoundedUtf8(response.body, MAX_RESPONSE_BYTES)
                                val content = parseObject(body)?.get("choices")?.takeIf { it.isJsonArray }
                                    ?.asJsonArray?.firstOrNull()?.asObjectOrNull()
                                    ?.get("message")?.asObjectOrNull()?.get("content")
                                if (content != null && validateContent(content)) {
                                    Result.success(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start).coerceAtLeast(1L))
                                } else {
                                    val message = if (prompt is String) "模型未返回有效的文本响应" else "模型未能识别测试图片中的颜色"
                                    Result.failure(IOException(message))
                                }
                            }
                        } catch (e: IOException) {
                            currentCoroutineContext().ensureActive()
                            throw e
                        } finally {
                            finished.set(true)
                            cancelWatcher.cancel()
                        }
                    }
                }
            } ?: Result.failure(SocketTimeoutException("模型连接超时"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Result.failure(e)
        }
    }

    private fun readBoundedUtf8(body: ResponseBody?, maxBytes: Long): String {
        if (body == null) return ""
        val contentLength = body.contentLength()
        if (contentLength > maxBytes) {
            throw IOException("模型诊断响应体过大（超过 ${maxBytes / 1024} KB 上限）")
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
            throw IOException("模型诊断响应体过大（超过 ${maxBytes / 1024} KB 上限）")
        }
        return buffer.readUtf8()
    }

    private fun extractText(content: JsonElement?): String? {
        if (content == null || content.isJsonNull) return null
        content.asStringOrNull()?.let { return it }
        if (content.isJsonArray) {
            val joined = content.asJsonArray.mapNotNull { part ->
                part.asStringOrNull() ?: part.asObjectOrNull()?.get("text")?.asStringOrNull()
            }.joinToString("")
            return joined.takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun parseColorName(content: JsonElement): String? {
        val obj = content.asObjectOrNull() ?: extractText(content)?.let(::parseJsonObjectLenient)
        return obj?.get("color")?.asStringOrNull()
    }

    private fun parseJsonObjectLenient(raw: String): JsonObject? {
        parseObject(raw)?.let { return it }
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return parseObject(raw.substring(start, end + 1))
        }
        return null
    }

    private fun matchesColor(raw: String?, expected: String): Boolean {
        val normalized = raw?.trim()?.trim('"', '\'', '`', '.', '!', '。')?.trim() ?: return false
        if (normalized.equals(expected, ignoreCase = true)) return true
        val expectedPattern = Regex("\\b${Regex.escape(expected)}\\b", RegexOption.IGNORE_CASE)
        if (!expectedPattern.containsMatchIn(normalized)) return false
        // Reject hedging replies like "red or blue" that mention another sample color.
        return colorSamples.none { other ->
            !other.name.equals(expected, ignoreCase = true) &&
                Regex("\\b${Regex.escape(other.name)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(normalized)
        }
    }

    private fun parseObject(raw: String): JsonObject? =
        runCatching { JsonParser.parseString(raw).asObjectOrNull() }.getOrNull()

    private fun JsonElement.asObjectOrNull(): JsonObject? = if (isJsonObject) asJsonObject else null
    private fun JsonElement.asStringOrNull(): String? =
        if (isJsonPrimitive && asJsonPrimitive.isString) asString else null
}
