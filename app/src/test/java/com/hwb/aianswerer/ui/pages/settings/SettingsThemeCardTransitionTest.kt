package com.hwb.aianswerer.ui.pages.settings

import com.hwb.aianswerer.ui.theme.ThemePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsThemeCardTransitionTest {

    @Test
    fun `themePresetSlideDirection follows left-to-right preset ordering`() {
        assertEquals(1, themePresetSlideDirection(ThemePresets.LIQUID_GLASS, ThemePresets.ANTHROPIC))
        assertEquals(1, themePresetSlideDirection(ThemePresets.LIQUID_GLASS, ThemePresets.LINEAR))
        assertEquals(1, themePresetSlideDirection(ThemePresets.ANTHROPIC, ThemePresets.LINEAR))

        assertEquals(-1, themePresetSlideDirection(ThemePresets.LINEAR, ThemePresets.ANTHROPIC))
        assertEquals(-1, themePresetSlideDirection(ThemePresets.LINEAR, ThemePresets.LIQUID_GLASS))
        assertEquals(-1, themePresetSlideDirection(ThemePresets.ANTHROPIC, ThemePresets.LIQUID_GLASS))

        assertEquals(0, themePresetSlideDirection(ThemePresets.ANTHROPIC, ThemePresets.ANTHROPIC))
    }

    @Test
    fun `themePresetSlideDirection normalizes legacy preset ids`() {
        assertEquals(1, themePresetSlideDirection("claude_warm", "midnight_slate"))
        assertEquals(-1, themePresetSlideDirection("midnight_slate", "claude_warm"))
        assertEquals(0, themePresetSlideDirection("claude_warm", ThemePresets.ANTHROPIC))
    }

    @Test
    fun `presetPreviewStaggerDelayMs increases monotonically from zero`() {
        assertEquals(0, presetPreviewStaggerDelayMs(-2))
        assertEquals(0, presetPreviewStaggerDelayMs(0))
        val d1 = presetPreviewStaggerDelayMs(1)
        val d2 = presetPreviewStaggerDelayMs(2)
        assertTrue("second card delay should be positive: $d1", d1 > 0)
        assertTrue("third card delay should exceed second: $d2 vs $d1", d2 > d1)
    }

    @Test
    fun `presetPreviewBreathScale rests at 1 at endpoints and dips gently mid-transition`() {
        assertEquals(1f, presetPreviewBreathScale(0f), 1e-5f)
        assertEquals(1f, presetPreviewBreathScale(1f), 1e-5f)
        assertEquals(1f, presetPreviewBreathScale(-0.3f), 1e-5f)
        assertEquals(1f, presetPreviewBreathScale(1.4f), 1e-5f)

        val mid = presetPreviewBreathScale(0.5f)
        assertTrue("mid-transition breath scale should dip gently around 0.98, was $mid", mid in 0.97f..0.99f)
        // 对称性：浅→深 与 深→浅 曲线一致
        assertEquals(presetPreviewBreathScale(0.25f), presetPreviewBreathScale(0.75f), 1e-5f)
    }

    @Test
    fun `computeSelectionFrameRect aligns cleanly to card slots in LTR and RTL without width distortion`() {
        // 3 列布局：总宽 320，间距 10 → 单卡宽 100，槽位起点 0 / 110 / 220
        val slot0 = computeSelectionFrameRect(0f, count = 3, totalWidth = 320f, gapPx = 10f)
        val slot1 = computeSelectionFrameRect(1f, count = 3, totalWidth = 320f, gapPx = 10f)
        val slot2 = computeSelectionFrameRect(2f, count = 3, totalWidth = 320f, gapPx = 10f)

        assertEquals(0f, slot0.left, 1e-4f)
        assertEquals(100f, slot0.width, 1e-4f)
        assertEquals(110f, slot1.left, 1e-4f)
        assertEquals(100f, slot1.width, 1e-4f)
        assertEquals(220f, slot2.left, 1e-4f)
        assertEquals(100f, slot2.width, 1e-4f)

        // 中途滑行保持单卡净宽不变
        val mid = computeSelectionFrameRect(0.5f, count = 3, totalWidth = 320f, gapPx = 10f)
        assertEquals(55f, mid.left, 1e-4f)
        assertEquals(100f, mid.width, 1e-4f)

        // RTL 镜像：index 0 在最右（220），index 2 在最左（0）
        val rtl0 = computeSelectionFrameRect(0f, count = 3, totalWidth = 320f, gapPx = 10f, isRtl = true)
        val rtl2 = computeSelectionFrameRect(2f, count = 3, totalWidth = 320f, gapPx = 10f, isRtl = true)
        assertEquals(220f, rtl0.left, 1e-4f)
        assertEquals(0f, rtl2.left, 1e-4f)
    }

    @Test
    fun `computeSelectionFrameRect clamps out-of-range animated index inside container bounds`() {
        val overshootRight = computeSelectionFrameRect(2.15f, count = 3, totalWidth = 320f, gapPx = 10f)
        assertEquals(220f, overshootRight.left, 1e-4f)
        assertEquals(100f, overshootRight.width, 1e-4f)

        val overshootLeft = computeSelectionFrameRect(-0.15f, count = 3, totalWidth = 320f, gapPx = 10f)
        assertEquals(0f, overshootLeft.left, 1e-4f)
        assertEquals(100f, overshootLeft.width, 1e-4f)
    }
}
