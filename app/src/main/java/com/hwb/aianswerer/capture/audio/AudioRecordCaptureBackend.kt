package com.hwb.aianswerer.capture.audio

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import androidx.annotation.RequiresPermission
import com.hwb.aianswerer.models.AudioFrame
import com.hwb.aianswerer.models.AudioSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Shared AudioRecord lifecycle and PCM normalization for playback and microphone capture. */
internal abstract class AudioRecordCaptureBackend : AudioCaptureBackend {
    protected data class RecordFormat(
        val sampleRate: Int,
        val channelMask: Int,
        val channelCount: Int
    )

    private val lifecycleLock = Any()
    private val activeRecord = AtomicReference<AudioRecord?>(null)
    private val streamActive = AtomicBoolean(false)
    private val releaseRequested = AtomicBoolean(false)

    final override val isReady: Boolean
        get() = !releaseRequested.get()

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    protected abstract fun createAudioRecord(format: RecordFormat, bufferBytes: Int): AudioRecord

    final override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
        require(frameSamples > 0) { "frameSamples must be positive" }
        check(!releaseRequested.get()) { "Audio capture backend has been released" }
        check(streamActive.compareAndSet(false, true)) { "Audio capture stream is already open" }

        var record: AudioRecord? = null
        val context = currentCoroutineContext()
        val cancelHandle = context[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                val active = activeRecord.get()
                if (active != null) scheduleStop(active)
            }
        }
        try {
            val selected = createInitializedRecord(frameSamples)
            record = selected.first
            val format = selected.second
            synchronized(lifecycleLock) {
                check(!releaseRequested.get()) { "Audio capture backend has been released" }
                check(context.isActive) { "Audio capture coroutine was cancelled" }
                check(activeRecord.compareAndSet(null, record)) { "AudioRecord is already active" }
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IOException("音频采集设备启动失败")
                }
            }

            val resampler = StreamingPcm16kResampler(format.sampleRate)
            val input = ShortArray(
                max(frameSamples, ceil(frameSamples * format.sampleRate / 16_000.0).toInt()) * format.channelCount
            )
            var pending = ShortArray(frameSamples)
            var pendingCount = 0
            var emittedSamples = 0L

            while (context.isActive && !releaseRequested.get()) {
                val count = record.read(input, 0, input.size, AudioRecord.READ_BLOCKING)
                if (count <= 0) {
                    if (releaseRequested.get() || !context.isActive) break
                    if (count == AudioRecord.ERROR_DEAD_OBJECT) throw IOException("音频采集通道已断开")
                    if (count == AudioRecord.ERROR_INVALID_OPERATION || count == AudioRecord.ERROR_BAD_VALUE) {
                        throw IOException("音频读取失败（错误码 $count）")
                    }
                    continue
                }

                val mono = downmix(input, count, format.channelCount)
                val normalized = resampler.process(mono)
                for (sample in normalized) {
                    pending[pendingCount++] = sample
                    if (pendingCount == frameSamples) {
                        val timestampMs = (emittedSamples * 1_000L) / TARGET_SAMPLE_RATE
                        emittedSamples += frameSamples
                        emit(makeFrame(pending, timestampMs))
                        pending = ShortArray(frameSamples)
                        pendingCount = 0
                    }
                }
            }
        } finally {
            cancelHandle?.dispose()
            streamActive.set(false)
            val current = record
            if (current != null) {
                synchronized(lifecycleLock) {
                    activeRecord.compareAndSet(current, null)
                }
                // read() has returned before this finally block runs. Keep native release here
                // so releaseAll() can never invalidate the AudioRecord while read() is active.
                releaseRecord(current)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun createInitializedRecord(frameSamples: Int): Pair<AudioRecord, RecordFormat> {
        val candidates = listOf(
            RecordFormat(16_000, AudioFormat.CHANNEL_IN_MONO, 1),
            RecordFormat(48_000, AudioFormat.CHANNEL_IN_MONO, 1),
            RecordFormat(44_100, AudioFormat.CHANNEL_IN_MONO, 1),
            RecordFormat(48_000, AudioFormat.CHANNEL_IN_STEREO, 2),
            RecordFormat(44_100, AudioFormat.CHANNEL_IN_STEREO, 2)
        )
        var lastError: Exception? = null
        for (format in candidates) {
            val minBuffer = AudioRecord.getMinBufferSize(
                format.sampleRate,
                format.channelMask,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) continue
            val framesAtSourceRate = ceil(frameSamples * format.sampleRate / 16_000.0).toInt()
            val requested = max(minBuffer, framesAtSourceRate * format.channelCount * 2 * 4)
            try {
                val candidate = createAudioRecord(format, requested)
                if (candidate.state == AudioRecord.STATE_INITIALIZED) return candidate to format
                candidate.release()
            } catch (e: SecurityException) {
                throw SecurityException("缺少录音权限或系统阻止当前音频采集", e)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException("当前设备不支持可用的音频采集参数", lastError)
    }

    private fun downmix(input: ShortArray, count: Int, channels: Int): ShortArray {
        val frames = count / channels
        if (channels == 1) return input.copyOf(frames)
        return ShortArray(frames) { frame ->
            var total = 0L
            val offset = frame * channels
            for (channel in 0 until channels) total += input[offset + channel].toLong()
            (total / channels).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun makeFrame(samples: ShortArray, timestampMs: Long): AudioFrame {
        var squareTotal = 0.0
        var allZero = true
        samples.forEach { sample ->
            if (sample.toInt() != 0) allZero = false
            squareTotal += sample.toDouble() * sample.toDouble()
        }
        // AudioFrame and the endpoint thresholds use PCM sample amplitudes (0..32768),
        // so keep RMS in the same unit instead of normalizing it to 0..1 here.
        val rms = if (samples.isEmpty()) 0f else sqrt(squareTotal / samples.size).toFloat()
        return AudioFrame(samples, timestampMs, rms, allZero)
    }

    private fun releaseRecord(record: AudioRecord) {
        runCatching {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
        }
        runCatching { record.release() }
    }

    private fun scheduleStop(record: AudioRecord) {
        // stop() is scheduled off the caller thread. The openStream coroutine owns
        // release() and performs it from finally after the blocking read has returned.
        runCatching {
            SHARED_STOP_EXECUTOR.execute {
                synchronized(lifecycleLock) {
                    if (activeRecord.get() === record && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        runCatching { record.stop() }
                    }
                }
            }
        }
    }

    final override fun releaseAll() {
        val record = synchronized(lifecycleLock) {
            if (!releaseRequested.compareAndSet(false, true)) return
            activeRecord.get() ?: return
        }
        scheduleStop(record)
    }

    private companion object {
        const val TARGET_SAMPLE_RATE = 16_000L
        val SHARED_STOP_EXECUTOR = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "FloatyAudioStop").apply { isDaemon = true }
        }
    }
}
