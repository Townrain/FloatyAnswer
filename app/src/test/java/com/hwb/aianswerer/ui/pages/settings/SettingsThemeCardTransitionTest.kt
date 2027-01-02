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
        assertTrue("mid-transition breath scale should dip gently around 0.972, was $mid", mid in 0.96f..0.985f)
        // 对称性：浅→深 与 深→浅 曲线一致
        assertEquals(presetPreviewBreathScale(0.25f), presetPreviewBreathScale(0.75f), 1e-5f)
    }

    @Test
    fun `computeSelectionFrameRect aligns cleanly to card slots at rest in LTR and RTL`() {
        // 3 列布局：总宽 320，间距 10 → 单卡宽 100，槽位起点 0 / 110 / 220
        val slot0 = computeSelectionFrameRect(0f, 0f, count = 3, totalWidth = 320f, gapPx = 10f)
        val slot1 = computeSelectionFrameRect(1f, 0f, count = 3, totalWidth = 320f, gapPx = 10f)
        val slot2 = computeSelectionFrameRect(2f, 0f, count = 3, totalWidth = 320f, gapPx = 10f)

        assertEquals(0f, slot0.left, 1e-4f)
        assertEquals(100f, slot0.width, 1e-4f)
        assertEquals(110f, slot1.left, 1e-4f)
        assertEquals(100f, slot1.width, 1e-4f)
        assertEquals(220f, slot2.left, 1e-4f)
        assertEquals(100f, slot2.width, 1e-4f)

        // RTL 镜像：index 0 在最右（220），index 2 在最左（0）
        val rtl0 = computeSelectionFrameRect(0f, 0f, count = 3, totalWidth = 320f, gapPx = 10f, isRtl = true)
        val rtl2 = computeSelectionFrameRect(2f, 0f, count = 3, totalWidth = 320f, gapPx = 10f, isRtl = true)
        assertEquals(220f, rtl0.left, 1e-4f)
        assertEquals(0f, rtl2.left, 1e-4f)
    }

    @Test
    fun `computeSelectionFrameRect stretches gently with velocity and clamps spring overshoot`() {
        val moving = computeSelectionFrameRect(1f, velocitySlotsPerSec = 6f, count = 3, totalWidth = 320f, gapPx = 10f)
        assertTrue("moving frame should stretch subtly above 100f, was ${moving.width}", moving.width in 101f..106f)
        assertEquals(160f, moving.left + moving.width * 0.5f, 1e-3f)

        // 过冲到边界外时必须严格钳制在 [0, totalWidth] 内，不得溢出容器
        val overshootRight = computeSelectionFrameRect(2.15f, velocitySlotsPerSec = 4f, count = 3, totalWidth = 320f, gapPx = 10f)
        assertTrue("right edge must not exceed totalWidth", overshootRight.left + overshootRight.width <= 320.001f)
        val overshootLeft = computeSelectionFrameRect(-0.15f, velocitySlotsPerSec = -4f, count = 3, totalWidth = 320f, gapPx = 10f)
        assertTrue("left edge must stay >= 0", overshootLeft.left >= 0f)
    }

    @Test
    fun `selectionFrameTravelIntensity is zero at rest and rises during travel`() {
        assertEquals(0f, selectionFrameTravelIntensity(1f, targetIndex = 1, velocitySlotsPerSec = 0f), 1e-5f)
        val midGlide = selectionFrameTravelIntensity(0.4f, targetIndex = 1, velocitySlotsPerSec = 3f)
        assertTrue("travel intensity should be high while gliding, was $midGlide", midGlide in 0.8f..1f)
        val nearEnd = selectionFrameTravelIntensity(0.95f, targetIndex = 1, velocitySlotsPerSec = 0.5f)
        assertTrue("travel intensity should taper gently near target, was $nearEnd", nearEnd in 0.05f..0.3f)
    }
}
