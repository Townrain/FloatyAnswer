package com.hwb.aianswerer.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.ui.theme.floatingPanelBorder
import com.hwb.aianswerer.ui.theme.floatingPanelBottom
import com.hwb.aianswerer.ui.theme.floatingPanelTop
import com.hwb.aianswerer.ui.theme.mix
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =============================================================================
// Visual tokens (pure, unit-testable for overlay visibility & contrast)
// =============================================================================

internal data class QuickPanelVisual(
    val panelTop: Color,
    val panelBottom: Color,
    val panelBorder: Color,
    val idleBtnBg: Color,
    val idleBtnBorder: Color,
    val idleIconTint: Color,
    val enabledBorder: Color,
    val enabledIconTint: Color
)

/**
 * 为长按呼出的快捷功能条提供高不透明度、跨明暗第三方应用都清晰可读的视觉配色。
 * 与浮动答案卡片（AnswerCard）保持同一套主题高对比底板，并按 [Th.lightMix] 连续插值，
 * 深浅色切换时不会在 0.5 处硬跳色。
 */
internal fun resolveQuickPanelVisual(t: Th): QuickPanelVisual =
    QuickPanelVisual(
        panelTop = t.floatingPanelTop(),
        panelBottom = t.floatingPanelBottom(),
        panelBorder = t.floatingPanelBorder(),
        idleBtnBg = if (t.isLiquidGlass) t.ch.qIdle else t.mix(Color(0xFFECEDF1), Color(0xFF2B2B2F)),
        idleBtnBorder = t.ob.copy(alpha = t.mix(0.14f, 0.18f)),
        idleIconTint = t.ob.copy(alpha = t.mix(0.88f, 0.90f)),
        enabledBorder = t.mix(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.35f)),
        enabledIconTint = t.p.contrastOnColor()
    )

internal data class QuickToggleMetrics(
    val buttonSizeDp: Float,
    val iconSizeDp: Float,
    val spacingDp: Float
)

/**
 * 在常规 1~6 项动作时维持 40dp 按钮与 6dp 间距；
 * 当开启语音监听/强截屏使动作数达到 7~8 项并超出单行可用宽度时，平滑压缩间距与按钮尺寸
 * （下限 34dp 按钮 / 4dp 间距），避免在 375dp 屏宽设备上把末端按钮裁出视口。
 */
internal fun resolveQuickToggleMetrics(
    actionCount: Int,
    maxPanelWidthDp: Float,
    defaultBtnSizeDp: Float = FWDims.quickBtnSize.value,
    defaultIconSizeDp: Float = FWDims.quickBtnIconSize.value,
    defaultSpacingDp: Float = FWDims.quickBtnSpacing.value,
    horizontalPaddingDp: Float = FWDims.quickPanelHPadding.value
): QuickToggleMetrics {
    if (actionCount <= 1) {
        return QuickToggleMetrics(defaultBtnSizeDp, defaultIconSizeDp, defaultSpacingDp)
    }
    val innerBudget = (maxPanelWidthDp - horizontalPaddingDp * 2f).coerceAtLeast(defaultBtnSizeDp)
    val defaultRequired = actionCount * defaultBtnSizeDp + (actionCount - 1) * defaultSpacingDp
    if (defaultRequired <= innerBudget) {
        return QuickToggleMetrics(defaultBtnSizeDp, defaultIconSizeDp, defaultSpacingDp)
    }
    val compactSpacing = 4f.coerceAtMost(defaultSpacingDp)
    val availableForButtons = innerBudget - (actionCount - 1) * compactSpacing
    val fittedBtn = kotlin.math.floor((availableForButtons / actionCount).toDouble()).toFloat()
        .coerceIn(34f, defaultBtnSizeDp)
    val fittedIcon = (fittedBtn * (defaultIconSizeDp / defaultBtnSizeDp))
        .coerceIn(15f, defaultIconSizeDp)
    return QuickToggleMetrics(
        buttonSizeDp = fittedBtn,
        iconSizeDp = fittedIcon,
        spacingDp = compactSpacing
    )
}

// =============================================================================
// QuickToggles — expandable row of floating quick-action buttons
// =============================================================================

