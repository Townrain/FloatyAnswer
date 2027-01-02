package com.hwb.aianswerer.ui.theme

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.PixelCopy
import android.view.Window
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** 圆形波纹主题切换动画时长（ms） */
internal const val THEME_REVEAL_DURATION_MS = 440

/** 圆形波纹揭幕曲线：指尖起势利落，快速掠过顶排卡片后舒缓收尾 */
internal val ThemeRevealEasing = CubicBezierEasing(0.18f, 0f, 0.12f, 1f)

private const val PIXEL_COPY_TIMEOUT_MS = 180L
private const val REVEAL_FEATHER_DP = 10f
private const val REVEAL_RING_WIDTH_DP = 1.5f
private const val REVEAL_RING_HALO_DP = 8f
private const val REVEAL_MAX_RING_ALPHA = 0.22f

/** 将波纹起点规整到容器边界内；未提供起点时默认从屏幕中心扩散 */
internal fun resolveRevealOrigin(origin: Offset?, width: Float, height: Float): Offset {
    if (width <= 0f || height <= 0f) return Offset.Zero
    if (origin == null || !origin.x.isFinite() || !origin.y.isFinite()) {
        return Offset(width * 0.5f, height * 0.5f)
    }
    return Offset(
        x = origin.x.coerceIn(0f, width),
        y = origin.y.coerceIn(0f, height)
    )
}

/** 计算波纹从 (originX, originY) 完全覆盖整块 [width] × [height] 区域所需的最小半径（到最远顶角的距离） */
internal fun circularRevealMaxRadius(
    originX: Float,
    originY: Float,
    width: Float,
    height: Float
): Float {
    if (width <= 0f || height <= 0f) return 0f
    val cx = originX.coerceIn(0f, width)
    val cy = originY.coerceIn(0f, height)
    val dx = maxOf(cx, width - cx)
    val dy = maxOf(cy, height - cy)
    return hypot(dx, dy)
}

/** 根据进度计算当前波纹外半径；progress=1 时外半径达到 maxRadius + featherPx，保证羽化边完全滑出四角 */
internal fun circularRevealRadius(
    progress: Float,
    maxRadius: Float,
    featherPx: Float
): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0f || maxRadius <= 0f) return 0f
    return (maxRadius + featherPx.coerceAtLeast(0f)) * p
}

/** 波纹前沿微光环透明度：起点与终点严格为 0，仅在中段柔和显现，让浅色互切同样清晰灵动 */
internal fun circularRevealRingAlpha(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0f || p >= 1f) return 0f
    val bell = sin(PI * p).toFloat().coerceAtLeast(0f)
    return REVEAL_MAX_RING_ALPHA * bell * (1f - 0.35f * p)
}

/**
 * 圆形波纹主题切换控制器：
 * - 切换前捕获当前窗口帧快照，随后令底层主题一步落位（通过 [snapToken] 告知 [ThemeManager]），
 *   并在顶层绘制圆形镂空扩展波纹揭露新主题。
 * - 支持连点打断：新一轮点击直接对当前半程画面再截帧并从新触点发射波纹，全程无跳闪。
 * - 系统关闭动画或截帧失败时自动降级，绝不阻断主题切换。
 */
