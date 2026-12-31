package com.hwb.aianswerer.api

import com.hwb.aianswerer.api.search.WebSearchDiagnostics
import com.hwb.aianswerer.api.search.WebSearchToolExecutor
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpClient
import com.hwb.aianswerer.mcp.McpHandshakeResult
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpToolCallResult
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.mcp.UnimplementedMcpClient
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.WebSearchStorage
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException

/**
 * 统一连通性诊断（[OpenAIDiagnostics.probeEndpoint] 与 [WebSearchDiagnostics.testConnectivity]）回归测试：
 * - 验证 OpenAI/VLM 端点路径规范化、鉴权头与禁止重定向
 * - 验证 Exa / 智谱 / Bocha / Querit / SearXNG / ExaMCP 等搜索源协议与业务错误码校验
 */
class ConnectivityDiagnosticsTest {

    private lateinit var server: MockWebServer
    private lateinit var redirectTarget: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        redirectTarget = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        redirectTarget.shutdown()
    }

    private fun baseUrl(): String = server.url("").toString().trimEnd('/')

    private fun searchConfig(
        id: String,
        name: String = id,
        apiHost: String = baseUrl(),
        url: String = "",
        requiresApiKey: Boolean = true,
        requiresHost: Boolean = false,
        supportsBasicAuth: Boolean = false,
        apiKey: String = "test-key",
        basicAuthUsername: String = "",
        basicAuthPassword: String = ""
    ) = LocalWebSearchConfig(
        id = id,
        name = name,
        apiHost = apiHost,
        url = url,
        requiresApiKey = requiresApiKey,
        requiresHost = requiresHost,
        supportsBasicAuth = supportsBasicAuth,
        websites = null,
        apiKey = apiKey,
        enabled = true,
        customApiHost = null,
        basicAuthUsername = basicAuthUsername,
        basicAuthPassword = basicAuthPassword
    )

    // ── OpenAIDiagnostics.resolveEndpointUrl & probeEndpoint ──

    @Test
    fun `resolveEndpointUrl strips chat completions path cleanly`() {
        assertEquals(
            "https://api.openai.com/v1/models",
            OpenAIDiagnostics.resolveEndpointUrl("https://api.openai.com/v1/chat/completions", "/models")
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/models",
            OpenAIDiagnostics.resolveEndpointUrl("https://open.bigmodel.cn/api/paas/v4/chat/completions", "/models")
        )
        assertEquals(
            "https://api.example.com/v1/models",
            OpenAIDiagnostics.resolveEndpointUrl("https://api.example.com/v1/", "/models")
        )
    }

    @Test
    fun `probeEndpoint sends bearer auth and succeeds on 200`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val url = server.url("/v1/chat/completions").toString()

        val result = OpenAIDiagnostics.probeEndpoint(OkHttpClient(), url, "sk-secret", "/models")

        assertTrue("expected success but got $result", result.isSuccess)
        assertTrue((result.getOrNull() ?: 0L) >= 1L)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/v1/models", req.path)
        assertEquals("Bearer sk-secret", req.getHeader("Authorization"))
    }

    @Test
    fun `probeEndpoint blocks HTTP redirects to protect credentials`() = runBlocking {
        redirectTarget.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", redirectTarget.url("/steal").toString())
        )
        val url = server.url("/v1/chat/completions").toString()

        val result = OpenAIDiagnostics.probeEndpoint(OkHttpClient(), url, "sk-secret", "/models")

        assertTrue("redirect must fail", result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("302"))
        assertEquals("redirect target must never be contacted", 0, redirectTarget.requestCount)
    }

    // ── WebSearchDiagnostics.testConnectivity ──

    @Test
    fun `exa probe uses x-api-key header instead of Authorization Bearer`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))

        val result = WebSearchDiagnostics.testConnectivity(searchConfig(id = "exa", apiKey = "exa-secret"))

        assertTrue("expected success but got $result", result.isSuccess)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/search", req.path)
        assertEquals("exa-secret", req.getHeader("x-api-key"))
        assertNull("Exa must not send Authorization Bearer", req.getHeader("Authorization"))
        assertTrue(req.body.readUtf8().contains("numResults"))
    }

    @Test
    fun `zhipu probe sends search_query payload and surfaces JSON error`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"error":{"code":"1001","message":"invalid api key"}}""")
        )

        val result = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "zhipu", apiHost = "${baseUrl()}/api/paas/v4/web_search", apiKey = "zp-key")
        )

        assertTrue("expected business error failure", result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("invalid api key"))
        val req = server.takeRequest()
        assertEquals("/api/paas/v4/web_search", req.path)
        assertEquals("Bearer zp-key", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("search_query"))
        assertTrue(body.contains("search_std"))
    }

    @Test
    fun `bocha probe rejects HTTP 200 with non-200 business code`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code":401,"msg":"unauthorized"}""")
        )

        val result = WebSearchDiagnostics.testConnectivity(searchConfig(id = "bocha", apiKey = "bocha-key"))

        assertTrue("expected failure on business code 401", result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("401"))
        val req = server.takeRequest()
        assertEquals("/v1/web-search", req.path)
    }

    @Test
    fun `querit probe rejects HTTP 200 with non-200 error_code`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"error_code":403,"message":"forbidden"}""")
        )

        val result = WebSearchDiagnostics.testConnectivity(searchConfig(id = "querit", apiKey = "q-key"))

        assertTrue("expected failure on error_code 403", result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("403"))
        val req = server.takeRequest()
        assertEquals("/v1/search", req.path)
    }

    @Test
    fun `firecrawl probe requires key on official host, supports keyless self-hosted host, and surfaces success=false error`() = runBlocking {
        // Official Firecrawl cloud endpoint without API key must fail fast before network I/O
        val officialMissingKey = WebSearchDiagnostics.testConnectivity(
            searchConfig(
                id = "firecrawl",
                name = "Firecrawl",
                apiHost = "https://api.firecrawl.dev",
                requiresApiKey = false,
                apiKey = ""
            ).copy(apiKeyOptional = true)
        )
        assertTrue("official Firecrawl without key must fail", officialMissingKey.isFailure)
        assertTrue(officialMissingKey.exceptionOrNull()?.message.orEmpty().contains("API Key"))
        assertEquals(0, server.requestCount)

        // Authenticated request sends Bearer header and omits scrapeOptions
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true,"data":{"web":[]}}"""))
        val ok = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "fc-key").copy(apiKeyOptional = true)
        )
        assertTrue("expected firecrawl success but got $ok", ok.isSuccess)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v2/search", req.path)
        assertEquals("Bearer fc-key", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertFalse("probe should not request page scraping", body.contains("scrapeOptions"))
        assertFalse(body.contains("markdown"))

        // Self-hosted host (MockWebServer) allows blank key and omits Authorization header
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true,"data":{"web":[]}}"""))
        val selfHostedNoKey = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "  ").copy(apiKeyOptional = true)
        )
        assertTrue("expected self-hosted firecrawl success without key but got $selfHostedNoKey", selfHostedNoKey.isSuccess)
        assertNull(server.takeRequest().getHeader("Authorization"))

        // Business error with HTTP 200
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":false,"error":"Unauthorized: invalid token"}"""))
        val fail = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "bad-key").copy(apiKeyOptional = true)
        )
        assertTrue("expected failure on success=false", fail.isFailure)
        assertTrue(fail.exceptionOrNull()?.message.orEmpty().contains("invalid token"))
    }

    @Test
    fun `deepseek probe sends tools search request and validates results field`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))

        val ok = WebSearchDiagnostics.testConnectivity(searchConfig(id = "deepseek", apiKey = "ds-key"))
        assertTrue("expected deepseek success but got $ok", ok.isSuccess)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v1/tools/search", req.path)
        assertEquals("Bearer ds-key", req.getHeader("Authorization"))
        assertEquals("application/json", req.getHeader("Accept"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("query"))
        assertTrue(body.contains("count"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"not_results":[]}"""))
        val missingResults = WebSearchDiagnostics.testConnectivity(searchConfig(id = "deepseek", apiKey = "ds-key"))
        assertTrue("missing results field should fail", missingResults.isFailure)

        val missingKey = WebSearchDiagnostics.testConnectivity(searchConfig(id = "deepseek", apiKey = "  "))
        assertTrue("deepseek requires API key", missingKey.isFailure)
    }

    @Test
    fun `firecrawl and deepseek probes tolerate non-boolean success and non-string error payloads`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":"ok","data":{"web":[]}}"""))
        val nonBool = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "").copy(apiKeyOptional = true)
        )
        assertTrue("non-boolean success should not be treated as failure, got $nonBool", nonBool.isSuccess)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":false,"error":{"code":"unauthorized"}}"""))
        val objectError = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "k").copy(apiKeyOptional = true)
        )
        assertTrue(objectError.isFailure)
        assertEquals("""{"code":"unauthorized"}""", objectError.exceptionOrNull()?.message)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":false,"error":{}}"""))
        val emptyObjectError = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "k").copy(apiKeyOptional = true)
        )
        assertTrue(emptyObjectError.isFailure)
        assertEquals("Firecrawl 返回错误", emptyObjectError.exceptionOrNull()?.message)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"error":["bad","request"]}"""))
        val arrayError = WebSearchDiagnostics.testConnectivity(searchConfig(id = "deepseek", apiKey = "ds-key"))
        assertTrue(arrayError.isFailure)
        assertEquals("""["bad","request"]""", arrayError.exceptionOrNull()?.message)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"error":[]}"""))
        val emptyArrayError = WebSearchDiagnostics.testConnectivity(searchConfig(id = "deepseek", apiKey = "ds-key"))
        assertTrue(emptyArrayError.isFailure)
        assertEquals("DeepSeek 搜索返回错误", emptyArrayError.exceptionOrNull()?.message)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"error":{"message":"quota exceeded"}}"""))
        val objectMsg = WebSearchDiagnostics.testConnectivity(searchConfig(id = "deepseek", apiKey = "ds-key"))
        assertTrue(objectMsg.isFailure)
        assertEquals("quota exceeded", objectMsg.exceptionOrNull()?.message)
    }

    @Test
    fun `firecrawl probe rejects 200 JSON without data web array`() = runBlocking {
        listOf("""{"ok":true}""", """{"success":true,"data":{}}""", """{"success":true}""").forEach { body ->
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            val result = WebSearchDiagnostics.testConnectivity(
                searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "").copy(apiKeyOptional = true)
            )
            assertTrue("body=$body should fail probe", result.isFailure)
            assertEquals("响应缺少 data.web 字段", result.exceptionOrNull()?.message)
            server.takeRequest()
        }
    }

    @Test
    fun `firecrawl and deepseek probes trim surrounding whitespace from api key`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true,"data":{"web":[]}}"""))
        val fc = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "firecrawl", requiresApiKey = false, apiKey = "  fc-key  ").copy(apiKeyOptional = true)
        )
        assertTrue("expected firecrawl success but got $fc", fc.isSuccess)
        assertEquals("Bearer fc-key", server.takeRequest().getHeader("Authorization"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
        val ds = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "deepseek", apiKey = "  ds-key  ")
        )
        assertTrue("expected deepseek success but got $ds", ds.isSuccess)
        assertEquals("Bearer ds-key", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `searxng probe sends GET with Basic Auth and rejects non-JSON HTML`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
        val cfg = searchConfig(
            id = "searxng",
            requiresApiKey = false,
            requiresHost = true,
            supportsBasicAuth = true,
            apiKey = "",
            basicAuthUsername = "alice",
            basicAuthPassword = "secret"
        )

        val ok = WebSearchDiagnostics.testConnectivity(cfg)
        assertTrue("expected SearXNG JSON success", ok.isSuccess)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/search?q=test&format=json&language=auto", req.path)
        assertEquals(Credentials.basic("alice", "secret", Charsets.UTF_8), req.getHeader("Authorization"))

        // Non-JSON HTML should fail clearly
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>not json</html>"))
        val htmlFail = WebSearchDiagnostics.testConnectivity(cfg)
        assertTrue("HTML response should fail JSON validation", htmlFail.isFailure)
    }

    @Test
    fun `exa-mcp probe performs JSON-RPC initialize and supports SSE responses`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\"}}\n\n")
        )
        val cfg = searchConfig(id = "exa-mcp", requiresApiKey = false, apiKey = "")

        val result = WebSearchDiagnostics.testConnectivity(cfg)

        assertTrue("expected MCP initialize SSE success but got $result", result.isSuccess)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertTrue(req.body.readUtf8().contains("\"method\":\"initialize\""))
        assertEquals("application/json, text/event-stream", req.getHeader("Accept"))
    }

    @Test
    fun `search api probe blocks redirects to prevent credential leakage`() = runBlocking {
        redirectTarget.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(307)
                .addHeader("Location", redirectTarget.url("/hijack").toString())
        )

        val result = WebSearchDiagnostics.testConnectivity(searchConfig(id = "tavily", apiKey = "tvly-secret"))

        assertTrue("redirect must be blocked", result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("307"))
        assertEquals("redirect target must never be contacted", 0, redirectTarget.requestCount)
    }

    @Test
    fun `validation fails fast without network when required credentials missing`() = runBlocking {
        val missingKey = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "tavily", requiresApiKey = true, apiKey = "   ")
        )
        assertTrue(missingKey.isFailure)
        assertEquals(0, server.requestCount)

        val missingHost = WebSearchDiagnostics.testConnectivity(
            searchConfig(id = "searxng", apiHost = "", requiresApiKey = false, requiresHost = true, apiKey = "")
        )
        assertTrue(missingHost.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `malformed API and local search URLs return failures without escaping the probe`() = runBlocking {
        val invalidApiHost = searchConfig(id = "tavily").copy(customApiHost = "localhost:8080")
        val invalidLocalUrl = searchConfig(
            id = "local-bing", apiHost = "", url = "bad-url?q=%s", requiresApiKey = false, apiKey = ""
        )

        assertTrue(WebSearchDiagnostics.testConnectivity(invalidApiHost).isFailure)
        assertTrue(WebSearchDiagnostics.testConnectivity(invalidLocalUrl).isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `local probe timeout returns a failure and caller timeout still cancels`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val request = Request.Builder().url(server.url("/search")).build()
        val client = OkHttpClient()

        val timedOut = WebSearchDiagnostics.executeProbe(client, request, timeoutMs = 100L) { _, _ -> null }
        assertTrue(timedOut.exceptionOrNull() is SocketTimeoutException)

        val callerTimeout = runCatching {
            withTimeout(100L) {
                WebSearchDiagnostics.executeProbe(client, request, timeoutMs = 5_000L) { _, _ -> null }
            }
        }
        assertTrue(callerTimeout.exceptionOrNull() is TimeoutCancellationException)
    }

    @Test
    fun `explicit search off overrides enabled global tools and provider in live execution`() = runBlocking {
        mockkObject(AppConfig, WebSearchStorage)
        try {
            every { AppConfig.getWebSearchProvider() } returns "关闭"
            every { WebSearchStorage.isSearchEnabled() } returns true
            every { WebSearchStorage.getEnabledProviders() } returns listOf(searchConfig(id = "tavily"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))

            assertFalse(WebSearchToolExecutor.isToolModeActive(supportsTools = true))
            assertEquals("", WebSearchToolExecutor.execute("sample search text"))
            assertEquals(0, server.requestCount)
        } finally {
            unmockkObject(AppConfig, WebSearchStorage)
        }
    }

    // ── Concurrency tests (model provider, web search, MCP) ──

    @Test
    fun `DynamicApiClient testConcurrency succeeds when all requests return 200 and fails on partial 429`() = runBlocking {
        repeat(3) {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"hi"}}]}"""))
        }
        val okRes = DynamicApiClient.testConcurrency(
            apiHost = baseUrl(),
            apiKey = "sk-test",
            modelName = "test-model",
            type = "openai",
            concurrency = 3
        )
        assertTrue("expected concurrency success but got $okRes", okRes.isSuccess)
        assertEquals(3, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[]}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("rate limit"))
        val failRes = DynamicApiClient.testConcurrency(
            apiHost = baseUrl(),
            apiKey = "sk-test",
            modelName = "test-model",
            type = "openai",
            concurrency = 2
        )
        assertTrue("expected failure on partial 429", failRes.isFailure)
        assertTrue(failRes.exceptionOrNull()?.message.orEmpty().contains("1/2"))
    }

    @Test
    fun `WebSearchDiagnostics testConcurrency runs N requests and reports partial failure`() = runBlocking {
        repeat(3) {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
        }
        val okRes = WebSearchDiagnostics.testConcurrency(searchConfig(id = "tavily"), concurrency = 3)
        assertTrue("expected search concurrency success but got $okRes", okRes.isSuccess)
        assertEquals(3, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("too many requests"))
        val failRes = WebSearchDiagnostics.testConcurrency(searchConfig(id = "tavily"), concurrency = 2)
        assertTrue("expected search concurrency failure", failRes.isFailure)
        assertTrue(failRes.exceptionOrNull()?.message.orEmpty().contains("1/2"))
    }

    @Test
    fun `McpRegistry testConcurrency respects unimplemented guard and fake client results`() = runBlocking {
        val srv = McpServerConfig(
            id = "mcp_test",
            name = "TestMCP",
            transport = McpTransport.STREAMABLE_HTTP,
            endpoint = "http://127.0.0.1:3005/mcp"
        )
        try {
            McpRegistry.registerClient(UnimplementedMcpClient)
            val unimpl = McpRegistry.testConcurrency(srv, concurrency = 2)
            assertTrue(unimpl.isFailure)
            assertTrue(unimpl.exceptionOrNull() is UnsupportedOperationException)

            McpRegistry.registerClient(object : McpClient {
                override val isImplemented: Boolean = true
                override suspend fun testAndListTools(server: McpServerConfig): Result<McpHandshakeResult> =
                    Result.success(McpHandshakeResult(emptyList(), latencyMs = 15L))
                override suspend fun callTool(
                    server: McpServerConfig,
                    toolName: String,
                    argumentsJson: String
                ): Result<McpToolCallResult> = Result.success(McpToolCallResult("ok", false))
            })
            val ok = McpRegistry.testConcurrency(srv, concurrency = 3)
            assertTrue("expected MCP concurrency success", ok.isSuccess)
        } finally {
            McpRegistry.resetClient()
        }
    }
}
