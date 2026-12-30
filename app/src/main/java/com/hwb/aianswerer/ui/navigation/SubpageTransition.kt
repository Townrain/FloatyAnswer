package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 二级页「层级推入 · Parallax Push」的均衡参数。
 *
 * 进度 p 从 0（一级页停靠）到 1（详情页停靠）：
 * - 详情页位移 (1 - p) * W，左缘带圆角与投影；
 * - 一级页左移 0.30 * W、缩到 0.93、盖 0.32 黑色遮罩、右缘收出 26dp 圆角。
 * 入场末端带约 2% 的轻微过冲（贝塞尔 y 上限 1.02），退场为 iOS 风格 ease-out。
 */
internal object SubpageMotion {
    const val OPEN_DURATION_MILLIS = 420
    const val CLOSE_DURATION_MILLIS = 328
    const val MIN_CLOSE_DURATION_MILLIS = 96
    const val SNAP_BACK_DURATION_MILLIS = 231

    const val PARENT_PARALLAX = 0.30f
    const val PARENT_SCALE_DELTA = 0.07f
    const val SCRIM_ALPHA = 0.32f
    val CORNER_RADIUS = 26.dp
    val DETAIL_SHADOW_ELEVATION = 22.dp

    /**
     * 左缘返回手势的最大起始范围。若设备开启了全面屏手势返回，系统手势区
     * （WindowInsets.systemGestures 的左侧值）以内的触摸交给系统返回处理，
     * 只有从系统手势区外侧到该范围内的左缘起步才由 App 跟手拖拽，避免互相抢手势。
     */
    val EDGE_DRAG_WIDTH = 48.dp

    /** 松手时进度低于该值则关闭，否则回弹。 */
    const val DRAG_CLOSE_PROGRESS = 0.62f

    /** 松手右滑速度超过该值（屏宽/秒）则关闭。 */
    const val DRAG_CLOSE_VELOCITY_WIDTHS_PER_SEC = 1.41f

    val OpenEasing = CubicBezierEasing(0.45f, 0.05f, 0.2f, 1.02f)
    val CloseEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
}

/**
 * 二级页转场状态：单个 0..1 进度既可由动画驱动，也可由左缘右拖手势直接驱动。
 *
 * 动画与手势通过 [generation] 协调：任何新动画或新手势都会让旧动画的写入失效，
 * 因此外部关闭动画可以随时从当前拖拽位置无缝接管。逐帧读取只发生在绘制阶段。
 */
@Stable
internal class SubpageTransitionState {
    private var progressState by mutableFloatStateOf(0f)
    private var generation = 0

    /** 当前进度是否由系统预测性返回手势驱动（此时不启动任何动画，由手势逐帧改写）。 */
    private var predictiveBackActive = false

    val progress: Float
        get() = progressState

    var isDragging by mutableStateOf(false)
        private set

    suspend fun animateOpen() {
        isDragging = false
        predictiveBackActive = false
        val start = progress
        val token = ++generation
        if (start >= 1f) {
            progressState = 1f
            return
        }
        animateWithToken(start, 1f, SubpageMotion.OPEN_DURATION_MILLIS, SubpageMotion.OpenEasing, token)
    }

    suspend fun animateClose() {
        isDragging = false
        predictiveBackActive = false
        val start = progress
        val token = ++generation
        if (start <= 0f) {
            progressState = 0f
            return
        }
        // 从系统返回手势进度或被打断的入场动画接管时，剩余距离越短收尾越快
        val duration = (SubpageMotion.CLOSE_DURATION_MILLIS * start).roundToInt()
            .coerceAtLeast(SubpageMotion.MIN_CLOSE_DURATION_MILLIS)
        animateWithToken(start, 0f, duration, SubpageMotion.CloseEasing, token)
    }

