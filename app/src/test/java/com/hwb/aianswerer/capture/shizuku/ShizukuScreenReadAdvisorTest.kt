package com.hwb.aianswerer.capture.shizuku

import com.hwb.aianswerer.capture.ScreenReadStatus
import com.hwb.aianswerer.capture.ShizukuScreenReadResult
import com.hwb.aianswerer.config.AppConfig
import org.junit.Assert.*
import org.junit.Test

class ShizukuScreenReadAdvisorTest {

    private val alwaysQuestion: (String) -> Boolean = { true }
    private val neverQuestion: (String) -> Boolean = { false }

    @Test
    fun `shouldSkipScreenRead returns FORCE_VISION when forceVision enabled`() {
        val reason = ShizukuScreenReadAdvisor.shouldSkipScreenRead(
            forceVision = true,
            cropMode = AppConfig.CROP_MODE_FULL,
            hasSavedCropRect = false
        )
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.FORCE_VISION, reason)
    }

    @Test
    fun `shouldSkipScreenRead returns CROP_EACH_REQUIRED in crop each mode`() {
        val reason = ShizukuScreenReadAdvisor.shouldSkipScreenRead(
            forceVision = false,
            cropMode = AppConfig.CROP_MODE_EACH,
            hasSavedCropRect = true
        )
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.CROP_EACH_REQUIRED, reason)
    }

    @Test
    fun `shouldSkipScreenRead returns CROP_ONCE_UNSET before first crop selection, then null after saved`() {
        assertEquals(
            ShizukuScreenReadAdvisor.FallbackReason.CROP_ONCE_UNSET,
            ShizukuScreenReadAdvisor.shouldSkipScreenRead(false, AppConfig.CROP_MODE_ONCE, false)
        )
        assertNull(
            ShizukuScreenReadAdvisor.shouldSkipScreenRead(false, AppConfig.CROP_MODE_ONCE, true)
        )
    }

    @Test
    fun `decideAfterRead uses screen text directly when clean text question without image`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "1. 地球是太阳系中的第几颗行星？\nA. 第一颗 B. 第二颗 C. 第三颗 D. 第四颗",
            hasContentImage = false
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = true,
            outputLanguage = "中文"
        )
        assertTrue(decision is ShizukuScreenReadAdvisor.Decision.UseScreenText)
        val useText = decision as ShizukuScreenReadAdvisor.Decision.UseScreenText
        assertEquals("Shizuku 读屏", useText.channelLabel)
        assertTrue(useText.text.contains("地球是太阳系"))
    }

    @Test
    fun `decideAfterRead falls back to VLM when image detected and VLM enabled and configured`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "如图所示，求阴影部分面积？A. 10 B. 12 C. 14 D. 16",
            hasContentImage = true,
            imageReason = "content_image(420x300)"
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = true,
            outputLanguage = "中文"
        )
        assertTrue(decision is ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot)
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertTrue(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.IMAGE_DETECTED, fallback.reason)
        assertEquals("检测到题图 → VLM", fallback.channelLabel)
        assertNull(fallback.warningMessage)
    }

    @Test
    fun `decideAfterRead falls back to OCR when VLM enabled but not configured`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.UNAVAILABLE,
            errorMessage = "UiAutomation conflict"
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = false,
            outputLanguage = "中文"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertFalse(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.READ_UNAVAILABLE, fallback.reason)
        assertTrue(fallback.warningMessage?.contains("未配置视觉模型") == true)
    }

    @Test
    fun `decideAfterRead falls back to OCR when VLM off and image present with short text`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "第 1 题",
            hasContentImage = true,
            imageReason = "web_image(300x120)"
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = neverQuestion,
            vlmEnabled = false,
            vlmConfigured = false,
            outputLanguage = "中文"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertFalse(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.IMAGE_DETECTED, fallback.reason)
        assertEquals("检测到图片 → OCR", fallback.channelLabel)
    }

    @Test
    fun `decideAfterRead falls back when text contains garbled formula placeholder`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "已知函数 f(x) = [公式] 的导数为？A. 0 B. 1",
            hasContentImage = false
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = true,
            outputLanguage = "中文"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertTrue(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.FORMULA_OR_GARBLED, fallback.reason)
    }

    @Test
    fun `decideAfterRead warns when falling back to OCR for VLM-required language`() {
        val result = ShizukuScreenReadResult(status = ScreenReadStatus.EMPTY)
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = false,
            vlmConfigured = false,
            outputLanguage = "Русский (VLM)"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertFalse(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.EMPTY_TEXT, fallback.reason)
        assertTrue(fallback.warningMessage?.contains("建议开启 VLM") == true)
    }

    @Test
    fun `decideAfterRead falls back to OCR when read text does not look like question`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "首页 发现 我的设置",
            hasContentImage = false
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = neverQuestion,
            vlmEnabled = false,
            vlmConfigured = false,
            outputLanguage = "中文"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertFalse(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.NOT_A_QUESTION, fallback.reason)
    }

    @Test
    fun `decideAfterRead falls back with CROP_TEXT_INCOMPLETE when crop text is incomplete and VLM enabled`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "这是一道裁剪区内完整题目？A. 1 B. 2",
            hasContentImage = false,
            textSelectionIncomplete = true
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = true,
            outputLanguage = "中文"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertTrue(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.CROP_TEXT_INCOMPLETE, fallback.reason)
        assertEquals("裁剪文本不完整 → VLM", fallback.channelLabel)
        assertNull(fallback.warningMessage)
    }

    @Test
    fun `decideAfterRead CROP_TEXT_INCOMPLETE uses OCR when VLM not effectively configured`() {
        val result = ShizukuScreenReadResult(
            status = ScreenReadStatus.OK,
            text = "裁剪区内文本但可能有跨框节点",
            hasContentImage = true,
            imageReason = "content_image(300x200)",
            textSelectionIncomplete = true
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = result,
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = false,
            outputLanguage = "中文"
        )
        val fallback = decision as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertFalse(fallback.useVlm)
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.CROP_TEXT_INCOMPLETE, fallback.reason)
        assertEquals("裁剪文本不完整 → OCR", fallback.channelLabel)
        assertTrue(fallback.warningMessage?.contains("未配置视觉模型") == true)
    }

    @Test
    fun `decideAfterRead keeps unavailable and empty reasons ahead of CROP_TEXT_INCOMPLETE`() {
        val unavailable = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = ShizukuScreenReadResult(
                status = ScreenReadStatus.UNAVAILABLE,
                text = "ignored",
                textSelectionIncomplete = true
            ),
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = true,
            outputLanguage = "中文"
        ) as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.READ_UNAVAILABLE, unavailable.reason)

        val empty = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = ShizukuScreenReadResult(
                status = ScreenReadStatus.EMPTY,
                text = "",
                textSelectionIncomplete = true
            ),
            looksLikeQuestion = alwaysQuestion,
            vlmEnabled = true,
            vlmConfigured = true,
            outputLanguage = "中文"
        ) as ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot
        assertEquals(ShizukuScreenReadAdvisor.FallbackReason.EMPTY_TEXT, empty.reason)
    }
}
