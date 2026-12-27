package com.hwb.aianswerer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.ErrorRedLight
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.RecordingRed
import com.hwb.aianswerer.ui.theme.RecordingRedDark
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import kotlin.math.abs
import kotlin.math.hypot

// =============================================================================
// Pure geometry & hit-test helper for Window E (bottom drag-to-close hotzone)
// =============================================================================

/**
 * 底部拖曳关闭热区的纯几何计算与命中判定（无 Android Framework 依赖，便于单元测试）。
 *
 * 结合圆形热区、退出滞回（hysteresis）以及底边宽容触发，防止手指在边界抖动时反复闪烁，
 * 并保证快速甩到底部导航区边缘时也能稳定触发退出。
 */
object DismissZoneGeometry {
    const val ZONE_HEIGHT_DP = 116f
    const val TARGET_DIAMETER_DP = 58f
    const val HIT_RADIUS_DP = 56f
    const val EXIT_HYSTERESIS_MULTIPLIER = 1.25f
    const val PROXIMITY_START_MULTIPLIER = 2.6f

    private const val CENTER_HEIGHT_FRACTION = 0.45f
    private const val BOTTOM_SLAM_MARGIN_DP = 24f
    private const val BOTTOM_SLAM_HORIZONTAL_MULTIPLIER = 1.4f

    /**
     * 计算底部关闭目标圆心在屏幕坐标系中的像素位置 `(cx, cy)`。
     *
     * 水平居中于屏幕，垂直位于 `safeBottomInsetPx` 上方 `ZONE_HEIGHT_DP * 0.45f * density` 处。
     */
    fun targetCenter(
        screenWidth: Float,
        screenHeight: Float,
        safeBottomInsetPx: Float,
        density: Float
    ): Pair<Float, Float> {
        val safeDensity = density.coerceAtLeast(0f)
        val safeInset = safeBottomInsetPx.coerceAtLeast(0f)
        val cx = (screenWidth / 2f).coerceAtLeast(0f)
        val cy = (screenHeight - safeInset - (ZONE_HEIGHT_DP * CENTER_HEIGHT_FRACTION * safeDensity))
            .coerceAtLeast(0f)
        return cx to cy
    }

    /**
     * 判定当前手指/悬浮球中心是否命中底部关闭热区。
     *
     * - 未激活时使用 `HIT_RADIUS_DP * density`；已激活时扩大为
     *   `HIT_RADIUS_DP * EXIT_HYSTERESIS_MULTIPLIER * density`（滞回防抖）。
     * - 当纵坐标进入底边宽容带（`screenHeight - safeBottomInsetPx - 24dp` 以下）
     *   且水平偏差在 `HIT_RADIUS_DP * 1.4f * density` 内时也判定命中。
     */
    fun isPointInDismissZone(
        fingerCenterX: Float,
        fingerCenterY: Float,
        screenWidth: Float,
        screenHeight: Float,
        safeBottomInsetPx: Float,
        density: Float,
        wasActive: Boolean = false
    ): Boolean {
        if (density <= 0f || screenWidth <= 0f || screenHeight <= 0f) return false
        if (!fingerCenterX.isFinite() || !fingerCenterY.isFinite()) return false

        val safeInset = safeBottomInsetPx.coerceAtLeast(0f)
        val (cx, cy) = targetCenter(screenWidth, screenHeight, safeInset, density)
        val dx = fingerCenterX - cx
        val dy = fingerCenterY - cy
        val distance = hypot(dx, dy)

        val effectiveRadius = HIT_RADIUS_DP * density *
            if (wasActive) EXIT_HYSTERESIS_MULTIPLIER else 1f
        if (distance <= effectiveRadius) return true

        val bottomSlamThresholdY = screenHeight - safeInset - (BOTTOM_SLAM_MARGIN_DP * density)
        val bottomSlamHalfWidth = HIT_RADIUS_DP * BOTTOM_SLAM_HORIZONTAL_MULTIPLIER * density
        return fingerCenterY >= bottomSlamThresholdY && abs(dx) <= bottomSlamHalfWidth
    }

