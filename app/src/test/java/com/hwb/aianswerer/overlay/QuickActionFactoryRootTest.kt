package com.hwb.aianswerer.overlay

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import com.hwb.aianswerer.FloatingWindowViewModel
import com.hwb.aianswerer.ImageCollector
import com.hwb.aianswerer.RecordingCoordinator
import com.hwb.aianswerer.SettingsService
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QuickActionFactoryRootTest {

    @Before
    fun setUp() {
        mockkObject(AppConfig)
        every { AppConfig.isVisionConfigValid() } returns true
        every { AppConfig.getCaptureChannel() } returns CaptureChannel.ROOT
        every { AppConfig.saveVisionEnabled(any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun fakeSettings(): SettingsService {
        val vision = mutableStateOf(false)
        val search = mutableStateOf(false)
        val reasoning = mutableStateOf(false)
        val image = mutableStateOf(false)
        val audioAsr = mutableStateOf(true)
        val shizuku = mutableStateOf(false)
        val forceShot = mutableStateOf(false)
        val quickModes = mutableStateOf(setOf(AppConfig.QUICK_MODE_VLM))
        return mockk(relaxed = true) {
            every { visionEnabled } returns vision
            every { searchEnabled } returns search
            every { reasoningEnabled } returns reasoning
            every { imageEnabled } returns image
            every { audioAsrEnabled } returns audioAsr
            every { shizukuMode } returns shizuku
            every { shizukuForceVision } returns forceShot
            every { this@mockk.quickModes } returns quickModes
        }
    }

    @Test
    fun `QuickActionFactory allows toggling VLM when Root backend is ready without MediaProjection`() {
        val ctx = RuntimeEnvironment.getApplication()
        val settings = fakeSettings()
        val isRec = mutableStateOf(false)
        val viewModel = mockk<FloatingWindowViewModel>(relaxed = true) {
            every { isRecording } returns isRec
        }
        val factory = QuickActionFactory(
            context = ctx,
            settings = settings,
            viewModel = viewModel,
            recorder = mockk<RecordingCoordinator>(relaxed = true),
            imageCollector = mockk<ImageCollector>(relaxed = true),
            isMediaProjectionReady = { false },
            isShizukuReady = { false },
            isRootCaptureReady = { true }
        )

        val vlmAction = factory.buildQuickActions().single()
        vlmAction.onClick()

        assertTrue(settings.visionEnabled.value)
        verify(exactly = 1) { AppConfig.saveVisionEnabled(true) }
    }

    @Test
    fun `QuickActionFactory blocks toggling VLM when Root backend is not ready and MediaProjection is off`() {
        val ctx = RuntimeEnvironment.getApplication()
        val settings = fakeSettings()
        val isRec = mutableStateOf(false)
        val viewModel = mockk<FloatingWindowViewModel>(relaxed = true) {
            every { isRecording } returns isRec
        }
        val factory = QuickActionFactory(
            context = ctx,
            settings = settings,
            viewModel = viewModel,
            recorder = mockk<RecordingCoordinator>(relaxed = true),
            imageCollector = mockk<ImageCollector>(relaxed = true),
            isMediaProjectionReady = { false },
            isShizukuReady = { false },
            isRootCaptureReady = { false }
        )

        val vlmAction = factory.buildQuickActions().single()
        vlmAction.onClick()

        assertFalse(settings.visionEnabled.value)
        verify(exactly = 0) { AppConfig.saveVisionEnabled(any()) }
    }

    @Test
    fun `QuickActionFactory uses distinct icons for VLM and Shizuku direct shot`() {
        val ctx = RuntimeEnvironment.getApplication()
        val settings = fakeSettings()
        settings.shizukuMode.value = true
        settings.quickModes.value = AppConfig.DEFAULT_QUICK_MODES
        val isRec = mutableStateOf(false)
        val viewModel = mockk<FloatingWindowViewModel>(relaxed = true) {
            every { isRecording } returns isRec
        }
        val factory = QuickActionFactory(
            context = ctx,
            settings = settings,
            viewModel = viewModel,
            recorder = mockk<RecordingCoordinator>(relaxed = true),
            imageCollector = mockk<ImageCollector>(relaxed = true),
            isMediaProjectionReady = { false },
            isShizukuReady = { true },
            isRootCaptureReady = { false }
        )

        val actions = factory.buildQuickActions()
        val uniqueIcons = actions.map { it.icon }.toSet()
        org.junit.Assert.assertEquals(
            "长按快捷栏中每个功能按钮应使用不同图标（VLM 视觉与 Shizuku 直截不得重复）",
            actions.size,
            uniqueIcons.size
        )
    }

    @Test
    fun `audio ask quick action is shown only while audio listening is active`() {
        val ctx = RuntimeEnvironment.getApplication()
        val settings = fakeSettings()
        settings.quickModes.value = AppConfig.DEFAULT_QUICK_MODES
        val isRec = mutableStateOf(false)
        val viewModel = mockk<FloatingWindowViewModel>(relaxed = true) {
            every { isRecording } returns isRec
        }
        val common = QuickActionFactory(
            context = ctx,
            settings = settings,
            viewModel = viewModel,
            recorder = mockk<RecordingCoordinator>(relaxed = true),
            imageCollector = mockk<ImageCollector>(relaxed = true),
            isMediaProjectionReady = { false },
            isShizukuReady = { false },
            isRootCaptureReady = { false },
            isAudioListening = { false }
        )
        val askLabel = ctx.getString(com.hwb.aianswerer.R.string.float_quick_ask_audio)

        assertFalse(common.buildQuickActions().any { it.label == askLabel })

        val listening = QuickActionFactory(
            context = ctx,
            settings = settings,
            viewModel = viewModel,
            recorder = mockk<RecordingCoordinator>(relaxed = true),
            imageCollector = mockk<ImageCollector>(relaxed = true),
            isMediaProjectionReady = { false },
            isShizukuReady = { false },
            isRootCaptureReady = { false },
            isAudioListening = { true }
        )
        assertTrue(listening.buildQuickActions().any { it.label == askLabel })
    }

    @Test
    fun `listen quick action is hidden when audio ASR extension is disabled and not listening`() {
        val ctx = RuntimeEnvironment.getApplication()
        val settings = fakeSettings()
        settings.audioAsrEnabled.value = false
        settings.quickModes.value = AppConfig.DEFAULT_QUICK_MODES
        val isRec = mutableStateOf(false)
        val viewModel = mockk<FloatingWindowViewModel>(relaxed = true) {
            every { isRecording } returns isRec
        }
        val disabled = QuickActionFactory(
            context = ctx,
            settings = settings,
            viewModel = viewModel,
            recorder = mockk<RecordingCoordinator>(relaxed = true),
            imageCollector = mockk<ImageCollector>(relaxed = true),
            isMediaProjectionReady = { false },
            isShizukuReady = { false },
            isRootCaptureReady = { false },
            isAudioListening = { false }
        )
        val listenLabel = ctx.getString(com.hwb.aianswerer.R.string.float_quick_listen)
        val stopListenLabel = ctx.getString(com.hwb.aianswerer.R.string.float_quick_listen_stop)
        val askLabel = ctx.getString(com.hwb.aianswerer.R.string.float_quick_ask_audio)

        val actionsWhenDisabled = disabled.buildQuickActions()
        assertFalse(actionsWhenDisabled.any { it.label == listenLabel || it.label == stopListenLabel || it.label == askLabel })

        settings.audioAsrEnabled.value = true
        assertTrue(disabled.buildQuickActions().any { it.label == listenLabel })
    }
}
