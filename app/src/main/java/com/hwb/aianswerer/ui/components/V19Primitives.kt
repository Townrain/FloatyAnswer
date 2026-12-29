package com.hwb.aianswerer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.bottomSpecularRim
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.ui.theme.floatingPanelBorder
import com.hwb.aianswerer.ui.theme.floatingPanelBrush
import com.hwb.aianswerer.ui.theme.topSpecularHighlight

// =============================================================================
// Shared tonal helpers derived from Th (so every theme stays consistent)
// =============================================================================

internal fun Th.subtleSurface(): Color = when {
    isLiquidGlass && isLight -> Color.White.copy(alpha = 0.44f)
    isLiquidGlass -> Color.White.copy(alpha = 0.08f)
    isLight -> Color(0xFFF0F1F4)
    else -> Color(0xFF262629)
}

internal fun Th.hairlineBorder(): Color = when {
    isLiquidGlass && isLight -> Color.White.copy(alpha = 0.72f)
    isLiquidGlass -> Color.White.copy(alpha = 0.22f)
    isLight -> Color.Black.copy(alpha = 0.06f)
    else -> Color.White.copy(alpha = 0.08f)
}

internal fun Th.solidCardSurface(): Color = when {
    isLiquidGlass && isLight -> Color(0xEBFFFFFF)
    isLiquidGlass -> Color(0xEB152338)
    isLight -> Color.White
    else -> gt
}

internal fun Th.warnColor(): Color = ac

/**
 * 统一液态玻璃卡片材质修饰器：
 * 亮白 / 深海磨砂渐变 + 柔和蓝灰外投影 + 1px 亮边 + 顶边 1px 镜面高光内线与底边内反光。
 */
private fun Modifier.v19CardChrome(
    t: Th,
    shape: Shape,
    cornerRadius: Dp,
    borderColor: Color?,
    backgroundColor: Color?
): Modifier {
    val bgModifier = when {
        backgroundColor != null -> Modifier.background(backgroundColor, shape)
        t.isLiquidGlass -> Modifier.background(Brush.verticalGradient(listOf(t.gt, t.gdp)), shape)
        else -> Modifier.background(t.gt, shape)
    }

    if (t.isLiquidGlass) {
        val shadowTint = if (t.isLight) Color(0xFF1D3557).copy(alpha = 0.20f) else Color.Black.copy(alpha = 0.42f)
        val effectiveBorder = borderColor ?: t.gb
        val topSpec = t.topSpecularHighlight()
        val botSpec = t.bottomSpecularRim()
        return this
            .shadow(
                elevation = if (t.isLight) 10.dp else 12.dp,
                shape = shape,
                ambientColor = shadowTint,
                spotColor = shadowTint
            )
            .clip(shape)
            .then(bgModifier)
            .drawWithContent {
                drawContent()
                val insetX = cornerRadius.toPx() * 0.55f
                if (size.width > insetX * 2f) {
                    // 顶边 1px 镜面高光线（CY Liquid Glass inset 0 1px 0 white）
                    drawLine(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.18f to topSpec,
                            0.82f to topSpec,
                            1f to Color.Transparent,
                            startX = insetX * 0.35f,
                            endX = size.width - insetX * 0.35f
                        ),
                        start = Offset(insetX * 0.35f, 1.dp.toPx()),
                        end = Offset(size.width - insetX * 0.35f, 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                    // 底边微弱内反光
                    drawLine(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.25f to botSpec,
                            0.75f to botSpec,
                            1f to Color.Transparent,
                            startX = insetX * 0.5f,
                            endX = size.width - insetX * 0.5f
                        ),
                        start = Offset(insetX * 0.5f, size.height - 0.75.dp.toPx()),
                        end = Offset(size.width - insetX * 0.5f, size.height - 0.75.dp.toPx()),
                        strokeWidth = 0.75.dp.toPx()
                    )
                }
            }
            .border(1.dp, effectiveBorder, shape)
    }

    // KSU Miuix：纯净无边框卡片（仅在显式指定告警/错误边框色时画 1dp 边）
    return this
        .clip(shape)
        .then(bgModifier)
        .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
}

private val V19NoFontPadding = PlatformTextStyle(includeFontPadding = false)
private val V19UniformLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

