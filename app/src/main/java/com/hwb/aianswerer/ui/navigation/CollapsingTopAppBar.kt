package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.displayFont
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.progressiveBlur
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.backdrop.isRuntimeShaderSupported
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal val TopBarCollapsedHeight = 52.dp
internal val TopBarBandOverhang = 16.dp
internal val TopBarBackdropExtra = 12.dp
private val TopBarTitlePadding = 24.dp
private val ExpandedTitleLift = 28.dp
private val MinCollapseDistance = 36.dp
private val TrailingActionEndPadding = 16.dp
private val TrailingActionTitleGap = 8.dp
private val TopBarTitleBlurRadius = 8.dp
private val TitleCenterLine = HorizontalAlignmentLine(::minOf)

/** 预热帧的透明度：足够触发一次完整绘制（含 AGSL 模糊），肉眼不可见。 */
private const val TopBarBandPrewarmAlpha = 0.01f

/** 等整页横移（220ms）与最慢的设置页区块入场（100ms 延迟 + 366ms）结束后再预热。 */
private const val TopBarPrewarmDelayMillis = 700L

/** The page content is captured behind this backdrop, never the top bar itself. */
internal val LocalTopBarBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

internal fun Modifier.layerBackdropIfNotNull(backdrop: LayerBackdrop?): Modifier =
    if (backdrop != null) layerBackdrop(backdrop) else this

/**
 * The title follows the content's actual scroll position. The scroll container receives the
 * entire drag and owns fling, overscroll and restoration.
 */
@Stable
internal class CollapsingTopBarState(
    private val scrollOffset: () -> Int,
    initialTopInsetPx: Int = 0,
    initialCollapsedHeightPx: Int = 0,
    initialFallbackLargeTitleHeightPx: Int = 0,
    initialExpandedTitleLiftPx: Int = 0,
    initialMinCollapseDistancePx: Int = 0,
) {
    var topInsetPx: Int by mutableIntStateOf(initialTopInsetPx)
    var collapsedHeightPx: Int by mutableIntStateOf(initialCollapsedHeightPx)
    var fallbackLargeTitleHeightPx: Int by mutableIntStateOf(initialFallbackLargeTitleHeightPx)
    var largeTitleHeightPx: Int by mutableIntStateOf(0)
    var expandedTitleLiftPx: Int by mutableIntStateOf(initialExpandedTitleLiftPx)
        private set
    var minCollapseDistancePx: Int by mutableIntStateOf(initialMinCollapseDistancePx)
        private set

    val resolvedLargeTitleHeightPx: Int
        get() = if (largeTitleHeightPx > 0) largeTitleHeightPx else fallbackLargeTitleHeightPx

    val visibleExpansionPx: Int
        get() = (resolvedLargeTitleHeightPx - expandedTitleLiftPx).coerceAtLeast(0)

    /**
     * Effective scroll distance to reach full collapse. Floored by [minCollapseDistancePx] so
     * subtitle-less pages and small font scales still collapse smoothly at 1:1 scroll speed.
     */
    val collapseDistancePx: Int
        get() = maxOf(visibleExpansionPx, minCollapseDistancePx)

    val collapsedFraction: Float by derivedStateOf {
        val distance = collapseDistancePx
        if (distance > 0) scrollOffset().coerceIn(0, distance).toFloat() / distance else 0f
    }

    /** 1:1 vertical translation following actual scroll position across [collapseDistancePx]. */
    val heightOffset: Float
        get() = -collapseDistancePx * collapsedFraction

    /** Exact remaining header expansion above the scrolled content for [TopBarTouchGuard]. */
    val remainingExpansionPx: Int
        get() = (visibleExpansionPx - scrollOffset().coerceAtLeast(0)).coerceAtLeast(0)

    val expandedHeightPx: Int
        get() = topInsetPx + collapsedHeightPx + visibleExpansionPx

    fun updateInsets(
        topInset: Int,
        collapsedHeight: Int,
        fallbackLargeTitleHeight: Int,
        expandedTitleLift: Int,
        minCollapseDistance: Int
    ) {
        topInsetPx = topInset
        collapsedHeightPx = collapsedHeight
        fallbackLargeTitleHeightPx = fallbackLargeTitleHeight
        expandedTitleLiftPx = expandedTitleLift
        minCollapseDistancePx = minCollapseDistance
    }

    fun updateLargeTitleHeight(height: Int) {
        if (height > 0) largeTitleHeightPx = height
    }
}

