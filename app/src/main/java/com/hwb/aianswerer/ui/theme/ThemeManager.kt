package com.hwb.aianswerer.ui.theme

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

    /** 获取当前生效的 [Th] —— 实时响应深浅色外观切换 */
    @Composable
    fun getCurrentTheme(): Th {
        val isDark = when (ThemeState.darkMode) {
            1 -> false
            2 -> true
            else -> isSystemInDarkTheme()
        }
        return if (isDark) ThemePresets.LiquidGlassDark else ThemePresets.LiquidGlassLight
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
