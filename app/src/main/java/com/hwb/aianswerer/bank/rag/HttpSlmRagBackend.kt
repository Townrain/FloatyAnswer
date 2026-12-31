package com.hwb.aianswerer.bank.rag

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.api.OpenAIStreamParser
import com.hwb.aianswerer.providers.ResolvedModelRoute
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
import okhttp3.ConnectionPool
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

/**
 * 本地题库 Tier 2 RAG 推理后端抽象（M2：HTTP OpenAI 兼容端点；M4 预留：本地 `:llm` AIDL 后端）。
 */
interface BankRagBackend {
    /** 是否为本机/本地单卡推理后端（为 true 时由 [LocalBankRagEngine] 走 `Semaphore(1)` 串行保护）。 */
    val isLocalExecution: Boolean

    /** 发送闭卷核对提示词并返回原始纯文本回复。 */
    suspend fun complete(systemPrompt: String, userPrompt: String): Result<String>
}

/**
 * OpenAI 兼容 HTTP 轻量 SLM RAG 后端：
 * - 复用 [ResolvedModelRoute]（支持无 Key 本机 Ollama / Termux `llama-server` / 低价云端 Flash）
 * - 非流式 `POST /chat/completions`，`temperature = 0.0`，`max_tokens = 256`，不挂载 `tools` 与 `reasoning_effort`
 * - 强制 `.followRedirects(false)` / `.followSslRedirects(false)`，防止凭据重定向泄露
 * - 复用共享 [OkHttpClient] 连接池，严格执行 `timeoutMs`（默认 10s）与响应体大小上限
 */
internal class HttpSlmRagBackend(
    private val route: ResolvedModelRoute,
    private val httpClient: OkHttpClient = sharedHttpClient,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) : BankRagBackend {

    override val isLocalExecution: Boolean =
        route.isLoopbackEndpoint || route.providerType.equals("ollama", ignoreCase = true)

    override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            val url = route.apiUrl.toHttpUrlOrNull()
                ?: return@withContext Result.failure(IllegalArgumentException("RAG 模型地址无效"))

            val payload = buildRequestPayload(route.modelId, systemPrompt, userPrompt)
            val request = try {
                Request.Builder()
                    .url(url)
                    .apply {
                        if (route.apiKey.isNotBlank()) {
                            addHeader("Authorization", "Bearer ${route.apiKey}")
                        }
                    }
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            } catch (_: IllegalArgumentException) {
                return@withContext Result.failure(IllegalArgumentException("RAG 请求头或地址格式无效"))
            }

            val callClient = if (timeoutMs == DEFAULT_TIMEOUT_MS && httpClient === sharedHttpClient) {
                sharedHttpClient
            } else {
                httpClient.newBuilder()
                    .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .retryOnConnectionFailure(false)
                    .build()
            }

            val call = callClient.newCall(request)
            try {
                withTimeoutOrNull(timeoutMs) {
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
                                when {
                                    response.isRedirect -> {
                                        Result.failure(IOException("HTTP ${response.code}（重定向已拦截）"))
                                    }
                                    !response.isSuccessful -> {
                                        Result.failure(IOException("HTTP ${response.code}"))
                                    }
                                    else -> {
                                        val rawBody = readBoundedUtf8(response.body, MAX_RESPONSE_BYTES)
                                        val content = extractAssistantContent(rawBody)
                                        if (content.isNullOrBlank()) {
                                            Result.failure(IOException("RAG 模型返回内容为空"))
                                        } else {
                                            Result.success(content)
                                        }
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
                } ?: Result.failure(SocketTimeoutException("RAG 请求超时（${timeoutMs}ms）"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(IOException(e.message ?: "RAG 请求异常", e))
            }
        }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
        const val DEFAULT_MAX_TOKENS = 256
        internal const val MAX_RESPONSE_BYTES = 256L * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(4, 3, TimeUnit.MINUTES))
                .connectTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .readTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .callTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build()
        }

        internal fun buildRequestPayload(
            modelId: String,
            systemPrompt: String,
            userPrompt: String
        ): JsonObject {
            val messages = JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("role", "system")
                    addProperty("content", systemPrompt)
                })
                add(JsonObject().apply {
                    addProperty("role", "user")
                    addProperty("content", userPrompt)
                })
            }
            return JsonObject().apply {
                addProperty("model", modelId)
                add("messages", messages)
                addProperty("temperature", 0.0)
                addProperty("max_tokens", DEFAULT_MAX_TOKENS)
                addProperty("stream", false)
            }
        }

        internal fun extractAssistantContent(rawBody: String): String? {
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

        private fun readBoundedUtf8(body: ResponseBody?, maxBytes: Long): String {
            if (body == null) return ""
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw IOException("RAG 响应体过大（超过 ${maxBytes / 1024} KB 上限）")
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
                throw IOException("RAG 响应体过大（超过 ${maxBytes / 1024} KB 上限）")
            }
            return buffer.readUtf8()
        }
    }
}
