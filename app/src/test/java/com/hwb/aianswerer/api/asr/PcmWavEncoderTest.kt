package com.hwb.aianswerer.api.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmWavEncoderTest {
    @Test
    fun `writes canonical wav header and little endian pcm`() {
        val encoded = PcmWavEncoder.encode(shortArrayOf(0x1234, -2))
        assertEquals(48, encoded.size)
        assertEquals("RIFF", encoded.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals(40, intLe(encoded, 4))
        assertEquals("WAVE", encoded.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        assertEquals(1, shortLe(encoded, 20))
        assertEquals(1, shortLe(encoded, 22))
        assertEquals(16_000, intLe(encoded, 24))
        assertEquals(32_000, intLe(encoded, 28))
        assertEquals(16, shortLe(encoded, 34))
        assertEquals(4, intLe(encoded, 40))
        assertEquals(0x34, encoded[44].toInt() and 0xff)
        assertEquals(0x12, encoded[45].toInt() and 0xff)
        assertEquals(0xfe, encoded[46].toInt() and 0xff)
        assertEquals(0xff, encoded[47].toInt() and 0xff)
    }

    @Test
    fun `empty pcm still produces a valid empty wav`() {
        val encoded = PcmWavEncoder.encode(shortArrayOf())
        assertEquals(44, encoded.size)
        assertEquals(36, intLe(encoded, 4))
        assertEquals(0, intLe(encoded, 40))
        assertTrue(encoded.copyOfRange(36, 40).contentEquals("data".toByteArray(Charsets.US_ASCII)))
    }

    private fun intLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    private fun shortLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
}
