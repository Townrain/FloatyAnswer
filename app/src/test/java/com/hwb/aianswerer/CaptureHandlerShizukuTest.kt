package com.hwb.aianswerer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.capture.ScreenCropPixels
import com.hwb.aianswerer.capture.ScreenReadStatus
import com.hwb.aianswerer.capture.ShizukuScreenReadResult
import com.hwb.aianswerer.capture.ShizukuScreenReader
import com.hwb.aianswerer.capture.shizuku.ShizukuCaptureBackend
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.utils.ImageCropUtil
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureHandlerShizukuTest {

    private val context: Context = mockk<Context>(relaxed = true).apply {
        every { packageName } returns "com.hwb.aianswerer"
        every { getString(any(), *anyVararg()) } returns "mock"
        every { getString(any()) } returns "mock"
        every { getString(R.string.root_capture_unavailable) } returns "Root 截屏不可用"
        every { cacheDir } returns File("/tmp/mock_cache")
    }
    private val testScheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private lateinit var mediaBackend: ScreenCaptureBackend
    private lateinit var shizukuBackend: ScreenCaptureBackend
    private lateinit var shizukuReader: ShizukuScreenReader
    private lateinit var pipeline: CapturePipeline
    private lateinit var recorder: RecordingCoordinator
    private lateinit var cb: CaptureHandlerCallbacks
    private lateinit var bitmap: Bitmap

    @Before
    fun setUp() {
        mockkObject(AppConfig)
        mockkObject(ImageCropUtil)
        mediaBackend = mockk(relaxed = true)
        shizukuBackend = mockk(relaxed = true)
        shizukuReader = mockk(relaxed = true)
        pipeline = mockk(relaxed = true)
        recorder = mockk(relaxed = true)
        cb = mockk(relaxed = true)
        bitmap = mockk(relaxed = true)

        every { AppConfig.getCaptureChannel() } returns CaptureChannel.SHIZUKU
        every { AppConfig.isShizukuForceVisionEnabled() } returns false
        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVisionConfigValid() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns true
        every { AppConfig.getOutputLanguage() } returns "中文"
        every { AppConfig.getQuestionTypes() } returns setOf("单选题")
        every { AppConfig.getMaxConcurrency() } returns 10

        every { shizukuBackend.isReady } returns true
        every { cb.isRecording() } returns false
        every { cb.isImageCollecting() } returns false
        every { cb.isVisionEnabled() } returns true
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_FULL
        every { cb.getSavedCropRect() } returns null
        every { cb.getCurrentFetchJob() } returns null
        every { cb.isStealthModeEnabled() } returns false
        every { cb.getFloatButtonSizeDp() } returns 40
        every { cb.getDensity() } returns 2f
        every { pipeline.looksLikeQuestion(any()) } returns true
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun createHandler() = CaptureHandler(
        screenCaptureManager = mediaBackend,
        pipeline = pipeline,
        recorder = recorder,
        serviceScope = scope,
        callbacks = cb,
        context = context,
        shizukuCaptureBackend = shizukuBackend,
        shizukuScreenReader = shizukuReader
    )

    @Test
    fun `Shizuku mode pure text uses screen read directly without taking screenshot`() = runBlocking {
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "1. 下列哪个是地球的卫星？A. 月球 B. 太阳",
            hasContentImage = false
        )

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { shizukuReader.readScreen("com.hwb.aianswerer", null) }
        coVerify(exactly = 0) { shizukuBackend.captureScreen() }
        coVerify(exactly = 0) { mediaBackend.captureScreen() }
        verify { cb.onTextRecognized("1. 下列哪个是地球的卫星？A. 月球 B. 太阳", null) }
    }

    @Test
    fun `Root mode uses the root capture backend and keeps the MediaProjection backend idle`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { AppConfig.isVisionEnabled() } returns false
        every { cb.isVisionEnabled() } returns false
        val rootBackend = mockk<ScreenCaptureBackend>(relaxed = true)
        every { rootBackend.isReady } returns true
        coEvery { rootBackend.captureScreen() } returns bitmap
        coEvery { pipeline.recognizeOcr(any()) } returns Result.success("Root 截图题目")

        CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = shizukuBackend,
            shizukuScreenReader = shizukuReader,
            rootCaptureBackend = rootBackend
        ).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { rootBackend.captureScreen() }
        coVerify(exactly = 0) { mediaBackend.captureScreen() }
        coVerify(exactly = 0) { shizukuBackend.captureScreen() }
        verify { cb.onTextRecognized("Root 截图题目", null) }
    }

    @Test
    fun `Shizuku mode warms up ShizukuCaptureBackend before dropping stealth protection`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.SHIZUKU
        every { AppConfig.isShizukuForceVisionEnabled() } returns true
        every { AppConfig.isVisionEnabled() } returns false
        every { cb.isVisionEnabled() } returns false
        every { cb.isStealthModeEnabled() } returns true
        val realShizukuBackend = mockk<ShizukuCaptureBackend>(relaxed = true)
        every { realShizukuBackend.isReady } returns true
        coEvery { realShizukuBackend.prepareService() } just Runs
        coEvery { realShizukuBackend.captureScreen() } returns bitmap
        coEvery { pipeline.recognizeOcr(any()) } returns Result.success("Shizuku 隐身题目")

        CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = realShizukuBackend,
            shizukuScreenReader = shizukuReader
        ).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerifyOrder {
            realShizukuBackend.prepareService()
            cb.setWindowAlpha(0f)
            cb.setFlagSecure(false)
            realShizukuBackend.captureScreen()
            cb.setFlagSecure(true)
        }
    }

    @Test
    fun `Root mode warms up RootCaptureBackend before dropping stealth protection`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { AppConfig.isVisionEnabled() } returns false
        every { cb.isVisionEnabled() } returns false
        every { cb.isStealthModeEnabled() } returns true
        val rootBackend = mockk<com.hwb.aianswerer.capture.root.RootCaptureBackend>(relaxed = true)
        every { rootBackend.isReady } returns true
        coEvery { rootBackend.prepareServer() } just Runs
        coEvery { rootBackend.captureScreen() } returns bitmap
        coEvery { pipeline.recognizeOcr(any()) } returns Result.success("Root 隐身题目")

        CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = shizukuBackend,
            shizukuScreenReader = shizukuReader,
            rootCaptureBackend = rootBackend
        ).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerifyOrder {
            rootBackend.prepareServer()
            cb.setWindowAlpha(0f)
            cb.setFlagSecure(false)
            rootBackend.captureScreen()
            cb.setFlagSecure(true)
        }
    }

    @Test
    fun `Root recording mode reports concrete error without retry or accessibility fallback`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAccessibilityCaptureMode() } returns true
        every { cb.isRecording() } returns true
        val rootBackend = mockk<ScreenCaptureBackend>(relaxed = true)
        every { rootBackend.isReady } returns true
        coEvery { rootBackend.captureScreen() } throws
            com.hwb.aianswerer.capture.root.RootCaptureBackend.ProtectedScreenException("受 FLAG_SECURE 保护")

        CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = shizukuBackend,
            shizukuScreenReader = shizukuReader,
            rootCaptureBackend = rootBackend
        ).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { rootBackend.captureScreen() }
        verify { cb.showError("受 FLAG_SECURE 保护") }
        verify(exactly = 0) { recorder.processText(any()) }
    }

    @Test
    fun `Root image collecting mode fails fast when backend is not ready`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { cb.isImageCollecting() } returns true
        val rootBackend = mockk<ScreenCaptureBackend>(relaxed = true)
        every { rootBackend.isReady } returns false

        CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = shizukuBackend,
            shizukuScreenReader = shizukuReader,
            rootCaptureBackend = rootBackend
        ).handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 0) { rootBackend.captureScreen() }
        verify(exactly = 1) { cb.showError(match { it.contains("Root") }) }
    }

    @Test
    fun `Root normal mode reports concrete localized error without hardcoded prefix`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAccessibilityCaptureMode() } returns false
        val rootBackend = mockk<ScreenCaptureBackend>(relaxed = true)
        every { rootBackend.isReady } returns true
        coEvery { rootBackend.captureScreen() } throws
            com.hwb.aianswerer.capture.root.RootCaptureBackend.ProtectedScreenException(
                "Current page is protected by FLAG_SECURE"
            )

        CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = shizukuBackend,
            shizukuScreenReader = shizukuReader,
            rootCaptureBackend = rootBackend
        ).handleCapture()
        testScheduler.advanceUntilIdle()

        verify(exactly = 1) { cb.showError("Current page is protected by FLAG_SECURE") }
    }

    @Test
    fun `normal mode with each-crop allows cancelling slow Root capture before crop page opens`() = runBlocking {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_EACH
        var currentJob: kotlinx.coroutines.Job? = null
        every { cb.getCurrentFetchJob() } answers { currentJob }
        every { cb.setCurrentFetchJob(any()) } answers { currentJob = firstArg() }

        val rootBackend = mockk<com.hwb.aianswerer.capture.root.RootCaptureBackend>(relaxed = true)
        every { rootBackend.isReady } returns true
        coEvery { rootBackend.prepareServer() } coAnswers { kotlinx.coroutines.awaitCancellation() }

        val handler = CaptureHandler(
            screenCaptureManager = mediaBackend,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = scope,
            callbacks = cb,
            context = context,
            shizukuCaptureBackend = shizukuBackend,
            shizukuScreenReader = shizukuReader,
            rootCaptureBackendProvider = { rootBackend }
        )

        handler.handleCapture()
        testScheduler.advanceTimeBy(100)
        assertTrue(currentJob?.isActive == true)

        // 裁剪页尚未弹出时再次点击应取消当前耗时捕获，而不是误报"请先确认或取消当前裁剪"
        handler.handleCapture()
        testScheduler.advanceUntilIdle()

        assertNull(currentJob)
        verify(exactly = 0) { cb.showToast(any()) }
        coVerify(exactly = 0) { rootBackend.captureScreen() }
    }

    @Test
    fun `Shizuku mode with VLM falls back to silent screenshot and VLM direct when image detected`() = runBlocking {
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "如图所示，求角 ABC 的度数？",
            hasContentImage = true,
            imageReason = "content_image(480x320)"
        )
        coEvery { shizukuBackend.captureScreen() } returns bitmap
        val directAnswers = listOf(AIAnswer("如图所示，求角 ABC 的度数？", "单选题", "B"))
        coEvery { pipeline.askVlmDirect(bitmap, any(), any()) } returns Result.success(directAnswers)

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { shizukuBackend.captureScreen() }
        coVerify(exactly = 1) { pipeline.askVlmDirect(bitmap, any(), any()) }
        coVerify(exactly = 0) { pipeline.recognizeOcr(any()) }
        verify { cb.onDirectAnswersReady(directAnswers, any()) }
    }

    @Test
    fun `Shizuku mode without VLM falls back to silent screenshot and local OCR when read fails`() = runBlocking {
        every { cb.isVisionEnabled() } returns false
        every { AppConfig.isVisionEnabled() } returns false
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.UNAVAILABLE,
            errorMessage = "UiAutomation busy"
        )
        coEvery { shizukuBackend.captureScreen() } returns bitmap
        coEvery { pipeline.recognizeOcr(bitmap) } returns Result.success("2. OCR识别到的题目？")

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { shizukuBackend.captureScreen() }
        coVerify(exactly = 1) { pipeline.recognizeOcr(bitmap) }
        coVerify(exactly = 0) { pipeline.askVlmDirect(any(), any(), any()) }
        verify { cb.onTextRecognized("2. OCR识别到的题目？", null) }
    }

    @Test
    fun `Shizuku mode falls back to read text when screencap hits FLAG_SECURE protection`() = runBlocking {
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "这是一道受保护页面里的选择题，下列哪项正确？A.1 B.2",
            hasContentImage = true,
            imageReason = "content_image(300x200)"
        )
        coEvery { shizukuBackend.captureScreen() } throws ShizukuCaptureBackend.ProtectedScreenException("FLAG_SECURE")

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify { cb.showToast(match { it.contains("改用读屏文本") }) }
        verify { cb.onTextRecognized("这是一道受保护页面里的选择题，下列哪项正确？A.1 B.2", null) }
    }

    @Test
    fun `protected screen fallback rejects text that is not a question`() = runBlocking {
        every { pipeline.looksLikeQuestion(any()) } returns false
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "账户余额 12345678",
            hasContentImage = true,
            imageReason = "content_image(300x200)"
        )
        coEvery { shizukuBackend.captureScreen() } throws ShizukuCaptureBackend.ProtectedScreenException("FLAG_SECURE")

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify(exactly = 0) { cb.onTextRecognized(any(), any()) }
        verify { cb.showError(any()) }
    }

    @Test
    fun `protected screen fallback rejects incomplete clipped crop text`() = runBlocking {
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "这是一道看起来像题目的文本？A.1 B.2",
            hasContentImage = true,
            textSelectionIncomplete = true
        )
        coEvery { shizukuBackend.captureScreen() } throws ShizukuCaptureBackend.ProtectedScreenException("FLAG_SECURE")

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify(exactly = 0) { cb.onTextRecognized(any(), any()) }
        verify { cb.showError(any()) }
    }

    @Test
    fun `Shizuku mode passes savedCropRect pixels to screen reader in CROP_MODE_ONCE`() = runBlocking {
        // Pure JVM unit test: android.graphics.PointF constructor is stubbed, assign public fields directly
        val topLeft = PointF().apply { x = 100f; y = 200f }
        val bottomRight = PointF().apply { x = 900f; y = 1200f }
        val savedRect = CropRect(topLeft, bottomRight)
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_ONCE
        every { cb.getSavedCropRect() } returns savedRect
        val cropSlot = slot<ScreenCropPixels>()
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", capture(cropSlot)) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "裁剪区内的题目？A. 是 B. 否",
            hasContentImage = false
        )

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        assertEquals(ScreenCropPixels(100, 200, 900, 1200), cropSlot.captured)
        verify { cb.onTextRecognized("裁剪区内的题目？A. 是 B. 否", null) }
    }

    @Test
    fun `Shizuku mode shows clear error when Shizuku backend is not ready`() = runBlocking {
        every { shizukuBackend.isReady } returns false

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify { cb.showError(match { it.contains("Shizuku 未运行或未授权") }) }
        coVerify(exactly = 0) { shizukuReader.readScreen(any(), any()) }
        coVerify(exactly = 0) { shizukuBackend.captureScreen() }
    }

    @Test
    fun `Shizuku recording mode uses screen text directly when clean`() = runBlocking {
        every { cb.isRecording() } returns true
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "录制题目文本？A. 1 B. 2",
            hasContentImage = false
        )

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify { cb.incRecordingCaptureCount() }
        verify { recorder.processText("录制题目文本？A. 1 B. 2") }
        coVerify(exactly = 0) { shizukuBackend.captureScreen() }
    }

    @Test
    fun `Shizuku multi-image collection keeps text-only material without a question`() = runBlocking {
        val material = "第一段阅读材料讲述了地球和月球的形成过程。"
        every { cb.isImageCollecting() } returns true
        every { cb.beginImageCapture() } returns 123L
        every { pipeline.looksLikeQuestion(material) } returns false
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = material
        )

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify(exactly = 1) { cb.onImageText(material, 123L) }
        coVerify(exactly = 0) { shizukuBackend.captureScreen() }
    }

    @Test
    fun `Shizuku multi-image collection still takes a screenshot for incomplete text`() = runBlocking {
        val material = "这段阅读材料只读到了最后一句。"
        every { cb.isImageCollecting() } returns true
        every { cb.beginImageCapture() } returns 123L
        every { pipeline.looksLikeQuestion(material) } returns false
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = material,
            textSelectionIncomplete = true
        )
        coEvery { shizukuBackend.captureScreen() } returns bitmap

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { shizukuBackend.captureScreen() }
        verify(exactly = 1) { cb.onImageBitmap(bitmap, 123L) }
        verify(exactly = 0) { cb.onImageText(any(), any()) }
    }

    @Test
    fun `Shizuku image collection mode falls back to silent screenshot when image detected`() = runBlocking {
        every { cb.isImageCollecting() } returns true
        coEvery { shizukuReader.readScreen("com.hwb.aianswerer", null) } returns ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "包含图表的题干",
            hasContentImage = true
        )
        coEvery { shizukuBackend.captureScreen() } returns bitmap

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { shizukuBackend.captureScreen() }
        verify { cb.onImageBitmap(bitmap) }
    }

    @Test
    fun `Shizuku recording error does not get overwritten by Idle or recording indicator`() = runBlocking {
        every { cb.isRecording() } returns true
        every { shizukuBackend.isReady } returns false

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify(exactly = 1) { cb.showError(match { it.contains("Shizuku 未运行或未授权") }) }
        verify(exactly = 0) { cb.setStatus(FloatingStatus.Idle) }
        verify(exactly = 0) { cb.setStatusMessage(any()) }
    }

    @Test
    fun `Shizuku image collection error does not get overwritten by Idle`() = runBlocking {
        every { cb.isImageCollecting() } returns true
        every { shizukuBackend.isReady } returns false

        createHandler().handleCapture()
        testScheduler.advanceUntilIdle()

        verify(exactly = 1) { cb.showError(match { it.contains("Shizuku 未运行或未授权") }) }
        verify(exactly = 0) { cb.setStatus(FloatingStatus.Idle) }
    }
}
