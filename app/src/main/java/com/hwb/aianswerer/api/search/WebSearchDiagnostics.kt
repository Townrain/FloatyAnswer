package com.hwb.aianswerer.api.search

import com.google.gson.JsonObject
import com.hwb.aianswerer.api.OpenAIStreamParser
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Credentials
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * 联网搜索服务商统一连通性诊断：
 * - 复用 [searchApiClient] / [localHtmlClient] 共享连接池，杜绝 UI 层直建裸 OkHttpClient
 * - 鉴权类搜索服务商统一强制 `.followRedirects(false)` / `.followSslRedirects(false)`，防凭据随重定向泄露
 * - 按各服务商真实协议（Header、请求方法、请求体、业务错误码、MCP JSON-RPC 握手）发送探针，与 [WebSearchProviders] 保持同源一致
 */
object WebSearchDiagnostics {

    private const val PROBE_TIMEOUT_SEC = 10L
    private const val PROBE_CALL_TIMEOUT_MS = 15_000L
    const val MAX_CONCURRENCY_TEST_REQUESTS = 50
    private val gson = JsonUtil.gson

    /**
     * 执行单次搜索服务商连通性测试，成功返回耗时（毫秒），失败返回包含可读原因的 [Result.failure]。
     */
    suspend fun testConnectivity(
        config: LocalWebSearchConfig,
        apiClient: OkHttpClient = searchApiClient,
        htmlClient: OkHttpClient = localHtmlClient
    ): Result<Long> = withContext(Dispatchers.IO) {
        val host = resolveEffectiveHost(config)
        val key = config.apiKey.trim()

        if (config.requiresApiKeyForCurrentHost() && key.isBlank()) {
            val message = if (!config.requiresApiKey) {
                "${config.name} 官方云服务需要填写 API Key（自建免鉴权实例请先修改 API Host）"
            } else {
                "请先填写 API Key"
            }
            return@withContext Result.failure(IllegalArgumentException(message))
        }
        if (config.requiresHost && host.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Host"))
        }

        // 内置免 Key 本地网页搜索引擎（local-google / local-bing / local-baidu 等）
        if (host.isBlank()) {
            val rawUrl = config.url.trim()
            if (rawUrl.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("未配置搜索端点"))
            }
            val probeUrl = rawUrl.replace("%s", "test").toHttpUrlOrNull()
                ?: return@withContext Result.failure(IllegalArgumentException("搜索地址必须是有效的 HTTP 或 HTTPS URL"))
            val request = Request.Builder()
                .url(probeUrl)
                .get()
                .addHeader("User-Agent", LOCAL_SEARCH_USER_AGENT)
                .build()
            val probeClient = htmlClient.newBuilder()
                .connectTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .callTimeout(PROBE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
            return@withContext executeProbe(probeClient, request) { _, _ -> null }
        }

        val probeClient = apiClient.newBuilder()
            .connectTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(PROBE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        if (host.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("API Host 必须是有效的 HTTP 或 HTTPS URL"))
        }
        val (request, bodyValidator) = try {
            buildApiProbe(config, host, key)
        } catch (_: IllegalArgumentException) {
            // OkHttp 的请求构造错误可能包含原始鉴权头，请勿把异常原文带到 UI。
            return@withContext Result.failure(IllegalArgumentException("搜索地址或鉴权配置格式无效"))
        }
        executeProbe(probeClient, request, bodyValidator = bodyValidator)
    }

    /**
     * 对指定搜索服务商执行 N 并发连通性压测，验证限流与并发稳定性；全部成功返回总耗时（毫秒）。
     */
    suspend fun testConcurrency(
        config: LocalWebSearchConfig,
        concurrency: Int = 3,
        apiClient: OkHttpClient = searchApiClient,
        htmlClient: OkHttpClient = localHtmlClient
    ): Result<Long> = withContext(Dispatchers.IO) {
        val host = resolveEffectiveHost(config)
        val key = config.apiKey.trim()

        if (config.requiresApiKeyForCurrentHost() && key.isBlank()) {
            val message = if (!config.requiresApiKey) {
                "${config.name} 官方云服务需要填写 API Key（自建免鉴权实例请先修改 API Host）"
            } else {
                "请先填写 API Key"
            }
            return@withContext Result.failure(IllegalArgumentException(message))
        }
        if (config.requiresHost && host.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Host"))
        }
        if (host.isBlank() && config.url.trim().isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("未配置搜索端点"))
        }

