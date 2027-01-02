package com.hwb.aianswerer.capture.shizuku

import com.hwb.aianswerer.capture.ScreenReadStatus
import com.hwb.aianswerer.capture.ShizukuScreenReadResult
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure JVM tests for P2-12 backend readScreen isolation:
 * - a synchronously blocked AIDL dump is not interrupted by withTimeout;
 * - timeout returns ERROR immediately and invalidates binding;
 * - repeated calls after timeout do not pile up queued dumps;
 * - successful isolated dump still parses JSON and propagates textSelectionIncomplete.
 */
class ShizukuCaptureBackendTest {

    private lateinit var backend: ShizukuCaptureBackend
    private lateinit var fakeService: IShizukuCaptureService

    @After
    fun tearDown() {
        if (::backend.isInitialized) {
            backend.releaseAll()
        }
    }

    private fun newBackend(ready: Boolean = true) = ShizukuCaptureBackend().apply {
        readinessProvider = { ready }
        // 预创建 mock：mockk 首次初始化可能耗时数百毫秒，不能放在 150ms 读屏超时窗口内。
        fakeService = mockk<IShizukuCaptureService>(relaxed = true)
        serviceProvider = { fakeService }
        // 400ms 足够让 IO/执行器线程调度启动，同时远小于测试内 1.5s~2s 的 fail-fast 断言窗口。
        readTimeoutMs = 400L
    }

    @Test
    fun `blocking dump is isolated and timeout returns ERROR immediately while dump stays blocked`() = runBlocking {
        backend = newBackend()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val invalidated = AtomicInteger(0)
        val dumpInvocations = AtomicInteger(0)
        backend.onBindingInvalidated = { invalidated.incrementAndGet() }
        backend.dumpCall = { _, _, _, _, _, _ ->
            dumpInvocations.incrementAndGet()
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            """{"status":"ok","text":"late"}"""
        }

        val startNs = System.nanoTime()
        val result = backend.readScreen("com.example", null)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(ScreenReadStatus.ERROR, result.status)
        assertTrue(result.errorMessage.contains("超时"))
        assertTrue("timeout should not wait for blocked dump: ${elapsedMs}ms", elapsedMs < 2_000L)
        assertTrue("dump should have started on worker", started.await(1, TimeUnit.SECONDS))
        assertTrue("binding must be invalidated on timeout", invalidated.get() >= 1)

        // 旧 dump 仍在阻塞期间重复调用：必须快速返回忙/不可用，不得排队等待旧任务。
        val calls = 10
        val repeatedStartNs = System.nanoTime()
        val results = (1..calls).map { backend.readScreen("com.example", null) }
        val repeatedElapsedMs = (System.nanoTime() - repeatedStartNs) / 1_000_000L
        assertTrue(results.all { it.status != ScreenReadStatus.OK })
        assertTrue(results.any { it.errorMessage.contains("忙") || it.errorMessage.contains("未就绪") || it.errorMessage.contains("超时") })
        assertTrue("repeated calls must fail fast: ${repeatedElapsedMs}ms", repeatedElapsedMs < 1_500L)
        // 旧阻塞 dump 尚未退出前，重复调用不得提交新的 dump 任务堆积在执行器队列。
        assertEquals(1, dumpInvocations.get())

        release.countDown()
    }

    @Test
    fun `timeout then release allows a later read after old blocking dump finishes`() = runBlocking {
        backend = newBackend()
        val release = CountDownLatch(1)
        val calls = AtomicInteger(0)
        backend.dumpCall = { _, _, _, _, _, _ ->
            if (calls.incrementAndGet() == 1) {
                release.await(5, TimeUnit.SECONDS)
                """{"status":"ok","text":"late"}"""
            } else {
                """{"status":"ok","text":"fresh"}"""
            }
        }

        val first = backend.readScreen("com.example", null)
        assertEquals(ScreenReadStatus.ERROR, first.status)

        // 放行旧阻塞任务并等待其退出执行器；随后应能发起新的读屏。
        release.countDown()
        val deadline = System.currentTimeMillis() + 2_000L
        var second: ShizukuScreenReadResult? = null
        while (System.currentTimeMillis() < deadline) {
            second = backend.readScreen("com.example", null)
            if (second.status == ScreenReadStatus.OK) break
            Thread.sleep(25L)
        }
        assertNotNull(second)
        assertEquals(ScreenReadStatus.OK, second!!.status)
        assertEquals("fresh", second.text)
    }

