package com.hwb.aianswerer.overlay

import kotlin.math.hypot

/**
 * Unified single-pointer gesture state machine for a floating overlay pill button,
 * driven strictly by screen-space coordinates (`MotionEvent.rawX` / `rawY`).
 *
 * Why screen-space coordinates + a single state machine:
 * - Moving a [android.view.WindowManager] window during drag shifts window-local coordinates
 *   underneath the finger, causing Compose's `detectDragGestures` to rubber-band and fail
 *   touch-slop escape (which in turn let the competing tap/long-press timer steal the gesture).
 * - Tracking `rawX`/`rawY` deltas eliminates the feedback loop completely and cleanly
 *   arbitrates between **Tap**, **Drag**, and **Long-Press** in one place.
 */
class PillGestureStateMachine(
    private val dragSlopPx: Float
) {
    enum class State { IDLE, PRESSED, DRAGGING, LONG_PRESSED }

    sealed class Action {
        data object None : Action()
        data object PressStarted : Action()
        data class DragStarted(val initialDeltaX: Float, val initialDeltaY: Float) : Action()
        data class DragMoved(val deltaX: Float, val deltaY: Float) : Action()
        data object DragEnded : Action()
        data object DragCancelled : Action()
        data object Clicked : Action()
        data object LongPressed : Action()
        data object ResetOnly : Action()
    }

    var state: State = State.IDLE
        private set

    private var downRawX: Float = 0f
    private var downRawY: Float = 0f
    private var lastRawX: Float = 0f
    private var lastRawY: Float = 0f

    fun onDown(rawX: Float, rawY: Float): Action {
        state = State.PRESSED
        downRawX = rawX
        downRawY = rawY
        lastRawX = rawX
        lastRawY = rawY
        return Action.PressStarted
    }

    fun onMove(rawX: Float, rawY: Float): Action {
        return when (state) {
            State.PRESSED -> {
                val totalDx = rawX - downRawX
                val totalDy = rawY - downRawY
                val distance = hypot(totalDx.toDouble(), totalDy.toDouble()).toFloat()
                if (distance >= dragSlopPx.coerceAtLeast(1f)) {
                    state = State.DRAGGING
                    lastRawX = rawX
                    lastRawY = rawY
                    Action.DragStarted(initialDeltaX = totalDx, initialDeltaY = totalDy)
                } else {
                    Action.None
                }
            }
            State.DRAGGING -> {
                val dx = rawX - lastRawX
                val dy = rawY - lastRawY
                lastRawX = rawX
                lastRawY = rawY
                if (dx != 0f || dy != 0f) {
                    Action.DragMoved(deltaX = dx, deltaY = dy)
                } else {
                    Action.None
                }
            }
            State.IDLE, State.LONG_PRESSED -> Action.None
        }
    }

    /**
     * Invoked when the long-press timer completes.
     * Only fires if the pointer is still in [State.PRESSED] (neither dragged nor lifted).
     */
    fun onLongPressTimeout(): Action {
        if (state != State.PRESSED) return Action.None
        state = State.LONG_PRESSED
        return Action.LongPressed
    }

    fun onUp(): Action {
        val action = when (state) {
            State.PRESSED -> Action.Clicked
            State.DRAGGING -> Action.DragEnded
            State.LONG_PRESSED -> Action.ResetOnly
            State.IDLE -> Action.None
        }
        state = State.IDLE
        return action
    }

    fun onCancel(): Action {
        val action = when (state) {
            State.DRAGGING -> Action.DragCancelled
            State.PRESSED, State.LONG_PRESSED -> Action.ResetOnly
            State.IDLE -> Action.None
        }
        state = State.IDLE
        return action
    }

    companion object {
        /**
         * Grace delay before the long-press visual progress ring starts filling.
         * Keeps normal taps and quick drags completely free of long-press ring flicker.
         */
        fun computeLongPressRingDelayMs(longPressDurationMs: Long): Long {
            val clamped = longPressDurationMs.coerceAtLeast(100L)
            return minOf(220L, clamped / 3L)
        }
    }
}