@Stable
class ThemeRevealController internal constructor(
    private val scope: CoroutineScope,
    private val captureSnapshot: suspend () -> ImageBitmap?,
    private val animationsEnabled: () -> Boolean = { true },
    private val awaitFrameBeforeReveal: suspend () -> Unit = { withFrameNanos { } }
) {
    /** 每次由空间揭幕接管主题切换时递增，通知宿主 [ThemeManager.getCurrentTheme] 跳过 520ms 原地渐变 */
    var snapToken by mutableIntStateOf(0)
        private set

    var snapshot by mutableStateOf<ImageBitmap?>(null)
        private set

    var origin by mutableStateOf<Offset?>(null)
        private set

    var ringColor by mutableStateOf(Color.Transparent)
        private set

    val progress = Animatable(1f)

    internal var rootBoundsInWindow: Rect? = null
    internal var rootTopLeftInRoot: Offset = Offset.Zero

    private var requestSeq = 0
    private var activeJob: Job? = null

    /**
     * 触发圆形波纹主题切换。
     * @param originInRoot 点击触点（或控件中心）在根坐标系中的位置；传 null 则从屏幕中心扩散
     * @param accentColor 目标主题主色，用于波纹前沿一圈极淡光学微晕
     * @param applyThemeChange 真正写入新主题状态（及提示语）的回调，在旧画面快照就绪后同步执行
     */
    fun switchWithReveal(
        originInRoot: Offset?,
        accentColor: Color,
        applyThemeChange: () -> Unit
    ) {
        val seq = ++requestSeq
        activeJob?.cancel()
        activeJob = null

        if (!animationsEnabled()) {
            snapshot = null
            snapToken++
            applyThemeChange()
            return
        }

        activeJob = scope.launch {
            val captured = runCatching { captureSnapshot() }.getOrNull()
            if (seq != requestSeq) return@launch

            if (captured == null) {
                // 截帧失败（如窗口尚未附着或系统限制）：回退到 ThemeManager 原有 520ms 柔和调色板渐变
                snapshot = null
                applyThemeChange()
                return@launch
            }

            try {
                origin = originInRoot?.let { it - rootTopLeftInRoot }
                ringColor = accentColor
                snapshot = captured
                progress.snapTo(0f)
                snapToken++
                applyThemeChange()

                // 等新主题完成首帧组合与提交，再从 0 开始平滑推进波纹，避免首帧被重排耗时吃掉导致跳帧
                awaitFrameBeforeReveal()
                if (seq != requestSeq) return@launch

                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = THEME_REVEAL_DURATION_MS,
                        easing = ThemeRevealEasing
                    )
                )
            } finally {
                if (seq == requestSeq) {
                    snapshot = null
                    activeJob = null
                }
            }
        }
    }

    /** 屏幕尺寸变化或宿主卸载时立即清理覆盖层，避免拉伸旧尺寸快照 */
    fun cancelReveal() {
        requestSeq++
        activeJob?.cancel()
        activeJob = null
        snapshot = null
    }
}

val LocalThemeRevealController = compositionLocalOf<ThemeRevealController?> { null }

/** 创建绑定到当前 [Window] 的主题切换波纹控制器 */
@Composable
fun rememberThemeRevealController(window: Window?): ThemeRevealController {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val animationsEnabled = remember(context) {
        {
            runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                ) > 0f
            }.getOrDefault(true)
        }
    }
    return remember(scope, window, animationsEnabled) {
        var holder: ThemeRevealController? = null
        val controller = ThemeRevealController(
            scope = scope,
            captureSnapshot = {
                val win = window ?: return@ThemeRevealController null
                captureWindowRegion(win, holder?.rootBoundsInWindow)
            },
            animationsEnabled = animationsEnabled
        )
        holder = controller
        controller
    }
}

/**
 * 顶层主题揭幕承载容器：
 * - 空闲时仅透传 [content]，零额外离屏层开销
 * - 切换动画进行中在 `zIndex(1000f)` 叠绘旧画面快照并按圆形波纹逐帧镂空揭开新主题
 */
@Composable
fun ThemeRevealSurface(
    controller: ThemeRevealController,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var rootSize by remember { mutableStateOf(IntSize.Zero) }

    DisposableEffect(controller) {
        onDispose { controller.cancelReveal() }
    }

    val snap = controller.snapshot
    LaunchedEffect(snap, rootSize) {
        if (snap != null && rootSize.width > 0 && rootSize.height > 0 &&
            (abs(snap.width - rootSize.width) > 2 || abs(snap.height - rootSize.height) > 2)
        ) {
            controller.cancelReveal()
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                rootSize = coords.size
                controller.rootTopLeftInRoot = coords.positionInRoot()
                controller.rootBoundsInWindow = coords.boundsInWindow()
            }
    ) {
        content()
        if (snap != null) {
            ThemeCircularRevealOverlay(
                snapshot = snap,
                origin = controller.origin,
                progress = { controller.progress.value },
                ringColor = controller.ringColor,
                modifier = Modifier.fillMaxSize().zIndex(1000f)
            )
        }
    }
}

