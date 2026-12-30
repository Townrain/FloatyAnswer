package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

@Stable
class DampedDragAnimation(
    private val animationScope: CoroutineScope,
    val initialValue: Float,
    val valueRange: ClosedRange<Float>,
    val visibilityThreshold: Float,
    val initialScale: Float,
    val pressedScale: Float,
    val onDragStarted: DampedDragAnimation.(position: Offset) -> Unit,
    val onDragStopped: DampedDragAnimation.() -> Unit,
    val onDrag: DampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
) {

    private val valueAnimationSpec =
        spring(1f, 1000f, visibilityThreshold)
    private val velocityAnimationSpec =
        spring(0.5f, 300f, visibilityThreshold * 10f)
    private val pressProgressAnimationSpec =
        spring(1f, 1000f, 0.001f)
    private val scaleXAnimationSpec =
        spring(0.6f, 250f, 0.001f)
    private val scaleYAnimationSpec =
        spring(0.7f, 250f, 0.001f)

    private val valueAnimation =
        Animatable(initialValue, visibilityThreshold)
    private val velocityAnimation =
        Animatable(0f, 5f)
    private val pressProgressAnimation =
        Animatable(0f, 0.001f)
    private val scaleXAnimation =
        Animatable(initialScale, 0.001f)
    private val scaleYAnimation =
        Animatable(initialScale, 0.001f)

    private val velocityTracker = VelocityTracker()
    private var positionJob: Job? = null
    private var velocityJob: Job? = null
    private var releaseJob: Job? = null
    // Pointer callbacks and selection effects run on the UI thread. Record the target before
    // launching so consecutive drag events and the selection callback see the same destination.
    private var requestedTarget by mutableFloatStateOf(initialValue)

    var isDragging by mutableStateOf(false)
        private set

    val value: Float get() = valueAnimation.value
    val progress: Float get() = (value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
    val targetValue: Float get() = requestedTarget
    val pressProgress: Float get() = pressProgressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value

    val modifier: Modifier = Modifier.pointerInput(Unit) {
        try {
            inspectDragGestures(
                onDragStart = { down ->
                    isDragging = true
                    onDragStarted(down.position)
                    press()
                },
                onDragEnd = {
                    isDragging = false
                    onDragStopped()
                    release()
                },
                onDragCancel = {
                    isDragging = false
                    onDragStopped()
                    release()
                }
            ) { _, dragAmount ->
                onDrag(size, dragAmount)
            }
        } finally {
            isDragging = false
        }
    }

    fun press() {
        releaseJob?.cancel()
        velocityTracker.resetTracking()
        animationScope.launch {
            launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, scaleYAnimationSpec) }
        }
    }

    fun release() {
        releaseJob?.cancel()
        releaseJob = animationScope.launch {
            awaitFrame()
            if (value != targetValue) {
                val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
                snapshotFlow { abs(value - targetValue) }.first { it == 0f || it < threshold }
            }
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(initialScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(initialScale, scaleYAnimationSpec) }
        }
    }

    fun updateValue(value: Float) {
        val target = value.coerceIn(valueRange)
        if (target == requestedTarget) return
        requestedTarget = target
        positionJob?.cancel()
        positionJob = animationScope.launch {
            // Follow the pointer 1:1 while dragging. Restarting a critically damped spring from
            // rest on every pointer event made slow drags lag far behind the finger and only
            // catch up after release; the settle animation after release is unchanged.
            valueAnimation.snapTo(target)
            updateVelocity()
        }
    }

    fun animateToValue(value: Float) {
        val target = value.coerceIn(valueRange)
        // The drag handler already requested this target before committing the selected tab.
        if (target == requestedTarget) return
        press()
        settleAfterDrag(target)
        release()
    }

    /** The page swipe already animates the capsule. Prepare its position for the handoff. */
    suspend fun snapToValue(value: Float) {
        val target = value.coerceIn(valueRange)
        requestedTarget = target
        positionJob?.cancel()
        velocityJob?.cancel()
        valueAnimation.snapTo(target)
        velocityAnimation.snapTo(0f)
    }

    /** Non-suspending handoff when pointer drag starts mid-swipe-settle. */
    fun snapToValueAsync(value: Float) {
        val target = value.coerceIn(valueRange)
        requestedTarget = target
        positionJob?.cancel()
        velocityJob?.cancel()
        positionJob = animationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            valueAnimation.snapTo(target)
            velocityAnimation.snapTo(0f)
        }
    }

    fun settleAfterDrag(value: Float) {
        val target = value.coerceIn(valueRange)
        requestedTarget = target
        positionJob?.cancel()
        if (this.value != target) {
            positionJob = animationScope.launch {
                valueAnimation.animateTo(target, valueAnimationSpec)
            }
        }
        velocityJob?.cancel()
        if (velocity != 0f) {
            velocityJob = animationScope.launch { velocityAnimation.animateTo(0f, velocityAnimationSpec) }
        }
    }

    private fun updateVelocity() {
        velocityTracker.addPosition(
            System.currentTimeMillis(),
            Offset(value, 0f)
        )
        val targetVelocity = velocityTracker.calculateVelocity().x / (valueRange.endInclusive - valueRange.start)
        velocityJob?.cancel()
        velocityJob = animationScope.launch {
            velocityAnimation.animateTo(targetVelocity, velocityAnimationSpec)
        }
    }
}
