package com.hwb.aianswerer.capture.audio

import com.hwb.aianswerer.models.AudioFrame
import com.hwb.aianswerer.models.SpeechSegment

/**
 * Energy-based endpoint segmenter used before an optional native VAD is selected.
 * It is a simple silence detector and does not claim phonetic speech recognition.
 */
interface VadSegmenter {
    val isLoaded: Boolean
    fun acceptFrame(frame: AudioFrame): SpeechSegment?
    fun flush(): SpeechSegment?
    fun reset()
    fun release()
}

class SilenceVadSegmenter(
    private val speechRmsThreshold: Float = 220f,
    private val endSilenceMs: Long = 640L,
    private val maxSegmentDurationMs: Long = 15_000L,
    private val preRollMs: Long = 160L,
    private val minSpeechDurationMs: Long = DEFAULT_MIN_SPEECH_DURATION_MS,
    private val adaptiveNoiseFloor: Boolean = true
) : VadSegmenter {
    private data class StoredFrame(val samples: ShortArray, val timestampMs: Long, val durationMs: Long, val rms: Float)

    private val preRoll = ArrayList<StoredFrame>()
    private val segmentFrames = ArrayList<StoredFrame>()
    private var segmentStartMs: Long? = null
    private var lastVoiceEndMs: Long = 0L
    private var activeSpeechDurationMs: Long = 0L
    private var noiseFloorRms: Float = 0f

    override val isLoaded: Boolean = true

    /** Current adaptive speech threshold, floored by [speechRmsThreshold]. */
    internal val effectiveSpeechThreshold: Float
        get() = if (adaptiveNoiseFloor) {
            maxOf(speechRmsThreshold, noiseFloorRms * NOISE_FLOOR_MULTIPLIER)
        } else {
            speechRmsThreshold
        }

    init {
        require(speechRmsThreshold >= 0f) { "speechRmsThreshold must be non-negative" }
        require(endSilenceMs >= 0L) { "endSilenceMs must be non-negative" }
        require(maxSegmentDurationMs > 0L) { "maxSegmentDurationMs must be positive" }
        require(preRollMs >= 0L) { "preRollMs must be non-negative" }
        require(minSpeechDurationMs >= 0L) { "minSpeechDurationMs must be non-negative" }
    }

    override fun acceptFrame(frame: AudioFrame): SpeechSegment? {
        if (frame.pcm16k.isEmpty()) return null
        val frameDurationMs = (frame.pcm16k.size * 1_000L) / SAMPLE_RATE
        val stored = StoredFrame(frame.pcm16k.copyOf(), frame.timestampMs, frameDurationMs, frame.rms)
        val threshold = effectiveSpeechThreshold
        val hasEnergy = frame.rms > threshold

        if (!hasEnergy && adaptiveNoiseFloor) {
            noiseFloorRms = if (noiseFloorRms == 0f) {
                frame.rms
            } else {
                noiseFloorRms * (1f - NOISE_FLOOR_ALPHA) + frame.rms * NOISE_FLOOR_ALPHA
            }
        }

        if (segmentStartMs == null) {
            addPreRoll(stored)
            if (!hasEnergy) return null
            segmentFrames.clear()
            segmentFrames.addAll(preRoll)
            segmentStartMs = preRoll.firstOrNull()?.timestampMs ?: frame.timestampMs
            preRoll.clear()
            lastVoiceEndMs = frame.timestampMs + frameDurationMs
            activeSpeechDurationMs = frameDurationMs
            val segmentEndMs = frame.timestampMs + frameDurationMs
            if (segmentEndMs - requireNotNull(segmentStartMs) >= maxSegmentDurationMs) {
                return finishSegment(segmentEndMs, hitMaxDuration = true)
            }
            return null
        }

        segmentFrames += stored
        if (hasEnergy) {
            lastVoiceEndMs = frame.timestampMs + frameDurationMs
            activeSpeechDurationMs += frameDurationMs
        }

        val segmentEndMs = frame.timestampMs + frameDurationMs
        if (segmentEndMs - requireNotNull(segmentStartMs) >= maxSegmentDurationMs) {
            return finishSegment(segmentEndMs, hitMaxDuration = true)
        }
        if (!hasEnergy && segmentEndMs - lastVoiceEndMs >= endSilenceMs) {
            return finishSegment(segmentEndMs, hitMaxDuration = false)
        }
        return null
    }

    override fun flush(): SpeechSegment? {
        if (segmentStartMs == null || segmentFrames.isEmpty()) return null
        val last = segmentFrames.last()
        return finishSegment(last.timestampMs + last.durationMs, hitMaxDuration = false)
    }

    override fun reset() {
        resetSegmentBuffers()
        noiseFloorRms = 0f
    }

    override fun release() = reset()

    private fun resetSegmentBuffers() {
        preRoll.clear()
        segmentFrames.clear()
        segmentStartMs = null
        lastVoiceEndMs = 0L
        activeSpeechDurationMs = 0L
    }

    private fun addPreRoll(frame: StoredFrame) {
        preRoll += frame
        val cutoff = frame.timestampMs + frame.durationMs - preRollMs
        while (preRoll.isNotEmpty() && preRoll.first().timestampMs + preRoll.first().durationMs < cutoff) {
            preRoll.removeAt(0)
        }
    }

    private fun finishSegment(endTimeMs: Long, hitMaxDuration: Boolean): SpeechSegment? {
        val start = segmentStartMs ?: return null
        if (segmentFrames.isEmpty() || activeSpeechDurationMs < minSpeechDurationMs) {
            resetSegmentBuffers()
            return null
        }
        // Detect steady non-speech ambient hum (e.g., fan/AC above initial threshold for the entire
        // maxSegmentDuration window with low peak-to-floor modulation) and raise the noise floor.
        if (adaptiveNoiseFloor && hitMaxDuration && maxSegmentDurationMs >= STEADY_NOISE_MIN_WINDOW_MS && segmentFrames.size >= 10) {
            var minRms = Float.MAX_VALUE
            var maxRms = 0f
            for (f in segmentFrames) {
                if (f.rms < minRms) minRms = f.rms
                if (f.rms > maxRms) maxRms = f.rms
            }
            if (minRms > 0f && maxRms / minRms < STEADY_NOISE_MAX_MODULATION) {
                noiseFloorRms = maxOf(noiseFloorRms, minRms)
                resetSegmentBuffers()
                return null
            }
        }
        val totalSamples = segmentFrames.sumOf { it.samples.size }
        val pcm = ShortArray(totalSamples)
        var offset = 0
        segmentFrames.forEach { stored ->
            stored.samples.copyInto(pcm, destinationOffset = offset)
            offset += stored.samples.size
        }
        val duration = (endTimeMs - start).coerceAtLeast(0L)
        resetSegmentBuffers()
        return SpeechSegment(pcm16k = pcm, startTimeMs = start, durationMs = duration)
    }

    companion object {
        private const val SAMPLE_RATE = 16_000L
        private const val NOISE_FLOOR_ALPHA = 0.08f
        private const val NOISE_FLOOR_MULTIPLIER = 2.4f
        private const val STEADY_NOISE_MIN_WINDOW_MS = 5_000L
        private const val STEADY_NOISE_MAX_MODULATION = 1.6f
        /** Filters transient clicks/taps (< 5 frames @ 32 ms) before hitting cloud ASR. */
        const val DEFAULT_MIN_SPEECH_DURATION_MS = 160L
    }
}
