package com.hwb.aianswerer

import com.google.gson.JsonParser
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class FollowUpChatTest {

    private var server: MockWebServer? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        server?.shutdown()
        server = null
        Dispatchers.resetMain()
        unmockkAll()
    }

    // ═══════════════════════════════════════════════════════════════════
    // 1. OpenAIClient.askFollowUp (MockWebServer)
    // ═══════════════════════════════════════════════════════════════════

    private fun startMockOpenAiClient(
        configValid: Boolean = true,
        outputLang: String = "中文"
    ): Pair<MockWebServer, OpenAIClient> {
        val mockServer = MockWebServer().apply { start() }
        server = mockServer
        val baseUrl = mockServer.url("/v1/chat/completions").toString()

        mockkObject(AppConfig)
        every { AppConfig.getApiUrl() } returns baseUrl
        every { AppConfig.getApiKey() } returns "test-api-key"
        every { AppConfig.getModelName() } returns "test-model"
        every { AppConfig.isApiConfigValid() } returns configValid
        every { AppConfig.isApiConfigValid(any(), any(), any()) } returns configValid
        every { AppConfig.getLlmTemperature() } returns 0.6
        every { AppConfig.getReasoningEffort() } returns null
        every { AppConfig.getOutputLanguage() } returns outputLang

        mockkObject(ProviderConfigResolver)
        every { ProviderConfigResolver.resolveApiProvider() } returns null

        mockkObject(ProviderStorage)
        every { ProviderStorage.findModelConfig(any(), any()) } returns null

        mockkObject(MyApplication.Companion)
        every { MyApplication.getString(any<Int>()) } returns "mocked_error"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "mocked_formatted_error"

        return mockServer to OpenAIClient()
    }

    @Test
    fun `askFollowUp sends ordered messages without json_object and assembles SSE chunks`() = runBlocking {
        val (mockServer, client) = startMockOpenAiClient()
        val sseBody = listOf(
            """data: {"choices":[{"delta":{"content":"因为选项 B "}}]}""",
            """data: {"choices":[{"delta":{"content":"符合能量守恒定律。"}}]}""",
            "data: [DONE]"
        ).joinToString("\n") + "\n"
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )

        val originalContext = "【题目】1+1=?\n【答案】2"
        val history = listOf(
            FollowUpTurn("能再解释一下吗？", "1 加 1 等于 2。")
        )
        val result = client.askFollowUp(originalContext, history, "  还有其他角度吗？  ")

        assertTrue("Expected success, got: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("因为选项 B 符合能量守恒定律。", result.getOrNull())

        val recorded = mockServer.takeRequest(5, TimeUnit.SECONDS)
        requireNotNull(recorded) { "Expected HTTP request to MockWebServer" }
        val bodyStr = recorded.body.readUtf8()
        val reqJson = JsonParser.parseString(bodyStr).asJsonObject

        assertTrue("stream must be enabled", reqJson.get("stream").asBoolean)
        assertFalse("response_format must not be serialized", reqJson.has("response_format"))
        assertFalse("request must not force json_object", bodyStr.contains("json_object"))

        val messages = reqJson.getAsJsonArray("messages")
        assertEquals(5, messages.size())

        assertEquals("system", messages[0].asJsonObject.get("role").asString)
        assertTrue(messages[0].asJsonObject.get("content").asString.isNotBlank())

        assertEquals("user", messages[1].asJsonObject.get("role").asString)
        assertEquals("【原题目与解答】\n$originalContext", messages[1].asJsonObject.get("content").asString)

        assertEquals("user", messages[2].asJsonObject.get("role").asString)
        assertEquals("能再解释一下吗？", messages[2].asJsonObject.get("content").asString)

        assertEquals("assistant", messages[3].asJsonObject.get("role").asString)
        assertEquals("1 加 1 等于 2。", messages[3].asJsonObject.get("content").asString)

        assertEquals("user", messages[4].asJsonObject.get("role").asString)
        assertEquals("还有其他角度吗？", messages[4].asJsonObject.get("content").asString)
    }

    @Test
    fun `askFollowUp appends non-default output language to system prompt`() = runBlocking {
        val (mockServer, client) = startMockOpenAiClient(outputLang = "English")
        val sseBody = listOf(
            """data: {"choices":[{"delta":{"content":"Because 1 + 1 = 2."}}]}""",
            "data: [DONE]"
        ).joinToString("\n") + "\n"
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(sseBody))

        val result = client.askFollowUp("Q: 1+1?", emptyList(), "Why?")

        assertTrue(result.isSuccess)
        val recorded = mockServer.takeRequest(5, TimeUnit.SECONDS)!!
        val reqJson = JsonParser.parseString(recorded.body.readUtf8()).asJsonObject
        val systemContent = reqJson.getAsJsonArray("messages")[0].asJsonObject.get("content").asString
        assertTrue("system prompt should include output language", systemContent.contains("English"))
    }

    @Test
    fun `askFollowUp rejects blank question without network call`() = runBlocking {
        val (mockServer, client) = startMockOpenAiClient()

        val result = client.askFollowUp("ctx", emptyList(), "   ")

        assertTrue(result.isFailure)
        assertEquals(0, mockServer.requestCount)
    }

    @Test
    fun `askFollowUp returns failure when config is invalid without network call`() = runBlocking {
        val (mockServer, client) = startMockOpenAiClient(configValid = false)

        val result = client.askFollowUp("ctx", emptyList(), "为什么选A？")

        assertTrue(result.isFailure)
        assertEquals(0, mockServer.requestCount)
    }

    @Test
    fun `askFollowUp strips tool call pseudo markers from stream content`() = runBlocking {
        val (mockServer, client) = startMockOpenAiClient()
        val sseBody = listOf(
            """data: {"choices":[{"delta":{"content":"<tool_calls>junk</tool_calls>这是真正回答"}}]}""",
            "data: [DONE]"
        ).joinToString("\n") + "\n"
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(sseBody))

        val result = client.askFollowUp("ctx", emptyList(), "请展开讲讲")

        assertTrue(result.isSuccess)
        assertEquals("这是真正回答", result.getOrNull())
    }

    // ═══════════════════════════════════════════════════════════════════
    // 2. AnswerFetcher.fetchFollowUp (offline / success / error / timeout)
    // ═══════════════════════════════════════════════════════════════════

    private fun awaitFollowUp(
        fetcher: AnswerFetcher,
        context: String = "原题",
        history: List<FollowUpTurn> = emptyList(),
        question: String = "追问"
    ): FollowUpResult {
        val results = mutableListOf<FollowUpResult>()
        val latch = CountDownLatch(1)
        fetcher.fetchFollowUp(context, history, question) {
            results.add(it)
            latch.countDown()
        }
        assertTrue("follow-up callback timeout", latch.await(5, TimeUnit.SECONDS))
        return results.first()
    }

    @Test
    fun `fetchFollowUp returns offline error when network unavailable`() {
        mockkObject(OpenAIClient)
        coEvery { OpenAIClient.isNetworkAvailable() } returns false
        val pipeline = mockk<CapturePipeline>()
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(pipeline, CoroutineScope(Dispatchers.Unconfined), callbacks)

        val result = awaitFollowUp(fetcher)

        assertTrue(result is FollowUpResult.Error)
        assertEquals("网络不可用", (result as FollowUpResult.Error).message)
        coVerify(exactly = 0) { pipeline.askFollowUp(any(), any(), any()) }
    }

    @Test
    fun `fetchFollowUp returns success on pipeline answer`() {
        mockkObject(OpenAIClient)
        coEvery { OpenAIClient.isNetworkAvailable() } returns true
        val pipeline = mockk<CapturePipeline>()
        coEvery { pipeline.askFollowUp("原题", any(), "为什么？") } returns Result.success("因为公式推导成立")
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(pipeline, CoroutineScope(Dispatchers.Unconfined), callbacks)

        val result = awaitFollowUp(fetcher, context = "原题", question = "为什么？")

        assertTrue(result is FollowUpResult.Success)
        assertEquals("因为公式推导成立", (result as FollowUpResult.Success).answer)
    }

    @Test
    fun `fetchFollowUp returns error on pipeline failure`() {
        mockkObject(OpenAIClient)
        coEvery { OpenAIClient.isNetworkAvailable() } returns true
        val pipeline = mockk<CapturePipeline>()
        coEvery { pipeline.askFollowUp(any(), any(), any()) } returns Result.failure(RuntimeException("upstream 502"))
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(pipeline, CoroutineScope(Dispatchers.Unconfined), callbacks)

        val result = awaitFollowUp(fetcher)

        assertTrue(result is FollowUpResult.Error)
        val msg = (result as FollowUpResult.Error).message
        assertTrue(msg.contains("追问失败"))
        assertTrue(msg.contains("upstream 502"))
    }

    @Test
    fun `fetchFollowUp returns timeout error when exceeding ANSWER_TIMEOUT_MS`() = runTest {
        mockkObject(OpenAIClient)
        coEvery { OpenAIClient.isNetworkAvailable() } returns true
        val pipeline = mockk<CapturePipeline>()
        coEvery { pipeline.askFollowUp(any(), any(), any()) } coAnswers {
            delay(AnswerFetcher.ANSWER_TIMEOUT_MS + 5_000)
            Result.success("too late")
        }
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(pipeline, this, callbacks)
        val results = mutableListOf<FollowUpResult>()

        fetcher.fetchFollowUp("ctx", emptyList(), "q") { results.add(it) }
        advanceTimeBy(AnswerFetcher.ANSWER_TIMEOUT_MS + 1)
        runCurrent()

        assertEquals(1, results.size)
        assertTrue(results[0] is FollowUpResult.Error)
        assertTrue((results[0] as FollowUpResult.Error).message.contains("超时"))
    }

    // ═══════════════════════════════════════════════════════════════════
    // 3. FloatingWindowViewModel.submitFollowUp & state lifecycle
    // ═══════════════════════════════════════════════════════════════════

    private fun createViewModelWithMockFetcher(): Pair<FloatingWindowViewModel, AnswerFetcher> {
        val vm = FloatingWindowViewModel()
        vm.initialize(mockk(relaxed = true))
        val fetcher = mockk<AnswerFetcher>()
        vm.answerFetcher = fetcher
        vm.paginatedAnswers.value = listOf(1 to "【题目】1+1=?\n【答案】2")
        return vm to fetcher
    }

    @Test
    fun `submitFollowUp appends FollowUpTurn on success and forwards history on subsequent turn`() {
        val (vm, fetcher) = createViewModelWithMockFetcher()
        val historySlot = mutableListOf<List<FollowUpTurn>>()

        every {
            fetcher.fetchFollowUp(any(), capture(historySlot), eq("第一问"), any())
        } answers {
            arg<(FollowUpResult) -> Unit>(3).invoke(FollowUpResult.Success("第一答"))
        }
        every {
            fetcher.fetchFollowUp(any(), capture(historySlot), eq("第二问"), any())
        } answers {
            arg<(FollowUpResult) -> Unit>(3).invoke(FollowUpResult.Success("第二答"))
        }

        vm.submitFollowUp("  第一问  ")

        assertFalse(vm.isFollowUpLoading.value)
        assertNull(vm.followUpError.value)
        assertEquals(listOf(FollowUpTurn("第一问", "第一答")), vm.followUpTurns.value)
        assertTrue(historySlot[0].isEmpty())

        vm.submitFollowUp("第二问")

        assertFalse(vm.isFollowUpLoading.value)
        assertNull(vm.followUpError.value)
        assertEquals(
            listOf(
                FollowUpTurn("第一问", "第一答"),
                FollowUpTurn("第二问", "第二答")
            ),
            vm.followUpTurns.value
        )
        assertEquals(listOf(FollowUpTurn("第一问", "第一答")), historySlot[1])
    }

    @Test
    fun `submitFollowUp sets followUpError on failure`() {
        val (vm, fetcher) = createViewModelWithMockFetcher()
        every { fetcher.fetchFollowUp(any(), any(), any(), any()) } answers {
            arg<(FollowUpResult) -> Unit>(3).invoke(FollowUpResult.Error("网络不可用"))
        }

        vm.submitFollowUp("能详细讲讲吗？")

        assertFalse(vm.isFollowUpLoading.value)
        assertTrue(vm.followUpTurns.value.isEmpty())
        assertEquals("网络不可用", vm.followUpError.value)
    }

    @Test
    fun `submitFollowUp drops stale response when clearAnswers increments captureGeneration in flight`() {
        val (vm, fetcher) = createViewModelWithMockFetcher()
        val callbackSlot = slot<(FollowUpResult) -> Unit>()
        every { fetcher.fetchFollowUp(any(), any(), any(), capture(callbackSlot)) } just Runs

        vm.submitFollowUp("旧题目的追问")
        assertTrue(vm.isFollowUpLoading.value)

        // 用户切换到新题目：clearAnswers 递增 captureGeneration 并重置追问状态
        vm.captureCallbacks.clearAnswers()
        assertFalse(vm.isFollowUpLoading.value)
        assertTrue(vm.followUpTurns.value.isEmpty())

        // 旧请求此时返回：必须因代次不匹配被丢弃
        callbackSlot.captured.invoke(FollowUpResult.Success("迟到的旧回复"))

        assertTrue("stale follow-up reply must be dropped", vm.followUpTurns.value.isEmpty())
        assertFalse(vm.isFollowUpLoading.value)
        assertNull(vm.followUpError.value)
    }

    @Test
    fun `clearAnswers resets all follow-up states`() {
        val (vm, _) = createViewModelWithMockFetcher()
        vm.followUpTurns.value = listOf(FollowUpTurn("Q", "A"))
        vm.isFollowUpInputVisible.value = true
        vm.followUpError.value = "某个错误"
        vm.isFollowUpLoading.value = true

        vm.captureCallbacks.clearAnswers()

        assertTrue(vm.followUpTurns.value.isEmpty())
        assertFalse(vm.isFollowUpInputVisible.value)
        assertNull(vm.followUpError.value)
        assertFalse(vm.isFollowUpLoading.value)
    }

    @Test
    fun `submitFollowUp ignores blank question and concurrent submit while loading`() {
        val (vm, fetcher) = createViewModelWithMockFetcher()
        val callbackSlot = slot<(FollowUpResult) -> Unit>()
        every { fetcher.fetchFollowUp(any(), any(), any(), capture(callbackSlot)) } just Runs

        // 空白追问被忽略
        vm.submitFollowUp("")
        vm.submitFollowUp("   \n\t  ")
        verify(exactly = 0) { fetcher.fetchFollowUp(any(), any(), any(), any()) }
        assertFalse(vm.isFollowUpLoading.value)

        // 首次合法提交进入 loading
        vm.submitFollowUp("第一个问题")
        assertTrue(vm.isFollowUpLoading.value)
        verify(exactly = 1) { fetcher.fetchFollowUp(any(), any(), eq("第一个问题"), any()) }

        // loading 期间的并发提交被忽略
        vm.submitFollowUp("并发第二个问题")
        verify(exactly = 1) { fetcher.fetchFollowUp(any(), any(), any(), any()) }

        // 完成后才允许下一次提交
        callbackSlot.captured.invoke(FollowUpResult.Success("回复一"))
        assertFalse(vm.isFollowUpLoading.value)
        assertEquals(1, vm.followUpTurns.value.size)
    }

    @Test
    fun `buildFollowUpContext prefers paginatedAnswers then recordingAnswers then answerText`() {
        val (vm, _) = createViewModelWithMockFetcher()

        vm.paginatedAnswers.value = listOf(1 to "单题内容")
        vm.recordingAnswers.value = listOf(1 to "录制内容")
        vm.answerText.value = "纯文本内容"
        assertEquals("单题内容", vm.buildFollowUpContext())

        vm.paginatedAnswers.value = emptyList()
        assertEquals("录制内容", vm.buildFollowUpContext())

        vm.recordingAnswers.value = emptyList()
        assertEquals("纯文本内容", vm.buildFollowUpContext())
    }
}
