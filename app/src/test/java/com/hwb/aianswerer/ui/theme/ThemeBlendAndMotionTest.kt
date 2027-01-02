package com.hwb.aianswerer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.ui.components.SHEET_CLOSE_MILLIS
import com.hwb.aianswerer.ui.components.SHEET_MIN_CLOSE_MILLIS
import com.hwb.aianswerer.ui.components.iosBottomSheetCloseDurationMs
import com.hwb.aianswerer.ui.components.iosBottomSheetScrimAlpha
import com.hwb.aianswerer.ui.components.liquidGlassCardElevation
import com.hwb.aianswerer.ui.components.pillVisual
import com.hwb.aianswerer.ui.components.resolveQuickPanelVisual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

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
    fun `AnthropicLight and flat dark presets keep zero shadow tokens while blending smoothly`() {
        val ant = ThemePresets.AnthropicLight
        assertEquals(0f, ant.ch.shd.alpha, 1e-5f)
        assertEquals(0f, ant.ch.specT.alpha, 1e-5f)
        assertEquals(0f, ant.ch.specB.alpha, 1e-5f)
        assertEquals(0f, ThemePresets.AnthropicDark.ch.shd.alpha, 1e-5f)
        assertEquals(0f, ThemePresets.AnthropicDark.ch.specT.alpha, 1e-5f)
        assertEquals(0f, ThemePresets.LinearDark.ch.shd.alpha, 1e-5f)

        val dark = ThemePresets.LiquidGlassDark
        assertTrue(ant.blend(dark, -0.2f) === ant)
        assertTrue(ant.blend(dark, 1.2f) === dark)
        val mid = ant.blend(dark, 0.5f)
        assertTrue("mid shadow alpha should interpolate smoothly", mid.ch.shd.alpha in 0.05f..0.40f)
    }

    @Test
    fun `all built in presets produce opaque M3 schemes, legible contrast, and smooth QuickToggles visuals`() {
        for (spec in ThemePresets.BUILT_IN.values) {
            for (preset in listOf(spec.light, spec.dark)) {
                val tag = "${spec.id}/${if (preset.isLight) "light" else "dark"}"
                val scheme = preset.toColorScheme()
                assertEquals(preset.p, scheme.primary)
                assertEquals(preset.bg1, scheme.background)
                assertEquals("$tag surface must be opaque", 1f, scheme.surface.alpha, 1e-4f)
                assertEquals("$tag surfaceVariant must be opaque", 1f, scheme.surfaceVariant.alpha, 1e-4f)
                assertEquals("$tag secondaryContainer must be opaque", 1f, scheme.secondaryContainer.alpha, 1e-4f)
                assertEquals("$tag tertiaryContainer must be opaque", 1f, scheme.tertiaryContainer.alpha, 1e-4f)
                assertEquals("$tag errorContainer must be opaque", 1f, scheme.errorContainer.alpha, 1e-4f)
                assertEquals("$tag surfaceContainer must be opaque", 1f, scheme.surfaceContainer.alpha, 1e-4f)
                assertEquals("$tag surfaceContainerHigh must be opaque", 1f, scheme.surfaceContainerHigh.alpha, 1e-4f)
                assertEquals("$tag outlineVariant must be opaque", 1f, scheme.outlineVariant.alpha, 1e-4f)

                val cardSurface = preset.gt.compositeOver(preset.bg1)
                val subSurface = preset.ch.sub.compositeOver(cardSurface)
                val segISurface = preset.ch.segI.compositeOver(subSurface)
                val segIPcSurface = preset.ch.segIPc.compositeOver(subSurface)

                assertTrue(
                    "$tag ob/bg1 contrast >= 10.0",
                    contrastRatio(preset.ob, preset.bg1) >= 10.0
                )
                assertTrue(
                    "$tag osv/card contrast >= 4.5",
                    contrastRatio(preset.osv, cardSurface) >= 4.5
                )
                assertTrue(
                    "$tag opc/segIPc contrast >= 4.5",
                    contrastRatio(preset.opc, segIPcSurface) >= 4.5
                )
                val minSegI = if (preset.isLight) 3.5 else 4.5
                assertTrue(
                    "$tag p/segI contrast >= $minSegI (actual=${"%.2f".format(contrastRatio(preset.p, segISurface))})",
                    contrastRatio(preset.p, segISurface) >= minSegI
                )
                assertTrue(
                    "$tag onTertiary/tertiary contrast >= 4.5",
                    contrastRatio(scheme.onTertiary, scheme.tertiary) >= 4.5
                )
                assertTrue(
                    "$tag onPrimary/primary contrast >= 4.5 (actual=${"%.2f".format(contrastRatio(scheme.onPrimary, scheme.primary))})",
                    contrastRatio(scheme.onPrimary, scheme.primary) >= 4.5
                )
                assertTrue(
                    "$tag onError/error contrast >= 4.5 (actual=${"%.2f".format(contrastRatio(scheme.onError, scheme.error))})",
                    contrastRatio(scheme.onError, scheme.error) >= 4.5
                )
                assertTrue(
                    "$tag onErrorContainer/errorContainer contrast >= 4.5 (actual=${"%.2f".format(contrastRatio(scheme.onErrorContainer, scheme.errorContainer))})",
                    contrastRatio(scheme.onErrorContainer, scheme.errorContainer) >= 4.5
                )
                val listenPill = pillVisual(
                    status = FloatingStatus.Idle,
                    isRecording = false,
                    isImageCollecting = false,
                    t = preset,
                    isAudioListening = true
                )
                val listenIconOpaque = listenPill.iconTint.compositeOver(preset.ok)
                assertTrue(
                    "$tag listening pill icon contrast >= 3.5 (actual=${"%.2f".format(contrastRatio(listenIconOpaque, preset.ok))})",
                    contrastRatio(listenIconOpaque, preset.ok) >= 3.5
                )
                val audioModePill = pillVisual(
                    status = FloatingStatus.Idle,
                    isRecording = false,
                    isImageCollecting = false,
                    t = preset,
                    isAudioListening = false,
                    isAudioMode = true
                )
                val audioModeIconOpaque = audioModePill.iconTint.compositeOver(AudioModeTeal)
                assertTrue(
                    "$tag audio mode standby pill icon contrast >= 3.5 (actual=${"%.2f".format(contrastRatio(audioModeIconOpaque, AudioModeTeal))})",
                    contrastRatio(audioModeIconOpaque, AudioModeTeal) >= 3.5
                )

                val visual = resolveQuickPanelVisual(preset)
                assertTrue("$tag panelTop alpha >= 0.90", visual.panelTop.alpha >= 0.90f)
                assertTrue("$tag panelBottom alpha >= 0.90", visual.panelBottom.alpha >= 0.90f)
                assertTrue("$tag idleBtnBg alpha >= 0.95", visual.idleBtnBg.alpha >= 0.95f)
                assertTrue("$tag idleIconTint alpha >= 0.80", visual.idleIconTint.alpha >= 0.80f)
                assertEquals(1f, visual.enabledIconTint.alpha, 1e-4f)
                // 图标与边框应直接沿用主题墨色 ob，避免深色态丢失暖象牙等色相
                assertEquals(preset.ob.red, visual.idleIconTint.red, 1e-3f)
                assertEquals(preset.ob.green, visual.idleIconTint.green, 1e-3f)
                assertEquals(preset.ob.blue, visual.idleIconTint.blue, 1e-3f)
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

    private fun contrastRatio(c1: Color, c2: Color): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun relativeLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
