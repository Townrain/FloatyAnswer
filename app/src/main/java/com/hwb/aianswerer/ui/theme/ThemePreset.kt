package com.hwb.aianswerer.ui.theme

import androidx.compose.ui.graphics.Color
import com.hwb.aianswerer.config.AppConfig

/**
 * 主题预设定义 — 统一收敛为单套「液态玻璃」原生主题（CY Liquid Glass & OKLCH，静态光学光场）：
 * - 亮色：Blue Haze 静态光学柔光底板 + 亮白磨砂玻璃（1px 亮白描边 + 顶边 1px 镜面高光）+ OKLCH 光学蓝 #156CDD
 * - 暗色：Abyss Blue 静态深海光学底板 + 墨蓝半透晶玻 + 光学天蓝 #4C99F8
 */
object ThemePresets {

    /** 唯一内置主题 ID */
    const val LIQUID_GLASS = AppConfig.DEFAULT_THEME_PRESET

    data class ThemePresetSpec(
        val id: String,
        val displayName: String,
        val subtitle: String,
        val light: Th,
        val dark: Th
    )

    val BUILT_IN: Map<String, ThemePresetSpec> by lazy {
        linkedMapOf(
            LIQUID_GLASS to ThemePresetSpec(
                id = LIQUID_GLASS,
                displayName = "液态玻璃",
                subtitle = "光学磨砂 · 静态柔光",
                light = LiquidGlassLight,
                dark = LiquidGlassDark
            )
        )
    }

    /** 将任何旧版已移除主题 ID 平滑迁移至唯一内置主题 [LIQUID_GLASS] */
    fun normalizePresetId(@Suppress("UNUSED_PARAMETER") presetId: String?): String = LIQUID_GLASS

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
            isLight = true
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
            isLight = false
        )
    }
}
