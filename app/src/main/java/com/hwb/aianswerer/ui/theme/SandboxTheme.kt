package com.hwb.aianswerer.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ── Typography (clean geometric SansSerif for CY Liquid Glass) ──
object DW {
    val DisplayLarge = TextStyle(fontSize = 36.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, lineHeight = 44.sp, letterSpacing = (-0.6).sp)
    val HeadlineMedium = TextStyle(fontSize = 28.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, lineHeight = 36.sp, letterSpacing = (-0.3).sp)
    val TitleLarge = TextStyle(fontSize = 22.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
    val TitleMedium = TextStyle(fontSize = 18.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, lineHeight = 26.sp)
    val BodyLarge = TextStyle(fontSize = 17.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, lineHeight = 28.sp)
    val BodyMedium = TextStyle(fontSize = 15.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
    val BodySmall = TextStyle(fontSize = 13.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, lineHeight = 19.sp)
    val LabelLarge = TextStyle(fontSize = 15.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, lineHeight = 22.sp)
    val LabelMedium = TextStyle(fontSize = 13.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, lineHeight = 17.sp)
    val LabelSmall = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, lineHeight = 15.sp, letterSpacing = 0.2.sp)
}

// ── Theme Data ──
data class Th(
    val bg1: Color, val bg2: Color, val bg3: Color, val bg4: Color, val bg5: Color,
    val p: Color, val pe: Color, val pd: Color, val pc: Color, val opc: Color,
    val ok: Color,
    val ob: Color, val osv: Color,
    val gt: Color, val gb: Color, val gdp: Color,
    val ht: Color, val hdp: Color,
    val ac: Color, val ua: Color, val ual: Color, val to: Color, val err: Color, val w: Color,
    val isLight: Boolean,
    /**
     * 深浅色过渡进度：1 = 浅色，0 = 深色。
     * 切换外观时由 [ThemeManager.getCurrentTheme] 连续插值，所有 isLight 硬分支请改用 [mix] 取色，
     * 这样过渡过程中不会在某一帧突然跳色。
     */
    val lightMix: Float = if (isLight) 1f else 0f,
    /** 表面材质 token（玻璃高光 / 投影 / 细线 / 背景光晕等），随主题预设与深浅色一起插值 */
    val ch: ThChrome = if (isLight) ThChrome.LIQUID_GLASS_LIGHT else ThChrome.LIQUID_GLASS_DARK
) {
    val isMiuix: Boolean get() = false
    /**
     * 所有内置主题共用「描边式表面」组件结构（卡片 1dp 描边 + 可选高光 / 投影），
     * 各主题的质感差异全部由 [ch] 材质 token 决定（扁平主题把高光、彩色光晕设为透明 / 0）。
     */
    val isLiquidGlass: Boolean get() = true
}

/** 大标题 / 品牌字标字体：Anthropic 等编辑风主题使用衬线体 */
val Th.displayFont: FontFamily get() = if (ch.serif) FontFamily.Serif else FontFamily.SansSerif

/** 按当前过渡进度在浅色/深色取色之间插值 */
fun Th.mix(light: Color, dark: Color): Color = lerp(dark, light, lightMix.coerceIn(0f, 1f))

/** 按当前过渡进度在浅色/深色浮点数值（如透明度）之间插值 */
fun Th.mix(light: Float, dark: Float): Float = dark + (light - dark) * lightMix.coerceIn(0f, 1f)

/** 悬浮窗 / 模态弹窗的高对比不透明底板顶色（跨第三方浅/深色应用保持清晰可读） */
fun Th.floatingPanelTop(): Color = ch.pTop

/** 悬浮窗 / 模态弹窗的高对比不透明底板底色 */
fun Th.floatingPanelBottom(): Color = ch.pBot

/** 悬浮窗 / 模态弹窗的高对比背景笔刷 */
fun Th.floatingPanelBrush(): Brush = Brush.verticalGradient(
    listOf(floatingPanelTop(), floatingPanelBottom()),
    endY = Float.POSITIVE_INFINITY
)

/** 悬浮窗 / 模态弹窗边框色 */
fun Th.floatingPanelBorder(): Color = ch.pBdr

/** Liquid Glass 卡片顶边 1px 镜面高光色 */
fun Th.topSpecularHighlight(): Color = ch.specT

/** Liquid Glass 卡片底边微弱内反光色 */
fun Th.bottomSpecularRim(): Color = ch.specB

val LH by lazy { ThemePresets.LiquidGlassLight }

val DH by lazy { ThemePresets.LiquidGlassDark }

/** 根据背景色相对亮度自动选择高对比前景色（严格比较 WCAG 相对对比度）。 */
fun Color.contrastOnColor(
    darkInk: Color = Color(0xFF0E131A),
    lightInk: Color = Color.White
): Color {
    val bgLum = luminance()
    val lightLum = lightInk.luminance()
    val darkLum = darkInk.luminance()
    val lightContrast = (maxOf(lightLum, bgLum) + 0.05f) / (minOf(lightLum, bgLum) + 0.05f)
    val darkContrast = (maxOf(darkLum, bgLum) + 0.05f) / (minOf(darkLum, bgLum) + 0.05f)
    return if (darkContrast > lightContrast) darkInk else lightInk
}

/** 顶层窗口分发的动画主题，避免同一窗口内每个组件各自创建独立的调色板 Animatable。 */
val LocalSandboxTheme = compositionLocalOf<Th?> { null }

// ── Constants ──
val BtnR = 32.dp; val CardR = 24.dp; val ChipR = 20.dp; val CardPad = 24.dp

// ── Theme Accessor ──
@Composable
fun sandboxTheme(): Th {
    LocalSandboxTheme.current?.let { return it }
    if (androidx.compose.ui.platform.LocalInspectionMode.current) {
        return if (isSystemInDarkTheme()) DH else LH
    }
    return ThemeManager.getCurrentTheme()
}

// ── Preview Helper ──
@Composable
fun Themed(t: Th = LH, content: @Composable (Th) -> Unit) {
    val scheme = remember(t) { t.toColorScheme() }
    CompositionLocalProvider(
        LocalIsDarkMode provides !t.isLight,
        LocalSandboxTheme provides t
    ) {
        androidx.compose.material3.MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography
        ) { content(t) }
    }
}

// ── Glass Surface ──
@Composable
fun Glass(modifier: Modifier, t: Th, p: Dp = CardPad, r: Dp = CardR, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(r)
    Box(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(t.gt, t.gdp), endY = Float.POSITIVE_INFINITY), shape)
            .border(1.dp, t.gb, shape)
            .padding(p)
    ) {
        androidx.compose.foundation.layout.Column { content() }
    }
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun SandboxThemePreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(16.dp)) {
            Glass(Modifier, t) {
                Text("液态玻璃卡片标题", style = DW.TitleMedium.copy(color = t.ob))
                Text("Themed + Glass 预览", style = DW.BodySmall.copy(color = t.osv))
            }
        }
    }
}
