package com.hwb.aianswerer.overlay

import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.config.ConfigStorage
import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class StealthProtectionSelfTestTest {

    private class ArrayPixelSource(
        override val width: Int,
        override val height: Int,
        fillArgb: Int
    ) : PixelSource {
        private val pixels = IntArray(width * height) { fillArgb }

        override fun pixelAt(x: Int, y: Int): Int = pixels[y * width + x]

        fun setPixel(x: Int, y: Int, argb: Int) {
            if (x in 0 until width && y in 0 until height) {
                pixels[y * width + x] = argb
            }
        }

        fun fillRect(left: Int, top: Int, right: Int, bottom: Int, argb: Int) {
            for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(height)) {
                for (x in left.coerceAtLeast(0) until right.coerceAtMost(width)) {
                    pixels[y * width + x] = argb
                }
            }
        }
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private val pureBlue = argb(0, 0, 255)
    private val pureBlack = argb(0, 0, 0)
    private val pureRed = argb(255, 0, 0)
    private val pureWhite = argb(255, 255, 255)

    private fun makeFrame(
        centerColor: Int,
        referenceColor: Int = pureBlue,
        width: Int = 200,
        height: Int = 200
    ): ArrayPixelSource {
        val src = ArrayPixelSource(width, height, pureWhite)
        // 蓝色参考区域覆盖 [20, 180) x [40, 160)
        src.fillRect(20, 40, 180, 160, referenceColor)
        // 中心标记区域覆盖 [80, 120) x [80, 120)
        src.fillRect(80, 80, 120, 120, centerColor)
        return src
    }

    private val standardSamplePoints = StealthSamplePoints(
        referenceX = 45,
        referenceY = 100,
        centerX = 100,
        centerY = 100,
        displayWidth = 200,
        displayHeight = 200,
        gridStepPx = 4
    )

    // ── StealthFrameClassifier ──

    @Test
    fun `classifier detects omitted, masked, and exposed verdicts accurately`() {
        assertEquals(
            StealthVerdict.OMITTED_NO_BLACK_BOX,
            StealthFrameClassifier.classify(makeFrame(centerColor = pureBlue), standardSamplePoints)
        )
        assertEquals(
            StealthVerdict.MASKED_BLACK_BOX,
            StealthFrameClassifier.classify(makeFrame(centerColor = pureBlack), standardSamplePoints)
        )
        assertEquals(
            StealthVerdict.EXPOSED_VISIBLE,
            StealthFrameClassifier.classify(makeFrame(centerColor = pureRed), standardSamplePoints)
        )
    }

    @Test
    fun `classifier returns inconclusive when reference region is not blue`() {
        listOf(pureWhite, pureBlack, pureRed, argb(0, 220, 0), argb(120, 120, 120)).forEach { badRef ->
            val verdict = StealthFrameClassifier.classify(
                makeFrame(centerColor = pureBlue, referenceColor = badRef),
                standardSamplePoints
            )
            assertEquals("Reference color $badRef must yield INCONCLUSIVE", StealthVerdict.INCONCLUSIVE, verdict)
        }
    }

    @Test
    fun `classifier returns inconclusive for blended or unknown center colors`() {
        val purpleBlend = argb(128, 0, 128)
        val darkGray = argb(65, 65, 65)
        assertEquals(
            StealthVerdict.INCONCLUSIVE,
            StealthFrameClassifier.classify(makeFrame(centerColor = purpleBlend), standardSamplePoints)
        )
        assertEquals(
            StealthVerdict.INCONCLUSIVE,
            StealthFrameClassifier.classify(makeFrame(centerColor = darkGray), standardSamplePoints)
        )
        assertEquals(
            StealthVerdict.INCONCLUSIVE,
            StealthFrameClassifier.classify(makeFrame(centerColor = pureWhite), standardSamplePoints)
        )
    }

    @Test
    fun `classifier tolerates night-light warm tint and compression noise`() {
        val warmBlue = argb(55, 65, 205)     // b=205 > 150, b-r=150 > 80, b-g=140 > 80
        val warmRed = argb(215, 50, 40)      // r=215 > 150, r-b=175 > 80, r-g=165 > 80
        val noisyBlack = argb(32, 38, 45)    // all < 50

        assertEquals(
            StealthVerdict.OMITTED_NO_BLACK_BOX,
            StealthFrameClassifier.classify(makeFrame(centerColor = warmBlue, referenceColor = warmBlue), standardSamplePoints)
        )
        assertEquals(
            StealthVerdict.EXPOSED_VISIBLE,
            StealthFrameClassifier.classify(makeFrame(centerColor = warmRed, referenceColor = warmBlue), standardSamplePoints)
        )
        assertEquals(
            StealthVerdict.MASKED_BLACK_BOX,
            StealthFrameClassifier.classify(makeFrame(centerColor = noisyBlack, referenceColor = warmBlue), standardSamplePoints)
        )
    }

    @Test
    fun `classifier 3x3 grid majority voting handles minor noise and rejects split frames`() {
        val blueWithNoise = IntArray(9) { idx -> if (idx < 7) pureBlue else pureWhite }
        val redWithNoise = IntArray(9) { idx -> if (idx < 6) pureRed else argb(128, 128, 128) }
        assertEquals(
            StealthVerdict.EXPOSED_VISIBLE,
            StealthFrameClassifier.classifySamples(blueWithNoise, redWithNoise)
        )

        // 4 blue + 4 red + 1 gray: no strict majority (>= 5 of 9) -> INCONCLUSIVE
        val splitCenter = intArrayOf(
            pureBlue, pureBlue, pureBlue, pureBlue,
            pureRed, pureRed, pureRed, pureRed,
            argb(100, 100, 100)
        )
        assertEquals(
            StealthVerdict.INCONCLUSIVE,
            StealthFrameClassifier.classifySamples(blueWithNoise, splitCenter)
        )
    }

    @Test
    fun `classifier scales screen coordinates to downsampled capture frames`() {
        // Screen 1080x2400, captured bitmap scaled 0.5x -> 540x1200
        val bmp = ArrayPixelSource(540, 1200, pureWhite)
        bmp.fillRect(100, 400, 440, 800, pureBlue)
        bmp.fillRect(230, 560, 310, 640, pureBlack)

        val points = StealthSamplePoints(
            referenceX = 300,   // -> 150 in bitmap
            referenceY = 1200,  // -> 600 in bitmap
            centerX = 540,      // -> 270 in bitmap
            centerY = 1200,     // -> 600 in bitmap
            displayWidth = 1080,
            displayHeight = 2400,
            gridStepPx = 8
        )
        assertEquals(
            StealthVerdict.MASKED_BLACK_BOX,
            StealthFrameClassifier.classify(bmp, points)
        )
    }

    @Test
    fun `classifier safely returns inconclusive for out-of-bounds coordinates and invalid dimensions`() {
        val validSource = makeFrame(centerColor = pureBlue)
        val outOfBoundsCases = listOf(
            standardSamplePoints.copy(centerX = -1),
            standardSamplePoints.copy(centerY = 200),
            standardSamplePoints.copy(referenceX = 250),
            standardSamplePoints.copy(referenceY = -5),
            standardSamplePoints.copy(displayWidth = 0),
            standardSamplePoints.copy(displayHeight = -100)
        )
        outOfBoundsCases.forEach { pts ->
            assertEquals(
                "Out-of-bounds $pts must safely return INCONCLUSIVE",
                StealthVerdict.INCONCLUSIVE,
                StealthFrameClassifier.classify(validSource, pts)
            )
        }

        val emptySource = object : PixelSource {
            override val width: Int = 0
            override val height: Int = 100
            override fun pixelAt(x: Int, y: Int): Int = error("should not be called")
        }
        assertEquals(
            StealthVerdict.INCONCLUSIVE,
            StealthFrameClassifier.classify(emptySource, standardSamplePoints)
        )
    }

    // ── StealthSelfTestCache JSON & invalidation ──

    @Test
    fun `cache round-trips through JSON and invalidates on OS fingerprint or SDK change`() {
        val original = StealthSelfTestCache(
            verdict = StealthVerdict.API_UNSUPPORTED,
            channel = StealthProbeChannel.SHIZUKU,
            osFingerprint = "V14.0.9.0.TMCCNXM",
            sdkInt = 34,
            testedAtMs = 1_700_000_000_000L,
            detailReason = "NoSuchMethodException: setSkipScreenshot"
        )
        val parsed = StealthSelfTestCache.fromJson(original.toJson())
        assertEquals(original, parsed)
        assertNotNull(parsed)

        assertTrue(parsed!!.isValidFor("V14.0.9.0.TMCCNXM", 34))
        assertFalse(parsed.isValidFor("V14.0.10.0.TMCCNXM", 34))
        assertFalse(parsed.isValidFor("V14.0.9.0.TMCCNXM", 35))

        assertNull(StealthSelfTestCache.fromJson(null))
        assertNull(StealthSelfTestCache.fromJson(""))
        assertNull(StealthSelfTestCache.fromJson("{not-json"))
        assertNull(StealthSelfTestCache.fromJson("""{"verdict":"UNKNOWN","channel":"ROOT"}"""))
    }

    // ── StealthProtectionSelfTest.runPixelProbe ──

    private class FakeMarker(
        private val samplePoints: StealthSamplePoints? = StealthSamplePoints(45, 100, 100, 100, 200, 200, 4),
        private val applyResults: MutableList<String?> = mutableListOf(null)
    ) : StealthMarkerHandle {
        val applyCalls = AtomicInteger(0)
        val detachCalls = AtomicInteger(0)

        override suspend fun attachAndMeasure(): StealthSamplePoints? = samplePoints

        override fun applySkipScreenshot(): String? {
            val idx = applyCalls.getAndIncrement()
            return applyResults.getOrElse(idx) { applyResults.lastOrNull() }
        }

        override fun detach() {
            detachCalls.incrementAndGet()
        }
    }

    @Test
    fun `runPixelProbe retries applySkipScreenshot, classifies frame, and cleans up resources`() = runBlocking {
        val marker = FakeMarker(
            applyResults = mutableListOf("SurfaceControl invalid", "SurfaceControl invalid", null)
        )
        val frame = CapturedStealthFrame(makeFrame(centerColor = pureBlue))
        val releaseCalls = AtomicInteger(0)
        val capturer = object : StealthFrameCapturer {
            override val channel = StealthProbeChannel.MEDIA_PROJECTION
            override suspend fun captureFrame(): CapturedStealthFrame = frame
            override fun release() { releaseCalls.incrementAndGet() }
        }

        val result = StealthProtectionSelfTest.runPixelProbe(
            marker = marker,
            capturer = capturer,
            config = StealthProbeConfig(applyRetryDelayMs = 0L, postApplySettleDelayMs = 0L, captureRetryDelayMs = 0L),
            delayFn = {}
        )

        assertEquals(StealthVerdict.OMITTED_NO_BLACK_BOX, result.verdict)
        assertEquals(StealthProbeChannel.MEDIA_PROJECTION, result.channel)
        assertEquals(3, marker.applyCalls.get())
        assertTrue("Frame must be recycled after classification", frame.isRecycled)
        assertEquals(1, marker.detachCalls.get())
        assertEquals(1, releaseCalls.get())
    }

    @Test
    fun `runPixelProbe retries inconclusive frame and recycles every captured frame`() = runBlocking {
        val marker = FakeMarker()
        val staleFrame = CapturedStealthFrame(makeFrame(centerColor = pureBlue, referenceColor = pureWhite))
        val validFrame = CapturedStealthFrame(makeFrame(centerColor = pureBlack))
        val frames = ArrayDeque(listOf(staleFrame, validFrame))
        val releaseCalls = AtomicInteger(0)
        val capturer = object : StealthFrameCapturer {
            override val channel = StealthProbeChannel.SHIZUKU
            override suspend fun captureFrame(): CapturedStealthFrame? = frames.removeFirstOrNull()
            override fun release() { releaseCalls.incrementAndGet() }
        }

        val result = StealthProtectionSelfTest.runPixelProbe(
            marker = marker,
            capturer = capturer,
            config = StealthProbeConfig(applyRetryDelayMs = 0L, postApplySettleDelayMs = 0L, captureRetryDelayMs = 0L),
            delayFn = {}
        )

        assertEquals(StealthVerdict.MASKED_BLACK_BOX, result.verdict)
        assertEquals(StealthProbeChannel.SHIZUKU, result.channel)
        assertTrue(staleFrame.isRecycled)
        assertTrue(validFrame.isRecycled)
        assertEquals(1, marker.detachCalls.get())
        assertEquals(1, releaseCalls.get())
    }

    @Test
    fun `runPixelProbe reports API_UNSUPPORTED on apply failure unless marker is visibly exposed`() = runBlocking {
        // Case 1: apply fails and FLAG_SECURE masks the marker -> API_UNSUPPORTED with reason
        val marker1 = FakeMarker(applyResults = mutableListOf("NoSuchMethodException: setSkipScreenshot"))
        val blackFrame = CapturedStealthFrame(makeFrame(centerColor = pureBlack))
        val release1 = AtomicInteger(0)
        val res1 = StealthProtectionSelfTest.runPixelProbe(
            marker = marker1,
            capturer = object : StealthFrameCapturer {
                override val channel = StealthProbeChannel.MEDIA_PROJECTION
                override suspend fun captureFrame() = blackFrame
                override fun release() { release1.incrementAndGet() }
            },
            config = StealthProbeConfig(maxApplyAttempts = 4, applyRetryDelayMs = 0L, postApplySettleDelayMs = 0L),
            delayFn = {}
        )
        assertEquals(StealthVerdict.API_UNSUPPORTED, res1.verdict)
        assertEquals("NoSuchMethodException: setSkipScreenshot", res1.detailReason)
        assertEquals(4, marker1.applyCalls.get())
        assertTrue(blackFrame.isRecycled)
        assertEquals(1, marker1.detachCalls.get())
        assertEquals(1, release1.get())

        // Case 2: apply fails AND verification frame shows RED marker -> EXPOSED_VISIBLE takes precedence
        val marker2 = FakeMarker(applyResults = mutableListOf("SecurityException: denied"))
        val redFrame = CapturedStealthFrame(makeFrame(centerColor = pureRed))
        val res2 = StealthProtectionSelfTest.runPixelProbe(
            marker = marker2,
            capturer = object : StealthFrameCapturer {
                override val channel = StealthProbeChannel.ROOT
                override suspend fun captureFrame() = redFrame
                override fun release() {}
            },
            config = StealthProbeConfig(maxApplyAttempts = 2, applyRetryDelayMs = 0L, postApplySettleDelayMs = 0L),
            delayFn = {}
        )
        assertEquals(StealthVerdict.EXPOSED_VISIBLE, res2.verdict)
        assertTrue(redFrame.isRecycled)
    }

    @Test
    fun `runPixelProbe handles timeout, exceptions, and cancellation with guaranteed cleanup`() = runBlocking {
        // 1. Timeout
        val timeoutMarker = FakeMarker()
        val timeoutRelease = AtomicInteger(0)
        val timeoutResult = StealthProtectionSelfTest.runPixelProbe(
            marker = timeoutMarker,
            capturer = object : StealthFrameCapturer {
                override val channel = StealthProbeChannel.MEDIA_PROJECTION
                override suspend fun captureFrame(): CapturedStealthFrame? {
                    delay(5_000L)
                    return null
                }
                override fun release() { timeoutRelease.incrementAndGet() }
            },
            config = StealthProbeConfig(
                applyRetryDelayMs = 0L,
                postApplySettleDelayMs = 0L,
                totalTimeoutMs = 80L
            )
        )
        assertEquals(StealthVerdict.INCONCLUSIVE, timeoutResult.verdict)
        assertTrue(timeoutResult.detailReason.orEmpty().contains("超时"))
        assertEquals(1, timeoutMarker.detachCalls.get())
        assertEquals(1, timeoutRelease.get())

        // 2. Capturer throws exception
        val errorMarker = FakeMarker()
        val errorRelease = AtomicInteger(0)
        val errorResult = StealthProtectionSelfTest.runPixelProbe(
            marker = errorMarker,
            capturer = object : StealthFrameCapturer {
                override val channel = StealthProbeChannel.SHIZUKU
                override suspend fun captureFrame(): CapturedStealthFrame? {
                    throw IllegalStateException("binder dead")
                }
                override fun release() { errorRelease.incrementAndGet() }
            },
            config = StealthProbeConfig(
                applyRetryDelayMs = 0L,
                postApplySettleDelayMs = 0L,
                maxCaptureAttempts = 2,
                captureRetryDelayMs = 0L
            ),
            delayFn = {}
        )
        assertEquals(StealthVerdict.INCONCLUSIVE, errorResult.verdict)
        assertTrue(errorResult.detailReason.orEmpty().contains("binder dead"))
        assertEquals(1, errorMarker.detachCalls.get())
        assertEquals(1, errorRelease.get())

        // 3. External cancellation rethrows CancellationException AND still runs cleanup
        val cancelMarker = FakeMarker()
        val cancelRelease = AtomicInteger(0)
        val entered = CompletableDeferred<Unit>()
        val job = async {
            StealthProtectionSelfTest.runPixelProbe(
                marker = cancelMarker,
                capturer = object : StealthFrameCapturer {
                    override val channel = StealthProbeChannel.MEDIA_PROJECTION
                    override suspend fun captureFrame(): CapturedStealthFrame? {
                        entered.complete(Unit)
                        delay(5_000L)
                        return null
                    }
                    override fun release() { cancelRelease.incrementAndGet() }
                },
                config = StealthProbeConfig(
                    applyRetryDelayMs = 0L,
                    postApplySettleDelayMs = 0L,
                    totalTimeoutMs = 10_000L
                )
            )
        }
        entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(1, cancelMarker.detachCalls.get())
        assertEquals(1, cancelRelease.get())
    }

    @Test
    fun `AppConfig stealth cache persists through MMKV and bumps ConfigRevision for Settings sync`() {
        val mmkv = mockk<MMKV>(relaxed = true)
        var storedJson: String? = null
        mockkObject(ConfigStorage)
        try {
            every { ConfigStorage.requireMmkv() } returns mmkv
            every { mmkv.encode(ConfigStorage.KEY_STEALTH_SELF_TEST_CACHE, any<String>()) } answers {
                storedJson = secondArg()
                true
            }
            every { mmkv.decodeString(ConfigStorage.KEY_STEALTH_SELF_TEST_CACHE, null) } answers { storedJson }
            every { mmkv.removeValueForKey(ConfigStorage.KEY_STEALTH_SELF_TEST_CACHE) } answers {
                storedJson = null
            }

            assertNull(AppConfig.getStealthSelfTestCache())
            val revBefore = ConfigRevision.current
            val saved = StealthSelfTestCache(
                verdict = StealthVerdict.OMITTED_NO_BLACK_BOX,
                channel = StealthProbeChannel.MEDIA_PROJECTION,
                osFingerprint = "OS-2026.1",
                sdkInt = 35,
                testedAtMs = 1_700_000_123_456L
            )
            AppConfig.saveStealthSelfTestCache(saved)
            assertTrue("Saving cache must bump ConfigRevision", ConfigRevision.current > revBefore)
            assertEquals(saved, AppConfig.getStealthSelfTestCache())

            val revBeforeClear = ConfigRevision.current
            AppConfig.saveStealthSelfTestCache(null)
            assertTrue("Clearing cache must bump ConfigRevision", ConfigRevision.current > revBeforeClear)
            assertNull(AppConfig.getStealthSelfTestCache())
        } finally {
            unmockkAll()
        }
    }
}
