package com.hwb.aianswerer.ui.navigation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign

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
    val layoutDirection = LocalLayoutDirection.current
    if (!enabled) return this

    val layoutSign = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f

    return pointerInput(transition, exclusions, layoutDirection) {
        val edgeInset = 24.dp.toPx()
        val minFlingSpeed = 600.dp.toPx()
        val touchSlop = viewConfiguration.touchSlop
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
                val velocity = VelocityTracker().apply { addPointerInputChange(down) }
                var start: PointerInputChange? = null

                // Lock onto the primary axis once touch slop is exceeded so vertical / curved drags
                // on short non-scrollable pages are never hijacked mid-gesture, and boundary
                // overscrolls never consume events or lock vertical scrolling.
                while (start == null) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!change.pressed || change.isConsumed ||
                        event.changes.any { it.id != down.id && it.pressed }
                    ) {
                        return@awaitEachGesture
                    }
                    velocity.addPointerInputChange(change)
                    val displacement = change.position - down.position
                    val absX = abs(displacement.x)
                    val absY = abs(displacement.y)
                    if (absY > touchSlop && absY >= absX) {
                        return@awaitEachGesture
                    }
                    if (absX > touchSlop) {
                        if (absX <= absY) return@awaitEachGesture
                        val logicalDisplacement = displacement.x * layoutSign
                        if (!transition.canBeginInteractiveDrag(logicalDisplacement) ||
                            !transition.beginInteractiveDrag()
                        ) {
                            return@awaitEachGesture
                        }
                        ownsDrag = true
                        val overSlop = displacement.x - sign(displacement.x) * touchSlop
                        (transition.dragBy(overSlop * layoutSign / width) ?: transition.activeDragNeighbor)
                            ?.let(reveal.value)
                        change.consume()
                        start = change
                    }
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
                            velocity = (speed * layoutSign) / width,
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
                        transition.dragBy(delta.x * layoutSign / width)?.let(reveal.value)
                    }
                    if (delta.x != 0f || delta.y != 0f) change.consume()
                }
            } finally {
                if (ownsDrag) transition.settleInteractiveDrag(0f, isFling = false, canceled = true)
            }
        }
    }
}