@Composable
internal fun QuickToggles(
    t: Th,
    actions: List<QuickAction>,
    scale: Float,
    isLeftSide: Boolean,
    transformOrigin: TransformOrigin
) {
    val isPreview = LocalInspectionMode.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val maxPanelWidth = (screenWidthDp.dp - 64.dp).coerceAtLeast(160.dp)
    val metrics = remember(actions.size, maxPanelWidth) {
        resolveQuickToggleMetrics(actions.size, maxPanelWidth.value)
    }
    val animatablePool = remember { ArrayList<Animatable<Float, AnimationVector1D>>() }
    while (animatablePool.size < actions.size) {
        animatablePool.add(Animatable(if (isPreview) 1f else 0f))
    }
    val itemAnimatables = animatablePool.subList(0, actions.size)
    val isExpanding = scale > 0.5f

    LaunchedEffect(isExpanding, actions.size) {
        if (isExpanding) {
            val order = (if (isLeftSide) itemAnimatables.indices else itemAnimatables.indices.reversed())
                .filter { index -> itemAnimatables[index].value < 0.99f }
            order.forEachIndexed { i, index ->
                if (i > 0) delay(FWAnim.staggerDelayMs.toLong())
                launch { itemAnimatables[index].animateTo(1f, FWAnim.expandSpring) }
            }
        } else {
            val order = if (isLeftSide) itemAnimatables.indices.reversed() else itemAnimatables.indices
            order.forEachIndexed { i, index ->
                if (i > 0) delay(FWAnim.staggerDelayMs.toLong())
                launch { itemAnimatables[index].animateTo(0f, FWAnim.collapseSpring) }
            }
        }
    }

    val orderedActions = if (isLeftSide) actions else actions.asReversed()
    val visual = remember(t) { resolveQuickPanelVisual(t) }
    val panelShape = RoundedCornerShape(26.dp)

    val slideOffset by animateFloatAsState(
        if (isExpanding) 0f else if (isLeftSide) -20f else 20f,
        spring(0.85f, 1000f), label = "so"
    )

    Box(
        Modifier
            .graphicsLayer {
                scaleX = scale; scaleY = scale; alpha = scale
                this.transformOrigin = transformOrigin
                translationX = slideOffset
            }
            .padding(FWDims.quickPanelShadowPad)
    ) {
        Row(
            Modifier
                .widthIn(max = maxPanelWidth)
                .shadow(8.dp, panelShape, spotColor = Color.Black.copy(alpha = 0.28f))
                .clip(panelShape)
                .background(
                    Brush.verticalGradient(
                        listOf(visual.panelTop, visual.panelBottom),
                        endY = Float.POSITIVE_INFINITY
                    )
                )
                .border(1.dp, visual.panelBorder, panelShape)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = FWDims.quickPanelHPadding, vertical = FWDims.quickPanelVPadding),
            horizontalArrangement = Arrangement.spacedBy(metrics.spacingDp.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            orderedActions.forEachIndexed { index, action ->
                val s = if (index < itemAnimatables.size) itemAnimatables[index].value else 0f
                QuickBtn(t, visual, action, s, metrics)
            }
        }
    }
}

// =============================================================================
// QuickBtn — individual circular quick-action toggle button
// =============================================================================

@Composable
private fun QuickBtn(
    t: Th,
    visual: QuickPanelVisual,
    action: QuickAction,
    itemScale: Float,
    metrics: QuickToggleMetrics
) {
    val isPreview = LocalInspectionMode.current
    val s by animateFloatAsState(
        if (action.enabled) 1.06f else 1f,
        FWAnim.expandSpring, label = "q"
    )

    val elasticScale = remember { Animatable(if (isPreview) 1f else 0f) }
    LaunchedEffect(itemScale) {
        if (itemScale > 0.5f && elasticScale.value < 0.5f) {
            elasticScale.snapTo(0.8f)
            elasticScale.animateTo(1.05f, spring(0.7f, 1200f))
            elasticScale.animateTo(1f, spring(0.85f, 1000f))
        } else if (itemScale < 0.5f) {
            elasticScale.snapTo(0f)
        }
    }

    Bouncy(onClick = action.onClick) {
        Box(
            Modifier
                .size(metrics.buttonSizeDp.dp)
                .graphicsLayer { scaleX = s * itemScale * elasticScale.value; scaleY = s * itemScale * elasticScale.value }
                .clip(CircleShape)
                .background(
                    if (action.enabled) Brush.linearGradient(
                        listOf(t.p, t.pe),
                        Offset.Zero, Offset.Infinite
                    )
                    else SolidColor(visual.idleBtnBg)
                )
                .border(
                    width = if (action.enabled) 1.dp else 0.75.dp,
                    color = if (action.enabled) visual.enabledBorder else visual.idleBtnBorder,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                action.icon, action.label,
                tint = if (action.enabled) visual.enabledIconTint else visual.idleIconTint,
                modifier = Modifier.size(metrics.iconSizeDp.dp)
            )
        }
    }
}

// =============================================================================
// Preview — 展开态快捷按钮（预览时跳过入场动画的 0 缩放初始帧）
// =============================================================================
internal fun previewQuickActions(): List<QuickAction> = listOf(
    QuickAction(LocalIcons.Vision, "视觉", true) {},
    QuickAction(LocalIcons.Globe, "联网", true) {},
    QuickAction(LocalIcons.Search, "截图", true) {},
    QuickAction(LocalIcons.Record, "录题", false) {},
    QuickAction(LocalIcons.Info, "更多", false) {}
)

@Preview(showBackground = true, widthDp = 300)
@Composable
private fun QuickTogglesPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(8.dp)) {
            QuickToggles(
                t = t,
                actions = previewQuickActions(),
                scale = 1f,
                isLeftSide = true,
                transformOrigin = TransformOrigin(0f, 0.5f)
            )
        }
    }
}
