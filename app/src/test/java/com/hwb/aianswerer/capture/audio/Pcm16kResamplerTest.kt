package com.hwb.aianswerer.capture.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class Pcm16kResamplerTest {
    @Test
    fun `48 kHz fallback attenuates frequencies above 8 kHz before downsampling`() {
        val input = tone(sampleRate = 48_000, frequencyHz = 12_000, count = 48_000)
        val output = Pcm16kResampler.resample(input, 48_000)

        assertEquals(16_000, output.size)
        assertTrue("12 kHz content should be attenuated before aliasing", rms(output) < 900.0)
    }

    @Test
    fun `44 point 1 kHz conversion retains speech-band tone amplitude`() {
        val input = tone(sampleRate = 44_100, frequencyHz = 1_000, count = 44_100)
        val output = Pcm16kResampler.resample(input, 44_100)

        assertEquals(16_000, output.size)
        assertTrue("1 kHz speech-band content should remain audible", rms(output) > 6_500.0)
    }

    @Test
    fun `streaming resampler preserves sample rate and band response across 32 ms chunks`() {
        val resampler = StreamingPcm16kResampler(44_100)
        val fullInput = tone(sampleRate = 44_100, frequencyHz = 1_000, count = 44_100)
        val collected = ArrayList<Short>(16_000)
        val chunkSize = 1_412
        var offset = 0
        while (offset < fullInput.size) {
            val end = (offset + chunkSize).coerceAtMost(fullInput.size)
            val chunkOut = resampler.process(fullInput.copyOfRange(offset, end))
            for (s in chunkOut) collected.add(s)
            offset = end
        }

        val output = collected.toShortArray()
        assertTrue("44.1 kHz streaming output should have near-zero drift: ${output.size}", abs(output.size - 16_000) <= 2)
        assertTrue("1 kHz speech-band content should remain audible across chunks", rms(output) > 6_500.0)
    }

    @Test
    fun `streaming resampler attenuates above-Nyquist tone across 48 kHz chunks`() {
        val resampler = StreamingPcm16kResampler(48_000)
        val fullInput = tone(sampleRate = 48_000, frequencyHz = 12_000, count = 48_000)
        val collected = ArrayList<Short>(16_000)
        val chunkSize = 1_536
        var offset = 0
        while (offset < fullInput.size) {
            val end = (offset + chunkSize).coerceAtMost(fullInput.size)
            val chunkOut = resampler.process(fullInput.copyOfRange(offset, end))
            for (s in chunkOut) collected.add(s)
            offset = end
        }

        val output = collected.toShortArray()
        assertEquals(16_000, output.size)
        assertTrue("12 kHz content should be attenuated across chunks", rms(output) < 900.0)
    }

    @Test
    fun `upsampling from 8 kHz produces expected output size without aliasing crash`() {
        val input = tone(sampleRate = 8_000, frequencyHz = 1_000, count = 8_000)
        val output = Pcm16kResampler.resample(input, 8_000)

        assertEquals(16_000, output.size)
        assertTrue("1 kHz tone should survive upsampling", rms(output) > 5_500.0)
    }

    private fun tone(sampleRate: Int, frequencyHz: Int, count: Int): ShortArray = ShortArray(count) { index ->
        (10_000 * sin(2.0 * PI * frequencyHz * index / sampleRate)).toInt().toShort()
    }

    private fun rms(samples: ShortArray): Double = sqrt(samples.sumOf { it.toDouble() * it.toDouble() } / samples.size)
}
