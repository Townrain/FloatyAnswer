package com.hwb.aianswerer.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 真实 MCP 协议客户端（JSON-RPC 2.0），支持两种传输：
 * - [McpTransport.STREAMABLE_HTTP]：POST initialize / notifications/initialized / tools/list / tools/call，
 *   响应同时兼容 application/json 与 text/event-stream（流式按行读取，匹配 id 即返回），
 *   自动携带并更新 Mcp-Session-Id 与协议版本头，结束后尽力发送 HTTP DELETE 终止会话。
 * - [McpTransport.SSE]：旧版 HTTP+SSE 传输，GET 建立事件流并等待同源 endpoint 事件，
 *   随后向消息地址 POST 请求，通过 SSE 流按 JSON-RPC id 匹配响应。
 *
 * 每次握手或调用都会建立独立会话（initialize 后即用即弃），避免失效会话长期缓存。
 */
object HttpMcpClient : McpClient {

    override val isImplemented: Boolean = true

    private const val PROTOCOL_VERSION = "2025-03-26"
    private const val CLIENT_NAME = "FloatyAnswer"
    private const val REQUEST_TIMEOUT_MS = 60_000L
    private const val HANDSHAKE_TIMEOUT_MS = 20_000L
    private const val HANDSHAKE_TOTAL_TIMEOUT_MS = 35_000L
    private const val TOOL_CALL_TOTAL_TIMEOUT_MS = 65_000L
    private const val SESSION_CLOSE_TIMEOUT_MS = 3_000L
    private const val MAX_TOOLS_PAGES = 20
    internal const val MAX_TOOLS_PER_SERVER = 256
    internal const val MAX_TOOLS_MANIFEST_CHARS = 512 * 1024
    private const val MAX_RESULT_CHARS = 20_000
    private const val MAX_JSON_RESPONSE_BYTES = 2L * 1024 * 1024
    private const val MAX_SSE_LINE_BYTES = 1L * 1024 * 1024
    private const val MAX_SSE_EVENT_BYTES = 2 * 1024 * 1024
    private const val MAX_ERROR_BODY_BYTES = 8L * 1024
    private const val MAX_PROTOCOL_VERSION_LEN = 64
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val idGen = AtomicLong(1)

