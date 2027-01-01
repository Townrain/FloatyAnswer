package com.hwb.aianswerer

import android.app.Activity
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PointF
import android.os.Build
import android.os.IBinder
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
import com.hwb.aianswerer.config.AppConfig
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
        const val EXTRA_IMAGE_PATH = "image_path"
        const val EXTRA_PAGE_TICKET = "page_ticket"
        const val EXTRA_CAPTURE_SESSION = "capture_session"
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
    private lateinit var viewModel: FloatingWindowViewModel
    private lateinit var dismissZone: OverlayDismissZoneController
    private lateinit var windowPositioner: OverlayWindowPositioner
    private lateinit var windowCoordinator: OverlayWindowCoordinator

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
        windowState.destroyed = false
        overlayHost.onCreate()

        screenCaptureManager = ScreenCaptureManager(this) { ready ->
            if (!windowState.destroyed) isScreenCaptureAuthorized = ready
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
                    if (viewModel.statusMessage.value == msg) { viewModel.statusMessage.value = null }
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
        })

        recorder = RecordingCoordinator(pipeline, serviceScope, viewModel.recordingCallbacks)
        viewModel.recordingCoordinator = recorder
        imageCollector = ImageCollector(pipeline, serviceScope, viewModel.imageCallbacks)
        answerFetcher = AnswerFetcher(pipeline, serviceScope, viewModel.answerCallbacks)
        viewModel.answerFetcher = answerFetcher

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
            isRootCaptureReady = { rootCaptureBackend?.isReady == true }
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
                captureHandler.handleCapture()
            },
            onCloseAnswer = { closeAnswer() },
            onCloseStatus = { closeStatus() },
            onUpdateNotification = { isStealth -> updateNotification(isStealth) }
        )

        registerReceiver()

        // Android 14+ 强约束：onCreate 先以 SPECIAL_USE 启动，收到有效 MediaProjection 授权再升级
        NotificationHelper.createChannel(this)
        NotificationHelper.ensurePermission(this)
        val notification = NotificationHelper.buildNotification(this)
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
            stopSelf()
            return START_NOT_STICKY
        }
        intent?.let {
            if (it.hasExtra("resultCode") && it.hasExtra("data")) {
                val resultCode = it.getIntExtra("resultCode", Activity.RESULT_CANCELED)
                val data = IntentCompat.getParcelableExtra(it, "data", Intent::class.java)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val notification = NotificationHelper.buildNotification(this)
                        startForeground(
                            Constants.NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        )
                    }
                    if (screenCaptureManager?.isReady != true) {
                        screenCaptureManager?.initMediaProjection(resultCode, data)
                    } else {
                        AppLog.d("FWS", "onStartCommand: MediaProjection already ready, skip re-init")
                    }
                }
            }
            if (it.hasExtra("cropMode")) {
                viewModel.cropMode = it.getStringExtra("cropMode") ?: AppConfig.CROP_MODE_FULL
            }
            viewModel.savedCropRect = null
            viewModel.savedCropRectEach = null
        }
        return START_NOT_STICKY
    }

    private fun updateNotification(isStealth: Boolean) {
        val notification = NotificationHelper.buildNotification(this, isStealth)
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(Constants.NOTIFICATION_ID, notification)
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
        try {
            if (::captureHandler.isInitialized) captureHandler.cancelPendingCaptures()
            if (::recorder.isInitialized) recorder.cancel()
            if (::imageCollector.isInitialized) imageCollector.cancel()
            if (::viewModel.isInitialized) {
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
