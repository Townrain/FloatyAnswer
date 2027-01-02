package com.hwb.aianswerer.ui.theme

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig

/**
 * 主题预设定义 —— 三套内置主题，每套都含浅色 / 深色两份调色板 + 材质 token：
 *
 * 1. 液态玻璃（CY Liquid Glass & OKLCH，默认）：Blue Haze 光学柔光底板 + 亮白磨砂玻璃 + 光学蓝 #156CDD
 * 2. Anthropic：参考 awesome-design-md 的 anthropic / claude DESIGN.md ——
 *    象牙纸底 #FAF9F5、燕麦色卡片、近黑墨色 #141413、陶土橙 #C96442 / #D97757，
 *    无投影、发丝细线分组、衬线大标题，安静的研究期刊气质
 * 3. Linear 夜幕：参考 awesome-design-md 的 linear.app DESIGN.md ——
 *    近黑画布 #08090A、炭灰面板 + 发丝描边、唯一彩色薰衣草蓝 #5E6AD2，精密克制的软件工艺感
 */
object ThemePresets {

    /** 默认内置主题 ID */
    const val LIQUID_GLASS = AppConfig.DEFAULT_THEME_PRESET
    const val ANTHROPIC = "anthropic"
    const val LINEAR = "linear_night"

    data class ThemePresetSpec(
        val id: String,
        val displayName: String,
        val subtitle: String,
        /** 英文徽章名 */
        val badge: String,
        val lightSubtitle: String,
        val darkSubtitle: String,
        val light: Th,
        val dark: Th,
        @StringRes val displayNameRes: Int,
        @StringRes val subtitleRes: Int,
        @StringRes val lightSubtitleRes: Int,
        @StringRes val darkSubtitleRes: Int
    )

    val BUILT_IN: Map<String, ThemePresetSpec> by lazy {
        linkedMapOf(
            LIQUID_GLASS to ThemePresetSpec(
                id = LIQUID_GLASS,
                displayName = "液态玻璃",
                subtitle = "光学磨砂 · 静态柔光",
                badge = "Liquid Glass",
                lightSubtitle = "透亮白玻 · 冰蓝柔光",
                darkSubtitle = "深海晶玻 · 渊蓝柔光",
                light = LiquidGlassLight,
                dark = LiquidGlassDark,
                displayNameRes = R.string.theme_preset_liquid_glass_name,
                subtitleRes = R.string.theme_preset_liquid_glass_subtitle,
                lightSubtitleRes = R.string.theme_preset_liquid_glass_light_subtitle,
                darkSubtitleRes = R.string.theme_preset_liquid_glass_dark_subtitle
            ),
            ANTHROPIC to ThemePresetSpec(
                id = ANTHROPIC,
                displayName = "Anthropic",
                subtitle = "象牙纸感 · 陶土橙",
                badge = "Anthropic",
                lightSubtitle = "象牙纸 · 燕麦卡片",
                darkSubtitle = "墨色夜读 · 陶土微光",
                light = AnthropicLight,
                dark = AnthropicDark,
                displayNameRes = R.string.theme_preset_anthropic_name,
                subtitleRes = R.string.theme_preset_anthropic_subtitle,
                lightSubtitleRes = R.string.theme_preset_anthropic_light_subtitle,
                darkSubtitleRes = R.string.theme_preset_anthropic_dark_subtitle
            ),
            LINEAR to ThemePresetSpec(
                id = LINEAR,
                displayName = "Linear 夜幕",
                subtitle = "精密深黑 · 薰衣草蓝",
                badge = "Linear",
                lightSubtitle = "冷白画布 · 发丝描边",
                darkSubtitle = "近黑画布 · 靛紫微光",
                light = LinearLight,
                dark = LinearDark,
                displayNameRes = R.string.theme_preset_linear_name,
                subtitleRes = R.string.theme_preset_linear_subtitle,
                lightSubtitleRes = R.string.theme_preset_linear_light_subtitle,
                darkSubtitleRes = R.string.theme_preset_linear_dark_subtitle
            )
        )
    }

    /** 已移除的旧版主题 ID → 现有主题的平滑迁移映射 */
    private val LEGACY_ALIASES = mapOf(
        "claude_warm" to ANTHROPIC,
        "midnight_slate" to LINEAR
    )

