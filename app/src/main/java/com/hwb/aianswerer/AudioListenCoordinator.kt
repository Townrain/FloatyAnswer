package com.hwb.aianswerer

import android.os.SystemClock
import com.hwb.aianswerer.api.asr.AsrEngine
import com.hwb.aianswerer.api.asr.AsrHttpException
import com.hwb.aianswerer.capture.audio.AudioCaptureBackend
import com.hwb.aianswerer.capture.audio.AudioSignalMonitor
import com.hwb.aianswerer.capture.audio.SilenceVadSegmenter
import com.hwb.aianswerer.models.AudioHealthState
import com.hwb.aianswerer.models.AudioSourceType
import com.hwb.aianswerer.models.SpeechSegment
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Coordinates live audio capture, endpointing, transcription, and rolling context. */
class AudioListenCoordinator(
    private val scope: CoroutineScope,
    private val createBackend: (AudioSourceType) -> AudioCaptureBackend?,
    private val engine: AsrEngine,
    private val callbacks: Callbacks,
    private val maxAgeMs: Long = 45_000L,
    private val maxChars: Int = 800,
    private val languageHint: () -> String? = { null },
    private val submitTimeoutMs: Long = 30_000L,
    private val minSpeechDurationMs: Long = SilenceVadSegmenter.DEFAULT_MIN_SPEECH_DURATION_MS,
    private val maxConsecutiveErrors: Int = DEFAULT_MAX_CONSECUTIVE_ERRORS,
    private val onBackendReleased: (AudioCaptureBackend) -> Unit = {},
    private val messages: Messages = Messages(),
    private val nowMs: () -> Long = SystemClock::elapsedRealtime
) {
    data class Messages(
        val engineUnavailable: String = "ASR 配置不完整或当前引擎不可用",
        val sourceUnavailable: String = "当前音频来源尚未授权或不可用",
        val captureFailed: String = "音频采集失败",
        val notListening: String = "请先开启语音监听",
        val noTranscript: String = "尚未识别到语音内容",
        val submitFailed: String = "音频提交失败",
        val transcribeFailed: String = "语音转写失败",
        val authFailedStopped: String = "ASR 鉴权失败，已自动停止监听，请检查 API Key",
        val consecutiveErrorsStopped: String = "ASR 连续失败，已自动停止监听，请检查网络与服务配置"
    )

    interface Callbacks {
        fun onListeningChanged(listening: Boolean)
        fun onHealthChanged(state: AudioHealthState)
        fun onTranscriptChanged(text: String)
        fun onTranscriptSegment(text: String) = Unit
        fun onError(message: String)
        fun onSubmitTimeout() = onError("音频提交等待超时，请重试")
        fun onQuestionReady(context: String)
    }

    private sealed interface WorkItem {
        data class Segment(val value: SpeechSegment) : WorkItem
        data class Barrier(val done: CompletableDeferred<Unit>) : WorkItem
    }

    /**
     * Bounded work queue that drops the OLDEST pending [WorkItem.Segment] on backpressure so
     * live speech stays fresh while never dropping [WorkItem.Barrier] markers.
     */
    private class BoundedWorkQueue(private val maxPendingSegments: Int) {
        private val lock = Any()
        private val items = ArrayDeque<WorkItem>()
        private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
        private var closed = false
        private var pendingSegmentCount = 0

        fun enqueueSegment(segment: SpeechSegment): Boolean {
            var droppedOldest = false
            synchronized(lock) {
                if (closed) return false
                while (pendingSegmentCount >= maxPendingSegments) {
                    val idx = items.indexOfFirst { it is WorkItem.Segment }
                    if (idx < 0) break
                    items.removeAt(idx)
                    pendingSegmentCount--
                    droppedOldest = true
                }
                items.addLast(WorkItem.Segment(segment))
                pendingSegmentCount++
            }
            if (droppedOldest) {
                AppLog.w("AudioListen", "ASR queue full (cap=$maxPendingSegments); dropped oldest segment to preserve live speech")
            }
            wakeSignal.trySend(Unit)
            return true
        }

        fun enqueueBarrier(barrier: CompletableDeferred<Unit>): Boolean {
            synchronized(lock) {
                if (closed) return false
                items.addLast(WorkItem.Barrier(barrier))
            }
            wakeSignal.trySend(Unit)
            return true
        }

        fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
            }
            wakeSignal.trySend(Unit)
            wakeSignal.close()
        }

        suspend fun drain(consumer: suspend (WorkItem) -> Unit) {
            while (true) {
                val next = synchronized(lock) {
                    if (items.isNotEmpty()) {
                        val item = items.removeFirst()
                        if (item is WorkItem.Segment) pendingSegmentCount--
                        item
                    } else if (closed) {
                        return
                    } else {
                        null
                    }
                }
                if (next != null) {
                    consumer(next)
                } else {
                    val received = wakeSignal.receiveCatching()
                    if (received.isClosed) {
                        // Drain any items enqueued right before close()
                        while (true) {
                            val remaining = synchronized(lock) {
                                if (items.isNotEmpty()) {
                                    val item = items.removeFirst()
                                    if (item is WorkItem.Segment) pendingSegmentCount--
                                    item
                                } else null
                            } ?: return
                            consumer(remaining)
                        }
                    }
                }
            }
        }
    }

    private data class TranscriptEntry(val sequence: Long, val timestampMs: Long, val text: String)
    internal data class TranscriptDelta(val text: String, val throughSequence: Long)

    private val captureStateLock = Any()
    private val transcribeLock = Mutex()
    private val historyLock = Any()
    private val history = ArrayDeque<TranscriptEntry>()
    private var transcriptSequence = 0L
    private var consecutiveAsrErrors = 0
    private val signalMonitor = AudioSignalMonitor()
    private var segmenter = SilenceVadSegmenter(minSpeechDurationMs = minSpeechDurationMs)
    private var backend: AudioCaptureBackend? = null
    private var queue: BoundedWorkQueue? = null
    private var captureJob: Job? = null
    private var workerJob: Job? = null
    private var submitJob: Job? = null
    @Volatile
    private var sessionGeneration: Long = 0L

    @Volatile
    var isListening: Boolean = false
        private set

    fun start(source: AudioSourceType): Boolean {
        if (isListening) return true
        // A naturally completed capture can leave its worker finishing a request. Dispose of
        // that session before a new one is created, even when the user did not press Stop.
        stop()
        if (!engine.isReady) {
            callbacks.onError(messages.engineUnavailable)
            return false
        }
        val nextBackend = createBackend(source)
        if (nextBackend == null) {
            callbacks.onError(messages.sourceUnavailable)
            return false
        }

        synchronized(historyLock) { history.clear() }
        consecutiveAsrErrors = 0
        val session = ++sessionGeneration
        val nextQueue = BoundedWorkQueue(maxPendingSegments = MAX_PENDING_SEGMENTS)
        synchronized(captureStateLock) {
            segmenter = SilenceVadSegmenter(minSpeechDurationMs = minSpeechDurationMs)
            signalMonitor.reset()
        }
        backend = nextBackend
        queue = nextQueue
        isListening = true
        callbacks.onListeningChanged(true)

        workerJob = scope.launch {
            nextQueue.drain { item ->
                when (item) {
                    is WorkItem.Segment -> transcribeSegment(item.value, session)
                    is WorkItem.Barrier -> item.done.complete(Unit)
                }
            }
        }
        captureJob = scope.launch {
            var completedNormally = false
            try {
                nextBackend.openStream().collect { frame ->
                    if (!isCurrentSession(session)) return@collect
                    val health: AudioHealthState
                    val segment: SpeechSegment?
                    synchronized(captureStateLock) {
                        if (!isCurrentSession(session)) return@collect
                        health = signalMonitor.observe(frame)
                        segment = segmenter.acceptFrame(frame)
                    }
                    callbacks.onHealthChanged(health)
                    if (segment != null && isCurrentSession(session)) {
                        // The capture/AudioRecord collector must never wait for a cloud ASR
                        // worker. On backpressure, BoundedWorkQueue drops the oldest stale
                        // segment so the newest live speech is preserved.
                        nextQueue.enqueueSegment(segment)
                    }
                }
                completedNormally = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrentSession(session)) callbacks.onError(e.message ?: messages.captureFailed)
            } finally {
                if (completedNormally && isCurrentSession(session)) {
                    val trailing = synchronized(captureStateLock) {
                        if (isCurrentSession(session)) segmenter.flush() else null
                    }
                    if (trailing != null) nextQueue.enqueueSegment(trailing)
                }
                nextQueue.close()
                releaseBackend(nextBackend)
                if (backend === nextBackend && isCurrentSession(session)) {
                    backend = null
                    isListening = false
                    callbacks.onListeningChanged(false)
                }
            }
        }
        return true
    }

    fun stop() {
        if (!isListening && captureJob == null && workerJob == null && submitJob == null && backend == null) return
        // Invalidate callbacks/results before cancellation, since a backend or ASR implementation
        // may finish concurrently with stop() or even return after its coroutine was cancelled.
        sessionGeneration += 1
        consecutiveAsrErrors = 0
        val wasListening = isListening
        val activeCapture = captureJob
        val activeWorker = workerJob
        val activeSubmit = submitJob
        val activeBackend = backend
        val activeQueue = queue
        isListening = false
        captureJob = null
        workerJob = null
        submitJob = null
        backend = null
        queue = null
        activeCapture?.cancel()
        activeWorker?.cancel()
        activeSubmit?.cancel()
        activeQueue?.close()
        if (activeBackend != null) releaseBackend(activeBackend)
        synchronized(captureStateLock) {
            segmenter.release()
            signalMonitor.reset()
        }
        if (wasListening) callbacks.onListeningChanged(false)
    }

    /** Flushes the current utterance and returns the recent transcript for manual answering. */
    fun submitCurrentContext(): Job {
        require(submitTimeoutMs > 0L) { "submitTimeoutMs must be positive" }
        val session = sessionGeneration
        val submission = scope.launch(start = CoroutineStart.LAZY) {
            if (sessionGeneration != session) return@launch
            if (!isListening) {
                callbacks.onError(messages.notListening)
                return@launch
            }
            val currentQueue = queue ?: return@launch
            try {
                withTimeout(submitTimeoutMs) {
                    val trailing = synchronized(captureStateLock) {
                        if (isCurrentSession(session)) segmenter.flush() else null
                    }
                    if (!isCurrentSession(session)) return@withTimeout
                    if (trailing != null && !currentQueue.enqueueSegment(trailing)) {
                        throw ClosedSendChannelException("Work queue closed")
                    }
                    val barrier = CompletableDeferred<Unit>()
                    if (!currentQueue.enqueueBarrier(barrier)) {
                        throw ClosedSendChannelException("Work queue closed")
                    }
                    barrier.await()
                    if (!isCurrentSession(session)) return@withTimeout
                    val context = buildContext()
                    if (context.isBlank()) {
                        callbacks.onError(messages.noTranscript)
                        return@withTimeout
                    }
                    callbacks.onQuestionReady(context)
                }
            } catch (e: TimeoutCancellationException) {
                if (isCurrentSession(session)) callbacks.onSubmitTimeout()
            } catch (e: ClosedSendChannelException) {
                if (isCurrentSession(session)) callbacks.onError(messages.submitFailed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrentSession(session)) callbacks.onError(e.message ?: messages.submitFailed)
            }
        }
        submitJob?.cancel()
        submitJob = submission
        submission.invokeOnCompletion {
            if (submitJob === submission) submitJob = null
        }
        submission.start()
        return submission
    }

    fun currentTranscript(): String = buildContext()

    /** Reads only unsubmitted transcriptions, subject to the same rolling window as manual asks. */
    internal fun transcriptAfter(sequence: Long): TranscriptDelta = synchronized(historyLock) {
        trimHistoryLocked()
        val text = history.asSequence().filter { it.sequence > sequence }
            .joinToString(" ") { it.text }.takeLast(maxChars)
        TranscriptDelta(text, transcriptSequence)
    }

    fun release() {
        stop()
        engine.release()
    }

    private fun releaseBackend(target: AudioCaptureBackend) {
        target.releaseAll()
        onBackendReleased(target)
    }

    private suspend fun transcribeSegment(segment: SpeechSegment, session: Long) {
        transcribeLock.withLock {
            if (!isCurrentGeneration(session)) return
            val result = try {
                engine.transcribe(segment.pcm16k, languageHint()).also {
                    // Some clients wrap cancellation as Result.failure or ignore it. Never allow
                    // a result from an invalidated session to enter the rolling context.
                    currentCoroutineContext().ensureActive()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (!isCurrentGeneration(session)) return
            result.fold(
                onSuccess = { transcribed ->
                    consecutiveAsrErrors = 0
                    val text = transcribed.text.trim()
                    if (text.isNotEmpty() && isCurrentGeneration(session)) {
                        synchronized(historyLock) {
                            if (isCurrentGeneration(session)) {
                                history.addLast(TranscriptEntry(++transcriptSequence, nowMs(), text))
                                trimHistoryLocked()
                            }
                        }
                        if (isCurrentGeneration(session)) {
                            callbacks.onTranscriptChanged(buildContext())
                            if (isCurrentGeneration(session)) callbacks.onTranscriptSegment(text)
                        }
                    }
                },
                onFailure = { error ->
                    if (!isCurrentGeneration(session)) return
                    val isFatalAuth = error is AsrHttpException &&
                        (error.statusCode == 401 || error.statusCode == 403)
                    if (isFatalAuth) {
                        callbacks.onError(messages.authFailedStopped)
                        stop()
                        return
                    }
                    consecutiveAsrErrors += 1
                    if (maxConsecutiveErrors > 0 && consecutiveAsrErrors >= maxConsecutiveErrors) {
                        callbacks.onError(messages.consecutiveErrorsStopped)
                        stop()
                    } else {
                        callbacks.onError(error.message ?: messages.transcribeFailed)
                    }
                }
            )
        }
    }

    private fun isCurrentSession(session: Long): Boolean = sessionGeneration == session && isListening

    private fun isCurrentGeneration(session: Long): Boolean = sessionGeneration == session

    private fun buildContext(): String = synchronized(historyLock) {
        trimHistoryLocked()
        history.joinToString(" ") { it.text }.takeLast(maxChars)
    }

    private fun trimHistoryLocked() {
        val cutoff = nowMs() - maxAgeMs
        while (history.isNotEmpty() && history.first().timestampMs < cutoff) history.removeFirst()
        var remaining = maxChars
        val retained = ArrayDeque<TranscriptEntry>()
        for (entry in history.toList().asReversed()) {
            if (remaining <= 0) break
            val text = entry.text.takeLast(remaining)
            retained.addFirst(entry.copy(text = text))
            remaining -= text.length + 1
        }
        history.clear()
        history.addAll(retained)
    }

    companion object {
        private const val MAX_PENDING_SEGMENTS = 8
        const val DEFAULT_MAX_CONSECUTIVE_ERRORS = 5
    }
}
