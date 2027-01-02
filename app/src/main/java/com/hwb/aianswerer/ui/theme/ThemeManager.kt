package com.hwb.aianswerer.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.config.AppConfig

/**
 * 全局主题管理器 — 单例，管理内置主题预设（液态玻璃 / Anthropic / Linear 夜幕）
 * 与深浅色外观（亮色 / 暗色 / 跟随系统）。
 */
object ThemeManager {

    /** 当前生效的主题预设 ID（始终是 [ThemePresets.BUILT_IN] 中的合法 ID） */
    var currentPresetId by mutableStateOf(ThemePresets.LIQUID_GLASS)
        private set

    private var initialized = false

    /** 初始化：读取已保存的主题 ID，旧版 / 非法 ID 平滑迁移到现有主题 */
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

    /** 选择主题预设（非合法 ID 自动收敛至 [ThemePresets.LIQUID_GLASS]），切换时整套调色板柔和渐变 */
    fun selectPreset(presetId: String) {
        val normalized = ThemePresets.normalizePresetId(presetId)
        currentPresetId = normalized
        AppConfig.saveThemePresetId(normalized)
    }

    /** 获取当前主题显示名 */
    fun getCurrentThemeName(): String = ThemePresets.spec(currentPresetId).displayName

    /** 当前主题预设定义 */
    fun getCurrentSpec(): ThemePresets.ThemePresetSpec = ThemePresets.spec(currentPresetId)

    /** 获取内置主题列表 */
    fun getAllThemes(): List<ThemePresets.ThemePresetSpec> =
        ThemePresets.BUILT_IN.values.toList()

    /** 深浅色外观 / 主题预设兜底渐变时长（280ms 快出缓收，快速掠过中间灰区，切暗/切亮更干脆） */
    const val THEME_TRANSITION_MS = 280
    private val ThemePaletteEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * 获取当前生效的 [Th] —— 实时响应深浅色外观与预设切换。
     * 当外部空间转场（如全屏圆形波纹揭幕）接管本次切换时，递增 [instantSnapToken] 可令底层调色板
     * 在首帧直接落位到目标主题，避免旧画面快照之下再叠加一轮 520ms 原地颜色渐变；
     * 其余场景（系统深浅色自动切换、悬浮窗、截帧回退）保持平滑调色板渐变。
     */
    @Composable
    fun getCurrentTheme(instantSnapToken: Int = 0): Th =
        animateThPalette(getTargetTheme(), instantSnapToken)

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
        val spec = ThemePresets.spec(currentPresetId)
        return if (isDark) spec.dark else spec.light
    }

    /**
     * 调色板渐变动画：一个进度同时驱动全部颜色 token、材质 token 与 lightMix，
     * 深浅色切换、主题预设切换（甚至两者叠加、或在过渡途中再次切换）都在同一段 ease-in-out 里连续过渡。
     * 首次组合直接返回目标主题（不闪），动画结束后也返回原预设单例，保持 remember(t) 稳定。
     *
     * 不在组合期写入非快照字段，且每帧无条件读取 [progress.value]，避免父容器无关重组或快速连点
     * 导致 Compose 取消快照订阅而把界面锁死在旧主题。
     */
    @Composable
    private fun animateThPalette(target: Th, instantSnapToken: Int): Th {
        val progress = remember { Animatable(1f) }
        var from by remember { mutableStateOf(target) }
        var activeTo by remember { mutableStateOf(target) }
        val handledSnapToken = remember { mutableIntStateOf(instantSnapToken) }

        // 当本次目标切换由全屏圆形波纹接管时，首帧组合期即直接返回 target，避免延迟到 LaunchedEffect 后才换色
        val shouldSnapNow = activeTo !== target && instantSnapToken != handledSnapToken.intValue

        LaunchedEffect(target, instantSnapToken) {
            val snapRequested = instantSnapToken != handledSnapToken.intValue
            handledSnapToken.intValue = instantSnapToken
            if (activeTo === target && progress.value >= 1f) return@LaunchedEffect
            // 先停稳进行中的旧动画，再决定直接落位、继续收尾还是开启新一轮过渡：
            // 1) 空间揭幕接管（snapRequested）时直接落位到 target，消除底图与波纹叠加重绘；
            // 2) 快速往返（A→B→C→B 且 C 尚未写入 activeTo）时，activeTo 仍为 B 但 progress < 1f，
            //    必须继续完成剩余进度，不能早退把界面锁死在中间态；
            // 3) 切换到新目标时，先捕获当前实际呈现的中间帧再复位进度并更新起止点，
            //    避免 MutatorMutex 挂起期间提前写入 from 导致一帧向前跳色。
            progress.stop()
            if (snapRequested) {
                from = target
                activeTo = target
                progress.snapTo(1f)
                return@LaunchedEffect
            }
            if (activeTo === target) {
                val remainingMs = (THEME_TRANSITION_MS * (1f - progress.value.coerceIn(0f, 1f)))
                    .toInt().coerceAtLeast(1)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = remainingMs, easing = ThemePaletteEasing)
                )
                return@LaunchedEffect
            }
            val start = from.blend(activeTo, progress.value)
            progress.snapTo(0f)
            from = start
            activeTo = target
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = THEME_TRANSITION_MS, easing = ThemePaletteEasing)
            )
        }

        val p = progress.value
        return if (shouldSnapNow || (p >= 1f && activeTo === target)) {
            target
        } else {
            from.blend(activeTo, p)
        }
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
