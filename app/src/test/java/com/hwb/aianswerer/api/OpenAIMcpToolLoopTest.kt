package com.hwb.aianswerer.api

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.api.search.WebSearchToolExecutor
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpClient
import com.hwb.aianswerer.mcp.McpHandshakeResult
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpToolCallResult
import com.hwb.aianswerer.mcp.McpToolDefinition
import com.hwb.aianswerer.mcp.McpToolExposure
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.models.FunctionSpec
import com.hwb.aianswerer.models.ToolSpec
import com.hwb.aianswerer.providers.ResolvedModelRoute
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class OpenAIMcpToolLoopTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OpenAIClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        val baseUrl = server.url("/v1/chat/completions").toString()
        mockkObject(AppConfig)
        mockkObject(MyApplication.Companion)
        mockkObject(Constants)
        mockkObject(WebSearchToolExecutor)
        mockkObject(McpServerStorage)

        every { AppConfig.resolveLlmRoute() } returns ResolvedModelRoute(
            "provider", "Provider", "openai", baseUrl, "test-key", "test-model", true, false
        )
        every { AppConfig.getLlmTemperature() } returns 0.2
        every { AppConfig.getReasoningEffort() } returns null

        val mockRes = mockk<android.content.res.Resources>(relaxed = true) {
            every { getString(any<Int>()) } returns "mocked_message"
            every { getString(any<Int>(), any<Any>()) } returns "mocked_formatted"
        }
        every { MyApplication.getString(any<Int>()) } returns "mocked_message"
        every { MyApplication.getString(any<Int>(), any()) } returns "mocked_formatted"
        every { MyApplication.getAppContext() } returns mockk(relaxed = true)
        every { Constants.getPromptResources() } returns mockRes
        every { WebSearchToolExecutor.isToolModeActive(any()) } returns false
        every { McpServerStorage.getToolPolicy() } returns McpToolPolicy.AUTO
        every { McpServerStorage.getEnabledServers() } returns emptyList()

        client = OpenAIClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
        McpRegistry.resetClient()
        unmockkObject(AppConfig, MyApplication.Companion, Constants, WebSearchToolExecutor, McpServerStorage)
    }

    private fun sse(json: String, done: Boolean = true): String =
        "data: $json" + if (done) "\n\ndata: [DONE]\n" else "\n"

    private fun answerDelta(answer: String) =
        sse("{\"choices\":[{\"delta\":{\"content\":\"{\\\"question\\\":\\\"Q\\\",\\\"answer\\\":\\\"$answer\\\",\\\"questionType\\\":\\\"选择题\\\"}\"}}]}")

    private fun sampleMcpServer(toolName: String = "get_time") = McpServerConfig(
        id = "kb1",
        name = "LocalKB",
        transport = McpTransport.STREAMABLE_HTTP,
        endpoint = "http://127.0.0.1:3001/mcp",
        enabled = true,
        tools = listOf(McpToolDefinition(name = toolName, description = "Lookup KB", enabled = true))
    )

    private fun webSearchSpec() = ToolSpec(
        function = FunctionSpec(
            name = "web_search",
            description = "Search web",
            parameters = JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject().apply {
                    add("query", JsonObject().apply { addProperty("type", "string") })
                })
                add("required", JsonArray().apply { add("query") })
            }
        )
    )

    // ── OpenAIStreamParser tests: zero-arg tool call & space-only chunk ──

    @Test
    fun `stream parser preserves zero-arg tool calls and space-only argument chunks`() = runBlocking {
        val streamBody = listOf(
            // Tool 0: zero-arg tool call with empty string arguments ""
            sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_zero","function":{"name":"mcp__get_time","arguments":""}}]}}]}""", done = false),
            // Tool 1: zero-arg tool call with omitted arguments field
            sse("""{"choices":[{"delta":{"tool_calls":[{"index":1,"id":"call_omit","function":{"name":"mcp__list_tables"}}]}}]}""", done = false),
            // Tool 2: streamed arguments with a standalone space chunk " "
            sse("""{"choices":[{"delta":{"tool_calls":[{"index":2,"id":"call_space","function":{"name":"mcp__sql","arguments":"{\"q\":\"SELECT"}}]}}]}""", done = false),
            sse("""{"choices":[{"delta":{"tool_calls":[{"index":2,"function":{"arguments":" "}}]}}]}""", done = false),
            sse("""{"choices":[{"delta":{"tool_calls":[{"index":2,"function":{"arguments":"1\"}"}}]}}]}""", done = true)
        ).joinToString("\n")

        server.enqueue(MockResponse().setResponseCode(200).setBody(streamBody))
        val http = OkHttpClient()
        val req = Request.Builder().url(server.url("/stream")).get().build()

        val parsed = OpenAIStreamParser.awaitStreamContent(http.newCall(req))
        assertEquals(3, parsed.toolCalls.size)
        assertEquals("call_zero", parsed.toolCalls[0].id)
        assertEquals("mcp__get_time", parsed.toolCalls[0].name)
        assertEquals("", parsed.toolCalls[0].arguments)

        assertEquals("call_omit", parsed.toolCalls[1].id)
        assertEquals("mcp__list_tables", parsed.toolCalls[1].name)
        assertEquals("", parsed.toolCalls[1].arguments)

        assertEquals("call_space", parsed.toolCalls[2].id)
        assertEquals("{\"q\":\"SELECT 1\"}", parsed.toolCalls[2].arguments)
    }

    // ── MCP-only call (with zero-arg normalization) & snapshot stability ──

    @Test
    fun `analyzeQuestion executes MCP-only zero-arg tool call and keeps request-scoped snapshot stable`() = runBlocking {
        val srv = sampleMcpServer("get_time")
        every { McpServerStorage.getEnabledServers() } returns listOf(srv)

        val calledWithArgs = CopyOnWriteArrayList<Pair<String, String>>()
        McpRegistry.registerClient(object : McpClient {
            override val isImplemented: Boolean = true
            override suspend fun testAndListTools(server: McpServerConfig) =
                Result.success(McpHandshakeResult(emptyList(), 5L))
            override suspend fun callTool(server: McpServerConfig, toolName: String, argumentsJson: String): Result<McpToolCallResult> {
                calledWithArgs.add(toolName to argumentsJson)
                // Mutate storage mid-request to verify snapshot prevents name drift / unknown tool!
                every { McpServerStorage.getEnabledServers() } returns emptyList()
                return Result.success(McpToolCallResult("TIME=2026-12-30", isError = false))
            }
        })

        // Round 1: model calls zero-arg MCP tool (arguments: "")
        val r1 = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"mcp__get_time","arguments":""}}]}}]}""")
        // Round 2: model calls same MCP tool again after storage changed mid-request
        val r2 = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c2","function":{"name":"mcp__get_time","arguments":"{}"}}]}}]}""")
        server.enqueue(MockResponse().setResponseCode(200).setBody(r1))
        server.enqueue(MockResponse().setResponseCode(200).setBody(r2))
        server.enqueue(MockResponse().setResponseCode(200).setBody(answerDelta("A")))

        val result = client.analyzeQuestion("现在几点", systemPrompt = "base")
        assertTrue("Expected success, got $result", result.isSuccess)
        assertEquals("A", result.getOrThrow().single().answer)
        assertEquals(listOf("get_time" to "{}", "get_time" to "{}"), calledWithArgs)

        val body1 = server.takeRequest().body.readUtf8()
        val body2 = server.takeRequest().body.readUtf8()
        val body3 = server.takeRequest().body.readUtf8()
        assertTrue(body1.contains("mcp__get_time"))
        assertFalse(body1.contains("\"name\":\"web_search\""))
        assertTrue(body2.contains("TIME=2026-12-30"))
        assertTrue("Second MCP call must still resolve via request snapshot", body3.contains("TIME=2026-12-30"))
    }

    @Test
    fun `MCP-only UNCERTAIN mode uses MCP-only prompt and handles hallucinated web_search without wiping MCP`() = runBlocking {
        every { McpServerStorage.getEnabledServers() } returns listOf(sampleMcpServer("lookup"))
        every { McpServerStorage.getToolPolicy() } returns McpToolPolicy.UNCERTAIN
        every { Constants.buildMcpOnlyToolPolicyInstruction(McpToolPolicy.UNCERTAIN) } returns "MCP_ONLY_POLICY_PROMPT"
        every { Constants.buildToolPolicyInstruction(any()) } returns "WEB_SEARCH_POLICY_PROMPT"
        every { Constants.buildWebSearchToolPolicyNote(McpToolPolicy.UNCERTAIN) } returns "UNCERTAIN_NOTE"

        McpRegistry.registerClient(object : McpClient {
            override val isImplemented: Boolean = true
            override suspend fun testAndListTools(server: McpServerConfig) = Result.success(McpHandshakeResult(emptyList(), 5L))
            override suspend fun callTool(server: McpServerConfig, toolName: String, argumentsJson: String) =
                Result.success(McpToolCallResult("MCP_RESULT_OK", isError = false))
        })

        // Round 1: model hallucinates web_search while webSearchActive == false
        val hallucinated = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_bad","function":{"name":"web_search","arguments":"{\"query\":\"x\"}"}}]}}]}""")
        // Round 2: model recovers and calls real MCP tool
        val mcpCall = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_mcp","function":{"name":"mcp__lookup","arguments":"{}"}}]}}]}""")
        server.enqueue(MockResponse().setResponseCode(200).setBody(hallucinated))
        server.enqueue(MockResponse().setResponseCode(200).setBody(mcpCall))
        server.enqueue(MockResponse().setResponseCode(200).setBody(answerDelta("B")))

        val res = client.analyzeQuestion("题目", systemPrompt = "base")
        assertTrue(res.isSuccess)
        assertEquals("B", res.getOrThrow().single().answer)
        coVerify(exactly = 0) { WebSearchToolExecutor.execute(any(), any()) }

        val req1 = server.takeRequest().body.readUtf8()
        val req2 = server.takeRequest().body.readUtf8()
        val req3 = server.takeRequest().body.readUtf8()
        assertTrue(req1.contains("MCP_ONLY_POLICY_PROMPT"))
        assertFalse(req1.contains("WEB_SEARCH_POLICY_PROMPT"))
        assertTrue("Round 2 must still keep MCP tools available", req2.contains("mcp__lookup"))
        assertTrue("Round 2 must inform model web_search is disabled", req2.contains("未启用"))
        assertTrue("Round 3 must receive MCP tool output", req3.contains("MCP_RESULT_OK"))
    }

    // ── Mixed web_search (empty) + MCP preserves MCP results ──

    @Test
    fun `mixed empty web_search and MCP preserves MCP results in both same-round and forceDirectAnswer rebuild`() = runBlocking {
        every { WebSearchToolExecutor.isToolModeActive(true) } returns true
        every { Constants.buildWebSearchToolSpec() } returns webSearchSpec()
        coEvery { WebSearchToolExecutor.execute(any(), any()) } returns ""
        every { McpServerStorage.getEnabledServers() } returns listOf(sampleMcpServer("kb_search"))

        McpRegistry.registerClient(object : McpClient {
            override val isImplemented: Boolean = true
            override suspend fun testAndListTools(server: McpServerConfig) = Result.success(McpHandshakeResult(emptyList(), 5L))
            override suspend fun callTool(server: McpServerConfig, toolName: String, argumentsJson: String) =
                Result.success(McpToolCallResult("MCP_FACT_XYZ", isError = false))
        })

        // Round 1: concurrent web_search (returns empty "") + mcp__kb_search (returns MCP_FACT_XYZ)
        val r1 = sse(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_ws1","function":{"name":"web_search","arguments":"{\"query\":\"q1\"}"}},{"index":1,"id":"c_mcp1","function":{"name":"mcp__kb_search","arguments":"{\"q\":\"q1\"}"}}]}}]}"""
        )
        // Round 2: model calls web_search alone (returns empty "") -> triggers forceDirectAnswer rebuild!
        val r2 = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_ws2","function":{"name":"web_search","arguments":"{\"query\":\"q2\"}"}}]}}]}""")
        // Round 3: rebuilt direct answer without tools MUST STILL include MCP_FACT_XYZ!
        server.enqueue(MockResponse().setResponseCode(200).setBody(r1))
        server.enqueue(MockResponse().setResponseCode(200).setBody(r2))
        server.enqueue(MockResponse().setResponseCode(200).setBody(answerDelta("C")))

        val res = client.analyzeQuestion("测试混合调用", systemPrompt = "base")
        assertTrue(res.isSuccess)
        assertEquals("C", res.getOrThrow().single().answer)

        server.takeRequest() // round 1
        val body2 = server.takeRequest().body.readUtf8()
        val body3 = server.takeRequest().body.readUtf8()
        assertTrue("Round 2 must retain MCP result in tool history", body2.contains("MCP_FACT_XYZ"))
        assertFalse("Round 3 rebuild must strip tools", body3.contains("\"tools\""))
        assertFalse("Round 3 rebuild must strip tool messages", body3.contains("\"role\":\"tool\""))
        assertTrue("Round 3 forceDirectAnswer rebuild MUST preserve prior MCP result", body3.contains("MCP_FACT_XYZ"))
    }

    // ── rounds > maxToolRounds rebuild preserves MCP results ──

    @Test
    fun `capped tool loop rebuild preserves all collected MCP tool results`() = runBlocking {
        every { McpServerStorage.getEnabledServers() } returns listOf(sampleMcpServer("kb"))
        var callNum = 0
        McpRegistry.registerClient(object : McpClient {
            override val isImplemented: Boolean = true
            override suspend fun testAndListTools(server: McpServerConfig) = Result.success(McpHandshakeResult(emptyList(), 5L))
            override suspend fun callTool(server: McpServerConfig, toolName: String, argumentsJson: String): Result<McpToolCallResult> {
                callNum++
                return Result.success(McpToolCallResult("MCP_ROUND_${callNum}_DATA", isError = false))
            }
        })

        val toolDelta = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_loop","function":{"name":"mcp__kb","arguments":"{}"}}]}}]}""")
        // Round 1, 2 execute MCP; Round 3 exceeds maxToolRounds(2) with empty content -> triggers rebuild
        repeat(3) { server.enqueue(MockResponse().setResponseCode(200).setBody(toolDelta)) }
        server.enqueue(MockResponse().setResponseCode(200).setBody(answerDelta("D")))

        val res = client.analyzeQuestion("封顶测试", systemPrompt = "base")
        assertTrue(res.isSuccess)
        assertEquals("D", res.getOrThrow().single().answer)
        assertEquals(4, server.requestCount)

        repeat(3) { server.takeRequest() }
        val rebuildBody = server.takeRequest().body.readUtf8()
        assertFalse("Capped rebuild must strip tools", rebuildBody.contains("\"tools\""))
        assertFalse("Capped rebuild must strip tool role", rebuildBody.contains("\"role\":\"tool\""))
        assertTrue("Capped rebuild must preserve round 1 MCP result", rebuildBody.contains("MCP_ROUND_1_DATA"))
        assertTrue("Capped rebuild must preserve round 2 MCP result", rebuildBody.contains("MCP_ROUND_2_DATA"))
    }

    // ── Per-tool timeout in OpenAIToolLoop ──

    @Test
    fun `tool loop applies per-tool timeout to slow MCP tool calls`() = runBlocking {
        val srv = sampleMcpServer("slow_tool")
        val exposed = McpToolExposure.ExposedMcpTool("mcp__slow_tool", srv, srv.tools.single())
        McpRegistry.registerClient(object : McpClient {
            override val isImplemented: Boolean = true
            override suspend fun testAndListTools(server: McpServerConfig) = Result.success(McpHandshakeResult(emptyList(), 5L))
            override suspend fun callTool(server: McpServerConfig, toolName: String, argumentsJson: String): Result<McpToolCallResult> {
                delay(5_000L)
                return Result.success(McpToolCallResult("too late"))
            }
        })

        val r1 = sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_slow","function":{"name":"mcp__slow_tool","arguments":"{}"}}]}}]}""")
        server.enqueue(MockResponse().setResponseCode(200).setBody(r1))
        server.enqueue(MockResponse().setResponseCode(200).setBody(answerDelta("A")))

        val answer = OpenAIToolLoop.runStreamingToolLoop(
            initialMessages = mutableListOf(com.hwb.aianswerer.models.ChatMessage(role = "user", content = "q")),
            initialTools = listOf(
                ToolSpec(function = FunctionSpec("mcp__slow_tool", "slow", JsonObject()))
            ),
            maxToolRounds = 2,
            timeoutMs = 5_000L,
            httpClient = OkHttpClient(),
            apiUrl = server.url("/v1/chat/completions").toString(),
            apiKey = "k",
            fallbackQuery = null,
            logPrefix = "test",
            webSearchActive = false,
            mcpToolsByFunctionName = mapOf("mcp__slow_tool" to exposed),
            toolTimeoutMs = 150L,
            buildDirectAnswerMessages = { mutableListOf(com.hwb.aianswerer.models.ChatMessage(role = "user", content = it)) },
            buildAssistantToolMessage = { c, tcs -> com.hwb.aianswerer.models.ChatMessage(role = "assistant", content = c, toolCalls = tcs) },
            buildToolResultMessage = { c, id -> com.hwb.aianswerer.models.ChatMessage(role = "tool", content = c, toolCallId = id) },
            buildRequestPayload = { msgs, tools ->
                com.hwb.aianswerer.models.ChatRequest(model = "m", messages = msgs, stream = true, tools = tools)
            }
        )

        assertTrue(answer.contains("A"))
        server.takeRequest()
        val secondBody = server.takeRequest().body.readUtf8()
        assertTrue("Second round should report tool timeout to model: $secondBody", secondBody.contains("工具调用超时"))
    }
}
