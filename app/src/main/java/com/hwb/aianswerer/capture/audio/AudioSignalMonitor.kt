package com.hwb.aianswerer.capture.audio

import com.hwb.aianswerer.models.AudioFrame
import com.hwb.aianswerer.models.AudioHealthState

/**
 * Tracks signal energy and prolonged zero-valued frames.
 * NO_SIGNAL is intentionally cause-neutral because normal silence and capture restrictions
 * cannot be distinguished from PCM values alone.
 */
class AudioSignalMonitor(
    private val activeRmsThreshold: Float = 220f,
    private val noSignalDurationMs: Long = 2_000L
) {
    private var zeroSignalSinceMs: Long? = null

    init {
        require(activeRmsThreshold >= 0f) { "activeRmsThreshold must be non-negative" }
        require(noSignalDurationMs >= 0L) { "noSignalDurationMs must be non-negative" }
    }

    fun observe(frame: AudioFrame): AudioHealthState {
        if (frame.rms > activeRmsThreshold) {
            zeroSignalSinceMs = null
            return AudioHealthState.ACTIVE_AUDIO
        }

        if (!frame.isAllZero) {
            zeroSignalSinceMs = null
            return AudioHealthState.SILENT_IDLE
        }

        val since = zeroSignalSinceMs ?: frame.timestampMs.also { zeroSignalSinceMs = it }
        return if (frame.timestampMs - since >= noSignalDurationMs) {
            AudioHealthState.NO_SIGNAL
        } else {
            AudioHealthState.SILENT_IDLE
        }
    }

    fun reset() {
        zeroSignalSinceMs = null
    }
}
