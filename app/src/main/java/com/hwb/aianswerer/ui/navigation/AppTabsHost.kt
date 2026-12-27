package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

private val TabBarHeight = 64.dp
private val TabBarBottomGap = 12.dp
private val TabBarBottomBuffer = 8.dp

// The glass is only drawn inside the bottom bar, but its spring scale and drag offset can push
// sampling outside the bar bounds. 48dp covers the maximum press/drag scale plus overshoot.
private val BackdropCaptureMargin = 48.dp

/**
 * 四标签页面壳：内容全屏绘制，底部浮岛浮在内容之上。
 * [content] 会收到 tab 与应预留给浮岛的高度，页面底部留白 / 上移 CTA 都使用它，
 * 避免内容被浮岛遮挡。
 *
 * 切换动效：新页面的主要区块按顺序错开 48ms 依次进场（淡入 + 位移），
 * 位移方向随标签顺序交替：前进（如 主页 → 模型）从下方 30dp 向上滑入，
 * 后退（如 关于 → 设置）从上方 30dp 向下滑入。每个标签用 SaveableStateHolder 保存滚动等状态。
 */
@Composable
internal fun AppTabsHost(
    t: Th,
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    content: @Composable (tab: AppTab, bottomInset: Dp) -> Unit
) {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = TabBarHeight + TabBarBottomGap + navBottom + TabBarBottomBuffer
    val saveableStateHolder = rememberSaveableStateHolder()
    val density = LocalDensity.current
    val inspection = LocalInspectionMode.current
    var hasRenderedOnce by remember { mutableStateOf(false) }
    var previousTab by remember { mutableStateOf(selectedTab) }
    val entranceDirection = if (selectedTab.ordinal >= previousTab.ordinal) 1 else -1
    SideEffect {
        previousTab = selectedTab
        hasRenderedOnce = true
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Crop the page capture to the only strip the liquid-glass bar can sample. A full-screen
        // backdrop layer made scrolling invalidate/repaint page content far outside the glass.
        val captureBounds = remember(density, navBottom, constraints.maxWidth, constraints.maxHeight) {
            if (constraints.maxWidth <= 0 || constraints.maxHeight <= 0) {
                null
            } else {
                // The bar sits above the navigation bar, with TabBarBottomGap between the
                // bar's bottom edge and the navigation-bar inset. barBottom is that bottom edge
                // (not the bar top), so captureBounds covers the whole bar plus the margin.
                val barHeightPx = with(density) { TabBarHeight.roundToPx() }
                val barGapPx = with(density) { TabBarBottomGap.roundToPx() }
                val navBottomPx = with(density) { navBottom.roundToPx() }
                val barBottom = constraints.maxHeight - navBottomPx - barGapPx
                val barTop = barBottom - barHeightPx
                val margin = with(density) { BackdropCaptureMargin.roundToPx() }
                val top = (barTop - margin).coerceAtLeast(0)
                val bottom = (barBottom + margin).coerceAtMost(constraints.maxHeight)
                if (bottom > top) IntRect(0, top, constraints.maxWidth, bottom) else null
            }
        }
        // Keep one hardware-cached strip and let all bar layers sample it, instead of
        // re-rasterizing the page content for each RenderEffect pass.
        val captureLayer = rememberGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
            clip = true
        }
        val backdrop = rememberLayerBackdrop(
            graphicsLayer = captureLayer,
            captureBounds = captureBounds
        )
        // The collapsing top band samples only the strip behind the compact bar plus overhang.
        // Pages capture their scroll content into this separate backdrop so the bar never samples
        // its own foreground.
        val topCaptureBounds = remember(
            density, statusTop, constraints.maxWidth, constraints.maxHeight
        ) {
            if (constraints.maxWidth <= 0 || constraints.maxHeight <= 0) {
                null
            } else {
                val height = with(density) {
                    (statusTop + TopBarCollapsedHeight + TopBarBandOverhang + TopBarBackdropExtra)
                        .roundToPx()
                }.coerceAtMost(constraints.maxHeight)
                if (height > 0) IntRect(0, 0, constraints.maxWidth, height) else null
            }
        }
        val topCaptureLayer = rememberGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
            clip = true
        }
        val topBackdrop = rememberLayerBackdrop(
            graphicsLayer = topCaptureLayer,
            captureBounds = topCaptureBounds
        )

        Box(Modifier.fillMaxSize()) {
            AnimatedContent(
                modifier = Modifier.fillMaxSize().layerBackdrop(backdrop),
                targetState = selectedTab,
                transitionSpec = {
                    // 页面根节点轻微交叉淡入；区块自身的错峰进场由 TabEntrance 驱动。
                    fadeIn(animationSpec = tween(durationMillis = 120)) togetherWith
                        fadeOut(animationSpec = tween(durationMillis = 180))
                },
                label = "appTabContent"
            ) { tab ->
                val entrance = remember(tab) {
                    TabEntranceState(
                        direction = entranceDirection,
                        itemCount = tab.entranceItemCount()
                    )
                }
                LaunchedEffect(tab) {
                    if (inspection && !hasRenderedOnce) {
                        // 静态 Compose Preview 直接显示进场完成后的页面，避免截图为空白。
                        entrance.clock.snapTo(1f)
                    } else {
                        entrance.clock.snapTo(0f)
                        entrance.clock.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = entrance.totalDurationMillis,
                                easing = LinearEasing
                            )
                        )
                    }
                }
                CompositionLocalProvider(
                    LocalTabEntrance provides entrance,
                    LocalTopBarBackdrop provides topBackdrop
                ) {
                    saveableStateHolder.SaveableStateProvider(tab.name) {
                        content(tab, bottomInset)
                    }
                }
            }
            LiquidGlassTabBar(
                t = t,
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
                backdrop = backdrop,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 24.dp, end = 24.dp, bottom = 12.dp)
            )
        }
    }
}

// =============================================================================
// Preview — 整页壳 + 可交互切换（Android Studio 的 Interactive Mode 中点标签）
// =============================================================================
@Preview(name = "底部浮岛 — 整页壳（浅色 · 可点选）", widthDp = 390, heightDp = 780, showBackground = true)
@Composable
private fun AppTabsHostPreview() {
    Themed(LH) { t ->
        var selected by remember { mutableStateOf(AppTab.HOME) }
        AppTabsHost(t, selected, { selected = it }) { tab, bottomInset ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
                            start = Offset.Zero,
                            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                        )
                    )
            ) {
                Column(
                    Modifier.fillMaxSize().padding(
                        start = 24.dp, end = 24.dp, top = 72.dp, bottom = bottomInset
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(tab.label, style = DW.TitleLarge.copy(color = t.ob))
                    Text(
                        "这是页面壳的预览占位内容。\n点击下方四个标签，观察选中态图标的线条勾勒、选中胶囊的液态拉伸，以及按方向交替错峰滑入的区块进场。",
                        style = DW.BodySmall.copy(color = t.osv, fontSize = 13.sp, lineHeight = 20.sp)
                    )
                }
            }
        }
    }
}
