package com.hwb.aianswerer.capture.audio

import com.hwb.aianswerer.models.AudioFrame
import com.hwb.aianswerer.models.AudioHealthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSignalMonitorTest {

    @Test
    fun `audio frame rms uses pcm amplitude units consumed by endpoint thresholds`() {
        val monitor = AudioSignalMonitor(activeRmsThreshold = 200f)
        val loudFrame = frame(1_000L, ShortArray(512) { 1_000 })

        assertTrue(loudFrame.rms > 200f)
        assertEquals(AudioHealthState.ACTIVE_AUDIO, monitor.observe(loudFrame))
    }

    @Test
    fun `energetic frame is active audio`() {
        val monitor = AudioSignalMonitor(activeRmsThreshold = 200f)
        assertEquals(AudioHealthState.ACTIVE_AUDIO, monitor.observe(frame(0L, ShortArray(512) { 1_000 })))
    }

    @Test
    fun `low nonzero frame is idle silence`() {
        val monitor = AudioSignalMonitor(activeRmsThreshold = 200f)
        assertEquals(AudioHealthState.SILENT_IDLE, monitor.observe(frame(0L, ShortArray(512) { 10 })))
    }

    @Test
    fun `prolonged zero frames report cause neutral no signal`() {
        val monitor = AudioSignalMonitor(activeRmsThreshold = 200f, noSignalDurationMs = 100L)
        assertEquals(AudioHealthState.SILENT_IDLE, monitor.observe(frame(0L, ShortArray(512))))
        assertEquals(AudioHealthState.NO_SIGNAL, monitor.observe(frame(100L, ShortArray(512))))
    }

    @Test
    fun `audio resets prolonged zero timer`() {
        val monitor = AudioSignalMonitor(activeRmsThreshold = 200f, noSignalDurationMs = 100L)
        monitor.observe(frame(0L, ShortArray(512)))
        assertEquals(AudioHealthState.ACTIVE_AUDIO, monitor.observe(frame(80L, ShortArray(512) { 1_000 })))
        assertEquals(AudioHealthState.SILENT_IDLE, monitor.observe(frame(200L, ShortArray(512))))
    }

    private fun frame(timestampMs: Long, samples: ShortArray) = AudioFrame(samples, timestampMs)
}
