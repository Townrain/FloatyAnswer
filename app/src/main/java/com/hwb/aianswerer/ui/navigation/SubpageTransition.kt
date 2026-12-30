package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 二级页「层级推入 · Parallax Push」的均衡参数。
 *
 * 进度 p 从 0（一级页停靠）到 1（详情页停靠）：
 * - 详情页位移 (1 - p) * W，过渡态左缘带圆角与投影；接近停靠（p ≥ 0.85）时平滑收拢至 0，
 *   停靠态（p ≥ 0.999）与空闲态（p ≤ 0.001）关闭裁切与阴影，避免永久圆角露底与静息 GPU 阴影开销；
 * - 一级页左移 0.30 * W、缩到 0.93、盖 0.32 黑色遮罩，底层以主题底色兜底避免缩放露出窗口背景条。
 * 入场曲线 [OpenEasing] 为平滑快出减速曲线（控制点 y2 = 1.02 仅产生约 0.03% 极微末段回正，无肉眼可见回弹）；
 * 退场与取消回弹采用 iOS 风格 ease-out（[CloseEasing]）。
 */
internal object SubpageMotion {
    const val OPEN_DURATION_MILLIS = 420
    const val MIN_OPEN_DURATION_MILLIS = 96
    const val CLOSE_DURATION_MILLIS = 328
    const val MIN_CLOSE_DURATION_MILLIS = 96
    const val SNAP_BACK_DURATION_MILLIS = 231
    const val MIN_SNAP_BACK_DURATION_MILLIS = 48

    const val PARENT_PARALLAX = 0.30f
    const val PARENT_SCALE_DELTA = 0.07f
    const val SCRIM_ALPHA = 0.32f
    const val CORNER_RADIUS_DP = 26
    const val EDGE_EPSILON = 0.001f
    const val ENTER_TAPER_END = 0.15f
    const val DOCK_TAPER_START = 0.85f
    val DETAIL_SHADOW_ELEVATION = 22.dp

    val OpenEasing = CubicBezierEasing(0.45f, 0.05f, 0.2f, 1.02f)
    val CloseEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** 预分配 0..26dp 左缘圆角表，供绘制阶段随进度平滑收拢圆角，零重组与零逐帧分配。 */
    private val detailCornerShapes: Array<Shape> = Array(CORNER_RADIUS_DP + 1) { radiusDp ->
        if (radiusDp == 0) {
            RectangleShape
        } else {
            RoundedCornerShape(topStart = radiusDp.dp, bottomStart = radiusDp.dp)
        }
    }

    fun detailCornerShape(radiusDp: Int): Shape =
        detailCornerShapes[radiusDp.coerceIn(0, CORNER_RADIUS_DP)]

    fun openDurationMillis(startProgress: Float): Int {
        val remaining = (1f - startProgress).coerceIn(0f, 1f)
        return (OPEN_DURATION_MILLIS * remaining).roundToInt()
            .coerceAtLeast(MIN_OPEN_DURATION_MILLIS)
    }

    fun closeDurationMillis(startProgress: Float): Int {
        val remaining = startProgress.coerceIn(0f, 1f)
        return (CLOSE_DURATION_MILLIS * remaining).roundToInt()
            .coerceAtLeast(MIN_CLOSE_DURATION_MILLIS)
    }

    fun snapBackDurationMillis(startProgress: Float): Int {
        val remaining = (1f - startProgress).coerceIn(0f, 1f)
        return (SNAP_BACK_DURATION_MILLIS * remaining).roundToInt()
            .coerceAtLeast(MIN_SNAP_BACK_DURATION_MILLIS)
    }
}

/** 根据转场进度计算详情页左缘圆角半径（dp）；空闲态与停靠态返回 0（关闭裁切）。 */
internal fun detailCornerRadiusDp(progress: Float): Int {
    val q = progress.coerceIn(0f, 1f)
    if (q <= SubpageMotion.EDGE_EPSILON || q >= 1f - SubpageMotion.EDGE_EPSILON) return 0
    val dockTaper = ((1f - q) / (1f - SubpageMotion.DOCK_TAPER_START)).coerceIn(0f, 1f)
    return (SubpageMotion.CORNER_RADIUS_DP * dockTaper)
        .roundToInt()
        .coerceIn(0, SubpageMotion.CORNER_RADIUS_DP)
}

/** 根据转场进度计算详情页左缘投影强度系数（0..1）；空闲态与停靠态返回 0。 */
internal fun detailShadowFraction(progress: Float): Float {
    val q = progress.coerceIn(0f, 1f)
    if (q <= SubpageMotion.EDGE_EPSILON || q >= 1f - SubpageMotion.EDGE_EPSILON) return 0f
    val enterTaper = (q / SubpageMotion.ENTER_TAPER_END).coerceIn(0f, 1f)
    val dockTaper = ((1f - q) / (1f - SubpageMotion.DOCK_TAPER_START)).coerceIn(0f, 1f)
    return minOf(enterTaper, dockTaper)
}

