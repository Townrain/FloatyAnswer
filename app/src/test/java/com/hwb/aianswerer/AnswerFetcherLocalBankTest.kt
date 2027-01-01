package com.hwb.aianswerer

import android.content.Context
import android.graphics.Bitmap
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.vision.SeparatedQuestion
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.bank.LocalBankLookup
import com.hwb.aianswerer.bank.LocalBankLookupResult
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.toPureCopyAnswer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class AnswerFetcherLocalBankTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun fakeLookup(
        mode: BankMode = BankMode.HYBRID,
        handler: suspend (String) -> LocalBankLookupResult
    ): LocalBankLookup = object : LocalBankLookup {
        override fun getMode(): BankMode = mode
        override suspend fun resolve(text: String): LocalBankLookupResult = handler(text)
    }

    @Test
    fun `Tier 1 exact hit succeeds offline without calling cloud LLM`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        coEvery { OpenAIClient.isNetworkAvailable() } returns false

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val bankAnswer = AIAnswer(
            question = "OSI 传输层？",
            questionType = "单选题",
            answer = "B. 传输层",
            options = listOf("A. 网络层", "B. 传输层"),
            analysis = "TCP 位于传输层",
            source = AnswerSource.LOCAL_BANK_EXACT.wireValue
        )
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup { LocalBankLookupResult.DirectHit(listOf(bankAnswer), AnswerSource.LOCAL_BANK_EXACT) }
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("OSI 传输层？") { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertTrue("Expected offline Tier 1 Success, got $result", result is AnswerResult.Success)
        val ans = (result as AnswerResult.Success).answers.first()
        assertEquals("B. 传输层", ans.answer)
        assertEquals(AnswerSource.LOCAL_BANK_EXACT.wireValue, ans.source)
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `bypassLocalBank skips local bank and routes to cloud LLM`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        coEvery { pipeline.askLlm(any(), any(), any()) } returns Result.success(
            listOf(AIAnswer("Q", "单选题", "C"))
        )
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        var bankCalled = false
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup {
                bankCalled = true
                LocalBankLookupResult.DirectHit(
                    listOf(AIAnswer("Q", "单选题", "A", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)),
                    AnswerSource.LOCAL_BANK_EXACT
                )
            }
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("Q", null, bypassLocalBank = true) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertFalse("bypassLocalBank must not query local bank", bankCalled)
        assertEquals("C", (result as AnswerResult.Success).answers.first().answer)
        coVerify(exactly = 1) { pipeline.askLlm("Q", setOf("选择题"), "") }
    }

    @Test
    fun `Tier 2 injects candidate searchContext into main LLM and tags answer source`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val capturedCtx = slot<String>()
        coEvery { pipeline.askLlm(any(), any(), capture(capturedCtx)) } returns Result.success(
            listOf(AIAnswer("Q", "单选题", "A"))
        )
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup {
                LocalBankLookupResult.WithContext("[参考1] 原题答案: B（传输层）", emptyList())
            }
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("Q") { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertTrue(capturedCtx.captured.contains("B（传输层）"))
        val ans = (result as AnswerResult.Success).answers.first()
        assertEquals(AnswerSource.LOCAL_BANK_CONTEXT.wireValue, ans.source)
    }

    @Test
    fun `OFFLINE_ONLY miss returns local error without network call`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup(BankMode.OFFLINE_ONLY) {
                LocalBankLookupResult.OfflineMiss("本地题库未命中")
            }
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("陌生题目") { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertEquals("本地题库未命中", (result as AnswerResult.Error).message)
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `multi-question parallel mode serves Tier 1 hits offline`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isParallelModeEnabled() } returns true
        every { AppConfig.getMaxConcurrency() } returns 4
        coEvery { OpenAIClient.isNetworkAvailable() } returns false

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup { qText ->
                LocalBankLookupResult.DirectHit(
                    listOf(AIAnswer(qText, "单选题", "A", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)),
                    AnswerSource.LOCAL_BANK_EXACT
                )
            }
        )

        val vr = VisionFilterResult(
            hasQuestions = true,
            questionTypes = listOf("选择题"),
            questions = listOf(SeparatedQuestion(1, "Q1", ""), SeparatedQuestion(2, "Q2", ""))
        )
        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("", vr) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        val answers = (result as AnswerResult.Success).answers
        assertEquals(2, answers.size)
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `multi-question sequential offline misses report local bank miss`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isParallelModeEnabled() } returns false
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup(BankMode.OFFLINE_ONLY) {
                LocalBankLookupResult.OfflineMiss("本地题库未命中高置信度原题")
            }
        )
        val vision = VisionFilterResult(
            hasQuestions = true,
            questionTypes = listOf("选择题"),
            questions = listOf(SeparatedQuestion(1, "Q1", ""), SeparatedQuestion(2, "Q2", ""))
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("", vision) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertTrue(result is AnswerResult.Error)
        assertEquals("本地题库未命中（高置信度原题）", (result as AnswerResult.Error).message)
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `multi-question parallel offline misses report local bank miss`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isParallelModeEnabled() } returns true
        every { AppConfig.getMaxConcurrency() } returns 3
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup(BankMode.OFFLINE_ONLY) {
                LocalBankLookupResult.OfflineMiss("本地题库未命中")
            }
        )
        val vision = VisionFilterResult(
            hasQuestions = true,
            questionTypes = listOf("选择题"),
            questions = listOf(SeparatedQuestion(1, "Q1", ""), SeparatedQuestion(2, "Q2", ""))
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("", vision) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertTrue(result is AnswerResult.Error)
        assertEquals("本地题库未命中", (result as AnswerResult.Error).message)
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `sequential partial offline misses name network-blocked remaining questions`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isParallelModeEnabled() } returns false
        coEvery { OpenAIClient.isNetworkAvailable() } returns false

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup(BankMode.OFFLINE_ONLY) { text ->
                if (text == "Q1") LocalBankLookupResult.OfflineMiss("本地题库未命中")
                else LocalBankLookupResult.Miss
            }
        )
        val vision = VisionFilterResult(
            hasQuestions = true,
            questionTypes = listOf("选择题"),
            questions = listOf(SeparatedQuestion(1, "Q1", ""), SeparatedQuestion(2, "Q2", ""))
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("", vision) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        val message = (result as AnswerResult.Error).message
        assertTrue(message.contains("本地题库未命中 1/2 题"))
        assertTrue(message.contains("网络不可用 1 题"))
        assertFalse(message.contains("其余题目也未能获取答案"))
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `parallel partial offline misses name model failure for remaining questions`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isParallelModeEnabled() } returns true
        every { AppConfig.getMaxConcurrency() } returns 2
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        coEvery { pipeline.askLlm("Q2", any(), any()) } returns Result.failure(IllegalStateException("model unavailable"))
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup(BankMode.OFFLINE_ONLY) { text ->
                if (text == "Q1") LocalBankLookupResult.OfflineMiss("本地题库未命中")
                else LocalBankLookupResult.Miss
            }
        )
        val vision = VisionFilterResult(
            hasQuestions = true,
            questionTypes = listOf("选择题"),
            questions = listOf(SeparatedQuestion(1, "Q1", ""), SeparatedQuestion(2, "Q2", ""))
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("", vision) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        val message = (result as AnswerResult.Error).message
        assertTrue(message.contains("本地题库未命中 1/2 题"))
        assertTrue(message.contains("模型答题失败 1 题"))
        assertFalse(message.contains("其余题目也未能获取答案"))
    }

    @Test
    fun `multi-question partial local misses report skipped question count`() {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isParallelModeEnabled() } returns true
        every { AppConfig.getMaxConcurrency() } returns 3
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val hit = AIAnswer("Q1", "单选题", "A", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup(BankMode.OFFLINE_ONLY) { text ->
                if (text == "Q1") {
                    LocalBankLookupResult.DirectHit(listOf(hit), AnswerSource.LOCAL_BANK_EXACT)
                } else {
                    LocalBankLookupResult.OfflineMiss("本地题库未命中")
                }
            }
        )
        val vision = VisionFilterResult(
            hasQuestions = true,
            questionTypes = listOf("选择题"),
            questions = listOf(SeparatedQuestion(1, "Q1", ""), SeparatedQuestion(2, "Q2", ""))
        )

        var result: AnswerResult? = null
        val latch = CountDownLatch(1)
        fetcher.fetchAnswer("", vision) { result = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertTrue(result is AnswerResult.Success)
        assertEquals(listOf(hit), (result as AnswerResult.Success).answers)
        val toast = slot<String>()
        verify(atLeast = 1) { callbacks.onToast(capture(toast)) }
        assertTrue(toast.captured.contains("已返回答案 1/2 题"))
        assertTrue(toast.captured.contains("本地题库未命中 1/2 题"))
        assertFalse("Unexpected processing failure in toast: ${toast.captured}", toast.captured.contains("题目处理失败"))
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `ImageCollector Tier 1 exact hit skips both cloud dedupe and cloud askLlm`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(AppConfig)
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.getMaxConcurrency() } returns 3

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<ImageCollector.Callbacks>(relaxed = true)
        val bankAns = AIAnswer("长题干", "单选题", "B", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)
        val collector = ImageCollector(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            ioDispatcher = UnconfinedTestDispatcher(),
            localBankLookup = fakeLookup { LocalBankLookupResult.DirectHit(listOf(bankAns), AnswerSource.LOCAL_BANK_EXACT) }
        )

        collector.start()
        collector.processText("长题干第一段")
        collector.processText("长题干第二段")
        collector.stop()

        verify(exactly = 1) { callbacks.onResult(listOf(bankAns)) }
        coVerify(exactly = 0) { pipeline.dedupeText(any()) }
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }

    @Test
    fun `RecordingCoordinator Tier 1 hits offline and Tier 2 forwards searchContext to recording systemPrompt`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        mockkObject(Constants)
        mockkObject(MyApplication.Companion)
        every { AppConfig.getMaxConcurrency() } returns 2
        every { AppConfig.isVisionEnabled() } returns false
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { MyApplication.getString(any<Int>()) } returns "MOCK"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "MOCK"
        coEvery { OpenAIClient.isNetworkAvailable() } returns false

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val done1 = CountDownLatch(1)
        val callbacks1 = mockk<RecordingCoordinator.Callbacks>(relaxed = true)
        every { callbacks1.getString(any(), *anyVararg()) } returns "mock"
        every { callbacks1.getString(any()) } returns "mock"
        every { callbacks1.onResultsAvailable(any(), any(), any(), any(), any(), true) } answers {
            done1.countDown()
        }

        val bankAns = AIAnswer("录题题干", "单选题", "A", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)
        val coordinator = RecordingCoordinator(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks1,
            localBankLookup = fakeLookup { LocalBankLookupResult.DirectHit(listOf(bankAns), AnswerSource.LOCAL_BANK_EXACT) }
        )

        coordinator.start()
        coordinator.processText("录题题干")
        coordinator.stop()
        assertTrue("Tier 1 recording should finish", done1.await(5, TimeUnit.SECONDS))

        assertEquals(mapOf(1 to "题库精确"), coordinator.getAnswerSourceBadges())
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
        coordinator.cancel()

        // Tier 2: verify searchContext is forwarded into buildRecordingSystemPrompt
        coEvery { OpenAIClient.isNetworkAvailable() } returns true
        val ctxSlot = slot<String>()
        every { Constants.buildRecordingSystemPrompt(any(), any(), any(), capture(ctxSlot)) } returns "rec_prompt_with_ctx"
        coEvery { pipeline.askLlm(any(), any(), any(), any()) } returns Result.success(
            listOf(AIAnswer("乱序题", "单选题", "C"))
        )
        val done2 = CountDownLatch(1)
        val callbacks2 = mockk<RecordingCoordinator.Callbacks>(relaxed = true)
        every { callbacks2.getString(any(), *anyVararg()) } returns "mock"
        every { callbacks2.getString(any()) } returns "mock"
        every { callbacks2.onResultsAvailable(any(), any(), any(), any(), any(), true) } answers {
            done2.countDown()
        }
        val coordinator2 = RecordingCoordinator(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks2,
            localBankLookup = fakeLookup { LocalBankLookupResult.WithContext("[参考1] 乱序候选", emptyList()) }
        )
        coordinator2.start()
        coordinator2.processText("乱序题")
        coordinator2.stop()
        assertTrue("Tier 2 recording should finish", done2.await(5, TimeUnit.SECONDS))

        assertEquals("[参考1] 乱序候选", ctxSlot.captured)
        assertEquals(mapOf(1 to "题库辅助"), coordinator2.getAnswerSourceBadges())
        coordinator2.cancel()
    }

    @Test
    fun `AIAnswer analysis field does not pollute pure auto-copy answer`() {
        val blankAns = AIAnswer(
            question = "HTTP默认端口是____",
            questionType = "填空题",
            answer = "80",
            analysis = "HTTP 基于 TCP 80 端口，HTTPS 基于 443 端口",
            source = AnswerSource.LOCAL_BANK_EXACT.wireValue
        )
        assertEquals("80", blankAns.toPureCopyAnswer())
    }

    @Test
    fun `RecordingCoordinator multi-question screenshot preserves independent badges and stored answers without overwriting`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        mockkObject(Constants)
        mockkObject(MyApplication.Companion)
        every { AppConfig.getMaxConcurrency() } returns 2
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns false
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { MyApplication.getString(any<Int>()) } returns "MOCK"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "MOCK"
        every { Constants.buildRecordingSystemPrompt(any(), any(), any(), any()) } returns "rec_prompt"
        coEvery { OpenAIClient.isNetworkAvailable() } returns true

        val bitmap = mockk<Bitmap>(relaxed = true)
        val pipeline = mockk<CapturePipeline>(relaxed = true)
        coEvery { pipeline.recognizeVlm(bitmap) } returns Result.success(
            VisionFilterResult(
                hasQuestions = true,
                questionTypes = listOf("选择题"),
                questions = listOf(
                    SeparatedQuestion(1, "本地命中题干", ""),
                    SeparatedQuestion(2, "云端作答题干", "")
                )
            )
        )
        coEvery { pipeline.askLlm("云端作答题干", any(), any(), any()) } returns Result.success(
            listOf(AIAnswer("云端作答题干", "单选题", "C"))
        )

        val done = CountDownLatch(1)
        val callbacks = mockk<RecordingCoordinator.Callbacks>(relaxed = true)
        every { callbacks.getString(any(), *anyVararg()) } returns "mock"
        every { callbacks.getString(any()) } returns "mock"
        every { callbacks.onResultsAvailable(any(), any(), any(), any(), any(), true) } answers {
            done.countDown()
        }

        val coordinator = RecordingCoordinator(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup { qText ->
                if (qText == "本地命中题干") {
                    LocalBankLookupResult.DirectHit(
                        listOf(AIAnswer("本地命中题干", "单选题", "A", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)),
                        AnswerSource.LOCAL_BANK_EXACT
                    )
                } else {
                    LocalBankLookupResult.Miss
                }
            }
        )

        coordinator.start()
        coordinator.processBitmap(bitmap)
        coordinator.stop()
        assertTrue("Multi-question recording should finish", done.await(5, TimeUnit.SECONDS))

        val ordered = coordinator.getOrderedAnswerMetadata()
        assertEquals("Both questions from same captureIndex must be retained", 2, ordered.size)
        val bankEntry = ordered.firstOrNull { it.aiAnswers.first().question == "本地命中题干" }
        val cloudEntry = ordered.firstOrNull { it.aiAnswers.first().question == "云端作答题干" }
        assertEquals("题库精确", bankEntry?.sourceBadge)
        assertEquals(null, cloudEntry?.sourceBadge)
        assertEquals(2, coordinator.getStoredAiAnswers(1).size)
        coordinator.cancel()
    }

    @Test
    fun `FloatingWindowViewModel retryWithMainModel exposes loading state and restores retry button on error`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(AppConfig)
        mockkObject(BankConfig)
        mockkObject(OpenAIClient)
        mockkObject(MyApplication.Companion)
        every { MyApplication.getString(any<Int>()) } returns "MOCK"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "MOCK"
        every { AppConfig.getAutoCopy() } returns false
        every { AppConfig.getShowAnswerCardQuestion() } returns true
        every { AppConfig.getShowAnswerCardOptions() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.isApiConfigValid() } returns true
        every { BankConfig.isOfflineOnly() } returns false
        coEvery { OpenAIClient.isNetworkAvailable() } returns false

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<AnswerFetcherCallbacks>(relaxed = true)
        val bankAns = AIAnswer("题干", "单选题", "A", source = AnswerSource.LOCAL_BANK_EXACT.wireValue)
        val fetcher = AnswerFetcher(
            pipeline = pipeline,
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = callbacks,
            localBankLookup = fakeLookup { LocalBankLookupResult.DirectHit(listOf(bankAns), AnswerSource.LOCAL_BANK_EXACT) }
        )

        val vm = FloatingWindowViewModel()
        val ctx = mockk<FloatingWindowViewModel.ServiceContext>(relaxed = true)
        vm.initialize(ctx)
        vm.answerFetcher = fetcher

        vm.onTextRecognized("题干", null, fetcher)
        assertTrue("Initial bank answer should allow retry with main model", vm.canRetryWithMainModel.value)

        // Retry fails due to offline network -> isRetrying resets to false, retryError + toast shown, and retry button restored
        vm.retryWithMainModel()
        assertFalse(vm.isRetryingWithMainModel.value)
        assertEquals("网络不可用", vm.retryError.value)
        assertTrue("Retry button must be restored after transient cloud failure", vm.canRetryWithMainModel.value)
        verify(atLeast = 1) { ctx.showToast("主模型重答失败：网络不可用") }
        verify(atLeast = 1) { ctx.showErrorToUser("网络不可用") }
    }

    @Test
    fun `CaptureHandler OFFLINE_ONLY accessibility capture skips VLM even when vision is enabled`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(AppConfig)
        mockkObject(BankConfig)
        mockkObject(ScreenReaderService.Companion)
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.STANDARD
        every { AppConfig.isAccessibilityCaptureMode() } returns true
        every { BankConfig.isOfflineOnly() } returns true
        every { ScreenReaderService.readScreenText() } returns "1. 下列关于 TCP 协议的说法正确的是？\nA. 面向连接\nB. 无连接"

        val screenCapture = mockk<ScreenCaptureBackend>(relaxed = true)
        every { screenCapture.isReady } returns true
        val pipeline = mockk<CapturePipeline>(relaxed = true)
        every { pipeline.looksLikeQuestion(any()) } returns true
        val recorder = mockk<RecordingCoordinator>(relaxed = true)
        val recognizedLatch = CountDownLatch(1)
        val callbacks = mockk<CaptureHandlerCallbacks>(relaxed = true)
        every { callbacks.isRecording() } returns false
        every { callbacks.isImageCollecting() } returns false
        every { callbacks.isVisionEnabled() } returns true
        every { callbacks.getCurrentFetchJob() } returns null
        every { callbacks.onTextRecognized(any(), any()) } answers { recognizedLatch.countDown() }

        val handler = CaptureHandler(
            screenCaptureManager = screenCapture,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = CoroutineScope(Dispatchers.Default),
            callbacks = callbacks,
            context = mockk<Context>(relaxed = true)
        )
        handler.handleCapture()

        assertTrue("Offline accessibility capture should deliver screen text directly", recognizedLatch.await(5, TimeUnit.SECONDS))
        coVerify(exactly = 0) { screenCapture.captureScreen() }
        coVerify(exactly = 0) { pipeline.recognizeVlm(any()) }
        coVerify(exactly = 0) { pipeline.askVlmDirect(any(), any(), any()) }
    }

    @Test
    fun `ApiConfig allows keyless loopback URL and OpenAIClient parses array content safely`() {
        assertTrue(AppConfig.isApiConfigValid("http://127.0.0.1:8080/v1/chat/completions", "", "qwen2.5-1.5b"))
        assertTrue(AppConfig.isApiConfigValid("http://localhost:11434/v1/chat/completions", "", "qwen2.5:1.5b"))
        assertFalse(AppConfig.isApiConfigValid("https://api.example.com/v1/chat/completions", "", "gpt-4"))

        val arrayPayload = """
            {"choices":[{"message":{"content":[{"type":"text","text":"{\"questions\":[]}"}]}}]}
        """.trimIndent()
        assertEquals("""{"questions":[]}""", OpenAIClient.extractChatCompletionContent(arrayPayload))
    }
}
