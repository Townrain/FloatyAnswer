package com.hwb.aianswerer.ui.navigation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal class TabSwipeExclusions {
    private var excludedDown: PointerInputChange? = null

    fun exclude(down: PointerInputChange) { excludedDown = down }

    fun excludes(down: PointerInputChange): Boolean =
        excludedDown?.let { it.id == down.id && it.uptimeMillis == down.uptimeMillis } == true
}

internal val LocalTabSwipeExclusions = staticCompositionLocalOf<TabSwipeExclusions?> { null }

/** Reserve drags that start on this control without consuming any of its pointer events. */
@Composable
internal fun Modifier.excludeTabSwipe(): Modifier {
    val exclusions = LocalTabSwipeExclusions.current ?: return this
    return pointerInput(exclusions) {
        awaitEachGesture {
            exclusions.exclude(awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial))
        }
    }
}

/** The page area recognizes horizontal drags after its descendants have handled the event. */
@Composable
internal fun Modifier.swipeBetweenTabs(
    transition: TabTransitionState,
    exclusions: TabSwipeExclusions,
    enabled: Boolean,
    onReveal: (AppTab) -> Unit,
    onCommit: (AppTab) -> Unit
): Modifier {
    val reveal = rememberUpdatedState(onReveal)
    val commit = rememberUpdatedState(onCommit)
    if (!enabled) return this

    return pointerInput(transition, exclusions) {
        val edgeInset = 24.dp.toPx()
        val minFlingSpeed = 600.dp.toPx()
        awaitEachGesture {
            // A tap-capable card may consume the down but still lets unclaimed horizontal motion through.
            val down = awaitFirstDown(requireUnconsumed = false)
            val width = size.width.toFloat()
            if (exclusions.excludes(down) || width <= 0f ||
                down.position.x < edgeInset || down.position.x >= width - edgeInset
            ) {
                return@awaitEachGesture
            }

            var ownsDrag = false
            try {
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                    val displacement = change.position - down.position
                    if (change.id == down.id && abs(displacement.x) > abs(displacement.y) &&
                        transition.beginInteractiveDrag()
                    ) {
                        ownsDrag = true
                        transition.dragBy(overSlop / width)?.let(reveal.value)
                        change.consume()
                    }
                } ?: return@awaitEachGesture

                val velocity = VelocityTracker().apply {
                    addPointerInputChange(down)
                    addPointerInputChange(start)
                }
                var lastMotionTime = start.uptimeMillis
                while (transition.isInteractiveDragging) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == start.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != start.id && it.pressed }) break

                    if (!change.pressed) {
                        val pause = change.uptimeMillis - lastMotionTime
                        val freshness = 1f - ((pause - 24L) / 56f).coerceIn(0f, 1f)
                        val speed = if (freshness == 0f) 0f else velocity.calculateVelocity().x * freshness
                        val selected = transition.settleInteractiveDrag(
                            velocity = speed / width,
                            isFling = abs(speed) >= minFlingSpeed,
                            canceled = false
                        )
                        ownsDrag = false
                        change.consume()
                        selected?.let(commit.value)
                        break
                    }

                    val delta = change.positionChange()
                    if (delta.x != 0f) {
                        velocity.addPointerInputChange(change)
                        lastMotionTime = change.uptimeMillis
                        transition.dragBy(delta.x / width)?.let(reveal.value)
                    }
                    if (delta.x != 0f || delta.y != 0f) change.consume()
                }
            } finally {
                if (ownsDrag) transition.settleInteractiveDrag(0f, isFling = false, canceled = true)
            }
        }
    }
}
