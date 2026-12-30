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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.rememberThemeBackdropDrawer
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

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
 *   停靠屏外的页面保持组合与布局缓存，但由自定义 Layout 跳过 place：既避免阴影/外溢绘制渗出，
 *   也让整棵子树（含滚动容器内的控件）退出键盘焦点搜索；横移结束旧页同样落回屏外不再 place。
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
    coveredByDetail: Boolean = false,
    /**
     * 非活动页面使用的静止调色板（通常是目标主题）。主题过渡期间只有当前可见页拿到逐帧渐变的 [t]，
     * 其余常驻页保持这个稳定值，避免整棵页面树每帧重组导致掉帧。
     */
    restingTheme: Th = t,
    content: @Composable (tab: AppTab, bottomInset: Dp, pageTheme: Th) -> Unit
) {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = TabBarHeight + TabBarBottomGap + navBottom + TabBarBottomBuffer
    val saveableStateHolder = rememberSaveableStateHolder()
    val density = LocalDensity.current
    val inspection = LocalInspectionMode.current

    // 仅用于判断“首次组合的当前页”：首屏不做区块入场，避免冷启动时卡片先偏 32dp 再滑入。
    // 用普通数组而不是 State，SideEffect 标记完成时不会额外触发一次重组。
    val renderedOnce = remember { booleanArrayOf(false) }
    SideEffect { renderedOnce[0] = true }

    // 转场状态机：所有 from/to/progress/方向写入都发生在点击回调或 LaunchedEffect 中，
    // 组合阶段只读，不在 Composable 函数体里修改状态。
    val transition = remember { TabTransitionState(selectedTab) }
    val swipeExclusions = remember { TabSwipeExclusions() }
    val mountedTabs = remember { mutableStateListOf(selectedTab) }
    val onSelectTabState = rememberUpdatedState(onSelectTab)
    val contentState = rememberUpdatedState(content)
    val selectTab: (AppTab) -> Unit = remember {
        { target ->
            if (target != transition.currentTab) {
                if (!inspection && target !in mountedTabs) mountedTabs.add(target)
                // 点击回调里先准备好转场，父级 selectedTab 更新后的首帧就处于正确起点。
                transition.prepare(target, immediate = inspection)
            }
            onSelectTabState.value(target)
        }
    }
    // 稳定 lambda：页面不因 AppTabsHost 每次重组拿到新 content 实例而一起重组。
    val stableContent: @Composable (AppTab, Dp, Th) -> Unit = remember {
        { tab, inset, pageTheme -> contentState.value(tab, inset, pageTheme) }
    }

    // 外部 selectedTab 变化（返回键、对话框跳转、状态恢复）也走同一状态机。
    LaunchedEffect(selectedTab, inspection) {
        if (selectedTab != transition.currentTab) {
            if (!inspection && selectedTab !in mountedTabs) mountedTabs.add(selectedTab)
            transition.prepare(selectedTab, immediate = inspection)
        } else if (!inspection && selectedTab !in mountedTabs) {
            mountedTabs.add(selectedTab)
        }
    }
    LaunchedEffect(transition.plan, inspection) {
        val plan = transition.plan ?: return@LaunchedEffect
        if (inspection) {
            transition.finish(plan)
            return@LaunchedEffect
        }
        val settle = plan.swipeSettle
        val duration = settle?.durationMillis ?: TAB_SLIDE_MILLIS
        if (duration > 0) {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(duration, easing = settle ?: TabSlideEasing)
            ) { value, _ -> transition.onProgress(value, plan) }
        }
        transition.finish(plan)
    }

    // Compose neighbors outside the first drag frame when possible. Unplaced pages stay offscreen.
    LaunchedEffect(selectedTab, inspection) {
        if (inspection) return@LaunchedEffect
        delay(240)
        for (index in listOf(selectedTab.ordinal + 1, selectedTab.ordinal - 1)) {
            val neighbor = AppTab.entries.getOrNull(index) ?: continue
            if (neighbor in mountedTabs) continue
            snapshotFlow { transition.isTransitioning }.first { !it }
            if (neighbor !in mountedTabs) mountedTabs.add(neighbor)
            delay(64)
        }
    }

    // 仅当选中标签或已挂载集合变化时重建列表，避免每轮重组都 toList()。
    val selectedTabState = rememberUpdatedState(selectedTab)
    val pages by remember {
        derivedStateOf {
            val current = selectedTabState.value
            if (inspection) {
                listOf(current)
            } else if (current in mountedTabs) {
                mountedTabs.toList()
            } else {
                // 外部切页的首帧先把新页纳入组合，随后 LaunchedEffect 再补登记并启动转场。
                mountedTabs + current
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().isolateTabPageWhenInactive(coveredByDetail)) {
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
        // Each tab gets its own capture layer inside the page list, so two pages overlapping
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
        // 共享静态光学柔光底板绘制器：同一个绘制器既铺在静态底板上，也在
        // topBackdrop.onDraw 里以整屏尺寸补画，保证顶栏渐进模糊与底板像素级对齐、无接缝。
        val stageSize = Size(
            constraints.maxWidth.toFloat().coerceAtLeast(1f),
            constraints.maxHeight.toFloat().coerceAtLeast(1f)
        )
        val drawBackdropBg = rememberThemeBackdropDrawer(t)
        // 用稳定的 State 传给各页，主题渐变期间底板绘制器每帧更换也不会让非活动页跟着重组
        val drawBackdropBgState = rememberUpdatedState(drawBackdropBg)

        val stageWidthPx = constraints.maxWidth.toFloat()
        Box(Modifier.fillMaxSize()) {
            // 静态底板与内容层同属一个 layerBackdrop 节点：底部浮岛采集到的是“底板 + 当前页面”，
            // 而底板位于页面列表之外，不会随旧页面淡出。
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                Box(Modifier.fillMaxSize().drawBehind { drawBackdropBg(stageSize) })
                // 页面层都用 graphicsLayer.translationX 平移，不会令外层 layerBackdrop 失效；
                // 这里在绘制阶段订阅横移进度，让底部浮岛的采集条带随横移逐帧重录。
                // 自定义 Layout：始终 measure 所有常驻页（复用布局缓存），只 place 当前页与
                // 横移中可见的页面；未 place 的页面 isPlaced=false，自动退出焦点搜索并被释放 layer。
                Layout(
                    content = {
                        pages.forEach { tab ->
                            key(tab) {
                                val active = tab == selectedTab && tab == transition.currentTab
                                // 所有当前在屏可见（含横移 / 拖拽露出中）且未被二级详情页遮挡的标签页同步使用渐变主题，
                                // 停靠屏外或被二级页遮挡的页面保持静止 restingTheme，避免不必要的逐帧重组。
                                val pageVisible = !coveredByDetail && transition.isPagePlaced(tab)
                                TabPage(
                                    tab = tab,
                                    t = if (pageVisible) t else restingTheme,
                                    active = active,
                                    pageInteractive = active && !coveredByDetail,
                                    pageVisible = pageVisible,
                                    isTarget = tab == transition.currentTab,
                                    initialEntranceCompleted = inspection ||
                                        (!renderedOnce[0] && tab == selectedTab),
                                    topCaptureBounds = topCaptureBounds,
                                    stageSize = stageSize,
                                    drawBackdropBg = drawBackdropBgState,
                                    transition = transition,
                                    swipeExclusions = swipeExclusions,
                                    widthPx = stageWidthPx,
                                    bottomInset = bottomInset,
                                    saveableStateHolder = saveableStateHolder,
                                    content = stableContent
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { transition.backdropInvalidationKey() }
                        .swipeBetweenTabs(
                            transition = transition,
                            exclusions = swipeExclusions,
                            enabled = !inspection && !coveredByDetail,
                            onReveal = { tab -> if (tab !in mountedTabs) mountedTabs.add(tab) },
                            onCommit = { tab -> onSelectTabState.value(tab) }
                        )
                ) { measurables, constraints ->
                    val placeables = measurables.map { it.measure(constraints) }
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeables.forEachIndexed { index, placeable ->
                            if (transition.isPagePlaced(pages[index])) {
                                placeable.place(0, 0)
                            }
                        }
                    }
                }
            }
            LiquidGlassTabBar(
                t = t,
                selectedTab = selectedTab,
                onSelectTab = selectTab,
                interactive = !coveredByDetail,
                backdrop = backdrop,
                swipeTransition = transition,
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
 * 只有“成为当前页”（[active] 变 true）时才启动区块错峰入场，非活动页隔离焦点与无障碍语义。
 */
@Composable
private fun TabPage(
    tab: AppTab,
    t: Th,
    active: Boolean,
    pageInteractive: Boolean,
    pageVisible: Boolean,
    isTarget: Boolean,
    initialEntranceCompleted: Boolean,
    topCaptureBounds: IntRect?,
    stageSize: Size,
    drawBackdropBg: State<DrawScope.(Size) -> Unit>,
    transition: TabTransitionState,
    swipeExclusions: TabSwipeExclusions,
    widthPx: Float,
    bottomInset: Dp,
    saveableStateHolder: SaveableStateHolder,
    content: @Composable (tab: AppTab, bottomInset: Dp, pageTheme: Th) -> Unit
) {
    val topCaptureLayer = rememberGraphicsLayer().apply {
        compositingStrategy = CompositingStrategy.Offscreen
        clip = true
    }
    val drawBgState = drawBackdropBg
    val stageSizeState = rememberUpdatedState(stageSize)
    val topBackdropOnDraw = remember {
        // 标签模式下页面根节点是透明的：采集层里必须先补画主题背景（纯色或同相位流体光场）
        // 再录页面内容，否则顶部渐进模糊会采到透明像素，折叠后出现灰黑遮罩。
        val onDraw: ContentDrawScope.() -> Unit = {
            drawBgState.value.invoke(this, stageSizeState.value)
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
        val directionState = derivedStateOf { transition.directions[tab.ordinal] }
        TabEntranceState(
            itemCount = tab.entranceItemCount(),
            initialProgress = if (initialEntranceCompleted) 1f else 0f,
            directionState = directionState,
            skipAnimation = { transition.skipSectionEntrance(tab) }
        )
    }
    val firstActivationHandled = remember { booleanArrayOf(initialEntranceCompleted) }
    // 页面常驻：首次挂载为当前页时直接显示完成态；之后每次被选中各触发一次进场。
    // 重入前由下面的非活动 effect 在退场结束后把时钟复位到 0，首帧不再按旧 1f 绘制。
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        if (firstActivationHandled[0]) {
            firstActivationHandled[0] = false
            return@LaunchedEffect
        }
        if (transition.skipSectionEntrance(tab)) {
            entrance.clock.snapTo(1f)
            return@LaunchedEffect
        }
        val current = entrance.clock.value
        // 快速点回且尚未复位时若已完整入场，直接保持完成态，避免无意义地跳回 0。
        if (current >= 1f) return@LaunchedEffect
        val spec = if (current > 0f) {
            // 快速点回且退场复位尚未发生：从当前时钟进度继续，不重新等 100ms。
            tween<Float>(
                durationMillis = ((1f - current) * entrance.totalDurationMillis).toInt().coerceAtLeast(1),
                easing = LinearEasing
            )
        } else {
            // delayMillis 会随系统 MotionDurationScale 一起缩放；系统关闭动画时整段直接完成。
            tween<Float>(
                durationMillis = entrance.totalDurationMillis,
                delayMillis = TabEntranceState.START_DELAY_MILLIS,
                easing = LinearEasing
            )
        }
        entrance.clock.animateTo(targetValue = 1f, animationSpec = spec)
    }
    LaunchedEffect(active) {
        if (active) return@LaunchedEffect
        // 等整页横移结束、页面完全移出视口后再复位，避免退场过程中内容跳 32dp。
        snapshotFlow { transition.isTransitioning }.first { !it }
        entrance.clock.snapTo(0f)
    }
    val isolationModifier = Modifier.isolateTabPageWhenInactive(!active)
    val layoutSign = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    Box(
        Modifier
            .fillMaxSize()
            .then(isolationModifier)
            .zIndex(if (isTarget) 1f else 0f)
            .graphicsLayer { translationX = transition.offsetOf(tab) * widthPx * layoutSign }
    ) {
        CompositionLocalProvider(
            LocalTabPageActive provides pageInteractive,
            LocalTabPageVisible provides pageVisible,
            LocalTabEntrance provides entrance,
            LocalTabSwipeExclusions provides swipeExclusions,
            LocalTopBarBackdrop provides topBackdrop
        ) {
            saveableStateHolder.SaveableStateProvider(tab.name) {
                content(tab, bottomInset, t)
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
        AppTabsHost(t, selected, { selected = it }) { tab, bottomInset, _ ->
            Column(
                Modifier.fillMaxSize().padding(
                    start = 24.dp, end = 24.dp, top = 72.dp, bottom = bottomInset
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(tab.labelRes), style = DW.TitleLarge.copy(color = t.ob))
                Text(
                    "这是页面壳的预览占位内容。\n点击下方四个标签，观察选中态图标的线条勾勒、选中胶囊的液态拉伸，以及整页横移与区块错峰入场。",
                    style = DW.BodySmall.copy(color = t.osv, fontSize = 13.sp, lineHeight = 20.sp)
                )
            }
        }
    }
}