        val n = concurrency.coerceIn(1, MAX_CONCURRENCY_TEST_REQUESTS)
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = MAX_CONCURRENCY_TEST_REQUESTS
        }
        val concurrentApiClient = apiClient.newBuilder().dispatcher(dispatcher).build()
        val concurrentHtmlClient = htmlClient.newBuilder().dispatcher(dispatcher).build()

        val startTime = System.currentTimeMillis()
        try {
            val results = coroutineScope {
                (1..n).map {
                    async { testConnectivity(config, concurrentApiClient, concurrentHtmlClient) }
                }.awaitAll()
            }
            val ok = results.count { it.isSuccess }
            val elapsed = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            if (ok == n) {
                Result.success(elapsed)
            } else {
                val firstErr = results.firstOrNull { it.isFailure }?.exceptionOrNull()?.message
                val suffix = if (!firstErr.isNullOrBlank()) "：$firstErr" else "，请降低并发数或检查搜索限流"
                Result.failure(Exception("并发测试 $ok/$n 成功（并发 $n）$suffix"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun resolveEffectiveHost(config: LocalWebSearchConfig): String =
        (config.customApiHost?.takeIf { it.isNotBlank() } ?: config.apiHost).trim().trimEnd('/')

    private fun buildApiProbe(
        config: LocalWebSearchConfig,
        host: String,
        apiKey: String
    ): Pair<Request, (Int, String) -> String?> = when (config.id) {
        "tavily" -> {
            val body = gson.toJson(mapOf("query" to "test", "max_results" to 1))
            val req = jsonPostRequest("$host/search", body) {
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
            }
            req to { _, _ -> null }
        }
        "zhipu" -> {
            val body = gson.toJson(
                mapOf(
                    "search_query" to "test",
                    "search_engine" to "search_std",
                    "search_intent" to false
                )
            )
            val req = jsonPostRequest(host, body) {
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
            }
            req to { _, raw ->
                val json = parseJsonObjectOrNull(raw)
                val err = json?.get("error")
                if (err != null && !err.isJsonNull) {
                    val msg = if (err.isJsonObject) err.asJsonObject.get("message")?.asString else err.asString
                    msg?.takeIf { it.isNotBlank() } ?: "智谱搜索返回错误"
                } else null
            }
        }
        "bocha" -> {
            val body = gson.toJson(mapOf("query" to "test", "count" to 1, "summary" to true, "page" to 1))
            val req = jsonPostRequest("$host/v1/web-search", body) {
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
            }
            req to { _, raw ->
                val json = parseJsonObjectOrNull(raw)
                val code = json?.get("code")?.asInt
                if (code != null && code != 200) {
                    val msg = json.get("msg")?.asString ?: json.get("message")?.asString ?: ""
                    if (msg.isNotBlank()) "业务错误 ($code): $msg" else "业务错误 (code=$code)"
                } else null
            }
        }
        "exa" -> {
            val body = gson.toJson(
                mapOf(
                    "query" to "test",
                    "numResults" to 1,
                    "contents" to mapOf("text" to true)
                )
            )
            val req = jsonPostRequest("$host/search", body) {
                if (apiKey.isNotBlank()) addHeader("x-api-key", apiKey)
            }
            req to { _, _ -> null }
        }
        "querit" -> {
            val body = gson.toJson(mapOf("query" to "test", "count" to 1))
            val req = jsonPostRequest("$host/v1/search", body) {
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
            }
            req to { _, raw ->
                val json = parseJsonObjectOrNull(raw)
                val errorCode = json?.get("error_code")?.asInt
                if (errorCode != null && errorCode != 200) {
                    val msg = json.get("message")?.asString ?: json.get("error_msg")?.asString ?: ""
                    if (msg.isNotBlank()) "业务错误 ($errorCode): $msg" else "业务错误 (error_code=$errorCode)"
                } else null
            }
        }
        "firecrawl" -> {
            // 探针只做最小请求，不带 scrapeOptions，避免抓取整页 Markdown 增加延迟和消耗抓取额度
            val body = gson.toJson(mapOf("query" to "test", "limit" to 1))
            val req = jsonPostRequest("$host/v2/search", body) {
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${apiKey.trim()}")
            }
            req to { _, raw ->
                val json = parseJsonObjectOrNull(raw)
                when {
                    json == null -> "返回非 JSON"
                    json.isExplicitSuccessFalse() -> {
                        json.optErrorText("error").ifBlank { "Firecrawl 返回错误" }
                    }
                    json.optObjectField("data")?.optArrayField("web") == null -> "响应缺少 data.web 字段"
                    else -> null
                }
            }
        }
        "deepseek" -> {
            val body = gson.toJson(mapOf("query" to "test", "count" to 1))
            val req = jsonPostRequest("$host/v1/tools/search", body) {
                addHeader("Accept", "application/json")
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer ${apiKey.trim()}")
            }
            req to { _, raw ->
                val json = parseJsonObjectOrNull(raw)
                when {
                    json == null -> "返回非 JSON"
                    json.get("error")?.let { !it.isJsonNull } == true -> {
                        json.optErrorText("error").ifBlank { "DeepSeek 搜索返回错误" }
                    }
                    json.get("results")?.isJsonArray != true -> "响应缺少 results 字段"
                    else -> null
                }
            }
        }
        "searxng" -> {
            val req = Request.Builder()
                .url("$host/search?q=test&format=json&language=auto")
                .get()
                .apply {
                    if (config.basicAuthUsername.isNotBlank()) {
                        addHeader(
                            "Authorization",
                            Credentials.basic(config.basicAuthUsername, config.basicAuthPassword, Charsets.UTF_8)
                        )
                    }
                }
                .build()
            req to { _, raw ->
                val json = parseJsonObjectOrNull(raw)
                if (json == null) "返回非 JSON（请检查 SearXNG 是否启用 format=json）" else null
            }
        }
        "exa-mcp" -> {
            val rpc = JsonObject().apply {
                addProperty("jsonrpc", "2.0")
                addProperty("id", 1)
                addProperty("method", "initialize")
                add("params", JsonObject().apply {
                    addProperty("protocolVersion", EXA_MCP_PROTOCOL_VERSION)
                    add("capabilities", JsonObject())
                    add("clientInfo", JsonObject().apply {
                        addProperty("name", "FloatyAnswer")
                        addProperty("version", "1.0")
                    })
                })
            }
            val req = Request.Builder()
                .url(host)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json, text/event-stream")
                .addHeader("MCP-Protocol-Version", EXA_MCP_PROTOCOL_VERSION)
                .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
                .post(rpc.toString().toRequestBody(searchJsonMediaType))
                .build()
            req to { _, raw ->
                val parsed = parseMcpJsonRpcBody(raw)
                    ?: return@to "MCP 响应无法解析"
                val err = parsed.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
                if (err != null) {
                    err.get("message")?.asString?.takeIf { it.isNotBlank() } ?: "MCP initialize 返回错误"
                } else null
            }
        }
        else -> {
            val body = gson.toJson(mapOf("query" to "test", "max_results" to 1))
            val req = jsonPostRequest(host, body) {
                if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
            }
            req to { _, _ -> null }
        }
    }

    private fun jsonPostRequest(
        url: String,
        body: String,
        headers: Request.Builder.() -> Unit
    ): Request = Request.Builder()
        .url(url)
        .post(body.toRequestBody(searchJsonMediaType))
        .addHeader("Content-Type", "application/json")
        .apply(headers)
        .build()

    private fun parseJsonObjectOrNull(raw: String): JsonObject? =
        runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull()

    internal suspend fun executeProbe(
        probeClient: OkHttpClient,
        request: Request,
        timeoutMs: Long = PROBE_CALL_TIMEOUT_MS,
        bodyValidator: (Int, String) -> String?
    ): Result<Long> {
        val start = System.currentTimeMillis()
        return try {
            withTimeoutOrNull(timeoutMs) {
                OpenAIStreamParser.awaitCancellable(probeClient.newCall(request)).use { resp ->
                    val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    when {
                        resp.isRedirect -> Result.failure(Exception("HTTP ${resp.code} (重定向已拦截)"))
                        !resp.isSuccessful -> Result.failure(Exception("HTTP ${resp.code}"))
                        else -> {
                            val rawBody = resp.body?.string().orEmpty()
                            val validationErr = bodyValidator(resp.code, rawBody)
                            if (validationErr != null) {
                                Result.failure(Exception(validationErr))
                            } else {
                                Result.success(ms)
                            }
                        }
                    }
                }
            } ?: Result.failure(SocketTimeoutException("搜索连接超时"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: e.javaClass.simpleName))
        }
    }
}
