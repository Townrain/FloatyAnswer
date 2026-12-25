package com.hwb.aianswerer

import android.content.Context
import android.graphics.Bitmap
import com.hwb.aianswerer.api.JsonAnswerExtractor
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.VisionConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.ui.components.resolveQuickPanelVisual
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.LH
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 回归测试：
 * 1. 长按 5 功能快捷面板高不透明度/高对比度配色，防止在第三方浅色或深色页面上几乎看不见
 * 2. 同模型检测（VisionConfig.isSameModelConfig）与端点归一化
 * 3. JsonAnswerExtractor 对无题标记及 {"answers":[...]} 包装格式的解析
 * 4. CaptureHandler 与 RecordingCoordinator 在 VLM==LLM 时单次直答、不二次转发
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VlmDirectAndQuickPanelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    // ── 1. 长按快捷面板透明度与可见性 ──────────────────────────────────────────

    @Test
    fun `QuickToggles 浅色与深色主题底板和按钮均保持高不透明度`() {
        for (theme in listOf(LH, DH)) {
            val visual = resolveQuickPanelVisual(theme)
            assertTrue("底板顶部透明度应 >= 0.90 (${theme.isLight})", visual.panelTop.alpha >= 0.90f)
            assertTrue("底板底部透明度应 >= 0.90 (${theme.isLight})", visual.panelBottom.alpha >= 0.90f)
            assertTrue("未开启按钮背景透明度应 >= 0.95 (${theme.isLight})", visual.idleBtnBg.alpha >= 0.95f)
            assertTrue("未开启图标透明度应 >= 0.80 (${theme.isLight})", visual.idleIconTint.alpha >= 0.80f)
            assertEquals("开启态图标应为完全不透明", 1.0f, visual.enabledIconTint.alpha, 0.001f)
        }
    }

    // ── 2. 同模型判定 ──────────────────────────────────────────────────────────

    @Test
    fun `VisionConfig isSameModelConfig 准确判定视觉模型与语言模型是否同一模型`() {
        // 相同模型、等价端点（省略 /chat/completions 与完整端点）、相同 Key
        assertTrue(
            VisionConfig.isSameModelConfig(
                llmUrl = "https://api.deepseek.com/v1/chat/completions",
                llmKey = "sk-test-123",
                llmModel = "deepseek-flash",
                visionUrl = "https://api.deepseek.com/v1/",
                visionKey = "sk-test-123",
                visionModel = "DeepSeek-Flash"
            )
        )

        // 不同模型 ID -> false（保留 VLM 提字 → LLM 作答）
        assertFalse(
            VisionConfig.isSameModelConfig(
                llmUrl = "https://api.deepseek.com/v1/chat/completions",
                llmKey = "sk-test-123",
                llmModel = "deepseek-reasoner",
                visionUrl = "https://api.deepseek.com/v1/chat/completions",
                visionKey = "sk-test-123",
                visionModel = "deepseek-flash"
            )
        )

        // 相同模型名但不同服务端点 -> false
        assertFalse(
            VisionConfig.isSameModelConfig(
                llmUrl = "https://api.openai.com/v1/chat/completions",
                llmKey = "sk-test-123",
                llmModel = "gpt-4o",
                visionUrl = "https://openrouter.ai/api/v1/chat/completions",
                visionKey = "sk-test-123",
                visionModel = "gpt-4o"
            )
        )

        // 不同 API Key 或存在空值 -> false
        assertFalse(
            VisionConfig.isSameModelConfig(
                llmUrl = "https://api.openai.com/v1/chat/completions",
                llmKey = "sk-a",
                llmModel = "gpt-4o",
                visionUrl = "https://api.openai.com/v1/chat/completions",
                visionKey = "sk-b",
                visionModel = "gpt-4o"
            )
        )
        assertFalse(
            VisionConfig.isSameModelConfig(
                llmUrl = "",
                llmKey = "sk-a",
                llmModel = "gpt-4o",
                visionUrl = "https://api.openai.com/v1/chat/completions",
                visionKey = "sk-a",
                visionModel = "gpt-4o"
            )
        )
    }

    // ── 3. JsonAnswerExtractor 多模态直答 JSON 兼容 ────────────────────────────

    @Test
    fun `JsonAnswerExtractor 正确处理无题标记与 answers 包装对象`() {
        val extractor = JsonAnswerExtractor()

        assertTrue(extractor.parseJsonAnswers("""{"has_questions":false,"answers":[]}""").isEmpty())
        assertTrue(extractor.parseJsonAnswers("""[]""").isEmpty())

        val wrapped = """
            {
              "answers": [
                {"question": "1+1=?", "questionType": "选择题", "answer": "A", "options": ["A. 2", "B. 3"]},
                {"question": "水的化学式是____", "questionType": "填空题", "answer": "H2O"}
              ]
            }
        """.trimIndent()
        val parsed = extractor.parseJsonAnswers(wrapped)
        assertEquals(2, parsed.size)
        assertEquals("A", parsed[0].answer)
        assertEquals("H2O", parsed[1].answer)
    }

    // ── 4. CaptureHandler 单次 VLM 直答 ───────────────────────────────────────

    @Test
    fun `CaptureHandler 在同模型开启 VLM 时直接单次作答不二次转发`() = runBlocking {
        mockkObject(AppConfig)
        val testScheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val context = mockk<Context>(relaxed = true).apply {
            every { cacheDir } returns File("/tmp/mock_cache")
        }
        val scm = mockk<ScreenCaptureManager>(relaxed = true)
        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val recorder = mockk<RecordingCoordinator>(relaxed = true)
        val cb = mockk<CaptureHandlerCallbacks>(relaxed = true)
        val bitmap = mockk<Bitmap>(relaxed = true)

        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { scm.isReady } returns true
        every { cb.isRecording() } returns false
        every { cb.isImageCollecting() } returns false
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_FULL
        every { cb.getCurrentFetchJob() } returns null

        val directAnswers = listOf(AIAnswer("图中曲线斜率为？", "选择题", "B", listOf("A. 1", "B. 2")))
        coEvery { scm.captureScreen() } returns bitmap
        coEvery { pipeline.askVlmDirect(any(), any(), any()) } returns Result.success(directAnswers)

        CaptureHandler(scm, pipeline, recorder, scope, cb, context).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { pipeline.askVlmDirect(any(), setOf("选择题"), null) }
        coVerify(exactly = 0) { pipeline.recognizeVlm(any()) }
        verify(exactly = 1) { cb.onDirectAnswersReady(directAnswers, any()) }
        verify(exactly = 0) { cb.onTextRecognized(any(), any()) }
    }

    @Test
    fun `CaptureHandler 在 VLM 直答失败时平滑降级到 OCR`() = runBlocking {
        mockkObject(AppConfig)
        val testScheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val context = mockk<Context>(relaxed = true)
        val scm = mockk<ScreenCaptureManager>(relaxed = true)
        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val recorder = mockk<RecordingCoordinator>(relaxed = true)
        val cb = mockk<CaptureHandlerCallbacks>(relaxed = true)
        val bitmap = mockk<Bitmap>(relaxed = true)

        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { scm.isReady } returns true
        every { cb.isRecording() } returns false
        every { cb.isImageCollecting() } returns false
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_FULL
        every { cb.getCurrentFetchJob() } returns null
        every { pipeline.looksLikeQuestion(any()) } returns true

        coEvery { scm.captureScreen() } returns bitmap
        coEvery { pipeline.askVlmDirect(any(), any(), any()) } returns Result.failure(Exception("VLM error"))
        coEvery { pipeline.recognizeOcr(any()) } returns Result.success("1. 降级识别题目？")

        CaptureHandler(scm, pipeline, recorder, scope, cb, context).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { pipeline.askVlmDirect(any(), any(), any()) }
        coVerify(exactly = 1) { pipeline.recognizeOcr(any()) }
        verify(exactly = 1) { cb.onTextRecognized("1. 降级识别题目？", null) }
        verify(exactly = 0) { cb.onDirectAnswersReady(any(), any()) }
    }

    @Test
    fun `CaptureHandler 在不同模型开启 VLM 时仍保持两段式提字再转发`() = runBlocking {
        mockkObject(AppConfig)
        val testScheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val context = mockk<Context>(relaxed = true)
        val scm = mockk<ScreenCaptureManager>(relaxed = true)
        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val recorder = mockk<RecordingCoordinator>(relaxed = true)
        val cb = mockk<CaptureHandlerCallbacks>(relaxed = true)
        val bitmap = mockk<Bitmap>(relaxed = true)

        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns false
        every { scm.isReady } returns true
        every { cb.isRecording() } returns false
        every { cb.isImageCollecting() } returns false
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_FULL
        every { cb.getCurrentFetchJob() } returns null

        val filter = VisionFilterResult(hasQuestions = true, questionCount = 1, extractedText = "提字结果")
        coEvery { scm.captureScreen() } returns bitmap
        coEvery { pipeline.recognizeVlm(any()) } returns Result.success(filter)

        CaptureHandler(scm, pipeline, recorder, scope, cb, context).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 0) { pipeline.askVlmDirect(any(), any(), any()) }
        coVerify(exactly = 1) { pipeline.recognizeVlm(any()) }
        verify(exactly = 1) { cb.onTextRecognized("提字结果", filter) }
    }

    // ── 5. RecordingCoordinator 单次 VLM 直答 ─────────────────────────────────

    @Test
    fun `RecordingCoordinator 在同模型开启 VLM 时单次直答不再调用 askLlm`() = runBlocking {
        mockkObject(AppConfig)
        mockkObject(OpenAIClient)
        mockkObject(Constants)
        mockkObject(MyApplication.Companion)

        every { AppConfig.getMaxConcurrency() } returns 3
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        coEvery { OpenAIClient.isNetworkAvailable() } returns true
        every { Constants.buildRecordingSystemPrompt(any(), any(), any(), any()) } returns "rec_prompt"
        every { MyApplication.getString(any<Int>()) } returns "LABEL"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "LABEL"

        val pipeline = mockk<CapturePipeline>(relaxed = true)
        val callbacks = mockk<RecordingCoordinator.Callbacks>(relaxed = true)
        val bitmap = mockk<Bitmap>(relaxed = true).also { every { it.isRecycled } returns false }
        val directAnswers = listOf(AIAnswer("录题直答题目?", "选择题", "C", listOf("A. 1", "B. 2", "C. 3")))

        coEvery { pipeline.askVlmDirect(any(), any(), any()) } returns Result.success(directAnswers)

        val latch = CountDownLatch(1)
        var capturedResults: List<Pair<Int, String>> = emptyList()
        every { callbacks.onResultsAvailable(any(), any(), any(), any(), any(), any()) } answers {
            capturedResults = firstArg()
            latch.countDown()
        }

        val coordinator = RecordingCoordinator(pipeline, CoroutineScope(Dispatchers.Unconfined), callbacks)
        coordinator.start()
        coordinator.processBitmap(bitmap)

        val deadline = System.currentTimeMillis() + 3_000L
        while (coordinator.totalQuestions == 0 && System.currentTimeMillis() < deadline) {
            delay(10)
        }
        delay(50)

        coordinator.stop()
        assertTrue("应及时回调录题结果", latch.await(3, TimeUnit.SECONDS))
        assertEquals(1, capturedResults.size)
        coVerify(exactly = 1) { pipeline.askVlmDirect(any(), any(), "rec_prompt") }
        coVerify(exactly = 0) { pipeline.recognizeVlm(any()) }
        coVerify(exactly = 0) { pipeline.askLlm(any(), any(), any(), any()) }
    }
}
