package com.hwb.aianswerer

import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.ui.components.FloatingStatus
import com.hwb.aianswerer.utils.AppLog
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoCopyBehaviorTest {

    private lateinit var viewModel: FloatingWindowViewModel
    private lateinit var mockCtx: FloatingWindowViewModel.ServiceContext
    private lateinit var mockRecorder: RecordingCoordinator
    private val copiedTexts = mutableListOf<String>()
    private var copySucceeds = true

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(AppConfig)
        mockkObject(MyApplication.Companion)
        every { MyApplication.getString(any<Int>()) } returns "SECTION"
        every { MyApplication.getString(any<Int>(), *anyVararg()) } returns "SECTION"
        every { AppConfig.getShowAnswerCardQuestion() } returns false
        every { AppConfig.getShowAnswerCardOptions() } returns false
        every { AppConfig.getAutoCopy() } returns true
        mockkObject(AppLog)
        every { AppLog.d(any(), any()) } just runs
        every { AppLog.w(any(), any(), any()) } just runs

        mockCtx = mockk(relaxed = true)
        every { mockCtx.copyToClipboard(any()) } answers {
            copiedTexts.add(firstArg())
            copySucceeds
        }
        mockRecorder = mockk(relaxed = true)
        viewModel = FloatingWindowViewModel()
        viewModel.initialize(mockCtx)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun choice(text: String, type: String = "选择题") = AIAnswer("题目", type, text)

    @Test
    fun `直答 VLM 开启自动复制时只复制纯答案`() {
        viewModel.captureCallbacks.onDirectAnswersReady(listOf(choice("B. 任天堂")), null)

        assertEquals(listOf("B"), copiedTexts)
        assertEquals("答案已复制", viewModel.statusMessage.value)
        assertEquals(FloatingStatus.Success, viewModel.floatingStatus.value)
    }

    @Test
    fun `关闭自动复制时不写剪贴板`() {
        every { AppConfig.getAutoCopy() } returns false
        viewModel.captureCallbacks.onDirectAnswersReady(listOf(choice("B. 任天堂")), null)

        assertTrue(copiedTexts.isEmpty())
        assertEquals("答案已生成", viewModel.statusMessage.value)
    }

    @Test
    fun `复制失败时状态不显示已复制`() {
        copySucceeds = false
        viewModel.captureCallbacks.onDirectAnswersReady(listOf(choice("B. 任天堂")), null)

        assertEquals(listOf("B"), copiedTexts)
        assertEquals("答案已生成", viewModel.statusMessage.value)
        verify { AppLog.w("VM", "auto-copy failed or empty answer", null) }
    }

    @Test
    fun `多题答案按行复制纯答案且不带题号`() {
        viewModel.captureCallbacks.onDirectAnswersReady(
            listOf(choice("B. 任天堂"), choice("叶绿体；光", "填空题")),
            null
        )

        assertEquals(listOf("B\n叶绿体；光"), copiedTexts)
    }

    @Test
    fun `普通文本路径按结果到达时的开关状态决定是否复制`() {
        val callbackSlot = slot<(AnswerResult) -> Unit>()
        val fetcher = mockk<AnswerFetcher>()
        every { fetcher.fetchAnswer(any(), any(), capture(callbackSlot)) } just runs

        every { AppConfig.getAutoCopy() } returns false
        viewModel.onTextRecognized("题目文本", null, fetcher)
        assertTrue(copiedTexts.isEmpty())

        every { AppConfig.getAutoCopy() } returns true
        callbackSlot.captured(AnswerResult.Success(listOf(choice("B. 任天堂"))))

        assertEquals(listOf("B"), copiedTexts)
        assertEquals("答案已复制", viewModel.statusMessage.value)
    }

    @Test
    fun `普通文本路径请求期间关闭开关后不复制`() {
        val callbackSlot = slot<(AnswerResult) -> Unit>()
        val fetcher = mockk<AnswerFetcher>()
        every { fetcher.fetchAnswer(any(), any(), capture(callbackSlot)) } just runs

        every { AppConfig.getAutoCopy() } returns true
        viewModel.onTextRecognized("题目文本", null, fetcher)
        every { AppConfig.getAutoCopy() } returns false
        callbackSlot.captured(AnswerResult.Success(listOf(choice("B. 任天堂"))))

        assertTrue(copiedTexts.isEmpty())
        assertEquals("答案已生成", viewModel.statusMessage.value)
    }

    @Test
    fun `多图模式只复制一份纯答案且不带题号`() {
        viewModel.isImageResultActive.value = true
        viewModel.imageCallbacks.onResult(listOf(choice("B. 任天堂")))

        assertEquals(listOf("B"), copiedTexts)
        assertEquals("答案已复制", viewModel.statusMessage.value)
    }

    @Test
    fun `多图模式返回多份答案时只复制首份纯答案`() {
        viewModel.isImageResultActive.value = true
        viewModel.imageCallbacks.onResult(
            listOf(choice("B. 任天堂"), choice("叶绿体；光", "填空题"))
        )

        assertEquals(listOf("B"), copiedTexts)
        assertEquals("答案已复制", viewModel.statusMessage.value)
    }

    @Test
    fun `多图模式关闭自动复制时不写剪贴板`() {
        every { AppConfig.getAutoCopy() } returns false
        viewModel.isImageResultActive.value = true
        viewModel.imageCallbacks.onResult(listOf(choice("B. 任天堂")))

        assertTrue(copiedTexts.isEmpty())
        assertEquals("答案已生成", viewModel.statusMessage.value)
    }

    @Test
    fun `多图模式复制失败时状态不显示已复制`() {
        copySucceeds = false
        viewModel.isImageResultActive.value = true
        viewModel.imageCallbacks.onResult(listOf(choice("B. 任天堂")))

        assertEquals(listOf("B"), copiedTexts)
        assertEquals("答案已生成", viewModel.statusMessage.value)
        verify { AppLog.w("VM", "image auto-copy failed or empty answer", null) }
    }

    @Test
    fun `多图结果在非结果展示期到达时被丢弃且不复制`() {
        viewModel.imageCallbacks.onResult(listOf(choice("B. 任天堂")))

        assertTrue(copiedTexts.isEmpty())
        assertTrue(viewModel.paginatedAnswers.value.isEmpty())
        assertFalse(viewModel.showAnswer.value)
    }

    @Test
    fun `录制模式仅最终结果复制一次且全部答案换行拼接`() {
        viewModel.startRecording(mockRecorder)
        val copyTexts = listOf(1 to "B", 2 to "叶绿体；光")
        every { mockCtx.getString(R.string.recording_all_done, 2) } returns "全部完成"

        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示", 2 to "第2题展示"),
            copyTexts = copyTexts,
            total = 2, skipped = 0, failed = 0, isFinal = false
        )
        assertTrue("partial 结果不应复制", copiedTexts.isEmpty())

        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示", 2 to "第2题展示"),
            copyTexts = copyTexts,
            total = 2, skipped = 0, failed = 0, isFinal = true
        )
        assertEquals(listOf("B\n叶绿体；光"), copiedTexts)
        assertEquals("全部完成", viewModel.statusMessage.value)
    }

    @Test
    fun `录制模式关闭自动复制时不写剪贴板`() {
        every { AppConfig.getAutoCopy() } returns false
        viewModel.startRecording(mockRecorder)
        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示"),
            copyTexts = listOf(1 to "B"),
            total = 1, skipped = 0, failed = 0, isFinal = true
        )
        assertTrue(copiedTexts.isEmpty())
    }

    @Test
    fun `录制模式按题号排序并过滤空白项后复制`() {
        viewModel.startRecording(mockRecorder)
        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示", 2 to "第2题展示"),
            copyTexts = listOf(2 to "叶绿体；光", 1 to "B", 3 to "   "),
            total = 2, skipped = 0, failed = 0, isFinal = true
        )
        assertEquals(listOf("B\n叶绿体；光"), copiedTexts)
    }

    @Test
    fun `录制模式复制失败时不显示已复制`() {
        copySucceeds = false
        every { mockCtx.getString(R.string.recording_all_done, 1) } returns "全部完成"
        viewModel.startRecording(mockRecorder)
        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示"),
            copyTexts = listOf(1 to "B"),
            total = 1, skipped = 0, failed = 0, isFinal = true
        )
        assertEquals(listOf("B"), copiedTexts)
        assertEquals("全部完成，答案已生成", viewModel.statusMessage.value)
        verify { AppLog.w("VM", "recording auto-copy failed or empty answer", null) }
    }

    @Test
    fun `录制模式在最终结果到达前关闭开关后不复制`() {
        viewModel.startRecording(mockRecorder)
        every { AppConfig.getAutoCopy() } returns false
        every { mockCtx.getString(R.string.recording_all_done, 1) } returns "全部完成"
        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示"),
            copyTexts = listOf(1 to "B"),
            total = 1, skipped = 0, failed = 0, isFinal = true
        )

        assertTrue(copiedTexts.isEmpty())
        assertEquals("全部完成", viewModel.statusMessage.value)
    }

    @Test
    fun `录制结果在新捕获开始后到达时不复制`() {
        viewModel.startRecording(mockRecorder)
        viewModel.captureCallbacks.clearAnswers() // 新捕获使旧录制结果失效
        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示"),
            copyTexts = listOf(1 to "B"),
            total = 1, skipped = 0, failed = 0, isFinal = true
        )
        assertTrue(copiedTexts.isEmpty())
    }

    @Test
    fun `过期的直答结果不复制`() {
        viewModel.captureCallbacks.onDirectAnswersReady(
            listOf(choice("B. 任天堂")),
            expectedGeneration = 999
        )
        assertTrue(copiedTexts.isEmpty())
    }

    @Test
    fun `普通文本路径的过期结果不复制`() {
        val callbackSlot = slot<(AnswerResult) -> Unit>()
        val fetcher = mockk<AnswerFetcher>()
        every { fetcher.fetchAnswer(any(), any(), capture(callbackSlot)) } just runs

        viewModel.onTextRecognized("题目文本", null, fetcher)
        viewModel.captureCallbacks.clearAnswers() // 新捕获使旧请求结果失效
        callbackSlot.captured(AnswerResult.Success(listOf(choice("B. 任天堂"))))

        assertTrue(copiedTexts.isEmpty())
    }

    @Test
    fun `隐藏题目和选项后普通追问仍使用完整原始上下文`() {
        val ans = AIAnswer("1+1=?", "选择题", "B. 2", listOf("A. 1", "B. 2"))
        viewModel.captureCallbacks.onDirectAnswersReady(listOf(ans), null)

        val context = viewModel.buildFollowUpContext()
        assertTrue("追问上下文应保留原题干: $context", context.contains("1+1=?"))
        assertTrue("追问上下文应保留选项: $context", context.contains("A. 1"))
        assertTrue("追问上下文应保留答案: $context", context.contains("B. 2"))
        val shown = viewModel.paginatedAnswers.value.first().second
        assertFalse("界面仍应隐藏题目: $shown", shown.contains("1+1=?"))
        assertFalse("界面仍应隐藏选项: $shown", shown.contains("A. 1"))
    }

    @Test
    fun `隐藏题目和选项后多图追问仍使用完整原始上下文`() {
        val ans = AIAnswer("2+2=?", "选择题", "B. 4", listOf("A. 3", "B. 4"))
        viewModel.isImageResultActive.value = true
        viewModel.imageCallbacks.onResult(listOf(ans))

        val context = viewModel.buildFollowUpContext()
        assertTrue("多图追问上下文应保留原题干: $context", context.contains("2+2=?"))
        assertTrue("多图追问上下文应保留选项: $context", context.contains("A. 3"))
        val shown = viewModel.paginatedAnswers.value.first().second
        assertFalse(shown.contains("2+2=?"))
        assertFalse(shown.contains("A. 3"))
    }

    @Test
    fun `旧追问回复在新多图结果到达后不得写入新会话`() {
        val fetcher = mockk<AnswerFetcher>()
        viewModel.answerFetcher = fetcher
        val callbackSlot = slot<(FollowUpResult) -> Unit>()
        every { fetcher.fetchFollowUp(any(), any(), any(), capture(callbackSlot)) } just runs
        viewModel.paginatedAnswers.value = listOf(1 to "旧题目")
        viewModel.submitFollowUp("旧题目的追问")
        assertTrue(viewModel.isFollowUpLoading.value)

        viewModel.isImageResultActive.value = true
        viewModel.imageCallbacks.onResult(listOf(choice("B. 新多图题")))
        assertFalse("新多图结果应复位旧追问 loading", viewModel.isFollowUpLoading.value)

        callbackSlot.captured(FollowUpResult.Success("旧题目的迟到回复"))
        assertTrue("迟到旧回复不得写入新多图会话", viewModel.followUpTurns.value.isEmpty())
        assertFalse(viewModel.isFollowUpLoading.value)
        assertNull(viewModel.followUpError.value)
    }

    @Test
    fun `录制中间题失败时暂停自动复制并提示缺失题号`() {
        viewModel.startRecording(mockRecorder)
        every { mockCtx.getString(R.string.recording_all_done, 3) } returns "全部完成"
        viewModel.recordingCallbacks.onResultsAvailable(
            answers = listOf(1 to "第1题展示", 3 to "第3题展示"),
            copyTexts = listOf(1 to "A", 3 to "C"),
            total = 3, skipped = 0, failed = 1, isFinal = true
        )

        assertTrue("失败缺口存在时不得覆盖剪贴板", copiedTexts.isEmpty())
        val message = viewModel.statusMessage.value.orEmpty()
        assertTrue("应明确提示缺失题号: $message", message.contains("缺失第 2 题"))
        assertTrue("应说明已暂停自动复制: $message", message.contains("已暂停自动复制"))
        assertFalse(message.contains("答案已复制"))
    }
}