@Composable
internal fun rememberCollapsingTopBarState(
    scrollState: ScrollState,
    estimatedLargeTitleHeight: Dp = 48.dp
): CollapsingTopBarState = rememberCollapsingTopBarState(
    scrollOffset = remember(scrollState) { { scrollState.value } },
    estimatedLargeTitleHeight = estimatedLargeTitleHeight
)

@Composable
internal fun rememberCollapsingTopBarState(
    listState: LazyListState,
    estimatedLargeTitleHeight: Dp = 48.dp
): CollapsingTopBarState = rememberCollapsingTopBarState(
    scrollOffset = remember(listState) {
        { if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else Int.MAX_VALUE }
    },
    estimatedLargeTitleHeight = estimatedLargeTitleHeight
)

@Composable
private fun rememberCollapsingTopBarState(
    scrollOffset: () -> Int,
    estimatedLargeTitleHeight: Dp
): CollapsingTopBarState {
    val density = LocalDensity.current
    val topInsetPx = with(density) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding().roundToPx()
    }
    val collapsedPx = with(density) { TopBarCollapsedHeight.roundToPx() }
    val fallbackPx = with(density) { estimatedLargeTitleHeight.roundToPx() }
    val titleLiftPx = with(density) { ExpandedTitleLift.roundToPx() }
    val minCollapsePx = with(density) { MinCollapseDistance.roundToPx() }
    val state = remember(scrollOffset) {
        CollapsingTopBarState(
            scrollOffset = scrollOffset,
            initialTopInsetPx = topInsetPx,
            initialCollapsedHeightPx = collapsedPx,
            initialFallbackLargeTitleHeightPx = fallbackPx,
            initialExpandedTitleLiftPx = titleLiftPx,
            initialMinCollapseDistancePx = minCollapsePx
        )
    }
    SideEffect { state.updateInsets(topInsetPx, collapsedPx, fallbackPx, titleLiftPx, minCollapsePx) }
    return state
}

