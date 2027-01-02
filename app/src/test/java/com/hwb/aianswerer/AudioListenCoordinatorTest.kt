package com.hwb.aianswerer

import com.hwb.aianswerer.api.asr.AsrEngine
import com.hwb.aianswerer.api.asr.AsrHttpException
import com.hwb.aianswerer.api.asr.AsrResult
import com.hwb.aianswerer.capture.audio.AudioCaptureBackend
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.models.AudioFrame
import com.hwb.aianswerer.models.AudioHealthState
import com.hwb.aianswerer.models.AudioSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioListenCoordinatorTest {
    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `manual submit reports timeout if cloud ASR never drains its queue`() = runTest {
        val asrStarted = CompletableDeferred<Unit>()
        val errors = mutableListOf<String>()
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(9_000) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    asrStarted.complete(Unit)
                    awaitCancellation()
                }
                override fun release() = Unit
            },
            callbacks = callbacks(onErrorMessage = { errors.add(it) }),
            submitTimeoutMs = 500L
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        asrStarted.await()
        val submission = coordinator.submitCurrentContext()
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()

        assertTrue(submission.isCompleted)
        assertEquals(listOf("音频提交等待超时，请重试"), errors)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `rolling transcript expires according to injected monotonic clock`() = runTest {
        var clockMs = 10_000L
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(10_000) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.success(AsrResult("recent transcript", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                override fun release() = Unit
            },
            callbacks = callbacks(),
            maxAgeMs = 1_000L,
            nowMs = { clockMs }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        assertEquals("recent transcript", coordinator.currentTranscript())

        clockMs += 1_001L
        assertEquals("", coordinator.currentTranscript())
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `slow ASR does not block frame health updates when segment queue fills`() = runTest {
        val asrStarted = CompletableDeferred<Unit>()
        var healthFrameCount = 0
        val segmentCount = 10
        val activeFramesPerSegment = 5
        val silenceFramesPerSegment = 20
        val framesPerSegment = activeFramesPerSegment + silenceFramesPerSegment
        val backend = object : AudioCaptureBackend {
            override val sourceType = AudioSourceType.MICROPHONE
            override val isReady = true

            override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
                var timestampMs = 0L
                repeat(segmentCount) {
                    repeat(activeFramesPerSegment) {
                        emit(AudioFrame(ShortArray(frameSamples) { 1_000 }, timestampMs))
                        timestampMs += 32L
                    }
                    repeat(silenceFramesPerSegment) {
                        emit(AudioFrame(ShortArray(frameSamples), timestampMs))
                        timestampMs += 32L
                    }
                }
                awaitCancellation()
            }

            override fun releaseAll() = Unit
        }
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { backend },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    asrStarted.complete(Unit)
                    awaitCancellation()
                }
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) {
                    healthFrameCount++
                }
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        asrStarted.await()

        assertEquals(segmentCount * framesPerSegment, healthFrameCount)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stop cancels old worker and restart only publishes current session transcript`() = runTest {
        val firstTranscriptionStarted = CompletableDeferred<Unit>()
        val firstTranscriptionCancelled = CompletableDeferred<Unit>()
        val transcriptUpdates = mutableListOf<String>()
        val segmentUpdates = mutableListOf<String>()
        val engine = object : AsrEngine {
            override val mode = AsrEngineMode.CLOUD_OPENAI
            override val isReady = true

            override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                return when (pcm16k.first().toInt()) {
                    1_000 -> {
                        firstTranscriptionStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } catch (cancelled: CancellationException) {
                            firstTranscriptionCancelled.complete(Unit)
                            throw cancelled
                        }
                    }
                    2_000 -> Result.success(
                        AsrResult("fresh", "en", 1L, AsrEngineMode.CLOUD_OPENAI)
                    )
                    else -> Result.failure(IllegalStateException("Unexpected test audio"))
                }
            }

            override fun release() = Unit
        }
        var backendIndex = 0
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = {
                val marker = if (backendIndex++ == 0) 1_000 else 2_000
                FakeBackend(marker)
            },
            engine = engine,
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) {
                    transcriptUpdates += text
                }
                override fun onTranscriptSegment(text: String) {
                    segmentUpdates += text
                }
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        firstTranscriptionStarted.await()

        coordinator.stop()
        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()

        firstTranscriptionCancelled.await()
        assertEquals(listOf("fresh"), transcriptUpdates)
        assertEquals(listOf("fresh"), segmentUpdates)
        assertEquals("fresh", coordinator.currentTranscript())
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `natural capture completion still drains accepted segments`() = runTest {
        val transcriptUpdates = mutableListOf<String>()
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(3_000, holdOpen = false) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.success(AsrResult("completed", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) {
                    transcriptUpdates += text
                }
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()

        assertEquals("completed", coordinator.currentTranscript())
        assertEquals(listOf("completed"), transcriptUpdates)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `restart clears rolling context from previous successful session`() = runTest {
        val transcriptUpdates = mutableListOf<String>()
        var backendIndex = 0
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = {
                FakeBackend(if (backendIndex++ == 0) 4_000 else 5_000)
            },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    val text = if (pcm16k.first().toInt() == 4_000) "previous" else "current"
                    return Result.success(AsrResult(text, "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                }
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) {
                    transcriptUpdates += text
                }
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        assertEquals("previous", coordinator.currentTranscript())

        coordinator.stop()
        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        assertEquals("", coordinator.currentTranscript())
        runCurrent()

        assertEquals("current", coordinator.currentTranscript())
        assertEquals(listOf("previous", "current"), transcriptUpdates)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `natural stream completion flushes trailing active speech and notifies backend release`() = runTest {
        val transcriptUpdates = mutableListOf<String>()
        val releasedBackends = mutableListOf<AudioCaptureBackend>()
        val trailingOnlyBackend = object : AudioCaptureBackend {
            override val sourceType = AudioSourceType.PLAYBACK_CAPTURE
            override val isReady = true

            override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
                // 6 active frames (192 ms) with no trailing silence before stream closes
                repeat(6) { index ->
                    emit(AudioFrame(ShortArray(frameSamples) { 2_500 }, index * 32L))
                }
            }

            override fun releaseAll() = Unit
        }
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { trailingOnlyBackend },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.success(AsrResult("trailing utterance", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                override fun release() = Unit
            },
            onBackendReleased = { releasedBackends += it },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) {
                    transcriptUpdates += text
                }
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.PLAYBACK_CAPTURE))
        runCurrent()

        assertEquals(listOf("trailing utterance"), transcriptUpdates)
        assertEquals("trailing utterance", coordinator.currentTranscript())
        assertTrue(trailingOnlyBackend in releasedBackends)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `backpressure drops oldest queued segment and preserves newest live speech`() = runTest {
        val releaseFirst = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val transcribedMarkers = mutableListOf<Int>()
        val backend = object : AudioCaptureBackend {
            override val sourceType = AudioSourceType.MICROPHONE
            override val isReady = true
            override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
                var ts = 0L
                suspend fun emitSegment(marker: Short) {
                    repeat(5) {
                        emit(AudioFrame(ShortArray(frameSamples) { marker }, ts))
                        ts += 32L
                    }
                    repeat(20) {
                        emit(AudioFrame(ShortArray(frameSamples), ts))
                        ts += 32L
                    }
                }
                emitSegment(1_000)
                firstStarted.await()
                for (segmentIndex in 2..12) {
                    emitSegment((segmentIndex * 1_000).toShort())
                }
                awaitCancellation()
            }
            override fun releaseAll() = Unit
        }
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { backend },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    val marker = pcm16k.first { it.toInt() != 0 }.toInt()
                    if (marker == 1_000) {
                        firstStarted.complete(Unit)
                        releaseFirst.await()
                    }
                    transcribedMarkers += marker
                    return Result.success(AsrResult("seg-$marker", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                }
                override fun release() = Unit
            },
            callbacks = callbacks()
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        firstStarted.await()
        releaseFirst.complete(Unit)
        runCurrent()

        assertTrue("First in-flight segment (1000) completes", 1_000 in transcribedMarkers)
        assertTrue("Newest live segment (12000) must be preserved", 12_000 in transcribedMarkers)
        assertTrue("Stale overflowed segment (2000) should have been dropped", 2_000 !in transcribedMarkers)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `fatal auth error stops listening immediately to prevent error storm`() = runTest {
        val errors = mutableListOf<String>()
        val listeningStates = mutableListOf<Boolean>()
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(1_000) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.failure(AsrHttpException(401, "Unauthorized"))
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) { listeningStates += listening }
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) { errors += message }
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()

        assertTrue("Coordinator must stop after 401 auth failure", !coordinator.isListening)
        assertEquals(listOf(true, false), listeningStates)
        assertTrue(errors.last().contains("鉴权失败"))
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `repeated ASR failures trigger circuit breaker and stop listening`() = runTest {
        val errors = mutableListOf<String>()
        val backend = object : AudioCaptureBackend {
            override val sourceType = AudioSourceType.MICROPHONE
            override val isReady = true
            override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
                var ts = 0L
                repeat(4) {
                    repeat(5) {
                        emit(AudioFrame(ShortArray(frameSamples) { 2_000 }, ts))
                        ts += 32L
                    }
                    repeat(20) {
                        emit(AudioFrame(ShortArray(frameSamples), ts))
                        ts += 32L
                    }
                }
                awaitCancellation()
            }
            override fun releaseAll() = Unit
        }
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { backend },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.failure(IllegalStateException("timeout"))
                override fun release() = Unit
            },
            maxConsecutiveErrors = 2,
            callbacks = callbacks(onErrorMessage = { errors += it })
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()

        assertTrue("Coordinator must stop after reaching consecutive error limit", !coordinator.isListening)
        assertEquals(2, errors.size)
        assertTrue(errors.last().contains("连续失败"))
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stopAndSubmit releases backend immediately, flushes trailing speech, and submits full context`() = runTest {
        val firstAsrStarted = CompletableDeferred<Unit>()
        val releaseFirstAsr = CompletableDeferred<Unit>()
        val trailingEmitted = CompletableDeferred<Unit>()
        val listeningEvents = mutableListOf<Boolean>()
        val finalizingEvents = mutableListOf<Boolean>()
        val submitted = mutableListOf<String>()
        var releaseCount = 0

        val backend = object : AudioCaptureBackend {
            override val sourceType = AudioSourceType.MICROPHONE
            override val isReady = true
            override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
                var ts = 0L
                // Segment 1 (completed by silence)
                repeat(6) {
                    emit(AudioFrame(ShortArray(frameSamples) { 1_000 }, ts))
                    ts += 32L
                }
                repeat(22) {
                    emit(AudioFrame(ShortArray(frameSamples), ts))
                    ts += 32L
                }
                firstAsrStarted.await()
                // Segment 2 (trailing speech with no end silence yet)
                repeat(6) {
                    emit(AudioFrame(ShortArray(frameSamples) { 2_000 }, ts))
                    ts += 32L
                }
                trailingEmitted.complete(Unit)
                awaitCancellation()
            }
            override fun releaseAll() {
                releaseCount++
            }
        }
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { backend },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    val marker = pcm16k.first { it.toInt() != 0 }.toInt()
                    if (marker == 1_000) {
                        firstAsrStarted.complete(Unit)
                        releaseFirstAsr.await()
                        return Result.success(AsrResult("first part", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                    }
                    return Result.success(AsrResult("second part", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                }
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) { listeningEvents += listening }
                override fun onFinalizingChanged(finalizing: Boolean) { finalizingEvents += finalizing }
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) { submitted += context }
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        trailingEmitted.await()

        val submitJob = coordinator.stopAndSubmit()
        // Capture hardware must be stopped immediately before ASR finishes draining
        assertEquals(false, coordinator.isListening)
        assertEquals(true, coordinator.isFinalizing)
        assertEquals(1, releaseCount)
        assertEquals(listOf(true, false), listeningEvents)
        assertEquals(listOf(true), finalizingEvents)

        releaseFirstAsr.complete(Unit)
        runCurrent()

        assertTrue(submitJob.isCompleted)
        assertEquals(false, coordinator.isFinalizing)
        assertEquals(1, releaseCount)
        assertEquals(listOf(true, false), finalizingEvents)
        assertEquals(listOf("first part second part"), submitted)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stopAndSubmit invokes onEmpty when afterSequence already covered all speech`() = runTest {
        val submitted = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var emptyCalled = 0
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(1_500) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.success(AsrResult("already answered", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) { errors += message }
                override fun onQuestionReady(context: String) { submitted += context }
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        val seq = coordinator.transcriptAfter(0L).throughSequence

        val job = coordinator.stopAndSubmit(
            afterSequence = seq,
            notifyEmpty = false,
            onEmpty = { emptyCalled++ }
        )
        runCurrent()

        assertTrue(job.isCompleted)
        assertTrue(submitted.isEmpty())
        assertTrue(errors.isEmpty())
        assertEquals(1, emptyCalled)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stop cancels active stopAndSubmit finalization cleanly without submitting`() = runTest {
        val asrStarted = CompletableDeferred<Unit>()
        val finalizingEvents = mutableListOf<Boolean>()
        val submitted = mutableListOf<String>()
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(2_000) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    asrStarted.complete(Unit)
                    awaitCancellation()
                }
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onFinalizingChanged(finalizing: Boolean) { finalizingEvents += finalizing }
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) { submitted += context }
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        asrStarted.await()

        val submitJob = coordinator.stopAndSubmit()
        assertTrue(coordinator.isFinalizing)
        coordinator.stop()
        runCurrent()

        assertTrue(submitJob.isCancelled)
        assertEquals(false, coordinator.isFinalizing)
        assertEquals(listOf(true, false), finalizingEvents)
        assertTrue(submitted.isEmpty())
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stopAndSubmit times out and cancels hung ASR worker`() = runTest {
        val asrStarted = CompletableDeferred<Unit>()
        val asrCancelled = CompletableDeferred<Unit>()
        val errors = mutableListOf<String>()
        val finalizingEvents = mutableListOf<Boolean>()
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(3_000) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> {
                    asrStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        asrCancelled.complete(Unit)
                        throw e
                    }
                }
                override fun release() = Unit
            },
            submitTimeoutMs = 500L,
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onFinalizingChanged(finalizing: Boolean) { finalizingEvents += finalizing }
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) { errors += message }
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()
        asrStarted.await()

        val submitJob = coordinator.stopAndSubmit()
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()

        assertTrue(submitJob.isCompleted)
        asrCancelled.await()
        assertEquals(false, coordinator.isFinalizing)
        assertEquals(listOf(true, false), finalizingEvents)
        assertEquals(listOf("音频提交等待超时，请重试"), errors)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stopAndSubmit preserves ASR failure instead of overwriting with noTranscript`() = runTest {
        val errors = mutableListOf<String>()
        val submitted = mutableListOf<String>()
        val coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { FakeBackend(4_000) },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.failure(IllegalStateException("HTTP 500 server error"))
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) = Unit
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) { errors += message }
                override fun onQuestionReady(context: String) { submitted += context }
            }
        )

        assertTrue(coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()

        val submitJob = coordinator.stopAndSubmit()
        runCurrent()

        assertTrue(submitJob.isCompleted)
        assertTrue(submitted.isEmpty())
        assertEquals(listOf("HTTP 500 server error"), errors)
        coordinator.release()
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `start aborts cleanly if onListeningChanged synchronously calls stop`() = runTest {
        var streamOpened = false
        val backend = object : AudioCaptureBackend {
            override val sourceType = AudioSourceType.MICROPHONE
            override val isReady = true
            override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
                streamOpened = true
            }
            override fun releaseAll() = Unit
        }
        lateinit var coordinator: AudioListenCoordinator
        coordinator = AudioListenCoordinator(
            scope = backgroundScope,
            createBackend = { backend },
            engine = object : AsrEngine {
                override val mode = AsrEngineMode.CLOUD_OPENAI
                override val isReady = true
                override suspend fun transcribe(pcm16k: ShortArray, languageHint: String?): Result<AsrResult> =
                    Result.success(AsrResult("unused", "en", 1L, AsrEngineMode.CLOUD_OPENAI))
                override fun release() = Unit
            },
            callbacks = object : AudioListenCoordinator.Callbacks {
                override fun onListeningChanged(listening: Boolean) {
                    if (listening) coordinator.stop()
                }
                override fun onHealthChanged(state: AudioHealthState) = Unit
                override fun onTranscriptChanged(text: String) = Unit
                override fun onError(message: String) = Unit
                override fun onQuestionReady(context: String) = Unit
            }
        )

        assertEquals(false, coordinator.start(AudioSourceType.MICROPHONE))
        runCurrent()

        assertEquals(false, coordinator.isListening)
        assertEquals(false, streamOpened)
        coordinator.release()
    }

    private class FakeBackend(
        private val marker: Int,
        private val holdOpen: Boolean = true
    ) : AudioCaptureBackend {
        override val sourceType = AudioSourceType.MICROPHONE
        override val isReady = true

        override fun openStream(frameSamples: Int): Flow<AudioFrame> = flow {
            repeat(26) { index ->
                val samples = if (index < 6) ShortArray(frameSamples) { marker.toShort() }
                else ShortArray(frameSamples)
                emit(AudioFrame(samples, index * 32L))
            }
            if (holdOpen) awaitCancellation()
        }

        override fun releaseAll() = Unit
    }

    private fun callbacks(onErrorMessage: (String) -> Unit = {}): AudioListenCoordinator.Callbacks =
        object : AudioListenCoordinator.Callbacks {
            override fun onListeningChanged(listening: Boolean) = Unit
            override fun onHealthChanged(state: AudioHealthState) = Unit
            override fun onTranscriptChanged(text: String) = Unit
            override fun onError(message: String) = onErrorMessage(message)
            override fun onQuestionReady(context: String) = Unit
        }
}
