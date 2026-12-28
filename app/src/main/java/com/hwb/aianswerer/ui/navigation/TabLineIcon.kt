package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed

private val IdleTabStroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val ActiveTabStroke = Stroke(width = 1.95f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/**
 * 在 24×24 的虚拟坐标里构建四个标签的线性图标。
 * 每个子路径都拆成独立的 Path：Compose 1.8 的 PathMeasure 只测量一条 contour，
 * 合并成一条 Path 会导致只勾第一条线，其余等到进度=1 才整体出现。
 */
internal fun buildTabGlyphPaths(glyph: TabGlyph): List<Path> = when (glyph) {
    TabGlyph.HOME -> listOf(
        // 屋顶
        Path().apply {
            moveTo(3.4f, 11.2f)
            lineTo(12f, 4.0f)
            lineTo(20.6f, 11.2f)
        },
        // 墙体
        Path().apply {
            moveTo(5.6f, 9.8f)
            lineTo(5.6f, 18.9f)
            quadraticBezierTo(5.6f, 20.3f, 7.0f, 20.3f)
            lineTo(17.0f, 20.3f)
            quadraticBezierTo(18.4f, 20.3f, 18.4f, 18.9f)
            lineTo(18.4f, 9.8f)
        },
        // 门
        Path().apply {
            moveTo(10.0f, 20.3f)
            lineTo(10.0f, 14.7f)
            quadraticBezierTo(10.0f, 13.5f, 11.2f, 13.5f)
            lineTo(12.8f, 13.5f)
            quadraticBezierTo(14.0f, 13.5f, 14.0f, 14.7f)
            lineTo(14.0f, 20.3f)
        }
    )
    TabGlyph.MODELS -> listOf(
        // 顶层菱形
        Path().apply {
            moveTo(12f, 3.6f)
            lineTo(20.4f, 8.0f)
            lineTo(12f, 12.4f)
            lineTo(3.6f, 8.0f)
            close()
        },
        // 中层折线
        Path().apply {
            moveTo(3.6f, 11.8f)
            lineTo(12f, 16.2f)
            lineTo(20.4f, 11.8f)
        },
        // 底层折线
        Path().apply {
            moveTo(3.6f, 15.6f)
            lineTo(12f, 20.0f)
            lineTo(20.4f, 15.6f)
        }
    )
    TabGlyph.EXTENSIONS -> listOf(
        // 左上圆角方块
        Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 3.6f, top = 3.6f, right = 10.6f, bottom = 10.6f,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.8f, 1.8f)
                )
            )
        },
        // 左下圆角方块
        Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 3.6f, top = 13.4f, right = 10.6f, bottom = 20.4f,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.8f, 1.8f)
                )
            )
        },
        // 右下圆角方块
        Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 13.4f, top = 13.4f, right = 20.4f, bottom = 20.4f,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.8f, 1.8f)
                )
            )
        },
        // 右上加号竖线与横线
        Path().apply { moveTo(16.9f, 3.8f); lineTo(16.9f, 10.4f) },
        Path().apply { moveTo(13.6f, 7.1f); lineTo(20.2f, 7.1f) }
    )
    TabGlyph.SETTINGS -> listOf(
        Path().apply { moveTo(4.0f, 6.2f); lineTo(20.0f, 6.2f) },
        Path().apply { moveTo(4.0f, 12.0f); lineTo(20.0f, 12.0f) },
        Path().apply { moveTo(4.0f, 17.8f); lineTo(20.0f, 17.8f) },
        Path().apply { addOval(Rect(13.05f, 4.05f, 17.35f, 8.35f)) },
        Path().apply { addOval(Rect(6.55f, 9.85f, 10.85f, 14.15f)) },
        Path().apply { addOval(Rect(11.55f, 15.65f, 15.85f, 19.95f)) }
    )
}

/**
 * 选中态：图标从 0 开始沿全部子路径逐段勾出（线条勾勒动效）。
 * 未选中态：显示完整的低对比度线条轮廓。
 *
 * [progressOverride] 仅用于预览静态帧，正常使用不传。
 */
@Composable
internal fun TabLineIcon(
    glyph: TabGlyph,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    progressOverride: Float? = null
) {
    val inspection = LocalInspectionMode.current
    val progress = remember { Animatable(if (selected) 1f else 0f) }
    var firstEffect by remember { mutableStateOf(true) }

    LaunchedEffect(selected, inspection) {
        if (selected) {
            // 静态预览 / 初次进入：选中项直接展示勾完的线稿。
            // 预览交互或真实页面切换标签时：从 0 重新勾出。
            if (firstEffect && inspection) {
                progress.snapTo(1f)
            } else {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
            }
        } else {
            progress.snapTo(0f)
        }
        firstEffect = false
    }

    val paths = remember(glyph) { buildTabGlyphPaths(glyph) }
    val measure = remember { PathMeasure() }
    val partial = remember { Path() }
    val contourLengths = remember(glyph) {
        val probe = PathMeasure()
        paths.map { path ->
            probe.setPath(path, false)
            probe.length
        }
    }
    val totalLength = remember(contourLengths) { contourLengths.sum() }

    Canvas(modifier) {
        val scale = size.minDimension / 24f
        val shown = (progressOverride ?: progress.value).coerceIn(0f, 1f)
        withTransform({
            scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) {
            // 未选中态保留完整线稿；选中态从空白开始，不画任何底稿。
            if (!selected) {
                paths.forEach { path ->
                    drawPath(path = path, color = tint.copy(alpha = 0.70f), style = IdleTabStroke)
                }
            }
            if (selected && shown > 0f) {
                if (shown >= 1f) {
                    paths.forEach { path -> drawPath(path = path, color = tint, style = ActiveTabStroke) }
                } else {
                    partial.reset()
                    var remaining = totalLength * shown
                    var i = 0
                    while (i < paths.size && remaining > 0f) {
                        val length = contourLengths[i]
                        val end = minOf(length, remaining)
                        if (end > 0f) {
                            measure.setPath(paths[i], false)
                            measure.getSegment(0f, end, partial, true)
                        }
                        remaining -= length
                        i++
                    }
                    drawPath(path = partial, color = tint, style = ActiveTabStroke)
                }
            }
        }
    }
}

// =============================================================================
// Previews — 0% / 25% / 50% / 75% / 100% 的线条勾勒静态帧
// =============================================================================
@Preview(name = "标签图标 — 线条勾勒帧（浅色）", widthDp = 210, heightDp = 160, showBackground = true)
@Composable
private fun TabLineIconFramesPreview() {
    Themed(LH) { t ->
        Column(
            Modifier.background(t.bg1).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TabGlyph.entries.forEach { glyph ->
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { p ->
                        TabLineIcon(
                            glyph = glyph,
                            selected = true,
                            tint = t.p,
                            modifier = Modifier.size(24.dp),
                            progressOverride = p
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "标签图标 — 未选中态（浅色）", widthDp = 180, heightDp = 64, showBackground = true)
@Composable
private fun TabLineIconUnselectedPreview() {
    Themed(LH) { t ->
        Row(
            Modifier.background(t.bg1).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            TabGlyph.entries.forEach { glyph ->
                TabLineIcon(glyph = glyph, selected = false, tint = t.osv, modifier = Modifier.size(24.dp))
            }
        }
    }
}
