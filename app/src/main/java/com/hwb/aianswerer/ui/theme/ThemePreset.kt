package com.hwb.aianswerer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.gson.annotations.SerializedName
import com.hwb.aianswerer.config.AppConfig

/**
 * 主题预设定义 — 与 v1.9 Demo 对齐的 8 款内置可视化主题（亮色 / 暗色两套配色）。
 * 默认主题为 [DEEP_CREAM]（深层奶白），所有卡片采用高对比磨砂白/暗玻璃底板。
 */
object ThemePresets {

    /** 内置主题 ID 常量 */
    const val DEEP_CREAM = AppConfig.DEFAULT_THEME_PRESET
    const val AURORA_FLUX = "aurora_flux"
    const val SOFT_CORAL = "soft_coral"
    const val OCEAN_DEPTHS = "ocean_depths"
    const val FOREST_CALM = "forest_calm"
    const val ROSE_GOLD = "rose_gold"
    const val CLAUDE_WARM = "claude_warm"
    const val MIDNIGHT_SLATE = "midnight_slate"

    /** 内置主题 ID → (显示名, 亮色Th, 暗色Th) */
    val BUILT_IN: Map<String, Triple<String, Th, Th>> by lazy {
        linkedMapOf(
            DEEP_CREAM to Triple("深层奶白", DeepCreamLight, DeepCreamDark),
            AURORA_FLUX to Triple("极光流明", AuroraFluxLight, AuroraFluxDark),
            SOFT_CORAL to Triple("柔桃珊瑚", SoftCoralLight, SoftCoralDark),
            OCEAN_DEPTHS to Triple("深海蓝调", OceanDepthsLight, OceanDepthsDark),
            FOREST_CALM to Triple("静谧森林", ForestCalmLight, ForestCalmDark),
            ROSE_GOLD to Triple("玫瑰金粉", RoseGoldLight, RoseGoldDark),
            CLAUDE_WARM to Triple("克劳德暖", ClaudeWarmLight, ClaudeWarmDark),
            MIDNIGHT_SLATE to Triple("午夜石板", MidnightSlateLight, MidnightSlateDark)
        )
    }

