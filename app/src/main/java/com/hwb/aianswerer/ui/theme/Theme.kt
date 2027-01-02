package com.hwb.aianswerer.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import kotlinx.coroutines.launch

/** CompositionLocal for Premium Fusion effective dark mode. Respects ThemeState override. */
val LocalIsDarkMode = compositionLocalOf { false }

/**
 * 深色模式发光轮廓 IndicationNodeFactory — 点击时显示跟随当前主题主色的柔和光晕边框。
 * 基于 Modifier.Node 实现，不依赖废弃的 Indication / rememberRipple，节点卸载时自动释放协程与透明度状态。
 */
private data class GlowOutlineIndication(
    private val glowColor: Color,
    private val cornerRadiusPx: Float
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        GlowOutlineNode(interactionSource, glowColor, cornerRadiusPx)

    private class GlowOutlineNode(
        private val interactionSource: InteractionSource,
        private val glowColor: Color,
        private val cornerRadiusPx: Float
    ) : Modifier.Node(), DrawModifierNode {
        private val alpha = Animatable(0f)

        override fun onAttach() {
            coroutineScope.launch {
                alpha.snapTo(0f)
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> {
                            launch {
                                alpha.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 500f))
                            }
                        }
                        is PressInteraction.Release, is PressInteraction.Cancel -> {
                            launch {
                                alpha.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 400f))
                            }
                        }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            val a = alpha.value
            if (a > 0f) {
                // 内层光晕边框
                drawRoundRect(
                    color = glowColor.copy(alpha = 0.25f * a),
                    cornerRadius = CornerRadius(cornerRadiusPx),
                    style = Stroke(2.5f)
                )
                // 外层扩散光晕
                drawRoundRect(
                    color = glowColor.copy(alpha = 0.10f * a),
                    cornerRadius = CornerRadius(cornerRadiusPx + 6f),
                    topLeft = Offset(-3f, -3f),
                    size = androidx.compose.ui.geometry.Size(size.width + 6f, size.height + 6f),
                    style = Stroke(4f)
                )
            }
        }
    }
}

/** 由主题调色板派生 Material3 配色，保证主界面 / 浮窗 / 裁剪页等使用 M3 默认组件时也跟随当前主题 */
internal fun Th.toColorScheme(): androidx.compose.material3.ColorScheme {
    val onP = p.contrastOnColor()
    val solidSurface = ch.solid.compositeOver(bg1)
    val subOpaque = ch.sub.compositeOver(solidSurface)
    val cardOpaque = gt.compositeOver(bg1)
    val deepOpaque = gdp.compositeOver(bg1)
    val outlineVarOpaque = ch.hair.compositeOver(solidSurface)
    return if (isLight) {
        val errContainer = err.copy(alpha = 0.14f).compositeOver(solidSurface)
        val onErr = err.contrastOnColor()
        val onErrContainer = lerp(err, ob, 0.35f)
        lightColorScheme(
            primary = p, onPrimary = onP,
            primaryContainer = pc, onPrimaryContainer = opc,
            secondary = osv, onSecondary = Color.White,
            secondaryContainer = subOpaque, onSecondaryContainer = ob,
            tertiary = ac, onTertiary = ac.contrastOnColor(darkInk = ob),
            tertiaryContainer = subOpaque, onTertiaryContainer = ob,
            error = err, onError = onErr,
            errorContainer = errContainer, onErrorContainer = onErrContainer,
            background = bg1, onBackground = ob,
            surface = solidSurface, onSurface = ob,
            surfaceVariant = subOpaque, onSurfaceVariant = osv,
            surfaceBright = solidSurface,
            surfaceDim = bg3,
            surfaceContainerLowest = solidSurface,
            surfaceContainerLow = cardOpaque,
            surfaceContainer = deepOpaque,
            surfaceContainerHigh = subOpaque,
            surfaceContainerHighest = bg3,
            outline = to, outlineVariant = outlineVarOpaque,
            scrim = Color.Black, inverseSurface = ob,
            inverseOnSurface = bg1, inversePrimary = ual,
        )
    } else {
        val errContainer = err.copy(alpha = 0.18f).compositeOver(solidSurface)
        val onErr = err.contrastOnColor(darkInk = bg1)
        val onErrContainer = lerp(err, ob, 0.45f)
        darkColorScheme(
            primary = p, onPrimary = onP,
            primaryContainer = pc, onPrimaryContainer = opc,
            secondary = osv, onSecondary = bg1,
            secondaryContainer = subOpaque, onSecondaryContainer = ob,
            tertiary = ac, onTertiary = ac.contrastOnColor(darkInk = bg1),
            tertiaryContainer = subOpaque, onTertiaryContainer = ob,
            error = err, onError = onErr,
            errorContainer = errContainer, onErrorContainer = onErrContainer,
            background = bg1, onBackground = ob,
            surface = solidSurface, onSurface = ob,
            surfaceVariant = subOpaque, onSurfaceVariant = osv,
            surfaceBright = subOpaque,
            surfaceDim = bg5,
            surfaceContainerLowest = bg5,
            surfaceContainerLow = bg1,
            surfaceContainer = solidSurface,
            surfaceContainerHigh = cardOpaque,
            surfaceContainerHighest = subOpaque,
            outline = to, outlineVariant = outlineVarOpaque,
            scrim = Color.Black, inverseSurface = ob,
            inverseOnSurface = bg1, inversePrimary = pd,
        )
    }
}

@Composable
fun AIAnswererTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (ThemeState.darkMode) {
        1 -> false; 2 -> true; else -> darkTheme
    }
    val context = LocalContext.current
    DisposableEffect(isDark) {
        (context as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        onDispose {}
    }
    val spec = ThemePresets.spec(ThemeManager.currentPresetId)
    val th = if (isDark) spec.dark else spec.light
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> remember(th) { th.toColorScheme() }
    }
    val density = LocalDensity.current.density
    val indication = if (isDark) {
        remember(th.pe, density) {
            GlowOutlineIndication(
                glowColor = th.pe,
                cornerRadiusPx = 12f * density
            )
        }
    } else {
        remember(th.p) {
            ripple(
                bounded = true,
                color = th.p.copy(alpha = 0.08f)
            )
        }
    }
    CompositionLocalProvider(
        LocalIsDarkMode provides isDark,
        LocalIndication provides indication
    ) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
    }
}

// =============================================================================
// Preview — 主题 token 的最小可视化（不实例化 ThemeState / ThemeManager）
// =============================================================================
@Preview(showBackground = true, widthDp = 320, heightDp = 80)
@Composable
private fun AppThemePreview() {
    Themed(LH) { t ->
        MaterialTheme {
            androidx.compose.material3.Text(
                "AIAnswererTheme · primary / onBackground",
                color = t.p
            )
        }
    }
}