    /**
     * 计算手指接近关闭目标的归一化接近度，范围 `[0f, 1f]`：
     * - 距离 `>= HIT_RADIUS_DP * PROXIMITY_START_MULTIPLIER * density` 时返回 `0f`
     * - 距离 `<= HIT_RADIUS_DP * density` 时返回 `1f`
     * - 其间线性插值
     */
    fun computeProximity(
        fingerCenterX: Float,
        fingerCenterY: Float,
        screenWidth: Float,
        screenHeight: Float,
        safeBottomInsetPx: Float,
        density: Float
    ): Float {
        if (density <= 0f || screenWidth <= 0f || screenHeight <= 0f) return 0f
        if (!fingerCenterX.isFinite() || !fingerCenterY.isFinite()) return 0f

        val safeInset = safeBottomInsetPx.coerceAtLeast(0f)
        val (cx, cy) = targetCenter(screenWidth, screenHeight, safeInset, density)
        val distance = hypot(fingerCenterX - cx, fingerCenterY - cy)
        if (!distance.isFinite()) return 0f

        val innerRadius = HIT_RADIUS_DP * density
        val outerRadius = HIT_RADIUS_DP * PROXIMITY_START_MULTIPLIER * density
        val span = outerRadius - innerRadius
        if (span <= 0f) return if (distance <= innerRadius) 1f else 0f

        return ((outerRadius - distance) / span).coerceIn(0f, 1f)
    }
}

// =============================================================================
// Visual tokens (pure, unit-testable for cross-app legibility & contrast)
// =============================================================================

internal data class DismissZoneVisual(
    val scrimMid: Color,
    val scrimBottom: Color,
    val targetTopBg: Color,
    val targetBottomBg: Color,
    val targetBorder: Color,
    val iconTint: Color,
    val haloColor: Color,
    val labelBg: Color,
    val labelBorder: Color,
    val labelText: Color
)

/**
 * 解析底部关闭热区在不同主题、接近度与激活态下的暖浅/深紫玻璃与警示红视觉配色，
 * 确保覆盖在任意明暗第三方应用之上都具备清晰辨识度。
 */