    /** 松手未达关闭阈值时，从当前进度回弹到停靠态。 */
    suspend fun snapBack() {
        predictiveBackActive = false
        val start = progress
        if (start >= 1f) return
        val token = ++generation
        animateWithToken(start, 1f, SubpageMotion.SNAP_BACK_DURATION_MILLIS, SubpageMotion.CloseEasing, token)
    }

    private suspend fun animateWithToken(
        start: Float,
        target: Float,
        durationMillis: Int,
        easing: Easing,
        token: Int
    ) {
        animate(
            initialValue = start,
            targetValue = target,
            animationSpec = tween(durationMillis, easing = easing)
        ) { value, _ ->
            if (token == generation) progressState = value
        }
    }

    /** 仅在详情页已停靠时允许开始左缘返回拖拽。 */
    fun beginDrag(): Boolean {
        if (isDragging || predictiveBackActive || progress < 0.999f) return false
        generation++
        isDragging = true
        return true
    }

    /**
     * 系统预测性返回手势开始：仅在详情页已停靠、且当前没有拖拽或预测返回在驱动时接管，
     * 取消进行中的动画后由后续 [dragPredictiveBack] 逐帧改写转场进度。
     */
    fun beginPredictiveBack(): Boolean {
        if (isDragging || predictiveBackActive || progress < 0.999f) return false
        generation++
        predictiveBackActive = true
        return true
    }

    /** 系统返回手势进度 0..1（0 = 刚开始，1 = 已达触发位置）映射为转场进度 1..0。 */
    fun dragPredictiveBack(systemProgress: Float) {
        if (!predictiveBackActive) return
        progressState = (1f - systemProgress).coerceIn(0f, 1f)
    }

    fun dragTo(value: Float) {
        if (!isDragging) return
        progressState = value.coerceIn(0f, 1f)
    }

    fun dragBy(delta: Float) {
        if (!isDragging) return
        dragTo(progress + delta)
    }

    fun endDrag() {
        isDragging = false
    }
}

/**
 * 承载一级页与二级页的转场容器。
 *
 * [open] 为 true 时详情页推入；变为 false 后详情页继续由 [detail] 渲染，直到进度回到 0 才卸载。
 * [parent] 始终保留在底层，随进度左移、缩小并压暗。
 */
@Composable
internal fun SubpageTransitionHost(
    state: SubpageTransitionState,
    open: Boolean,
    onClose: () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    parent: @Composable () -> Unit
) {
    LaunchedEffect(state, open) {
        if (open) state.animateOpen() else state.animateClose()
    }

    val hasProgress by remember(state) { derivedStateOf { state.progress > 0f } }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val shadowPx = with(density) { SubpageMotion.DETAIL_SHADOW_ELEVATION.toPx() }
    // 三键导航下通常为 0；全面屏手势导航下为系统返回手势占用的左侧宽度。
    val systemGestureLeftPx = WindowInsets.systemGestures.getLeft(density, layoutDirection)
    val parentShape = RoundedCornerShape(
        topEnd = SubpageMotion.CORNER_RADIUS,
        bottomEnd = SubpageMotion.CORNER_RADIUS
    )
    val detailShape = RoundedCornerShape(
        topStart = SubpageMotion.CORNER_RADIUS,
        bottomStart = SubpageMotion.CORNER_RADIUS
    )

    Box(
        modifier
            .fillMaxSize()
            .subpageEdgeSwipe(
                transition = state,
                enabled = open,
                onClose = onClose,
                edgeStartPx = systemGestureLeftPx
            )
    ) {
        // 一级页：左移视差 + 轻微缩小 + 右缘圆角
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val q = state.progress.coerceIn(0f, 1f)
                    translationX = -SubpageMotion.PARENT_PARALLAX * size.width * q
                    val scale = 1f - SubpageMotion.PARENT_SCALE_DELTA * q
                    scaleX = scale
                    scaleY = scale
                    clip = q > 0.001f
                    shape = parentShape
                }
        ) {
            parent()
        }

        // 压暗遮罩：只盖住一级页，详情页绘制在其上方
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = SubpageMotion.SCRIM_ALPHA * state.progress.coerceIn(0f, 1f)
                }
                .background(Color.Black)
        )

        // 详情页：从右侧推入，左缘圆角 + 投影；停靠时支持左缘右拖返回
        if (open || hasProgress) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = state.progress
                        val q = p.coerceIn(0f, 1f)
                        translationX = (1f - p) * size.width
                        clip = q > 0.001f
                        shape = detailShape
                        shadowElevation = shadowPx * q
                    }
            ) {
                detail()
            }
        }
    }
}