    private val clientVersion: String
        get() = BuildConfig.VERSION_NAME.ifBlank { "1.0.0" }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 128
            maxRequestsPerHost = 64
        })
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(65, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** 旧版 SSE 长连接专用：复用主客户端连接池与 Dispatcher，不设读超时/总超时，由协程超时与 call.cancel() 收尾。 */
    private val sseStreamClient: OkHttpClient = httpClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private class McpRemoteException(message: String) : Exception(message)

    private class StreamableSession(
        @Volatile var sessionId: String?,
        val protocolVersion: String
    )

    private class LegacySseSession(
        val messageUrl: HttpUrl,
        val pending: ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>,
        val closed: AtomicReference<Throwable?>
    )

    // ── McpClient 入口 ──────────────────────────────────────────────

    override suspend fun testAndListTools(server: McpServerConfig): Result<McpHandshakeResult> =
        runMcpCall(HANDSHAKE_TOTAL_TIMEOUT_MS) {
            val start = System.currentTimeMillis()
            val tools = when (server.transport) {
                McpTransport.STREAMABLE_HTTP -> streamableListTools(server)
                McpTransport.SSE -> legacySseListTools(server)
            }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            McpHandshakeResult(tools = tools, latencyMs = elapsed)
        }

    override suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        argumentsJson: String
    ): Result<McpToolCallResult> = runMcpCall(TOOL_CALL_TOTAL_TIMEOUT_MS) {
        val parsed = runCatching { JsonParser.parseString(argumentsJson.ifBlank { "{}" }) }.getOrNull()
        if (parsed == null || !parsed.isJsonObject) {
            throw IllegalArgumentException("工具参数必须是 JSON 对象")
        }
        val params = JsonObject().apply {
            addProperty("name", toolName)
            add("arguments", parsed.asJsonObject)
        }
        val message = when (server.transport) {
            McpTransport.STREAMABLE_HTTP -> {
                val endpoint = validateEndpoint(server.endpoint)
                withStreamableSession(server, endpoint) { session ->
                    val (rpcMessage, updatedSessionId) = streamablePost(
                        server, endpoint, "tools/call", params,
                        session.sessionId, session.protocolVersion
                    )
                    if (!updatedSessionId.isNullOrBlank()) {
                        session.sessionId = updatedSessionId
                    }
                    rpcMessage ?: throw McpRemoteException("MCP Server 未返回 tools/call 响应")
                }
            }
            McpTransport.SSE -> {
                val endpoint = validateEndpoint(server.endpoint)
                withLegacySseSession(server, endpoint) { session ->
                    openLegacySession(session, server)
                    legacyRpc(session, server, "tools/call", params)
                        ?: throw McpRemoteException("MCP Server 未返回 tools/call 响应")
                }
            }
        }
        val result = parseRpcResult(message)
        extractToolResult(result)
    }

    // ── Streamable HTTP ────────────────────────────────────────────

    private suspend fun <T> withStreamableSession(
        server: McpServerConfig,
        endpoint: HttpUrl,
        block: suspend (StreamableSession) -> T
    ): T {
        val (initMessage, initSessionId) = streamablePost(
            server, endpoint, "initialize", buildInitParams(), null, null
        )
        val initResult = parseRpcResult(initMessage ?: throw McpRemoteException("MCP Server 未返回 initialize 响应"))
        val negotiated = initResult.get("protocolVersion")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.trim()
            ?.takeIf { isValidProtocolVersion(it) }
            ?: PROTOCOL_VERSION
        val session = StreamableSession(sessionId = initSessionId, protocolVersion = negotiated)
        try {
            // notifications/initialized 无响应体，部分服务端返回 202/204；失败仅记录日志，不阻断握手
            try {
                val (_, updatedSessionId) = streamablePost(
                    server, endpoint, "notifications/initialized", null,
                    session.sessionId, session.protocolVersion, isNotification = true
                )
                if (!updatedSessionId.isNullOrBlank()) {
                    session.sessionId = updatedSessionId
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("MCP", "notifications/initialized failed: " + (e.message ?: e.javaClass.simpleName))
            }
            return block(session)
        } finally {
            closeStreamableSession(server, endpoint, session.sessionId, session.protocolVersion)
        }
    }

    private suspend fun closeStreamableSession(
        server: McpServerConfig,
        endpoint: HttpUrl,
        sessionId: String?,
        protocolVersion: String?
    ) {
        if (sessionId.isNullOrBlank()) return
        withContext(Dispatchers.IO + NonCancellable) {
            try {
                withTimeout(SESSION_CLOSE_TIMEOUT_MS) {
                    val request = buildAuthorizedRequest(endpoint, server, sessionId, protocolVersion)
                        .delete()
                        .build()
                    httpClient.newCall(request).await().use { /* 尽力清理会话，忽略 405/404 等状态码 */ }
                }
            } catch (_: TimeoutCancellationException) {
                AppLog.d("MCP", "session DELETE timed out after ${SESSION_CLOSE_TIMEOUT_MS}ms")
            } catch (e: Exception) {
                AppLog.d("MCP", "session DELETE ignored: " + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private suspend fun streamableListTools(server: McpServerConfig): List<McpToolDefinition> {
        val endpoint = validateEndpoint(server.endpoint)
        return withStreamableSession(server, endpoint) { session ->
            val accumulator = ToolManifestAccumulator()
            val seenCursors = HashSet<String>()
            var cursor: String? = null
            var page = 0
            do {
                page++
                val params = JsonObject()
                if (!cursor.isNullOrBlank()) params.addProperty("cursor", cursor)
                val (message, updatedSessionId) = streamablePost(
                    server, endpoint, "tools/list", params,
                    session.sessionId, session.protocolVersion
                )
                if (!updatedSessionId.isNullOrBlank()) {
                    session.sessionId = updatedSessionId
                }
                val result = parseRpcResult(message ?: throw McpRemoteException("MCP Server 未返回 tools/list 响应"))
                accumulator.addPage(result)
                val nextCursor = result.get("nextCursor")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.takeIf { it.isNotBlank() }
                cursor = if (nextCursor != null && seenCursors.add(nextCursor)) nextCursor else null
            } while (!cursor.isNullOrBlank() && page < MAX_TOOLS_PAGES)
            accumulator.toList()
        }
    }

    /**
     * 发送单条 Streamable HTTP JSON-RPC 请求，返回 (响应 JSON, Mcp-Session-Id)。
     * notification 模式返回 (null, sessionId)。
     */
    private suspend fun streamablePost(
        server: McpServerConfig,
        endpoint: HttpUrl,
        method: String,
        params: JsonObject?,
        sessionId: String?,
        protocolVersion: String?,
        isNotification: Boolean = false
    ): Pair<JsonObject?, String?> {
        val id = if (isNotification) null else idGen.getAndIncrement()
        val payload = buildRpc(id, method, params)
        val request = buildAuthorizedRequest(endpoint, server, sessionId, protocolVersion)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        return executeCancellable(request) { r ->
            val rawNewSession = r.header("Mcp-Session-Id")?.trim()?.takeIf { it.isNotBlank() && isValidHeaderValue(it) }
            val newSession = rawNewSession ?: sessionId
            if (!r.isSuccessful) {
                val errBody = readBoundedUtf8(r.body, MAX_ERROR_BODY_BYTES, failOnOverflow = false).take(300)
                throw McpRemoteException(httpErrorMessage(r.code, errBody))
            }
            if (isNotification) return@executeCancellable null to newSession

            val expectedId = id!!
            val contentType = r.header("Content-Type").orEmpty()
            val message = if (contentType.contains("text/event-stream", ignoreCase = true)) {
                val source = r.body?.source() ?: throw McpRemoteException("MCP Server 返回了空的 SSE 响应")
                readStreamingSseResponseForId(source, expectedId)
            } else {
                val text = readBoundedUtf8(r.body, MAX_JSON_RESPONSE_BYTES, failOnOverflow = true)
                val trimmed = text.trimStart()
                when {
                    text.isBlank() -> null
                    trimmed.startsWith("event:") || trimmed.startsWith("data:") ->
                        parseBoundedSseResponseForId(text, expectedId)
                    else -> {
                        val json = runCatching { JsonParser.parseString(text) }.getOrNull()
                            ?.takeIf { it.isJsonObject }
                            ?.asJsonObject
                        json?.takeIf { isMatchingRpcResponse(it, expectedId) }
                    }
                }
            }
            if (message == null) {
                throw McpRemoteException("MCP Server 返回了无效或不匹配的 JSON-RPC 响应（HTTP " + r.code + "）")
            }
            message to newSession
        }
    }

    // ── 旧版 HTTP+SSE ──────────────────────────────────────────────

    private suspend fun legacySseListTools(server: McpServerConfig): List<McpToolDefinition> {
        val endpoint = validateEndpoint(server.endpoint)
        return withLegacySseSession(server, endpoint) { session ->
            openLegacySession(session, server)
            val accumulator = ToolManifestAccumulator()
            val seenCursors = HashSet<String>()
            var cursor: String? = null
            var page = 0
            do {
                page++
                val params = JsonObject()
                if (!cursor.isNullOrBlank()) params.addProperty("cursor", cursor)
                val message = legacyRpc(session, server, "tools/list", params)
                    ?: throw McpRemoteException("MCP Server 未返回 tools/list 响应")
                val result = parseRpcResult(message)
                accumulator.addPage(result)
                val nextCursor = result.get("nextCursor")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.takeIf { it.isNotBlank() }
                cursor = if (nextCursor != null && seenCursors.add(nextCursor)) nextCursor else null
            } while (!cursor.isNullOrBlank() && page < MAX_TOOLS_PAGES)
            accumulator.toList()
        }
    }

    private suspend fun openLegacySession(session: LegacySseSession, server: McpServerConfig) {
        val message = legacyRpc(session, server, "initialize", buildInitParams())
            ?: throw McpRemoteException("MCP Server 未返回 initialize 响应")
        parseRpcResult(message)
        try {
            legacyRpc(session, server, "notifications/initialized", null, notification = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("MCP", "notifications/initialized failed: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    /**
     * 建立一条旧版 SSE 长连接：读取同源 endpoint 事件得到消息地址，并按 JSON-RPC id 将响应分发给等待中的请求。
     */
    private suspend fun <T> withLegacySseSession(
        server: McpServerConfig,
        endpoint: HttpUrl,
        block: suspend (LegacySseSession) -> T
    ): T = coroutineScope {
        val endpointDeferred = CompletableDeferred<HttpUrl>()
        val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
        val closed = AtomicReference<Throwable?>(null)
        val request = buildAuthorizedRequest(endpoint, server, null, null)
            .header("Accept", "text/event-stream")
            .get()
            .build()
        val call = sseStreamClient.newCall(request)

        val readerJob = launch(Dispatchers.IO) {
            var failure: Throwable? = null
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errBody = readBoundedUtf8(response.body, MAX_ERROR_BODY_BYTES, failOnOverflow = false).take(300)
                        throw McpRemoteException(httpErrorMessage(response.code, errBody))
                    }
                    val source = response.body?.source() ?: throw McpRemoteException("MCP SSE 响应为空")
                    var eventName = ""
                    val dataLines = StringBuilder()

                    fun dispatchEvent() {
                        val data = dataLines.toString()
                        val event = eventName
                        eventName = ""
                        dataLines.setLength(0)
                        if (data.isBlank()) return
                        if (event == "endpoint") {
                            val resolved = resolveMessageUrl(endpoint, data.trim())
                            if (resolved != null) {
                                endpointDeferred.complete(resolved)
                            } else {
                                endpointDeferred.completeExceptionally(
                                    McpRemoteException("MCP SSE endpoint 地址无效或非同源：" + data.trim().take(120))
                                )
                            }
                            return
                        }
                        if (event.isNotEmpty() && event != "message") return
                        val json = runCatching { JsonParser.parseString(data) }.getOrNull()
                            ?.takeIf { it.isJsonObject }
                            ?.asJsonObject
                            ?: return
                        if (!isRpcResponseObject(json)) return
                        val id = rpcIdOf(json) ?: return
                        pending.remove(id)?.complete(json)
                    }

                    while (isActive) {
                        val line = readBoundedSseLine(source, MAX_SSE_LINE_BYTES) ?: break
                        when {
                            line.isEmpty() -> dispatchEvent()
                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> eventName = stripSseFieldValue(line, "event:").trim()
                            line.startsWith("data:") -> {
                                val chunk = stripSseFieldValue(line, "data:")
                                appendBoundedEventData(dataLines, chunk)
                            }
                        }
                    }
                    dispatchEvent()
                    throw IOException("MCP SSE 连接已由服务端关闭")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                if (!endpointDeferred.isCompleted) endpointDeferred.completeExceptionally(e)
            } finally {
                val reason = failure ?: IOException("MCP SSE 连接已关闭")
                closed.compareAndSet(null, reason)
                pending.values.forEach { it.completeExceptionally(reason) }
                pending.clear()
            }
        }

        try {
            val messageUrl = withTimeout(HANDSHAKE_TIMEOUT_MS) { endpointDeferred.await() }
            block(LegacySseSession(messageUrl = messageUrl, pending = pending, closed = closed))
        } finally {
            runCatching { call.cancel() }
            readerJob.cancel()
        }
    }

    private suspend fun legacyRpc(
        session: LegacySseSession,
        server: McpServerConfig,
        method: String,
        params: JsonObject?,
        notification: Boolean = false
    ): JsonObject? {
        session.closed.get()?.let { throw McpRemoteException(it.message ?: "MCP SSE 连接已关闭") }
        val id = if (notification) null else idGen.getAndIncrement()
        val deferred = if (id != null) {
            CompletableDeferred<JsonObject>().also {
                session.pending[id] = it
                // 二次检查 closed，彻底消除与 readerJob 退出之间的 TOCTOU 竞态
                session.closed.get()?.let { reason ->
                    session.pending.remove(id)
                    throw McpRemoteException(reason.message ?: "MCP SSE 连接已关闭")
                }
            }
        } else null
        try {
            val payload = buildRpc(id, method, params)
            val request = buildAuthorizedRequest(session.messageUrl, server, null, null)
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            executeCancellable(request) { r ->
                if (!r.isSuccessful) {
                    val errBody = readBoundedUtf8(r.body, MAX_ERROR_BODY_BYTES, failOnOverflow = false).take(300)
                    throw McpRemoteException(httpErrorMessage(r.code, errBody))
                }
                // 成功分支无需完整读取响应体，退出 use 即关闭释放连接
            }
            if (deferred == null) return null
            return withTimeout(REQUEST_TIMEOUT_MS) { deferred.await() }
        } finally {
            if (id != null) session.pending.remove(id)
        }
    }

    // ── 通用工具 ───────────────────────────────────────────────────

    private suspend fun <T> runMcpCall(totalTimeoutMs: Long, block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(withTimeout(totalTimeoutMs) { block() })
            } catch (e: TimeoutCancellationException) {
                // 外层调用方超时或被取消时，当前协程已失活，必须重抛以保持结构化并发
                if (!coroutineContext.isActive) throw e
                Result.failure(IllegalStateException("MCP 请求超时，请检查 Server 是否可达"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: McpRemoteException) {
                Result.failure(IllegalStateException(e.message ?: "MCP 请求失败"))
            } catch (e: Exception) {
                Result.failure(IllegalStateException(describeError(e)))
            }
        }

    private fun describeError(e: Exception): String {
        val raw = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        return when {
            raw.contains("CLEARTEXT", ignoreCase = true) ->
                "系统禁止对非本机地址使用 http 明文连接，请改用 https 或 localhost/127.0.0.1（" + raw + "）"
            e is java.net.UnknownHostException -> "无法解析主机：" + raw
            e is java.net.SocketTimeoutException -> "MCP 请求超时：" + raw
            e is java.net.ConnectException -> "无法连接 MCP Server：" + raw
            else -> raw
        }
    }

    private fun validateEndpoint(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Endpoint 格式无效：" + raw.trim().take(120))
        if (url.scheme != "http" && url.scheme != "https") {
            throw IllegalArgumentException("Endpoint 必须以 http:// 或 https:// 开头")
        }
        return url
    }

    /**
     * 解析 Legacy SSE `event: endpoint` 下发的消息地址，并强制同源校验：
     * - 拒绝协议相对 URL（`//...`）、反斜杠变体、控制字符与嵌入凭据（userinfo）
     * - 强制 `scheme`、`host`、`port` 与初始 SSE Endpoint 完全一致，防止 Bearer Token 泄露与 SSRF
     */
    internal fun resolveMessageUrl(base: HttpUrl, data: String): HttpUrl? {
        val trimmed = data.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("//") || trimmed.startsWith("\\\\")) return null
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) return null
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val afterScheme = trimmed.substringAfter("://")
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            if ('@' in authority) return null
        }
        val resolved = trimmed.toHttpUrlOrNull() ?: runCatching { base.resolve(trimmed) }.getOrNull() ?: return null
        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
        if (resolved.scheme != base.scheme ||
            !resolved.host.equals(base.host, ignoreCase = true) ||
            resolved.port != base.port
        ) {
            return null
        }
        return resolved
    }

    private fun buildAuthorizedRequest(
        url: HttpUrl,
        server: McpServerConfig,
        sessionId: String?,
        protocolVersion: String?
    ): Request.Builder {
        val token = server.authToken.trim()
        if (token.isNotBlank() && !isValidHeaderValue(token)) {
            throw McpRemoteException("鉴权 Token 包含非法字符，请检查后重试")
        }
        val authHeader = if (token.isNotBlank()) {
            if (token.startsWith("Bearer ", ignoreCase = true)) token else "Bearer $token"
        } else {
            null
        }
        val safeSession = sessionId?.trim()?.takeIf { it.isNotBlank() }
        if (safeSession != null && !isValidHeaderValue(safeSession)) {
            throw McpRemoteException("MCP 会话标识包含非法字符")
        }
        val safeVersion = protocolVersion?.trim()?.takeIf { isValidProtocolVersion(it) }
        return try {
            Request.Builder()
                .url(url)
                .header("Accept", "application/json, text/event-stream")
                .apply {
                    if (authHeader != null) header("Authorization", authHeader)
                    if (safeSession != null) header("Mcp-Session-Id", safeSession)
                    if (safeVersion != null) header("MCP-Protocol-Version", safeVersion)
                }
        } catch (_: IllegalArgumentException) {
            // OkHttp 请求头构造异常可能包含原始鉴权头，统一脱敏提示
            throw McpRemoteException("MCP 请求地址或鉴权头格式无效")
        }
    }

    private fun isValidHeaderValue(value: String): Boolean =
        value.all { ch -> ch == '\t' || (ch.code in 0x20..0x7E) }

    private fun isValidProtocolVersion(value: String): Boolean =
        value.isNotEmpty() &&
            value.length <= MAX_PROTOCOL_VERSION_LEN &&
            value.all { ch -> ch.code in 0x21..0x7E }

    private fun buildInitParams(): JsonObject = JsonObject().apply {
        addProperty("protocolVersion", PROTOCOL_VERSION)
        add("capabilities", JsonObject())
        add("clientInfo", JsonObject().apply {
            addProperty("name", CLIENT_NAME)
            addProperty("version", clientVersion)
        })
    }

    private fun buildRpc(id: Long?, method: String, params: JsonObject?): JsonObject = JsonObject().apply {
        addProperty("jsonrpc", "2.0")
        if (id != null) addProperty("id", id)
        addProperty("method", method)
        if (params != null) add("params", params)
    }

    private fun isRpcResponseObject(message: JsonObject): Boolean =
        !message.has("method") && (message.has("result") || message.has("error"))

    private fun isMatchingRpcResponse(message: JsonObject, expectedId: Long): Boolean =
        isRpcResponseObject(message) && rpcIdOf(message) == expectedId

    private fun rpcIdOf(message: JsonObject): Long? {
        val idEl = message.get("id") ?: return null
        if (!idEl.isJsonPrimitive) return null
        val primitive = idEl.asJsonPrimitive
        return when {
            primitive.isNumber -> runCatching {
                val raw = primitive.asString
                if (raw.contains('.') || raw.contains('e', ignoreCase = true)) null else primitive.asLong
            }.getOrNull()
            primitive.isString -> primitive.asString.toLongOrNull()
            else -> null
        }
    }

    private fun parseRpcResult(message: JsonObject): JsonObject {
        val error = message.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
        if (error != null) {
            val code = error.get("code")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
            val detail = error.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: error.toString()
            throw McpRemoteException("MCP 错误" + (if (code != null) " ($code)" else "") + "：" + detail)
        }
        return message.get("result")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw McpRemoteException("MCP Server 响应缺少有效的 result 对象")
    }

    /**
     * 按行流式读取 Streamable HTTP SSE 响应，收到 event 为空或 "message" 且匹配 expectedId 的响应后立即返回。
     */
    private suspend fun readStreamingSseResponseForId(source: BufferedSource, expectedId: Long): JsonObject? {
        var eventName = ""
        val dataLines = StringBuilder()

        fun dispatch(): JsonObject? {
            val data = dataLines.toString()
            val event = eventName
            eventName = ""
            dataLines.setLength(0)
            if (data.isBlank()) return null
            if (event.isNotEmpty() && event != "message") return null
            val json = runCatching { JsonParser.parseString(data) }.getOrNull()
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?: return null
            return json.takeIf { isMatchingRpcResponse(it, expectedId) }
        }

        while (true) {
            currentCoroutineContext().ensureActive()
            val line = readBoundedSseLine(source, MAX_SSE_LINE_BYTES) ?: break
            when {
                line.isEmpty() -> dispatch()?.let { return it }
                line.startsWith(":") -> Unit
                line.startsWith("event:") -> eventName = stripSseFieldValue(line, "event:").trim()
                line.startsWith("data:") -> {
                    val chunk = stripSseFieldValue(line, "data:")
                    appendBoundedEventData(dataLines, chunk)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        return dispatch()
    }

    private fun parseBoundedSseResponseForId(body: String, expectedId: Long): JsonObject? {
        var eventName = ""
        val dataLines = StringBuilder()

        fun dispatch(): JsonObject? {
            val data = dataLines.toString()
            val event = eventName
            eventName = ""
            dataLines.setLength(0)
            if (data.isBlank()) return null
            if (event.isNotEmpty() && event != "message") return null
            val json = runCatching { JsonParser.parseString(data) }.getOrNull()
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?: return null
            return json.takeIf { isMatchingRpcResponse(it, expectedId) }
        }

        for (rawLine in body.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            when {
                line.isEmpty() -> dispatch()?.let { return it }
                line.startsWith(":") -> Unit
                line.startsWith("event:") -> eventName = stripSseFieldValue(line, "event:").trim()
                line.startsWith("data:") -> {
                    val chunk = stripSseFieldValue(line, "data:")
                    appendBoundedEventData(dataLines, chunk)
                }
            }
        }
        return dispatch()
    }

    private fun stripSseFieldValue(line: String, prefix: String): String {
        val after = line.removePrefix(prefix)
        return if (after.startsWith(' ')) after.substring(1) else after
    }

    private fun appendBoundedEventData(dataLines: StringBuilder, chunk: String) {
        val extra = chunk.length + if (dataLines.isNotEmpty()) 1 else 0
        if (dataLines.length + extra > MAX_SSE_EVENT_BYTES) {
            throw McpRemoteException("MCP SSE 单条事件超过上限（${MAX_SSE_EVENT_BYTES / 1024} KB）")
        }
        if (dataLines.isNotEmpty()) dataLines.append('\n')
        dataLines.append(chunk)
    }

    private fun readBoundedSseLine(source: BufferedSource, maxLineBytes: Long): String? {
        if (source.exhausted()) return null
        val lfIndex = source.indexOf('\n'.code.toByte(), 0L, maxLineBytes + 1)
        if (lfIndex == -1L) {
            if (source.request(maxLineBytes + 1)) {
                throw McpRemoteException("MCP SSE 单行数据超过上限（${maxLineBytes / 1024} KB）")
            }
            return source.readUtf8().trimEnd('\r')
        }
        val line = source.readUtf8(lfIndex)
        source.skip(1L)
        return line.trimEnd('\r')
    }

    private fun readBoundedUtf8(body: ResponseBody?, maxBytes: Long, failOnOverflow: Boolean): String {
        if (body == null) return ""
        val contentLength = body.contentLength()
        if (failOnOverflow && contentLength > maxBytes) {
            throw McpRemoteException("MCP 响应体过大（超过 ${maxBytes / 1024} KB 上限）")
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
            if (failOnOverflow) {
                throw McpRemoteException("MCP 响应体过大（超过 ${maxBytes / 1024} KB 上限）")
            }
            return buffer.readUtf8(minOf(maxBytes, buffer.size))
        }
        return buffer.readUtf8()
    }

    /**
     * 跨分页累积并按名称去重 MCP 工具清单，同时约束总工具数与总元数据体积，
     * 防止海量分页响应或单页极简条目膨胀导致内存压力与持久化膨胀。
     */
    private class ToolManifestAccumulator {
        private val byName = LinkedHashMap<String, McpToolDefinition>()
        private var totalChars = 0

        fun addPage(result: JsonObject) {
            val arr = result.get("tools")?.takeIf { it.isJsonArray }?.asJsonArray ?: return
            for (el in arr) {
                val obj = runCatching { el.asJsonObject }.getOrNull() ?: continue
                val name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                if (name.isEmpty()) continue
                if (byName.containsKey(name)) continue
                if (byName.size >= MAX_TOOLS_PER_SERVER) {
                    throw McpRemoteException("MCP 工具数量超过上限（最多 $MAX_TOOLS_PER_SERVER 个）")
                }
                val description = obj.get("description")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val schema = obj.get("inputSchema")?.takeIf { it.isJsonObject }?.asJsonObject
                val schemaJson = schema?.toString() ?: "{\"type\":\"object\",\"properties\":{}}"
                val entryChars = name.length + description.length + schemaJson.length
                if (entryChars > MAX_TOOLS_MANIFEST_CHARS - totalChars) {
                    throw McpRemoteException("MCP 工具清单总大小超过上限（${MAX_TOOLS_MANIFEST_CHARS / 1024}K 字符）")
                }
                totalChars += entryChars
                val estimated = ((description.length + schemaJson.length) / 4).coerceAtLeast(1)
                byName[name] = McpToolDefinition(
                    name = name,
                    description = description,
                    inputSchemaJson = schemaJson,
                    estimatedTokens = estimated,
                    enabled = true
                )
            }
        }

        fun toList(): List<McpToolDefinition> = byName.values.toList()
    }

    /**
     * 执行异步请求并在整个响应体读取期间保持协程取消与 [Call.cancel] 联动，
     * 避免收到响应头后的同步 Okio 读取（如 SSE 长流）越过协程超时。
     */
    private suspend fun <T> executeCancellable(
        request: Request,
        client: OkHttpClient = httpClient,
        block: suspend (Response) -> T
    ): T {
        val call = client.newCall(request)
        val response = call.await()
        return response.use { r ->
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
                    block(r)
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

    private fun extractToolResult(result: JsonObject): McpToolCallResult {
        val isError = result.get("isError")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
        val parts = mutableListOf<String>()
        result.get("content")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
            val obj = runCatching { el.asJsonObject }.getOrNull() ?: return@forEach
            val type = obj.get("type")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            when (type) {
                "text" -> obj.get("text")?.takeIf { it.isJsonPrimitive }?.asString?.let { parts.add(it) }
                "image" -> parts.add("[image" + mimeSuffix(obj) + "]")
                "audio" -> parts.add("[audio" + mimeSuffix(obj) + "]")
                "resource" -> {
                    val resource = obj.get("resource")?.takeIf { it.isJsonObject }?.asJsonObject
                    val uri = resource?.get("uri")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val text = resource?.get("text")?.takeIf { it.isJsonPrimitive }?.asString
                    when {
                        text != null -> parts.add(if (uri.isNotBlank()) uri + "\n" + text else text)
                        uri.isNotBlank() -> parts.add("[resource: " + uri + "]")
                        else -> parts.add(obj.toString())
                    }
                }
                "resource_link" -> {
                    val uri = obj.get("uri")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val label = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val combined = listOf(label, uri).filter { it.isNotBlank() }.joinToString(" ")
                    if (combined.isNotBlank()) parts.add(combined)
                }
                else -> parts.add(obj.toString())
            }
        }
        if (parts.none { it.isNotBlank() }) {
            result.get("structuredContent")?.let { parts.add(it.toString()) }
        }
        var text = parts.joinToString("\n").trim()
        if (text.isEmpty()) {
            text = if (isError) "MCP 工具返回错误（无详细信息）" else ""
        }
        if (text.length > MAX_RESULT_CHARS) {
            text = text.take(MAX_RESULT_CHARS) + "\n...[结果过长，已截断，共 " + text.length + " 字符]"
        }
        return McpToolCallResult(content = text, isError = isError)
    }

    private fun mimeSuffix(obj: JsonObject): String {
        val mime = obj.get("mimeType")?.takeIf { it.isJsonPrimitive }?.asString
        return if (mime.isNullOrBlank()) "" else ": " + mime
    }

    private fun httpErrorMessage(code: Int, body: String): String {
        val hint = when (code) {
            in 300..399 -> "服务端返回重定向，请检查 Endpoint URL 是否需要末尾斜杠或改用最终地址"
            401, 403 -> "鉴权失败，请检查 Token"
            404 -> "Endpoint 不存在或会话已失效"
            405 -> "服务器不接受该请求方法"
            429 -> "请求过于频繁"
            else -> if (code >= 500) "MCP Server 内部错误" else "请求被拒绝"
        }
        val suffix = if (body.isNotBlank()) "：" + body.replace(Regex("\\s+"), " ").trim() else ""
        return "MCP HTTP " + code + "（" + hint + "）" + suffix
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Suppress("DEPRECATION") // Keep the cancellation handler compatible with coroutines 1.7.
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response) { runCatching { response.close() } }
                } else {
                    runCatching { response.close() }
                }
            }
        })
    }
}
