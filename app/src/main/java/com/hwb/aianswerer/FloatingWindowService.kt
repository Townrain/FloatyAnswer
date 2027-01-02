package com.hwb.aianswerer

import android.app.Activity
import android.app.NotificationManager
import android.app.Service
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PointF
import android.os.Bundle
import android.os.Build
import android.os.IBinder
import android.os.ResultReceiver
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import com.hwb.aianswerer.capture.shizuku.ShizukuCaptureBackend
import com.hwb.aianswerer.capture.root.RootCaptureBackend
import com.hwb.aianswerer.capture.audio.MicAudioBackend
import com.hwb.aianswerer.capture.audio.PlaybackAudioBackend
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.asr.OpenAiAsrEngine
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.models.AudioHealthState
import com.hwb.aianswerer.models.AudioSourceType
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.overlay.ComposeOverlayHost
import com.hwb.aianswerer.overlay.EdgeSnapDragStrategy
import com.hwb.aianswerer.overlay.OverlayDismissZoneController
import com.hwb.aianswerer.overlay.OverlayDragStrategy
import com.hwb.aianswerer.overlay.OverlayWindowCoordinator
import com.hwb.aianswerer.overlay.OverlayWindowPositioner
import com.hwb.aianswerer.overlay.OverlayWindowState
import com.hwb.aianswerer.overlay.QuickActionFactory
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ClipboardUtil
import com.hwb.aianswerer.utils.ImageCropUtil
import com.hwb.aianswerer.utils.LanguageUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ===== 收起态答案摘要（纯函数，可单测） =====

/** 收起态摘要答案字符上限：选择题短答案（如 ABCD）直接显示，填空/问答题长答案截断。 */
const val ANSWER_SUMMARY_MAX_CHARS = 7

/** 答案超过上限时的省略后缀（为填空题/问答题准备）。 */
const val ANSWER_SUMMARY_ELLIPSIS = "......"

/** copyText 的"第 X 题："前缀（如 "第 1 题：B. 任天堂" → "B. 任天堂"）。 */
private val COPY_TEXT_PREFIX = Regex("""^第\s*\d+\s*题\s*[:：]\s*""")

/**
 * 构建收起态（C 窗）答案摘要：prefix + 第 1 题纯答案。
 * 答案 ≤ [maxChars] 字符全显；超过则截断并追加 [ellipsis]。无任何答案时返回 null。
 */
fun buildCollapsedAnswerSummary(
    copyTexts: List<Pair<Int, String>>,
    fallbackAnswer: String?,
    prefix: String,
    maxChars: Int = ANSWER_SUMMARY_MAX_CHARS,
    ellipsis: String = ANSWER_SUMMARY_ELLIPSIS
): String? {
    val raw = copyTexts.firstOrNull()?.second?.let {
        it.replaceFirst(COPY_TEXT_PREFIX, "")
    } ?: fallbackAnswer?.takeIf { it.isNotBlank() } ?: return null
    val trimmed = raw.trim().replace("\n", " ").trim()
    if (trimmed.isEmpty()) return null
    val body = if (trimmed.length > maxChars) trimmed.take(maxChars) + ellipsis else trimmed
    return "$prefix$body"
}

/** C 窗摘要卡复制按钮使用的真实文本：优先使用答案列表，回退到完整答案文本。 */
fun buildCollapsedCopyText(copyTexts: List<Pair<Int, String>>, fallbackAnswer: String?): String {
    val lines = copyTexts.sortedBy { it.first }
        .map { it.second.replaceFirst(COPY_TEXT_PREFIX, "") }
        .filter { it.isNotBlank() }
    return if (lines.isNotEmpty()) lines.joinToString("\n") else fallbackAnswer?.trim().orEmpty()
}

/**
 * 悬浮窗前台服务：负责 Android Service 生命周期、Android 14/15 前台服务类型升级、
 * 广播接收与子系统装配。
 *
 * 具体职责分别委托给：
 * - [OverlayWindowCoordinator] — Window A/B/C/D 视图生命周期与展开/收起过渡
 * - [OverlayWindowPositioner]  — 几何计算、拖拽贴边动画与旋屏比例恢复
 * - [OverlayDismissZoneController] — Window E 底部拖入关闭热区
 * - [QuickActionFactory]       — Window B 快捷操作列表与能力校验
 * - [SettingsService] / [CaptureHandler] / [AnswerFetcher] / [RecordingCoordinator] / [ImageCollector]
 */