/**
 * 二级页转场状态：单个 0..1 进度既可由 [Animatable] 动画驱动，也可由系统预测性返回手势直接驱动。
 *
 * 通过 [Animatable] 内置的 `MutatorMutex` 自动取消前序动画，并维护逻辑目标态 [targetOpen]：
 * - 当 [targetOpen] 为 false（二级页已关闭或正在退场）时，延迟到达的手势进度或 [snapBack]
 *   均会被忽略，彻底避免将退场中的子页拉回 1f 引发“僵尸子页”死锁；
 * - 允许在 [animateOpen] 或 [snapBack] 进行中由 [beginPredictiveBack] 随时接管手势，
 *   捕获接管瞬间的进度按 `startProgress * (1f - clampedSystemProgress)` 平滑映射。
 * 逐帧读取只发生在绘制阶段，避免每帧重组。
 */
@Stable
internal class SubpageTransitionState {
    private val animatable = Animatable(0f)

    /** 逻辑目标开关状态（由 [SubpageTransitionHost] 同步），用于守卫异步手势与回弹竞态。 */
    var targetOpen: Boolean = false
        private set

    /** 当前进度是否由系统预测性返回手势驱动。 */
    var isPredictiveBackActive: Boolean = false
        private set

    /** 接管预测性返回手势瞬间记录的起始进度，用于映射 `startProgress * (1f - clampedSystemProgress)`。 */
    private var predictiveBackStartProgress: Float = 1f

    /** 单调递增的手势会话编号，防止旧取消回弹覆盖新一轮预测性返回手势。 */
    private var predictiveBackSession: Int = 0

    val progress: Float
        get() = animatable.value

    /** 与宿主 [SubpageTransitionHost] 同步逻辑目标态；关闭时立即清除手势激活标记。 */
    fun syncTargetOpen(open: Boolean) {
        targetOpen = open
        if (!open) {
            isPredictiveBackActive = false
        }
    }

    suspend fun animateOpen() {
        targetOpen = true
        isPredictiveBackActive = false
        val start = progress.coerceIn(0f, 1f)
        if (start >= 1f) {
            animatable.snapTo(1f)
            return
        }
        val duration = SubpageMotion.openDurationMillis(start)
        animatable.animateTo(
            targetValue = 1f,
            animationSpec = tween(duration, easing = SubpageMotion.OpenEasing)
        )
    }

    suspend fun animateClose() {
        targetOpen = false
        isPredictiveBackActive = false
        val start = progress.coerceIn(0f, 1f)
        if (start <= 0f) {
            animatable.snapTo(0f)
            return
        }
        // 从系统返回手势进度或被打断的入场动画接管时，剩余距离越短收尾越快
        val duration = SubpageMotion.closeDurationMillis(start)
        animatable.animateTo(
            targetValue = 0f,
            animationSpec = tween(duration, easing = SubpageMotion.CloseEasing)
        )
    }

    /**
     * 系统预测性返回手势取消后，从当前进度回弹到停靠态（1f）。
     * 若逻辑态已关闭（[targetOpen] 为 false），直接返回，绝不拉回 1f 或打断 [animateClose]。
     */
    suspend fun snapBack() {
        isPredictiveBackActive = false
        if (!targetOpen) return
        animateSnapBack()
    }

    /**
     * 仅当仍处于打开态、未开启新手势且会话号匹配时执行回弹，
     * 供异步派发的 `onCancel` 回调使用，防止旧取消任务覆盖新开始的预测性返回。
     */
    suspend fun snapBackFromCancel(session: Int) {
        if (!targetOpen || isPredictiveBackActive || session != predictiveBackSession) return
        animateSnapBack()
    }

    private suspend fun animateSnapBack() {
        val start = progress.coerceIn(0f, 1f)
        if (start >= 1f) {
            animatable.snapTo(1f)
            return
        }
        val duration = SubpageMotion.snapBackDurationMillis(start)
        animatable.animateTo(
            targetValue = 1f,
            animationSpec = tween(duration, easing = SubpageMotion.CloseEasing)
        )
    }

    /**
     * 系统预测性返回手势开始：只要逻辑上处于打开态且当前未处于预测性返回手势中即可接管
     * （支持打断进行中的 [animateOpen] 或 [snapBack]），捕获当前进度作为映射起点。
     */
    fun beginPredictiveBack(): Boolean {
        if (!targetOpen || isPredictiveBackActive) return false
        predictiveBackStartProgress = progress.coerceIn(0f, 1f)
        isPredictiveBackActive = true
        predictiveBackSession++
        return true
    }

