package com.hwb.aianswerer.mcp

import com.google.gson.JsonParser
import com.hwb.aianswerer.BuildConfig
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class HttpMcpClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun streamableServer(
        path: String = "/mcp",
        authToken: String = "secret-tok"
    ) = McpServerConfig(
        id = "srv_1",
        name = "Test MCP",
        transport = McpTransport.STREAMABLE_HTTP,
        endpoint = server.url(path).toString(),
        authToken = authToken
    )

    private fun sseServer(
        path: String = "/sse",
        authToken: String = "secret-tok"
    ) = McpServerConfig(
        id = "srv_sse",
        name = "Legacy SSE MCP",
        transport = McpTransport.SSE,
        endpoint = server.url(path).toString(),
        authToken = authToken
    )

    // ── Streamable HTTP: JSON, pagination, session propagation, DELETE cleanup ──

    @Test
    fun `streamable HTTP handles pagination, session rotation, duplicate cursor guard, and DELETE cleanup`() = runBlocking {
        val observedRequests = CopyOnWriteArrayList<Triple<String, String?, String?>>()
        val toolsListCalls = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = request.method.orEmpty()
                val sessionHeader = request.getHeader("Mcp-Session-Id")
                val bodyText = request.body.readUtf8()
                if (method == "DELETE") {
                    observedRequests.add(Triple("DELETE", sessionHeader, null))
                    return MockResponse().setResponseCode(405) // 405 must be ignored
                }
                val json = JsonParser.parseString(bodyText).asJsonObject
                val rpcMethod = json.get("method").asString
                val id = json.get("id")?.asLong
                observedRequests.add(Triple(rpcMethod, sessionHeader, bodyText))

                return when (rpcMethod) {
                    "initialize" -> {
                        val clientVersion = json.getAsJsonObject("params")
                            .getAsJsonObject("clientInfo")
                            .get("version").asString
                        assertEquals(BuildConfig.VERSION_NAME.ifBlank { "1.0.0" }, clientVersion)
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "application/json")
                            .addHeader("Mcp-Session-Id", "sess-1")
                            .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26","capabilities":{}}}""")
                    }
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/list" -> {
                        val page = toolsListCalls.incrementAndGet()
                        val cursor = json.getAsJsonObject("params").get("cursor")?.asString
                        when (page) {
                            1 -> {
                                assertNull(cursor)
                                assertEquals("sess-1", sessionHeader)
                                MockResponse()
                                    .setResponseCode(200)
                                    .addHeader("Content-Type", "application/json")
                                    .addHeader("Mcp-Session-Id", "sess-2")
                                    .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"tool_a","description":"A"}],"nextCursor":"c1"}}""")
                            }
                            2 -> {
                                assertEquals("c1", cursor)
                                assertEquals("sess-2", sessionHeader)
                                // Repeat cursor "c1" to verify duplicate-cursor guard terminates loop
                                MockResponse()
                                    .setResponseCode(200)
                                    .addHeader("Content-Type", "application/json")
                                    .addHeader("Mcp-Session-Id", "sess-3")
                                    .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"tool_b","description":"B"}],"nextCursor":"c1"}}""")
                            }
                            else -> fail("Duplicate cursor guard should have stopped after page 2").let {
                                MockResponse().setResponseCode(500)
                            }
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val res = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Expected success, got $res", res.isSuccess)
        val hs = res.getOrThrow()
        assertEquals(listOf("tool_a", "tool_b"), hs.tools.map { it.name })
        assertEquals(2, toolsListCalls.get())

        val deleteReq = observedRequests.firstOrNull { it.first == "DELETE" }
        assertNotNull("Expected best-effort DELETE session cleanup", deleteReq)
        assertEquals("sess-3", deleteReq!!.second)
    }

    @Test
    fun `streamable HTTP rejects arbitrary 200 JSON, mismatched id, and server-to-client request`() = runBlocking {
        // Case 1: arbitrary HTTP 200 JSON {"status":"ok"}
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"status":"ok"}""")
        )
        val arbitrary = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Arbitrary 200 JSON must fail", arbitrary.isFailure)

        // Case 2: mismatched JSON-RPC id
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val json = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val id = json.get("id").asLong
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":${id + 999},"result":{"protocolVersion":"2025-03-26"}}""")
            }
        }
        val mismatched = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Mismatched JSON-RPC id must fail", mismatched.isFailure)

        // Case 3: server-to-client request with same id (has "method")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val json = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val id = json.get("id").asLong
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":$id,"method":"ping","params":{}}""")
            }
        }
        val serverReq = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Server-to-client request with same id must fail", serverReq.isFailure)
    }

    @Test
    fun `streamable HTTP handles non-integer error code without NumberFormatException`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val json = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val id = json.get("id").asLong
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":$id,"error":{"code":"ERR_AUTH","message":"bad token"}}""")
            }
        }
        val res = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected string error code in message, got: $msg", msg.contains("ERR_AUTH"))
        assertTrue("Expected error detail in message, got: $msg", msg.contains("bad token"))
    }

    @Test
    fun `streamable HTTP returns friendly 3xx trailing slash hint and sanitizes invalid token errors`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "/mcp/"))
        val redirectRes = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue(redirectRes.isFailure)
        val redirectMsg = redirectRes.exceptionOrNull()?.message.orEmpty()
        assertTrue("3xx message should mention trailing slash: $redirectMsg", redirectMsg.contains("末尾斜杠"))

        val badTokenRes = HttpMcpClient.testAndListTools(streamableServer(authToken = "secret\nInjected: bad"))
        assertTrue(badTokenRes.isFailure)
        val badTokenMsg = badTokenRes.exceptionOrNull()?.message.orEmpty()
        assertFalse("Error message must not leak raw token: $badTokenMsg", badTokenMsg.contains("secret"))
        assertFalse("Error message must not leak injected header: $badTokenMsg", badTokenMsg.contains("Injected"))
    }

    // ── Streamable HTTP SSE: streaming early return, strict event & id matching, no fallback ──

    @Test
    fun `streamable HTTP SSE returns immediately while stream stays open and ignores server requests`() = runBlocking {
        // Use a raw ServerSocket so we can write chunked SSE events and hold the socket open for 10s
        val holdOpen = CountDownLatch(1)
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                while (!serverSocket.isClosed) {
                    val sock = try {
                        serverSocket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    thread(isDaemon = true) {
                        sock.use { s ->
                            val reader = s.getInputStream().bufferedReader()
                            val requestLine = reader.readLine() ?: return@use
                            var contentLength = 0
                            while (true) {
                                val header = reader.readLine() ?: break
                                if (header.isEmpty()) break
                                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                                }
                            }
                            val bodyChars = CharArray(contentLength)
                            var offset = 0
                            while (offset < contentLength) {
                                val n = reader.read(bodyChars, offset, contentLength - offset)
                                if (n == -1) break
                                offset += n
                            }
                            val body = String(bodyChars, 0, offset)
                            val out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)

                            if (requestLine.startsWith("DELETE ")) {
                                out.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n")
                                out.flush()
                                return@use
                            }

                            val rpc = JsonParser.parseString(body).asJsonObject
                            val method = rpc.get("method").asString
                            val id = rpc.get("id")?.asLong

                            if (method == "notifications/initialized") {
                                out.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n")
                                out.flush()
                                return@use
                            }

                            // Chunked SSE stream that stays open after delivering matching response!
                            out.write(
                                "HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: text/event-stream\r\n" +
                                    "Transfer-Encoding: chunked\r\n" +
                                    "Mcp-Session-Id: sse-sess\r\n\r\n"
                            )
                            fun writeChunk(payload: String) {
                                val bytes = payload.toByteArray(Charsets.UTF_8)
                                out.write("${bytes.size.toString(16)}\r\n$payload\r\n")
                                out.flush()
                            }

                            // 1) Non-message event with matching id -> must be ignored
                            writeChunk("event: progress\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":{\"wrong\":true}}\n\n")
                            // 2) Server-to-client request with SAME id -> must be ignored!
                            writeChunk("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\"method\":\"ping\"}\n\n")
                            // 3) Mismatched id response -> must be ignored
                            writeChunk("data: {\"jsonrpc\":\"2.0\",\"id\":${id!! + 500},\"result\":{\"tools\":[]}}\n\n")
                            // 4) Real matching response (also tests stripping at most one space after data:)
                            val resultJson = if (method == "initialize") {
                                "{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":{\"protocolVersion\":\"2025-03-26\"}}"
                            } else {
                                "{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":{\"tools\":[{\"name\":\"live_tool\",\"description\":\"  leading spaces\"}]}}"
                            }
                            writeChunk("event: message\ndata: $resultJson\n\n")

                            // Keep stream open without sending 0-length terminator!
                            holdOpen.await(10, TimeUnit.SECONDS)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        try {
            val startMs = System.currentTimeMillis()
            val cfg = McpServerConfig(
                id = "srv_open_sse",
                name = "Open SSE",
                transport = McpTransport.STREAMABLE_HTTP,
                endpoint = "http://127.0.0.1:$port/mcp"
            )
            val res = withTimeout(5_000L) { HttpMcpClient.testAndListTools(cfg) }
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue("Expected early SSE return success, got $res", res.isSuccess)
            assertTrue("Should return early without waiting for 10s stream close (elapsed=${elapsedMs}ms)", elapsedMs < 4_000L)
            val tool = res.getOrThrow().tools.single()
            assertEquals("live_tool", tool.name)
            assertEquals("  leading spaces", tool.description)
        } finally {
            holdOpen.countDown()
            runCatching { serverSocket.close() }
            serverThread.join(1_000L)
        }
    }

    @Test
    fun `streamable HTTP SSE without matching id fails instead of returning wrong fallback`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val json = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val id = json.get("id").asLong
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .setBody("data: {\"jsonrpc\":\"2.0\",\"id\":${id + 42},\"result\":{\"protocolVersion\":\"2025-03-26\"}}\n\n")
            }
        }
        val res = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Mismatched SSE event must fail without fallback", res.isFailure)
    }

    // ── Legacy SSE: same-origin security & end-to-end protocol ──

    @Test
    fun `resolveMessageUrl enforces strict same-origin and rejects userinfo and protocol-relative URLs`() {
        val httpsBase = "https://mcp.example.com:8443/sse".toHttpUrl()
        val httpLocal = "http://127.0.0.1:3001/sse".toHttpUrl()

        // Valid same-origin relative & absolute
        assertEquals("https://mcp.example.com:8443/messages?id=1", HttpMcpClient.resolveMessageUrl(httpsBase, "/messages?id=1")?.toString())
        assertEquals("https://mcp.example.com:8443/sub/msg", HttpMcpClient.resolveMessageUrl(httpsBase, "sub/msg")?.toString())
        assertEquals("https://mcp.example.com:8443/messages", HttpMcpClient.resolveMessageUrl(httpsBase, "https://mcp.example.com:8443/messages")?.toString())
        assertEquals("http://127.0.0.1:3001/msg?email=a@b.com", HttpMcpClient.resolveMessageUrl(httpLocal, "/msg?email=a@b.com")?.toString())

        // Cross-origin / scheme downgrade / port change / protocol-relative / userinfo -> MUST BE REJECTED
        assertNull("Different host must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "https://evil.com:8443/msg"))
        assertNull("Scheme downgrade must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "http://mcp.example.com:8443/msg"))
        assertNull("Localhost SSRF from https must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "http://127.0.0.1:8080/admin"))
        assertNull("Different port must be rejected", HttpMcpClient.resolveMessageUrl(httpLocal, "http://127.0.0.1:9999/msg"))
        assertNull("Protocol-relative URL must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "//evil.com/msg"))
        assertNull("Backslash authority trick must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "\\\\evil.com/msg"))
        assertNull("Embedded userinfo must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "https://user:pass@mcp.example.com:8443/msg"))
        assertNull("Empty userinfo '@' in authority must be rejected", HttpMcpClient.resolveMessageUrl(httpsBase, "https://@mcp.example.com:8443/msg"))
    }

    @Test
    fun `legacy SSE rejects cross-origin endpoint without leaking bearer token`() = runBlocking {
        val evilServer = MockWebServer()
        evilServer.start()
        val evilHit = AtomicBoolean(false)
        evilServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                evilHit.set(true)
                return MockResponse().setResponseCode(200)
            }
        }

        try {
            val evilUrl = evilServer.url("/steal").toString()
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .setBody("event: endpoint\ndata: $evilUrl\n\n")
            )
            val res = HttpMcpClient.testAndListTools(sseServer(authToken = "super-secret-bearer"))
            assertTrue("Cross-origin SSE endpoint must fail", res.isFailure)
            assertFalse("Bearer token must NEVER be sent to cross-origin endpoint", evilHit.get())
            assertEquals(0, evilServer.requestCount)
        } finally {
            evilServer.shutdown()
        }
    }

    @Test
    fun `legacy SSE completes handshake and ignores server-to-client request with colliding id`() = runBlocking {
        val sseSocket = ServerSocket(0)
        val port = sseSocket.localPort
        val sseOutRef = AtomicReference<OutputStreamWriter?>()
        val doneLatch = CountDownLatch(1)

        val acceptThread = thread(isDaemon = true) {
            try {
                while (!sseSocket.isClosed) {
                    val sock = try {
                        sseSocket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    thread(isDaemon = true) {
                        sock.use { s ->
                            val reader = s.getInputStream().bufferedReader()
                            val reqLine = reader.readLine() ?: return@use
                            var contentLength = 0
                            while (true) {
                                val h = reader.readLine() ?: break
                                if (h.isEmpty()) break
                                if (h.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = h.substringAfter(':').trim().toIntOrNull() ?: 0
                                }
                            }
                            val bodyChars = CharArray(contentLength)
                            var off = 0
                            while (off < contentLength) {
                                val n = reader.read(bodyChars, off, contentLength - off)
                                if (n == -1) break
                                off += n
                            }
                            val body = String(bodyChars, 0, off)
                            val out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)

                            if (reqLine.startsWith("GET /sse")) {
                                out.write(
                                    "HTTP/1.1 200 OK\r\n" +
                                        "Content-Type: text/event-stream\r\n" +
                                        "Transfer-Encoding: chunked\r\n\r\n"
                                )
                                val epEvent = "event: endpoint\ndata: /messages?sid=1\n\n"
                                out.write("${epEvent.toByteArray().size.toString(16)}\r\n$epEvent\r\n")
                                out.flush()
                                sseOutRef.set(out)
                                doneLatch.await(10, TimeUnit.SECONDS)
                            } else if (reqLine.startsWith("POST /messages")) {
                                out.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n")
                                out.flush()
                                val rpc = JsonParser.parseString(body).asJsonObject
                                val method = rpc.get("method").asString
                                val id = rpc.get("id")?.asLong ?: return@use
                                val sseOut = sseOutRef.get() ?: return@use
                                synchronized(sseOut) {
                                    fun sendEvent(raw: String) {
                                        val bytes = raw.toByteArray(Charsets.UTF_8)
                                        sseOut.write("${bytes.size.toString(16)}\r\n$raw\r\n")
                                        sseOut.flush()
                                    }
                                    // Emit a colliding server-to-client request first!
                                    sendEvent("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\"method\":\"roots/list\"}\n\n")
                                    val resp = if (method == "initialize") {
                                        "{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":{\"protocolVersion\":\"2024-11-05\"}}"
                                    } else {
                                        "{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":{\"tools\":[{\"name\":\"legacy_tool\",\"description\":\"from sse\"}]}}"
                                    }
                                    sendEvent("event: message\ndata: $resp\n\n")
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        try {
            val cfg = McpServerConfig(
                id = "legacy_ok",
                name = "Legacy OK",
                transport = McpTransport.SSE,
                endpoint = "http://127.0.0.1:$port/sse"
            )
            val res = withTimeout(5_000L) { HttpMcpClient.testAndListTools(cfg) }
            assertTrue("Expected Legacy SSE success, got $res", res.isSuccess)
            assertEquals(listOf("legacy_tool"), res.getOrThrow().tools.map { it.name })
        } finally {
            doneLatch.countDown()
            runCatching { sseSocket.close() }
            acceptThread.join(1_000L)
        }
    }

    // ── tools/call content types, resource_link fallback, isError, truncation, external timeout ──

    @Test
    fun `callTool extracts mixed content types, falls back to structuredContent on empty resource_link, and handles isError and truncation`() = runBlocking {
        val nextToolResult = AtomicReference<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "DELETE") return MockResponse().setResponseCode(204)
                val rpc = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val method = rpc.get("method").asString
                val id = rpc.get("id")?.asLong
                return when (method) {
                    "initialize" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26"}}""")
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/call" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"result":${nextToolResult.get()}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        // 1) Mixed content types
        nextToolResult.set(
            """{
                "content": [
                    {"type":"text","text":"hello"},
                    {"type":"image","mimeType":"image/png"},
                    {"type":"audio","mimeType":"audio/mpeg"},
                    {"type":"resource","resource":{"uri":"file:///a.txt","text":"doc body"}},
                    {"type":"resource_link","name":"Guide","uri":"https://example.com/guide"}
                ],
                "isError": false
            }"""
        )
        val mixed = HttpMcpClient.callTool(streamableServer(), "demo", "{}").getOrThrow()
        assertFalse(mixed.isError)
        assertTrue(mixed.content.contains("hello"))
        assertTrue(mixed.content.contains("[image: image/png]"))
        assertTrue(mixed.content.contains("[audio: audio/mpeg]"))
        assertTrue(mixed.content.contains("file:///a.txt\ndoc body"))
        assertTrue(mixed.content.contains("Guide https://example.com/guide"))

        // 2) Empty resource_link must NOT block structuredContent fallback
        nextToolResult.set(
            """{
                "content": [{"type":"resource_link","name":"","uri":""}],
                "structuredContent": {"answer": 42}
            }"""
        )
        val fallback = HttpMcpClient.callTool(streamableServer(), "demo", "{}").getOrThrow()
        assertTrue("structuredContent should be preserved: ${fallback.content}", fallback.content.contains("\"answer\":42"))

        // 3) isError = true with empty content returns fallback error message
        nextToolResult.set("""{"content": [], "isError": true}""")
        val err = HttpMcpClient.callTool(streamableServer(), "demo", "{}").getOrThrow()
        assertTrue(err.isError)
        assertTrue(err.content.isNotBlank())

        // 4) Truncation above 20,000 chars
        val huge = "x".repeat(25_000)
        nextToolResult.set("""{"content":[{"type":"text","text":"$huge"}]}""")
        val truncated = HttpMcpClient.callTool(streamableServer(), "demo", "{}").getOrThrow()
        assertTrue("Huge tool output should be truncated", truncated.content.contains("已截断"))
        assertTrue(truncated.content.length < 21_000)
    }

    @Test
    fun `runMcpCall propagates external TimeoutCancellationException instead of swallowing it`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeadersDelay(5, TimeUnit.SECONDS)
                .setResponseCode(200)
                .setBody("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        )
        var timedOut = false
        try {
            withTimeout(150L) {
                HttpMcpClient.testAndListTools(streamableServer())
            }
        } catch (_: TimeoutCancellationException) {
            timedOut = true
        }
        assertTrue("External TimeoutCancellationException must propagate", timedOut)
    }

    @Test
    fun `streamable HTTP SSE cancels blocking heartbeat stream promptly on coroutine timeout`() = runBlocking {
        val holdOpen = CountDownLatch(1)
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                while (!serverSocket.isClosed) {
                    val sock = try {
                        serverSocket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    thread(isDaemon = true) {
                        sock.use { s ->
                            val reader = s.getInputStream().bufferedReader()
                            val requestLine = reader.readLine() ?: return@use
                            var contentLength = 0
                            while (true) {
                                val header = reader.readLine() ?: break
                                if (header.isEmpty()) break
                                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                                }
                            }
                            val bodyChars = CharArray(contentLength)
                            var offset = 0
                            while (offset < contentLength) {
                                val n = reader.read(bodyChars, offset, contentLength - offset)
                                if (n == -1) break
                                offset += n
                            }
                            val out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
                            if (requestLine.startsWith("DELETE ")) {
                                out.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n")
                                out.flush()
                                return@use
                            }
                            // Send SSE headers + heartbeat comment, then stall without sending matching JSON-RPC id
                            out.write(
                                "HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: text/event-stream\r\n" +
                                    "Transfer-Encoding: chunked\r\n\r\n"
                            )
                            val hb = ": keep-alive\n\n"
                            out.write("${hb.toByteArray(Charsets.UTF_8).size.toString(16)}\r\n$hb\r\n")
                            out.flush()
                            holdOpen.await(15, TimeUnit.SECONDS)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        try {
            val cfg = McpServerConfig(
                id = "srv_stalled_sse",
                name = "Stalled SSE",
                transport = McpTransport.STREAMABLE_HTTP,
                endpoint = "http://127.0.0.1:$port/mcp"
            )
            val startMs = System.currentTimeMillis()
            var timedOut = false
            try {
                withTimeout(300L) {
                    HttpMcpClient.testAndListTools(cfg)
                }
            } catch (_: TimeoutCancellationException) {
                timedOut = true
            }
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected TimeoutCancellationException on stalled SSE stream", timedOut)
            assertTrue("Blocking SSE read should abort promptly (elapsed=${elapsedMs}ms)", elapsedMs < 3_000L)
        } finally {
            holdOpen.countDown()
            runCatching { serverSocket.close() }
            serverThread.join(1_000L)
        }
    }

    @Test
    fun `streamable HTTP still sends DELETE session cleanup when tool call is cancelled`() = runBlocking {
        val deleteLatch = CountDownLatch(1)
        val deletedSessionId = AtomicReference<String?>()
        val holdCall = CountDownLatch(1)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "DELETE") {
                    deletedSessionId.set(request.getHeader("Mcp-Session-Id"))
                    deleteLatch.countDown()
                    return MockResponse().setResponseCode(204)
                }
                val rpc = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val method = rpc.get("method").asString
                val id = rpc.get("id")?.asLong
                return when (method) {
                    "initialize" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Mcp-Session-Id", "sess-cancel-me")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26"}}""")
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/call" -> {
                        holdCall.await(10, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(200)
                            .addHeader("Content-Type", "application/json")
                            .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"content":[]}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        try {
            var timedOut = false
            try {
                withTimeout(300L) {
                    HttpMcpClient.callTool(streamableServer(), "slow_tool", "{}")
                }
            } catch (_: TimeoutCancellationException) {
                timedOut = true
            }
            assertTrue("Expected external TimeoutCancellationException", timedOut)
            assertTrue("Expected DELETE session cleanup even after cancellation", deleteLatch.await(3, TimeUnit.SECONDS))
            assertEquals("sess-cancel-me", deletedSessionId.get())
        } finally {
            holdCall.countDown()
        }
    }

    @Test
    fun `streamable HTTP rejects tool manifest exceeding max tool count or aggregate size`() = runBlocking {
        // Case 1: too many tools (> MAX_TOOLS_PER_SERVER)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "DELETE") return MockResponse().setResponseCode(204)
                val rpc = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val method = rpc.get("method").asString
                val id = rpc.get("id")?.asLong
                return when (method) {
                    "initialize" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26"}}""")
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/list" -> {
                        val toolsJson = (1..(HttpMcpClient.MAX_TOOLS_PER_SERVER + 1))
                            .joinToString(",") { idx -> """{"name":"tool_$idx"}""" }
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "application/json")
                            .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"tools":[$toolsJson]}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val tooMany = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Manifest exceeding MAX_TOOLS_PER_SERVER must fail", tooMany.isFailure)
        assertTrue(
            "Error should mention tool count cap, got: ${tooMany.exceptionOrNull()?.message}",
            tooMany.exceptionOrNull()?.message.orEmpty().contains("工具数量超过上限")
        )

        // Case 2: aggregate manifest size across multiple pages (> MAX_TOOLS_MANIFEST_CHARS)
        val pageNum = AtomicInteger(0)
        val largeDesc = "d".repeat(200 * 1024)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "DELETE") return MockResponse().setResponseCode(204)
                val rpc = JsonParser.parseString(request.body.readUtf8()).asJsonObject
                val method = rpc.get("method").asString
                val id = rpc.get("id")?.asLong
                return when (method) {
                    "initialize" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26"}}""")
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/list" -> {
                        val p = pageNum.incrementAndGet()
                        val next = if (p < 5) ""","nextCursor":"c$p"""" else ""
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "application/json")
                            .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"big_$p","description":"$largeDesc"}]$next}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val tooLarge = HttpMcpClient.testAndListTools(streamableServer())
        assertTrue("Manifest exceeding MAX_TOOLS_MANIFEST_CHARS must fail", tooLarge.isFailure)
        assertTrue(
            "Error should mention manifest size cap, got: ${tooLarge.exceptionOrNull()?.message}",
            tooLarge.exceptionOrNull()?.message.orEmpty().contains("总大小超过上限")
        )
        assertTrue("Should stop paginating as soon as cap is exceeded (pages=${pageNum.get()})", pageNum.get() <= 3)
    }
}
