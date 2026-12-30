package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Easing
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Cubic Hermite easing with the release velocity at the start and zero velocity at the end. */
internal class TabSwipeSettle private constructor(
    val durationMillis: Int,
    private val initialTangent: Float
) : Easing {
    override fun transform(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        val remainingTime = 1f - t
        return t * t * (3f - 2f * t) + initialTangent * t * remainingTime * remainingTime
    }

    companion object {
        /** Offsets are in page widths and [velocity] is in page widths per second. */
        fun fromRelease(startOffset: Float, endOffset: Float, velocity: Float): TabSwipeSettle {
            val travel = endOffset - startOffset
            val distance = abs(travel)
            if (distance < 0.001f) return TabSwipeSettle(0, 0f)

            val progressSpeed = velocity / travel
            val preferredDuration = 105f + 205f * sqrt(distance)
            // Shorten fast releases so the cubic can preserve their speed without overshooting.
            val duration = if (progressSpeed > 0f) {
                minOf(preferredDuration, 2_800f / progressSpeed).coerceAtLeast(90f)
            } else {
                preferredDuration
            }.roundToInt()

            // Allow a brief continuation when the finger was moving away from the destination.
            // t(1-t)^2 peaks at 4/27. Limit the drift to 3% of a page and to the two-page span.
            val room = (if (endOffset == 0f) 1f - abs(startOffset) else abs(startOffset)).coerceAtLeast(0f)
            val maxReverseTangent = minOf(0.9f, minOf(0.03f, room) / distance * (27f / 4f))
            val tangent = (progressSpeed * duration / 1000f).coerceIn(-maxReverseTangent, 2.8f)
            return TabSwipeSettle(duration, tangent)
        }
    }
}
