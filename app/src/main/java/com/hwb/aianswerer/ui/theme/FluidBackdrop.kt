package com.hwb.aianswerer.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.max
import kotlin.math.min

/**
 * 主题静态光学底板（零动画循环、零后台 GPU 消耗，Android 10–15 全版本一致）：
 * 基底为 bg1→bg5 对角渐变，上叠三处由主题材质 token 定义的柔和光晕。
 * - 液态玻璃：Blue Haze 冰蓝白雾 / Abyss Blue 深海星蓝
 * - Anthropic：近乎纯净的纸面，只留极淡的陶土暖光
 * - Linear：近黑画布右上一抹靛紫辉光
 */
@Composable
fun rememberThemeBackdropDrawer(
    t: Th,
    @Suppress("UNUSED_PARAMETER") animate: Boolean = false
): DrawScope.(fullSize: Size) -> Unit {
    return remember(t) {
        val baseColors = listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5)
        val ch = t.ch
        val hasOrb1 = ch.o1.alpha > 0.001f || ch.o1m.alpha > 0.001f
        val hasOrb2 = ch.o2.alpha > 0.001f || ch.o2m.alpha > 0.001f
        val hasOrb3 = ch.o3.alpha > 0.001f || ch.o3m.alpha > 0.001f
        val orb1Colors = if (hasOrb1) listOf(ch.o1, ch.o1m, Color.Transparent) else null
        val orb2Colors = if (hasOrb2) listOf(ch.o2, ch.o2m, Color.Transparent) else null
        val orb3Colors = if (hasOrb3) listOf(ch.o3, ch.o3m, Color.Transparent) else null

        var cachedW = -1f
        var cachedH = -1f
        var cachedBase: Brush? = null
        var cachedOrb1: Brush? = null
        var cachedOrb2: Brush? = null
        var cachedOrb3: Brush? = null

        val draw: DrawScope.(Size) -> Unit = { fullSize ->
            val targetW = max(fullSize.width, 1f)
            val targetH = max(fullSize.height, 1f)
            if (targetW != cachedW || targetH != cachedH) {
                cachedW = targetW
                cachedH = targetH
                val orbRadius = min(targetW, targetH) * 0.98f
                cachedBase = Brush.linearGradient(
                    colors = baseColors,
                    start = Offset.Zero,
                    end = Offset(targetW, targetH)
                )
                // 三处光晕颜色全部取自主题材质 token（[ThChrome.o1]~[ThChrome.o3m]），
                // 深浅色 / 主题预设切换时随调色板一起插值，光场不会在某一帧突然换套。
                cachedOrb1 = orb1Colors?.let { colors ->
                    Brush.radialGradient(
                        colors = colors,
                        center = Offset(targetW * t.mix(0.86f, 0.84f), targetH * 0.22f),
                        radius = orbRadius
                    )
                }
                cachedOrb2 = orb2Colors?.let { colors ->
                    Brush.radialGradient(
                        colors = colors,
                        center = Offset(targetW * 0.16f, targetH * 0.12f),
                        radius = orbRadius * 0.82f
                    )
                }
                cachedOrb3 = orb3Colors?.let { colors ->
                    Brush.radialGradient(
                        colors = colors,
                        center = Offset(targetW * t.mix(0.18f, 0.20f), targetH * t.mix(0.84f, 0.82f)),
                        radius = orbRadius * t.mix(0.90f, 0.85f)
                    )
                }
            }

            cachedBase?.let { drawRect(brush = it) }
            cachedOrb1?.let { drawRect(brush = it) }
            cachedOrb2?.let { drawRect(brush = it) }
            cachedOrb3?.let { drawRect(brush = it) }
        }
        draw
    }
}

/** 便捷修饰符：为二级详情页和独立预览绘制统一液态玻璃静态光学背景。 */
@Composable
fun Modifier.themeBackdrop(t: Th, animate: Boolean = false): Modifier {
    val drawer = rememberThemeBackdropDrawer(t, animate = animate)
    return this.drawBehind { drawer(size) }
}
