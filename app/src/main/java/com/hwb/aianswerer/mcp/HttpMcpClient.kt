package com.hwb.aianswerer.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 真实 MCP 协议客户端（JSON-RPC 2.0），支持两种传输：
 * - [McpTransport.STREAMABLE_HTTP]：POST initialize / notifications/initialized / tools/list / tools/call，
 *   响应同时兼容 application/json 与 text/event-stream，自动携带 Mcp-Session-Id 与协议版本头。
 * - [McpTransport.SSE]：旧版 HTTP+SSE 传输，GET 建立事件流并等待 endpoint 事件，
 *   随后向消息地址 POST 请求，通过 SSE 流按 JSON-RPC id 匹配响应。
 *
 * 每次握手或调用都会建立独立会话（initialize 后即用即弃），避免失效会话长期缓存。
 */
object HttpMcpClient : McpClient {

    override val isImplemented: Boolean = true

    private const val PROTOCOL_VERSION = "2025-03-26"
    private const val CLIENT_NAME = "FloatyAnswer"
    private const val CLIENT_VERSION = "1.9.2"
    private const val REQUEST_TIMEOUT_MS = 60_000L
    private const val HANDSHAKE_TIMEOUT_MS = 20_000L
    private const val MAX_TOOLS_PAGES = 20
    private const val MAX_RESULT_CHARS = 20_000
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val idGen = AtomicLong(1)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 128
            maxRequestsPerHost = 32
        })
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(65, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** 旧版 SSE 长连接专用：不设读超时/总超时，由协程超时与 call.cancel() 负责收尾。 */
    private val sseStreamClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private class McpRemoteException(message: String) : Exception(message)

    private data class StreamableSession(
        val sessionId: String?,
        val protocolVersion: String
    )

    private class LegacySseSession(
        val messageUrl: HttpUrl,
        val pending: ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>,
        val closed: AtomicReference<Throwable?>
    )

    // ── McpClient 入口 ──────────────────────────────────────────────

    override suspend fun testAndListTools(server: McpServerConfig): Result<McpHandshakeResult> = runMcpCall {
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
    ): Result<McpToolCallResult> = runMcpCall {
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
                val session = openStreamableSession(server, endpoint)
                val (rpcMessage, _) = streamablePost(
                    server, endpoint, "tools/call", params,
                    session.sessionId, session.protocolVersion
                )
                rpcMessage ?: throw McpRemoteException("MCP Server 未返回 tools/call 响应")
            }
            McpTransport.SSE -> {
                val endpoint = validateEndpoint(server.endpoint)
                withLegacySseSession(server, endpoint) { session ->
                    openLegacySession(session, server)
                    val rpcMessage = legacyRpc(session, server, "tools/call", params)
                        ?: throw McpRemoteException("MCP Server 未返回 tools/call 响应")
                    rpcMessage
                }
            }
        }
        val result = parseRpcResult(message)
        extractToolResult(result)
    }

    // ── Streamable HTTP ────────────────────────────────────────────

    private suspend fun openStreamableSession(server: McpServerConfig, endpoint: HttpUrl): StreamableSession {
        val (initMessage, sessionId) = streamablePost(
            server, endpoint, "initialize", buildInitParams(), null, null
        )
        val initResult = parseRpcResult(initMessage ?: throw McpRemoteException("MCP Server 未返回 initialize 响应"))
        val negotiated = initResult.get("protocolVersion")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.takeIf { it.isNotBlank() }
            ?: PROTOCOL_VERSION
        val session = StreamableSession(sessionId = sessionId, protocolVersion = negotiated)
        // notifications/initialized 无响应体，部分服务端返回 202/204；失败仅记录日志，不阻断握手
        runCatching {
            streamablePost(
                server, endpoint, "notifications/initialized", null,
                session.sessionId, session.protocolVersion, isNotification = true
            )
        }.onFailure { AppLog.w("MCP", "notifications/initialized failed: " + (it.message ?: it.javaClass.simpleName)) }
        return session
    }

    private suspend fun streamableListTools(server: McpServerConfig): List<McpToolDefinition> {
        val endpoint = validateEndpoint(server.endpoint)
        val session = openStreamableSession(server, endpoint)
        val all = mutableListOf<McpToolDefinition>()
        var cursor: String? = null
        var page = 0
        do {
            page++
            val params = JsonObject()
            if (!cursor.isNullOrBlank()) params.addProperty("cursor", cursor)
            val (message, _) = streamablePost(
                server, endpoint, "tools/list", params,
                session.sessionId, session.protocolVersion
            )
            val result = parseRpcResult(message ?: throw McpRemoteException("MCP Server 未返回 tools/list 响应"))
            all += parseToolsResult(result)
            cursor = result.get("nextCursor")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?.takeIf { it.isNotBlank() }
        } while (!cursor.isNullOrBlank() && page < MAX_TOOLS_PAGES)
        return all.distinctBy { it.name }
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
        val request = Request.Builder()
            .url(endpoint)
            .withCommonHeaders(server, sessionId, protocolVersion)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        val response = httpClient.newCall(request).await()
        return response.use { r ->
            val newSession = r.header("Mcp-Session-Id") ?: sessionId
            if (!r.isSuccessful) {
                val errBody = withContext(Dispatchers.IO) {
                    runCatching { r.body?.string() }.getOrNull().orEmpty()
                }.take(300)
                throw McpRemoteException(httpErrorMessage(r.code, errBody))
            }
            if (isNotification) return@use null to newSession
            val text = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
            val contentType = r.header("Content-Type").orEmpty()
            val trimmed = text.trimStart()
            val message = when {
                text.isBlank() -> null
                contentType.contains("text/event-stream", ignoreCase = true) ||
                    trimmed.startsWith("event:") || trimmed.startsWith("data:") ->
                    parseSseResponseForId(text, id!!)
                else -> runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
            }
            if (message == null) {
                throw McpRemoteException("MCP Server 返回了无法解析的响应（HTTP " + r.code + "）")
            }
            message to newSession
        }
    }

    // ── 旧版 HTTP+SSE ──────────────────────────────────────────────

    private suspend fun legacySseListTools(server: McpServerConfig): List<McpToolDefinition> {
        val endpoint = validateEndpoint(server.endpoint)
        return withLegacySseSession(server, endpoint) { session ->
            openLegacySession(session, server)
            val all = mutableListOf<McpToolDefinition>()
            var cursor: String? = null
            var page = 0
            do {
                page++
                val params = JsonObject()
                if (!cursor.isNullOrBlank()) params.addProperty("cursor", cursor)
                val message = legacyRpc(session, server, "tools/list", params)
                    ?: throw McpRemoteException("MCP Server 未返回 tools/list 响应")
                val result = parseRpcResult(message)
                all += parseToolsResult(result)
                cursor = result.get("nextCursor")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.takeIf { it.isNotBlank() }
            } while (!cursor.isNullOrBlank() && page < MAX_TOOLS_PAGES)
            all.distinctBy { it.name }
        }
    }

    private suspend fun openLegacySession(session: LegacySseSession, server: McpServerConfig) {
        val message = legacyRpc(session, server, "initialize", buildInitParams())
            ?: throw McpRemoteException("MCP Server 未返回 initialize 响应")
        parseRpcResult(message)
        runCatching {
            legacyRpc(session, server, "notifications/initialized", null, notification = true)
        }.onFailure { AppLog.w("MCP", "notifications/initialized failed: " + (it.message ?: it.javaClass.simpleName)) }
    }

    /**
     * 建立一条旧版 SSE 长连接：读取 endpoint 事件得到消息地址，并按 JSON-RPC id 将响应分发给等待中的请求。
     */
    private suspend fun <T> withLegacySseSession(
        server: McpServerConfig,
        endpoint: HttpUrl,
        block: suspend (LegacySseSession) -> T
    ): T = coroutineScope {
        val endpointDeferred = CompletableDeferred<HttpUrl>()
        val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
        val closed = AtomicReference<Throwable?>(null)
        val request = Request.Builder()
            .url(endpoint)
            .withCommonHeaders(server, null, null)
            .header("Accept", "text/event-stream")
            .get()
            .build()
        val call = sseStreamClient.newCall(request)

        val readerJob = launch(Dispatchers.IO) {
            var failure: Throwable? = null
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errBody = runCatching { response.body?.string() }.getOrNull().orEmpty().take(300)
                        throw McpRemoteException(httpErrorMessage(response.code, errBody))
                    }
                    val source = response.body?.source() ?: throw McpRemoteException("MCP SSE 响应为空")
                    var eventName: String? = null
                    val dataLines = StringBuilder()

                    fun dispatchEvent() {
                        val data = dataLines.toString().trim()
                        val event = eventName
                        eventName = null
                        dataLines.setLength(0)
                        if (data.isEmpty()) return
                        if (event == "endpoint") {
                            val resolved = resolveMessageUrl(endpoint, data)
                            if (resolved != null) endpointDeferred.complete(resolved)
                            else endpointDeferred.completeExceptionally(McpRemoteException("MCP SSE endpoint 地址无效：" + data.take(120)))
                            return
                        }
                        if (event != null && event != "message") return
                        val json = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull() ?: return
                        val id = rpcIdOf(json) ?: return
                        pending.remove(id)?.complete(json)
                    }

                    while (isActive) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> dispatchEvent()
                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> {
                                if (dataLines.isNotEmpty()) dataLines.append('\n')
                                dataLines.append(line.removePrefix("data:").trim())
                            }
                        }
                    }
                    dispatchEvent()
                    throw IOException("MCP SSE 连接已由服务端关闭")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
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
        val deferred = if (id != null) CompletableDeferred<JsonObject>().also { session.pending[id] = it } else null
        try {
            val payload = buildRpc(id, method, params)
            val request = Request.Builder()
                .url(session.messageUrl)
                .withCommonHeaders(server, null, null)
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            val response = httpClient.newCall(request).await()
            response.use { r ->
                if (!r.isSuccessful) {
                    val errBody = withContext(Dispatchers.IO) {
                        runCatching { r.body?.string() }.getOrNull().orEmpty()
                    }.take(300)
                    throw McpRemoteException(httpErrorMessage(r.code, errBody))
                }
                withContext(Dispatchers.IO) { runCatching { r.body?.string() } }
            }
            if (deferred == null) return null
            return withTimeout(REQUEST_TIMEOUT_MS) { deferred.await() }
        } finally {
            if (id != null) session.pending.remove(id)
        }
    }

    // ── 通用工具 ───────────────────────────────────────────────────

    private suspend fun <T> runMcpCall(block: suspend () -> T): Result<T> = try {
        Result.success(withContext(Dispatchers.IO) { block() })
    } catch (e: TimeoutCancellationException) {
        Result.failure(IllegalStateException("MCP 请求超时，请检查 Server 是否可达"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: McpRemoteException) {
        Result.failure(IllegalStateException(e.message ?: "MCP 请求失败"))
    } catch (e: Exception) {
        Result.failure(IllegalStateException(describeError(e)))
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

    private fun resolveMessageUrl(base: HttpUrl, data: String): HttpUrl? {
        val trimmed = data.trim()
        if (trimmed.isEmpty()) return null
        return trimmed.toHttpUrlOrNull() ?: runCatching { base.resolve(trimmed) }.getOrNull()
    }

    private fun Request.Builder.withCommonHeaders(
        server: McpServerConfig,
        sessionId: String?,
        protocolVersion: String?
    ): Request.Builder {
        header("Accept", "application/json, text/event-stream")
        val token = server.authToken.trim()
        if (token.isNotBlank()) {
            header("Authorization", if (token.startsWith("Bearer ", ignoreCase = true)) token else "Bearer " + token)
        }
        if (!sessionId.isNullOrBlank()) header("Mcp-Session-Id", sessionId)
        if (!protocolVersion.isNullOrBlank()) header("MCP-Protocol-Version", protocolVersion)
        return this
    }

    private fun buildInitParams(): JsonObject = JsonObject().apply {
        addProperty("protocolVersion", PROTOCOL_VERSION)
        add("capabilities", JsonObject())
        add("clientInfo", JsonObject().apply {
            addProperty("name", CLIENT_NAME)
            addProperty("version", CLIENT_VERSION)
        })
    }

    private fun buildRpc(id: Long?, method: String, params: JsonObject?): JsonObject = JsonObject().apply {
        addProperty("jsonrpc", "2.0")
        if (id != null) addProperty("id", id)
        addProperty("method", method)
        if (params != null) add("params", params)
    }

    private fun rpcIdOf(message: JsonObject): Long? {
        val idEl = message.get("id") ?: return null
        if (!idEl.isJsonPrimitive) return null
        val primitive = idEl.asJsonPrimitive
        return when {
            primitive.isNumber -> runCatching { primitive.asLong }.getOrNull()
            primitive.isString -> primitive.asString.toLongOrNull()
            else -> null
        }
    }

    private fun parseRpcResult(message: JsonObject): JsonObject {
        val error = message.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
        if (error != null) {
            val code = error.get("code")?.takeIf { it.isJsonPrimitive }?.asInt
            val detail = error.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: error.toString()
            throw McpRemoteException("MCP 错误" + (if (code != null) " (" + code + ")" else "") + "：" + detail)
        }
        return message.get("result")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
    }

    private fun parseSseResponseForId(body: String, expectedId: Long): JsonObject? {
        var matched: JsonObject? = null
        var fallback: JsonObject? = null
        val dataLines = StringBuilder()

        fun flush() {
            val data = dataLines.toString().trim()
            dataLines.setLength(0)
            if (data.isEmpty()) return
            val json = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull() ?: return
            val id = rpcIdOf(json)
            if (id == expectedId) {
                matched = json
            } else if (id != null && (json.has("result") || json.has("error")) && fallback == null) {
                fallback = json
            }
        }

        body.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd()
            when {
                line.isEmpty() -> flush()
                line.startsWith("data:") -> {
                    if (dataLines.isNotEmpty()) dataLines.append('\n')
                    dataLines.append(line.removePrefix("data:").trim())
                }
            }
        }
        flush()
        return matched ?: fallback
    }

    private fun parseToolsResult(result: JsonObject): List<McpToolDefinition> {
        val arr = result.get("tools")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = runCatching { el.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val description = obj.get("description")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val schema = obj.get("inputSchema")?.takeIf { it.isJsonObject }?.asJsonObject
            val schemaJson = schema?.toString() ?: "{\"type\":\"object\",\"properties\":{}}"
            val estimated = ((description.length + schemaJson.length) / 4).coerceAtLeast(1)
            McpToolDefinition(
                name = name,
                description = description,
                inputSchemaJson = schemaJson,
                estimatedTokens = estimated,
                enabled = true
            )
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
                    parts.add(listOf(label, uri).filter { it.isNotBlank() }.joinToString(" "))
                }
                else -> parts.add(obj.toString())
            }
        }
        if (parts.isEmpty()) {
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
            401, 403 -> "鉴权失败，请检查 Token"
            404 -> "Endpoint 不存在或会话已失效"
            405 -> "服务器不接受该请求方法"
            429 -> "请求过于频繁"
            else -> if (code >= 500) "MCP Server 内部错误" else "请求被拒绝"
        }
        val suffix = if (body.isNotBlank()) "：" + body.replace(Regex("\\s+"), " ").trim() else ""
        return "MCP HTTP " + code + "（" + hint + "）" + suffix
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else runCatching { response.close() }
            }
        })
    }
}
