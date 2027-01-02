package com.hwb.aianswerer.capture.root

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RootCaptureBackendTest {

    @After
    fun tearDown() {
        RootCaptureAccess.accessProbe = null
        RootCaptureAccess.invalidate()
    }

    private fun encodePng(color: Int, width: Int = 24, height: Int = 24): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun `RootCaptureMain formatError unwraps InvocationTargetException and sanitizes newlines`() {
        val rootCause = SecurityException("Unlock screen\nbefore capture")
        val wrapped = InvocationTargetException(InvocationTargetException(rootCause))
        val formatted = RootCaptureMain.formatError(wrapped)
        assertEquals("SecurityException: Unlock screen before capture", formatted)
    }

    @Test
    fun `RootCaptureBackend captures valid non-black frame and reuses session`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val openCount = AtomicInteger(0)
        val png = encodePng(Color.WHITE)
        val backend = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        backend.sessionOpener = {
            openCount.incrementAndGet()
            object : RootCaptureBackend.ActiveSessionHandle {
                override val isConnected: Boolean = true
                override fun capturePngBytes(): ByteArray = png
                override fun stopAndClose() {}
                override fun closeNow() {}
            }
        }

        assertTrue(backend.isReady)
        backend.prepareServer()
        val bmp = backend.captureScreen()
        try {
            assertNotNull(bmp)
            assertEquals(24, bmp.width)
            assertEquals(1, openCount.get())
        } finally {
            bmp.recycle()
            backend.releaseAll()
        }
    }

    @Test
    fun `RootCaptureBackend rejects pure black FLAG_SECURE frame with ProtectedScreenException`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val blackPng = encodePng(Color.BLACK)
        val backend = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        backend.sessionOpener = {
            object : RootCaptureBackend.ActiveSessionHandle {
                override val isConnected: Boolean = true
                override fun capturePngBytes(): ByteArray = blackPng
                override fun stopAndClose() {}
                override fun closeNow() {}
            }
        }

        try {
            backend.captureScreen()
            fail("Expected ProtectedScreenException for pure black frame")
        } catch (expected: RootCaptureBackend.ProtectedScreenException) {
            assertTrue(expected.message.orEmpty().contains("FLAG_SECURE"))
        } finally {
            backend.releaseAll()
        }
    }

    @Test
    fun `releaseAll returns immediately without blocking caller and prevents restart`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val stopCalled = CountDownLatch(1)
        val backend = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        backend.sessionOpener = {
            object : RootCaptureBackend.ActiveSessionHandle {
                override val isConnected: Boolean = true
                override fun capturePngBytes(): ByteArray = encodePng(Color.WHITE)
                override fun stopAndClose() {
                    Thread.sleep(250)
                    stopCalled.countDown()
                }
                override fun closeNow() {}
            }
        }

        backend.prepareServer()
        val startNanos = System.nanoTime()
        backend.releaseAll()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
        assertTrue("releaseAll 应在后台异步清理，不得阻塞调用线程 (${elapsedMs}ms)", elapsedMs < 150)
        assertFalse(backend.isReady)
        assertTrue("后台清理线程应执行 stopAndClose", stopCalled.await(2, TimeUnit.SECONDS))

        try {
            backend.captureScreen()
            fail("Released backend must reject captureScreen")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun `cancelled authorization interrupts the probe and never publishes a grant`() = runBlocking {
        val entered = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val callerThread = Thread.currentThread()
        RootCaptureAccess.accessProbe = {
            check(callerThread !== Thread.currentThread())
            entered.countDown()
            try {
                CountDownLatch(1).await(5, TimeUnit.SECONDS)
            } finally {
                interrupted.countDown()
            }
        }
        val job = async(start = CoroutineStart.UNDISPATCHED) { RootCaptureAccess.checkAccessCancellable() }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertEquals(0L, interrupted.count)
        assertFalse(RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `out of date activity cannot publish an authorization result`() = runBlocking {
        RootCaptureAccess.accessProbe = { true }
        assertFalse(RootCaptureAccess.checkAccessCancellable { false })
        assertFalse(RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `old backend cannot consume or revoke a fresh grant`() = runBlocking {
        RootCaptureAccess.setAuthorizedForTest(true)
        val previous = RootCaptureBackend(RuntimeEnvironment.getApplication())
        assertTrue(previous.isReady)
        RootCaptureAccess.invalidate()
        RootCaptureAccess.accessProbe = { true }
        assertTrue(RootCaptureAccess.checkAccessCancellable())
        val current = RootCaptureBackend(RuntimeEnvironment.getApplication())
        try {
            assertFalse(previous.isReady)
            previous.releaseAll()
            assertTrue(current.isReady)
            assertTrue(RootCaptureAccess.isAuthorized)
        } finally {
            previous.releaseAll()
            current.releaseAll()
        }
        assertFalse(RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `older probe cannot overwrite a new grant`() = runBlocking {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        RootCaptureAccess.accessProbe = {
            entered.countDown()
            resume.await(4, TimeUnit.SECONDS)
            false
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { RootCaptureAccess.checkAccessCancellable() }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        RootCaptureAccess.accessProbe = { true }
        assertTrue(RootCaptureAccess.checkAccessCancellable())
        resume.countDown()
        assertFalse(first.await())
        assertTrue(RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `RootCaptureAccess supports cancellable probe and explicit invalidation`() = runBlocking {
        RootCaptureAccess.accessProbe = { true }
        assertTrue(RootCaptureAccess.checkAccessCancellable())
        assertTrue(RootCaptureAccess.isAuthorized)

        RootCaptureAccess.invalidate()
        assertFalse(RootCaptureAccess.isAuthorized)

        RootCaptureAccess.accessProbe = { false }
        assertFalse(RootCaptureAccess.checkAccessCancellable())
        assertFalse(RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `protocol error keeps root session alive for subsequent capture and graceful stop`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val openCount = AtomicInteger(0)
        val commands = CopyOnWriteArrayList<String>()
        val stopped = CountDownLatch(1)
        val png = encodePng(Color.WHITE)

        val c2sIn = PipedInputStream()
        val c2sOut = PipedOutputStream(c2sIn)
        val s2cIn = PipedInputStream()
        val s2cOut = PipedOutputStream(s2cIn)
        val connected = AtomicBoolean(true)

        val serverThread = Thread {
            val serverIn = DataInputStream(c2sIn)
            val serverOut = DataOutputStream(s2cOut)
            var captures = 0
            try {
                while (true) {
                    val cmd = serverIn.readUTF()
                    commands.add(cmd)
                    when (cmd) {
                        "CAPTURE" -> {
                            captures++
                            if (captures == 1) {
                                serverOut.writeUTF("ERROR:SecurityException: Unlock screen")
                                serverOut.flush()
                            } else {
                                serverOut.writeUTF("OK")
                                serverOut.writeInt(png.size)
                                serverOut.write(png)
                                serverOut.flush()
                            }
                        }
                        "STOP" -> {
                            serverOut.writeUTF("STOPPED")
                            serverOut.flush()
                            stopped.countDown()
                            return@Thread
                        }
                    }
                }
            } catch (_: IOException) {
                // pipe closed
            }
        }.apply { isDaemon = true; start() }

        val backend = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        backend.transportOpener = {
            openCount.incrementAndGet()
            object : RootCaptureBackend.SessionTransport {
                override val isConnected: Boolean get() = connected.get()
                override val input = DataInputStream(s2cIn)
                override val output = DataOutputStream(c2sOut)
                override fun setSoTimeout(timeoutMs: Int) {}
                override fun close() {
                    connected.set(false)
                    runCatching { c2sOut.close() }
                    runCatching { s2cIn.close() }
                    runCatching { c2sIn.close() }
                    runCatching { s2cOut.close() }
                }
            }
        }

        try {
            try {
                backend.captureScreen()
                fail("Expected protocol error on first capture")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains("Unlock screen"))
            }

            val bmp = backend.captureScreen()
            try {
                assertEquals(24, bmp.width)
            } finally {
                bmp.recycle()
            }
            assertEquals("协议级错误不应销毁健康会话", 1, openCount.get())
        } finally {
            backend.releaseAll()
        }

        assertTrue("空闲 releaseAll 应发送 STOP 优雅停机", stopped.await(2, TimeUnit.SECONDS))
        serverThread.join(1_000)
        assertEquals(listOf("CAPTURE", "CAPTURE", "STOP"), commands.toList())
    }

    @Test
    fun `releaseAll during in-flight capture force closes without concurrently writing STOP`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val captureReceived = CountDownLatch(1)
        val closedLatch = CountDownLatch(1)
        val commands = CopyOnWriteArrayList<String>()

        val c2sIn = PipedInputStream()
        val c2sOut = PipedOutputStream(c2sIn)
        val s2cIn = PipedInputStream()
        val s2cOut = PipedOutputStream(s2cIn)
        val connected = AtomicBoolean(true)

        val serverThread = Thread {
            val serverIn = DataInputStream(c2sIn)
            try {
                while (true) {
                    val cmd = serverIn.readUTF()
                    commands.add(cmd)
                    if (cmd == "CAPTURE") {
                        captureReceived.countDown()
                        // 模拟服务端卡在取帧，不回包，继续监听是否被并发写入 STOP
                    }
                }
            } catch (_: IOException) {
                // client force-closed pipe
            }
        }.apply { isDaemon = true; start() }

        val backend = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        backend.transportOpener = {
            object : RootCaptureBackend.SessionTransport {
                override val isConnected: Boolean get() = connected.get()
                override val input = DataInputStream(s2cIn)
                override val output = DataOutputStream(c2sOut)
                override fun setSoTimeout(timeoutMs: Int) {}
                override fun close() {
                    connected.set(false)
                    runCatching { c2sOut.close() }
                    runCatching { s2cIn.close() }
                    runCatching { c2sIn.close() }
                    runCatching { s2cOut.close() }
                    closedLatch.countDown()
                }
            }
        }

        val captureJob = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { backend.captureScreen() }
        }
        assertTrue("服务端应收到 CAPTURE 命令", captureReceived.await(3, TimeUnit.SECONDS))

        backend.releaseAll()
        assertTrue("在途释放应直接强制关闭传输", closedLatch.await(2, TimeUnit.SECONDS))
        assertTrue("在途采集应尽快失败退出", captureJob.await().isFailure)
        serverThread.join(1_000)
        assertEquals("在途期间不得并发向同一输出流写入 STOP", listOf("CAPTURE"), commands.toList())
    }

    @Test
    fun `temporary probe backend with revokeGrantOnRelease false preserves active RootCaptureAccess grant`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val primary = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        val probe = RootCaptureBackend(
            context = ctx,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            revokeGrantOnRelease = false
        )
        val png = encodePng(Color.WHITE)
        val probeStopped = CountDownLatch(1)
        probe.sessionOpener = {
            object : RootCaptureBackend.ActiveSessionHandle {
                override val isConnected: Boolean = true
                override fun capturePngBytes(): ByteArray = png
                override fun stopAndClose() { probeStopped.countDown() }
                override fun closeNow() {}
            }
        }
        try {
            val bmp = probe.captureScreen()
            bmp.recycle()
            probe.releaseAll()
            assertTrue("临时探测后端应释放自身会话", probeStopped.await(2, TimeUnit.SECONDS))
            assertFalse("已释放的探测后端不再就绪", probe.isReady)
            assertTrue("临时探测后端释放不得撤销全局 Root 授权", RootCaptureAccess.isAuthorized)
            assertTrue("正在运行的主服务 Root 后端应保持就绪", primary.isReady)
        } finally {
            primary.releaseAll()
        }
        assertFalse("主服务释放后才应撤销全局 Root 授权", RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `probeIfNotAuthorized runs probe once when unauthorized and preserves active backend grant when already authorized`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val probeCalls = AtomicInteger(0)
        RootCaptureAccess.accessProbe = {
            probeCalls.incrementAndGet()
            true
        }

        // 1. 未授权时执行轻量探测并发布授权态
        assertFalse(RootCaptureAccess.isAuthorized)
        assertTrue(RootCaptureAccess.probeIfNotAuthorized())
        assertTrue(RootCaptureAccess.isAuthorized)
        assertEquals(1, probeCalls.get())

        // 2. 已授权时再次调用不得重复执行 su，也不得推进 generation 导致运行中后端失效
        val activeBackend = RootCaptureBackend(ctx, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        try {
            assertTrue(activeBackend.isReady)
            assertTrue(RootCaptureAccess.probeIfNotAuthorized())
            assertEquals("已授权时不应再次调用 su 探测", 1, probeCalls.get())
            assertTrue("已授权时探活不得使运行中主后端失活", activeBackend.isReady)
        } finally {
            activeBackend.releaseAll()
        }

        // 3. 超时后安全返回 false 且不发布授权态
        val entered = CountDownLatch(1)
        RootCaptureAccess.accessProbe = {
            entered.countDown()
            CountDownLatch(1).await(5, TimeUnit.SECONDS)
        }
        assertFalse(RootCaptureAccess.probeIfNotAuthorized(timeoutMs = 120L))
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertFalse(RootCaptureAccess.isAuthorized)
    }

    @Test
    fun `probe backend with includeSystemOverlays true sends CAPTURE_WITH_OVERLAYS command`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RootCaptureAccess.setAuthorizedForTest(true)
        val commands = CopyOnWriteArrayList<String>()
        val png = encodePng(Color.WHITE)
        val c2sIn = PipedInputStream()
        val c2sOut = PipedOutputStream(c2sIn)
        val s2cIn = PipedInputStream()
        val s2cOut = PipedOutputStream(s2cIn)
        val connected = AtomicBoolean(true)

        val serverThread = Thread {
            val serverIn = DataInputStream(c2sIn)
            val serverOut = DataOutputStream(s2cOut)
            try {
                while (true) {
                    val cmd = serverIn.readUTF()
                    commands.add(cmd)
                    when (cmd) {
                        "CAPTURE_WITH_OVERLAYS" -> {
                            serverOut.writeUTF("OK")
                            serverOut.writeInt(png.size)
                            serverOut.write(png)
                            serverOut.flush()
                        }
                        "STOP" -> {
                            serverOut.writeUTF("STOPPED")
                            serverOut.flush()
                            return@Thread
                        }
                    }
                }
            } catch (_: IOException) {
                // pipe closed
            }
        }.apply { isDaemon = true; start() }

        val backend = RootCaptureBackend(
            context = ctx,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            revokeGrantOnRelease = false,
            includeSystemOverlays = true
        )
        backend.transportOpener = {
            object : RootCaptureBackend.SessionTransport {
                override val isConnected: Boolean get() = connected.get()
                override val input = DataInputStream(s2cIn)
                override val output = DataOutputStream(c2sOut)
                override fun setSoTimeout(timeoutMs: Int) {}
                override fun close() {
                    connected.set(false)
                    runCatching { c2sOut.close() }
                    runCatching { s2cIn.close() }
                    runCatching { c2sIn.close() }
                    runCatching { s2cOut.close() }
                }
            }
        }

        try {
            val bmp = backend.captureScreen()
            bmp.recycle()
        } finally {
            backend.releaseAll()
        }
        serverThread.join(1_000)
        assertEquals(listOf("CAPTURE_WITH_OVERLAYS", "STOP"), commands.toList())
        assertTrue("临时实测释放不得撤销主授权", RootCaptureAccess.isAuthorized)
    }
}
