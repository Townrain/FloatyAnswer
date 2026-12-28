package com.hwb.aianswerer

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.ViewModelProvider
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import com.hwb.aianswerer.overlay.ComposeOverlayHost
import com.hwb.aianswerer.overlay.EdgeSnapDragStrategy
import com.hwb.aianswerer.overlay.OverlayBoundsResolver
import com.hwb.aianswerer.overlay.OverlayDragStrategy
import com.hwb.aianswerer.overlay.OverlayLayoutGeometry
import com.hwb.aianswerer.overlay.SafeScreenBounds
import com.hwb.aianswerer.overlay.VisualRect
import com.hwb.aianswerer.ui.components.DismissZoneGeometry
import com.hwb.aianswerer.ui.components.FloatingStatus
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.ui.components.QuickAction
import com.hwb.aianswerer.ui.components.WindowAContent
import com.hwb.aianswerer.ui.components.WindowBContent
import com.hwb.aianswerer.ui.components.WindowCContent
import com.hwb.aianswerer.ui.components.WindowDContent
import com.hwb.aianswerer.ui.components.WindowEContent
import com.hwb.aianswerer.ui.components.IcGlobe
import com.hwb.aianswerer.ui.components.IcBulb
import com.hwb.aianswerer.ui.components.IcImage
import com.hwb.aianswerer.ui.components.IcRecord
import com.hwb.aianswerer.ui.components.IcVision
import com.hwb.aianswerer.ui.theme.AIAnswererTheme
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.capture.shizuku.ShizukuCaptureBackend
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ClipboardUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
 * 答案 ≤ [maxChars] 字符全显；超过则截断并追加 [ellipsis]。
 * 无任何答案时返回 null。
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
 * Floating window service — the runtime core of answer mode.
 *
 * Manages 3 independent WindowManager windows:
 *   Window A (Pill) — always visible, draggable pill button
 *   Window B (Toggles) — quick-toggle panel, shown/hidden on long-press
 *   Window C (Card) — answer/status card, shown when content is available
 *
 * Lifecycle:
 *   1. MainActivity requests permissions then starts via startForegroundService,
 *      passing MediaProjection intent data and answer settings in onStartCommand.
 *   2. onCreate creates Window A and registers BroadcastReceiver.
 *   3. B and C are created dynamically as needed.
 *   4. onDestroy releases everything.
 *
 * Heavy lifting is delegated to:
 *   - [SettingsService]     — settings reads / refresh
 *   - [CaptureHandler]      — capture → crop → recognition
 *   - [AnswerFetcher]       — search + LLM calls + pagination
 *   - [RecordingCoordinator] — recording session orchestration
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

        const val ACTION_CROP_RESULT = "com.hwb.aianswerer.ACTION_CROP_RESULT"
        const val ACTION_STOP = "com.hwb.aianswerer.ACTION_STOP"
        const val EXTRA_IMAGE_PATH = "image_path"
        const val EXTRA_PAGE_TICKET = "page_ticket"
    }

    // ── Infrastructure ──────────────────────────────────────────────────

    // Window A, B, C, D, E ComposeViews (owned by service, managed through windowMgr)
    private var windowAView: ComposeView? = null
    private var windowBView: ComposeView? = null
    private var windowCView: ComposeView? = null
    private var windowDView: ComposeView? = null
    private var windowEView: ComposeView? = null

    @Volatile private var destroyed = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var screenCaptureManager: ScreenCaptureManager? = null
    private var shizukuCaptureBackend: ShizukuCaptureBackend? = null
    private val textRecognitionManager = TextRecognitionManager.getInstance()
    private val pipeline = CapturePipeline(textRecognitionManager)
    private lateinit var windowMgr: FloatingWindowManager
    private lateinit var recorder: RecordingCoordinator
    private lateinit var imageCollector: ImageCollector

    // ── Extracted overlay architecture (FloatingX / EasyWindow / EasyFloat) ──

    private val overlayHost = ComposeOverlayHost()
    internal var dragStrategy: OverlayDragStrategy = EdgeSnapDragStrategy()
    private var lastScreenBounds: SafeScreenBounds? = null

    // ── Window E (Bottom Dismiss Zone) state ────────────────────────────
    private val isDismissZoneVisible = mutableStateOf(false)
    private val dismissTargetActive = mutableStateOf(false)
    private val dismissProximity = mutableFloatStateOf(0f)
    private val dismissBottomInsetDp = mutableFloatStateOf(0f)
    private var dismissHideJob: Job? = null

    // ── Extracted helpers ───────────────────────────────────────────────

    private lateinit var settings: SettingsService
    private lateinit var captureHandler: CaptureHandler
    private lateinit var answerFetcher: AnswerFetcher
    private lateinit var viewModel: FloatingWindowViewModel

    // ── Arc / toggle state ──────────────────────────────────────────────

    /** Whether quick-toggle window (B) is currently shown. */
    private var isArcExpanded = false

    /** Whether the user is actively dragging Window A. */
    private val isDraggingA = mutableStateOf(false)

    /** Measured size of the visible pill inside Window A (width, height) in px. */
    private var measuredSizeA: Pair<Float, Float>? = null

    /** Measured size of Window B content (width, height) in px. */
    private var measuredSizeB: Pair<Float, Float>? = null

    /** Dynamic width & non-overlapping vertical max height budgets for Window C / D in dp. */
    private val windowCardWidthDp = mutableFloatStateOf(FWDims.cardWidthDp.value)
    private val windowCMaxHeightDp = mutableFloatStateOf(FWDims.cardCompactMaxHeight.value)
    private val windowDMaxHeightDp = mutableFloatStateOf(FWDims.cardMaxHeight.value)

    /** Measured height of Window C content in px. */
    private var measuredWindowCHeight: Float? = null

    /** Measured height of Window D content in px. */
    private var measuredWindowDHeight: Float? = null
    private var isDetailExpanded = mutableStateOf(false)
    /** M16: 动画帧 B/C/D 同步节流时间戳 */
    private var lastAnimSyncMs = 0L
    /**
     * C/D 窗展开/收起过渡动画 Job。动画进行期间 snapshotFlow 跳过窗口增删,
     * 由动画回调统一收尾,避免动画帧与窗口操作竞争。
     */
    private var windowTransitionJob: Job? = null
    /** D 窗 attach 后等待首次测量,测量后播放从紧凑高度伸展到内容高度的展开动画。 */
    private var pendingExpandAnim = false
    /** 收起过渡完成、C 窗以透明状态创建,等待测量收缩后淡入(一次性)。 */
    private var pendingCFadeIn = false

    // ── LifecycleOwner / ViewModelStoreOwner / SavedStateRegistryOwner ──
    // 委托给独立 ComposeOverlayHost，保持 Service 对外契约与单测兼容

    override val lifecycle: Lifecycle get() = overlayHost.lifecycle
    override val viewModelStore: ViewModelStore get() = overlayHost.viewModelStore
    override val savedStateRegistry: SavedStateRegistry get() = overlayHost.savedStateRegistry

    private fun currentBounds(): SafeScreenBounds {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return OverlayBoundsResolver.resolve(wm, resources)
    }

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
                        if (!com.hwb.aianswerer.utils.ImageCropUtil.isValidTempCropPath(imagePath, cacheDir)) {
                            AppLog.w("FW", "Rejected invalid crop image path")
                            return
                        }
                        val cropRect = CropRect(
                            topLeft = android.graphics.PointF(tlX, tlY),
                            bottomRight = android.graphics.PointF(brX, brY)
                        )
                        when (viewModel.cropMode) {
                            AppConfig.CROP_MODE_ONCE -> { viewModel.savedCropRect = cropRect }
                            AppConfig.CROP_MODE_EACH -> { viewModel.savedCropRectEach = cropRect }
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
                    // L2: 真正重读持久化设置到 Compose 状态（原 refreshSettingsFromApp 为 noop）
                    settings.refresh()
                    // 外观设置需重新应用到窗口（大小/透明度等）
                    updateWindowAPosition()
                    viewModel.refreshSettingsFromApp()
                }
            }
        }
    }

    // ── Lifecycle ───────────────────────────────────────────────────────

    override fun attachBaseContext(newBase: Context?) {
        super.attachBaseContext(
            if (newBase != null) com.hwb.aianswerer.utils.LanguageUtil.attachBaseContext(newBase)
            else newBase
        )
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        isScreenCaptureAuthorized = false
        overlayHost.onCreate()

        screenCaptureManager = ScreenCaptureManager(this)
        shizukuCaptureBackend = ShizukuCaptureBackend()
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
            override fun isLeftSide(): Boolean = viewModel.floatOffsetX.floatValue < currentBounds().centerX
            override fun getDensity() = resources.displayMetrics.density
            override fun setFlagSecure(enabled: Boolean) { windowMgr.setAllStealthProtection(enabled) }
            override fun setWindowAlpha(alpha: Float) { windowMgr.setAllAlpha(alpha) }
            override fun animateWindowX(targetX: Float, animated: Boolean) { this@FloatingWindowService.animateWindowX(targetX, animated) }
            override fun setHasContent(has: Boolean) { viewModel.hasContent = has }
            override fun onRecordingBitmap(bitmap: Bitmap) { recorder.processBitmap(bitmap) }
            override fun onImageText(text: String) { imageCollector.processText(text) }
            override fun onImageBitmap(bitmap: Bitmap) { imageCollector.processBitmap(bitmap) }
            override fun beginImageCapture(): Long = imageCollector.reservePage()
            override fun onImageTextWithTicket(text: String, pageTicket: Long) {
                imageCollector.processText(text, pageTicket)
            }
            override fun onImageBitmapWithTicket(bitmap: Bitmap, pageTicket: Long) {
                imageCollector.processBitmap(bitmap, pageTicket)
            }
        })

        recorder = RecordingCoordinator(pipeline, serviceScope, viewModel.recordingCallbacks)
        imageCollector = ImageCollector(pipeline, serviceScope, viewModel.imageCallbacks)

        answerFetcher = AnswerFetcher(pipeline, serviceScope, viewModel.answerCallbacks)
        viewModel.answerFetcher = answerFetcher

        captureHandler = CaptureHandler(
            screenCaptureManager = screenCaptureManager,
            pipeline = pipeline,
            recorder = recorder,
            serviceScope = serviceScope,
            callbacks = captureCallbacks,
            context = this,
            shizukuCaptureBackend = shizukuCaptureBackend,
            shizukuScreenReader = shizukuCaptureBackend
        )

        registerReceiver()

        // Foreground notification
        // Android 14+ 强约束：仅在携带 MediaProjection 授权 Intent 时才可声明 FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION，
        // 否则 Shizuku / 纯无障碍模式启动会直接抛 SecurityException。
        // 因此 onCreate 先以 SPECIAL_USE 启动，若 onStartCommand 收到有效投影授权再升级为 MEDIA_PROJECTION | SPECIAL_USE。
        NotificationHelper.createChannel(this)
        NotificationHelper.ensurePermission(this)
        val notification = NotificationHelper.buildNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                Constants.NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(Constants.NOTIFICATION_ID, notification)
        }

        // 记录初始安全区边界，供旋转/折叠屏变化后按比例恢复相对位置
        lastScreenBounds = currentBounds()
        showFloatingWindow()

        overlayHost.onStart()
        overlayHost.onResume()
    }

    private fun registerReceiver() {
        val filter = IntentFilter(ACTION_CROP_RESULT)
        filter.addAction(Constants.ACTION_REFRESH_SETTINGS)
        ContextCompat.registerReceiver(this, answerReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        intent?.let {
            if (it.hasExtra("resultCode") && it.hasExtra("data")) {
                val resultCode = it.getIntExtra("resultCode", Activity.RESULT_CANCELED)
                val data = IntentCompat.getParcelableExtra(it, "data", Intent::class.java)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    // Android 14+ 必须先以 MEDIA_PROJECTION 类型调用 startForeground，再调用 getMediaProjection()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val notification = NotificationHelper.buildNotification(this)
                        startForeground(
                            Constants.NOTIFICATION_ID, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        )
                    }
                    // M1: 重入守卫——服务已运行时再次 start 会带相同 extra，跳过已就绪的 MediaProjection
                    if (screenCaptureManager?.isReady != true) {
                        screenCaptureManager?.initMediaProjection(resultCode, data)
                    } else {
                        AppLog.d("FWS", "onStartCommand: MediaProjection already ready, skip re-init")
                    }
                    isScreenCaptureAuthorized = screenCaptureManager?.isReady == true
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

    // ── CaptureHandlerCallbacks implementation ──────────────────────────

    private val captureCallbacks get() = viewModel.captureCallbacks

    // ── Floating window UI (3-window architecture) ──────────────────────

    /**
     * Creates Window A (Pill) — the primary always-visible window.
     * Windows B, C, D, E are created lazily when needed.
     */
    private fun showFloatingWindow() {
        val bounds = currentBounds()
        val aSize = getAWindowSize().toFloat()
        val buttonSizePx = settings.floatButtonSizeDp.value * bounds.density
        val isStealth = settings.stealthMode.value

        // Initial position: right safe edge, 30% down inside safe area
        viewModel.floatOffsetX.floatValue = bounds.clampCenterX(bounds.safeRight - aSize / 2f, aSize)
        viewModel.floatOffsetY.floatValue = bounds.clampTopY(bounds.safeTop + bounds.safeHeight * 0.30f, aSize)

        val aComposeView = overlayHost.createComposeView(this, isStealth) {
            AIAnswererTheme {
                // Window A — always visible pill button
                WindowAContent(
                    buttonSize = settings.floatButtonSizeDp.value,
                    buttonAlpha = settings.floatButtonAlpha.value,
                    floatingStatus = viewModel.floatingStatus.value,
                    isRecording = viewModel.isRecording.value,
                    isImageCollecting = viewModel.isImageCollecting.value,
                    isLeftSide = viewModel.floatOffsetX.floatValue < currentBounds().centerX,
                    isDragging = isDraggingA.value,
                    onCaptureClick = { captureHandler.handleCapture() },
                    onLongPress = {
                        AppLog.d("FWS", "onLongPress triggered, isArcExpanded=$isArcExpanded")
                        isArcExpanded = !isArcExpanded
                        if (isArcExpanded) {
                            try {
                                ensureWindowB()
                            } catch (e: Exception) {
                                AppLog.e("FWS", "ensureWindowB failed", e)
                            }
                        } else {
                            // M5: removeView 移出 Compose 回调，避免 snapshot 系统重入死锁
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                removeWindowB()
                            }
                        }
                    },
                    onDragStart = {
                        isDraggingA.value = true
                        showDismissZone()
                    },
                    onMove = { deltaX, deltaY -> dragWindowBy(deltaX, deltaY) },
                    onDragEnd = { _ ->
                        isDraggingA.value = false
                        handleDragEnd()
                    },
                    onDragCancel = {
                        isDraggingA.value = false
                        hideDismissZone()
                    },
                    onMeasuredSize = { w, h ->
                        val prev = measuredSizeA
                        measuredSizeA = w to h
                        if (prev == null || kotlin.math.abs(prev.first - w) > 1f || kotlin.math.abs(prev.second - h) > 1f) {
                            syncB()
                            syncC()
                            positionWindowD()
                        }
                    },
                    longPressDurationMs = settings.longPressDuration.value.toLong()
                )

                // Window C/D lifecycle observer — separate windows for status (C)
                // and answer content (D). When answer arrives, C is hidden and D
                // appears directly below (or above) Window A.
                LaunchedEffect(Unit) {
                    // 观察答案/状态/折叠三态：展开态显示 D 窗，收起态显示 C 窗（紧凑摘要）
                    var prevShow = false
                    snapshotFlow {
                        Triple(viewModel.showAnswer.value, viewModel.statusMessage.value, isDetailExpanded.value)
                    }.collect { (show, msg, expanded) ->
                        // 答案新到达且当前收起态 → 仅在开启「答案自动展开」时自动展开大卡片
                        if (show && !prevShow && !expanded && settings.autoExpandAnswer.value) {
                            AppLog.d("FWS", "snapshotFlow: answer arrived, auto-expanding")
                            isDetailExpanded.value = true
                            prevShow = true
                            return@collect
                        }
                        prevShow = show
                        if (windowTransitionJob?.isActive == true) {
                            AppLog.d("FWS", "snapshotFlow: transition anim active, skip window ops")
                            return@collect
                        }
                        // M4: 收集器内任何窗口操作异常都不允许杀死 LaunchedEffect
                        try {
                            syncWindows(show, msg, expanded)
                        } catch (e: Exception) {
                            AppLog.e("FWS", "snapshotFlow collect failed", e)
                        }
                    }
                }

                // Stealth mode toggle observer (D3) — Android 12+ 使用 setSkipScreenshot，低版本回退 FLAG_SECURE
                LaunchedEffect(Unit) {
                    snapshotFlow { settings.stealthMode.value }
                        .distinctUntilChanged()
                        .collect { stealth ->
                            windowMgr.setAllStealthProtection(stealth)
                            windowMgr.setAllAlpha(if (stealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
                            listOfNotNull(windowAView, windowBView, windowCView, windowDView, windowEView).forEach { view ->
                                view.importantForAccessibility = if (stealth)
                                    View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                else View.IMPORTANT_FOR_ACCESSIBILITY_YES
                            }
                            updateNotification(stealth)
                        }
                }
            }
        }

        val aParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.A,
            buttonSizePx = buttonSizePx.toInt(),
            isStealth = isStealth
        )

        // S6: attachA 失败时不能崩溃服务——catch 并清理部分状态
        try {
            windowMgr.attachA(aComposeView, aParams, applySkipScreenshot = isStealth)
        } catch (e: Exception) {
            AppLog.e("FWS", "attachA failed — floating window unavailable", e)
            windowMgr.detachA()
            return
        }
        windowAView = aComposeView
        updateWindowAPosition()
    }

    /**
     * C/D 窗生命周期同步(快照收集器与过渡动画回调共用):
     * 展开态只留 D(完整答案),收起态只留 C(紧凑摘要),无内容则全部移除。
     */
    private fun syncWindows(show: Boolean, msg: String?, expanded: Boolean) {
        val hasContent = show || msg != null
        AppLog.d("FWS", "syncWindows: showAnswer=$show statusMessage=$msg expanded=$expanded hasContent=$hasContent cView=${windowMgr.cView != null} dView=${windowMgr.dView != null}")
        if (show) {
            // Answer ready: 展开态显示 D(完整答案),收起态显示 C(紧凑摘要)
            if (expanded) {
                if (windowMgr.cView != null) removeWindowC()
                if (windowMgr.dView == null) ensureWindowD()
            } else {
                if (windowMgr.dView != null) removeWindowD()
                if (windowMgr.cView == null) ensureWindowC()
            }
        } else if (msg != null) {
            // Status message: show C, hide D
            if (windowMgr.dView != null) removeWindowD()
            if (windowMgr.cView == null) ensureWindowC()
        } else {
            // Clean up: nothing to show
            AppLog.d("FWS", "syncWindows: cleaning up windows")
            removeWindowD()
            removeWindowC()
        }
    }

    // ── Window B (Quick Toggles) ────────────────────────────────────────

    /** Creates and attaches Window B, positioned adjacent to A. */
    private fun ensureWindowB() {
        AppLog.d("FWS", "ensureWindowB: start")
        if (windowMgr.bView != null) { AppLog.d("FWS", "ensureWindowB: already exists, return"); return }

        val bounds = currentBounds()
        val density = bounds.density
        val buttonSizePx = settings.floatButtonSizeDp.value * density
        val isStealth = settings.stealthMode.value

        val bComposeView = overlayHost.createComposeView(this, isStealth) {
            AIAnswererTheme {
                val isLeftNow = viewModel.floatOffsetX.floatValue < currentBounds().centerX
                WindowBContent(
                    t = sandboxTheme(),
                    actions = buildQuickActions(),
                    scale = 1f,
                    isLeftSide = isLeftNow,
                    transformOrigin = if (isLeftNow) TransformOrigin(0f, 0.5f) else TransformOrigin(1f, 0.5f),
                    onMeasuredSize = { w, h ->
                        AppLog.d("FWS", "WindowB onMeasuredSize: $w x $h")
                        if (w > 0f && h > 0f) {
                            val prev = measuredSizeB
                            measuredSizeB = w to h
                            if (prev == null || kotlin.math.abs(prev.first - w) > 1f || kotlin.math.abs(prev.second - h) > 1f) {
                                syncB()
                                syncC()
                                positionWindowD()
                            }
                        }
                    }
                )
            }
        }

        val bParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.B,
            buttonSizePx = buttonSizePx.toInt(),
            isStealth = isStealth
        )

        var attachBOk = false
        try {
            windowMgr.attachB(bComposeView, bParams, applySkipScreenshot = isStealth)
            attachBOk = windowMgr.bView != null
        } catch (e: Exception) {
            AppLog.e("FWS", "attachB failed", e)
        }

        if (!attachBOk) {
            AppLog.e("FWS", "ensureWindowB: attachB failed, window not created"); return
        }
        windowBView = bComposeView
        measuredSizeB = null
        syncB()
        syncC()
        positionWindowD()
    }

    /** Detaches and disposes Window B and repositions C/D smoothly back to Window A. */
    private fun removeWindowB() {
        windowMgr.detachB()
        overlayHost.disposeView(windowBView)
        windowBView = null
        measuredSizeB = null
        syncC()
        positionWindowD()
    }

    /** Builds the quick-toggle action list from current settings state. */
    private fun buildQuickActions(): List<QuickAction> {
        val enabledModes = settings.quickModes.value
        val vlmLabel = getString(R.string.float_quick_vlm)
        val searchLabel = getString(R.string.float_quick_search)
        val reasoningLabel = getString(R.string.float_quick_reasoning)
        val recordLabel = getString(R.string.float_quick_record)
        val imageLabel = getString(R.string.float_quick_image)
        val forceShotLabel = getString(R.string.float_quick_force_shot)
        val allActions = mutableListOf(
            AppConfig.QUICK_MODE_VLM to QuickAction(
                icon = IcVision,
                label = vlmLabel,
                enabled = settings.visionEnabled.value,
                onClick = {
                    val enabling = !settings.visionEnabled.value
                    if (enabling) {
                        if (!AppConfig.isVisionConfigValid()) {
                            Toast.makeText(
                                this@FloatingWindowService,
                                "请先在主页 VLM 模型中选择可用的视觉模型",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@QuickAction
                        }
                        val shizukuReady = AppConfig.isShizukuModeEnabled() &&
                            shizukuCaptureBackend?.isReady == true
                        if (!shizukuReady && screenCaptureManager?.isReady != true) {
                            Toast.makeText(
                                this@FloatingWindowService,
                                "当前会话未授权录屏，请返回主页重新进入答题模式",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@QuickAction
                        }
                    }
                    settings.visionEnabled.value = !settings.visionEnabled.value
                    AppConfig.saveVisionEnabled(settings.visionEnabled.value)
                    val msg = if (settings.shizukuMode.value) {
                        if (settings.visionEnabled.value) getString(R.string.float_toggle_shizuku_vlm_on)
                        else getString(R.string.float_toggle_shizuku_vlm_off)
                    } else {
                        if (settings.visionEnabled.value) getString(R.string.float_toggle_vlm_on)
                        else getString(R.string.float_toggle_vlm_off)
                    }
                    Toast.makeText(this@FloatingWindowService, msg, Toast.LENGTH_SHORT).show()
                }
            ),
            AppConfig.QUICK_MODE_SEARCH to QuickAction(
                icon = IcGlobe,
                label = searchLabel,
                enabled = settings.searchEnabled.value,
                onClick = {
                    val hasProviders = com.hwb.aianswerer.providers.WebSearchStorage.getEnabledProviders().isNotEmpty()
                    if (!hasProviders && !settings.searchEnabled.value) {
                        Toast.makeText(this@FloatingWindowService,
                            getString(R.string.float_toggle_search_no_provider),
                            Toast.LENGTH_SHORT).show()
                        return@QuickAction
                    }
                    settings.searchEnabled.value = !settings.searchEnabled.value
                    com.hwb.aianswerer.providers.WebSearchStorage.saveSearchEnabled(settings.searchEnabled.value)
                    Toast.makeText(this@FloatingWindowService,
                        if (settings.searchEnabled.value) getString(R.string.float_toggle_search_on) else getString(R.string.float_toggle_search_off),
                        Toast.LENGTH_SHORT).show()
                }
            ),
            AppConfig.QUICK_MODE_THINKING to QuickAction(
                icon = IcBulb,
                label = reasoningLabel,
                enabled = settings.reasoningEnabled.value,
                onClick = {
                    settings.reasoningEnabled.value = !settings.reasoningEnabled.value
                    AppConfig.saveReasoningEffort(settings.reasoningEnabled.value)
                    Toast.makeText(this@FloatingWindowService,
                        if (settings.reasoningEnabled.value) getString(R.string.float_toggle_reasoning_on) else getString(R.string.float_toggle_reasoning_off),
                        Toast.LENGTH_SHORT).show()
                }
            ),
            AppConfig.QUICK_MODE_MULTI_IMAGE to QuickAction(
                icon = IcImage,
                label = imageLabel,
                enabled = settings.imageEnabled.value,
                onClick = {
                    if (viewModel.isImageCollecting.value) {
                        imageCollector.stop()
                        viewModel.isImageCollecting.value = false
                        viewModel.isProcessingImages.value = imageCollector.isProcessing
                        // P0-5: 进入多图结果展示期 — onResult 守卫放行；普通答题/录制会复位此标志
                        viewModel.isImageResultActive.value = true
                        settings.imageEnabled.value = false
                        Toast.makeText(this@FloatingWindowService,
                            getString(R.string.image_analyzing),
                            Toast.LENGTH_SHORT).show()
                    } else {
                        if (recorder.isActive) {
                            viewModel.stopRecording(recorder)
                        }
                        imageCollector.start()
                        viewModel.resetFollowUpState() // 新多图会话：使旧题追问的迟到回复失效
                        viewModel.isImageCollecting.value = true
                        viewModel.imageCollectCount.value = 0
                        viewModel.imageCaptureCount.value = 0
                        // P0-5: 新多图会话开始 → 关闭旧结果窗口
                        viewModel.isImageResultActive.value = false
                        viewModel.showAnswer.value = false
                        viewModel.paginatedAnswers.value = emptyList()
                        // Fix A: 立即显示状态消息，让折叠窗马上出现（窗口由 statusMessage 驱动）
                        viewModel.statusMessage.value = getString(R.string.image_collection_start)
                        settings.imageEnabled.value = true
                        Toast.makeText(this@FloatingWindowService,
                            getString(R.string.image_collection_start),
                            Toast.LENGTH_SHORT).show()
                    }
                }
            ),
            AppConfig.QUICK_MODE_RECORD to QuickAction(
                icon = IcRecord,
                label = recordLabel,
                enabled = viewModel.isRecording.value,
                onClick = {
                    if (viewModel.isRecording.value) {
                        viewModel.stopRecording(recorder)
                    } else {
                        if (viewModel.isImageCollecting.value) {
                            imageCollector.cancel()
                            viewModel.isImageCollecting.value = false
                            viewModel.isProcessingImages.value = false
                            viewModel.isImageResultActive.value = false // P0-5: 切录制 → 关闭多图结果窗口
                            settings.imageEnabled.value = false
                        }
                        viewModel.startRecording(recorder)
                    }
                }
            )
        )
        if (settings.shizukuMode.value) {
            allActions.add(
                AppConfig.QUICK_MODE_FORCE_SHOT to QuickAction(
                    icon = IcVision,
                    label = forceShotLabel,
                    enabled = settings.shizukuForceVision.value,
                    onClick = {
                        settings.shizukuForceVision.value = !settings.shizukuForceVision.value
                        AppConfig.saveShizukuForceVision(settings.shizukuForceVision.value)
                        Toast.makeText(
                            this@FloatingWindowService,
                            if (settings.shizukuForceVision.value) getString(R.string.float_toggle_force_shot_on)
                            else getString(R.string.float_toggle_force_shot_off),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            )
        }
        val filtered = allActions.filter { (modeId, _) -> modeId in enabledModes }.map { it.second }
        return filtered.ifEmpty { allActions.map { it.second } }
    }

    // ── Window C (Answer/Status Card) ──────────────────────────────────

    /** Creates and attaches Window C, positioned below A. */
    private fun ensureWindowC() {
        AppLog.d("FWS", "ensureWindowC: start")
        if (windowMgr.cView != null) { AppLog.d("FWS", "ensureWindowC: already exists, return"); return }

        val metrics = resources.displayMetrics
        val density = metrics.density
        val buttonSizePx = settings.floatButtonSizeDp.value * density
        val isStealth = settings.stealthMode.value
        AppLog.d("FWS", "ensureWindowC: density=$density isStealth=$isStealth")
        // 窗口初始高度按内容模式设定，避免窗口大于内容产生透明触摸区（阻挡底层按键）：
        // 答案摘要模式：单行标题，用上次实测或紧凑值（72dp）；
        // 状态消息模式：1-2 行消息，用 96dp——不再用 180dp 上限（真机上 Compose 测量
        // 会把 Box 撑满到上限上报假值，导致窗口永不收缩）。
        val answerMode = viewModel.showAnswer.value
        if (answerMode) {
            if (measuredWindowCHeight == null) {
                measuredWindowCHeight = (FWDims.cardCompactInitHeight.value * density).toFloat()
            }
        } else {
            measuredWindowCHeight = (FWDims.cardStatusInitHeight.value * density).toFloat()
        }

        val cComposeView = overlayHost.createComposeView(this, isStealth) {
            AIAnswererTheme {
                WindowCContent(
                    showAnswer = viewModel.showAnswer.value,
                    hasAnswer = hasCardContent(),
                    statusMessage = viewModel.statusMessage.value,
                    floatingStatus = viewModel.floatingStatus.value,
                    cardAlpha = settings.floatCardAlpha.value,
                    recordingCaptureCount = viewModel.recordingCaptureCount.value,
                    isRecording = viewModel.isRecording.value,
                    isProcessingRecording = viewModel.isProcessingRecording.value,
                    onCloseAnswer = { closeAnswer() },
                    onCloseStatus = { closeStatus() },
                    onMeasuredHeight = { h ->
                        AppLog.d("FWS", "WindowC measuredHeight=$h (was=${measuredWindowCHeight})")
                        val upper = (FWDims.cardCompactMaxHeight.value * density).toFloat()
                        if (h < upper - 1f) {
                            measuredWindowCHeight = h
                        }
                        syncC()
                        if (pendingCFadeIn) {
                            pendingCFadeIn = false
                            val target = if (settings.stealthMode.value)
                                Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA
                            windowMgr.setAlpha(windowMgr.cView, 0f)
                            windowMgr.animateWindowAlpha(
                                scope = serviceScope,
                                view = windowMgr.cView,
                                from = 0f,
                                to = target,
                                durationMs = 90L
                            )
                        }
                    },
                    onDismissRequest = { removeWindowC() },
                    isExpanded = isDetailExpanded.value,
                    onToggleExpanded = { expanded -> isDetailExpanded.value = expanded },
                    summaryText = buildCollapsedAnswerSummary(
                        copyTexts = viewModel.paginatedCopyTexts.value.ifEmpty {
                            viewModel.recordingCopyTexts.value
                        },
                        fallbackAnswer = viewModel.answerText.value,
                        prefix = getString(R.string.float_answer_title) + ":"
                    ),
                    onCopyAnswer = {
                        val text = buildCollapsedCopyText(
                            copyTexts = viewModel.paginatedCopyTexts.value.ifEmpty {
                                viewModel.recordingCopyTexts.value
                            },
                            fallbackAnswer = viewModel.answerText.value
                        )
                        if (text.isNotBlank()) {
                            ClipboardUtil.copyToClipboard(this@FloatingWindowService, text)
                        }
                    },
                    cardWidthDp = windowCardWidthDp.floatValue.dp,
                    maxHeightDp = windowCMaxHeightDp.floatValue.dp
                )
            }
        }

        AppLog.d("FWS", "ensureWindowC: creating layout params...")
        val cParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.C,
            buttonSizePx = buttonSizePx.toInt(),
            isStealth = isStealth
        )
        AppLog.d("FWS", "ensureWindowC: params size=${cParams.width}x${cParams.height}")

        AppLog.d("FWS", "ensureWindowC: calling attachC... cView before=${windowMgr.cView != null}")
        var attachCOk = false
        try {
            windowMgr.attachC(cComposeView, cParams, applySkipScreenshot = settings.stealthMode.value)
            attachCOk = windowMgr.cView != null
            AppLog.d("FWS", "ensureWindowC: attachC done, cView after=${windowMgr.cView != null} cParams=${cParams.width}x${cParams.height} x=${cParams.x} y=${cParams.y}")
        } catch (e: Exception) {
            AppLog.e("FWS", "attachC failed", e)
        }

        // P4: attach 失败时不要赋值 windowCView / 不要 syncC
        if (!attachCOk) {
            AppLog.e("FWS", "ensureWindowC: attachC failed, window not created"); return
        }
        windowCView = cComposeView
        AppLog.d("FWS", "ensureWindowC: calling syncC... measuredCHeight=$measuredWindowCHeight")
        syncC()
        AppLog.d("FWS", "ensureWindowC: COMPLETE. final cParams=${windowMgr.cParams?.width}x${windowMgr.cParams?.height}")
    }

    /** Detaches and disposes Window C. */
    private fun removeWindowC() {
        AppLog.d("FWS", "removeWindowC called! cView=${windowMgr.cView != null}")
        windowMgr.detachC()
        overlayHost.disposeView(windowCView)
        windowCView = null
        pendingCFadeIn = false
    }

    // ── Window D (Answer Detail + Follow-up Q&A) ─────────────────────────

    /** Dynamically switches Window D focusability for the in-overlay follow-up keyboard. */
    private fun setWindowDFocusable(focusable: Boolean) {
        if (destroyed || !::windowMgr.isInitialized) return
        windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, focusable)
    }

    /** Creates and attaches Window D (full answer content + follow-up Q&A) below/above Window A. */
    private fun ensureWindowD() {
        if (windowMgr.dView != null) return
        AppLog.d("FWS", "ensureWindowD: start")

        val density = resources.displayMetrics.density

        val dComposeView = overlayHost.createComposeView(this, settings.stealthMode.value) {
            AIAnswererTheme {
                WindowDContent(
                    hasAnswer = hasCardContent(),
                    paginatedAnswers = viewModel.paginatedAnswers.value,
                    recordingAnswers = viewModel.recordingAnswers.value,
                    isRecording = viewModel.isRecording.value,
                    isProcessingRecording = viewModel.isProcessingRecording.value,
                    recordingProcessedCount = viewModel.recordingProcessedCount.value,
                    recordingCaptureCount = viewModel.recordingCaptureCount.value,
                    imageCaptureCount = viewModel.imageCaptureCount.value,
                    isImageResult = viewModel.isImageResultActive.value,
                    onCopyRecordingAnswer = { text ->
                        ClipboardUtil.copyToClipboard(this@FloatingWindowService, text)
                    },
                    onCloseAnswer = { closeAnswer() },
                    onMeasuredHeight = { h ->
                        AppLog.d("FWS", "WindowD measuredHeight=$h")
                        measuredWindowDHeight = h
                        if (windowTransitionJob?.isActive != true) {
                            positionWindowD()
                        }
                    },
                    cardAlpha = settings.floatCardAlpha.value,
                    onCollapse = { collapseWindowD() },
                    followUpTurns = viewModel.followUpTurns.value,
                    isFollowUpLoading = viewModel.isFollowUpLoading.value,
                    followUpError = viewModel.followUpError.value,
                    isFollowUpInputVisible = viewModel.isFollowUpInputVisible.value,
                    onToggleFollowUpInput = { visible ->
                        viewModel.isFollowUpInputVisible.value = visible
                        if (!visible) setWindowDFocusable(false)
                    },
                    onFollowUpInputFocusChanged = { focused -> setWindowDFocusable(focused) },
                    onSubmitFollowUp = { question -> viewModel.submitFollowUp(question) },
                    cardWidthDp = windowCardWidthDp.floatValue.dp,
                    maxHeightDp = windowDMaxHeightDp.floatValue.dp
                )
            }
        }

        val dParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.D,
            buttonSizePx = (settings.floatButtonSizeDp.value * density).toInt(),
            isStealth = settings.stealthMode.value
        )
        try {
            windowMgr.attachD(dComposeView, dParams, applySkipScreenshot = settings.stealthMode.value)
        } catch (e: Exception) {
            AppLog.e("FWS", "attachD failed", e)
            windowDView = null
            measuredWindowDHeight = null
            return
        }
        windowDView = dComposeView
        measuredWindowDHeight = null
        pendingExpandAnim = true
        positionWindowD()
    }

    /** Detaches and disposes Window D, always restoring non-focusable flag first. */
    private fun removeWindowD() {
        setWindowDFocusable(false)
        viewModel.isFollowUpInputVisible.value = false
        windowMgr.detachD()
        overlayHost.disposeView(windowDView)
        windowDView = null
        measuredWindowDHeight = null
        pendingExpandAnim = false
        isDetailExpanded.value = false
    }

    // ── Window E (Bottom Drag-to-Close Hotzone) ──────────────────────────

    private fun showDismissZone() {
        if (destroyed || !::windowMgr.isInitialized) return
        dismissHideJob?.cancel()
        dismissHideJob = null
        val bounds = currentBounds()
        val safeBottomInsetPx = (bounds.screenHeight - bounds.safeBottom).coerceAtLeast(0)
        dismissBottomInsetDp.floatValue = safeBottomInsetPx / bounds.density
        dismissTargetActive.value = false
        dismissProximity.floatValue = 0f

        if (windowMgr.eView == null) {
            val eComposeView = overlayHost.createComposeView(this, settings.stealthMode.value) {
                AIAnswererTheme {
                    WindowEContent(
                        t = sandboxTheme(),
                        visible = isDismissZoneVisible.value,
                        isTargetActive = dismissTargetActive.value,
                        proximity = dismissProximity.floatValue,
                        bottomInsetDp = dismissBottomInsetDp.floatValue.dp
                    )
                }
            }
            val eParams = windowMgr.createLayoutParams(
                windowId = FloatingWindowManager.WindowId.E,
                buttonSizePx = 0,
                isStealth = settings.stealthMode.value
            )
            try {
                windowMgr.attachE(eComposeView, eParams, applySkipScreenshot = settings.stealthMode.value)
                windowEView = eComposeView
            } catch (e: Exception) {
                AppLog.e("FWS", "attachE failed", e)
                overlayHost.disposeView(eComposeView)
                return
            }
        }
        isDismissZoneVisible.value = true
    }

    private fun updateDismissZoneForDrag(pillCenterX: Float, pillCenterY: Float, bounds: SafeScreenBounds) {
        val safeBottomInsetPx = (bounds.screenHeight - bounds.safeBottom).coerceAtLeast(0).toFloat()
        dismissBottomInsetDp.floatValue = safeBottomInsetPx / bounds.density
        val proximity = DismissZoneGeometry.computeProximity(
            fingerCenterX = pillCenterX,
            fingerCenterY = pillCenterY,
            screenWidth = bounds.screenWidth.toFloat(),
            screenHeight = bounds.screenHeight.toFloat(),
            safeBottomInsetPx = safeBottomInsetPx,
            density = bounds.density
        )
        val wasActive = dismissTargetActive.value
        val active = DismissZoneGeometry.isPointInDismissZone(
            fingerCenterX = pillCenterX,
            fingerCenterY = pillCenterY,
            screenWidth = bounds.screenWidth.toFloat(),
            screenHeight = bounds.screenHeight.toFloat(),
            safeBottomInsetPx = safeBottomInsetPx,
            density = bounds.density,
            wasActive = wasActive
        )
        dismissProximity.floatValue = proximity
        dismissTargetActive.value = active
        if (active && !wasActive) {
            windowAView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun hideDismissZone(immediate: Boolean = false) {
        isDismissZoneVisible.value = false
        dismissTargetActive.value = false
        dismissProximity.floatValue = 0f
        dismissHideJob?.cancel()
        if (immediate || destroyed) {
            dismissHideJob = null
            windowMgr.detachE()
            overlayHost.disposeView(windowEView)
            windowEView = null
            return
        }
        dismissHideJob = serviceScope.launch {
            delay(180L)
            if (!isDismissZoneVisible.value) {
                windowMgr.detachE()
                overlayHost.disposeView(windowEView)
                windowEView = null
            }
        }
    }

    /**
     * 收起 D 窗:先播高度收缩动画(顶部/底部固定,收缩到紧凑摘要高度)并同步淡出,
     * 动画结束后移除 D 窗、恢复紧凑 C 窗——两者位置/尺寸对齐,实现丝滑衔接。
     * 动画被中断(如拖拽、状态变化)时由 onDone 立即完成窗口替换,降级为瞬间切换。
     */
    private fun collapseWindowD() {
        setWindowDFocusable(false)
        viewModel.isFollowUpInputVisible.value = false
        if (windowMgr.dView == null) {
            isDetailExpanded.value = false
            return
        }
        isDetailExpanded.value = false
        val dView = windowMgr.dView ?: return
        val dParams = windowMgr.dParams ?: return
        val fromH = dParams.height
        val fromY = dParams.y
        // 目标高度 = C 窗上次实测高度(收起态窗口形状),未知时用紧凑初始值
        val density = resources.displayMetrics.density
        val toH = (measuredWindowCHeight ?: (FWDims.cardCompactInitHeight.value * density).toFloat())
            .toInt().coerceAtLeast(1)
        // D 在 A 下方:顶部固定、底部上移(从下往上收起);D 在 A 上方:底部固定
        val keepTop = windowMgr.aParams?.let { fromY > it.y } ?: true
        val anchorY = if (keepTop) fromY else fromY + fromH
        windowTransitionJob?.cancel()
        windowTransitionJob = windowMgr.animateWindowHeight(
            scope = serviceScope,
            view = dView,
            fromH = fromH,
            toH = toH,
            keepTop = keepTop,
            anchorY = anchorY,
            fromAlpha = dParams.alpha,
            toAlpha = 0f,
            durationMs = 160L
        ) {
            // 服务销毁中(scope.cancel 触发):跳过窗口操作,避免销毁后创建窗口
            if (destroyed) return@animateWindowHeight
            windowTransitionJob = null
            if (viewModel.showAnswer.value || viewModel.statusMessage.value != null) {
                // 收起完成:移除 D 后以透明状态创建 C 窗,
                // 等 C 窗测量收缩到实际高度后再淡入,避免"出现→收缩"跳变闪烁
                pendingCFadeIn = true
                removeWindowD()
                if (windowMgr.cView == null) ensureWindowC()
                windowMgr.setAlpha(windowMgr.cView, 0f)
            } else {
                syncWindows(viewModel.showAnswer.value, viewModel.statusMessage.value, isDetailExpanded.value)
            }
        }
    }

    /**
     * Positions Window D cleanly below (or above) the combined visual bounds of
     * Window A and any open Window B, capping its vertical height budget so tall
     * follow-up cards scroll internally instead of overlapping the top row.
     */
    private fun positionWindowD() {
        if (windowMgr.dView == null) return
        val aParams = windowMgr.aParams ?: return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val density = bounds.density
        AppLog.d("FWS", "positionWindowD: aPos=${aParams.x},${aParams.y} aSize=${aParams.width}x${aParams.height}")

        val pillVisual = currentPillVisualRect(aParams, bounds)
        val quickVisual = currentQuickPanelVisualRect(bounds)
        val cardLayout = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pillVisual,
            quickPanelVisual = quickVisual,
            desiredCardWidthPx = OverlayLayoutGeometry.dpToPx(FWDims.cardWidthDp.value, density),
            measuredCardHeightPx = measuredWindowDHeight?.toInt(),
            maxCapHeightPx = OverlayLayoutGeometry.dpToPx(FWDims.cardMaxHeight.value, density),
            horizontalMarginPx = OverlayLayoutGeometry.dpToPx(FWDims.cardHorizontalMarginDp.value, density),
            verticalGapPx = OverlayLayoutGeometry.dpToPx(FWDims.cardVisualGapDp.value, density),
            bounds = bounds
        )

        windowCardWidthDp.floatValue = cardLayout.widthPx / density
        windowDMaxHeightDp.floatValue = cardLayout.maxHeightPx / density

        val dW = cardLayout.widthPx
        val dH = (measuredWindowDHeight?.toInt() ?: cardLayout.maxHeightPx).coerceIn(1, cardLayout.maxHeightPx)
        val dX = cardLayout.windowX
        val dY = cardLayout.windowY

        if (pendingExpandAnim && measuredWindowDHeight != null) {
            pendingExpandAnim = false
            val startH = (measuredWindowCHeight ?: (FWDims.cardCompactInitHeight.value * density).toFloat())
                .toInt().coerceIn(1, dH)
            val keepTop = cardLayout.placedBelow
            val anchorY = if (keepTop) dY else dY + dH
            windowMgr.updateLayoutD(
                windowX = dX,
                windowY = if (keepTop) anchorY else (anchorY - startH).coerceAtLeast(bounds.safeTop),
                width = dW,
                height = startH,
                alpha = 0f,
                screenW = screenW,
                screenH = screenH
            )
            windowTransitionJob?.cancel()
            windowTransitionJob = windowMgr.animateWindowHeight(
                scope = serviceScope,
                view = windowMgr.dView,
                fromH = startH,
                toH = dH,
                keepTop = keepTop,
                anchorY = anchorY,
                fromAlpha = 0f,
                toAlpha = if (settings.stealthMode.value) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA,
                durationMs = 160L
            ) {
                if (destroyed) return@animateWindowHeight
                windowTransitionJob = null
                syncWindows(viewModel.showAnswer.value, viewModel.statusMessage.value, isDetailExpanded.value)
            }
            return
        }

        windowMgr.updateLayoutD(
            windowX = dX,
            windowY = dY,
            width = dW,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )
    }

    /** Computes the screen-space visual rect of the visible pill inside Window A. */
    private fun currentPillVisualRect(
        aParams: WindowManager.LayoutParams,
        bounds: SafeScreenBounds
    ): VisualRect {
        val density = bounds.density
        val defaultPillH = OverlayLayoutGeometry.dpToPx(settings.floatButtonSizeDp.value.toFloat(), density)
        val defaultPillW = OverlayLayoutGeometry.dpToPx(settings.floatButtonSizeDp.value * 40f / 36f, density)
        val pillW = measuredSizeA?.first?.toInt()?.takeIf { it > 0 } ?: defaultPillW
        val pillH = measuredSizeA?.second?.toInt()?.takeIf { it > 0 } ?: defaultPillH
        val isLeft = viewModel.floatOffsetX.floatValue < bounds.centerX
        return OverlayLayoutGeometry.computePillVisualRect(
            windowAX = aParams.x,
            windowAY = aParams.y,
            windowAWidth = aParams.width,
            windowAHeight = aParams.height,
            pillWidthPx = pillW,
            pillHeightPx = pillH,
            isLeftSide = isLeft,
            isDragging = isDraggingA.value
        )
    }

    /** Returns the visible screen-space rect of Window B's dark capsule when attached, else null. */
    private fun currentQuickPanelVisualRect(bounds: SafeScreenBounds): VisualRect? {
        if (windowMgr.bView == null) return null
        val bParams = windowMgr.bParams ?: return null
        val density = bounds.density
        val shadowPadPx = OverlayLayoutGeometry.dpToPx(FWDims.quickPanelShadowPad.value, density)
        val (estW, estH) = estimateWindowBSizePx(density)
        val bW = measuredSizeB?.first?.toInt()?.takeIf { it > 0 }
            ?: if (bParams.width > 0) bParams.width else estW
        val bH = measuredSizeB?.second?.toInt()?.takeIf { it > 0 }
            ?: if (bParams.height > 0) bParams.height else estH
        return VisualRect(
            left = bParams.x + shadowPadPx,
            top = bParams.y + shadowPadPx,
            right = bParams.x + bW - shadowPadPx,
            bottom = bParams.y + bH - shadowPadPx
        )
    }

    private fun estimateWindowBSizePx(density: Float): Pair<Int, Int> {
        val shadowPad = FWDims.quickPanelShadowPad.value
        val estW = OverlayLayoutGeometry.dpToPx(
            FWDims.quickBtnSize.value * 5 + FWDims.quickBtnSpacing.value * 4 +
                FWDims.quickPanelHPadding.value * 2 + shadowPad * 2,
            density
        )
        val estH = OverlayLayoutGeometry.dpToPx(
            FWDims.quickBtnSize.value + FWDims.quickPanelVPadding.value * 2 + shadowPad * 2,
            density
        )
        return estW to estH
    }

    /** Whether there is card-worthy content to display. */
    private fun hasCardContent(): Boolean {
        return viewModel.showAnswer.value && (
            viewModel.answerText.value != null ||
            viewModel.paginatedAnswers.value.isNotEmpty() ||
            viewModel.recordingAnswers.value.isNotEmpty()
        )
    }

    // ── Window positioning ──────────────────────────────────────────────

    /** Size of Window A (square) in px, based on button size + margins. */
    private fun getAWindowSize(): Int {
        val density = resources.displayMetrics.density
        val buttonSizePx = settings.floatButtonSizeDp.value * density
        val padding = (FWDims.pillEdgeMargin.value * 2 * density).toInt()
        return buttonSizePx.toInt() + padding
    }

    /**
     * Updates Window A position from floatOffsetX / floatOffsetY.
     * displayWindowX tracks the actual window X coordinate (0 or screenW-aSize).
     */
    private fun updateWindowAPosition() {
        if (destroyed) return
        val aParams = windowMgr.aParams ?: return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val aSize = getAWindowSize()
        val snap = dragStrategy.onDragEnd(
            currentCenterX = viewModel.floatOffsetX.floatValue,
            currentTopY = viewModel.floatOffsetY.floatValue,
            windowSize = aSize.toFloat(),
            bounds = bounds
        )

        val x = bounds.clampWindowX(snap.windowX.toInt(), aSize)
        val y = bounds.clampWindowY(snap.topY.toInt(), aSize)

        viewModel.floatOffsetX.floatValue = snap.centerX
        viewModel.floatOffsetY.floatValue = snap.topY
        viewModel.displayWindowX.floatValue = x.toFloat()
        windowMgr.updateLayoutA(
            windowX = x,
            windowY = y,
            width = aSize,
            height = aSize,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )

        // Sync companion windows
        syncB()
        syncC()
        positionWindowD()
    }

    /** Positions Window B snugly adjacent to the visible pill of Window A (no double gap). */
    private fun syncB() {
        val aParams = windowMgr.aParams ?: return
        if (windowMgr.bView == null) return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val density = bounds.density
        val isLeft = viewModel.floatOffsetX.floatValue < bounds.centerX

        val bP = windowMgr.bParams ?: return
        val (estW, estH) = estimateWindowBSizePx(density)
        val measuredW = measuredSizeB?.first?.toInt()?.takeIf { it > 0 }
        val measuredH = measuredSizeB?.second?.toInt()?.takeIf { it > 0 }
        val effectiveW = measuredW ?: if (bP.width > 0) bP.width else estW
        val effectiveH = measuredH ?: if (bP.height > 0) bP.height else estH

        val pillVisual = currentPillVisualRect(aParams, bounds)
        val bLayout = OverlayLayoutGeometry.computeWindowBLayout(
            pillVisual = pillVisual,
            windowBWidth = effectiveW,
            windowBHeight = effectiveH,
            shadowPadPx = OverlayLayoutGeometry.dpToPx(FWDims.quickPanelShadowPad.value, density),
            visualGapPx = OverlayLayoutGeometry.dpToPx(FWDims.quickPanelGap.value, density),
            isLeftSide = isLeft,
            bounds = bounds
        )

        windowMgr.updateLayoutB(
            windowX = bLayout.windowX,
            windowY = bLayout.windowY,
            width = measuredW ?: WindowManager.LayoutParams.WRAP_CONTENT,
            height = measuredH ?: WindowManager.LayoutParams.WRAP_CONTENT,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )
    }

    /** Positions Window C below (or above) Window A + optional Window B without overlap. */
    private fun syncC() {
        val aParams = windowMgr.aParams ?: return
        if (windowMgr.cView == null) return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val density = bounds.density

        val defaultH = (FWDims.cardCompactInitHeight.value * density).toInt()
        val cH = (measuredWindowCHeight ?: defaultH.toFloat()).toInt()
        val pillVisual = currentPillVisualRect(aParams, bounds)
        val quickVisual = currentQuickPanelVisualRect(bounds)

        val cardLayout = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pillVisual,
            quickPanelVisual = quickVisual,
            desiredCardWidthPx = OverlayLayoutGeometry.dpToPx(FWDims.cardWidthDp.value, density),
            measuredCardHeightPx = cH,
            maxCapHeightPx = OverlayLayoutGeometry.dpToPx(FWDims.cardCompactMaxHeight.value, density),
            horizontalMarginPx = OverlayLayoutGeometry.dpToPx(FWDims.cardHorizontalMarginDp.value, density),
            verticalGapPx = OverlayLayoutGeometry.dpToPx(FWDims.cardVisualGapDp.value, density),
            bounds = bounds
        )

        windowCardWidthDp.floatValue = cardLayout.widthPx / density
        windowCMaxHeightDp.floatValue = cardLayout.maxHeightPx / density

        windowMgr.updateLayoutC(
            windowX = cardLayout.windowX,
            windowY = cardLayout.windowY,
            width = cardLayout.widthPx,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )
    }

    /** Handles drag gesture on Window A via pluggable [dragStrategy] and updates Window E hotzone. */
    private fun dragWindowBy(deltaX: Float, deltaY: Float) {
        viewModel.windowXAnimJob?.cancel()
        viewModel.windowXAnimJob = null
        windowTransitionJob?.cancel()
        val bounds = currentBounds()
        val aSize = getAWindowSize().toFloat()

        // 拖动时放宽底部边界至屏幕底缘，允许悬浮球自由拖入底部关闭热区
        val dragBounds = bounds.copy(safeBottom = bounds.screenHeight)
        val pos = dragStrategy.onDrag(
            currentCenterX = viewModel.floatOffsetX.floatValue,
            currentTopY = viewModel.floatOffsetY.floatValue,
            deltaX = deltaX,
            deltaY = deltaY,
            windowSize = aSize,
            bounds = dragBounds
        )

        viewModel.floatOffsetX.floatValue = pos.centerX
        viewModel.floatOffsetY.floatValue = pos.topY
        viewModel.displayWindowX.floatValue = pos.windowX.toFloat()

        windowMgr.updateLayoutA(
            windowX = pos.windowX,
            windowY = pos.windowY,
            width = aSize.toInt(),
            height = aSize.toInt(),
            alpha = Constants.VISIBLE_ALPHA,
            screenW = bounds.screenWidth.toFloat(),
            screenH = bounds.screenHeight.toFloat()
        )
        syncB()
        syncC()
        positionWindowD()
        updateDismissZoneForDrag(
            pillCenterX = pos.centerX,
            pillCenterY = pos.topY + aSize / 2f,
            bounds = bounds
        )
    }

    /** Handles release after dragging Window A: stops service if inside Window E hotzone, else snaps via strategy. */
    private fun handleDragEnd() {
        val shouldDismiss = dismissTargetActive.value
        if (shouldDismiss) {
            hideDismissZone(immediate = true)
            Toast.makeText(this, getString(R.string.toast_mode_stopped), Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }
        hideDismissZone()
        val bounds = currentBounds()
        val aSize = getAWindowSize().toFloat()
        val snap = dragStrategy.onDragEnd(
            currentCenterX = viewModel.floatOffsetX.floatValue,
            currentTopY = viewModel.floatOffsetY.floatValue,
            windowSize = aSize,
            bounds = bounds
        )
        viewModel.floatOffsetX.floatValue = snap.centerX
        viewModel.floatOffsetY.floatValue = snap.topY
        // 若松手时悬浮球在底部导航栏区域，平滑回弹到安全区内
        windowMgr.aParams?.let { aP ->
            val clampedY = bounds.clampWindowY(snap.topY.toInt(), aSize.toInt())
            if (clampedY != aP.y) {
                windowMgr.updateLayoutA(
                    windowX = aP.x,
                    windowY = clampedY,
                    width = aP.width,
                    height = aP.height,
                    alpha = Constants.VISIBLE_ALPHA,
                    screenW = bounds.screenWidth.toFloat(),
                    screenH = bounds.screenHeight.toFloat()
                )
            }
        }
        animateWindowX(snap.windowX, animated = snap.animated)
    }

    /**
     * Animates Window A to target X position (edge snap).
     * Uses displayWindowX as the animated window coordinate.
     */
    private fun animateWindowX(targetX: Float, animated: Boolean) {
        viewModel.windowXAnimJob?.cancel()
        if (!animated) {
            viewModel.displayWindowX.floatValue = targetX
            val aParams = windowMgr.aParams ?: return
            val bounds = currentBounds()
            windowMgr.updateLayoutA(
                windowX = targetX.toInt(),
                windowY = aParams.y,
                width = aParams.width,
                height = aParams.height,
                alpha = Constants.VISIBLE_ALPHA,
                screenW = bounds.screenWidth.toFloat(),
                screenH = bounds.screenHeight.toFloat()
            )
            syncB()
            syncC()
            positionWindowD()
            return
        }
        viewModel.windowXAnimJob = windowMgr.animateWindowX(
            scope = serviceScope,
            from = viewModel.displayWindowX.floatValue,
            to = targetX
        ) anim@{ currentX ->
            viewModel.displayWindowX.floatValue = currentX
            val aParams = windowMgr.aParams ?: return@anim
            val bounds = currentBounds()
            windowMgr.updateLayoutA(
                windowX = currentX.toInt(),
                windowY = aParams.y,
                width = aParams.width,
                height = aParams.height,
                alpha = Constants.VISIBLE_ALPHA,
                screenW = bounds.screenWidth.toFloat(),
                screenH = bounds.screenHeight.toFloat()
            )
            val now = android.os.SystemClock.uptimeMillis()
            val isFinalFrame = kotlin.math.abs(currentX - targetX) < 0.5f
            if (isFinalFrame || now - lastAnimSyncMs >= 50L) {
                lastAnimSyncMs = now
                syncB()
                syncC()
                positionWindowD()
            }
        }
    }

    // ── Stealth notification update ──────────────────────────────────────

    /** Rebuilds and re-posts the foreground notification with stealth-aware content. */
    private fun updateNotification(isStealth: Boolean) {
        val notification = NotificationHelper.buildNotification(this, isStealth)
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm?.notify(Constants.NOTIFICATION_ID, notification)
    }

    // ── Card action handlers ────────────────────────────────────────────

    private fun closeAnswer() {
        AppLog.d("FWS", "closeAnswer called")
        setWindowDFocusable(false)
        viewModel.resetFollowUpState()
        viewModel.currentFetchJob?.cancel()
        viewModel.currentFetchJob = null
        val recordingActive = viewModel.isRecording.value || viewModel.isProcessingRecording.value
        viewModel.showAnswer.value = false
        viewModel.answerText.value = null
        viewModel.paginatedAnswers.value = emptyList()
        viewModel.paginatedCopyTexts.value = emptyList()
        viewModel.floatingStatus.value = FloatingStatus.Idle
        viewModel.statusMessage.value = null
        // 防呆：录制进行中或结果处理中，只隐藏窗口、保留数据与状态；
        // 录制中删窗 → 结束录制时照常显示；处理中删窗 → 任务完成时自动重新弹出
        if (recordingActive) {
            AppLog.d("FWS", "closeAnswer: recording active/processing, preserving data")
            viewModel.hasContent = false
            return
        }
        viewModel.recordingAnswers.value = emptyList()
        // 补齐录制/图片相关复位，避免关闭后状态残留（L1）
        viewModel.recordingCopyTexts.value = emptyList()
        viewModel.recordingCaptureCount.value = 0
        viewModel.recordingSkippedCount.value = 0
        viewModel.recordingFailedCount.value = 0
        viewModel.recordingProcessedCount.value = 0
        viewModel.isProcessingRecording.value = false
        // P0-5: 关闭答案 → 复位多图计数与结果窗口，避免残留值污染后续普通答案 header
        viewModel.imageCollectCount.value = 0
        viewModel.imageCaptureCount.value = 0
        viewModel.isImageResultActive.value = false
        viewModel.hasContent = false
    }

    private fun closeStatus() {
        viewModel.currentFetchJob?.cancel()
        viewModel.currentFetchJob = null
        viewModel.resetFollowUpState()
        val recordingActive = viewModel.isRecording.value || viewModel.isProcessingRecording.value
        // 防呆：录制进行中或结果处理中，不取消录制任务也不清空已收集答案，
        // 避免误触关闭导致全部答案丢失；录制中删窗 → 结束录制时照常显示
        if (recordingActive) {
            AppLog.d("FWS", "closeStatus: recording active/processing, preserving data")
            viewModel.showAnswer.value = false
            viewModel.answerText.value = null
            viewModel.paginatedAnswers.value = emptyList()
            viewModel.paginatedCopyTexts.value = emptyList()
            viewModel.floatingStatus.value = FloatingStatus.Idle
            viewModel.statusMessage.value = null
            viewModel.hasContent = false
            return
        }
        recorder.cancel()
        imageCollector.cancel()
        viewModel.isImageCollecting.value = false
        viewModel.isProcessingImages.value = false
        viewModel.isProcessingRecording.value = false
        viewModel.showAnswer.value = false
        viewModel.answerText.value = null
        viewModel.recordingAnswers.value = emptyList()
        viewModel.paginatedAnswers.value = emptyList()
        viewModel.paginatedCopyTexts.value = emptyList()
        viewModel.floatingStatus.value = FloatingStatus.Idle
        viewModel.statusMessage.value = null
        // 补齐录制计数复位，避免关闭后残留（L1）
        viewModel.recordingCopyTexts.value = emptyList()
        viewModel.recordingCaptureCount.value = 0
        viewModel.recordingSkippedCount.value = 0
        viewModel.recordingFailedCount.value = 0
        viewModel.recordingProcessedCount.value = 0
        // P0-5: 关闭状态 → 复位多图计数与结果窗口，避免残留值污染后续普通答案 header
        viewModel.imageCollectCount.value = 0
        viewModel.imageCaptureCount.value = 0
        viewModel.isImageResultActive.value = false
    }

    // ── Cleanup ─────────────────────────────────────────────────────────

    override fun onDestroy() {
        destroyed = true
        isRunning = false
        isScreenCaptureAuthorized = false
        // M2: 清理链整体包裹——任何一步异常都不允许中断后续清理
        try {
            dismissHideJob?.cancel()
            dismissHideJob = null
            recorder.cancel()
            imageCollector.cancel()
            viewModel.isRecording.value = false
            viewModel.isProcessingRecording.value = false
            viewModel.resetFollowUpState()
            viewModel.currentFetchJob?.cancel()
            viewModel.currentFetchJob = null
            serviceScope.cancel()
            try { unregisterReceiver(answerReceiver) } catch (_: IllegalArgumentException) {}

            // Remove all windows (A/B/C/D/E)
            if (::windowMgr.isInitialized) {
                windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, false)
                windowMgr.detachE()
                windowMgr.detachD()
                windowMgr.detachC()
                windowMgr.detachB()
                windowMgr.detachA()
            }

            // Dispose composition for each
            overlayHost.disposeView(windowEView)
            overlayHost.disposeView(windowDView)
            overlayHost.disposeView(windowCView)
            overlayHost.disposeView(windowBView)
            overlayHost.disposeView(windowAView)

            windowEView = null
            windowDView = null
            windowCView = null
            windowBView = null
            windowAView = null

            screenCaptureManager?.releaseAll()
            shizukuCaptureBackend?.releaseAll()
        } catch (e: Exception) {
            AppLog.e("FWS", "onDestroy cleanup failed", e)
        } finally {
            // 无论清理是否成功，生命周期、ViewModelStore 与超类都必须释放
            overlayHost.onDestroy()
            super.onDestroy()
        }
    }

    /**
     * M14 + FloatingX 安全区比例恢复：
     * 横竖屏旋转或折叠屏展开/折起时，利用 [OverlayBoundsResolver.remapProportionalPosition]
     * 在安全区（避开刘海/状态栏/导航栏）内按比例恢复悬浮球位置，并重排全部伴生窗口。
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (destroyed || !::windowMgr.isInitialized) return
        val newBounds = currentBounds()
        val oldBounds = lastScreenBounds
        if (oldBounds == null ||
            (oldBounds.screenWidth == newBounds.screenWidth &&
                oldBounds.screenHeight == newBounds.screenHeight &&
                oldBounds.safeLeft == newBounds.safeLeft &&
                oldBounds.safeTop == newBounds.safeTop &&
                oldBounds.safeRight == newBounds.safeRight &&
                oldBounds.safeBottom == newBounds.safeBottom)
        ) {
            lastScreenBounds = newBounds
            return
        }

        val aSize = getAWindowSize().toFloat()
        val (newOffsetX, newOffsetY) = OverlayBoundsResolver.remapProportionalPosition(
            oldCenterX = viewModel.floatOffsetX.floatValue,
            oldTopY = viewModel.floatOffsetY.floatValue,
            oldBounds = oldBounds,
            newBounds = newBounds,
            windowSize = aSize
        )
        viewModel.floatOffsetX.floatValue = newOffsetX
        viewModel.floatOffsetY.floatValue = newOffsetY
        lastScreenBounds = newBounds

        // P1-4：屏幕尺寸/安全区变化后旧裁剪坐标全部失效，下一次采集必须重新框选。
        if (viewModel.savedCropRect != null || viewModel.savedCropRectEach != null) {
            viewModel.savedCropRect = null
            viewModel.savedCropRectEach = null
            AppLog.d("FWS", "cleared stale crop rects after configuration change")
        }

        AppLog.d(
            "FWS",
            "onConfigurationChanged: ${oldBounds.screenWidth}x${oldBounds.screenHeight} -> " +
                "${newBounds.screenWidth}x${newBounds.screenHeight}, offset=$newOffsetX,$newOffsetY"
        )
        updateWindowAPosition()
        windowMgr.setAllAlpha(if (settings.stealthMode.value) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