internal fun resolveDismissZoneVisual(
    t: Th,
    isTargetActive: Boolean,
    proximity: Float
): DismissZoneVisual {
    val p = proximity.coerceIn(0f, 1f)
    if (isTargetActive) {
        return DismissZoneVisual(
            scrimMid = RecordingRedDark.copy(alpha = 0.24f),
            scrimBottom = Color(0xFF3A0B10).copy(alpha = 0.60f),
            targetTopBg = RecordingRed,
            targetBottomBg = RecordingRedDark,
            targetBorder = Color.White.copy(alpha = 0.72f),
            iconTint = Color.White,
            haloColor = RecordingRed,
            labelBg = RecordingRedDark.copy(alpha = 0.92f),
            labelBorder = ErrorRedLight.copy(alpha = 0.60f),
            labelText = Color.White
        )
    }

    return if (t.isLight) {
        val scrimBottom = lerp(
            Color(0xFF241B18).copy(alpha = 0.24f),
            Color(0xFF3E1014).copy(alpha = 0.42f),
            p
        )
        DismissZoneVisual(
            scrimMid = scrimBottom.copy(alpha = scrimBottom.alpha * 0.36f),
            scrimBottom = scrimBottom,
            targetTopBg = lerp(
                Color(0xFFF8F4F0).copy(alpha = 0.94f),
                Color(0xFFFFEDE9).copy(alpha = 0.96f),
                p * 0.5f
            ),
            targetBottomBg = lerp(
                Color(0xFFF0EAE4).copy(alpha = 0.94f),
                Color(0xFFFDE0DA).copy(alpha = 0.96f),
                p * 0.5f
            ),
            targetBorder = lerp(t.ob.copy(alpha = 0.20f), t.err.copy(alpha = 0.65f), p),
            iconTint = lerp(t.ob.copy(alpha = 0.86f), t.err, p * 0.7f),
            haloColor = t.err,
            labelBg = Color(0xFFF8F4F0).copy(alpha = 0.92f),
            labelBorder = lerp(t.ob.copy(alpha = 0.14f), t.err.copy(alpha = 0.32f), p),
            labelText = t.ob
        )
    } else {
        val scrimBottom = lerp(
            Color(0xFF161018).copy(alpha = 0.30f),
            Color(0xFF3A0E12).copy(alpha = 0.46f),
            p
        )
        DismissZoneVisual(
            scrimMid = scrimBottom.copy(alpha = scrimBottom.alpha * 0.36f),
            scrimBottom = scrimBottom,
            targetTopBg = lerp(
                Color(0xFF2D2430).copy(alpha = 0.94f),
                Color(0xFF421F24).copy(alpha = 0.96f),
                p * 0.55f
            ),
            targetBottomBg = lerp(
                Color(0xFF211A24).copy(alpha = 0.94f),
                Color(0xFF32161B).copy(alpha = 0.96f),
                p * 0.55f
            ),
            targetBorder = lerp(Color.White.copy(alpha = 0.24f), t.err.copy(alpha = 0.70f), p),
            iconTint = lerp(Color.White.copy(alpha = 0.90f), ErrorRedLight, p * 0.6f),
            haloColor = t.err,
            labelBg = Color(0xFF28202A).copy(alpha = 0.92f),
            labelBorder = lerp(Color.White.copy(alpha = 0.18f), t.err.copy(alpha = 0.38f), p),
            labelText = Color.White.copy(alpha = 0.94f)
        )
    }
}

private val DismissLabelShape = RoundedCornerShape(50)

// =============================================================================
// Window E — Bottom Drag-to-Close Hotzone Overlay
// =============================================================================

/**
 * Window E 内容：停靠在屏幕底部的不可触摸拖曳关闭热区覆盖层（`FLAG_NOT_TOUCHABLE`）。
 *
 * 拖动悬浮球时从底部滑入，随手指靠近平滑缩放并微调红晕，命中热区后转为高饱和警示红与
 * 柔和外发光晕，并提示"松手退出答题模式"。
 */
