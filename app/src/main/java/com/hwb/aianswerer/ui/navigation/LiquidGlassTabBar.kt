package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.mix
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private val LocalGlassTabScale = staticCompositionLocalOf<() -> Float> { { 1f } }

/**
 * 底部浮岛导航，使用 AndroidLiquidGlass 的 Backdrop 渲染管线：
 * - 64dp 胶囊浮岛，背景由真实页面内容经 layerBackdrop 采集
 * - vibrancy + blur + lens（AGSL RuntimeShader）
 * - Highlight / Shadow / InnerShadow 随按压进度变化
 * - DampedDragAnimation 负责按下缩放、速度追踪、拖拽吸附
 * - InteractiveHighlight 提供拖拽位置跟随的高光
 * - 选中胶囊使用 combinedBackdrop 二次折射并开启 chromaticAberration 色散
 *
 * 原库实现来自 Kyant0/AndroidLiquidGlass（Apache-2.0），此处为 Compose 1.8 的 Android 回移。
 */
@Composable
internal fun LiquidGlassTabBar(
    t: Th,
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    swipeTransition: TabTransitionState? = null
) {
    val tabs = AppTab.entries
    val tabsCount = tabs.size
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    val isLightTheme = t.isLight
    val accentColor = t.p
    val containerColor = when {
        t.isLiquidGlass -> t.mix(Color.White.copy(alpha = 0.56f), Color(0xFF0E1A2E).copy(alpha = 0.54f))
        isLightTheme -> Color(0xFFFAFAFA).copy(alpha = 0.62f)
        else -> Color(0xFF18181A).copy(alpha = 0.68f)
    }
    val pillIndicatorRestColor = when {
        t.isLiquidGlass -> t.mix(t.p.copy(alpha = 0.13f), Color.White.copy(alpha = 0.14f))
        isLightTheme -> Color.Black.copy(alpha = 0.07f)
        else -> Color.White.copy(alpha = 0.12f)
    }
    val tabsBackdrop = rememberLayerBackdrop()
    val currentInteractionEnabled by rememberUpdatedState(interactive)

    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / tabsCount
        }
        val latestMaxWidth by rememberUpdatedState(constraints.maxWidth)
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density) {
            derivedStateOf {
                val maxWidth = latestMaxWidth.coerceAtLeast(1)
                val fraction = (offsetAnimation.value / maxWidth).fastCoerceIn(-1f, 1f)
                with(density) {
                    4f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        val latestSelectedIndex by rememberUpdatedState(selectedIndex)
        val latestOnSelectTab by rememberUpdatedState(onSelectTab)
        val latestTabWidth by rememberUpdatedState(tabWidth)
        val latestIsLtr by rememberUpdatedState(isLtr)
        val latestSwipeTransition by rememberUpdatedState(swipeTransition)
        var pillTookOverSettle by remember { mutableStateOf<TabSlidePlan?>(null) }
        val dampedDragAnimation = remember(animationScope) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedIndex.toFloat(),
                valueRange = 0f..(tabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 78f / 56f,
                onDragStarted = {
                    val transition = latestSwipeTransition
                    val swipePos = transition?.swipeIndicatorPosition()
                    if (swipePos != null) {
                        pillTookOverSettle = transition.plan
                        snapToValueAsync(swipePos)
                    }
                },
                onDragStopped = {
                    val targetIndex = if (currentInteractionEnabled) {
                        targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    } else {
                        latestSelectedIndex
                    }
                    settleAfterDrag(targetIndex.toFloat())
                    if (currentInteractionEnabled && targetIndex != latestSelectedIndex) {
                        latestOnSelectTab(tabs[targetIndex])
                    }
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onDrag = { _, dragAmount ->
                    if (currentInteractionEnabled && dragAmount.x != 0f && latestTabWidth > 0f) {
                        val direction = if (latestIsLtr) 1f else -1f
                        updateValue(targetValue + dragAmount.x / latestTabWidth * direction)
                        animationScope.launch {
                            offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                        }
                    }
                }
            )
        }
        val interactiveHighlight = remember(animationScope) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (latestIsLtr) (dampedDragAnimation.value + 0.5f) * latestTabWidth + panelOffset
                        else size.width - (dampedDragAnimation.value + 0.5f) * latestTabWidth + panelOffset,
                        size.height / 2f
                    )
                }
            )
        }
        var syncedSwipeTab by remember(dampedDragAnimation) { mutableStateOf<AppTab?>(null) }
        LaunchedEffect(dampedDragAnimation, selectedTab, swipeTransition, interactive) {
            val selectedBySwipe = swipeTransition?.wasSelectedBySwipe(selectedTab) == true
            if (!interactive) {
                pillTookOverSettle = null
                dampedDragAnimation.snapToValue(selectedIndex.toFloat())
                syncedSwipeTab = selectedTab.takeIf { selectedBySwipe }
                offsetAnimation.snapTo(0f)
                interactiveHighlight.snapReset()
                dampedDragAnimation.release()
            } else if (selectedBySwipe) {
                if (!dampedDragAnimation.isDragging) {
                    dampedDragAnimation.snapToValue(selectedIndex.toFloat())
                }
                syncedSwipeTab = selectedTab
            } else {
                syncedSwipeTab = null
                if (!dampedDragAnimation.isDragging) {
                    dampedDragAnimation.animateToValue(selectedIndex.toFloat())
                }
            }
        }

        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { CircleShape },
                    effects = {
                        vibrancy()
                        blur(8f.dp.toPx())
                        lens(24f.dp.toPx(), 24f.dp.toPx())
                    },
                    layerBlock = {
                        val progress = dampedDragAnimation.pressProgress
                        val scale = lerp(1f, 1f + 16f.dp.toPx() / size.width, progress)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = { drawRect(containerColor) }
                )
                .then(interactiveHighlight.modifier)
                .height(64f.dp)
                .fillMaxWidth()
                .padding(4f.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassTabRowContent(t, selectedTab, onSelectTab, interactive = interactive)
        }

        CompositionLocalProvider(
            LocalGlassTabScale provides {
                lerp(1f, 1.2f, dampedDragAnimation.pressProgress)
            }
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { CircleShape },
                        effects = {
                            val progress = dampedDragAnimation.pressProgress
                            vibrancy()
                            blur(8f.dp.toPx())
                            lens(
                                24f.dp.toPx() * progress,
                                24f.dp.toPx() * progress
                            )
                        },
                        highlight = {
                            val progress = dampedDragAnimation.pressProgress
                            Highlight.Default.copy(alpha = progress)
                        },
                        onDrawSurface = { drawRect(containerColor) }
                    )
                    .then(interactiveHighlight.modifier)
                    .height(56f.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 4f.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // The invisible row is only the accent source for the selected capsule. Let
                // pointer input and semantics fall through to the visible row underneath.
                GlassTabRowContent(
                    t,
                    selectedTab,
                    onSelectTab,
                    tintOverride = accentColor,
                    interactive = false
                )
            }
        }

        Box(
            Modifier
                .padding(horizontal = 4f.dp)
                .graphicsLayer {
                    val activePlan = swipeTransition?.plan
                    val pillOwnsPosition = dampedDragAnimation.isDragging ||
                        (activePlan != null && activePlan === pillTookOverSettle)
                    val position = if (pillOwnsPosition) {
                        dampedDragAnimation.value
                    } else {
                        swipeTransition?.run {
                            swipeIndicatorPosition() ?: currentTab.let { tab ->
                                // A very short swipe can finish before the internal position is synced.
                                if (tab != syncedSwipeTab && wasSelectedBySwipe(tab)) {
                                    tab.ordinal.toFloat()
                                } else null
                            }
                        } ?: dampedDragAnimation.value
                    }
                    translationX =
                        if (isLtr) position * tabWidth + panelOffset
                        else size.width - (position + 1f) * tabWidth + panelOffset
                }
                .then(if (interactive) interactiveHighlight.gestureModifier.then(dampedDragAnimation.modifier) else Modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { CircleShape },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        lens(
                            10f.dp.toPx() * progress,
                            14f.dp.toPx() * progress,
                            chromaticAberration = true
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Default.copy(alpha = progress)
                    },
                    shadow = {
                        val progress = dampedDragAnimation.pressProgress
                        Shadow(alpha = progress)
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(
                            radius = 8f.dp * progress,
                            alpha = progress
                        )
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(
                            pillIndicatorRestColor,
                            alpha = 1f - progress
                        )
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    }
                )
                .height(56f.dp)
                .fillMaxWidth(1f / tabsCount)
        )
    }
}

