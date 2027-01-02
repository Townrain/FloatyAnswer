package com.hwb.aianswerer.capture.audio

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Converts mono PCM to 16 kHz and suppresses content above the destination Nyquist limit. */
internal object Pcm16kResampler {
    internal const val DESTINATION_RATE = 16_000
    internal const val FILTER_TAPS = 31
    private val coefficientCache = ConcurrentHashMap<Int, DoubleArray>()

    fun resample(input: ShortArray, sourceRate: Int): ShortArray {
        require(sourceRate > 0) { "sourceRate must be positive" }
        if (input.isEmpty()) return ShortArray(0)
        if (sourceRate == DESTINATION_RATE) return input

        val filtered = if (sourceRate > DESTINATION_RATE) {
            lowPassFor16k(input, sourceRate)
        } else {
            DoubleArray(input.size) { input[it].toDouble() }
        }
        val outputCount = (input.size.toDouble() * DESTINATION_RATE / sourceRate)
            .roundToInt().coerceAtLeast(1)
        return ShortArray(outputCount) { index ->
            val position = index.toDouble() * sourceRate / DESTINATION_RATE
            val left = position.toInt().coerceIn(0, filtered.lastIndex)
            val right = (left + 1).coerceAtMost(filtered.lastIndex)
            val fraction = position - left
            (filtered[left] * (1.0 - fraction) + filtered[right] * fraction)
                .roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    internal fun coefficientsFor(sourceRate: Int): DoubleArray =
        coefficientCache.computeIfAbsent(sourceRate) { rate ->
            val center = FILTER_TAPS / 2
            val cutoff = ((DESTINATION_RATE / 2.0) / rate).coerceAtMost(0.49)
            val coefficients = DoubleArray(FILTER_TAPS)
            var coefficientSum = 0.0
            for (tap in coefficients.indices) {
                val offset = tap - center
                val ideal = if (offset == 0) {
                    2.0 * cutoff
                } else {
                    sin(2.0 * PI * cutoff * offset) / (PI * offset)
                }
                val window = 0.54 - 0.46 * cos(2.0 * PI * tap / (FILTER_TAPS - 1))
                coefficients[tap] = ideal * window
                coefficientSum += coefficients[tap]
            }
            for (tap in coefficients.indices) coefficients[tap] /= coefficientSum
            coefficients
        }

    private fun lowPassFor16k(input: ShortArray, sourceRate: Int): DoubleArray {
        val center = FILTER_TAPS / 2
        val coefficients = coefficientsFor(sourceRate)
        return DoubleArray(input.size) { sampleIndex ->
            var value = 0.0
            for (tap in coefficients.indices) {
                val inputIndex = (sampleIndex + tap - center).coerceIn(0, input.lastIndex)
                value += input[inputIndex] * coefficients[tap]
            }
            value
        }
    }
}

/**
 * Stateful streaming mono PCM resampler to 16 kHz.
 * Retains FIR filter delay-line samples and fractional interpolation phase across chunks
 * so chunk boundaries stay phase-continuous without drift or edge clicks.
 */
internal class StreamingPcm16kResampler(private val sourceRate: Int) {
    private val step: Double = sourceRate.toDouble() / Pcm16kResampler.DESTINATION_RATE
    private val coefficients: DoubleArray? = if (sourceRate > Pcm16kResampler.DESTINATION_RATE) {
        Pcm16kResampler.coefficientsFor(sourceRate)
    } else {
        null
    }
    private val historySize = Pcm16kResampler.FILTER_TAPS - 1
    private val history = DoubleArray(historySize)
    private var prevFiltered: Double = 0.0
    private var nextPos: Double = 0.0

    init {
        require(sourceRate > 0) { "sourceRate must be positive" }
    }

    fun process(input: ShortArray): ShortArray {
        if (input.isEmpty()) return ShortArray(0)
        if (sourceRate == Pcm16kResampler.DESTINATION_RATE) return input

        val filtered = filterChunk(input)
        val estimatedCount = ((input.size - nextPos) / step).toInt().coerceAtLeast(0) + 2
        val output = ShortArray(estimatedCount)
        var outIndex = 0
        val lastIndexDouble = filtered.lastIndex.toDouble()

        while (nextPos <= lastIndexDouble) {
            val sample = if (nextPos < 0.0) {
                val fraction = nextPos + 1.0
                prevFiltered * (1.0 - fraction) + filtered[0] * fraction
            } else {
                val left = floor(nextPos).toInt().coerceIn(0, filtered.lastIndex)
                val right = (left + 1).coerceAtMost(filtered.lastIndex)
                val fraction = nextPos - left
                filtered[left] * (1.0 - fraction) + filtered[right] * fraction
            }
            if (outIndex == output.size) break
            output[outIndex++] = sample
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            nextPos += step
        }

        prevFiltered = filtered.last()
        nextPos -= input.size.toDouble()
        return if (outIndex == output.size) output else output.copyOf(outIndex)
    }

    private fun filterChunk(input: ShortArray): DoubleArray {
        val coeffs = coefficients ?: return DoubleArray(input.size) { input[it].toDouble() }
        val taps = coeffs.size
        val result = DoubleArray(input.size)
        for (i in input.indices) {
            var acc = 0.0
            for (k in 0 until taps) {
                val srcIdx = i - k
                val x = if (srcIdx >= 0) {
                    input[srcIdx].toDouble()
                } else {
                    history[historySize + srcIdx]
                }
                acc += x * coeffs[k]
            }
            result[i] = acc
        }

        if (input.size >= historySize) {
            val start = input.size - historySize
            for (i in 0 until historySize) {
                history[i] = input[start + i].toDouble()
            }
        } else {
            val keep = historySize - input.size
            for (i in 0 until keep) {
                history[i] = history[i + input.size]
            }
            for (i in input.indices) {
                history[keep + i] = input[i].toDouble()
            }
        }
        return result
    }
}