class FloatingWindowService : Service(), LifecycleOwner, ViewModelStoreOwner,
    SavedStateRegistryOwner {

    companion object {
        @Volatile
        var isRunning = false
            private set

        /** 当前运行中的 Service 是否持有可用的 MediaProjection 授权（供主页/快捷面板做能力校验）。 */
        @Volatile
        var isScreenCaptureAuthorized = false
            private set

        /**
         * 当前服务是否持有可用的 MediaProjection（包含 Root/Shizuku 模式下仅为语音内录临时申请的投影）。
         * 避免将“仅用于语音内录的投影”误判为默认模式已授权截屏。
         */
        @Volatile
        var isAudioProjectionAuthorized = false
            private set

        @Volatile
        private var activeInstance: FloatingWindowService? = null

        /**
         * 借用运行中主服务已授权的 MediaProjection 抓取单帧用于防截屏实测（不改动现有悬浮窗状态）。
         */
        internal suspend fun captureSingleFrameForSelfTest(): Bitmap? {
            val service = activeInstance ?: return null
            val mgr = service.screenCaptureManager ?: return null
            if (!isRunning || !isScreenCaptureAuthorized || !mgr.isReady) return null
            return mgr.captureScreen()
        }

        const val ACTION_CROP_RESULT = "com.hwb.aianswerer.ACTION_CROP_RESULT"
        const val ACTION_STOP = "com.hwb.aianswerer.ACTION_STOP"
        const val ACTION_START_AUDIO = "com.hwb.aianswerer.ACTION_START_AUDIO"
        const val EXTRA_AUDIO_START_RECORDING = "audio_start_recording"
        const val EXTRA_AUDIO_START_RESULT_RECEIVER = "audio_start_result_receiver"
        const val AUDIO_START_RESULT_OK = 1
        const val AUDIO_START_RESULT_FAILED = 0
        const val EXTRA_AUDIO_START_ERROR = "audio_start_error"
        const val EXTRA_IMAGE_PATH = "image_path"
        const val EXTRA_PAGE_TICKET = "page_ticket"
        const val EXTRA_CAPTURE_SESSION = "capture_session"
        private const val AUDIO_SESSION_MAX_AGE_MS = 10 * 60_000L
        private const val AUDIO_SESSION_MAX_CHARS = 4_000
        private const val AUDIO_MODE_HINT_DURATION_MS = 2_500L
        private const val AUTO_ANSWER_MIN_NEW_CHARS = 8
        private const val AUTO_ANSWER_COOLDOWN_MS = 10_000L
        private const val AUTO_ANSWER_BUSY_POLL_MS = 250L
        private const val AUTO_ANSWER_BUSY_WAIT_LIMIT_MS = 120_000L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val overlayHost = ComposeOverlayHost()
    private val windowState = OverlayWindowState()
    internal var dragStrategy: OverlayDragStrategy = EdgeSnapDragStrategy()

    private var screenCaptureManager: ScreenCaptureManager? = null
    private var shizukuCaptureBackend: ShizukuCaptureBackend? = null
    private var rootCaptureBackend: RootCaptureBackend? = null
    private val textRecognitionManager = TextRecognitionManager.getInstance()
    private val pipeline = CapturePipeline(textRecognitionManager)

    private lateinit var windowMgr: FloatingWindowManager
    private lateinit var settings: SettingsService
    private lateinit var recorder: RecordingCoordinator
    private lateinit var imageCollector: ImageCollector
    private lateinit var captureHandler: CaptureHandler
    private lateinit var answerFetcher: AnswerFetcher
    private lateinit var asrEngine: OpenAiAsrEngine
    private lateinit var audioListenCoordinator: AudioListenCoordinator
    private lateinit var viewModel: FloatingWindowViewModel
    private lateinit var dismissZone: OverlayDismissZoneController
    private lateinit var windowPositioner: OverlayWindowPositioner
    private lateinit var windowCoordinator: OverlayWindowCoordinator

    private var activeAudioSource: AudioSourceType? = null
    private var armedAudioSource: AudioSourceType? = null
    private var startedForAnswerMode = false
    private var mediaProjectionOwnedByAudioOnly = false
    private var lastAutoAnswerSequence = 0L
    private var audioListeningGeneration = 0L
    private var autoAnswerPending = false
    private var lastAutoAnswerAtMs: Long? = null
    private var autoAnswerScheduleJob: kotlinx.coroutines.Job? = null

    // ── LifecycleOwner / ViewModelStoreOwner / SavedStateRegistryOwner ──
    override val lifecycle: Lifecycle get() = overlayHost.lifecycle
    override val viewModelStore: ViewModelStore get() = overlayHost.viewModelStore
    override val savedStateRegistry: SavedStateRegistry get() = overlayHost.savedStateRegistry

    // ── BroadcastReceiver ───────────────────────────────────────────────

    private val answerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_CROP_RESULT -> {
                    val imagePath = intent.getStringExtra(EXTRA_IMAGE_PATH)
                    val tlX = intent.getFloatExtra(ImageCropActivity.EXTRA_TOP_LEFT_X, 0f)
                    val tlY = intent.getFloatExtra(ImageCropActivity.EXTRA_TOP_LEFT_Y, 0f)
                    val brX = intent.getFloatExtra(ImageCropActivity.EXTRA_BOTTOM_RIGHT_X, 0f)
                    val brY = intent.getFloatExtra(ImageCropActivity.EXTRA_BOTTOM_RIGHT_Y, 0f)
                    val pageTicket = intent.getLongExtra(EXTRA_PAGE_TICKET, 0L)

                    if (imagePath != null) {
                        if (!ImageCropUtil.isValidTempCropPath(imagePath, cacheDir)) {
                            AppLog.w("FW", "Rejected invalid crop image path")
                            return
                        }
                        refreshCaptureSettings()
                        if (intent.getStringExtra(EXTRA_CAPTURE_SESSION) != viewModel.captureSessionId) {
                            ImageCropUtil.deleteTempFile(imagePath)
                            return
                        }
                        if (!captureHandler.takePendingCrop(imagePath)) return
                        val cropRect = CropRect(PointF(tlX, tlY), PointF(brX, brY))
                        when (viewModel.cropMode) {
                            AppConfig.CROP_MODE_ONCE -> viewModel.savedCropRect = cropRect
                            AppConfig.CROP_MODE_EACH -> viewModel.savedCropRectEach = cropRect
                        }
                        if (viewModel.isRecording.value) {
                            recorder.handleCroppedImage(imagePath, cropRect)
                        } else if (viewModel.isImageCollecting.value) {
                            imageCollector.handleCroppedImage(imagePath, cropRect, pageTicket)
                        } else {
                            captureHandler.handleCroppedImage(imagePath, cropRect)
                        }
                    }
                }
                Constants.ACTION_REFRESH_SETTINGS -> {
                    settings.refresh()
                    if (::windowPositioner.isInitialized) {
                        windowPositioner.updateWindowAPosition()
                    }
                    refreshCaptureSettings()
                    if (::audioListenCoordinator.isInitialized &&
                        (viewModel.isAudioMode.value || audioListenCoordinator.isListening || audioListenCoordinator.isFinalizing)
                    ) {
                        val invalidReason = validateAudioStartConfig()
                        val currentSource = AppConfig.getAudioSourceType()
                        val trackedSource = activeAudioSource ?: armedAudioSource
                        val sourceChanged = trackedSource != null && trackedSource != currentSource
                        if (invalidReason != null || sourceChanged) {
                            exitAudioMode(showToast = false)
                            Toast.makeText(
                                this@FloatingWindowService,
                                invalidReason ?: getString(R.string.audio_settings_changed_stopped),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        }
    }

    private fun refreshCaptureSettings() {
        viewModel.refreshSettingsFromApp()
        if (!AppConfig.isRootCaptureModeEnabled() && rootCaptureBackend != null) {
            rootCaptureBackend?.releaseAll()
            rootCaptureBackend = null
        }
    }

    // ── Lifecycle ───────────────────────────────────────────────────────

    override fun attachBaseContext(newBase: Context?) {
        super.attachBaseContext(
            if (newBase != null) LanguageUtil.attachBaseContext(newBase) else newBase
        )
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        isRunning = true
        isScreenCaptureAuthorized = false
        isAudioProjectionAuthorized = false
        windowState.destroyed = false
        overlayHost.onCreate()

        screenCaptureManager = ScreenCaptureManager(this) { ready ->
            if (!windowState.destroyed) {
                if (!ready) mediaProjectionOwnedByAudioOnly = false
                isAudioProjectionAuthorized = ready
                isScreenCaptureAuthorized = ready && !mediaProjectionOwnedByAudioOnly
            }
        }
        shizukuCaptureBackend = ShizukuCaptureBackend()
        if (AppConfig.isRootCaptureModeEnabled()) rootCaptureBackend = RootCaptureBackend(this)
        windowMgr = FloatingWindowManager(this)
        settings = SettingsService()

        viewModel = ViewModelProvider(this).get(FloatingWindowViewModel::class.java)
        viewModel.initialize(object : FloatingWindowViewModel.ServiceContext {
            override fun showToast(msg: String) { Toast.makeText(this@FloatingWindowService, msg, Toast.LENGTH_SHORT).show() }
            override fun getString(id: Int) = this@FloatingWindowService.getString(id)
            override fun getString(id: Int, vararg args: Any) = this@FloatingWindowService.getString(id, *args)
            override fun showErrorToUser(msg: String) {
                viewModel.floatingStatus.value = FloatingStatus.Error
                serviceScope.launch {
                    viewModel.statusMessage.value = msg
                    delay(5000)
                    if (viewModel.statusMessage.value == msg) {
                        viewModel.statusMessage.value = null
                        if (viewModel.floatingStatus.value == FloatingStatus.Error) {
                            viewModel.floatingStatus.value = FloatingStatus.Idle
                        }
                    }
                }
            }
            override fun copyToClipboard(text: String): Boolean = ClipboardUtil.copyToClipboard(this@FloatingWindowService, text)
            override fun isLeftSide(): Boolean = viewModel.floatOffsetX.floatValue < windowPositioner.currentBounds().centerX
            override fun getDensity() = resources.displayMetrics.density
            override fun setFlagSecure(enabled: Boolean) { windowMgr.setCaptureStealthProtection(enabled) }
            override fun setWindowAlpha(alpha: Float) { windowMgr.setCaptureAlpha(alpha) }
            override fun onCaptureSessionChanged() { captureHandler.cancelPendingCaptures() }
            override fun animateWindowX(targetX: Float, animated: Boolean) { windowPositioner.animateWindowX(targetX, animated) }
            override fun setHasContent(has: Boolean) { viewModel.hasContent = has }
            override fun onRecordingBitmap(bitmap: Bitmap) { recorder.processBitmap(bitmap) }
            override fun onImageText(text: String) { imageCollector.processText(text) }
            override fun onImageBitmap(bitmap: Bitmap) { imageCollector.processBitmap(bitmap) }
            override fun beginImageCapture(): Long = imageCollector.reservePage()
            override fun onImageTextWithTicket(text: String, pageTicket: Long) { imageCollector.processText(text, pageTicket) }
            override fun onImageBitmapWithTicket(bitmap: Bitmap, pageTicket: Long) { imageCollector.processBitmap(bitmap, pageTicket) }
            override fun onRecordingSessionIdle() {
                if (viewModel.isAudioListening.value && AppConfig.isAudioAutoAnswerEnabled()) {
                    scheduleAudioAutoAnswer()
                }
            }
        })

        recorder = RecordingCoordinator(pipeline, serviceScope, viewModel.recordingCallbacks)
        viewModel.recordingCoordinator = recorder
        imageCollector = ImageCollector(pipeline, serviceScope, viewModel.imageCallbacks)
        answerFetcher = AnswerFetcher(pipeline, serviceScope, viewModel.answerCallbacks)
        viewModel.answerFetcher = answerFetcher
        asrEngine = OpenAiAsrEngine(
            client = OpenAIClient.getInstance().createAsrHttpClient(),
            baseUrl = { AppConfig.getAsrEndpoint() },
            apiKey = { AppConfig.getAsrApiKey() },
            modelName = { AppConfig.getAsrModelId().ifBlank { "whisper-1" } }
        )
        audioListenCoordinator = AudioListenCoordinator(
            scope = serviceScope,
            createBackend = { source ->
                when (source) {
                    AudioSourceType.PLAYBACK_CAPTURE -> screenCaptureManager?.createPlaybackAudioBackend()
                    AudioSourceType.MICROPHONE -> MicAudioBackend()
                }
            },
            engine = asrEngine,
            maxAgeMs = AUDIO_SESSION_MAX_AGE_MS,
            maxChars = AUDIO_SESSION_MAX_CHARS,
            languageHint = { AppConfig.getAsrLanguageHint().ifBlank { null } },
            onBackendReleased = { released ->
                if (released is PlaybackAudioBackend) {
                    screenCaptureManager?.releasePlaybackAudioBackend(released)
                }
            },
            messages = AudioListenCoordinator.Messages(
                engineUnavailable = getString(R.string.audio_asr_not_configured),
                sourceUnavailable = getString(R.string.audio_source_unavailable),
                captureFailed = getString(R.string.audio_capture_failed),
                notListening = getString(R.string.audio_not_listening),
                noTranscript = getString(R.string.audio_no_transcript),
                submitFailed = getString(R.string.audio_submit_failed),
                transcribeFailed = getString(R.string.audio_transcribe_failed),
                authFailedStopped = getString(R.string.audio_auth_failed_stopped),
                consecutiveErrorsStopped = getString(R.string.audio_consecutive_errors_stopped)
            ),
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) {
                    viewModel.isAudioListening.value = listening
                    audioListeningGeneration++
                    viewModel.audioHealthState.value = AudioHealthState.SILENT_IDLE
                    if (listening) {
                        lastAutoAnswerSequence = audioListenCoordinator.transcriptAfter(0L).throughSequence
                        if (viewModel.floatingStatus.value == FloatingStatus.Error) {
                            viewModel.floatingStatus.value = FloatingStatus.Idle
                        }
                        updateNotification(settings.stealthMode.value)
                    } else {
                        activeAudioSource = null
                        autoAnswerScheduleJob?.cancel()
                        autoAnswerScheduleJob = null
                        autoAnswerPending = false
                        lastAutoAnswerAtMs = null
                        val finalizing = audioListenCoordinator.isFinalizing
                        if (!finalizing) {
                            viewModel.audioTranscript.value = ""
                        }
                        if (viewModel.isAudioMode.value) {
                            downgradeMicrophoneFgs()
                        } else {
                            releaseAudioOnlyProjectionAndDowngradeFgs()
                        }
                        if (!finalizing && (viewModel.statusMessage.value == getString(R.string.audio_listening_started) ||
                                viewModel.statusMessage.value == getString(R.string.audio_no_signal))) {
                            viewModel.statusMessage.value = null
                        }
                    }
                }

                override fun onFinalizingChanged(finalizing: Boolean) {
                    viewModel.isAudioFinalizing.value = finalizing
                    if (finalizing) {
                        viewModel.floatingStatus.value = FloatingStatus.Recognizing
                        viewModel.statusMessage.value = getString(R.string.audio_finalizing_status)
                    } else {
                        viewModel.audioTranscript.value = ""
                        if (viewModel.statusMessage.value == getString(R.string.audio_finalizing_status)) {
                            viewModel.statusMessage.value = null
                        }
                        if (viewModel.floatingStatus.value == FloatingStatus.Recognizing) {
                            viewModel.floatingStatus.value = FloatingStatus.Idle
                        }
                    }
                }

                override fun onHealthChanged(state: AudioHealthState) {
                    val previous = viewModel.audioHealthState.value
                    if (previous == state) return
                    viewModel.audioHealthState.value = state
                    if (state == AudioHealthState.NO_SIGNAL && viewModel.isAudioListening.value &&
                        (viewModel.statusMessage.value == null ||
                            viewModel.statusMessage.value == getString(R.string.audio_listening_started))
                    ) {
                        viewModel.statusMessage.value = getString(R.string.audio_no_signal)
                    } else if (state != AudioHealthState.NO_SIGNAL && previous == AudioHealthState.NO_SIGNAL &&
                        viewModel.statusMessage.value == getString(R.string.audio_no_signal)) {
                        viewModel.statusMessage.value = null
                    }
                }

                override fun onTranscriptChanged(text: String) {
                    viewModel.updateAudioTranscript(text)
                }

                override fun onTranscriptSegment(text: String) {
                    if (!AppConfig.isAudioAutoAnswerEnabled()) {
                        lastAutoAnswerSequence = audioListenCoordinator.transcriptAfter(lastAutoAnswerSequence).throughSequence
                        return
                    }
                    scheduleAudioAutoAnswer()
                }

                override fun onError(message: String) {
                    viewModel.showAudioError(message)
                }

                override fun onSubmitTimeout() {
                    viewModel.showAudioError(getString(R.string.audio_submit_timed_out))
                }

                override fun onQuestionReady(context: String) {
                    val generation = audioListeningGeneration
                    lastAutoAnswerSequence = audioListenCoordinator.transcriptAfter(lastAutoAnswerSequence).throughSequence
                    viewModel.submitAudioQuestion(context, answerFetcher) {
                        if (audioListeningGeneration == generation &&
                            viewModel.isAudioListening.value &&
                            AppConfig.isAudioAutoAnswerEnabled()
                        ) {
                            lastAutoAnswerAtMs = SystemClock.elapsedRealtime()
                            scheduleAudioAutoAnswer()
                        }
                    }
                }
            }
        )

        captureHandler = CaptureHandler(
            screenCaptureManager = screenCaptureManager,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = serviceScope,
            callbacks = viewModel.captureCallbacks,
            context = this,
            shizukuCaptureBackend = shizukuCaptureBackend,
            shizukuScreenReader = shizukuCaptureBackend,
            rootCaptureBackendProvider = { rootCaptureBackend }
        )

        dismissZone = OverlayDismissZoneController(
            context = this,
            overlayHost = overlayHost,
            windowMgr = windowMgr,
            settings = settings,
            scope = serviceScope,
            isDestroyed = { windowState.destroyed }
        )

        val quickActionFactory = QuickActionFactory(
            context = this,
            settings = settings,
            viewModel = viewModel,
            recorder = recorder,
            imageCollector = imageCollector,
            isMediaProjectionReady = { screenCaptureManager?.isReady == true },
            isShizukuReady = { shizukuCaptureBackend?.isReady == true },
            isRootCaptureReady = { rootCaptureBackend?.isReady == true },
            isAudioMode = { viewModel.isAudioMode.value },
            onToggleAudioMode = { toggleAudioMode() },
            onExitAudioMode = { exitAudioMode(showToast = false) }
        )

        windowPositioner = OverlayWindowPositioner(
            context = this,
            windowMgr = windowMgr,
            settings = settings,
            viewModel = viewModel,
            state = windowState,
            dismissZone = dismissZone,
            scope = serviceScope,
            dragStrategyProvider = { dragStrategy },
            onStopService = { stopSelf() }
        )

        windowCoordinator = OverlayWindowCoordinator(
            context = this,
            overlayHost = overlayHost,
            windowMgr = windowMgr,
            settings = settings,
            viewModel = viewModel,
            state = windowState,
            positioner = windowPositioner,
            dismissZone = dismissZone,
            quickActionFactory = quickActionFactory,
            scope = serviceScope,
            onCaptureClick = {
                refreshCaptureSettings()
                if (viewModel.isAudioMode.value || viewModel.isAudioListening.value || viewModel.isAudioFinalizing.value) {
                    handleAudioPillClick()
                } else {
                    captureHandler.handleCapture()
                }
            },
            onCloseAnswer = { closeAnswer() },
            onCloseStatus = { closeStatus() },
            onUpdateNotification = { isStealth -> updateNotification(isStealth) },
            onWindowDEditFinished = {
                if (viewModel.isAudioListening.value && AppConfig.isAudioAutoAnswerEnabled()) {
                    scheduleAudioAutoAnswer()
                }
            }
        )

        registerReceiver()

        // Android 14+ 强约束：onCreate 先以 SPECIAL_USE 启动，收到有效 MediaProjection 授权再升级
        NotificationHelper.createChannel(this)
        NotificationHelper.ensurePermission(this)
        val notification = NotificationHelper.buildNotification(
            this,
            isStealth = settings.stealthMode.value,
            isAudioListening = viewModel.isAudioListening.value
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(Constants.NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Constants.NOTIFICATION_ID, notification)
        }

        windowPositioner.recordInitialBounds()
        windowCoordinator.showFloatingWindow()

        overlayHost.onStart()
        overlayHost.onResume()
    }

    private fun registerReceiver() {
        val filter = IntentFilter(ACTION_CROP_RESULT).apply {
            addAction(Constants.ACTION_REFRESH_SETTINGS)
        }
        ContextCompat.registerReceiver(this, answerReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            captureHandler.cancelPendingCaptures()
            if (::audioListenCoordinator.isInitialized) audioListenCoordinator.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START_AUDIO && !startedForAnswerMode) {
            val message = getString(R.string.audio_service_not_running)
            IntentCompat.getParcelableExtra(
                intent,
                EXTRA_AUDIO_START_RESULT_RECEIVER,
                ResultReceiver::class.java
            )?.send(
                AUDIO_START_RESULT_FAILED,
                Bundle().apply { putString(EXTRA_AUDIO_START_ERROR, message) }
            )
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START_AUDIO) {
            startedForAnswerMode = true
        }
        intent?.let {
            if (it.hasExtra("resultCode") && it.hasExtra("data")) {
                val resultCode = it.getIntExtra("resultCode", Activity.RESULT_CANCELED)
                val data = IntentCompat.getParcelableExtra(it, "data", Intent::class.java)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        updateForegroundServiceTypes(
                            includeMicrophone = activeAudioSource == AudioSourceType.MICROPHONE &&
                                viewModel.isAudioListening.value,
                            includeMediaProjection = true
                        )
                    }
                    if (screenCaptureManager?.isReady != true) {
                        val audioOnly = it.action == ACTION_START_AUDIO
                        // 必须在 initMediaProjection 之前设置归属标记，避免 onReadinessChanged 回调误置 isScreenCaptureAuthorized。
                        mediaProjectionOwnedByAudioOnly = audioOnly
                        screenCaptureManager?.initMediaProjection(resultCode, data)
                        if (screenCaptureManager?.isReady != true) {
                            mediaProjectionOwnedByAudioOnly = false
                        }
                    } else {
                        if (it.action != ACTION_START_AUDIO) {
                            mediaProjectionOwnedByAudioOnly = false
                            isScreenCaptureAuthorized = true
                        }
                        AppLog.d("FWS", "onStartCommand: MediaProjection already ready, skip re-init")
                    }
                }
            }
            if (it.hasExtra("cropMode")) {
                viewModel.cropMode = it.getStringExtra("cropMode") ?: AppConfig.CROP_MODE_FULL
            }
            if (it.action == ACTION_START_AUDIO) {
                val startRecording = it.getBooleanExtra(EXTRA_AUDIO_START_RECORDING, true)
                val startError = if (startRecording) {
                    startConfiguredAudioListening(allowPermissionHandoff = false)
                } else {
                    enableAudioModeInternal(allowPermissionHandoff = false)
                }
                val started = startError == null
                if (!started) {
                    // 任一前置校验或启动失败路径都必须立即回收本次临时 MediaProjection 并降级前台服务类型，
                    // 避免 Root/Shizuku 模式下残留系统录屏标识。
                    releaseAudioOnlyProjectionAndDowngradeFgs()
                }
                IntentCompat.getParcelableExtra(
                    it,
                    EXTRA_AUDIO_START_RESULT_RECEIVER,
                    ResultReceiver::class.java
                )?.send(
                    if (started) AUDIO_START_RESULT_OK else AUDIO_START_RESULT_FAILED,
                    Bundle().apply {
                        if (startError != null) putString(EXTRA_AUDIO_START_ERROR, startError)
                    }
                )
            } else {
                viewModel.savedCropRect = null
                viewModel.savedCropRectEach = null
            }
        }
        return START_NOT_STICKY
    }

    private fun updateNotification(isStealth: Boolean) {
        val notification = NotificationHelper.buildNotification(
            this,
            isStealth,
            viewModel.isAudioListening.value
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(Constants.NOTIFICATION_ID, notification)
    }

    private fun toggleAudioMode() {
        if (viewModel.isAudioMode.value || viewModel.isAudioListening.value || viewModel.isAudioFinalizing.value) {
            exitAudioMode(showToast = true)
            return
        }
        if (viewModel.isProcessingRecording.value) {
            Toast.makeText(this, R.string.audio_recording_busy, Toast.LENGTH_SHORT).show()
            return
        }
        enableAudioModeInternal(allowPermissionHandoff = true)
    }

    private fun exitAudioMode(showToast: Boolean) {
        val wasActive = viewModel.isAudioMode.value ||
            viewModel.isAudioListening.value ||
            viewModel.isAudioFinalizing.value
        viewModel.isAudioMode.value = false
        armedAudioSource = null
        if (::audioListenCoordinator.isInitialized) {
            audioListenCoordinator.stop()
        }
        viewModel.isAudioListening.value = false
        viewModel.isAudioFinalizing.value = false
        viewModel.audioTranscript.value = ""
        val transientAudioMessages = setOf(
            getString(R.string.audio_mode_enabled_hint),
            getString(R.string.audio_listening_started),
            getString(R.string.audio_finalizing_status),
            getString(R.string.audio_no_signal)
        )
        if (viewModel.statusMessage.value in transientAudioMessages) {
            viewModel.statusMessage.value = null
            if (viewModel.floatingStatus.value == FloatingStatus.Recognizing) {
                viewModel.floatingStatus.value = FloatingStatus.Idle
            }
        }
        releaseAudioOnlyProjectionAndDowngradeFgs()
        if (showToast && wasActive) {
            Toast.makeText(this, R.string.audio_mode_disabled, Toast.LENGTH_SHORT).show()
        }
    }

    private fun prepareExclusiveAudioMode() {
        if (viewModel.isRecording.value) {
            viewModel.stopRecording(recorder)
        }
        if (viewModel.isImageCollecting.value) {
            imageCollector.cancel()
            viewModel.isImageCollecting.value = false
            viewModel.isProcessingImages.value = false
            viewModel.isImageResultActive.value = false
            settings.imageEnabled.value = false
        }
    }

    /** Arms audio mode (standby) so tapping the floating pill starts/stops recording. */
    private fun enableAudioModeInternal(allowPermissionHandoff: Boolean): String? {
        if (viewModel.isProcessingRecording.value) {
            val message = getString(R.string.audio_recording_busy)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return message
        }
        validateAudioStartConfig()?.let { message ->
            viewModel.showAudioError(message)
            return message
        }
        val source = AppConfig.getAudioSourceType()
        val hasRecordPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasRecordPermission) {
            val message = getString(R.string.audio_permission_denied)
            if (allowPermissionHandoff) {
                requestAudioSetup(startRecording = false, autoStart = false)
            } else {
                viewModel.showAudioError(message)
            }
            return message
        }
        if (source == AudioSourceType.PLAYBACK_CAPTURE && screenCaptureManager?.isReady != true) {
            val message = getString(R.string.audio_no_projection)
            if (allowPermissionHandoff) {
                requestAudioSetup(startRecording = false, autoStart = false)
            } else {
                viewModel.showAudioError(message)
            }
            return message
        }

        prepareExclusiveAudioMode()
        armedAudioSource = source
        viewModel.isAudioMode.value = true
        val hint = getString(R.string.audio_mode_enabled_hint)
        Toast.makeText(this, hint, Toast.LENGTH_SHORT).show()
        if (!viewModel.showAnswer.value && !viewModel.isProcessingRecording.value) {
            viewModel.statusMessage.value = hint
            serviceScope.launch {
                delay(AUDIO_MODE_HINT_DURATION_MS)
                if (viewModel.statusMessage.value == hint) {
                    viewModel.statusMessage.value = null
                }
            }
        }
        return null
    }

    private fun handleAudioPillClick() {
        when {
            viewModel.isAudioListening.value -> {
                if (AppConfig.isAudioAutoAnswerEnabled()) {
                    audioListenCoordinator.stopAndSubmit(
                        afterSequence = lastAutoAnswerSequence,
                        notifyEmpty = false,
                        onEmpty = {
                            Toast.makeText(this, R.string.audio_listening_stopped, Toast.LENGTH_SHORT).show()
                        }
                    )
                } else {
                    audioListenCoordinator.stopAndSubmit()
                }
            }
            viewModel.isAudioFinalizing.value -> {
                Toast.makeText(this, R.string.audio_finalizing_status, Toast.LENGTH_SHORT).show()
            }
            viewModel.isAudioSubmitting.value -> {
                Toast.makeText(this, R.string.audio_answering_status, Toast.LENGTH_SHORT).show()
            }
            viewModel.isProcessingRecording.value -> {
                Toast.makeText(this, R.string.audio_recording_busy, Toast.LENGTH_SHORT).show()
            }
            else -> {
                startConfiguredAudioListening(allowPermissionHandoff = true)
            }
        }
    }

    private fun validateAudioStartConfig(): String? {
        if (!AppConfig.isAudioAsrEnabled()) {
            return getString(R.string.audio_asr_disabled)
        }
        if (AppConfig.getAsrEngineMode() != AsrEngineMode.CLOUD_OPENAI) {
            return getString(R.string.audio_local_engine_unavailable)
        }
        if (BankConfig.isOfflineOnly() && !asrEngine.isLoopbackEndpoint()) {
            return getString(R.string.audio_offline_cloud_blocked)
        }
        if (!asrEngine.isReady) {
            return getString(R.string.audio_asr_not_configured)
        }
        return null
    }

    private fun requestAudioSetup(
        startRecording: Boolean = true,
        autoStart: Boolean = false
    ) {
        try {
            startActivity(Intent(this, AudioCaptureSetupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(AudioCaptureSetupActivity.EXTRA_START_RECORDING, startRecording)
                putExtra(AudioCaptureSetupActivity.EXTRA_AUTO_START, autoStart)
            })
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.audio_start_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    /** Returns null when listening started, or the user-facing error message when startup failed. */
    private fun startConfiguredAudioListening(allowPermissionHandoff: Boolean = true): String? {
        if (viewModel.isProcessingRecording.value) {
            val message = getString(R.string.audio_recording_busy)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return message
        }
        validateAudioStartConfig()?.let { message ->
            viewModel.showAudioError(message)
            return message
        }
        val source = AppConfig.getAudioSourceType()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val message = getString(R.string.audio_permission_denied)
            if (allowPermissionHandoff) requestAudioSetup(startRecording = true, autoStart = false)
            else viewModel.showAudioError(message)
            return message
        }
        if (source == AudioSourceType.PLAYBACK_CAPTURE && screenCaptureManager?.isReady != true) {
            val message = getString(R.string.audio_no_projection)
            if (allowPermissionHandoff) requestAudioSetup(startRecording = true, autoStart = false)
            else viewModel.showAudioError(message)
            return message
        }
        try {
            updateForegroundServiceTypes(includeMicrophone = source == AudioSourceType.MICROPHONE)
        } catch (e: SecurityException) {
            AppLog.e("FWS", "Microphone foreground-service promotion failed", e)
            if (allowPermissionHandoff && source == AudioSourceType.MICROPHONE) {
                requestAudioSetup(startRecording = true, autoStart = true)
                return null
            }
            val message = getString(R.string.audio_microphone_fgs_denied)
            viewModel.showAudioError(message)
            return message
        }
        prepareExclusiveAudioMode()
        if (viewModel.isProcessingRecording.value) {
            downgradeMicrophoneFgs()
            val message = getString(R.string.audio_recording_busy)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return message
        }
        if (::windowCoordinator.isInitialized) {
            windowCoordinator.setWindowDFocusable(false)
        }
        resetAnswerUiFields()
        viewModel.resetFollowUpState()
        viewModel.audioTranscript.value = ""
        activeAudioSource = source
        if (audioListenCoordinator.start(source)) {
            armedAudioSource = source
            viewModel.isAudioMode.value = true
            viewModel.statusMessage.value = getString(R.string.audio_listening_started)
            return null
        } else {
            activeAudioSource = null
            if (viewModel.isAudioMode.value) {
                downgradeMicrophoneFgs()
            } else {
                releaseAudioOnlyProjectionAndDowngradeFgs()
            }
            return getString(R.string.audio_source_unavailable)
        }
    }

    private fun downgradeMicrophoneFgs() {
        if (!windowState.destroyed) {
            runCatching {
                updateForegroundServiceTypes(
                    includeMicrophone = activeAudioSource == AudioSourceType.MICROPHONE &&
                        viewModel.isAudioListening.value,
                    includeMediaProjection = screenCaptureManager?.isReady == true
                )
            }.onFailure {
                AppLog.w("FWS", "Failed to downgrade microphone FGS: ${it.message}")
            }
        }
    }

    private fun releaseAudioOnlyProjectionAndDowngradeFgs() {
        if (mediaProjectionOwnedByAudioOnly) {
            mediaProjectionOwnedByAudioOnly = false
            screenCaptureManager?.release()
        }
        downgradeMicrophoneFgs()
    }

    private fun isAutoAnswerDeferRequired(): Boolean =
        answerFetcher.isBusy ||
            viewModel.isRecording.value ||
            viewModel.isProcessingRecording.value ||
            (::windowCoordinator.isInitialized && windowCoordinator.isWindowDEditing)

    private fun scheduleAudioAutoAnswer() {
        if (!viewModel.isAudioListening.value ||
            !AppConfig.isAudioAutoAnswerEnabled() ||
            autoAnswerPending ||
            autoAnswerScheduleJob?.isActive == true ||
            audioListenCoordinator.transcriptAfter(lastAutoAnswerSequence).text.length < AUTO_ANSWER_MIN_NEW_CHARS
        ) return

        val generation = audioListeningGeneration
        val scheduled = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                var waitedMs = 0L
                while (isAutoAnswerDeferRequired() && waitedMs < AUTO_ANSWER_BUSY_WAIT_LIMIT_MS) {
                    if (!viewModel.isAudioListening.value || !AppConfig.isAudioAutoAnswerEnabled()) return@launch
                    delay(AUTO_ANSWER_BUSY_POLL_MS)
                    waitedMs += AUTO_ANSWER_BUSY_POLL_MS
                }
                if (isAutoAnswerDeferRequired() || !viewModel.isAudioListening.value || !AppConfig.isAudioAutoAnswerEnabled()) {
                    return@launch
                }

                val previousAnswerAt = lastAutoAnswerAtMs
                val cooldownRemaining = previousAnswerAt?.let {
                    AUTO_ANSWER_COOLDOWN_MS - (SystemClock.elapsedRealtime() - it)
                } ?: 0L
                if (cooldownRemaining > 0L) delay(cooldownRemaining)
                while (isAutoAnswerDeferRequired() && waitedMs < AUTO_ANSWER_BUSY_WAIT_LIMIT_MS) {
                    if (!viewModel.isAudioListening.value || !AppConfig.isAudioAutoAnswerEnabled()) return@launch
                    delay(AUTO_ANSWER_BUSY_POLL_MS)
                    waitedMs += AUTO_ANSWER_BUSY_POLL_MS
                }
                if (isAutoAnswerDeferRequired() || !viewModel.isAudioListening.value || !AppConfig.isAudioAutoAnswerEnabled()) {
                    return@launch
                }

                val transcript = audioListenCoordinator.transcriptAfter(lastAutoAnswerSequence)
                if (transcript.text.length < AUTO_ANSWER_MIN_NEW_CHARS) return@launch
                lastAutoAnswerSequence = transcript.throughSequence
                autoAnswerPending = true
                viewModel.submitAudioQuestion(transcript.text, answerFetcher) {
                    if (audioListeningGeneration == generation) {
                        autoAnswerPending = false
                        lastAutoAnswerAtMs = SystemClock.elapsedRealtime()
                        scheduleAudioAutoAnswer()
                    }
                }
            } finally {
                if (autoAnswerScheduleJob === coroutineContext[kotlinx.coroutines.Job]) {
                    autoAnswerScheduleJob = null
                }
            }
        }
        autoAnswerScheduleJob = scheduled
        scheduled.start()
    }

    private fun updateForegroundServiceTypes(
        includeMicrophone: Boolean = false,
        includeMediaProjection: Boolean = screenCaptureManager?.isReady == true
    ) {
        val notification = NotificationHelper.buildNotification(
            this,
            isStealth = settings.stealthMode.value,
            isAudioListening = viewModel.isAudioListening.value
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (includeMediaProjection) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            if (includeMicrophone) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(Constants.NOTIFICATION_ID, notification, type)
        } else {
            startForeground(Constants.NOTIFICATION_ID, notification)
        }
    }

    // ── Card action handlers ────────────────────────────────────────────

    private fun closeAnswer() {
        AppLog.d("FWS", "closeAnswer called")
        if (::windowCoordinator.isInitialized) windowCoordinator.setWindowDFocusable(false)
        viewModel.resetFollowUpState()
        viewModel.currentFetchJob?.cancel()
        viewModel.currentFetchJob = null
        val recordingActive = viewModel.isRecording.value || viewModel.isProcessingRecording.value
        resetAnswerUiFields()
        if (recordingActive) {
            AppLog.d("FWS", "closeAnswer: recording active/processing, preserving data")
            viewModel.hasContent = false
            return
        }
        resetRecordingAndImageFields()
        viewModel.hasContent = false
    }

    private fun closeStatus() {
        if (::audioListenCoordinator.isInitialized &&
            (audioListenCoordinator.isListening || audioListenCoordinator.isFinalizing)
        ) {
            audioListenCoordinator.stop()
            viewModel.audioTranscript.value = ""
            viewModel.currentFetchJob?.cancel()
            viewModel.currentFetchJob = null
            viewModel.resetFollowUpState()
            resetAnswerUiFields()
            viewModel.hasContent = false
            return
        }
        viewModel.audioTranscript.value = ""
        viewModel.currentFetchJob?.cancel()
        viewModel.currentFetchJob = null
        viewModel.resetFollowUpState()
        val recordingActive = viewModel.isRecording.value || viewModel.isProcessingRecording.value
        if (recordingActive) {
            AppLog.d("FWS", "closeStatus: recording active/processing, preserving data")
            resetAnswerUiFields()
            viewModel.hasContent = false
            return
        }
        recorder.cancel()
        imageCollector.cancel()
        viewModel.invalidateCaptureSession()
        viewModel.isImageCollecting.value = false
        viewModel.isProcessingImages.value = false
        resetAnswerUiFields()
        resetRecordingAndImageFields()
    }

    private fun resetAnswerUiFields() {
        viewModel.invalidateAnswerDisplay()
        viewModel.showAnswer.value = false
        viewModel.answerText.value = null
        viewModel.paginatedAnswers.value = emptyList()
        viewModel.paginatedCopyTexts.value = emptyList()
        viewModel.clearAnswerSourceMetadata()
        viewModel.floatingStatus.value = FloatingStatus.Idle
        viewModel.statusMessage.value = null
    }

    private fun resetRecordingAndImageFields() {
        viewModel.recordingAnswers.value = emptyList()
        viewModel.recordingCopyTexts.value = emptyList()
        viewModel.recordingCaptureCount.value = 0
        viewModel.recordingSkippedCount.value = 0
        viewModel.recordingFailedCount.value = 0
        viewModel.recordingProcessedCount.value = 0
        viewModel.isProcessingRecording.value = false
        viewModel.imageCollectCount.value = 0
        viewModel.imageCaptureCount.value = 0
        viewModel.isImageResultActive.value = false
    }

    // ── Cleanup & Configuration ─────────────────────────────────────────

    override fun onDestroy() {
        windowState.destroyed = true
        if (activeInstance === this) activeInstance = null
        isRunning = false
        isScreenCaptureAuthorized = false
        isAudioProjectionAuthorized = false
        try {
            if (::captureHandler.isInitialized) captureHandler.cancelPendingCaptures()
            if (::audioListenCoordinator.isInitialized) audioListenCoordinator.release()
            if (::recorder.isInitialized) recorder.cancel()
            if (::imageCollector.isInitialized) imageCollector.cancel()
            if (::viewModel.isInitialized) {
                viewModel.isAudioMode.value = false
                viewModel.isAudioListening.value = false
                viewModel.isAudioFinalizing.value = false
                viewModel.isRecording.value = false
                viewModel.isProcessingRecording.value = false
                viewModel.resetFollowUpState()
                viewModel.currentFetchJob?.cancel()
                viewModel.currentFetchJob = null
            }
            serviceScope.cancel()
            try { unregisterReceiver(answerReceiver) } catch (_: IllegalArgumentException) {}

            if (::windowCoordinator.isInitialized) {
                windowCoordinator.destroyAll()
            } else if (::windowMgr.isInitialized) {
                windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, false)
                windowMgr.detachE()
                windowMgr.detachD()
                windowMgr.detachC()
                windowMgr.detachB()
                windowMgr.detachA()
            }

            screenCaptureManager?.releaseAll()
            shizukuCaptureBackend?.releaseAll()
        } catch (e: Exception) {
            AppLog.e("FWS", "onDestroy cleanup failed", e)
        } finally {
            rootCaptureBackend?.releaseAll()
            overlayHost.onDestroy()
            super.onDestroy()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (windowState.destroyed || !::windowPositioner.isInitialized) return
        windowPositioner.onConfigurationChanged()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
