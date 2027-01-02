package com.hwb.aianswerer.capture.audio

import com.hwb.aianswerer.models.AudioFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SilenceVadSegmenterTest {
    @Test
    fun `speech is returned after configured trailing silence`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            endSilenceMs = 64L,
            preRollMs = 0L,
            minSpeechDurationMs = 0L
        )
        assertNull(segmenter.acceptFrame(frame(0L, ShortArray(512) { 1_000 })))
        assertNull(segmenter.acceptFrame(frame(32L, ShortArray(512))))
        val result = segmenter.acceptFrame(frame(64L, ShortArray(512)))
        assertNotNull(result)
        assertEquals(1_536, result?.pcm16k?.size)
        assertEquals(96L, result?.durationMs)
    }

    @Test
    fun `flush returns unfinished speech`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            preRollMs = 0L,
            minSpeechDurationMs = 0L
        )
        segmenter.acceptFrame(frame(10L, ShortArray(512) { 1_000 }))
        val result = segmenter.flush()
        assertNotNull(result)
        assertEquals(512, result?.pcm16k?.size)
        assertEquals(10L, result?.startTimeMs)
    }

    @Test
    fun `maximum duration forces a segment boundary`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            maxSegmentDurationMs = 64L,
            preRollMs = 0L,
            minSpeechDurationMs = 0L
        )
        segmenter.acceptFrame(frame(0L, ShortArray(512) { 1_000 }))
        val result = segmenter.acceptFrame(frame(32L, ShortArray(512) { 1_000 }))
        assertNotNull(result)
        assertEquals(1_024, result?.pcm16k?.size)
        assertEquals(64L, result?.durationMs)
    }

    @Test
    fun `default segmenter drops single-frame transient impulse noise`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            endSilenceMs = 64L,
            preRollMs = 0L
        )
        // Single 32 ms click (< 160 ms default minSpeechDurationMs) followed by silence
        assertNull(segmenter.acceptFrame(frame(0L, ShortArray(512) { 1_500 })))
        assertNull(segmenter.acceptFrame(frame(32L, ShortArray(512))))
        assertNull(segmenter.acceptFrame(frame(64L, ShortArray(512))))
        assertNull(segmenter.flush())
    }

    @Test
    fun `default segmenter emits sustained speech meeting minimum duration`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            endSilenceMs = 64L,
            preRollMs = 0L
        )
        // 5 active frames = 160 ms
        var timestampMs = 0L
        repeat(5) {
            assertNull(segmenter.acceptFrame(frame(timestampMs, ShortArray(512) { 1_000 })))
            timestampMs += 32L
        }
        assertNull(segmenter.acceptFrame(frame(timestampMs, ShortArray(512))))
        timestampMs += 32L
        val result = segmenter.acceptFrame(frame(timestampMs, ShortArray(512)))
        assertNotNull(result)
        assertEquals(7 * 512, result?.pcm16k?.size)
    }

    @Test
    fun `first active frame exceeding maxSegmentDurationMs finishes immediately`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            maxSegmentDurationMs = 32L,
            preRollMs = 0L,
            minSpeechDurationMs = 32L
        )
        val result = segmenter.acceptFrame(frame(0L, ShortArray(512) { 1_000 }))
        assertNotNull(result)
        assertEquals(512, result?.pcm16k?.size)
    }

    @Test
    fun `adaptive noise floor suppresses steady ambient hum and retains louder speech`() {
        val segmenter = SilenceVadSegmenter(
            speechRmsThreshold = 200f,
            endSilenceMs = 64L,
            maxSegmentDurationMs = 5_120L,
            preRollMs = 0L
        )
        var ts = 0L
        // 5.12s (160 frames) of steady ambient hum at RMS 320 (> initial 200 threshold)
        var humEmitted: com.hwb.aianswerer.models.SpeechSegment? = null
        repeat(160) {
            val out = segmenter.acceptFrame(frame(ts, ShortArray(512) { 320 }))
            if (out != null) humEmitted = out
            ts += 32L
        }
        assertNull("Steady ambient hum should adapt noise floor instead of emitting speech", humEmitted)
        org.junit.Assert.assertTrue(
            "Adaptive threshold should rise above ambient hum 320, was ${segmenter.effectiveSpeechThreshold}",
            segmenter.effectiveSpeechThreshold > 320f
        )

        // Louder speech at RMS 1500 followed by ambient hum at RMS 320 should still segment cleanly
        var speechEmitted: com.hwb.aianswerer.models.SpeechSegment? = null
        repeat(6) {
            assertNull(segmenter.acceptFrame(frame(ts, ShortArray(512) { 1_500 })))
            ts += 32L
        }
        repeat(3) {
            val out = segmenter.acceptFrame(frame(ts, ShortArray(512) { 320 }))
            if (out != null) speechEmitted = out
            ts += 32L
        }
        assertNotNull("Speech louder than adapted noise floor should still be emitted", speechEmitted)
    }

    private fun frame(timestampMs: Long, samples: ShortArray) = AudioFrame(samples, timestampMs)
}
