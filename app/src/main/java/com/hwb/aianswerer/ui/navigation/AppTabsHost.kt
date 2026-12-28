package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val TabBarHeight = 64.dp
private val TabBarBottomGap = 12.dp
private val TabBarBottomBuffer = 8.dp

// The glass is only drawn inside the bottom bar, but its spring scale and drag offset can push
// sampling outside the bar bounds. 48dp covers the maximum press/drag scale plus overshoot.
private val BackdropCaptureMargin = 48.dp

// 整页同速横移过渡（参考 KSU 管理器的分页切换）：前进（ordinal 增大）时旧页向左退出、
// 新页同步从右侧进场，后退相反；两页全程不透明，不做交叉淡化，位移为整屏宽。
// 区块入场在整页横移减速段启动（延迟见 TabEntranceState.START_DELAY_MILLIS），
// 与横移尾部重叠衔接：页面落位时区块已在动，避免“停一下再逐块冒出来”的空档。
private const val TAB_SLIDE_MILLIS = 220
private val TabSlideEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * 四标签页面壳：内容全屏绘制，底部浮岛浮在内容之上。
 * [content] 会收到 tab 与应预留给浮岛的高度，页面底部留白 / 上移 CTA 都使用它，
 * 避免内容被浮岛遮挡。
 *
 * 背景与切换动效：
 * - 主题渐变底板常驻在页面层之外的静态层，并与内容层一起录入底部浮岛的
 *   backdrop；页面本身不再各自绘制背景，转场期间底板不会被淡出，窗口底色也同步为 t.bg1。
 * - 页面常驻：标签首次被选中后保持组合（存于 mountedTabs），之后切换只改各页外层
 *   graphicsLayer 的 translationX（0 = 当前页，±1 = 横移中的相邻页，±2 = 停靠屏外），
 *   不再销毁旧页 / 重组新页，消除点击瞬间的组合与首次绘制卡顿；跨多页跳转时被越过的页面留在屏外。
 * - 切换分两步：先由新旧两页以整屏宽度同速横移（220ms，不做淡化）：前进时旧页向左退出、
 *   新页自右进场，后退镜像，底部浮岛保持不动；整页横移到 100ms（减速段）时，页面主要区块
 *   按页面从上到下的顺序依次入场（相邻错峰 22ms，仅 32dp 水平位移、不动 alpha、单项 190ms、
 *   线性缓动）。方向跟随底部导航指示条：指示向右滑（前进）时从左往右进，指示向左滑（后退）时
 *   从右往左进。顶栏（CollapsingTopAppBar）不参与该动画。
 * - 每个标签独享一张顶部采集层 / topBackdrop；由于页面根节点在标签模式下透明，
 *   topBackdrop 的 onDraw 会先补画与共享底板同几何的渐变再录页面内容，
 *   顶部采集层始终是不透明的完整画面，progressiveBlur 不会采到透明像素。
 * - 每个标签用 SaveableStateHolder 保存滚动位置与顶栏折叠状态。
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
    SideEffect {
        hasRenderedOnce = true
    }

    // 常驻页面：每个标签首次被选中后保持组合，之后切换只平移已录制的页面层，
    // 不再在点击瞬间销毁旧页、重新组合并首次绘制整个新页（debug 包下这是切换卡顿的主因）。
    val mountedTabs = remember { mutableStateListOf(selectedTab) }
    if (!inspection && selectedTab !in mountedTabs) mountedTabs.add(selectedTab)
    // 横移两端与进度：selectedTab 变化时同步把 from → to、progress 归零，首帧即处于起点；
    // 逐帧推进由 LaunchedEffect 里的 animate 写入 slideProgress（只在绘制阶段被读取，不触发重组）。
    var fromTab by remember { mutableStateOf(selectedTab) }
    var toTab by remember { mutableStateOf(selectedTab) }
    var slideProgress by remember { mutableFloatStateOf(1f) }
    if (selectedTab != toTab) {
        fromTab = toTab
        toTab = selectedTab
        slideProgress = 0f
    }
    LaunchedEffect(toTab) {
        if (fromTab == toTab) return@LaunchedEffect
        if (inspection && !hasRenderedOnce) {
            slideProgress = 1f
        } else {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(TAB_SLIDE_MILLIS, easing = TabSlideEasing)
            ) { value, _ -> slideProgress = value }
        }
    }
    // 入场方向由本次切换的起点/终点决定，并一直保持到下一次切换：
    // 导航指示向右滑（ordinal 变大）→ +1，从左往右进；向左滑 → -1，从右往左进。
    // 不能用 selectedTab 与“上一帧标签”比较：页面常驻后 previousTab 会在同一次组合里被刷新，方向会丢。
    val entranceDirection = if (toTab.ordinal >= fromTab.ordinal) 1 else -1

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Crop the page capture to the only strip the liquid-glass bar can sample. A full-screen
        // backdrop layer made scrolling invalidate/repaint page content far outside the glass.
        val captureBounds = remember(density, navBottom, constraints.maxWidth, constraints.maxHeight) {
            if (constraints.maxWidth <= 0 || constraints.maxHeight <= 0) {
                null
            } else {
                val barBottom = constraints.maxHeight - with(density) {
                    (TabBarHeight + TabBarBottomGap + navBottom).roundToPx()
                }
                val barTop = barBottom - with(density) { TabBarHeight.roundToPx() }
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
        // Each tab gets its own capture layer inside AnimatedContent, so two pages overlapping
        // during a transition never write into the same offscreen texture.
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
        // 共享底板的渐变使用整屏像素尺寸作为终点：同一个 Brush 既铺在静态底板上，
        // 也在 topBackdrop.onDraw（采集层坐标系只有顶部条带高）里补画，两处几何完全一致。
        val tabBaseBrush = remember(
            t.bg1, t.bg2, t.bg3, t.bg4, t.bg5, constraints.maxWidth, constraints.maxHeight
        ) {
            Brush.linearGradient(
                listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
                start = Offset(0f, 0f),
                end = if (constraints.maxWidth > 0 && constraints.maxHeight > 0) {
                    Offset(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                } else {
                    Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                }
            )
        }

        val stageWidthPx = constraints.maxWidth.toFloat()
        Box(Modifier.fillMaxSize()) {
            // 静态底板与内容层同属一个 layerBackdrop 节点：底部浮岛采集到的是“底板 + 当前页面”，
            // 而底板位于 AnimatedContent 之外，不会随旧页面淡出。
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                Box(Modifier.fillMaxSize().background(tabBaseBrush))
                // 页面层都用 graphicsLayer.translationX 平移，不会令外层 layerBackdrop 失效；
                // 这里在绘制阶段读一次 slideProgress，让底部浮岛的采集条带随横移逐帧重录。
                Box(Modifier.fillMaxSize().drawBehind { slideProgress }) {
                    val pages = if (inspection) listOf(selectedTab) else mountedTabs.toList()
                    pages.forEach { tab ->
                        key(tab) {
                            // 位置系数在绘制阶段求值：0 = 当前页，±1 = 横移中的相邻页，±2 = 停靠在屏外。
                            val translationFactor: () -> Float = {
                                val a = fromTab
                                val b = toTab
                                val p = slideProgress
                                if (a == b) {
                                    when {
                                        tab == a -> 0f
                                        tab.ordinal < a.ordinal -> -2f
                                        else -> 2f
                                    }
                                } else {
                                    val d = if (b.ordinal > a.ordinal) 1 else -1
                                    when {
                                        tab == b -> d * (1f - p)
                                        tab == a -> -d * p
                                        tab.ordinal < minOf(a.ordinal, b.ordinal) -> -2f
                                        tab.ordinal > maxOf(a.ordinal, b.ordinal) -> 2f
                                        // 跨多页跳转时被越过的页面停在屏外，不参与本次横移。
                                        else -> 2f * d
                                    }
                                }
                            }
                            TabPage(
                                tab = tab,
                                active = tab == selectedTab,
                                isTarget = tab == toTab,
                                entranceDirection = entranceDirection,
                                inspection = inspection,
                                hasRenderedOnce = hasRenderedOnce,
                                topCaptureBounds = topCaptureBounds,
                                tabBaseBrush = tabBaseBrush,
                                translationFactor = translationFactor,
                                widthPx = stageWidthPx,
                                bottomInset = bottomInset,
                                saveableStateHolder = saveableStateHolder,
                                content = content
                            )
                        }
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

/**
 * 单个常驻标签页：持有按 tab 隔离的顶部采集层 / topBackdrop 与区块进场时钟。
 * 外层 [graphicsLayer] 只改 translationX 做整页横移，页面内容不参与重组、重排或重录；
 * 只有“成为当前页”（[active] 变 true）时才重启区块错峰入场时钟。
 */
@Composable
private fun TabPage(
    tab: AppTab,
    active: Boolean,
    isTarget: Boolean,
    entranceDirection: Int,
    inspection: Boolean,
    hasRenderedOnce: Boolean,
    topCaptureBounds: IntRect?,
    tabBaseBrush: Brush,
    translationFactor: () -> Float,
    widthPx: Float,
    bottomInset: Dp,
    saveableStateHolder: SaveableStateHolder,
    content: @Composable (tab: AppTab, bottomInset: Dp) -> Unit
) {
    val topCaptureLayer = rememberGraphicsLayer().apply {
        compositingStrategy = CompositingStrategy.Offscreen
        clip = true
    }
    val baseBrushState = rememberUpdatedState(tabBaseBrush)
    val topBackdropOnDraw = remember {
        // 标签模式下页面根节点是透明的：采集层里必须先补画主题渐变再录页面内容，
        // 否则顶部渐进模糊会采到透明像素，折叠后出现一块灰黑色遮罩。
        val onDraw: ContentDrawScope.() -> Unit = {
            drawRect(brush = baseBrushState.value)
            drawContent()
        }
        onDraw
    }
    val topBackdrop = rememberLayerBackdrop(
        graphicsLayer = topCaptureLayer,
        onDraw = topBackdropOnDraw,
        captureBounds = topCaptureBounds
    )
    val entrance = remember {
        TabEntranceState(
            direction = entranceDirection,
            itemCount = tab.entranceItemCount()
        )
    }
    val latestDirection by rememberUpdatedState(entranceDirection)
    // 页面常驻：首次挂载即当前页，之后每次被选中各触发一次进场。
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        entrance.direction = latestDirection
        if (inspection && !hasRenderedOnce) {
            // 静态 Compose Preview 直接显示进场完成后的页面，避免截图错位。
            entrance.clock.snapTo(1f)
        } else {
            entrance.clock.snapTo(0f)
            // 整页横移进入减速段时启动从上到下的区块依次入场。
            delay(TabEntranceState.START_DELAY_MILLIS.toLong())
            entrance.clock.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = entrance.totalDurationMillis,
                    easing = LinearEasing
                )
            )
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(if (isTarget) 1f else 0f)
            .graphicsLayer { translationX = translationFactor() * widthPx }
    ) {
        CompositionLocalProvider(
            LocalTabEntrance provides entrance,
            LocalTopBarBackdrop provides topBackdrop
        ) {
            saveableStateHolder.SaveableStateProvider(tab.name) {
                content(tab, bottomInset)
            }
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
            Column(
                Modifier.fillMaxSize().padding(
                    start = 24.dp, end = 24.dp, top = 72.dp, bottom = bottomInset
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(tab.label, style = DW.TitleLarge.copy(color = t.ob))
                Text(
                    "这是页面壳的预览占位内容。\n点击下方四个标签，观察选中态图标的线条勾勒、选中胶囊的液态拉伸，以及整页横移与区块错峰入场。",
                    style = DW.BodySmall.copy(color = t.osv, fontSize = 13.sp, lineHeight = 20.sp)
                )
            }
        }
    }
}