@Composable
private fun ThemeCircularRevealOverlay(
    snapshot: ImageBitmap,
    origin: Offset?,
    progress: () -> Float,
    ringColor: Color,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val featherPx = with(density) { REVEAL_FEATHER_DP.dp.toPx() }
    val ringWidthPx = with(density) { REVEAL_RING_WIDTH_DP.dp.toPx() }
    val ringHaloPx = with(density) { REVEAL_RING_HALO_DP.dp.toPx() }

    Canvas(
        modifier = modifier.graphicsLayer {
            // 隔离 DstOut 混合模式在旧画面覆盖层内，仅镂空快照，绝不穿透底层内容
            compositingStrategy = CompositingStrategy.Offscreen
        }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        if (abs(snapshot.width - w) > 2f || abs(snapshot.height - h) > 2f) return@Canvas

        val p = progress().coerceIn(0f, 1f)
        val center = resolveRevealOrigin(origin, w, h)
        val maxR = circularRevealMaxRadius(center.x, center.y, w, h)
        val currentR = circularRevealRadius(progress = p, maxRadius = maxR, featherPx = featherPx)

        drawImage(
            image = snapshot,
            dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))
        )

        if (currentR > 0.5f) {
            val innerStop = ((currentR - featherPx) / currentR).coerceIn(0f, 0.999f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.Black,
                    innerStop to Color.Black,
                    1f to Color.Transparent,
                    center = center,
                    radius = currentR
                ),
                radius = currentR,
                center = center,
                blendMode = BlendMode.DstOut
            )

            val sheenAlpha = circularRevealRingAlpha(p)
            if (sheenAlpha > 0.002f && ringColor.alpha > 0.01f) {
                val edgeR = (currentR - featherPx * 0.45f).coerceAtLeast(1f)
                drawCircle(
                    color = ringColor.copy(alpha = sheenAlpha * 0.45f),
                    radius = edgeR,
                    center = center,
                    style = Stroke(width = ringHaloPx)
                )
                drawCircle(
                    color = ringColor.copy(alpha = sheenAlpha),
                    radius = edgeR,
                    center = center,
                    style = Stroke(width = ringWidthPx)
                )
            }
        }
    }
}

/**
 * 无侵入追踪点击落点与控件中心在根坐标系中的位置：
 * - 通过 [PointerEventPass.Initial] 只读采样，绝不消费触摸事件，不影响滚动、点击和开关手势
 * - 若由无障碍 / 键盘触发（无触摸落点），自动回落到控件几何中心或右侧开关位置
 */
internal class RevealTapOriginTracker {
    var coords: LayoutCoordinates? = null
    var lastPressInRoot: Offset? = null

    fun resolveOrigin(defaultTrailing: Boolean = false): Offset? {
        val press = lastPressInRoot
        lastPressInRoot = null
        if (press != null) return press
        val c = coords?.takeIf { it.isAttached } ?: return null
        val bounds = c.boundsInRoot()
        return if (defaultTrailing) {
            Offset(
                x = bounds.right - (bounds.height * 0.5f).coerceAtMost(bounds.width * 0.5f),
                y = bounds.center.y
            )
        } else {
            bounds.center
        }
    }
}

internal fun Modifier.trackRevealTapOrigin(tracker: RevealTapOriginTracker): Modifier =
    this
        .onGloballyPositioned { coordinates ->
            tracker.coords = coordinates
        }
        .pointerInput(tracker) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                tracker.coords?.takeIf { it.isAttached }?.let { c ->
                    tracker.lastPressInRoot = c.localToRoot(down.position)
                }
                val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                if (up != null) {
                    tracker.coords?.takeIf { it.isAttached }?.let { c ->
                        tracker.lastPressInRoot = c.localToRoot(up.position)
                    }
                } else {
                    tracker.lastPressInRoot = null
                }
            }
        }

private suspend fun captureWindowRegion(
    window: Window,
    boundsInWindow: Rect?
): ImageBitmap? {
    val decor = window.decorView
    if (!decor.isAttachedToWindow || decor.width <= 0 || decor.height <= 0) return null

    val srcRect = if (boundsInWindow != null && boundsInWindow.width > 0f && boundsInWindow.height > 0f) {
        val left = boundsInWindow.left.roundToInt().coerceIn(0, decor.width - 1)
        val top = boundsInWindow.top.roundToInt().coerceIn(0, decor.height - 1)
        val right = boundsInWindow.right.roundToInt().coerceIn(left + 1, decor.width)
        val bottom = boundsInWindow.bottom.roundToInt().coerceIn(top + 1, decor.height)
        android.graphics.Rect(left, top, right, bottom)
    } else {
        android.graphics.Rect(0, 0, decor.width, decor.height)
    }
    val w = srcRect.width()
    val h = srcRect.height()
    if (w <= 0 || h <= 0) return null

    val bitmap = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
        ?: return null

    val result = withTimeoutOrNull(PIXEL_COPY_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            try {
                PixelCopy.request(
                    window,
                    srcRect,
                    bitmap,
                    { copyResult ->
                        if (cont.isActive) cont.resume(copyResult)
                    },
                    Handler(Looper.getMainLooper())
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(PixelCopy.ERROR_UNKNOWN)
            }
        }
    }

    return when (result) {
        PixelCopy.SUCCESS -> bitmap.asImageBitmap()
        // 超时时 native 管线可能仍在写入 bitmap，不能提前 recycle，交由 GC 安全回收
        null -> null
        else -> {
            bitmap.recycle()
            null
        }
    }
}