@Composable
private fun RowScope.GlassTabRowContent(
    t: Th,
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    tintOverride: Color? = null,
    interactive: Boolean = true
) {
    AppTab.entries.forEach { tab ->
        val isSelected = tab == selectedTab
        val iconTint = tintOverride ?: if (isSelected) t.p else t.osv
        val labelTint = tintOverride ?: if (isSelected) t.p else t.osv.copy(alpha = 0.90f)
        val interactionSource = remember(tab) { MutableInteractionSource() }
        val scaleProvider = LocalGlassTabScale.current
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(CircleShape)
                .then(
                    if (interactive) {
                        Modifier.selectable(
                            selected = isSelected,
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab) }
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(vertical = 2.dp)
                .graphicsLayer {
                    val scale = scaleProvider()
                    scaleX = scale
                    scaleY = scale
                },
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TabLineIcon(
                glyph = tab.glyph,
                selected = isSelected,
                tint = iconTint,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(tab.labelRes),
                style = DW.LabelSmall.copy(
                    color = labelTint,
                    fontSize = 10.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    letterSpacing = 0.2.sp
                ),
                maxLines = 1
            )
        }
    }
}

// =============================================================================
// Previews — 真实 Backdrop 管线（页面背景先 layerBackdrop 采集）
// =============================================================================
@Composable
private fun TabBarStage(t: Th, selected: AppTab, onSelect: (AppTab) -> Unit) {
    val backdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxWidth().height(140.dp)) {
        Box(
            Modifier
                .matchParentSize()
                .layerBackdrop(backdrop)
                .background(
                    Brush.linearGradient(
                        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
                        start = Offset.Zero,
                        end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                    )
                )
        )
        LiquidGlassTabBar(
            t = t,
            selectedTab = selected,
            onSelectTab = onSelect,
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        )
    }
}

