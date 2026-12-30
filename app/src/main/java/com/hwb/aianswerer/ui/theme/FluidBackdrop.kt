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
 * CY Liquid Glass 静态光学柔光底板（零动画循环、零后台 GPU 消耗，Android 10–15 全版本一致）：
 * - 亮色：Blue Haze 冰蓝白雾多层静态光场，作为亮白磨砂玻璃卡片背后的柔和光源
 * - 暗色：Abyss Blue 深海星蓝多层静态光场，衬托墨蓝晶玻卡片的高光描边
 */
@Composable
fun rememberThemeBackdropDrawer(
    t: Th,
    @Suppress("UNUSED_PARAMETER") animate: Boolean = false
): DrawScope.(fullSize: Size) -> Unit {
    return remember(t) {
        val draw: DrawScope.(Size) -> Unit = { fullSize ->
            val targetW = max(fullSize.width, 1f)
            val targetH = max(fullSize.height, 1f)
            val orbRadius = min(targetW, targetH) * 0.98f

            val baseBrush = Brush.linearGradient(
                colors = listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
                start = Offset.Zero,
                end = Offset(targetW, targetH)
            )
            drawRect(brush = baseBrush)

            // 浅色 / 深色光场按 lightMix 交叉淡入淡出（不再是 isLight 硬切换），
            // 深浅色切换时两层光晕随底色一起柔和过渡，不会在某一帧突然换一套光。
            val lightMix = t.lightMix.coerceIn(0f, 1f)
            if (lightMix > 0.001f) {
                // 主光源：右上冰蓝云雾
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x9673A2DD).atMix(lightMix), Color(0x38B5D5F6).atMix(lightMix), Color.Transparent
                        ),
                        center = Offset(targetW * 0.86f, targetH * 0.22f),
                        radius = orbRadius
                    )
                )
                // 左上纯净白光晕，强化标题与首屏卡片通透感
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xB8FFFFFF).atMix(lightMix), Color(0x33FFFFFF).atMix(lightMix), Color.Transparent
                        ),
                        center = Offset(targetW * 0.16f, targetH * 0.12f),
                        radius = orbRadius * 0.82f
                    )
                )
                // 左下柔和天青漫反射，呼应底部液态玻璃浮岛
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x6692BEF2).atMix(lightMix), Color(0x20D0E3F7).atMix(lightMix), Color.Transparent
                        ),
                        center = Offset(targetW * 0.18f, targetH * 0.84f),
                        radius = orbRadius * 0.90f
                    )
                )
            }
            val darkMix = 1f - lightMix
            if (darkMix > 0.001f) {
                // 暗色主光源：深海星蓝光晕
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x94345780).atMix(darkMix), Color(0x3A102038).atMix(darkMix), Color.Transparent
                        ),
                        center = Offset(targetW * 0.84f, targetH * 0.22f),
                        radius = orbRadius
                    )
                )
                // 左下微弱渊蓝辉光，衬托底部液态玻璃浮岛折射
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x5221426B).atMix(darkMix), Color(0x1C0D1B30).atMix(darkMix), Color.Transparent
                        ),
                        center = Offset(targetW * 0.20f, targetH * 0.82f),
                        radius = orbRadius * 0.85f
                    )
                )
            }
        }
        draw
    }
}

/** 按权重缩放光晕颜色的透明度（用于浅/深色光场交叉淡入淡出） */
private fun Color.atMix(weight: Float): Color = copy(alpha = alpha * weight)

/** 便捷修饰符：为二级详情页和独立预览绘制统一液态玻璃静态光学背景。 */
@Composable
fun Modifier.themeBackdrop(t: Th, animate: Boolean = false): Modifier {
    val drawer = rememberThemeBackdropDrawer(t, animate = animate)
    return this.drawBehind { drawer(size) }
}
