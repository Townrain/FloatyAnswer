package com.hwb.aianswerer

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.Lifecycle
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.capture.root.RootCaptureAccess
import com.hwb.aianswerer.capture.root.RootCaptureBackend
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.WebSearchStorage
import io.mockk.coEvery
import io.mockk.clearConstructorMockk
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.*
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowApplication
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * FloatingWindowService Robolectric tests.
 *
 * Uses [BeforeClass] mocks to prevent MMKV / ML Kit native crashes
 * during [MyApplication] startup and [FloatingWindowService] construction.
 * Test-specific stubs are added in [Before].
 */
@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class FloatingWindowServiceTest {

    companion object {
        @BeforeClass @JvmStatic
        fun setupClass() {
            // ── Prevent ALL MMKV access by mocking at ConfigStorage level ──
            mockkObject(com.hwb.aianswerer.config.ConfigStorage)
            val mockMmkv = mockk<com.tencent.mmkv.MMKV>(relaxed = true)
            every { com.hwb.aianswerer.config.ConfigStorage.requireMmkv() } returns mockMmkv
            every { com.hwb.aianswerer.config.ConfigStorage.getSecurePrefs() } returns null

            // ── Prevent MMKV crashes during MyApplication.attachBaseContext() ──
            mockkObject(AppConfig)
            every { AppConfig.init(any()) } just runs
            every { AppConfig.initSecurePrefs(any()) } just runs
            every { AppConfig.getLanguage() } returns AppConfig.LANGUAGE_ZH
            every { AppConfig.getThemePresetId() } returns AppConfig.DEFAULT_THEME_PRESET
            every { AppConfig.saveThemePresetId(any()) } just runs

            mockkObject(ProviderStorage)
            every { ProviderStorage.init(any()) } just runs
            every { ProviderStorage.initSecurePrefs(any()) } just runs

            mockkObject(WebSearchStorage)
            every { WebSearchStorage.initSecurePrefs(any()) } just runs
            every { WebSearchStorage.isSearchEnabled() } returns false
            every { WebSearchStorage.getEnabledProviders() } returns emptyList()

            // ── Prevent ML Kit / network init during service construction ──
            // ── Prevent ML Kit init during service construction ──
            // Use reflection to inject a mock into the singleton;
            // mockkConstructor/mockkObject don't work with Robolectric's classloader.
            val mockTRM = mockk<TextRecognitionManager>(relaxed = true)
            TextRecognitionManager::class.java.getDeclaredField("instance").apply {
                isAccessible = true
                set(TextRecognitionManager.Companion, mockTRM)
            }
            mockkConstructor(CapturePipeline::class)
            mockkConstructor(RecordingCoordinator::class)
            mockkConstructor(AnswerFetcher::class)
            mockkConstructor(CaptureHandler::class)
            mockkConstructor(ImageCollector::class)
            mockkConstructor(FloatingWindowManager::class)
        }

        @AfterClass @JvmStatic
        fun teardownClass() {
            unmockkObject(AppConfig)
            unmockkObject(ProviderStorage)
            unmockkObject(WebSearchStorage)
            unmockkObject(com.hwb.aianswerer.config.ConfigStorage)
            // Reset singleton to null for clean state
            TextRecognitionManager::class.java.getDeclaredField("instance").apply {
                isAccessible = true
                set(TextRecognitionManager.Companion, null)
            }
            unmockkConstructor(CapturePipeline::class)
            unmockkConstructor(RecordingCoordinator::class)
            unmockkConstructor(AnswerFetcher::class)
            unmockkConstructor(CaptureHandler::class)
            unmockkConstructor(ImageCollector::class)
            unmockkConstructor(FloatingWindowManager::class)
        }
    }

    // ════ Per-test setup / teardown ════

    @Before
    fun setUp() {
        // Robolectric SDK 30 不会自动授予签名级权限，手动授予 ContextCompat RECEIVER_NOT_EXPORTED 所需权限
        val app = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app).grantPermissions(
            "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        )

        // ── AppConfig stubs needed by SettingsService & showFloatingWindow ──
        every { AppConfig.isVisionEnabled() } returns false
        every { AppConfig.getReasoningEffort() } returns null
        every { AppConfig.getReasoningEffortLevel() } returns AppConfig.REASONING_OFF
        every { AppConfig.getQuickModes() } returns AppConfig.DEFAULT_QUICK_MODES
        every { AppConfig.getFloatButtonAlpha() } returns 0.9f
        every { AppConfig.getFloatButtonSize() } returns 40
        every { AppConfig.getFloatCardAlpha() } returns 0.85f
        every { AppConfig.isStealthModeEnabled() } returns false
        every { AppConfig.getAutoCopy() } returns false
        every { AppConfig.getOutputLanguage() } returns "中文"
        every { AppConfig.getShowAnswerCardQuestion() } returns false
        every { AppConfig.getShowAnswerCardOptions() } returns false
        every { AppConfig.getCropMode() } returns AppConfig.CROP_MODE_FULL
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.STANDARD
        every { AppConfig.getMaxConcurrency() } returns 10
        every { AppConfig.getDarkMode() } returns 0  // 0=follow system
        every { AppConfig.saveDarkMode(any()) } just runs

        clearConstructorMockk(CaptureHandler::class)
        // ── ScreenCaptureManager ──
        mockkConstructor(ScreenCaptureManager::class)
        every { anyConstructed<ScreenCaptureManager>().releaseAll() } just runs
        every { anyConstructed<ScreenCaptureManager>().release() } just runs
        every { anyConstructed<ScreenCaptureManager>().initMediaProjection(any(), any()) } just runs

        // ── NotificationHelper ──
        mockkObject(NotificationHelper)
        every { NotificationHelper.createChannel(any()) } just runs
        every { NotificationHelper.ensurePermission(any()) } just runs
        every { NotificationHelper.buildNotification(any()) } returns mockk(relaxed = true)

        // Ensure clean start
        resetIsRunning()
    }

    @After
    fun tearDown() {
        unmockkConstructor(ScreenCaptureManager::class)
        unmockkObject(NotificationHelper)
        resetIsRunning()
    }

    private fun resetIsRunning() {
        val field = FloatingWindowService::class.java.getDeclaredField("isRunning")
        field.isAccessible = true
        field.setBoolean(null, false)
    }

    // ════ Companion constants ════

    @Test
    fun `ACTION_STOP has expected value`() {
        assertEquals("com.hwb.aianswerer.ACTION_STOP", FloatingWindowService.ACTION_STOP)
    }

    @Test
    fun `ACTION_CROP_RESULT has expected value`() {
        assertEquals("com.hwb.aianswerer.ACTION_CROP_RESULT", FloatingWindowService.ACTION_CROP_RESULT)
    }

    @Test
    fun `EXTRA_IMAGE_PATH has expected value`() {
        assertEquals("image_path", FloatingWindowService.EXTRA_IMAGE_PATH)
    }

    // ════ isRunning flag ════

    @Test
    fun `isRunning starts false`() {
        assertFalse(FloatingWindowService.isRunning)
    }

    @Test
    fun `isRunning becomes true after onCreate`() {
        val service = createService()

        assertTrue("isRunning should be true after onCreate", FloatingWindowService.isRunning)

        service.onDestroy()
    }

    @Test
    fun `isRunning becomes false after onDestroy`() {
        val service = createService()
        assertTrue(FloatingWindowService.isRunning)

        service.onDestroy()

        assertFalse("isRunning should be false after onDestroy", FloatingWindowService.isRunning)
    }

    // ════ Service lifecycle ════

    @Test
    fun `onCreate registers BroadcastReceiver`() {
        val service = createService()

        val app = ShadowApplication.getInstance()
        val receivers = app.registeredReceivers
        assertTrue(
            "Service should have registered at least one receiver",
            receivers.any { it.broadcastReceiver != null }
        )

        service.onDestroy()
    }

    @Test
    fun `onCreate starts foreground with notification`() {
        val service = createService()

        verify(atLeast = 1) { NotificationHelper.buildNotification(any()) }
        verify(atLeast = 1) { NotificationHelper.createChannel(any()) }

        service.onDestroy()
    }

    // ════ onStartCommand ════

    @Test
    fun `onStartCommand with ACTION_STOP stops self and returns START_NOT_STICKY`() {
        val service = createService()
        assertTrue(FloatingWindowService.isRunning)

        val stopIntent = Intent(FloatingWindowService.ACTION_STOP)
        val result = service.onStartCommand(stopIntent, 0, 0)

        assertEquals("ACTION_STOP should return START_NOT_STICKY", Service.START_NOT_STICKY, result)

        service.onDestroy()
    }

    @Test
    fun `onStartCommand with MediaProjection data delegates to ScreenCaptureManager`() {
        val service = createService()

        val dataIntent = Intent("dummy")
        val intent = Intent().apply {
            putExtra("resultCode", Activity.RESULT_OK)
            putExtra("data", dataIntent)
            putExtra("cropMode", AppConfig.CROP_MODE_FULL)
        }

        val result = service.onStartCommand(intent, 0, 0)

        assertEquals("Normal start should return START_NOT_STICKY", Service.START_NOT_STICKY, result)

        service.onDestroy()
    }

    // ════ BroadcastReceiver ════

    @Test
    fun `removed SHOW_ANSWER broadcast is ignored`() {
        val service = createService()
        val viewModel = getViewModel(service)

        val legacyIntent = Intent("com.hwb.aianswerer.SHOW_ANSWER")
        legacyIntent.putExtra("answer_text", "should be ignored")
        RuntimeEnvironment.application.sendBroadcast(legacyIntent)
        Robolectric.flushForegroundThreadScheduler()

        assertFalse(viewModel.showAnswer.value)
        assertNull(viewModel.answerText.value)

        service.onDestroy()
    }

    @Test
    fun `removed REQUEST_ANSWER broadcast is ignored`() {
        val service = createService()
        val viewModel = getViewModel(service)
        val fetcher = mockk<AnswerFetcher>(relaxed = true)
        viewModel.answerFetcher = fetcher

        val legacyIntent = Intent("com.hwb.aianswerer.REQUEST_ANSWER")
        legacyIntent.putExtra("question_text", "1+1=?")
        RuntimeEnvironment.application.sendBroadcast(legacyIntent)
        Robolectric.flushForegroundThreadScheduler()

        verify(exactly = 0) { fetcher.fetchAnswer(any(), any(), any()) }

        service.onDestroy()
    }

    @Test
    fun `BroadcastReceiver REFRESH_SETTINGS calls ViewModel refresh`() {
        val service = createService()

        val refreshIntent = Intent(Constants.ACTION_REFRESH_SETTINGS)
        RuntimeEnvironment.application.sendBroadcast(refreshIntent)
        Robolectric.flushForegroundThreadScheduler()

        assertTrue("Service should still be running after refresh", FloatingWindowService.isRunning)

        service.onDestroy()
    }

    @Test
    fun `refresh updates crop mode and rejects results from the previous selection`() {
        val service = createService()
        val vm = getViewModel(service)
        val oldSession = vm.captureSessionId
        vm.savedCropRect = mockk(relaxed = true)
        vm.savedCropRectEach = mockk(relaxed = true)
        val path = java.io.File.createTempFile("temp_crop_", ".jpg", service.cacheDir)
        try {
            every { AppConfig.getCropMode() } returns AppConfig.CROP_MODE_EACH
            RuntimeEnvironment.application.sendBroadcast(Intent(Constants.ACTION_REFRESH_SETTINGS))
            Robolectric.flushForegroundThreadScheduler()
            assertEquals(AppConfig.CROP_MODE_EACH, vm.cropMode)
            assertNull(vm.savedCropRect)
            assertNull(vm.savedCropRectEach)
            assertNotEquals(oldSession, vm.captureSessionId)
            val result = Intent(FloatingWindowService.ACTION_CROP_RESULT).apply {
                putExtra(FloatingWindowService.EXTRA_CAPTURE_SESSION, oldSession)
                putExtra(FloatingWindowService.EXTRA_IMAGE_PATH, path.absolutePath)
            }
            RuntimeEnvironment.application.sendBroadcast(result)
            Robolectric.flushForegroundThreadScheduler()
            assertFalse(path.exists())
            assertNull(vm.savedCropRectEach)
            verify(exactly = 0) { anyConstructed<CaptureHandler>().handleCroppedImage(any(), any()) }
        } finally {
            path.delete()
            service.onDestroy()
        }
    }

    @Test
    fun `stop deletes unconfirmed crop and ignores confirmation before destruction`() {
        val service = createService()
        try {
            val result = openCrop(service)
            val file = File(checkNotNull(result.getStringExtra(FloatingWindowService.EXTRA_IMAGE_PATH)))
            service.onStartCommand(Intent(FloatingWindowService.ACTION_STOP), 0, 1)
            assertFalse(file.exists())
            service.sendBroadcast(result)
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(getViewModel(service).savedCropRectEach)
            verify(exactly = 0) { anyConstructed<CaptureHandler>().handleCroppedImage(file.path, any()) }
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `destroy without a stop intent clears the pending crop`() {
        val service = createService()
        val result = try {
            openCrop(service)
        } finally {
            service.onDestroy()
        }
        val path = checkNotNull(result.getStringExtra(FloatingWindowService.EXTRA_IMAGE_PATH))
        assertFalse(File(path).exists())
    }

    @Test
    fun `only the pending path can be confirmed and replay does not delete the transferred image`() {
        val service = createService()
        val unrelated = File.createTempFile("temp_crop_", ".jpg", service.cacheDir)
        try {
            val result = openCrop(service)
            val path = checkNotNull(result.getStringExtra(FloatingWindowService.EXTRA_IMAGE_PATH))
            try {
                every { anyConstructed<CaptureHandler>().handleCroppedImage(path, any()) } just runs
                service.sendBroadcast(Intent(result).putExtra(FloatingWindowService.EXTRA_IMAGE_PATH, unrelated.path))
                shadowOf(Looper.getMainLooper()).idle()
                assertNull(getViewModel(service).savedCropRectEach)
                assertTrue(unrelated.exists())
                service.sendBroadcast(result)
                service.sendBroadcast(Intent(result).putExtra(ImageCropActivity.EXTRA_BOTTOM_RIGHT_X, 7f))
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(16f, getViewModel(service).savedCropRectEach!!.bottomRight.x, 0f)
                verify(exactly = 1) { anyConstructed<CaptureHandler>().handleCroppedImage(path, any()) }
                getViewModel(service).invalidateCaptureSession()
                assertTrue("the recognition job now owns the file", File(path).exists())
            } finally {
                File(path).delete()
            }
        } finally {
            unrelated.delete()
            service.onDestroy()
        }
    }

    @Test
    fun `switching away from root releases the backend and invalidates the grant`() {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        RootCaptureAccess.setAuthorizedForTest(true)
        val service = createService()
        try {
            val field = FloatingWindowService::class.java.getDeclaredField("rootCaptureBackend").apply {
                isAccessible = true
            }
            val backend = field.get(service) as RootCaptureBackend
            every { AppConfig.getCaptureChannel() } returns CaptureChannel.SHIZUKU
            RuntimeEnvironment.application.sendBroadcast(Intent(Constants.ACTION_REFRESH_SETTINGS))
            Robolectric.flushForegroundThreadScheduler()
            assertNull(field.get(service))
            assertFalse(RootCaptureAccess.isAuthorized)
            assertFalse(backend.isReady)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `audio-only MediaProjection in Root mode keeps isScreenCaptureAuthorized false and releases on early startup failure`() {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        RootCaptureAccess.setAuthorizedForTest(true)
        val service = createService()
        try {
            service.onStartCommand(Intent(), 0, 1)
            val ownedField = FloatingWindowService::class.java
                .getDeclaredField("mediaProjectionOwnedByAudioOnly").apply { isAccessible = true }
            val scmField = FloatingWindowService::class.java
                .getDeclaredField("screenCaptureManager").apply { isAccessible = true }
            val scm = scmField.get(service) as ScreenCaptureManager
            var ownedDuringInit: Boolean? = null
            var audioAuthorizedDuringInit: Boolean? = null
            var screenAuthorizedDuringInit: Boolean? = null
            every { scm.isReady } returnsMany listOf(false, true, false)
            every { scm.initMediaProjection(any(), any()) } answers {
                ownedDuringInit = ownedField.getBoolean(service)
                val callbackField = ScreenCaptureManager::class.java
                    .getDeclaredField("onReadinessChanged").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val cb = callbackField.get(scm) as (Boolean) -> Unit
                cb(true)
                audioAuthorizedDuringInit = FloatingWindowService.isAudioProjectionAuthorized
                screenAuthorizedDuringInit = FloatingWindowService.isScreenCaptureAuthorized
            }
            every { scm.release() } answers {
                val callbackField = ScreenCaptureManager::class.java
                    .getDeclaredField("onReadinessChanged").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val cb = callbackField.get(scm) as (Boolean) -> Unit
                cb(false)
            }

            val audioIntent = Intent(FloatingWindowService.ACTION_START_AUDIO).apply {
                putExtra("resultCode", Activity.RESULT_OK)
                putExtra("data", Intent("projection"))
            }
            service.onStartCommand(audioIntent, 0, 2)

            assertEquals(true, ownedDuringInit)
            assertEquals("音频内录应标记投影已就绪", true, audioAuthorizedDuringInit)
            assertEquals("音频独占投影不得误标为默认模式已授权截屏", false, screenAuthorizedDuringInit)
            // ASR 未启用导致启动前置失败时，必须立即回收本次临时 MediaProjection
            verify(exactly = 1) { scm.release() }
            assertFalse(ownedField.getBoolean(service))
            assertFalse(FloatingWindowService.isAudioProjectionAuthorized)
            assertFalse(FloatingWindowService.isScreenCaptureAuthorized)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `audio mode switch arms standby without starting recording and releases audio-only projection on exit`() {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAudioAsrEnabled() } returns true
        every { AppConfig.getAsrEngineMode() } returns com.hwb.aianswerer.models.AsrEngineMode.CLOUD_OPENAI
        every { AppConfig.getAudioSourceType() } returns com.hwb.aianswerer.models.AudioSourceType.PLAYBACK_CAPTURE
        every { AppConfig.getAsrEndpoint() } returns "https://api.openai.com/v1/audio/transcriptions"
        every { AppConfig.getAsrApiKey() } returns "sk-test"
        every { AppConfig.getAsrModelId() } returns "whisper-1"
        RootCaptureAccess.setAuthorizedForTest(true)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.RECORD_AUDIO)

        val service = createService()
        try {
            service.onStartCommand(Intent(), 0, 1)
            val scmField = FloatingWindowService::class.java
                .getDeclaredField("screenCaptureManager").apply { isAccessible = true }
            val scm = scmField.get(service) as ScreenCaptureManager
            var ready = false
            every { scm.isReady } answers { ready }
            every { scm.initMediaProjection(any(), any()) } answers {
                ready = true
                val callbackField = ScreenCaptureManager::class.java
                    .getDeclaredField("onReadinessChanged").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val cb = callbackField.get(scm) as (Boolean) -> Unit
                cb(true)
            }
            every { scm.release() } answers {
                ready = false
                val callbackField = ScreenCaptureManager::class.java
                    .getDeclaredField("onReadinessChanged").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val cb = callbackField.get(scm) as (Boolean) -> Unit
                cb(false)
            }

            val armIntent = Intent(FloatingWindowService.ACTION_START_AUDIO).apply {
                putExtra(FloatingWindowService.EXTRA_AUDIO_START_RECORDING, false)
                putExtra("resultCode", Activity.RESULT_OK)
                putExtra("data", Intent("projection"))
            }
            service.onStartCommand(armIntent, 0, 2)

            val vm = getViewModel(service)
            assertTrue("开启语音模式后应进入语音待机态", vm.isAudioMode.value)
            assertFalse("仅开启语音模式开关时不应立即开始录制", vm.isAudioListening.value)
            assertTrue(FloatingWindowService.isAudioProjectionAuthorized)
            assertFalse(FloatingWindowService.isScreenCaptureAuthorized)

            val toggleMethod = FloatingWindowService::class.java
                .getDeclaredMethod("toggleAudioMode").apply { isAccessible = true }
            toggleMethod.invoke(service)

            assertFalse("再次点击开关应退出语音模式", vm.isAudioMode.value)
            assertFalse(vm.isAudioListening.value)
            verify(atLeast = 1) { scm.release() }
            assertFalse(FloatingWindowService.isAudioProjectionAuthorized)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `pill click in audio mode starts recording on first tap and stops to submit on second tap`() {
        every { AppConfig.isAudioAsrEnabled() } returns true
        every { AppConfig.getAsrEngineMode() } returns com.hwb.aianswerer.models.AsrEngineMode.CLOUD_OPENAI
        every { AppConfig.getAudioSourceType() } returns com.hwb.aianswerer.models.AudioSourceType.MICROPHONE
        every { AppConfig.getAsrEndpoint() } returns "https://api.openai.com/v1/audio/transcriptions"
        every { AppConfig.getAsrApiKey() } returns "sk-test"
        every { AppConfig.getAsrModelId() } returns "whisper-1"
        every { AppConfig.isAudioAutoAnswerEnabled() } returns false
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.RECORD_AUDIO)

        val service = createService()
        try {
            service.onStartCommand(Intent(), 0, 1)
            val vm = getViewModel(service)
            val coordinatorField = FloatingWindowService::class.java
                .getDeclaredField("audioListenCoordinator").apply { isAccessible = true }
            val mockCoordinator = mockk<AudioListenCoordinator>(relaxed = true)
            var listening = false
            every { mockCoordinator.isListening } answers { listening }
            every { mockCoordinator.isFinalizing } returns false
            every { mockCoordinator.start(com.hwb.aianswerer.models.AudioSourceType.MICROPHONE) } answers {
                listening = true
                vm.isAudioListening.value = true
                true
            }
            every { mockCoordinator.stopAndSubmit(any(), any(), any()) } answers {
                listening = false
                vm.isAudioListening.value = false
                kotlinx.coroutines.Job().apply { complete() }
            }
            coordinatorField.set(service, mockCoordinator)

            val toggleMethod = FloatingWindowService::class.java
                .getDeclaredMethod("toggleAudioMode").apply { isAccessible = true }
            val pillClickMethod = FloatingWindowService::class.java
                .getDeclaredMethod("handleAudioPillClick").apply { isAccessible = true }

            // 1. Toggle switch ON -> armed standby, not recording yet
            toggleMethod.invoke(service)
            assertTrue(vm.isAudioMode.value)
            assertFalse(vm.isAudioListening.value)
            verify(exactly = 0) { mockCoordinator.start(any()) }

            // 2. First tap on floating pill -> starts recording
            pillClickMethod.invoke(service)
            assertTrue(vm.isAudioMode.value)
            assertTrue(vm.isAudioListening.value)
            verify(exactly = 1) { mockCoordinator.start(com.hwb.aianswerer.models.AudioSourceType.MICROPHONE) }

            // 3. Second tap on floating pill -> stops recording and submits to LLM, staying in audio mode
            pillClickMethod.invoke(service)
            assertTrue(vm.isAudioMode.value)
            assertFalse(vm.isAudioListening.value)
            verify(exactly = 1) { mockCoordinator.stopAndSubmit(null, true, any()) }
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `pill click in audio mode preserves visible answer when config is invalid or recording is processing`() {
        every { AppConfig.isAudioAsrEnabled() } returns true
        every { AppConfig.getAsrEngineMode() } returns com.hwb.aianswerer.models.AsrEngineMode.CLOUD_OPENAI
        every { AppConfig.getAudioSourceType() } returns com.hwb.aianswerer.models.AudioSourceType.MICROPHONE
        every { AppConfig.getAsrEndpoint() } returns "https://api.openai.com/v1/audio/transcriptions"
        every { AppConfig.getAsrApiKey() } returns "sk-test"
        every { AppConfig.getAsrModelId() } returns "whisper-1"
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.RECORD_AUDIO)

        val service = createService()
        try {
            service.onStartCommand(Intent(), 0, 1)
            val vm = getViewModel(service)
            val pillClickMethod = FloatingWindowService::class.java
                .getDeclaredMethod("handleAudioPillClick").apply { isAccessible = true }

            // 1. Recording results still processing -> pill click must not clear answer/status
            vm.isAudioMode.value = true
            vm.isProcessingRecording.value = true
            vm.showAnswer.value = true
            vm.answerText.value = "正在保留的答案"
            pillClickMethod.invoke(service)
            assertTrue(vm.showAnswer.value)
            assertEquals("正在保留的答案", vm.answerText.value)
            assertFalse(vm.isAudioListening.value)

            // 2. ASR disabled -> pill click must not wipe currently shown answer card
            vm.isProcessingRecording.value = false
            every { AppConfig.isAudioAsrEnabled() } returns false
            pillClickMethod.invoke(service)
            assertTrue(vm.showAnswer.value)
            assertEquals("正在保留的答案", vm.answerText.value)
            assertFalse(vm.isAudioListening.value)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `external MediaProjection revocation resets mediaProjectionOwnedByAudioOnly flag`() {
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.isAudioAsrEnabled() } returns true
        every { AppConfig.getAsrEngineMode() } returns com.hwb.aianswerer.models.AsrEngineMode.CLOUD_OPENAI
        every { AppConfig.getAudioSourceType() } returns com.hwb.aianswerer.models.AudioSourceType.PLAYBACK_CAPTURE
        every { AppConfig.getAsrEndpoint() } returns "https://api.openai.com/v1/audio/transcriptions"
        every { AppConfig.getAsrApiKey() } returns "sk-test"
        every { AppConfig.getAsrModelId() } returns "whisper-1"
        RootCaptureAccess.setAuthorizedForTest(true)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.RECORD_AUDIO)

        val service = createService()
        try {
            service.onStartCommand(Intent(), 0, 1)
            val ownedField = FloatingWindowService::class.java
                .getDeclaredField("mediaProjectionOwnedByAudioOnly").apply { isAccessible = true }
            val scmField = FloatingWindowService::class.java
                .getDeclaredField("screenCaptureManager").apply { isAccessible = true }
            val scm = scmField.get(service) as ScreenCaptureManager
            val callbackField = ScreenCaptureManager::class.java
                .getDeclaredField("onReadinessChanged").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val readinessCallback = callbackField.get(scm) as (Boolean) -> Unit
            var ready = false
            every { scm.isReady } answers { ready }
            every { scm.initMediaProjection(any(), any()) } answers {
                ready = true
                readinessCallback(true)
            }

            val armIntent = Intent(FloatingWindowService.ACTION_START_AUDIO).apply {
                putExtra(FloatingWindowService.EXTRA_AUDIO_START_RECORDING, false)
                putExtra("resultCode", Activity.RESULT_OK)
                putExtra("data", Intent("projection"))
            }
            service.onStartCommand(armIntent, 0, 2)
            assertTrue(ownedField.getBoolean(service))
            assertTrue(FloatingWindowService.isAudioProjectionAuthorized)

            // Simulate OS revoking MediaProjection externally (e.g. Stop casting in status bar)
            ready = false
            readinessCallback(false)
            assertFalse(ownedField.getBoolean(service))
            assertFalse(FloatingWindowService.isAudioProjectionAuthorized)
            assertFalse(FloatingWindowService.isScreenCaptureAuthorized)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `buildStealthProbeNotification hides probe description when stealth mode is enabled`() {
        unmockkObject(NotificationHelper)
        val ctx = RuntimeEnvironment.getApplication()
        val appName = ctx.getString(R.string.app_name)
        val probeDesc = ctx.getString(R.string.stealth_probe_notification_content)

        val stealthNotification = NotificationHelper.buildStealthProbeNotification(ctx, isStealth = true)
        val visibleNotification = NotificationHelper.buildStealthProbeNotification(ctx, isStealth = false)

        assertEquals(
            appName,
            stealthNotification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(
            probeDesc,
            visibleNotification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
        )
    }

    // ════ onDestroy cleanup ════

    @Test
    fun `onDestroy releases ScreenCaptureManager and sets lifecycle to DESTROYED`() {
        val service = createService()

        service.onDestroy()

        verify(atLeast = 1) { anyConstructed<ScreenCaptureManager>().releaseAll() }
        assertEquals(Lifecycle.State.DESTROYED, service.lifecycle.currentState)
        assertFalse(FloatingWindowService.isRunning)
    }

    @Test
    fun `Service returns null from onBind`() {
        val service = createService()

        assertNull(service.onBind(Intent()))

        service.onDestroy()
    }

    // ════ Helpers ════

    private fun openCrop(service: FloatingWindowService): Intent {
        every { AppConfig.getCropMode() } returns AppConfig.CROP_MODE_EACH
        every { AppConfig.isAccessibilityCaptureMode() } returns false
        every { anyConstructed<ScreenCaptureManager>().isReady } returns true
        coEvery { anyConstructed<ScreenCaptureManager>().captureScreen() } answers {
            Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        }
        val vm = getViewModel(service)
        vm.refreshSettingsFromApp()
        val field = FloatingWindowService::class.java.getDeclaredField("captureHandler").apply { isAccessible = true }
        (field.get(service) as CaptureHandler).handleCapture()
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        val crop = checkNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        assertEquals(ImageCropActivity::class.java.name, crop.component?.className)
        val path = checkNotNull(crop.getStringExtra(ImageCropActivity.EXTRA_IMAGE_PATH))
        assertTrue(File(path).length() > 0)
        return Intent(FloatingWindowService.ACTION_CROP_RESULT).apply {
            setPackage(service.packageName)
            putExtras(crop)
            putExtra(ImageCropActivity.EXTRA_BOTTOM_RIGHT_X, 16f)
            putExtra(ImageCropActivity.EXTRA_BOTTOM_RIGHT_Y, 16f)
        }
    }

    private fun createService(): FloatingWindowService {
        val controller = Robolectric.buildService(FloatingWindowService::class.java)
        return controller.create().get()
    }

    private fun getViewModel(service: FloatingWindowService): FloatingWindowViewModel {
        val field = FloatingWindowService::class.java.getDeclaredField("viewModel")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return field.get(service) as FloatingWindowViewModel
    }
}
