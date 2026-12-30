package com.hwb.aianswerer.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.config.AppConfig

/**
 * 全局主题管理器 — 单例，统一管理唯一内置主题「液态玻璃」（亮色 / 暗色 / 跟随系统）。
 */
object ThemeManager {

    /** 当前生效的主题预设 ID（固定收敛至 [ThemePresets.LIQUID_GLASS]） */
    var currentPresetId by mutableStateOf(ThemePresets.LIQUID_GLASS)
        private set

    private var initialized = false

    /** 初始化：平滑迁移任何旧版存储的主题 ID 到 [ThemePresets.LIQUID_GLASS] */
    fun init() {
        if (initialized) return
        initialized = true
        val rawId = AppConfig.getThemePresetId()
        val normalized = ThemePresets.normalizePresetId(rawId)
        currentPresetId = normalized
        if (rawId != normalized) {
            AppConfig.saveThemePresetId(normalized)
        }
    }

    /** 选择主题预设（非合法 ID 自动收敛至 [ThemePresets.LIQUID_GLASS]） */
    fun selectPreset(presetId: String) {
        val normalized = ThemePresets.normalizePresetId(presetId)
        currentPresetId = normalized
        AppConfig.saveThemePresetId(normalized)
    }

    /** 获取当前主题显示名 */
    fun getCurrentThemeName(): String = "液态玻璃"

    /** 获取内置主题列表 */
    fun getAllThemes(): List<ThemePresets.ThemePresetSpec> =
        ThemePresets.BUILT_IN.values.toList()

    /** 深浅色外观切换时整套调色板的渐变时长（ease-in-out，与 demo 的 520ms 一致） */
    const val THEME_TRANSITION_MS = 520

    /** 获取当前生效的 [Th] —— 实时响应深浅色外观切换，切换时整套调色板柔和渐变 */
    @Composable
    fun getCurrentTheme(): Th = animateThPalette(getTargetTheme())

    /**
     * 当前目标主题（不做渐变的静止调色板）。
     * 供离屏 / 非活动页面使用：主题过渡期间它们不必逐帧重组，切回来时直接就是最终配色。
     */
    @Composable
    fun getTargetTheme(): Th {
        val isDark = when (ThemeState.darkMode) {
            1 -> false
            2 -> true
            else -> isSystemInDarkTheme()
        }
        return if (isDark) ThemePresets.LiquidGlassDark else ThemePresets.LiquidGlassLight
    }

    /**
     * 调色板渐变动画：一个 [Th.lightMix] 进度同时驱动全部颜色 token 与 isLight 混合，
     * 背景、文字、玻璃卡片、主色在同一段 ease-in-out 里一起过渡。
     * 首次组合直接返回目标主题（不闪），动画结束后也返回原预设单例，保持 remember(t) 稳定。
     */
    @Composable
    private fun animateThPalette(target: Th): Th {
        val light = ThemePresets.LiquidGlassLight
        val dark = ThemePresets.LiquidGlassDark
        if (target !== light && target !== dark) return target
        val mix by animateFloatAsState(
            targetValue = if (target === light) 1f else 0f,
            animationSpec = tween(durationMillis = THEME_TRANSITION_MS, easing = FastOutSlowInEasing),
            label = "themeLightMix"
        )
        if (mix >= 1f && target === light) return light
        if (mix <= 0f && target === dark) return dark
        return Th(
            bg1 = lerp(dark.bg1, light.bg1, mix), bg2 = lerp(dark.bg2, light.bg2, mix),
            bg3 = lerp(dark.bg3, light.bg3, mix), bg4 = lerp(dark.bg4, light.bg4, mix),
            bg5 = lerp(dark.bg5, light.bg5, mix),
            p = lerp(dark.p, light.p, mix), pe = lerp(dark.pe, light.pe, mix),
            pd = lerp(dark.pd, light.pd, mix), pc = lerp(dark.pc, light.pc, mix),
            opc = lerp(dark.opc, light.opc, mix), ok = lerp(dark.ok, light.ok, mix),
            ob = lerp(dark.ob, light.ob, mix), osv = lerp(dark.osv, light.osv, mix),
            gt = lerp(dark.gt, light.gt, mix), gb = lerp(dark.gb, light.gb, mix),
            gdp = lerp(dark.gdp, light.gdp, mix),
            ht = lerp(dark.ht, light.ht, mix), hdp = lerp(dark.hdp, light.hdp, mix),
            ac = lerp(dark.ac, light.ac, mix), ua = lerp(dark.ua, light.ua, mix),
            ual = lerp(dark.ual, light.ual, mix), to = lerp(dark.to, light.to, mix),
            err = lerp(dark.err, light.err, mix), w = lerp(dark.w, light.w, mix),
            isLight = mix >= 0.5f,
            lightMix = mix
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 120)
@Composable
private fun ThemePresetSwatchPreview() {
    Themed(LH) { t ->
        Column(
            Modifier.fillMaxSize().background(t.bg1).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThemePresets.BUILT_IN.values.forEach { spec ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(spec.light.p))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(spec.displayName, style = DW.LabelMedium.copy(color = t.ob))
                        Text(spec.subtitle, style = DW.LabelSmall.copy(color = t.osv))
                    }
                }
            }
        }
    }
}
