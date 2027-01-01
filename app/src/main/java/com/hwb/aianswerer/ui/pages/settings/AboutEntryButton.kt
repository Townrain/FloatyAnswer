package com.hwb.aianswerer.ui.pages.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.mix

// =============================================================================
// Previews
// =============================================================================
@Preview(showBackground = true, backgroundColor = 0xFFEBF1F7, widthDp = 120, heightDp = 74, name = "关于入口 方案A — Light")
@Composable
private fun AboutEntryLightPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg2).padding(12.dp)) { AboutEntryButton(t = t, onClick = {}) }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0D1B30, widthDp = 120, heightDp = 74, name = "关于入口 方案A — Dark")
@Composable
private fun AboutEntryDarkPreview() {
    Themed(DH) { t ->
        Box(Modifier.background(t.bg2).padding(12.dp)) { AboutEntryButton(t = t, onClick = {}) }
    }
}

// =============================================================================
// 方案 A「光学 i」— 设置页顶栏「关于」入口
//
// 设计稿见 demo/settings-about-entry-demo.html：
//  · 容器：34dp 圆形，155° 光学玻璃渐变（亮：白 → 浅主题蓝；暗：主题蓝薄雾 → 墨蓝晶玻）
//  · 描边：1dp 主题蓝细环（亮 34% / 暗 48%）+ 内顶镜面高光弧 + 内底微暗弧
//  · 投影：彩色柔光，静止 4dp，按下收缩到 2dp
//  · 图形：19dp 自绘双色圆头 i（圆点亮蓝 / 竖笔主题蓝；暗色为白 / 浅天蓝），去掉"圆里套圆"
//  · 按压：scale 0.92 弹簧回弹，不叠加全局 Indication 光晕
// =============================================================================
@Composable
internal fun AboutEntryButton(
    t: Th,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "关于 FloatyAnswer"
) {
    // 全部按 lightMix 连续取色，深浅色过渡时按钮不会在某一帧跳色
    // 所有取色均由当前主题主色派生，切换主题预设时按钮随之换色
    val fillTop = t.mix(Color.White, t.p.copy(alpha = 0.46f))
    val fillMid = t.mix(lerp(Color.White, t.p, 0.09f), lerp(t.bg2, t.p, 0.30f).copy(alpha = 0.78f))
    val fillEnd = t.mix(lerp(Color.White, t.p, 0.20f), t.bg2.copy(alpha = 0.92f))
    val rim = t.mix(t.p.copy(alpha = 0.34f), t.pe.copy(alpha = 0.48f))
    val topHighlight = t.ch.specT
    val bottomShade = t.mix(t.p.copy(alpha = 0.12f), Color(0x47000000))
    val dotColor = t.mix(t.pe, Color.White)
    val stemColor = t.mix(t.pd, t.ual)
    val glowK = t.ch.glow.coerceIn(0f, 1f)
    val glow = t.p.copy(alpha = t.mix(0.24f, 0.52f) * glowK)
    val glowPressed = t.p.copy(alpha = t.mix(0.16f, 0.36f) * glowK)

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "aboutEntryScale"
    )
    val elevation by animateDpAsState(
        targetValue = if (pressed) 2.dp else 4.dp,
        animationSpec = tween(durationMillis = 160),
        label = "aboutEntryElevation"
    )

    // 外层 48dp 静止触控热区（clickable 置于 graphicsLayer 之前），视觉圆球保持 34dp 且按压缩放不断触
    Box(
        modifier
            .size(48.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        val shadowMod = if (glowK > 0.01f) {
            Modifier.shadow(
                elevation = elevation,
                shape = CircleShape,
                ambientColor = if (pressed) glowPressed else glow,
                spotColor = if (pressed) glowPressed else glow,
                clip = false
            )
        } else {
            Modifier
        }
        Box(
            Modifier
                .size(34.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(shadowMod)
                .clip(CircleShape)
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    val c = center
                    // 155° 光学玻璃渐变：起点偏上、终点偏下，中点落在圆心
                    drawRect(
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(0f to fillTop, 0.52f to fillMid, 1f to fillEnd),
                            start = Offset(w * 0.26f, 0f),
                            end = Offset(w * 0.74f, h)
                        )
                    )
                    // 内顶镜面高光弧（约 200° → 340°），扁平主题 specT 为透明时自动跳过
                    if (topHighlight.alpha > 0.001f) {
                        val hiR = w / 2f - 1.6.dp.toPx()
                        drawArc(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, topHighlight, Color.Transparent),
                                startX = 0f,
                                endX = w
                            ),
                            startAngle = 200f,
                            sweepAngle = 140f,
                            useCenter = false,
                            topLeft = Offset(c.x - hiR, c.y - hiR),
                            size = Size(hiR * 2f, hiR * 2f),
                            style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    // 内底微暗弧（约 25° → 155°），托住玻璃厚度
                    val loR = w / 2f - 1.4.dp.toPx()
                    drawArc(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, bottomShade, Color.Transparent),
                            startX = 0f,
                            endX = w
                        ),
                        startAngle = 25f,
                        sweepAngle = 130f,
                        useCenter = false,
                        topLeft = Offset(c.x - loR, c.y - loR),
                        size = Size(loR * 2f, loR * 2f),
                        style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                // 1dp 主题蓝细环（压在渐变与高光之上、图形之下）
                .drawBehind {
                    val inset = 0.5.dp.toPx()
                    drawCircle(
                        color = rim,
                        radius = size.minDimension / 2f - inset,
                        style = Stroke(width = 1.dp.toPx())
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            // 自绘双色圆头 i（viewBox 24 → 19dp）
            Canvas(Modifier.size(19.dp)) {
                val s = size.minDimension / 24f
                drawCircle(
                    color = dotColor,
                    radius = 2.65f * s,
                    center = Offset(12f * s, 5.9f * s)
                )
                drawRoundRect(
                    color = stemColor,
                    topLeft = Offset(9.65f * s, 10.6f * s),
                    size = Size(4.7f * s, 10f * s),
                    cornerRadius = CornerRadius(2.35f * s, 2.35f * s)
                )
            }
        }
    }
}