@Composable
internal fun CollapsingTopAppBar(
    t: Th,
    title: String,
    state: CollapsingTopBarState,
    modifier: Modifier = Modifier,
    largeTitle: String = title,
    subtitle: String? = null,
    backdrop: LayerBackdrop? = null,
    compactTitleContent: (@Composable () -> Unit)? = null,
    largeTitleContent: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    titleBlurRadius: Dp = TopBarTitleBlurRadius
) {
    val pageActive = LocalTabPageActive.current
    val smallTitleVisible by remember(state) {
        derivedStateOf { state.largeTitleFade >= 1f }
    }
    val density = LocalDensity.current
    val hiddenOffset = with(density) { 8.dp.toPx() }
    val initiallySmall = remember { state.largeTitleFade >= 1f }
    val smallTitleAlpha = remember { Animatable(if (initiallySmall) 1f else 0f) }
    val smallTitleTranslationY = remember { Animatable(if (initiallySmall) 0f else hiddenOffset) }

    LaunchedEffect(smallTitleVisible) {
        if (smallTitleVisible) {
            val spec = spring<Float>(dampingRatio = 1f, stiffness = 450f)
            launch { smallTitleAlpha.animateTo(1f, spec) }
            launch { smallTitleTranslationY.animateTo(0f, spec) }
        } else {
            // response ~= 0.15s, matching Miuix's hide folmeSpring (damping = 1).
            val spec = spring<Float>(dampingRatio = 1f, stiffness = 1750f)
            launch { smallTitleAlpha.animateTo(0f, spec) }
            launch { smallTitleTranslationY.animateTo(hiddenOffset, spec) }
        }
    }

    Box(
        modifier
            .fillMaxWidth()
    ) {
        // 顶部模糊带常驻组合：展开态由外层 alpha 隐藏。此前用 if (bandActive) 按需插入，
        // 首次上滑那一帧才首次编译 AGSL 着色器并分配离屏层，滚动启动会“顿一下”。
        TopBarBand(t, state, backdrop, active = pageActive)
        TopBarTouchGuard(state)
        // SubcomposeLayout lets only the large-title row reserve trailingAction's width while the
        // subtitle below uses the full bar width; scroll frames only read graphicsLayer properties
        // and never re-subcompose or re-measure.
        SubcomposeLayout(modifier = Modifier.fillMaxWidth()) { constraints ->
            val width = constraints.maxWidth
            val actionEnd = TrailingActionEndPadding.roundToPx()
            val gap = TrailingActionTitleGap.roundToPx()
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val trailing = subcompose("trailing") {
                if (trailingAction != null) {
                    Box { trailingAction() }
                }
            }.firstOrNull()
                ?.measure(loose.copy(maxWidth = width / 3))
                ?.takeIf { it.width > 0 }
            val endReserved = if (trailing != null) actionEnd + trailing.width + gap else 0
            val largeTitleEndPadding = maxOf(TopBarTitlePadding, endReserved.toDp())

            // Reserve space alongside the compact title and its subtitle, keeping them centered.
            val compact = subcompose("compact") {
                Box(
                    Modifier.graphicsLayer {
                        alpha = smallTitleAlpha.value
                        translationY = smallTitleTranslationY.value
                    }
                ) {
                    if (compactTitleContent != null) {
                        TitleAlignmentAnchor { compactTitleContent() }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            TitleAlignmentAnchor {
                                Text(
                                    text = title,
                                    style = DW.TitleLarge.copy(
                                        color = t.ob,
                                        fontSize = 19.sp,
                                        lineHeight = 25.sp,
                                        fontWeight = if (t.isMiuix || t.ch.serif) FontWeight.Medium else FontWeight.SemiBold,
                                        fontFamily = t.displayFont
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!subtitle.isNullOrEmpty()) {
                                Text(
                                    text = subtitle,
                                    style = DW.BodySmall.copy(
                                        color = t.osv,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }.single().measure(loose.copy(maxWidth = (width - endReserved * 2).coerceAtLeast(0)))

            val large = subcompose("large") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp)
                        .onSizeChanged { state.updateLargeTitleHeight(it.height) }
                        .graphicsLayer {
                            val fade = state.largeTitleFade
                            alpha = 1f - fade
                            // Move the title on its own layer instead of re-measuring/re-placing
                            // the top bar on every scroll frame.
                            translationY = state.heightOffset
                            val radius = if (fade < 1f && titleBlurRadius > 0.dp && isRenderEffectSupported()) {
                                titleBlurRadius.toPx() * fade
                            } else {
                                0f
                            }
                            renderEffect = if (radius > 0.1f) {
                                BlurEffect(radius, radius, TileMode.Decal)
                            } else {
                                null
                            }
                        }
                ) {
                    if (largeTitleContent != null) {
                        Box(Modifier.padding(start = TopBarTitlePadding, end = largeTitleEndPadding)) {
                            TitleAlignmentAnchor { largeTitleContent() }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Box(Modifier.padding(start = TopBarTitlePadding, end = largeTitleEndPadding)) {
                                TitleAlignmentAnchor {
                                    Text(
                                        text = largeTitle,
                                        style = DW.TitleLarge.copy(
                                            color = t.ob,
                                            fontSize = if (t.isMiuix) 34.sp else 32.sp,
                                            lineHeight = if (t.isMiuix) 42.sp else 40.sp,
                                            fontWeight = if (t.isMiuix || t.ch.serif) FontWeight.Medium else FontWeight.SemiBold,
                                            letterSpacing = if (t.isMiuix || t.ch.serif) (-0.4).sp else (-0.5).sp,
                                            fontFamily = t.displayFont
                                        )
                                    )
                                }
                            }
                            if (!subtitle.isNullOrEmpty()) {
                                Text(
                                    text = subtitle,
                                    style = DW.BodySmall.copy(color = t.osv),
                                    modifier = Modifier.padding(
                                        start = TopBarTitlePadding,
                                        end = TopBarTitlePadding,
                                        top = 2.dp
                                    )
                                )
                            }
                        }
                    }
                }
            }.single().measure(loose.copy(maxWidth = width, maxHeight = Constraints.Infinity))

            val top = state.topInsetPx
            val collapsed = state.collapsedHeightPx
            val lift = state.expandedTitleLiftPx.coerceAtMost(collapsed)
            val compactY = top + (collapsed - compact.height) / 2
            val largeY = top + collapsed - lift
            val compactCenter = compactY +
                compact[TitleCenterLine].takeUnless { it == AlignmentLine.Unspecified }.let { it ?: compact.height / 2 }
            val largeCenter = largeY +
                large[TitleCenterLine].takeUnless { it == AlignmentLine.Unspecified }.let { it ?: large.height / 2 }

            // Title and action motion stay in their layers so scrolling does not remeasure text.
            layout(width, top + collapsed + (large.height - lift).coerceAtLeast(0)) {
                compact.placeRelative(
                    x = (width - compact.width) / 2,
                    y = compactY
                )
                large.placeRelative(x = 0, y = largeY)
                if (trailing != null) {
                    trailing.placeRelativeWithLayer(
                        x = width - actionEnd - trailing.width,
                        y = largeCenter - trailing.height / 2
                    ) {
                        // Track the large title 1:1 until reaching compactCenter, then stay parked
                        // cleanly without backtracking or jittering against the small-title spring.
                        val travel = (compactCenter - largeCenter).toFloat()
                        val collapseDistance = state.collapseDistancePx.toFloat()
                        translationY = if (travel < 0f && -travel <= collapseDistance) {
                            state.heightOffset.coerceIn(travel, 0f)
                        } else {
                            travel * state.collapsedFraction
                        }
                    }
                }
            }
        }
    }
}

private val CollapsingTopBarState.largeTitleFade: Float
    get() = (collapsedFraction * 2f).coerceIn(0f, 1f)

/** Align trailing content with the title row, excluding any subtitle from the anchor. */
@Composable
private fun TitleAlignmentAnchor(content: @Composable () -> Unit) {
    Layout(content = { Box { content() } }) { measurables, constraints ->
        val title = measurables.single().measure(constraints)
        layout(title.width, title.height, mapOf(TitleCenterLine to title.height / 2)) {
            title.placeRelative(0, 0)
        }
    }
}

/**
 * Keeps the tap-blocking area as tall as the visually collapsed bar without making the title
 * Layout measure again every frame. It has no children and no draw output.
 */
@Composable
private fun TopBarTouchGuard(state: CollapsingTopBarState) {
    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { } },
        content = {}
    ) { _, constraints ->
        val height = state.topInsetPx + state.collapsedHeightPx + state.remainingExpansionPx
        layout(constraints.maxWidth, height.coerceAtLeast(0)) { }
    }
}

@Composable
private fun TopBarBand(
    t: Th,
    state: CollapsingTopBarState,
    backdrop: LayerBackdrop?,
    active: Boolean
) {
    val density = LocalDensity.current
    val bandHeight = with(density) {
        (state.topInsetPx + state.collapsedHeightPx).toDp() + TopBarBandOverhang
    }
    val scrimBase = if (t.isLiquidGlass) t.ht else t.bg1
    val scrimBrush = remember(scrimBase, t.isLiquidGlass) {
        if (t.isLiquidGlass) {
            Brush.verticalGradient(
                0f to scrimBase.copy(alpha = 0.72f),
                0.30f to scrimBase.copy(alpha = 0.56f),
                0.60f to scrimBase.copy(alpha = 0.30f),
                0.85f to scrimBase.copy(alpha = 0.10f),
                1f to Color.Transparent
            )
        } else {
            Brush.verticalGradient(
                0f to scrimBase.copy(alpha = 0.64f),
                0.28f to scrimBase.copy(alpha = 0.50f),
                0.55f to scrimBase.copy(alpha = 0.30f),
                0.80f to scrimBase.copy(alpha = 0.12f),
                1f to Color.Transparent
            )
        }
    }
    val blurBackdrop = backdrop?.takeIf { isRuntimeShaderSupported() }

    // 首帧预热：等页面入场动画结束后，在空闲帧把模糊带以 1% 透明度完整绘制至少一帧，提前完成
    // RuntimeShader 编译与离屏纹理分配。这样第一次上滑时只需跟随滚动改 alpha，不会再在滚动
    // 首帧发生一次性初始化而卡顿。
    //
    // 只在当前页 active 且确实存在着色器后端时启动：页面常驻，切走后 effect 必须取消，不能在
    // 屏外页触发编译；API 29–32（blurBackdrop == null）和用户已经折叠过（着色器已实际使用）
    // 都无需预热。已预热或已折叠都记状态跳过，下次停留时不会重复。
    var prewarmBand by remember { mutableStateOf(false) }
    var prewarmDone by remember { mutableStateOf(false) }
    var hasCollapsed by remember { mutableStateOf(false) }
    val bandVisible by remember(state) {
        derivedStateOf { state.collapsedFraction > 0f || prewarmBand }
    }
    DisposableEffect(backdrop, blurBackdrop, state) {
        // The capture and the band observe the same state in the draw phase. Record the strip
        // when the blur first becomes visible or prewarms, including during a page transition.
        backdrop?.captureWhen = { blurBackdrop != null && bandVisible }
        onDispose { backdrop?.captureWhen = null }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.collapsedFraction > 0f }.collect { collapsed ->
            if (collapsed) hasCollapsed = true
        }
    }
    LaunchedEffect(active, blurBackdrop, prewarmDone, hasCollapsed) {
        if (!active || blurBackdrop == null || prewarmDone || hasCollapsed) return@LaunchedEffect
        delay(TopBarPrewarmDelayMillis)
        if (state.collapsedFraction > 0f) {
            prewarmDone = true
            return@LaunchedEffect
        }
        // 先对齐到一个帧边界，再开启预热，避免在帧中途写入导致错过本帧的快照应用。
        withFrameNanos { }
        prewarmBand = true
        try {
            // prewarmBand 的快照写入可能下一帧才参与组合 / 绘制；至少等两帧，确保完整经历一次
            // Traversal + Draw 周期后再归零，避免第二个 withFrameNanos 在绘制前把预热帧合并跳过。
            withFrameNanos { }
            withFrameNanos { }
        } finally {
            // 700ms 内切走时 effect 被取消，也要把预热透明度恢复，防止后台页残留 1% alpha。
            prewarmBand = false
        }
        prewarmDone = true
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(bandHeight)
            .graphicsLayer {
                // 展开态 collapsedFraction = 0，alpha = 0 时系统会跳过该离屏层，不产生模糊开销；
                // 预热帧临时抬到 TopBarBandPrewarmAlpha 以触发一次真实绘制。
                alpha = maxOf(state.collapsedFraction, if (prewarmBand) TopBarBandPrewarmAlpha else 0f)
            }
            .drawWithContent {
                // 即使 alpha = 0 时外层离屏层仍被遍历，也在这里短路内层 drawBackdrop，
                // 避免展开态页面滚动 / 重绘时反复在 UI 线程重录 AGSL 显示列表。节点保持常驻，
                // 预热后着色器与离屏层继续复用；prewarmBand 帧和折叠态正常放行。
                if (bandVisible) {
                    drawContent()
                }
            }
            .then(
                if (blurBackdrop != null) {
                    Modifier.drawBackdrop(
                        backdrop = blurBackdrop,
                        shape = { RectangleShape },
                        effects = {
                            progressiveBlur(radius = 32.dp.toPx(), curve = 0.6f)
                        },
                        highlight = null,
                        shadow = null
                    )
                } else {
                    Modifier
                }
            )
            .drawWithContent {
                drawContent()
                // Alpha is applied by the outer graphicsLayer. Keeping this draw block free of
                // snapshot reads lets the blurred band stay cached while the bar is dragged.
                drawRect(brush = scrimBrush)
            }
    )
}

