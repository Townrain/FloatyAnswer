package com.hwb.aianswerer.models

/** Audio input selected by the user. */
enum class AudioSourceType(val wireValue: String) {
    PLAYBACK_CAPTURE("playback"),
    MICROPHONE("microphone")
}

/** Signal-level state. NO_SIGNAL does not identify why the captured signal is empty. */
enum class AudioHealthState {
    ACTIVE_AUDIO,
    SILENT_IDLE,
    NO_SIGNAL
}

/** A frame of signed 16-bit mono PCM sampled at 16 kHz. */
data class AudioFrame(
    val pcm16k: ShortArray,
    val timestampMs: Long,
    val rms: Float = calculateRms(pcm16k),
    val isAllZero: Boolean = pcm16k.all { it == 0.toShort() }
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioFrame) return false
        return pcm16k.contentEquals(other.pcm16k) &&
            timestampMs == other.timestampMs &&
            rms == other.rms &&
            isAllZero == other.isAllZero
    }

    override fun hashCode(): Int {
        var result = pcm16k.contentHashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + rms.hashCode()
        result = 31 * result + isAllZero.hashCode()
        return result
    }

    companion object {
        fun calculateRms(samples: ShortArray): Float {
            if (samples.isEmpty()) return 0f
            var sumSquares = 0.0
            for (sample in samples) {
                val value = sample.toDouble()
                sumSquares += value * value
            }
            return kotlin.math.sqrt(sumSquares / samples.size).toFloat()
        }
    }
}

/** A contiguous speech candidate returned by a segmenter. */
data class SpeechSegment(
    val pcm16k: ShortArray,
    val startTimeMs: Long,
    val durationMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpeechSegment) return false
        return pcm16k.contentEquals(other.pcm16k) &&
            startTimeMs == other.startTimeMs &&
            durationMs == other.durationMs
    }

    override fun hashCode(): Int {
        var result = pcm16k.contentHashCode()
        result = 31 * result + startTimeMs.hashCode()
        result = 31 * result + durationMs.hashCode()
        return result
    }
}

enum class AsrEngineMode(val wireValue: String) {
    CLOUD_OPENAI("cloud_openai"),
    LOCAL_SHERPA("local_sherpa")
}