@Preview(name = "浮岛导航 — 主页选中（浅色）", widthDp = 360, heightDp = 140, showBackground = true)
@Composable
private fun TabBarHomeSelectedPreview() {
    Themed(LH) { t -> TabBarStage(t, AppTab.HOME) {} }
}

@Preview(name = "浮岛导航 — 模型选中（深色）", widthDp = 360, heightDp = 140, showBackground = true)
@Composable
private fun TabBarModelsSelectedPreview() {
    Themed(DH) { t -> TabBarStage(t, AppTab.MODELS) {} }
}

@Preview(name = "浮岛导航 — 设置选中（浅色）", widthDp = 360, heightDp = 140, showBackground = true)
@Composable
private fun TabBarSettingsSelectedPreview() {
    Themed(LH) { t -> TabBarStage(t, AppTab.SETTINGS) {} }
}

@Preview(name = "浮岛导航 — 关于选中（深色）", widthDp = 360, heightDp = 140, showBackground = true)
@Composable
private fun TabBarAboutSelectedPreview() {
    Themed(DH) { t -> TabBarStage(t, AppTab.SETTINGS) {} }
}

@Preview(name = "浮岛导航 — 点选交互（浅色）", widthDp = 360, heightDp = 140, showBackground = true)
@Composable
private fun TabBarInteractivePreview() {
    Themed(LH) { t ->
        var selected by remember { mutableStateOf(AppTab.HOME) }
        TabBarStage(t, selected) { selected = it }
    }
}