    /** 合法 ID 原样返回；旧版 ID 迁移到最接近的现有主题；其余（空值 / 未知）回落到 [LIQUID_GLASS] */
    fun normalizePresetId(presetId: String?): String = when {
        presetId == null -> LIQUID_GLASS
        presetId in BUILT_IN -> presetId
        else -> LEGACY_ALIASES[presetId] ?: LIQUID_GLASS
    }

    fun spec(presetId: String?): ThemePresetSpec = BUILT_IN.getValue(normalizePresetId(presetId))

    // ═══════════════════════════════════════════════
    //  液态玻璃 (CY Liquid Glass / OKLCH) — 静态光学版
    // ═══════════════════════════════════════════════
    val LiquidGlassLight by lazy {
        Th(
            bg1 = Color(0xFFEBF1F7), bg2 = Color(0xFFDFEAFA), bg3 = Color(0xFFBAD5F5),
            bg4 = Color(0xFFE4EEF8), bg5 = Color(0xFFD0E3F7),
            p = Color(0xFF156CDD), pe = Color(0xFF297CEF), pd = Color(0xFF0850AB),
            pc = Color(0xFFDCEBFF), opc = Color(0xFF0A397A),
            ok = Color(0xFF009B64),
            ob = Color(0xFF1C2025), osv = Color(0xFF494D54),
            gt = Color(0xB8FFFFFF), gb = Color(0xBDFFFFFF), gdp = Color(0x8AFFFFFF),
            ht = Color(0x99FFFFFF), hdp = Color(0x78FFFFFF),
            ac = Color(0xFFCD8800), ua = Color(0xFF156CDD), ual = Color(0xFF4D96F7),
            to = Color(0xFFB8CAE2), err = Color(0xFFD73337), w = Color.White,
            isLight = true,
            ch = ThChrome.LIQUID_GLASS_LIGHT
        )
    }

    val LiquidGlassDark by lazy {
        Th(
            bg1 = Color(0xFF050A13), bg2 = Color(0xFF0D1B30), bg3 = Color(0xFF1A3354),
            bg4 = Color(0xFF0F1D32), bg5 = Color(0xFF070B12),
            p = Color(0xFF4C99F8), pe = Color(0xFF6BB8FF), pd = Color(0xFF2B74D6),
            pc = Color(0xFF152D4D), opc = Color(0xFFDEEEFF),
            ok = Color(0xFF2FD093),
            ob = Color(0xFFEAF0F7), osv = Color(0xFF96A4B8),
            gt = Color(0xAD152236), gb = Color(0x38FFFFFF), gdp = Color(0x850D1626),
            ht = Color(0xCC09111E), hdp = Color(0xA60F1A2C),
            ac = Color(0xFFF0B243), ua = Color(0xFF4C99F8), ual = Color(0xFF84C4FF),
            to = Color(0xFF334766), err = Color(0xFFFF686B), w = Color.White,
            isLight = false,
            ch = ThChrome.LIQUID_GLASS_DARK
        )
    }