@Composable
fun WindowEContent(
    t: Th,
    visible: Boolean,
    isTargetActive: Boolean,
    proximity: Float,
    bottomInsetDp: Dp = 0.dp
) {
    val clampedProximity = proximity.coerceIn(0f, 1f)
    val safeBottomInset = bottomInsetDp.coerceAtLeast(0.dp)
    val visual = remember(t, isTargetActive, clampedProximity) {
        resolveDismissZoneVisual(t, isTargetActive, clampedProximity)
    }

    val targetScale by animateFloatAsState(
        targetValue = if (isTargetActive) 1.16f else 1f + 0.08f * clampedProximity,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "dismissTargetScale"
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (isTargetActive) 1f else clampedProximity * 0.35f,
        animationSpec = tween(180),
        label = "dismissHaloAlpha"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (isTargetActive) 2.dp else 1.dp,
        animationSpec = tween(160),
        label = "dismissBorderWidth"
    )
    val targetShadowElevation by animateDpAsState(
        targetValue = if (isTargetActive) 14.dp else 8.dp,
        animationSpec = tween(180),
        label = "dismissShadowElevation"
    )

    val scrimMid by animateColorAsState(visual.scrimMid, tween(180), label = "dismissScrimMid")
    val scrimBottom by animateColorAsState(visual.scrimBottom, tween(180), label = "dismissScrimBottom")
    val targetTopBg by animateColorAsState(visual.targetTopBg, tween(160), label = "dismissTargetTop")
    val targetBottomBg by animateColorAsState(visual.targetBottomBg, tween(160), label = "dismissTargetBottom")
    val targetBorder by animateColorAsState(visual.targetBorder, tween(160), label = "dismissTargetBorder")
    val iconTint by animateColorAsState(visual.iconTint, tween(160), label = "dismissIconTint")
    val haloColor by animateColorAsState(visual.haloColor, tween(180), label = "dismissHaloColor")
    val labelBg by animateColorAsState(visual.labelBg, tween(160), label = "dismissLabelBg")
    val labelBorder by animateColorAsState(visual.labelBorder, tween(160), label = "dismissLabelBorder")
    val labelText by animateColorAsState(visual.labelText, tween(160), label = "dismissLabelText")
    val targetShadowColor by animateColorAsState(
        targetValue = if (isTargetActive) RecordingRed.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.28f),
        animationSpec = tween(180),
        label = "dismissShadowColor"
    )

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(150)) { it / 2 } + fadeOut(tween(140))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DismissZoneGeometry.ZONE_HEIGHT_DP.dp + safeBottomInset)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.45f to scrimMid,
                            1.0f to scrimBottom
                        )
                    )
                    .padding(bottom = safeBottomInset + 12.dp, top = 12.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Compact translucent pill label above target so thumb never obscures hint text
                    Box(
                        modifier = Modifier
                            .shadow(4.dp, DismissLabelShape, spotColor = Color.Black.copy(alpha = 0.24f))
                            .clip(DismissLabelShape)
                            .background(labelBg)
                            .border(0.75.dp, labelBorder, DismissLabelShape)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isTargetActive) "松手退出答题模式" else "拖动到此处关闭",
                            style = DW.LabelSmall.copy(
                                color = labelText,
                                fontWeight = if (isTargetActive) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            maxLines = 1
                        )
                    }

                    // Centered circular dismiss target with soft halo & crisp close icon
                    Box(
                        modifier = Modifier
                            .size(DismissZoneGeometry.TARGET_DIAMETER_DP.dp)
                            .graphicsLayer {
                                scaleX = targetScale
                                scaleY = targetScale
                            }
                            .drawBehind {
                                if (haloAlpha > 0.01f && size.maxDimension > 0f) {
                                    val haloRadius = size.maxDimension * 0.92f
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            0.0f to haloColor.copy(alpha = 0.44f * haloAlpha),
                                            0.55f to haloColor.copy(alpha = 0.16f * haloAlpha),
                                            1.0f to Color.Transparent,
                                            center = center,
                                            radius = haloRadius
                                        ),
                                        radius = haloRadius,
                                        center = center
                                    )
                                }
                            }
                            .shadow(
                                elevation = targetShadowElevation,
                                shape = CircleShape,
                                ambientColor = targetShadowColor,
                                spotColor = targetShadowColor
                            )
                            .clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(targetTopBg, targetBottomBg)
                                )
                            )
                            .border(borderWidth, targetBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = LocalIcons.Close,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

// =============================================================================
// Preview — 底部拖曳关闭热区（Window E）
// =============================================================================
@Preview(name = "Window E · 关闭热区（浅色 · 激活）", showBackground = true, widthDp = 360, heightDp = 220)
@Composable
private fun WindowEPreview() {
    Themed(LH) { t ->
        Box(Modifier.fillMaxWidth().heightIn(min = 220.dp).background(t.bg1)) {
            WindowEContent(t = t, visible = true, isTargetActive = true, proximity = 1f)
        }
    }
}

@Preview(name = "Window E · 关闭热区（深色 · 接近中）", showBackground = true, widthDp = 360, heightDp = 220)
@Composable
private fun WindowEPreviewDark() {
    Themed(DH) { t ->
        Box(Modifier.fillMaxWidth().heightIn(min = 220.dp).background(t.bg1)) {
            WindowEContent(t = t, visible = true, isTargetActive = false, proximity = 0.5f)
        }
    }
}
