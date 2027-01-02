package com.hwb.aianswerer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import android.view.WindowMetrics
import io.mockk.*
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

/**
 * 覆盖 ScreenCaptureManager 在 Android 14/15 下的旋转就地重建、取消防泄漏与 imageToBitmap 尺寸安全。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ScreenCaptureManagerTest {

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `system stop notifies live authorization without invalidating a replacement projection`() {
        val context = mockk<Context>(relaxed = true)
        val pm = mockk<MediaProjectionManager>()
        val oldProjection = mockk<MediaProjection>(relaxed = true)
        val newProjection = mockk<MediaProjection>(relaxed = true)
        val oldToken = Intent()
        val newToken = Intent()
        val oldCallback = slot<MediaProjection.Callback>()
        val newCallback = slot<MediaProjection.Callback>()
        val readiness = mutableListOf<Boolean>()
        every { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) } returns pm
        every { pm.getMediaProjection(Activity.RESULT_OK, oldToken) } returns oldProjection
        every { pm.getMediaProjection(Activity.RESULT_OK, newToken) } returns newProjection
        every { oldProjection.registerCallback(capture(oldCallback), any()) } just Runs
        every { newProjection.registerCallback(capture(newCallback), any()) } just Runs
        val scm = ScreenCaptureManager(context) { ready -> readiness.add(ready) }

        scm.initMediaProjection(Activity.RESULT_OK, oldToken)
        scm.initMediaProjection(Activity.RESULT_OK, newToken)
        oldCallback.captured.onStop()

        assertTrue(scm.isReady)
        assertEquals(listOf(true, false, true), readiness)

        newCallback.captured.onStop()

        assertFalse(scm.isReady)
        assertEquals(listOf(true, false, true, false), readiness)
    }

    @Test
    fun `projection invalidation releases the playback audio backend`() {
        val context = mockk<Context>(relaxed = true)
        val pm = mockk<MediaProjectionManager>()
        val projection = mockk<MediaProjection>(relaxed = true)
        val token = Intent()
        val callback = slot<MediaProjection.Callback>()
        every { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) } returns pm
        every { pm.getMediaProjection(Activity.RESULT_OK, token) } returns projection
        every { projection.registerCallback(capture(callback), any()) } just Runs

        val scm = ScreenCaptureManager(context) { }
        scm.initMediaProjection(Activity.RESULT_OK, token)
        val audioBackend = scm.createPlaybackAudioBackend()

        assertNotNull(audioBackend)
        assertTrue(audioBackend!!.isReady)

        callback.captured.onStop()

        assertFalse("Projection revocation must release the playback backend", audioBackend.isReady)
        assertFalse("Projection revocation must clear capture readiness", scm.isReady)
    }

    @Test
    fun `stale projection failure during createVirtualDisplay does not clear a newer projection`() {
        val context = mockk<Context>(relaxed = true)
        val pm = mockk<MediaProjectionManager>()
        val oldProjection = mockk<MediaProjection>(relaxed = true)
        val newProjection = mockk<MediaProjection>(relaxed = true)
        val oldToken = Intent()
        val newToken = Intent()
        val readiness = mutableListOf<Boolean>()
        every { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) } returns pm
        every { pm.getMediaProjection(Activity.RESULT_OK, oldToken) } returns oldProjection
        every { pm.getMediaProjection(Activity.RESULT_OK, newToken) } returns newProjection

        val reader = mockk<ImageReader>(relaxed = true)
        every { reader.surface } returns mockk(relaxed = true)
        mockkStatic(ImageReader::class)
        every { ImageReader.newInstance(any(), any(), any(), any()) } returns reader

        val scm = ScreenCaptureManager(context) { ready -> readiness.add(ready) }
        every {
            oldProjection.createVirtualDisplay(any(), any(), any(), any(), any(), any(), any(), any())
        } answers {
            // Simulate main thread re-authorizing a new projection right before the old one fails.
            scm.initMediaProjection(Activity.RESULT_OK, newToken)
            throw SecurityException("old projection stopped")
        }

        scm.initMediaProjection(Activity.RESULT_OK, oldToken)
        val ensureMethod = ScreenCaptureManager::class.java.getDeclaredMethod(
            "ensureVirtualDisplayForSpec",
            ScreenCaptureManager.DisplaySpec::class.java
        ).apply { isAccessible = true }

        val thrown = runCatching {
            ensureMethod.invoke(scm, ScreenCaptureManager.DisplaySpec(1080, 2400, 420))
        }.exceptionOrNull()
        assertNotNull(thrown)
        assertTrue("New projection must stay ready", scm.isReady)
        assertEquals(listOf(true, false, true), readiness)
    }

    @Test
    fun `ScreenCaptureManager 旋转分辨率变化时就地 resize VirtualDisplay 并替换 ImageReader`() {
        val context = mockk<Context>(relaxed = true)
        val resources = mockk<android.content.res.Resources>(relaxed = true)
        val config = android.content.res.Configuration().apply { densityDpi = 420 }
        every { context.resources } returns resources
        every { resources.configuration } returns config

        val pm = mockk<MediaProjectionManager>(relaxed = true)
        val wm = mockk<WindowManager>(relaxed = true)
        val projection = mockk<MediaProjection>(relaxed = true)
        val vd = mockk<VirtualDisplay>(relaxed = true)
        val tokenIntent = mockk<Intent>(relaxed = true)

        every { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) } returns pm
        every { context.getSystemService(Context.WINDOW_SERVICE) } returns wm
        every { pm.getMediaProjection(Activity.RESULT_OK, tokenIntent) } returns projection
        every { projection.createVirtualDisplay(any(), any(), any(), any(), any(), any(), any(), any()) } returns vd

        val reader1 = mockk<ImageReader>(relaxed = true)
        val reader2 = mockk<ImageReader>(relaxed = true)
        val surface1 = mockk<Surface>(relaxed = true)
        val surface2 = mockk<Surface>(relaxed = true)
        every { reader1.surface } returns surface1
        every { reader2.surface } returns surface2
        mockkStatic(ImageReader::class)
        every { ImageReader.newInstance(1080, 2400, any(), any()) } returns reader1
        every { ImageReader.newInstance(2400, 1080, any(), any()) } returns reader2

        val scm = ScreenCaptureManager(context, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        scm.initMediaProjection(Activity.RESULT_OK, tokenIntent)

        val ensureMethod = ScreenCaptureManager::class.java.getDeclaredMethod(
            "ensureVirtualDisplayForSpec",
            ScreenCaptureManager.DisplaySpec::class.java
        ).apply { isAccessible = true }

        // 1. 首次竖屏创建 VirtualDisplay
        ensureMethod.invoke(scm, ScreenCaptureManager.DisplaySpec(1080, 2400, 420))
        verify(exactly = 1) { projection.createVirtualDisplay("ScreenCapture", 1080, 2400, 420, any(), surface1, null, null) }

        // 2. 横屏旋转后就地 resize + 更换 surface，不再重复 createVirtualDisplay
        ensureMethod.invoke(scm, ScreenCaptureManager.DisplaySpec(2400, 1080, 420))
        verify(exactly = 1) { vd.resize(2400, 1080, 420) }
        verify(exactly = 1) { vd.setSurface(surface2) }
        verify(exactly = 1) { reader1.close() }
        verify(exactly = 1) { projection.createVirtualDisplay(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `ScreenCaptureManager captureScreen 取消时立即注销 OnImageAvailableListener 避免泄漏`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val resources = mockk<android.content.res.Resources>(relaxed = true)
        val config = android.content.res.Configuration().apply { densityDpi = 420 }
        every { context.resources } returns resources
        every { resources.configuration } returns config

        val pm = mockk<MediaProjectionManager>(relaxed = true)
        val wm = mockk<WindowManager>(relaxed = true)
        val windowMetrics = mockk<WindowMetrics>(relaxed = true)
        every { windowMetrics.bounds } returns Rect(0, 0, 1080, 2400)
        every { wm.maximumWindowMetrics } returns windowMetrics

        val projection = mockk<MediaProjection>(relaxed = true)
        val vd = mockk<VirtualDisplay>(relaxed = true)
        val tokenIntent = mockk<Intent>(relaxed = true)

        every { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) } returns pm
        every { context.getSystemService(Context.WINDOW_SERVICE) } returns wm
        every { pm.getMediaProjection(Activity.RESULT_OK, tokenIntent) } returns projection
        every { projection.createVirtualDisplay(any(), any(), any(), any(), any(), any(), any(), any()) } returns vd

        val reader = mockk<ImageReader>(relaxed = true)
        every { reader.surface } returns mockk(relaxed = true)
        every { reader.acquireLatestImage() } returns null
        mockkStatic(ImageReader::class)
        every { ImageReader.newInstance(any(), any(), any(), any()) } returns reader

        val scm = ScreenCaptureManager(context, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        scm.initMediaProjection(Activity.RESULT_OK, tokenIntent)

        val job = async { scm.captureScreen() }
        delay(50)
        job.cancel()
        delay(20)

        // 注册前清一次 + 取消回调清一次 -> 至少 2 次 setOnImageAvailableListener(null, null)
        verify(atLeast = 2) { reader.setOnImageAvailableListener(null, null) }
    }

    @Test
    fun `ScreenCaptureManager imageToBitmap 使用 Image 实际尺寸且对负 rowPadding 免疫`() {
        val context = mockk<Context>(relaxed = true)
        val scm = ScreenCaptureManager(context)
        val image = mockk<Image>()
        val plane = mockk<Image.Plane>()
        val pixels = ByteArray(4 * 4 * 4) // 4x4 RGBA_8888
        every { image.width } returns 4
        every { image.height } returns 4
        every { image.planes } returns arrayOf(plane)
        every { plane.pixelStride } returns 4
        // 即使异常设备给出 rowStride < pixelStride * width，也安全钳位不崩溃
        every { plane.rowStride } returns 12
        every { plane.buffer } returns ByteBuffer.wrap(pixels)

        val bmp = scm.imageToBitmap(image)
        assertEquals(4, bmp.width)
        assertEquals(4, bmp.height)
        bmp.recycle()
    }
}
