@file:Suppress("USELESS_IS_CHECK")
package com.hwb.aianswerer.api.search

import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.WebSearchWebsites
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class WebSearchInfraTest {

    private fun createConfig(id: String, apiHost: String = "https://api.example.com"): LocalWebSearchConfig {
        return LocalWebSearchConfig(
            id = id, name = id,
            apiHost = apiHost, url = "",
            requiresApiKey = true, requiresHost = false,
            supportsBasicAuth = false, websites = null
        )
    }

    // ═══ WebSearchClientFactory ═══

    @Test
    fun `WebSearchClientFactory - tavily返回TavilySearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("tavily"))
        assertTrue(provider is TavilySearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - zhipu返回ZhipuSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("zhipu"))
        assertTrue(provider is ZhipuSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - bocha返回BochaSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("bocha"))
        assertTrue(provider is BochaSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - exa返回ExaSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("exa"))
        assertTrue(provider is ExaSearchProvider)
    }
    @Test
    fun `WebSearchClientFactory - exa-mcp返回ExaMCPSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("exa-mcp"))
        assertTrue(provider is ExaMCPSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - querit返回QueritSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("querit"))
        assertTrue(provider is QueritSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - firecrawl返回FirecrawlSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("firecrawl"))
        assertTrue(provider is FirecrawlSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - deepseek返回DeepSeekSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("deepseek"))
        assertTrue(provider is DeepSeekSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - searxng返回SearXNGSProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("searxng"))
        assertTrue(provider is SearXNGSProvider)
    }

    @Test
    fun `WebSearchClientFactory - local_google返回LocalGoogleSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("local-google"))
        assertTrue(provider is LocalGoogleSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - local_bing返回LocalBingSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("local-bing"))
        assertTrue(provider is LocalBingSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - local_baidu返回LocalBaiduSearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("local-baidu"))
        assertTrue(provider is LocalBaiduSearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - 未知id降级为TavilySearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig("unknown-provider"))
        assertTrue(provider is TavilySearchProvider)
    }

    @Test
    fun `WebSearchClientFactory - 空id也降级为TavilySearchProvider`() {
        val provider = WebSearchClientFactory.create(createConfig(""))
        assertTrue(provider is TavilySearchProvider)
    }

    @Suppress("SENSELESS_COMPARISON")
    @Test
    fun `WebSearchClientFactory - 返回的provider都是BaseWebSearchProvider子类`() {
        listOf("tavily", "zhipu", "bocha", "exa", "exa-mcp", "querit", "firecrawl", "deepseek", "searxng", "local-google", "local-bing", "local-baidu").forEach { id ->
            val provider = WebSearchClientFactory.create(createConfig(id))
            assertTrue("$id 不是 BaseWebSearchProvider 的子类", provider is BaseWebSearchProvider)
        }
    }

    // ═══ ExaMCPSearchProvider 真实 MCP 协议 ═══

    @Test
    fun `ExaMCPSearchProvider - JSON 响应执行 initialize 握手并解析工具调用结果`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Mcp-Session-Id", "sess-123")
                .setBody("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"exa"}}}""")
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"jsonrpc":"2.0","id":2,"result":{"content":[{"type":"text","text":"{\"results\":[{\"title\":\"T1\",\"url\":\"https://a.com\",\"text\":\"s1\"},{\"title\":\"T2\",\"url\":\"https://b.com\",\"text\":\"s2\"}]}"}]}}""")
        )
        server.start()
        val provider = ExaMCPSearchProvider(createConfig("exa-mcp", apiHost = server.url("/").toString().trimEnd('/')))
        val results = provider.search("光合作用", 2)
        server.shutdown()

        assertEquals(2, results.size)
        assertEquals("T1", results[0].title)
        assertEquals("https://b.com", results[1].url)

        val req1 = server.takeRequest()
        val req2 = server.takeRequest()
        val req1Body = req1.body.readUtf8()
        val req2Body = req2.body.readUtf8()
        assertTrue(req1Body.contains("\"method\":\"initialize\""))
        assertEquals("sess-123", req2.getHeader("Mcp-Session-Id"))
        assertTrue(req2Body.contains("\"name\":\"web_search\""))
        assertTrue(req2Body.contains("光合作用"))
    }

    @Test
    fun `ExaMCPSearchProvider - SSE 流响应同样解析`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"))
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream")
                .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"results\\\":[{\\\"title\\\":\\\"SSE1\\\",\\\"url\\\":\\\"https://s.com\\\",\\\"text\\\":\\\"x\\\"}]}\"}]}}\n\n")
        )
        server.start()
        val provider = ExaMCPSearchProvider(createConfig("exa-mcp", apiHost = server.url("/").toString().trimEnd('/')))
        val results = provider.search("测试", 1)
        server.shutdown()

        assertEquals(1, results.size)
        assertEquals("SSE1", results[0].title)
    }

    @Test
    fun `ExaMCPSearchProvider - MCP 错误返回空列表不崩溃`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"jsonrpc\":\"2.0\",\"id\":2,\"error\":{\"code\":-32602,\"message\":\"bad args\"}}"))
        server.start()
        val provider = ExaMCPSearchProvider(createConfig("exa-mcp", apiHost = server.url("/").toString().trimEnd('/')))
        val results = provider.search("x", 1)
        server.shutdown()

        assertTrue(results.isEmpty())
    }

    // ═══ FirecrawlSearchProvider ═══

    @Test
    fun `FirecrawlSearchProvider - 发送 v2 search 请求不附带 scrapeOptions 并解析 data web 结果`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"success":true,"data":{"web":[
                        {"title":" Firecrawl Title ","url":"https://firecrawl.example/result","description":"Native Description","markdown":"Scraped Markdown Content"},
                        {"title":"Markdown Fallback","url":"https://firecrawl.example/md","markdown":"Only Markdown"}
                    ]}}"""
                )
            )
            server.start()
            val cfg = createConfig("firecrawl", apiHost = server.url("/").toString().trimEnd('/'))
                .copy(requiresApiKey = false, apiKeyOptional = true, apiKey = "fc-key")
            val results = FirecrawlSearchProvider(cfg).search("  光合作用  ", 3)

            assertEquals(2, results.size)
            assertEquals("Firecrawl Title", results[0].title)
            assertEquals("https://firecrawl.example/result", results[0].url)
            assertEquals("Native Description", results[0].snippet)
            assertEquals("Only Markdown", results[1].snippet)

            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("/v2/search", req.path)
            assertEquals("Bearer fc-key", req.getHeader("Authorization"))
            val body = req.body.readUtf8()
            assertTrue(body.contains("\"query\":\"光合作用\""))
            assertTrue(body.contains("\"limit\":3"))
            assertFalse("default search should not send scrapeOptions", body.contains("scrapeOptions"))
        }
    }

    @Test
    fun `FirecrawlSearchProvider - 自建免鉴权不发送 Authorization，官方默认 Host 缺 Key 时直接返回空列表`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"success":true,"data":{"web":[{"title":"T","url":"https://a.com","description":"Desc"}]}}""")
            )
            server.start()
            val selfHosted = createConfig("firecrawl", apiHost = server.url("/").toString().trimEnd('/'))
                .copy(requiresApiKey = false, apiKeyOptional = true, apiKey = "  ")
            val results = FirecrawlSearchProvider(selfHosted).search("q", 1)

            assertEquals(1, results.size)
            assertEquals("Desc", results[0].snippet)
            assertNull(server.takeRequest().getHeader("Authorization"))
        }

        // Official Firecrawl cloud endpoint without API key must not issue unauthenticated request
        val officialNoKey = createConfig("firecrawl", apiHost = "https://api.firecrawl.dev")
            .copy(requiresApiKey = false, apiKeyOptional = true, apiKey = "")
        assertTrue(FirecrawlSearchProvider(officialNoKey).search("q", 1).isEmpty())
    }

    @Test
    fun `FirecrawlSearchProvider - 查询按 500 码点截断不拆开 emoji 代理对且空白查询不发请求`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true,"data":{"web":[]}}"""))
            server.start()
            val cfg = createConfig("firecrawl", apiHost = server.url("/").toString().trimEnd('/'))
                .copy(requiresApiKey = false, apiKeyOptional = true, apiKey = "fc-key")

            assertTrue(FirecrawlSearchProvider(cfg).search("   \t\n ", 3).isEmpty())
            assertEquals(0, server.requestCount)

            val query = "搜".repeat(499) + "\uD83D\uDE00" + "尾部超长内容"
            FirecrawlSearchProvider(cfg).search(query, 200)

            val body = server.takeRequest().body.readUtf8()
            val json = com.google.gson.JsonParser.parseString(body).asJsonObject
            val sent = json.get("query").asString
            assertEquals("搜".repeat(499) + "\uD83D\uDE00", sent)
            assertEquals(500, sent.codePointCount(0, sent.length))
            assertEquals(100, json.get("limit").asInt)
        }
    }

    @Test
    fun `FirecrawlSearchProvider - 响应前部含无效元素时惰性过滤仍返回满额有效条目`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"success":true,"data":{"web":[null,"bad",123,{"title":"A","url":"https://a.com","description":"da"},{"title":"B","url":"https://b.com","description":"db"},{"title":"C","url":"https://c.com","description":"dc"}]}}"""
                )
            )
            server.start()
            val cfg = createConfig("firecrawl", apiHost = server.url("/").toString().trimEnd('/'))
                .copy(requiresApiKey = false, apiKeyOptional = true)
            val results = FirecrawlSearchProvider(cfg).search("q", 2)

            assertEquals(listOf("A", "B"), results.map { it.title })
        }
    }

    @Test
    fun `FirecrawlSearchProvider - success=false、data 畸形与非布尔 success 均安全处理`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cfg = createConfig("firecrawl", apiHost = server.url("/").toString().trimEnd('/'))
                .copy(requiresApiKey = false, apiKeyOptional = true)

            val emptyBodies = listOf(
                """{"success":false,"error":"Unauthorized: invalid token"}""",
                """{"success":true,"data":null}""",
                """{"success":true,"data":[]}""",
                """{"success":true,"data":{"web":null}}""",
                """{"success":true,"data":{"web":{"title":"not-array"}}}""",
                """{"success":true}"""
            )
            emptyBodies.forEach { body ->
                server.enqueue(MockResponse().setResponseCode(200).setBody(body))
                val results = FirecrawlSearchProvider(cfg).search("q", 1)
                assertTrue("body=$body 应返回空列表", results.isEmpty())
            }

            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"success":"ok","data":{"web":[{"title":"T","url":"https://a.com","description":"D"}]}}""")
            )
            val nonBoolSuccess = FirecrawlSearchProvider(cfg).search("q", 1)
            assertEquals(1, nonBoolSuccess.size)
            assertEquals("D", nonBoolSuccess[0].snippet)
        }
    }

    // ═══ DeepSeekSearchProvider ═══

    @Test
    fun `DeepSeekSearchProvider - 发送 tools search 请求并按 content summary snippet 优先级解析`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"results":[
                        {"title":" Long Summary ","url":"https://a.com","summary":"DeepSeek Summary","snippet":"short"},
                        {"title":"Content First","url":"https://b.com","content":"Full Content","summary":"DeepSeek Summary","snippet":"short"},
                        {"title":" Snippet Only ","url":"https://c.com","snippet":"DeepSeek Snippet","date":null,"site_name":null}
                    ]}"""
                )
            )
            server.start()
            val cfg = createConfig("deepseek", apiHost = server.url("/").toString().trimEnd('/')).copy(apiKey = "ds-key")
            val results = DeepSeekSearchProvider(cfg).search("DeepSeek V4 release", 5)

            assertEquals(3, results.size)
            assertEquals("Long Summary", results[0].title)
            assertEquals("DeepSeek Summary", results[0].snippet)
            assertEquals("Full Content", results[1].snippet)
            assertEquals("Snippet Only", results[2].title)
            assertEquals("DeepSeek Snippet", results[2].snippet)

            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("/v1/tools/search", req.path)
            assertEquals("Bearer ds-key", req.getHeader("Authorization"))
            assertEquals("application/json", req.getHeader("Accept"))
            val body = req.body.readUtf8()
            assertTrue(body.contains("DeepSeek V4 release"))
            assertTrue(body.contains("\"count\":5"))
        }
    }

    @Test
    fun `DeepSeekSearchProvider - 查询截断到 128 码点不拆开 emoji、count 上限 50 且空白查询不发请求`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
            server.start()
            val cfg = createConfig("deepseek", apiHost = server.url("/").toString().trimEnd('/')).copy(apiKey = "ds-key")

            assertTrue(DeepSeekSearchProvider(cfg).search("   ", 3).isEmpty())
            assertEquals(0, server.requestCount)

            DeepSeekSearchProvider(cfg).search("搜".repeat(200), 999)
            val body1 = server.takeRequest().body.readUtf8()
            assertTrue(body1.contains("\"count\":50"))
            assertFalse(body1.contains("搜".repeat(129)))
            assertTrue(body1.contains("搜".repeat(128)))

            val emojiQuery = "搜".repeat(127) + "\uD83D\uDE00" + "尾部"
            DeepSeekSearchProvider(cfg).search(emojiQuery, 1)
            val body2 = server.takeRequest().body.readUtf8()
            val sent = com.google.gson.JsonParser.parseString(body2).asJsonObject.get("query").asString
            assertEquals("搜".repeat(127) + "\uD83D\uDE00", sent)
            assertEquals(128, sent.codePointCount(0, sent.length))
        }
    }

    @Test
    fun `DeepSeekSearchProvider - maxResults 小于等于 0 按 1 请求且前部无效元素不占用名额`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cfg = createConfig("deepseek", apiHost = server.url("/").toString().trimEnd('/')).copy(apiKey = "ds-key")

            val resultsJson = """{"results":[null,"invalid",{"title":"A","url":"https://a.com","content":"a"},{"title":"B","url":"https://b.com","content":"b"}]}"""
            listOf(0, -5).forEach { maxResults ->
                server.enqueue(MockResponse().setResponseCode(200).setBody(resultsJson))
                val results = DeepSeekSearchProvider(cfg).search("q", maxResults)
                assertEquals(1, results.size)
                assertEquals("A", results[0].title)
                val body = server.takeRequest().body.readUtf8()
                assertTrue("maxResults=$maxResults 应按 count=1 请求，实际: $body", body.contains("\"count\":1"))
            }

            server.enqueue(MockResponse().setResponseCode(200).setBody(resultsJson))
            val twoValid = DeepSeekSearchProvider(cfg).search("q", 2)
            assertEquals(listOf("A", "B"), twoValid.map { it.title })
        }
    }

    @Test
    fun `DeepSeekSearchProvider - results 畸形或返回 error 时安全返回空列表`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cfg = createConfig("deepseek", apiHost = server.url("/").toString().trimEnd('/')).copy(apiKey = "ds-key")
            listOf(
                """{"results":null}""",
                """{"results":{"list":[]}}""",
                """{}""",
                """{"error":["bad"],"results":[]}"""
            ).forEach { body ->
                server.enqueue(MockResponse().setResponseCode(200).setBody(body))
                val results = DeepSeekSearchProvider(cfg).search("q", 1)
                assertTrue("body=$body 应返回空列表", results.isEmpty())
            }
        }
    }

    @Test
    fun `capSearchSnippet - 超长截断且不拆开 emoji 代理对`() {
        assertEquals("short", capSearchSnippet("short"))
        val text = "a".repeat(999) + "\uD83D\uDE00" + "b"
        val capped = capSearchSnippet(text)
        assertEquals("a".repeat(999) + "…", capped)
    }

    // ═══ LocalSearchProvider 子类验证 ═══

    @Suppress("SENSELESS_COMPARISON")
    @Test
    fun `LocalGoogleSearchProvider - 类型继承`() {
        val config = createConfig("local-google", apiHost = "https://www.google.com")
        val provider = LocalGoogleSearchProvider(config)
        assertTrue(provider is LocalSearchProvider)
        assertTrue(provider is BaseWebSearchProvider)
    }

    @Suppress("SENSELESS_COMPARISON")
    @Test
    fun `LocalBingSearchProvider - 类型继承`() {
        val config = createConfig("local-bing", apiHost = "https://www.bing.com")
        val provider = LocalBingSearchProvider(config)
        assertTrue(provider is LocalSearchProvider)
        assertTrue(provider is BaseWebSearchProvider)
    }

    @Suppress("SENSELESS_COMPARISON")
    @Test
    fun `LocalBaiduSearchProvider - 类型继承`() {
        val config = createConfig("local-baidu", apiHost = "https://www.baidu.com")
        val provider = LocalBaiduSearchProvider(config)
        assertTrue(provider is LocalSearchProvider)
        assertTrue(provider is BaseWebSearchProvider)
    }

    // ═══ LocalWebSearchConfig 构造 ═══

    @Test
    fun `LocalWebSearchConfig - 最小构造`() {
        val config = LocalWebSearchConfig(
            id = "test", name = "测试",
            apiHost = "https://test.com", url = "",
            requiresApiKey = false, requiresHost = false,
            supportsBasicAuth = false, websites = null
        )
        assertEquals("test", config.id)
        assertFalse(config.requiresApiKey)
        assertEquals("", config.apiKey)
        assertFalse(config.enabled)
    }

    @Test
    fun `LocalWebSearchConfig - 启用状态和各种配置`() {
        val websites = WebSearchWebsites(official = "https://official.com", apiKey = "https://api-key.com")
        val config = LocalWebSearchConfig(
            id = "tavily", name = "Tavily",
            apiHost = "https://api.tavily.com", url = "",
            requiresApiKey = true, requiresHost = false,
            supportsBasicAuth = false, websites = websites,
            apiKey = "sk-xxx", enabled = true,
            customApiHost = null,
            basicAuthUsername = "user", basicAuthPassword = "pass"
        )
        assertTrue(config.enabled)
        assertEquals("sk-xxx", config.apiKey)
        assertEquals("user", config.basicAuthUsername)
        assertEquals("pass", config.basicAuthPassword)
        assertNotNull(config.websites)
        assertEquals("https://api-key.com", config.websites!!.apiKey)
    }
}