    @Test
    fun `successful read parses incomplete crop flag and passes crop coordinates`() = runBlocking {
        backend = newBackend()
        val captured = CopyOnWriteArrayList<String>()
        backend.dumpCall = { _, excluded, left, top, right, bottom ->
            captured.add("$excluded:$left:$top:$right:$bottom")
            """{"status":"ok","text":"part","hasContentImage":false,"imageReason":"","nodeCount":3,"error":"","textSelectionIncomplete":true}"""
        }

        val result = backend.readScreen(
            "com.example",
            com.hwb.aianswerer.capture.ScreenCropPixels(100, 200, 900, 1200)
        )

        assertEquals("error=${result.errorMessage}", ScreenReadStatus.OK, result.status)
        assertEquals("part", result.text)
        assertTrue(result.textSelectionIncomplete)
        assertEquals(listOf("com.example:100:200:900:1200"), captured)
        assertFalse(captured.isEmpty())

        // 无效裁剪框应回退为整屏 0 坐标
        backend.dumpCall = { _, _, left, top, right, bottom ->
            captured.add("$left:$top:$right:$bottom")
            """{"status":"ok","text":"full"}"""
        }
        backend.readScreen("com.example", com.hwb.aianswerer.capture.ScreenCropPixels(0, 0, 0, 0))
        assertEquals("0:0:0:0", captured.last())
    }

    @Test
    fun `busy response from service is parsed as unavailable and success after timeout works`() = runBlocking {
        backend = newBackend()
        backend.dumpCall = { _, _, _, _, _, _ ->
            """{"status":"unavailable","text":"","hasContentImage":false,"imageReason":"","nodeCount":0,"error":"UiAutomation dump busy"}"""
        }
        val busy = backend.readScreen("com.example", null)
        assertEquals(ScreenReadStatus.UNAVAILABLE, busy.status)
        assertTrue(busy.errorMessage.contains("busy"))
    }

    @Test
    fun `not ready short-circuits without calling dump`() = runBlocking {
        backend = newBackend(ready = false)
        val called = AtomicInteger(0)
        backend.dumpCall = { _, _, _, _, _, _ ->
            called.incrementAndGet()
            """{"status":"ok"}"""
        }
        val result = backend.readScreen("com.example", null)
        assertEquals(ScreenReadStatus.UNAVAILABLE, result.status)
        assertEquals(0, called.get())
    }

    @Test
    fun `concurrent reads while first is in flight do not queue a second dump`() = runBlocking {
        backend = newBackend()
        backend.readTimeoutMs = 5_000L
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val dumpInvocations = AtomicInteger(0)
        backend.dumpCall = { _, _, _, _, _, _ ->
            dumpInvocations.incrementAndGet()
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            """{"status":"ok","text":"ok"}"""
        }

        val first = async(Dispatchers.IO) { backend.readScreen("com.example", null) }
        assertTrue(started.await(1, TimeUnit.SECONDS))
        val second = backend.readScreen("com.example", null)
        assertEquals(ScreenReadStatus.UNAVAILABLE, second.status)
        assertTrue(second.errorMessage.contains("忙"))
        assertEquals(1, dumpInvocations.get())
        release.countDown()
        assertEquals(ScreenReadStatus.OK, first.await().status)
    }

    @Test
    fun `probe backend uses isolated user service tag and process suffix`() {
        val mainBackend = ShizukuCaptureBackend()
        val probeBackend = ShizukuCaptureBackend(
            serviceTag = ShizukuCaptureBackend.PROBE_USER_SERVICE_TAG,
            processNameSuffix = ShizukuCaptureBackend.PROBE_PROCESS_NAME_SUFFIX
        )
        try {
            assertEquals(ShizukuCaptureBackend.DEFAULT_USER_SERVICE_TAG, mainBackend.userServiceTag)
            assertEquals(ShizukuCaptureBackend.PROBE_USER_SERVICE_TAG, probeBackend.userServiceTag)
            assertFalse(mainBackend.userServiceTag == probeBackend.userServiceTag)
            assertFalse(mainBackend.userServiceProcessSuffix == probeBackend.userServiceProcessSuffix)
        } finally {
            mainBackend.releaseAll()
            probeBackend.releaseAll()
        }
    }

    @Test
    fun `prepareService acquires service when ready and rejects unready or released backend`() = runBlocking {
        val acquires = AtomicInteger(0)
        backend = ShizukuCaptureBackend().apply {
            readinessProvider = { true }
            fakeService = mockk<IShizukuCaptureService>(relaxed = true)
            serviceProvider = {
                acquires.incrementAndGet()
                fakeService
            }
        }

        backend.prepareService()
        assertEquals(1, acquires.get())

        backend.readinessProvider = { false }
        val unreadyError = runCatching { backend.prepareService() }.exceptionOrNull()
        assertNotNull(unreadyError)

        backend.readinessProvider = { true }
        backend.releaseAll()
        val releasedError = runCatching { backend.prepareService() }.exceptionOrNull()
        assertNotNull(releasedError)

        val captureAfterReleaseError = runCatching { backend.captureScreen() }.exceptionOrNull()
        assertNotNull("releaseAll 后不得再触发截屏或重新绑定", captureAfterReleaseError)
    }
}
