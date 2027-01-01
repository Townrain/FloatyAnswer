package com.hwb.aianswerer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.hwb.aianswerer.capture.root.RootCaptureAccess
import com.hwb.aianswerer.capture.root.RootCaptureBackend
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.config.CaptureConfig
import com.hwb.aianswerer.config.ConfigStorage
import com.hwb.aianswerer.models.CropRect
import com.tencent.mmkv.MMKV
import io.mockk.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RootReviewSessionTest {
    private lateinit var backend: RootCaptureBackend
    private lateinit var cb: CaptureHandlerCallbacks
    private lateinit var pipeline: CapturePipeline
    private var recording = false
    private var root = true
    private var setting = false
    private var secure = false
    private var delivered = 0
    @Volatile private var alpha = 1f
    private val entered = CompletableDeferred<Unit>()
    private val canOpen = CountDownLatch(1)
    private val firstDone = CountDownLatch(1)
    private val observed = CopyOnWriteArrayList<Float>()

    @Before fun setup() {
        val context = RuntimeEnvironment.getApplication()
        val bmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val out = ByteArrayOutputStream()
        check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        val png = out.toByteArray()
        bmp.recycle()
        RootCaptureAccess.setAuthorizedForTest(true)
        backend = RootCaptureBackend(context)
        backend.sessionOpener = {
            entered.complete(Unit)
            check(canOpen.await(5, TimeUnit.SECONDS))
            object : RootCaptureBackend.ActiveSessionHandle {
                override val isConnected = true
                override fun capturePngBytes(): ByteArray {
                    if (observed.isEmpty()) Thread.sleep(120)
                    else check(firstDone.await(4, TimeUnit.SECONDS))
                    observed.add(alpha)
                    return png
                }
                override fun stopAndClose() {}
                override fun closeNow() {}
            }
        }
        mockkObject(AppConfig)
        every { AppConfig.getCaptureChannel() } answers {
            if (root) CaptureChannel.ROOT else CaptureChannel.SHIZUKU
        }
        every { AppConfig.isVisionEnabled() } returns false
        every { AppConfig.getMaxConcurrency() } returns 10
        cb = mockk(relaxed = true)
        every { cb.isRecording() } answers { recording }
        every { cb.getCurrentFetchJob() } returns null
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_FULL
        every { cb.isStealthModeEnabled() } answers { setting }
        every { cb.setFlagSecure(any()) } answers { secure = firstArg() }
        every { cb.setWindowAlpha(any()) } answers { alpha = firstArg() }
        every { cb.onRecordingBitmap(any()) } answers {
            delivered++
            firstArg<Bitmap>().recycle()
            firstDone.countDown()
        }
        pipeline = mockk(relaxed = true)
        coEvery { pipeline.recognizeOcr(any()) } coAnswers {
            delivered++
            Result.success("test")
        }
    }

    @After fun cleanup() {
        canOpen.countDown()
        firstDone.countDown()
        backend.releaseAll()
        RootCaptureAccess.accessProbe = null
        RootCaptureAccess.invalidate()
        unmockkAll()
    }

    private fun CoroutineScope.newHandler() = CaptureHandler(
        null, pipeline, mockk(relaxed = true), this, cb,
        RuntimeEnvironment.getApplication(), rootCaptureBackend = backend
    )

    private suspend fun runScenario(change: suspend (CaptureHandler) -> Unit) {
        withTimeout(15000L) {
            val handler = newHandler()
            handler.handleCapture()
            entered.await()
            change(handler)
            canOpen.countDown()
        }
    }

    @Test fun lateAuthorizationAfterInvalidation() = runBlocking {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        RootCaptureAccess.accessProbe = {
            started.countDown()
            resume.await(3, TimeUnit.SECONDS)
        }
        val auth = async(start = CoroutineStart.UNDISPATCHED) { RootCaptureAccess.checkAccessCancellable() }
        assertTrue(started.await(3, TimeUnit.SECONDS))
        RootCaptureAccess.invalidate()
        resume.countDown()
        auth.await()
        assertFalse("late result replaced invalidation", RootCaptureAccess.isAuthorized)
    }

    @Test fun rootAndShizukuMutualExclusionWithInMemoryStore() {
        val mmkv = mockk<MMKV>(relaxed = true)
        var saved: String? = null
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns mmkv
        every { mmkv.encode(ConfigStorage.KEY_CAPTURE_CHANNEL, any<String>()) } answers {
            saved = secondArg()
            true
        }
        every { mmkv.decodeString(ConfigStorage.KEY_CAPTURE_CHANNEL, null) } answers { saved }
        assertFalse(CaptureConfig.isRootCaptureModeEnabled())
        assertFalse(CaptureConfig.isShizukuModeEnabled())
        CaptureConfig.saveShizukuMode(true)
        CaptureConfig.saveRootCaptureMode(true)
        assertTrue(CaptureConfig.isRootCaptureModeEnabled())
        assertFalse(CaptureConfig.isShizukuModeEnabled())
        CaptureConfig.saveShizukuMode(true)
        assertTrue(CaptureConfig.isShizukuModeEnabled())
        assertFalse(CaptureConfig.isRootCaptureModeEnabled())
    }

    @Test fun realBackendSettingsChange() = runBlocking {
        runScenario {
            setting = true
            secure = true
        }
        assertEquals(1, delivered)
        assertEquals("protection after successful capture", setting, secure)
    }

    @Test fun realBackendModeChange() = runBlocking {
        runScenario { root = false }
        assertTrue("old channel captured a frame", observed.isEmpty())
        assertEquals("frames after mode change: " + observed.size + ", sent to OCR", 0, delivered)
    }

    @Test fun realBackendRecordingStop() = runBlocking {
        recording = true
        runScenario { recording = false }
        assertEquals(0, delivered)
        assertEquals("frame count after stop", 0, observed.size)
    }

    @Test fun cropPreferenceMustTakeEffectBeforeVlm() = runBlocking {
        val vm = FloatingWindowViewModel()
        vm.initialize(mockk(relaxed = true))
        vm.cropMode = AppConfig.CROP_MODE_FULL
        every { AppConfig.getCropMode() } returns AppConfig.CROP_MODE_EACH
        every { AppConfig.isStealthModeEnabled() } returns true
        every { AppConfig.isVisionEnabled() } returns true
        every { AppConfig.isVlmSameAsLlm() } returns true
        every { AppConfig.getQuestionTypes() } returns setOf("test")
        vm.refreshSettingsFromApp()
        cb = vm.captureCallbacks
        val sizes = mutableListOf<String>()
        coEvery { pipeline.askVlmDirect(any(), any(), any()) } coAnswers {
            val bitmap = firstArg<Bitmap>()
            sizes.add("${bitmap.width}x${bitmap.height}")
            Result.success(emptyList())
        }
        runScenario { }
        val intent = checkNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        val file = File(checkNotNull(intent.getStringExtra(ImageCropActivity.EXTRA_IMAGE_PATH)))
        try {
            assertTrue(file.length() > 0)
            assertEquals(ImageCropActivity::class.java.name, intent.component?.className)
            assertEquals(vm.captureSessionId, intent.getStringExtra(FloatingWindowService.EXTRA_CAPTURE_SESSION))
            assertTrue("uncropped VLM requests before confirming a crop: $sizes", sizes.isEmpty())
            coVerify(exactly = 0) { pipeline.recognizeOcr(any()) }
        } finally {
            file.delete()
        }
    }

    private fun nextCropFile(expectedTicket: Long = 0L): File {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        val intent = checkNotNull(app.nextStartedActivity)
        assertEquals(ImageCropActivity::class.java.name, intent.component?.className)
        assertEquals(expectedTicket, intent.getLongExtra(FloatingWindowService.EXTRA_PAGE_TICKET, 0L))
        assertNull("only one crop page should open", app.nextStartedActivity)
        return File(checkNotNull(intent.getStringExtra(ImageCropActivity.EXTRA_IMAGE_PATH))).also {
            assertTrue(it.length() > 0)
        }
    }

    @Test fun eachCropRejectsDuplicateClicksBeforeAndAfterOpeningWithoutReservingExtraPages() = runBlocking {
        every { cb.isImageCollecting() } returns true
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_EACH
        every { cb.beginImageCapture() } returns 7L
        withTimeout(15_000L) {
            val handler = newHandler()
            handler.handleCapture()
            entered.await()
            handler.handleCapture()
            firstDone.countDown()
            canOpen.countDown()
            coroutineContext.job.children.toList().joinAll()
            val file = nextCropFile(expectedTicket = 7L)
            try {
                handler.handleCapture()
                coroutineContext.job.children.toList().joinAll()
                assertEquals(1, observed.size)
                assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
                verify(exactly = 1) { cb.beginImageCapture() }
                verify(exactly = 0) { cb.onImageBitmap(any(), any()) }
                assertTrue(file.exists())
                handler.cancelPendingCaptures()
                assertFalse("session ended with a full screenshot still on disk", file.exists())
            } finally {
                file.delete()
            }
        }
    }

    @Test fun firstFixedCropAllowsRetryAfterCancellingPendingSelection() = runBlocking {
        recording = true
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_ONCE
        every { cb.getSavedCropRect() } returns null
        withTimeout(15_000L) {
            val handler = newHandler()
            handler.handleCapture()
            handler.handleCapture()
            firstDone.countDown()
            canOpen.countDown()
            coroutineContext.job.children.toList().joinAll()
            val first = nextCropFile()
            try {
                assertEquals(1, observed.size)
                handler.cancelPendingCaptures()
                assertFalse(first.exists())
                handler.handleCapture()
                coroutineContext.job.children.toList().joinAll()
                val second = nextCropFile()
                try {
                    assertNotEquals(first, second)
                    assertEquals(2, observed.size)
                    verify(exactly = 0) { cb.onRecordingBitmap(any()) }
                    handler.cancelPendingCaptures()
                    assertFalse(second.exists())
                } finally {
                    second.delete()
                }
            } finally {
                first.delete()
            }
        }
    }

    @Test fun savedFixedCropKeepsBothRecordingClicks() = runBlocking {
        recording = true
        every { cb.getCropMode() } returns AppConfig.CROP_MODE_ONCE
        every { cb.getSavedCropRect() } returns CropRect.createDefault(24, 24)
        runScenario { it.handleCapture() }
        assertEquals(2, observed.size)
        assertEquals(2, delivered)
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test fun realBackendNormalSuccess() = runBlocking {
        setting = true
        secure = true
        runScenario { }
        assertEquals(1, delivered)
        assertEquals(listOf(0f), observed.toList())
        assertTrue(secure)
        assertEquals(Constants.STEALTH_ALPHA, alpha)
    }

    @Test fun realBackendCollectionStop() = runBlocking {
        var collecting = true
        every { cb.isImageCollecting() } answers { collecting }
        runScenario { collecting = false }
        verify(exactly = 0) { cb.onImageBitmap(any(), any()) }
        assertEquals("frames after ending multi-image collection", 0, observed.size)
    }

    @Test fun realBackendNewRecordingMustNotReceiveOldFrame() = runBlocking {
        val vm = FloatingWindowViewModel()
        val bridge = mockk<FloatingWindowViewModel.ServiceContext>(relaxed = true)
        every { bridge.onRecordingBitmap(any()) } answers {
            delivered++
            firstArg<Bitmap>().recycle()
        }
        vm.initialize(bridge)
        every { AppConfig.isStealthModeEnabled() } returns true
        val r = mockk<RecordingCoordinator>(relaxed = true)
        every { r.stop() } returns RecordingCoordinator.StopResult.NothingToShow
        vm.startRecording(r)
        cb = vm.captureCallbacks
        runScenario {
            vm.stopRecording(r)
            vm.startRecording(r)
        }
        assertEquals("old capture submitted to the new recording", 0, delivered)
    }

    @Test fun realBackendRecordTwice() = runBlocking {
        recording = true
        runScenario {
            it.handleCapture()
            delay(200)
        }
        assertEquals(2, delivered)
        assertEquals("window alpha during each frame", listOf(0f, 0f), observed.toList())
    }

    @Test fun realBackendCollectionTwiceKeepsPageOrder() = runBlocking {
        every { cb.isImageCollecting() } returns true
        every { cb.beginImageCapture() } returnsMany listOf(1L, 2L)
        val tickets = mutableListOf<Long>()
        every { cb.onImageBitmap(any(), any()) } answers {
            tickets.add(secondArg())
            firstArg<Bitmap>().recycle()
            firstDone.countDown()
        }
        runScenario {
            it.handleCapture()
            delay(200)
        }
        assertEquals(listOf(1L, 2L), tickets)
        assertEquals(listOf(0f, 0f), observed.toList())
        assertEquals(Constants.VISIBLE_ALPHA, alpha)
    }
}