/**
 * 详情页左缘向右拖动返回：仅从停靠态（progress ≈ 1）且手指落在左缘
 * [edgeStartPx]（系统手势返回区外侧）到 [SubpageMotion.EDGE_DRAG_WIDTH] 之间时开始。
 * 松手时进度低于 62% 或右滑速度超过阈值则关闭，否则按退场曲线回弹到停靠态。
 *
 * 修饰符挂在静止的转场容器上而不是被平移的详情层上，手势坐标不随图层移动而漂移。
 */
@Composable
private fun Modifier.subpageEdgeSwipe(
    transition: SubpageTransitionState,
    enabled: Boolean,
    onClose: () -> Unit,
    edgeStartPx: Int
): Modifier {
    val enabledState = rememberUpdatedState(enabled)
    val onCloseState = rememberUpdatedState(onClose)
    val edgeStartState = rememberUpdatedState(edgeStartPx)
    val scope = rememberCoroutineScope()

    return pointerInput(transition) {
        val edgeWidthPx = SubpageMotion.EDGE_DRAG_WIDTH.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val width = size.width.toFloat()
            if (!enabledState.value || width <= 0f || down.position.x < edgeStartState.value ||
                down.position.x > edgeWidthPx || transition.isDragging || transition.progress < 0.999f
            ) {
                return@awaitEachGesture
            }

            var ownsDrag = false
            try {
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                    val displacement = change.position - down.position
                    if (change.id == down.id && displacement.x > 0f &&
                        displacement.x > abs(displacement.y) && transition.beginDrag()
                    ) {
                        ownsDrag = true
                        change.consume()
                    }
                } ?: return@awaitEachGesture

                transition.dragTo(transition.progress - (start.position.x - down.position.x) / width)

                val velocity = VelocityTracker().apply {
                    addPointerInputChange(down)
                    addPointerInputChange(start)
                }
                var lastMotionTime = start.uptimeMillis
                while (transition.isDragging) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == start.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != start.id && it.pressed }) break

                    if (!change.pressed) {
                        val pause = change.uptimeMillis - lastMotionTime
                        val freshness = 1f - ((pause - 24L) / 56f).coerceIn(0f, 1f)
                        val speed = if (freshness == 0f) 0f else velocity.calculateVelocity().x * freshness
                        val shouldClose = transition.progress < SubpageMotion.DRAG_CLOSE_PROGRESS ||
                            speed / width > SubpageMotion.DRAG_CLOSE_VELOCITY_WIDTHS_PER_SEC
                        ownsDrag = false
                        change.consume()
                        transition.endDrag()
                        if (shouldClose) {
                            onCloseState.value()
                        } else {
                            scope.launch { transition.snapBack() }
                        }
                        break
                    }

                    val delta = change.positionChange()
                    if (delta.x != 0f) {
                        velocity.addPointerInputChange(change)
                        lastMotionTime = change.uptimeMillis
                        transition.dragBy(-delta.x / width)
                    }
                    if (delta.x != 0f || delta.y != 0f) change.consume()
                }
            } finally {
                if (ownsDrag && transition.isDragging) {
                    transition.endDrag()
                    scope.launch { transition.snapBack() }
                }
            }
        }
    }
}
