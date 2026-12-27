package com.hwb.aianswerer.capture.shizuku

import android.graphics.Bitmap
import android.graphics.Color
import com.hwb.aianswerer.capture.ScreenReadStatus
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class ShizukuCaptureUserServiceTest {

    @Test
    fun `detectSubstantialImageNode ignores small top toolbar icon`() {
        val reason = ShizukuCaptureUserService.detectSubstantialImageNode(
            className = "android.widget.ImageView",
            left = 20, top = 40, right = 120, bottom = 140,
            refLeft = 0, refTop = 0, refRight = 1080, refBottom = 2400,
            isExplicitCrop = false
        )
        assertNull(reason)
    }

    @Test
    fun `detectSubstantialImageNode ignores small inline avatar in body`() {
        val reason = ShizukuCaptureUserService.detectSubstantialImageNode(
            className = "android.widget.ImageView",
            left = 40, top = 600, right = 120, bottom = 680,
            refLeft = 0, refTop = 0, refRight = 1080, refBottom = 2400,
            isExplicitCrop = false
        )
        assertNull(reason)
    }

    @Test
    fun `detectSubstantialImageNode detects large content diagram ImageView`() {
        val reason = ShizukuCaptureUserService.detectSubstantialImageNode(
            className = "androidx.appcompat.widget.AppCompatImageView",
            left = 100, top = 500, right = 700, bottom = 900,
            refLeft = 0, refTop = 0, refRight = 1080, refBottom = 2400,
            isExplicitCrop = false
        )
        assertNotNull(reason)
        assertTrue(reason!!.startsWith("content_image("))
    }

    @Test
    fun `detectSubstantialImageNode detects WebView inline formula image`() {
        val reason = ShizukuCaptureUserService.detectSubstantialImageNode(
            className = "android.widget.Image",
            left = 100, top = 600, right = 220, bottom = 648,
            refLeft = 0, refTop = 0, refRight = 1080, refBottom = 2400,
            isExplicitCrop = false
        )
        assertNotNull(reason)
        assertTrue(reason!!.startsWith("web_image("))
    }

    @Test
    fun `detectSubstantialImageNode detects MathView widget`() {
        val reason = ShizukuCaptureUserService.detectSubstantialImageNode(
            className = "com.example.ui.LatexMathView",
            left = 80, top = 520, right = 260, bottom = 560,
            refLeft = 0, refTop = 0, refRight = 1080, refBottom = 2400,
            isExplicitCrop = false
        )
        assertNotNull(reason)
        assertTrue(reason!!.startsWith("math_widget("))
    }

    @Test
    fun `detectSubstantialImageNode respects explicit crop even near top of crop rect`() {
        val reason = ShizukuCaptureUserService.detectSubstantialImageNode(
            className = "android.widget.ImageView",
            left = 10, top = 10, right = 310, bottom = 210,
            refLeft = 0, refTop = 0, refRight = 600, refBottom = 600,
            isExplicitCrop = true
        )
        assertNotNull(reason)
    }

    @Test
    fun `parseScreenReadJson parses ok payload accurately`() {
        val json = """{"status":"ok","text":"1+1=?","hasContentImage":true,"imageReason":"web_image(200x100)","nodeCount":42,"error":""}"""
        val parsed = ShizukuCaptureBackend.parseScreenReadJson(json)
        assertEquals(ScreenReadStatus.OK, parsed.status)
        assertEquals("1+1=?", parsed.text)
        assertTrue(parsed.hasContentImage)
        assertEquals("web_image(200x100)", parsed.imageReason)
        assertEquals(42, parsed.nodeCount)
        assertFalse(parsed.textSelectionIncomplete)
    }

    @Test
    fun `parseScreenReadJson reads textSelectionIncomplete flag`() {
        val json = """{"status":"ok","text":"partial","hasContentImage":false,"imageReason":"","nodeCount":7,"error":"","textSelectionIncomplete":true}"""
        val parsed = ShizukuCaptureBackend.parseScreenReadJson(json)
        assertEquals(ScreenReadStatus.OK, parsed.status)
        assertEquals("partial", parsed.text)
        assertTrue(parsed.textSelectionIncomplete)
    }

    @Test
    fun `isTextBoundsWithinCrop accepts fully contained text node`() {
        assertTrue(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 20, top = 30, right = 180, bottom = 90,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
        // 边界恰好贴合也应视为完全在裁剪区内
        assertTrue(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 10, top = 10, right = 200, bottom = 300,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
    }

    @Test
    fun `isTextBoundsWithinCrop rejects text node crossing crop boundary`() {
        // 左右越界
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 5, top = 30, right = 180, bottom = 90,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
        // 上下越界
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 20, top = 30, right = 180, bottom = 320,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
        // 完全在裁剪区外
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 250, top = 30, right = 300, bottom = 90,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
    }

    @Test
    fun `isTextBoundsWithinCrop rejects invalid bounds`() {
        // 宽为 0 / 高为 0 / 反向 bounds 均无效
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 20, top = 30, right = 20, bottom = 90,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 20, top = 30, right = 180, bottom = 30,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 180, top = 90, right = 20, bottom = 30,
                cropLeft = 10, cropTop = 10, cropRight = 200, cropBottom = 300
            )
        )
        // 裁剪区无效（空/反向）也拒绝
        assertFalse(
            ShizukuCaptureUserService.isTextBoundsWithinCrop(
                left = 20, top = 30, right = 180, bottom = 90,
                cropLeft = 200, cropTop = 10, cropRight = 10, cropBottom = 300
            )
        )
    }

    @Test
    fun `parseScreenReadJson handles invalid JSON gracefully`() {
        val parsed = ShizukuCaptureBackend.parseScreenReadJson("not-json")
        assertEquals(ScreenReadStatus.ERROR, parsed.status)
    }

    @Test
    fun `isLikelyProtectedBlackFrame detects pure black and allows dark mode UI`() {
        val black = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        black.eraseColor(Color.BLACK)
        assertTrue(ShizukuCaptureBackend.isLikelyProtectedBlackFrame(black))
        black.recycle()

        val darkUi = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        darkUi.eraseColor(Color.BLACK)
        // Paint a dark-mode grey header strip
        for (x in 0 until 120) {
            for (y in 0 until 20) {
                darkUi.setPixel(x, y, Color.rgb(30, 30, 30))
            }
        }
        assertFalse(ShizukuCaptureBackend.isLikelyProtectedBlackFrame(darkUi))
        darkUi.recycle()
    }
}