    /**
     * 在 [beginPredictiveBack] 成功后立即调用，通过 [Animatable.snapTo] 取消可能仍在运行的
     * [animateOpen] / [snapBack] 动画并锁定在起始进度。
     */
    suspend fun holdPredictiveBack() {
        if (!isPredictiveBackActive || !targetOpen) return
        animatable.snapTo(predictiveBackStartProgress)
    }

    /**
     * 系统返回手势进度 0..1（0 = 刚开始，1 = 已达触发位置）按接管起点映射为转场进度。
     * 忽略 NaN / Infinity 等异常系统回调值。
     */
    suspend fun dragPredictiveBack(systemProgress: Float) {
        if (!isPredictiveBackActive || !targetOpen || !systemProgress.isFinite()) return
        val clamped = systemProgress.coerceIn(0f, 1f)
        val mapped = (predictiveBackStartProgress * (1f - clamped)).coerceIn(0f, 1f)
        animatable.snapTo(mapped)
    }

    /**
     * 同步结束当前预测性返回手势（不启动动画），返回本次手势会话号供 [snapBackFromCancel] 校验。
     * 适用于 `onCancel` / `onInvoke` / `onDispose`，即使外部协程作用域已取消也能保证状态复位。
     */
    fun cancelPredictiveBack(): Int {
        isPredictiveBackActive = false
        return predictiveBackSession
    }
}

/**
 * 承载一级页与二级页的转场容器。
 *
 * [open] 为 true 时详情页推入；变为 false 后详情页继续由 [detail] 渲染，直到进度回到 0 才卸载。
 * [parent] 始终保留在底层，随进度左移、缩小并压暗；过渡期间在底层绘制 [backingColor] 防止露出
 * 未同步日夜主题的系统 `windowBackground` 边条。
 */
@Composable
internal fun SubpageTransitionHost(
    state: SubpageTransitionState,
    open: Boolean,
    backingColor: Color,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    parent: @Composable () -> Unit
) {
    // 组合提交即同步逻辑目标态，确保异步取消回调立即可见最新开关状态
    SideEffect {
        state.syncTargetOpen(open)
    }
    LaunchedEffect(state, open) {
        state.syncTargetOpen(open)
        if (open) state.animateOpen() else state.animateClose()
    }

    val hasProgress by remember(state) { derivedStateOf { state.progress > 0f } }
    val density = LocalDensity.current
    val shadowPx = with(density) { SubpageMotion.DETAIL_SHADOW_ELEVATION.toPx() }
    val blockClosingDetailInput = !open && hasProgress

    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                val p = state.progress
                val q = p.coerceIn(0f, 1f)
                // 过渡期间补齐主题底色，避免 parent 居中缩放露出未同步的 windowBackground 亮/暗边条
                if (q > SubpageMotion.EDGE_EPSILON && p < 1f) {
                    drawRect(backingColor)
                }
            }
    ) {
        // 一级页：过渡期间左移视差 + 轻微缩小；右缘全程被详情页遮盖，无需额外圆角裁切
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val q = state.progress.coerceIn(0f, 1f)
                    if (q <= SubpageMotion.EDGE_EPSILON) {
                        translationX = 0f
                        scaleX = 1f
                        scaleY = 1f
                    } else {
                        translationX = -SubpageMotion.PARENT_PARALLAX * size.width * q
                        val scale = 1f - SubpageMotion.PARENT_SCALE_DELTA * q
                        scaleX = scale
                        scaleY = scale
                    }
                }
        ) {
            parent()
        }

        if (open || hasProgress) {
            // 压暗遮罩 + 触摸屏障：空闲态不挂载；开启或过渡期间阻止点击二级页顶栏空白区或左侧露底区域点穿到底层标签页
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = state.progress
                        val q = p.coerceIn(0f, 1f)
                        if (q > SubpageMotion.EDGE_EPSILON && p < 1f) {
                            drawRect(Color.Black.copy(alpha = SubpageMotion.SCRIM_ALPHA * q))
                        }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                event.changes.forEach { change ->
                                    if (!change.isConsumed) change.consume()
                                }
                            }
                        }
                    }
            )

            // 详情页：从右侧推入，过渡期间带渐收圆角与投影；停靠与空闲态关闭裁切与阴影。
            // 退场 328ms 期间在 Initial 阶段吞掉触摸，防止误触正在关闭的详情页按钮。
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = state.progress
                        val radiusDp = detailCornerRadiusDp(p)
                        val shadowFraction = detailShadowFraction(p)
                        translationX = (1f - p) * size.width
                        clip = radiusDp > 0
                        shape = SubpageMotion.detailCornerShape(radiusDp)
                        shadowElevation = shadowPx * shadowFraction
                    }
                    .then(
                        if (blockClosingDetailInput) {
                            Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                detail()
            }
        }
    }
}
