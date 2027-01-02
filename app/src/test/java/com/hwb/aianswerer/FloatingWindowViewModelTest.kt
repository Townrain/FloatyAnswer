package com.hwb.aianswerer

import androidx.compose.runtime.mutableStateOf
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.FloatingStatus
import io.mockk.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FloatingWindowViewModelTest {

    private lateinit var viewModel: FloatingWindowViewModel
    private lateinit var mockCtx: FloatingWindowViewModel.ServiceContext
    private lateinit var mockRecorder: RecordingCoordinator

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockCtx = mockk(relaxed = true)
        mockRecorder = mockk(relaxed = true)
        viewModel = FloatingWindowViewModel()
        viewModel.initialize(mockCtx)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    // ── Initial state ──

    @Test
    fun `initial state has answer hidden`() {
        assertNull(viewModel.answerText.value)
        assertFalse(viewModel.showAnswer.value)
    }

    @Test
    fun `initial state is Idle`() {
        assertEquals(FloatingStatus.Idle, viewModel.floatingStatus.value)
    }

    @Test
    fun `initial state not recording`() {
        assertFalse(viewModel.isRecording.value)
        assertEquals(0, viewModel.recordingCaptureCount.value)
    }

    @Test
    fun `initial recording answers are empty`() {
        assertTrue(viewModel.recordingAnswers.value.isEmpty())
        assertTrue(viewModel.recordingCopyTexts.value.isEmpty())
        assertTrue(viewModel.paginatedAnswers.value.isEmpty())
    }

    // ── startRecording ──

    @Test
    fun `startRecording resets all recording state`() {
        // Set dirty state first
        viewModel.isRecording.value = false
        viewModel.recordingCaptureCount.value = 5
        viewModel.recordingSkippedCount.value = 3
        viewModel.recordingFailedCount.value = 2
        viewModel.recordingAnswers.value = listOf(1 to "old answer")
        viewModel.paginatedAnswers.value = listOf(1 to "old paginated")
        viewModel.showAnswer.value = true
        viewModel.answerText.value = "old text"
        viewModel.floatingStatus.value = FloatingStatus.Error

        viewModel.startRecording(mockRecorder)

        assertTrue(viewModel.isRecording.value)
        assertEquals(0, viewModel.recordingCaptureCount.value)
        assertEquals(0, viewModel.recordingSkippedCount.value)
        assertEquals(0, viewModel.recordingFailedCount.value)
        assertTrue(viewModel.recordingAnswers.value.isEmpty())
        assertTrue(viewModel.paginatedAnswers.value.isEmpty())
        assertFalse(viewModel.showAnswer.value)
        assertNull(viewModel.answerText.value)
        assertEquals(FloatingStatus.Idle, viewModel.floatingStatus.value)
    }

    @Test
    fun `startRecording calls recorder start`() {
        viewModel.startRecording(mockRecorder)
        verify { mockRecorder.start() }
    }

    @Test
    fun `startRecording cancels current fetch job`() {
        val mockJob = mockk<kotlinx.coroutines.Job>(relaxed = true)
        viewModel.currentFetchJob = mockJob

        viewModel.startRecording(mockRecorder)

        verify { mockJob.cancel() }
        assertNull(viewModel.currentFetchJob)
    }

    // ── stopRecording ──

    @Test
    fun `stopRecording sets isRecording to false`() {
        viewModel.isRecording.value = true
        every { mockRecorder.stop() } returns RecordingCoordinator.StopResult.NothingToShow

        viewModel.stopRecording(mockRecorder)

        assertFalse(viewModel.isRecording.value)
    }

    @Test
    fun `stopRecording NothingToShow shows toast`() {
        every { mockRecorder.stop() } returns RecordingCoordinator.StopResult.NothingToShow
        every { mockCtx.getString(any()) } returns "无截图"

        viewModel.stopRecording(mockRecorder)

        verify { mockCtx.showToast(any()) }
    }

    @Test
    fun `stopRecording Processing sets status`() {
        every { mockRecorder.stop() } returns RecordingCoordinator.StopResult.Processing(5, 0)
        every { mockCtx.getString(any(), any<Int>()) } returns "处理中"
        every { mockCtx.getString(any()) } returns "已停止"

        viewModel.stopRecording(mockRecorder)

        assertTrue(viewModel.isProcessingRecording.value)
        assertEquals(FloatingStatus.GettingAnswer, viewModel.floatingStatus.value)
    }

    // ── showErrorMessage ──

    @Test
    fun `showErrorMessage sets error status`() {
        viewModel.showErrorMessage("测试错误")

        assertEquals(FloatingStatus.Error, viewModel.floatingStatus.value)
        assertEquals("测试错误", viewModel.statusMessage.value)
    }

    // ── refreshSettingsFromApp ──

    @Test
    fun `refreshSettingsFromApp does not crash`() {
        viewModel.refreshSettingsFromApp()
        // Should not throw
    }

    // ── answerCallbacks ──

    @Test
    fun `answerCallbacks onStatus updates floatingStatus and message`() {
        viewModel.answerCallbacks.onStatus(FloatingStatus.GettingAnswer, "获取答案中...")

        assertEquals(FloatingStatus.GettingAnswer, viewModel.floatingStatus.value)
        assertEquals("获取答案中...", viewModel.statusMessage.value)
    }

    @Test
    fun `answerCallbacks onError shows error to user`() {
        viewModel.answerCallbacks.onError("网络错误")

        verify { mockCtx.showErrorToUser("网络错误") }
    }

    @Test
    fun `answerCallbacks onToast shows toast`() {
        viewModel.answerCallbacks.onToast("复制成功")

        verify { mockCtx.showToast("复制成功") }
    }

    // ── recordingCallbacks ──

    @Test
    fun `recordingCallbacks onProgressUpdate updates status`() {
        every { mockCtx.getString(any(), any<Int>(), any<Int>()) } returns "处理中 (3/8)"

        viewModel.recordingCallbacks.onProgressUpdate(3, 8)

        assertEquals("处理中 (3/8)", viewModel.statusMessage.value)
        assertEquals(3, viewModel.recordingProcessedCount.value)
    }

    @Test
    fun `recordingCallbacks onError shows error`() {
        viewModel.recordingCallbacks.onError("录制失败")

        verify { mockCtx.showErrorToUser("录制失败") }
    }

    // ── captureCallbacks ──

    @Test
    fun `captureCallbacks isRecording reflects viewModel state`() {
        viewModel.isRecording.value = true
        assertTrue(viewModel.captureCallbacks.isRecording())

        viewModel.isRecording.value = false
        assertFalse(viewModel.captureCallbacks.isRecording())
    }

    @Test
    fun `captureCallbacks getCropMode reads from viewModel`() {
        viewModel.cropMode = "each"
        assertEquals("each", viewModel.captureCallbacks.getCropMode())
    }

    @Test
    fun `captureCallbacks setHasContent updates both viewModel and context`() {
        viewModel.captureCallbacks.setHasContent(true)

        assertTrue(viewModel.hasContent)
        verify { mockCtx.setHasContent(true) }
    }

    @Test
    fun `captureCallbacks setShowAnswer updates showAnswer`() {
        viewModel.captureCallbacks.setShowAnswer(true)

        assertTrue("Direct answer callback should complete", viewModel.showAnswer.value)
    }

    @Test
    fun `captureCallbacks setCaptureInProgress toggles flag`() {
        viewModel.captureCallbacks.setCaptureInProgress(true)
        assertTrue(viewModel.captureInProgress)

        viewModel.captureCallbacks.setCaptureInProgress(false)
        assertFalse(viewModel.captureInProgress)
    }

    @Test
    fun `captureCallbacks incRecordingCaptureCount increments counter`() {
        assertEquals(0, viewModel.recordingCaptureCount.value)

        val count = viewModel.captureCallbacks.incRecordingCaptureCount()
        assertEquals(1, count)
        assertEquals(1, viewModel.recordingCaptureCount.value)
    }

    // ── 防呆: 录制结果处理中 clearAnswers 跳过清理 ──

    @Test
    fun `clearAnswers skipped while recording results processing`() {
        // 场景: 结束录制后仍在处理（isProcessingRecording=true），误触主按钮不应清空录制答案
        viewModel.isProcessingRecording.value = true
        viewModel.recordingAnswers.value = listOf(1 to "答案1", 2 to "答案2")
        viewModel.recordingCopyTexts.value = listOf(1 to "A")
        viewModel.recordingCaptureCount.value = 2
        viewModel.showAnswer.value = true
        viewModel.answerText.value = "旧答案"

        viewModel.captureCallbacks.clearAnswers()

        // 录制数据被保留，展示状态也保留（等任务完成自动重新弹出）
        assertEquals(2, viewModel.recordingAnswers.value.size)
        assertEquals(2, viewModel.recordingCaptureCount.value)
        assertTrue(viewModel.showAnswer.value)
        assertEquals("旧答案", viewModel.answerText.value)
    }

    @Test
    fun `clearAnswers proceeds when not processing recording`() {
        viewModel.isProcessingRecording.value = false
        viewModel.recordingAnswers.value = listOf(1 to "答案1")
        viewModel.showAnswer.value = true

        viewModel.captureCallbacks.clearAnswers()

        assertTrue(viewModel.recordingAnswers.value.isEmpty())
        assertFalse(viewModel.showAnswer.value)
    }

    @Test
    fun `clearAnswers invalidates an in-flight audio answer display`() {
        mockAnswerDisplayConfig()
        val fetcher = mockk<AnswerFetcher>()
        val callback = slot<(AnswerResult) -> Unit>()
        every { fetcher.fetchAudioAnswer(any(), any(), any(), capture(callback)) } just Runs

        viewModel.submitAudioQuestion("旧语音内容", fetcher)
        viewModel.captureCallbacks.clearAnswers()
        callback.captured(AnswerResult.Success(listOf(AIAnswer("旧语音内容", "问答", "旧答案"))))

        assertFalse(viewModel.showAnswer.value)
        assertFalse(viewModel.isAudioQuestion.value)
        assertTrue(viewModel.paginatedAnswers.value.isEmpty())
    }

    @Test
    fun `new direct VLM answer remains visible when an older audio answer completes`() {
        mockAnswerDisplayConfig()
        val fetcher = mockk<AnswerFetcher>()
        val callback = slot<(AnswerResult) -> Unit>()
        every { fetcher.fetchAudioAnswer(any(), any(), any(), capture(callback)) } just Runs

        viewModel.submitAudioQuestion("旧语音内容", fetcher)
        viewModel.captureCallbacks.clearAnswers()
        val directAnswer = AIAnswer("新截图题目", "问答", "截图答案")
        viewModel.captureCallbacks.onDirectAnswersReady(
            listOf(directAnswer),
            viewModel.captureCallbacks.captureCurrentGeneration()
        )
        callback.captured(AnswerResult.Success(listOf(AIAnswer("旧语音内容", "问答", "迟到语音答案"))))

        assertTrue(viewModel.showAnswer.value)
        assertTrue(viewModel.answerText.value.orEmpty().contains("截图答案"))
        assertFalse(viewModel.answerText.value.orEmpty().contains("迟到语音答案"))
        assertFalse(viewModel.isAudioQuestion.value)
    }

    @Test
    fun `retrying an audio answer preserves the audio prompt and bypasses local bank`() {
        mockAnswerDisplayConfig()
        every { AppConfig.isAudioQuestionModeEnabled() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        val fetcher = mockk<AnswerFetcher>()
        val callbacks = mutableListOf<(AnswerResult) -> Unit>()
        every { fetcher.fetchAudioAnswer(any(), any(), any(), capture(callbacks)) } just Runs

        viewModel.answerFetcher = fetcher
        viewModel.submitAudioQuestion("语音题目", fetcher)
        viewModel.retryWithMainModel()

        verify(exactly = 2) { fetcher.fetchAudioAnswer("语音题目", any(), any(), any()) }
        assertTrue(viewModel.isRetryingWithMainModel.value)
        callbacks.last()(AnswerResult.Error("网络错误"))
        assertFalse(viewModel.isRetryingWithMainModel.value)
        assertEquals("网络错误", viewModel.retryError.value)
    }

    @Test
    fun `edited audio transcript re-ask tracks loading, blocks duplicate clicks, and surfaces errors while card is open`() {
        mockAnswerDisplayConfig()
        val fetcher = mockk<AnswerFetcher>()
        val callbacks = mutableListOf<(AnswerResult) -> Unit>()
        every { fetcher.fetchAudioAnswer(any(), any(), any(), capture(callbacks)) } just Runs

        viewModel.showAnswer.value = true
        viewModel.audioTranscriptEditor.value = "修正后的问题"
        viewModel.submitEditedAudioTranscript(fetcher)
        viewModel.submitEditedAudioTranscript(fetcher)

        verify(exactly = 1) { fetcher.fetchAudioAnswer("修正后的问题", any(), any(), any()) }
        assertTrue(viewModel.isAudioSubmitting.value)

        callbacks.single()(AnswerResult.Error("模型超时"))
        assertFalse(viewModel.isAudioSubmitting.value)
        assertEquals("模型超时", viewModel.audioSubmitError.value)
        verify { mockCtx.showToast("模型超时") }
    }

    @Test
    fun `submitAudioQuestion is deferred while recording mode is active or processing`() {
        mockAnswerDisplayConfig()
        val fetcher = mockk<AnswerFetcher>(relaxed = true)
        var completed = false
        viewModel.isRecording.value = true

        viewModel.submitAudioQuestion("语音内容", fetcher) { completed = true }

        assertTrue(completed)
        verify(exactly = 0) { fetcher.fetchAudioAnswer(any(), any(), any(), any()) }
        assertFalse(viewModel.isAudioQuestion.value)
    }

    @Test
    fun `submitAudioQuestion clears stale recordingAnswers so Window D count stays accurate`() {
        mockAnswerDisplayConfig()
        val fetcher = mockk<AnswerFetcher>(relaxed = true)
        viewModel.recordingAnswers.value = listOf(1 to "旧录题1", 2 to "旧录题2")
        viewModel.recordingCopyTexts.value = listOf(1 to "A", 2 to "B")

        viewModel.submitAudioQuestion("新语音问题", fetcher)

        assertTrue(viewModel.recordingAnswers.value.isEmpty())
        assertTrue(viewModel.recordingCopyTexts.value.isEmpty())
        assertTrue(viewModel.isAudioQuestion.value)
    }

    private fun mockAnswerDisplayConfig() {
        mockkObject(AppConfig, BankConfig)
        mockkObject(Constants)
        mockkObject(MyApplication.Companion)
        every { MyApplication.getString(any<Int>()) } returns "MOCK"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "MOCK"
        every { Constants.buildAudioSystemPrompt(any(), any()) } returns "audio prompt"
        every { AppConfig.getAutoCopy() } returns false
        every { AppConfig.getShowAnswerCardQuestion() } returns true
        every { AppConfig.getShowAnswerCardOptions() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("选择题")
        every { AppConfig.getOutputLanguage() } returns "自动识别"
        every { AppConfig.getCustomSystemPrompt() } returns ""
        every { AppConfig.isApiConfigValid() } returns false
        every { AppConfig.isAudioQuestionModeEnabled() } returns false
        every { BankConfig.isOfflineOnly() } returns false
    }

    @Test
    fun `recording results shown with isRecording false keep capture count`() {
        // 回归：录制 stop 后 isRecording=false、recordingAnswers 非空（结果卡展示中），
        // recordingCaptureCount 必须保持非零，供答案卡 header 显示 "共 N 题"
        // （FloatingWindowContent.totalCount 的 recordingAnswers.isNotEmpty() 分支依赖此状态）
        viewModel.recordingAnswers.value = listOf(1 to "答案1", 2 to "答案2")
        viewModel.recordingCaptureCount.value = 6

        assertFalse(viewModel.isRecording.value)
        assertTrue(viewModel.recordingAnswers.value.isNotEmpty())
        assertEquals(6, viewModel.recordingCaptureCount.value)
    }
}
