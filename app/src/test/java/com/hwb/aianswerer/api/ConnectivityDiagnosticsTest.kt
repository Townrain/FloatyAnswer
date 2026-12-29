package com.hwb.aianswerer.api

import com.hwb.aianswerer.api.search.WebSearchDiagnostics
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
}