/** Equal-height horizontal container for paired cards/tiles/action buttons so siblings always align. */
@Composable
internal fun V19EqualHeightRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
        horizontalArrangement = horizontalArrangement,
        content = content
    )
}

// =============================================================================
// V19 Card Container
// =============================================================================

@Composable
internal fun V19Card(
    t: Th,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    borderColor: Color? = null,
    backgroundColor: Color? = null,
    contentPadding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier
            .fillMaxWidth()
            .v19CardChrome(t, shape, cornerRadius, borderColor, backgroundColor)
            .padding(contentPadding)
    ) {
        content()
    }
}

/** Card container without outer padding so cards with bottom drawer strips align edge-to-edge. */
@Composable
internal fun V19FlushCard(
    t: Th,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    borderColor: Color? = null,
    backgroundColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier
            .fillMaxWidth()
            .v19CardChrome(t, shape, cornerRadius, borderColor, backgroundColor)
    ) {
        content()
    }
}

// =============================================================================
// Micro Badges & Status Dot
// =============================================================================

internal enum class BadgeTone { NEUTRAL, OK, WARN, ERR, ACCENT }

@Composable
internal fun V19MicroBadge(
    text: String,
    t: Th,
    tone: BadgeTone = BadgeTone.NEUTRAL,
    mono: Boolean = false,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = when (tone) {
        BadgeTone.NEUTRAL -> t.subtleSurface() to t.osv
        BadgeTone.OK -> t.ok.copy(alpha = 0.14f) to t.ok
        BadgeTone.WARN -> t.warnColor().copy(alpha = 0.16f) to t.warnColor()
        BadgeTone.ERR -> t.err.copy(alpha = 0.14f) to t.err
        BadgeTone.ACCENT -> t.pc to t.opc
    }
    Box(
        modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = DW.LabelSmall.copy(
                color = fg,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
                letterSpacing = 0.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun V19StatusDot(color: Color, size: Dp = 7.dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
internal fun V19VersionPill(text: String, t: Th, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(999.dp))
            .background(t.gt)
            .border(1.dp, t.hairlineBorder(), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = DW.LabelSmall.copy(
                color = t.osv,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            ),
            maxLines = 1
        )
    }
}

// =============================================================================
// Segmented Control (with optional subtitle per option + sliding indicator)
// =============================================================================

internal data class SegmentOption<T>(
    val value: T,
    val label: String,
    val subtitle: String? = null
)

@Composable
internal fun <T> V19SegmentedBar(
    options: List<SegmentOption<T>>,
    selected: T,
    t: Th,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    usePrimaryContainer: Boolean = false
) {
    if (options.isEmpty()) return
    val selectedIndex = options.indexOfFirst { it.value == selected }.coerceAtLeast(0)
    val outerShape = RoundedCornerShape(if (compact) 10.dp else 12.dp)
    val innerShape = RoundedCornerShape(if (compact) 8.dp else 9.dp)
    val pad = if (compact) 2.5.dp else 3.dp
    val indicatorColor = when {
        usePrimaryContainer && t.isLiquidGlass -> if (t.isLight) Color(0xD8FFFFFF) else Color(0xCC1E385D)
        usePrimaryContainer -> t.pc
        t.isLiquidGlass -> if (t.isLight) Color(0xE0FFFFFF) else Color(0xCC1B2E4B)
        else -> if (t.isLight) Color.White else Color(0xFF3A3A3D)
    }
    val trackBorderMod = if (t.isLiquidGlass) {
        Modifier.border(1.dp, t.hairlineBorder(), outerShape)
    } else {
        Modifier
    }
    val density = LocalDensity.current
    var rowHeightPx by remember { mutableIntStateOf(0) }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(outerShape)
            .background(t.subtleSurface())
            .then(trackBorderMod)
            .padding(pad)
    ) {
        val segWidth = maxWidth / options.size
        val indicatorOffset by animateDpAsState(
            targetValue = segWidth * selectedIndex,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 500f),
            label = "v19SegOffset"
        )
        if (rowHeightPx > 0) {
            val thumbBorderColor = when {
                t.isLiquidGlass && t.isLight -> Color.White.copy(alpha = 0.92f)
                t.isLiquidGlass -> Color.White.copy(alpha = 0.28f)
                usePrimaryContainer -> t.p.copy(alpha = 0.35f)
                else -> Color.Transparent
            }
            Box(
                Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .height(with(density) { rowHeightPx.toDp() })
                    .then(
                        if (t.isMiuix && !usePrimaryContainer && t.isLight) {
                            Modifier.shadow(2.dp, innerShape, spotColor = Color.Black.copy(alpha = 0.08f))
                        } else Modifier
                    )
                    .clip(innerShape)
                    .background(indicatorColor)
                    .then(
                        if (thumbBorderColor != Color.Transparent) {
                            Modifier.border(width = if (t.isLiquidGlass) 1.dp else 0.5.dp, color = thumbBorderColor, shape = innerShape)
                        } else Modifier
                    )
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .onSizeChanged { rowHeightPx = it.height }
        ) {
            options.forEach { opt ->
                val isSelected = opt.value == selected
                val labelColor by animateColorAsState(
                    targetValue = if (isSelected) t.p else t.osv,
                    animationSpec = tween(180),
                    label = "v19SegColor"
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(innerShape)
                        .clickable(
                            enabled = enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(opt.value) }
                        .padding(
                            horizontal = 4.dp,
                            vertical = if (compact) 6.dp else if (opt.subtitle != null) 7.dp else 8.dp
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = opt.label,
                        style = DW.LabelMedium.copy(
                            color = labelColor,
                            fontSize = if (compact) 11.sp else 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            lineHeight = 16.sp,
                            platformStyle = V19NoFontPadding,
                            lineHeightStyle = V19UniformLineHeightStyle
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!opt.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = opt.subtitle,
                            style = DW.LabelSmall.copy(
                                color = if (isSelected) t.p.copy(alpha = 0.78f) else t.osv.copy(alpha = 0.75f),
                                fontSize = 9.5.sp,
                                lineHeight = 13.sp,
                                letterSpacing = 0.sp,
                                platformStyle = V19NoFontPadding,
                                lineHeightStyle = V19UniformLineHeightStyle
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

// =============================================================================
// Toggle Chip
// =============================================================================

@Composable
internal fun V19ToggleChip(
    label: String,
    selected: Boolean,
    t: Th,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = false
) {
    val bg by animateColorAsState(
        targetValue = if (selected) t.pc else t.subtleSurface(),
        animationSpec = tween(180),
        label = "v19ChipBg"
    )
    val border by animateColorAsState(
        targetValue = if (selected) t.p else t.hairlineBorder(),
        animationSpec = tween(180),
        label = "v19ChipBorder"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) t.opc else t.ob,
        animationSpec = tween(180),
        label = "v19ChipFg"
    )
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (leadingDot && selected) {
            V19StatusDot(t.p, size = 5.dp)
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            style = DW.LabelMedium.copy(
                color = fg,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// =============================================================================
// Selection Tile (LLM / VLM / Web Search / MCP)
// =============================================================================

@Composable
internal fun V19SelectionTile(
    topLabel: String,
    value: String,
    subtitle: String,
    t: Th,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingHint: String = "▾",
    highlighted: Boolean = false,
    monoValue: Boolean = true
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (highlighted) t.pc else t.subtleSurface()
    val borderColor = when {
        highlighted -> t.p.copy(alpha = 0.72f)
        t.isLiquidGlass -> t.hairlineBorder()
        else -> Color.Transparent
    }
    Column(
        modifier
            .clip(shape)
            .background(bg)
            .then(if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = topLabel,
                style = DW.LabelSmall.copy(
                    color = if (highlighted) t.opc.copy(alpha = 0.8f) else t.osv,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    letterSpacing = 0.sp,
                    platformStyle = V19NoFontPadding,
                    lineHeightStyle = V19UniformLineHeightStyle
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(end = 4.dp)
            )
            Text(
                text = trailingHint,
                style = DW.LabelSmall.copy(
                    color = if (highlighted) t.p else t.osv,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    platformStyle = V19NoFontPadding,
                    lineHeightStyle = V19UniformLineHeightStyle
                )
            )
        }
        Text(
            text = value,
            style = DW.LabelLarge.copy(
                color = if (highlighted) t.opc else t.ob,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = if (monoValue) FontFamily.Monospace else FontFamily.SansSerif,
                lineHeight = 18.sp,
                platformStyle = V19NoFontPadding,
                lineHeightStyle = V19UniformLineHeightStyle
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = DW.LabelSmall.copy(
                color = if (highlighted) t.opc.copy(alpha = 0.72f) else t.osv,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                letterSpacing = 0.sp,
                platformStyle = V19NoFontPadding,
                lineHeightStyle = V19UniformLineHeightStyle
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// =============================================================================
// Switch (Compact, Theme-Aligned)
// =============================================================================

@Composable
internal fun V19Switch(
    checked: Boolean,
    t: Th,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = t.w,
            checkedTrackColor = t.p,
            uncheckedThumbColor = t.w,
            uncheckedTrackColor = t.to,
            checkedBorderColor = Color.Transparent,
            uncheckedBorderColor = Color.Transparent,
            disabledCheckedTrackColor = t.p.copy(alpha = 0.35f),
            disabledUncheckedTrackColor = t.to.copy(alpha = 0.45f)
        )
    )
}

// =============================================================================
// Accordion Drawer Footer Strip
// =============================================================================

@Composable
internal fun V19AccordionDrawer(
    summary: String,
    expanded: Boolean,
    t: Th,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val chevRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 420f),
        label = "v19DrawerChev"
    )
    HorizontalDivider(color = t.hairlineBorder(), thickness = 0.75.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .background(t.subtleSurface())
            .clickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = summary,
            style = DW.LabelSmall.copy(
                color = t.osv,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Text(
            text = "▾",
            style = DW.LabelMedium.copy(color = t.osv),
            modifier = Modifier.graphicsLayer { rotationZ = chevRot }
        )
    }
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeIn(tween(180)),
        exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 500f)) + fadeOut(tween(140))
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(t.subtleSurface())
        ) {
            HorizontalDivider(color = t.hairlineBorder().copy(alpha = 0.7f), thickness = 0.5.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                content()
            }
        }
    }
}

// =============================================================================
// Compact Action Button & Warning Banner
// =============================================================================

@Composable
internal fun V19ActionButton(
    text: String,
    t: Th,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(if (t.isMiuix) 12.dp else 11.dp)
    val bg = when {
        !enabled -> t.subtleSurface().copy(alpha = 0.5f)
        primary -> t.p
        danger -> t.err.copy(alpha = 0.12f)
        else -> t.subtleSurface()
    }
    val border = when {
        primary && t.isLiquidGlass -> Color.White.copy(alpha = 0.32f)
        primary -> Color.Transparent
        danger -> t.err.copy(alpha = 0.30f)
        t.isLiquidGlass -> t.hairlineBorder()
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> t.osv.copy(alpha = 0.5f)
        primary -> t.p.contrastOnColor()
        danger -> t.err
        else -> t.ob
    }
    val shadowMod = if (primary && enabled && t.isLiquidGlass) {
        Modifier.shadow(8.dp, shape, ambientColor = t.p.copy(alpha = 0.35f), spotColor = t.p.copy(alpha = 0.42f))
    } else {
        Modifier
    }
    Box(
        modifier
            .then(shadowMod)
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = DW.LabelMedium.copy(
                color = fg,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                platformStyle = V19NoFontPadding,
                lineHeightStyle = V19UniformLineHeightStyle
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun V19WarnBanner(
    text: String,
    t: Th,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.WARN,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val accent = when (tone) {
        BadgeTone.OK -> t.ok
        BadgeTone.ERR -> t.err
        else -> t.warnColor()
    }
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accent.copy(alpha = 0.13f))
            .border(1.dp, accent.copy(alpha = 0.34f), shape)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = text,
            style = DW.BodySmall.copy(color = accent, fontSize = 11.5.sp, lineHeight = 16.sp),
            modifier = Modifier.weight(1f)
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            V19ActionButton(text = actionLabel, t = t, onClick = onAction, primary = true)
        }
    }
}

// =============================================================================
// Sheet-Style Bottom Selection Dialog
// =============================================================================

@Composable
internal fun V19SheetDialog(
    title: String,
    t: Th,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                tonalElevation = 0.dp,
                shadowElevation = 18.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.floatingPanelBrush())
                    .border(1.dp, t.floatingPanelBorder(), RoundedCornerShape(24.dp))
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(38.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(t.ob.copy(alpha = 0.18f))
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = title,
                            style = DW.TitleMedium.copy(color = t.ob, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        )
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(t.subtleSurface())
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✕", style = DW.LabelSmall.copy(color = t.osv))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