    // ═══════════════════════════════════════════════
    //  1. 深层奶白 (Deep Cream) — 默认主题
    // ═══════════════════════════════════════════════
    val DeepCreamLight by lazy {
        Th(
            bg1 = Color(0xFFF8F4EE), bg2 = Color(0xFFF1E9DD), bg3 = Color(0xFFE9DFCF), bg4 = Color(0xFFF1E9DD), bg5 = Color(0xFFF8F4EE),
            p = Color(0xFFCC785C), pe = Color(0xFFE0A090), pd = Color(0xFFA9583E),
            pc = Color(0xFFF5E8E0), opc = Color(0xFF3D1A0A),
            ok = Color(0xFF3F9E60),
            ob = Color(0xFF141413), osv = Color(0xFF6C6A64),
            gt = Color(0xD6FFFDFA), gb = Color(0x16141413), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBF8F4EE), hdp = Color(0xCCF1E9DD),
            ac = Color(0xFFC9861E), ua = Color(0xFFCC785C), ual = Color(0xFFE0A090),
            to = Color(0xFFE3DBD2), err = Color(0xFFC64545), w = Color.White, isLight = true
        )
    }
    val DeepCreamDark by lazy {
        Th(
            bg1 = Color(0xFF0D0C0A), bg2 = Color(0xFF181613), bg3 = Color(0xFF22201C), bg4 = Color(0xFF181613), bg5 = Color(0xFF0D0C0A),
            p = Color(0xFFD97757), pe = Color(0xFFE8A09A), pd = Color(0xFFB85C3F),
            pc = Color(0xFF3D1A17), opc = Color(0xFFFAF0E8),
            ok = Color(0xFF50C078),
            ob = Color(0xFFFAF9F5), osv = Color(0xFFA09D96),
            gt = Color(0xD122201C), gb = Color(0x18FFFFFF), gdp = Color(0xCC1E1C18),
            ht = Color(0xDC0D0C0A), hdp = Color(0xCC181613),
            ac = Color(0xFFE2A94B), ua = Color(0xFFD97757), ual = Color(0xFFE8A09A),
            to = Color(0xFF2D2A26), err = Color(0xFFE06C65), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  2. 极光流明 (Aurora Flux)
    // ═══════════════════════════════════════════════
    val AuroraFluxLight by lazy {
        Th(
            bg1 = Color(0xFFF4F7F5), bg2 = Color(0xFFECF2EF), bg3 = Color(0xFFE4EEE9), bg4 = Color(0xFFECF2EF), bg5 = Color(0xFFF4F7F5),
            p = Color(0xFF3D9E8C), pe = Color(0xFF5BC4B0), pd = Color(0xFF2D7A6C),
            pc = Color(0xFFDFF3EE), opc = Color(0xFF163B34),
            ok = Color(0xFF3A9E68),
            ob = Color(0xFF1C2422), osv = Color(0xFF6B7872),
            gt = Color(0xD8FFFFFF), gb = Color(0x161C2422), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBF4F7F5), hdp = Color(0xCCECF2EF),
            ac = Color(0xFFB87B1E), ua = Color(0xFF3D9E8C), ual = Color(0xFF5BC4B0),
            to = Color(0xFFD6E0DA), err = Color(0xFFD94E4E), w = Color.White, isLight = true
        )
    }
    val AuroraFluxDark by lazy {
        Th(
            bg1 = Color(0xFF080E10), bg2 = Color(0xFF0E181C), bg3 = Color(0xFF142420), bg4 = Color(0xFF0E181C), bg5 = Color(0xFF080E10),
            p = Color(0xFF5BC4B0), pe = Color(0xFF80D8C8), pd = Color(0xFF3D9E8C),
            pc = Color(0xFF183A33), opc = Color(0xFFE0F5F0),
            ok = Color(0xFF4ADE80),
            ob = Color(0xFFE8F0ED), osv = Color(0xFF8A9B95),
            gt = Color(0xD1142420), gb = Color(0x18FFFFFF), gdp = Color(0xCC101D1B),
            ht = Color(0xDC080E10), hdp = Color(0xCC0E181C),
            ac = Color(0xFFE2A94B), ua = Color(0xFF5BC4B0), ual = Color(0xFF80D8C8),
            to = Color(0xFF253632), err = Color(0xFFFF7070), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  3. 柔桃珊瑚 (Soft Coral)
    // ═══════════════════════════════════════════════
    val SoftCoralLight by lazy {
        Th(
            bg1 = Color(0xFFFBF7F2), bg2 = Color(0xFFF5EEE5), bg3 = Color(0xFFF0E7DA), bg4 = Color(0xFFF5EEE5), bg5 = Color(0xFFFBF7F2),
            p = Color(0xFFD98A76), pe = Color(0xFFEAB8A6), pd = Color(0xFFBF6E5A),
            pc = Color(0xFFFCEEE8), opc = Color(0xFF4A2015),
            ok = Color(0xFF3F9E60),
            ob = Color(0xFF141413), osv = Color(0xFF6C6A64),
            gt = Color(0xD8FFFFFF), gb = Color(0x14141413), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBFBF7F2), hdp = Color(0xCCF5EEE5),
            ac = Color(0xFFC9861E), ua = Color(0xFFD98A76), ual = Color(0xFFEAB8A6),
            to = Color(0xFFE6DDD4), err = Color(0xFFC64545), w = Color.White, isLight = true
        )
    }
    val SoftCoralDark by lazy {
        Th(
            bg1 = Color(0xFF0F0D0B), bg2 = Color(0xFF1A1512), bg3 = Color(0xFF241C18), bg4 = Color(0xFF1A1512), bg5 = Color(0xFF0F0D0B),
            p = Color(0xFFF0C4B8), pe = Color(0xFFF8DDD5), pd = Color(0xFFD9A08C),
            pc = Color(0xFF3D1A12), opc = Color(0xFFFDF0EB),
            ok = Color(0xFF50C078),
            ob = Color(0xFFFAF9F5), osv = Color(0xFFA09D96),
            gt = Color(0xD1241C18), gb = Color(0x18FFFFFF), gdp = Color(0xCC1D1714),
            ht = Color(0xDC0F0D0B), hdp = Color(0xCC1A1512),
            ac = Color(0xFFE2A94B), ua = Color(0xFFF0C4B8), ual = Color(0xFFF8DDD5),
            to = Color(0xFF2D2622), err = Color(0xFFE06C65), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  4. 深海蓝调 (Ocean Depths)
    // ═══════════════════════════════════════════════
    val OceanDepthsLight by lazy {
        Th(
            bg1 = Color(0xFFF2F6FA), bg2 = Color(0xFFE8F0F7), bg3 = Color(0xFFDCE7F2), bg4 = Color(0xFFE8F0F7), bg5 = Color(0xFFF2F6FA),
            p = Color(0xFF2B6CB0), pe = Color(0xFF4299E1), pd = Color(0xFF1E4E8C),
            pc = Color(0xFFDFEEFB), opc = Color(0xFF123458),
            ok = Color(0xFF2F855A),
            ob = Color(0xFF152230), osv = Color(0xFF5F7082),
            gt = Color(0xD8FFFFFF), gb = Color(0x16152230), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBF2F6FA), hdp = Color(0xCCE8F0F7),
            ac = Color(0xFFC9861E), ua = Color(0xFF2B6CB0), ual = Color(0xFF4299E1),
            to = Color(0xFFD4DFEB), err = Color(0xFFC53030), w = Color.White, isLight = true
        )
    }
    val OceanDepthsDark by lazy {
        Th(
            bg1 = Color(0xFF0B121B), bg2 = Color(0xFF111B28), bg3 = Color(0xFF182536), bg4 = Color(0xFF111B28), bg5 = Color(0xFF0B121B),
            p = Color(0xFF63B3ED), pe = Color(0xFF90CDF4), pd = Color(0xFF4299E1),
            pc = Color(0xFF17304A), opc = Color(0xFFE6F4FF),
            ok = Color(0xFF48BB78),
            ob = Color(0xFFEDF4FA), osv = Color(0xFF8FA3B8),
            gt = Color(0xD6182536), gb = Color(0x18FFFFFF), gdp = Color(0xCC142030),
            ht = Color(0xDC0B121B), hdp = Color(0xCC111B28),
            ac = Color(0xFFECC94B), ua = Color(0xFF63B3ED), ual = Color(0xFF90CDF4),
            to = Color(0xFF243447), err = Color(0xFFFC8181), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  5. 静谧森林 (Forest Calm)
    // ═══════════════════════════════════════════════
    val ForestCalmLight by lazy {
        Th(
            bg1 = Color(0xFFF2F7F4), bg2 = Color(0xFFE8F1EB), bg3 = Color(0xFFDDEAE1), bg4 = Color(0xFFE8F1EB), bg5 = Color(0xFFF2F7F4),
            p = Color(0xFF2F855A), pe = Color(0xFF48BB78), pd = Color(0xFF226444),
            pc = Color(0xFFDDF3E6), opc = Color(0xFF143D28),
            ok = Color(0xFF2F855A),
            ob = Color(0xFF16261E), osv = Color(0xFF5F7368),
            gt = Color(0xD8FFFFFF), gb = Color(0x1616261E), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBF2F7F4), hdp = Color(0xCCE8F1EB),
            ac = Color(0xFFC9861E), ua = Color(0xFF2F855A), ual = Color(0xFF48BB78),
            to = Color(0xFFD2E1D8), err = Color(0xFFC53030), w = Color.White, isLight = true
        )
    }
    val ForestCalmDark by lazy {
        Th(
            bg1 = Color(0xFF0B1410), bg2 = Color(0xFF111F18), bg3 = Color(0xFF182B21), bg4 = Color(0xFF111F18), bg5 = Color(0xFF0B1410),
            p = Color(0xFF68D391), pe = Color(0xFF9AE6B4), pd = Color(0xFF48BB78),
            pc = Color(0xFF173827), opc = Color(0xFFE6FCEF),
            ok = Color(0xFF68D391),
            ob = Color(0xFFECF6F0), osv = Color(0xFF8FA69A),
            gt = Color(0xD6182B21), gb = Color(0x18FFFFFF), gdp = Color(0xCC13231B),
            ht = Color(0xDC0B1410), hdp = Color(0xCC111F18),
            ac = Color(0xFFECC94B), ua = Color(0xFF68D391), ual = Color(0xFF9AE6B4),
            to = Color(0xFF24382E), err = Color(0xFFFC8181), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  6. 玫瑰金粉 (Rose Gold)
    // ═══════════════════════════════════════════════
    val RoseGoldLight by lazy {
        Th(
            bg1 = Color(0xFFFBF4F6), bg2 = Color(0xFFF5E9ED), bg3 = Color(0xFFEEDCE3), bg4 = Color(0xFFF5E9ED), bg5 = Color(0xFFFBF4F6),
            p = Color(0xFFC56C86), pe = Color(0xFFDF8FA6), pd = Color(0xFF9F4E66),
            pc = Color(0xFFFBE6EC), opc = Color(0xFF4D1928),
            ok = Color(0xFF3F9E60),
            ob = Color(0xFF24181C), osv = Color(0xFF7A656C),
            gt = Color(0xD8FFFFFF), gb = Color(0x1624181C), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBFBF4F6), hdp = Color(0xCCF5E9ED),
            ac = Color(0xFFC9861E), ua = Color(0xFFC56C86), ual = Color(0xFFDF8FA6),
            to = Color(0xFFE8D5DC), err = Color(0xFFC64545), w = Color.White, isLight = true
        )
    }
    val RoseGoldDark by lazy {
        Th(
            bg1 = Color(0xFF170F12), bg2 = Color(0xFF22161B), bg3 = Color(0xFF2E1E24), bg4 = Color(0xFF22161B), bg5 = Color(0xFF170F12),
            p = Color(0xFFF4A6B8), pe = Color(0xFFFBC8D4), pd = Color(0xFFD98096),
            pc = Color(0xFF461E2B), opc = Color(0xFFFDEEF2),
            ok = Color(0xFF50C078),
            ob = Color(0xFFFAF2F5), osv = Color(0xFFB098A0),
            gt = Color(0xD62E1E24), gb = Color(0x18FFFFFF), gdp = Color(0xCC24171C),
            ht = Color(0xDC170F12), hdp = Color(0xCC22161B),
            ac = Color(0xFFE2A94B), ua = Color(0xFFF4A6B8), ual = Color(0xFFFBC8D4),
            to = Color(0xFF3B2830), err = Color(0xFFFF7B89), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  7. 克劳德暖 (Claude Warm)
    // ═══════════════════════════════════════════════
    val ClaudeWarmLight by lazy {
        Th(
            bg1 = Color(0xFFFAF9F5), bg2 = Color(0xFFF3EFE6), bg3 = Color(0xFFEAE3D5), bg4 = Color(0xFFF3EFE6), bg5 = Color(0xFFFAF9F5),
            p = Color(0xFFCC785C), pe = Color(0xFFD4A44B), pd = Color(0xFFA8593E),
            pc = Color(0xFFF7ECDF), opc = Color(0xFF3F220D),
            ok = Color(0xFF3F9E60),
            ob = Color(0xFF191815), osv = Color(0xFF6E6A60),
            gt = Color(0xD8FFFEFA), gb = Color(0x16191815), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBFAF9F5), hdp = Color(0xCCF3EFE6),
            ac = Color(0xFFC58A24), ua = Color(0xFFCC785C), ual = Color(0xFFD4A44B),
            to = Color(0xFFE3DDD0), err = Color(0xFFC64545), w = Color.White, isLight = true
        )
    }
    val ClaudeWarmDark by lazy {
        Th(
            bg1 = Color(0xFF181715), bg2 = Color(0xFF22201C), bg3 = Color(0xFF2B2822), bg4 = Color(0xFF22201C), bg5 = Color(0xFF181715),
            p = Color(0xFFD97757), pe = Color(0xFFE2B45A), pd = Color(0xFFB85C3F),
            pc = Color(0xFF3C2418), opc = Color(0xFFFAF1E6),
            ok = Color(0xFF50C078),
            ob = Color(0xFFFAF8F2), osv = Color(0xFFA49E92),
            gt = Color(0xD62B2822), gb = Color(0x18FFFFFF), gdp = Color(0xCC24211C),
            ht = Color(0xDC181715), hdp = Color(0xCC22201C),
            ac = Color(0xFFE2B45A), ua = Color(0xFFD97757), ual = Color(0xFFE2B45A),
            to = Color(0xFF35312A), err = Color(0xFFE06C65), w = Color.White, isLight = false
        )
    }

    // ═══════════════════════════════════════════════
    //  8. 午夜石板 (Midnight Slate)
    // ═══════════════════════════════════════════════
    val MidnightSlateLight by lazy {
        Th(
            bg1 = Color(0xFFF4F5F9), bg2 = Color(0xFFEAEDF5), bg3 = Color(0xFFE0E4F0), bg4 = Color(0xFFEAEDF5), bg5 = Color(0xFFF4F5F9),
            p = Color(0xFF5A67D8), pe = Color(0xFF7F9CF5), pd = Color(0xFF434190),
            pc = Color(0xFFE6E9FB), opc = Color(0xFF232863),
            ok = Color(0xFF38A169),
            ob = Color(0xFF1A1D2B), osv = Color(0xFF656B82),
            gt = Color(0xD8FFFFFF), gb = Color(0x161A1D2B), gdp = Color(0xCCFFFFFF),
            ht = Color(0xDBF4F5F9), hdp = Color(0xCCEAEDF5),
            ac = Color(0xFFC9861E), ua = Color(0xFF5A67D8), ual = Color(0xFF7F9CF5),
            to = Color(0xFFD6DAE8), err = Color(0xFFE53E3E), w = Color.White, isLight = true
        )
    }
    val MidnightSlateDark by lazy {
        Th(
            bg1 = Color(0xFF0F111A), bg2 = Color(0xFF161926), bg3 = Color(0xFF1E2233), bg4 = Color(0xFF161926), bg5 = Color(0xFF0F111A),
            p = Color(0xFF7F9CF5), pe = Color(0xFFA3BFFA), pd = Color(0xFF5A67D8),
            pc = Color(0xFF22294A), opc = Color(0xFFEBF0FF),
            ok = Color(0xFF48BB78),
            ob = Color(0xFFF0F2FA), osv = Color(0xFF9299B5),
            gt = Color(0xD61E2233), gb = Color(0x18FFFFFF), gdp = Color(0xCC181C2B),
            ht = Color(0xDC0F111A), hdp = Color(0xCC161926),
            ac = Color(0xFFECC94B), ua = Color(0xFF7F9CF5), ual = Color(0xFFA3BFFA),
            to = Color(0xFF2A2F45), err = Color(0xFFFC8181), w = Color.White, isLight = false
        )
    }
}

/**
 * 可序列化的颜色定义 — 用于自定义主题 JSON 导入/导出
 * 所有颜色存储为 0xAARRGGBB 格式的 Long 值
 */
data class SerializableThemeColors(
    @SerializedName("bg1") val bg1: Long,
    @SerializedName("bg2") val bg2: Long,
    @SerializedName("bg3") val bg3: Long,
    @SerializedName("bg4") val bg4: Long,
    @SerializedName("bg5") val bg5: Long,
    @SerializedName("primary") val primary: Long,
    @SerializedName("primaryEnd") val primaryEnd: Long,
    @SerializedName("primaryDim") val primaryDim: Long,
    @SerializedName("primaryContainer") val primaryContainer: Long,
    @SerializedName("onPrimaryContainer") val onPrimaryContainer: Long,
    @SerializedName("success") val success: Long,
    @SerializedName("onBg") val onBg: Long,
    @SerializedName("onBgVariant") val onBgVariant: Long,
    @SerializedName("glassTop") val glassTop: Long,
    @SerializedName("glassBorder") val glassBorder: Long,
    @SerializedName("glassDarkPrimary") val glassDarkPrimary: Long,
    @SerializedName("headerTop") val headerTop: Long,
    @SerializedName("headerDarkPrimary") val headerDarkPrimary: Long,
    @SerializedName("accent") val accent: Long,
    @SerializedName("uiAccent") val uiAccent: Long,
    @SerializedName("uiAccentLight") val uiAccentLight: Long,
    @SerializedName("trackOff") val trackOff: Long,
    @SerializedName("error") val error: Long,
    @SerializedName("white") val white: Long,
) {
    /**
     * 将存储的 Long 值转回 Compose Color。
     * 使用 [Color] 的 ARGB Int 构造函数而非 Color(ULong)，以避免 JSON 中
     * 储存的上位颜色空间编码无效时导致 getColorSpace 数组越界崩溃。
     * 参见: https://issuetracker.google.com/issues/284144291
     */
    fun toTh(isLight: Boolean) = Th(
        bg1 = Color(bg1.toULong().toInt()), bg2 = Color(bg2.toULong().toInt()), bg3 = Color(bg3.toULong().toInt()),
        bg4 = Color(bg4.toULong().toInt()), bg5 = Color(bg5.toULong().toInt()),
        p = Color(primary.toULong().toInt()), pe = Color(primaryEnd.toULong().toInt()), pd = Color(primaryDim.toULong().toInt()),
        pc = Color(primaryContainer.toULong().toInt()), opc = Color(onPrimaryContainer.toULong().toInt()),
        ok = Color(success.toULong().toInt()),
        ob = Color(onBg.toULong().toInt()), osv = Color(onBgVariant.toULong().toInt()),
        gt = Color(glassTop.toULong().toInt()), gb = Color(glassBorder.toULong().toInt()), gdp = Color(glassDarkPrimary.toULong().toInt()),
        ht = Color(headerTop.toULong().toInt()), hdp = Color(headerDarkPrimary.toULong().toInt()),
        ac = Color(accent.toULong().toInt()),
        ua = Color(uiAccent.toULong().toInt()), ual = Color(uiAccentLight.toULong().toInt()),
        to = Color(trackOff.toULong().toInt()), err = Color(error.toULong().toInt()), w = Color(white.toULong().toInt()),
        isLight = isLight
    )

    companion object {
        private fun Color.toArgbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

        fun fromTh(th: Th) = SerializableThemeColors(
            bg1 = th.bg1.toArgbLong(), bg2 = th.bg2.toArgbLong(), bg3 = th.bg3.toArgbLong(),
            bg4 = th.bg4.toArgbLong(), bg5 = th.bg5.toArgbLong(),
            primary = th.p.toArgbLong(), primaryEnd = th.pe.toArgbLong(), primaryDim = th.pd.toArgbLong(),
            primaryContainer = th.pc.toArgbLong(), onPrimaryContainer = th.opc.toArgbLong(),
            success = th.ok.toArgbLong(),
            onBg = th.ob.toArgbLong(), onBgVariant = th.osv.toArgbLong(),
            glassTop = th.gt.toArgbLong(), glassBorder = th.gb.toArgbLong(), glassDarkPrimary = th.gdp.toArgbLong(),
            headerTop = th.ht.toArgbLong(), headerDarkPrimary = th.hdp.toArgbLong(),
            accent = th.ac.toArgbLong(),
            uiAccent = th.ua.toArgbLong(), uiAccentLight = th.ual.toArgbLong(),
            trackOff = th.to.toArgbLong(), error = th.err.toArgbLong(), white = th.w.toArgbLong(),
        )
    }
}

/**
 * 自定义主题定义 — 用于 JSON 导入/导出
 */
data class CustomThemeDefinition(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("author") val author: String = "",
    @SerializedName("description") val description: String = "",
    @SerializedName("light") val light: SerializableThemeColors,
    @SerializedName("dark") val dark: SerializableThemeColors,
) {
    fun toThPair(): Pair<Th, Th> = light.toTh(true) to dark.toTh(false)
}
