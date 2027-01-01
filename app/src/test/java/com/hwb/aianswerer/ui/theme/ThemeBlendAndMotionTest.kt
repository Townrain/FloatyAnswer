package com.hwb.aianswerer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.components.SHEET_CLOSE_MILLIS
import com.hwb.aianswerer.ui.components.SHEET_MIN_CLOSE_MILLIS
import com.hwb.aianswerer.ui.components.iosBottomSheetCloseDurationMs
import com.hwb.aianswerer.ui.components.iosBottomSheetScrimAlpha
import com.hwb.aianswerer.ui.components.liquidGlassCardElevation
import com.hwb.aianswerer.ui.components.resolveQuickPanelVisual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 主题插值与动效几何辅助函数的纯逻辑回归：
 * - [Th.mix] 颜色/浮点端点、中点与越界钳制
 * - [liquidGlassCardElevation] 浅色 10dp / 深色 12dp 插值方向
 * - [iosBottomSheetScrimAlpha] / [iosBottomSheetCloseDurationMs] 单调淡出与按距缩短收尾
 */
class ThemeBlendAndMotionTest {

    private fun themeAtMix(lightMix: Float): Th =
        ThemePresets.LiquidGlassLight.copy(isLight = lightMix >= 0.5f, lightMix = lightMix)

    @Test
    fun `Th mix blends colors between dark at 0 and light at 1`() {
        val light = Color(1f, 1f, 1f, 1f)
        val dark = Color(0f, 0f, 0f, 1f)

        assertEquals(dark, themeAtMix(0f).mix(light = light, dark = dark))
        assertEquals(light, themeAtMix(1f).mix(light = light, dark = dark))

        // Compose Color lerp 在 Oklab 感知空间（预乘 alpha）插值，验证端点与中点一致且严格落在两端之间
        val mid = themeAtMix(0.5f).mix(light = light, dark = dark)
        assertEquals(lerp(dark, light, 0.5f), mid)
        assertTrue("mid.red should lie strictly between dark and light, was ${mid.red}", mid.red in 0.01f..0.99f)

        // 含透明度颜色的 alpha 线性插值（sRGB Color 以 8-bit 量化存储，误差 <= 1/255）
        val translucentMid = themeAtMix(0.5f).mix(
            light = Color(1f, 1f, 1f, 0.8f),
            dark = Color(0f, 0f, 0f, 0.2f)
        )
        assertEquals(0.5f, translucentMid.alpha, 1f / 255f)
    }

    @Test
    fun `Th mix clamps out-of-range lightMix values`() {
        val light = Color(0.8f, 0.9f, 1.0f, 1.0f)
        val dark = Color(0.1f, 0.2f, 0.3f, 0.4f)

        assertEquals(dark, themeAtMix(-0.5f).mix(light = light, dark = dark))
        assertEquals(light, themeAtMix(1.8f).mix(light = light, dark = dark))

        assertEquals(0.1f, themeAtMix(-0.3f).mix(light = 0.5f, dark = 0.1f), 1e-5f)
        assertEquals(0.5f, themeAtMix(1.4f).mix(light = 0.5f, dark = 0.1f), 1e-5f)
        assertEquals(0.3f, themeAtMix(0.5f).mix(light = 0.5f, dark = 0.1f), 1e-5f)
    }

    @Test
    fun `liquidGlassCardElevation maps light to 10dp and dark to 12dp`() {
        assertEquals(12.dp, liquidGlassCardElevation(0f))
        assertEquals(10.dp, liquidGlassCardElevation(1f))
        assertEquals(11.dp, liquidGlassCardElevation(0.5f))
        assertEquals(12.dp, liquidGlassCardElevation(-0.4f))
        assertEquals(10.dp, liquidGlassCardElevation(1.6f))
    }