    // ═══════════════════════════════════════════════
    //  Anthropic — 象牙纸 · 燕麦卡片 · 陶土橙（编辑期刊风，零投影、发丝细线）
    // ═══════════════════════════════════════════════
    val AnthropicLight by lazy {
        Th(
            // 页面：Pampas 奶油纸底，卡片：Ivory 象牙白，形成温和的纸张层次
            bg1 = Color(0xFFF3F1EA), bg2 = Color(0xFFF0EEE6), bg3 = Color(0xFFEAE7DD),
            bg4 = Color(0xFFF2F0E8), bg5 = Color(0xFFEDEAE0),
            p = Color(0xFFC96442), pe = Color(0xFFD97757), pd = Color(0xFFA9583E),
            pc = Color(0xFFF6E7DE), opc = Color(0xFF5A2A18),
            ok = Color(0xFF3F8A58),
            ob = Color(0xFF141413), osv = Color(0xFF5E5D59),
            gt = Color(0xFFFAF9F5), gb = Color(0xFFDEDCD1), gdp = Color(0xFFF7F5EF),
            ht = Color(0xCCF3F1EA), hdp = Color(0xA6F0EEE6),
            ac = Color(0xFFB7841A), ua = Color(0xFFC96442), ual = Color(0xFFD97757),
            to = Color(0xFFD1CFC5), err = Color(0xFFC64545), w = Color.White,
            isLight = true,
            ch = ThChrome(
                sub = Color(0xFFF0EEE6), hair = Color(0xFFDEDCD1), solid = Color(0xF7FAF9F5),
                pTop = Color(0xFAFAF9F5), pBot = Color(0xF7F3F1EA), pBdr = Color(0xFFDEDCD1),
                specT = Color.Transparent, specB = Color.Transparent,
                shd = Color.Transparent,
                segI = Color(0xFFFAF9F5), segIPc = Color(0xFFF6E7DE), segB = Color(0xFFDEDCD1),
                tabC = Color(0xE6FAF9F5), tabI = Color(0x1FC96442),
                rimOnP = Color.Transparent, glow = 0.25f,
                shn = Color(0xFFDEDCD1), iri = Color(0x59D97757),
                o1 = Color(0x24D97757), o1m = Color(0x0AD97757),
                o2 = Color(0x99FFFFFF), o2m = Color(0x1AFFFFFF),
                o3 = Color(0x1FBFAE8F), o3m = Color(0x0ABFAE8F),
                qIdle = Color(0xFFEDEAE0), body = Color(0xFFFAF9F5), dotB = Color(0xFFFAF9F5),
                serif = true
            )
        )
    }

    val AnthropicDark by lazy {
        Th(
            bg1 = Color(0xFF1F1E1D), bg2 = Color(0xFF262624), bg3 = Color(0xFF2B2A27),
            bg4 = Color(0xFF22211F), bg5 = Color(0xFF1A1918),
            p = Color(0xFFD97757), pe = Color(0xFFDE8061), pd = Color(0xFFC96442),
            pc = Color(0xFF4A2D22), opc = Color(0xFFF5DDD2),
            ok = Color(0xFF6BBF86),
            ob = Color(0xFFFAF9F5), osv = Color(0xFFA09D96),
            gt = Color(0xFF30302E), gb = Color(0xFF3F3E3A), gdp = Color(0xFF2C2C2A),
            ht = Color(0xCC1F1E1D), hdp = Color(0xA6262624),
            ac = Color(0xFFE8A55A), ua = Color(0xFFD97757), ual = Color(0xFFE8A58C),
            to = Color(0xFF4A4945), err = Color(0xFFE06A6A), w = Color.White,
            isLight = false,
            ch = ThChrome(
                sub = Color(0xFF393835), hair = Color(0xFF45443F), solid = Color(0xF730302E),
                pTop = Color(0xF72B2A27), pBot = Color(0xF5232220), pBdr = Color(0xFF45443F),
                specT = Color.Transparent, specB = Color.Transparent,
                shd = Color.Transparent,
                segI = Color(0xFF262523), segIPc = Color(0xFF4A2D22), segB = Color(0xFF55534E),
                tabC = Color(0xE6262624), tabI = Color(0x29D97757),
                rimOnP = Color.Transparent, glow = 0.3f,
                shn = Color(0xFF3F3E3A), iri = Color(0x66D97757),
                o1 = Color(0x1FD97757), o1m = Color(0x0AD97757),
                o2 = Color.Transparent, o2m = Color.Transparent,
                o3 = Color(0x14E8A55A), o3m = Color(0x05E8A55A),
                qIdle = Color(0xFF3A3936), body = Color(0x0FFAF9F5), dotB = Color(0xFF30302E),
                serif = true
            )
        )
    }

