package com.hwb.aianswerer.api.asr

/** Encodes 16 kHz, mono, signed 16-bit PCM samples as a little-endian WAV file. */
object PcmWavEncoder {
    private const val SAMPLE_RATE = 16_000
    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16
    private const val HEADER_SIZE = 44

    fun encode(pcm16k: ShortArray): ByteArray {
        require(pcm16k.size <= (Int.MAX_VALUE - HEADER_SIZE) / 2) { "PCM input is too large for a WAV byte array" }
        val dataSize = pcm16k.size * 2
        val output = ByteArray(HEADER_SIZE + dataSize)
        writeAscii(output, 0, "RIFF")
        writeIntLe(output, 4, output.size - 8)
        writeAscii(output, 8, "WAVE")
        writeAscii(output, 12, "fmt ")
        writeIntLe(output, 16, 16)
        writeShortLe(output, 20, 1)
        writeShortLe(output, 22, CHANNELS)
        writeIntLe(output, 24, SAMPLE_RATE)
        writeIntLe(output, 28, SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8)
        writeShortLe(output, 32, CHANNELS * BITS_PER_SAMPLE / 8)
        writeShortLe(output, 34, BITS_PER_SAMPLE)
        writeAscii(output, 36, "data")
        writeIntLe(output, 40, dataSize)

        var offset = HEADER_SIZE
        pcm16k.forEach { sample ->
            writeShortLe(output, offset, sample.toInt())
            offset += 2
        }
        return output
    }

    private fun writeAscii(destination: ByteArray, offset: Int, value: String) {
        value.toByteArray(Charsets.US_ASCII).copyInto(destination, destinationOffset = offset)
    }

    private fun writeShortLe(destination: ByteArray, offset: Int, value: Int) {
        destination[offset] = (value and 0xff).toByte()
        destination[offset + 1] = ((value ushr 8) and 0xff).toByte()
    }

    private fun writeIntLe(destination: ByteArray, offset: Int, value: Int) {
        destination[offset] = (value and 0xff).toByte()
        destination[offset + 1] = ((value ushr 8) and 0xff).toByte()
        destination[offset + 2] = ((value ushr 16) and 0xff).toByte()
        destination[offset + 3] = ((value ushr 24) and 0xff).toByte()
    }
}
