@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")

package com.hwb.aianswerer.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationInstance
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material.ripple.rememberRipple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import kotlinx.coroutines.launch

/** CompositionLocal for Premium Fusion effective dark mode. Respects ThemeState override. */
val LocalIsDarkMode = compositionLocalOf { false }

/**
 * 深色模式发光轮廓 Indication — 点击时显示跟随当前主题主色的柔和光晕边框。
 * 使用 Animatable 实现平滑的按下/释放过渡动画。
 */
private data class GlowOutlineIndication(
    private val glowColor: Color,
    private val cornerRadiusPx: Float
) : Indication {
    @Composable
    override fun rememberUpdatedInstance(interactionSource: InteractionSource): IndicationInstance {
        val alpha = remember { Animatable(0f) }
        LaunchedEffect(interactionSource) {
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

        return remember(glowColor, cornerRadiusPx) {
            object : IndicationInstance {
                override fun ContentDrawScope.drawIndication() {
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
    }
}

/** 由主题调色板派生 Material3 配色，保证浮窗 / 裁剪页等使用 M3 默认组件时也跟随当前主题 */
internal fun Th.toColorScheme(): androidx.compose.material3.ColorScheme {
    val onP = p.contrastOnColor()
    val solidSurface = ch.solid.compositeOver(bg1)
    val subOpaque = ch.sub.compositeOver(solidSurface)
    val cardOpaque = gt.compositeOver(bg1)
    val deepOpaque = gdp.compositeOver(bg1)
    val outlineVarOpaque = ch.hair.compositeOver(solidSurface)
    return if (isLight) {
        val errContainer = err.copy(alpha = 0.14f).compositeOver(solidSurface)
        lightColorScheme(
            primary = p, onPrimary = onP,
            primaryContainer = pc, onPrimaryContainer = opc,
            secondary = osv, onSecondary = Color.White,
            secondaryContainer = subOpaque, onSecondaryContainer = ob,
            tertiary = ac, onTertiary = ob,
            tertiaryContainer = subOpaque, onTertiaryContainer = ob,
            error = err, onError = Color.White,
            errorContainer = errContainer, onErrorContainer = err,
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
        darkColorScheme(
            primary = p, onPrimary = onP,
            primaryContainer = pc, onPrimaryContainer = opc,
            secondary = osv, onSecondary = bg1,
            secondaryContainer = subOpaque, onSecondaryContainer = ob,
            tertiary = ac, onTertiary = bg1,
            tertiaryContainer = subOpaque, onTertiaryContainer = ob,
            error = err, onError = bg1,
            errorContainer = errContainer, onErrorContainer = err,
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
    val density = LocalContext.current.resources.displayMetrics.density
    val indication: Indication = if (isDark) {
        remember(th.pe, density) {
            GlowOutlineIndication(
                glowColor = th.pe,
                cornerRadiusPx = 12f * density
            )
        }
    } else {
        rememberRipple(
            color = th.p.copy(alpha = 0.08f),
            bounded = true
        )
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