    // ═══════════════════════════════════════════════
    //  Linear 夜幕 — 近黑画布 · 炭灰面板 · 薰衣草蓝（精密软件工艺风）
    // ═══════════════════════════════════════════════
    val LinearLight by lazy {
        Th(
            bg1 = Color(0xFFF7F8F8), bg2 = Color(0xFFF4F5F6), bg3 = Color(0xFFEEEFF1),
            bg4 = Color(0xFFF5F6F6), bg5 = Color(0xFFEFF0F2),
            p = Color(0xFF5E6AD2), pe = Color(0xFF717CE0), pd = Color(0xFF4B55B8),
            pc = Color(0xFFE6E8FA), opc = Color(0xFF262D7A),
            ok = Color(0xFF1F8F3A),
            ob = Color(0xFF16171A), osv = Color(0xFF62666D),
            gt = Color(0xFFFFFFFF), gb = Color(0xFFE3E4E8), gdp = Color(0xFFFCFCFD),
            ht = Color(0xCCF7F8F8), hdp = Color(0xA6F4F5F6),
            ac = Color(0xFFC7930F), ua = Color(0xFF5E6AD2), ual = Color(0xFF828FFF),
            to = Color(0xFFD0D3D9), err = Color(0xFFE5484D), w = Color.White,
            isLight = true,
            ch = ThChrome(
                sub = Color(0xFFF2F3F5), hair = Color(0xFFE3E4E8), solid = Color(0xF7FFFFFF),
                pTop = Color(0xFAFFFFFF), pBot = Color(0xF7F6F7F8), pBdr = Color(0xFFDFE1E5),
                specT = Color.Transparent, specB = Color.Transparent,
                shd = Color(0x1F16171A),
                segI = Color(0xFFFFFFFF), segIPc = Color(0xFFE6E8FA), segB = Color(0xFFE0E2E6),
                tabC = Color(0xE6FFFFFF), tabI = Color(0x1F5E6AD2),
                rimOnP = Color(0x33FFFFFF), glow = 0.5f,
                shn = Color(0xFFE3E4E8), iri = Color(0x59828FFF),
                o1 = Color(0x1F5E6AD2), o1m = Color(0x085E6AD2),
                o2 = Color(0x99FFFFFF), o2m = Color(0x1AFFFFFF),
                o3 = Color(0x14828FFF), o3m = Color(0x05828FFF),
                qIdle = Color(0xFFEDEEF1), body = Color(0xB3FFFFFF), dotB = Color(0xFFFFFFFF)
            )
        )
    }

    val LinearDark by lazy {
        Th(
            bg1 = Color(0xFF08090A), bg2 = Color(0xFF0F1011), bg3 = Color(0xFF141516),
            bg4 = Color(0xFF0B0C0D), bg5 = Color(0xFF010102),
            p = Color(0xFF7682E8), pe = Color(0xFF8C97F5), pd = Color(0xFF5E6AD2),
            pc = Color(0xFF1E2147), opc = Color(0xFFD9DCFF),
            ok = Color(0xFF3DBE60),
            ob = Color(0xFFF7F8F8), osv = Color(0xFF8A8F98),
            gt = Color(0xFF111214), gb = Color(0xFF23252A), gdp = Color(0xFF0E0F10),
            ht = Color(0xCC08090A), hdp = Color(0xA60F1011),
            ac = Color(0xFFF2C94C), ua = Color(0xFF7682E8), ual = Color(0xFF98A3FA),
            to = Color(0xFF34343A), err = Color(0xFFEB5757), w = Color.White,
            isLight = false,
            ch = ThChrome(
                sub = Color(0xFF18191B), hair = Color(0xFF26282D), solid = Color(0xF7111214),
                pTop = Color(0xF7141517), pBot = Color(0xF50D0E0F), pBdr = Color(0xFF2A2C31),
                specT = Color(0x12FFFFFF), specB = Color.Transparent,
                shd = Color.Transparent,
                segI = Color(0xFF232428), segIPc = Color(0xFF262A5C), segB = Color(0xFF34343A),
                tabC = Color(0xD90F1011), tabI = Color(0x2E7682E8),
                rimOnP = Color(0x26FFFFFF), glow = 0.6f,
                shn = Color(0xFF23252A), iri = Color(0x66828FFF),
                o1 = Color(0x385E6AD2), o1m = Color(0x105E6AD2),
                o2 = Color(0x0AFFFFFF), o2m = Color.Transparent,
                o3 = Color(0x1A4B55B8), o3m = Color(0x084B55B8),
                qIdle = Color(0xFF1C1D20), body = Color(0x0AFFFFFF), dotB = Color(0xFF111214)
            )
        )
    }
}