    @Test
    fun `iosBottomSheetScrimAlpha decreases monotonically when closing past halfway`() {
        val sheetHeight = 600f
        val draggedOffset = 0.85f * sheetHeight
        val startAlpha = iosBottomSheetScrimAlpha(progress = 1f, dragOffsetPx = draggedOffset, sheetHeightPx = sheetHeight)
        assertEquals(0.15f, startAlpha, 1e-4f)

        // 折算为单一 effectiveProgress 后平滑归零，遮罩不得先变暗再淡出
        val effectiveProgress = 1f - draggedOffset / sheetHeight
        var prev = startAlpha
        for (step in 1..20) {
            val p = effectiveProgress * (1f - step / 20f)
            val alpha = iosBottomSheetScrimAlpha(progress = p, dragOffsetPx = 0f, sheetHeightPx = sheetHeight)
            assertTrue("scrim alpha darkened at step $step: prev=$prev, current=$alpha", alpha <= prev + 1e-5f)
            prev = alpha
        }
        assertEquals(0f, prev, 1e-5f)
    }

    @Test
    fun `iosBottomSheetCloseDurationMs scales with remaining distance and handles overdrag`() {
        val h = 500f
        assertEquals(SHEET_CLOSE_MILLIS, iosBottomSheetCloseDurationMs(currentOffsetPx = 0f, sheetHeightPx = h))
        assertEquals(SHEET_CLOSE_MILLIS / 2, iosBottomSheetCloseDurationMs(currentOffsetPx = 250f, sheetHeightPx = h))
        assertEquals(SHEET_MIN_CLOSE_MILLIS, iosBottomSheetCloseDurationMs(currentOffsetPx = 450f, sheetHeightPx = h))
        assertEquals(0, iosBottomSheetCloseDurationMs(currentOffsetPx = h, sheetHeightPx = h))
        assertEquals(0, iosBottomSheetCloseDurationMs(currentOffsetPx = h + 120f, sheetHeightPx = h))
    }

    @Test
    fun `AnthropicLight keeps zero shadow and specular tokens while blending smoothly`() {
        val ant = ThemePresets.AnthropicLight
        assertEquals(0f, ant.ch.shd.alpha, 1e-5f)
        assertEquals(0f, ant.ch.specT.alpha, 1e-5f)
        assertEquals(0f, ant.ch.specB.alpha, 1e-5f)

        val dark = ThemePresets.LiquidGlassDark
        assertTrue(ant.blend(dark, -0.2f) === ant)
        assertTrue(ant.blend(dark, 1.2f) === dark)
        val mid = ant.blend(dark, 0.5f)
        assertTrue("mid shadow alpha should interpolate smoothly", mid.ch.shd.alpha in 0.05f..0.40f)
    }

    @Test
    fun `all built in presets produce valid M3 schemes and smooth QuickToggles visuals`() {
        for (spec in ThemePresets.BUILT_IN.values) {
            for (preset in listOf(spec.light, spec.dark)) {
                val scheme = preset.toColorScheme()
                assertEquals(preset.p, scheme.primary)
                assertEquals(preset.bg1, scheme.background)
                assertEquals(1f, scheme.surface.alpha, 1e-4f)

                val visual = resolveQuickPanelVisual(preset)
                assertTrue("${spec.id} panelTop alpha >= 0.90", visual.panelTop.alpha >= 0.90f)
                assertTrue("${spec.id} panelBottom alpha >= 0.90", visual.panelBottom.alpha >= 0.90f)
                assertTrue("${spec.id} idleBtnBg alpha >= 0.95", visual.idleBtnBg.alpha >= 0.95f)
                assertTrue("${spec.id} idleIconTint alpha >= 0.80", visual.idleIconTint.alpha >= 0.80f)
                assertEquals(1f, visual.enabledIconTint.alpha, 1e-4f)
            }
            val lightVisual = resolveQuickPanelVisual(spec.light)
            val darkVisual = resolveQuickPanelVisual(spec.dark)
            val midVisual = resolveQuickPanelVisual(spec.light.blend(spec.dark, 0.5f))
            assertNotEquals(lightVisual.idleIconTint, midVisual.idleIconTint)
            assertNotEquals(darkVisual.idleIconTint, midVisual.idleIconTint)
            assertNotEquals(lightVisual.idleBtnBorder, midVisual.idleBtnBorder)
            assertNotEquals(darkVisual.idleBtnBorder, midVisual.idleBtnBorder)
        }
    }
}
