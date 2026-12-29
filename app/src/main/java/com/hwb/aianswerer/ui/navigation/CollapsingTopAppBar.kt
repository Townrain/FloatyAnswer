package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastRoundToInt
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.progressiveBlur
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.backdrop.isRuntimeShaderSupported
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.abs

internal val TopBarCollapsedHeight = 52.dp
internal val TopBarBandOverhang = 16.dp
internal val TopBarBackdropExtra = 12.dp
private val TopBarTitlePadding = 24.dp
private val TopBarTitleBlurRadius = 8.dp

/** 预热帧的透明度：足够触发一次完整绘制（含 AGSL 模糊），肉眼不可见。 */
private const val TopBarBandPrewarmAlpha = 0.01f

/** 等整页横移（220ms）与最慢的设置页区块入场（100ms 延迟 + 366ms）结束后再预热。 */
private const val TopBarPrewarmDelayMillis = 700L

/** The page content is captured behind this backdrop, never the top bar itself. */
internal val LocalTopBarBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

internal fun Modifier.layerBackdropIfNotNull(backdrop: LayerBackdrop?): Modifier =
    if (backdrop != null) layerBackdrop(backdrop) else this

internal fun Modifier.collapsingTopBarNestedScroll(state: CollapsingTopBarState): Modifier =
    nestedScroll(state.nestedScrollConnection)

/**
 * Scroll-driven collapse state, backported from Miuix's ExitUntilCollapsedScrollBehavior.
 * It reacts to nested scroll: dragging up collapses the large title first, dragging down expands
 * it again, and a fling snaps to either fully expanded or fully collapsed.
 */
@Stable
internal class CollapsingTopBarState(
    internal val decayAnimationSpec: DecayAnimationSpec<Float>,
    internal val snapAnimationSpec: AnimationSpec<Float>,
    initialHeightOffsetLimit: Float = -Float.MAX_VALUE,
    initialHeightOffset: Float = 0f,
    initialContentOffset: Float = 0f,
    initialTopInsetPx: Int = 0,
    initialCollapsedHeightPx: Int = 0,
    initialFallbackLargeTitleHeightPx: Int = 0,
) {
    var heightOffsetLimit: Float by mutableFloatStateOf(initialHeightOffsetLimit)
    private var _heightOffset: Float by mutableFloatStateOf(initialHeightOffset)
    var contentOffset: Float by mutableFloatStateOf(initialContentOffset)

    var topInsetPx: Int by mutableIntStateOf(initialTopInsetPx)
    var collapsedHeightPx: Int by mutableIntStateOf(initialCollapsedHeightPx)
    var fallbackLargeTitleHeightPx: Int by mutableIntStateOf(initialFallbackLargeTitleHeightPx)
    var largeTitleHeightPx: Int by mutableIntStateOf(0)

    var heightOffset: Float
        get() = _heightOffset
        set(value) {
            _heightOffset = value.coerceIn(heightOffsetLimit, 0f)
        }

    val collapsedFraction: Float
        get() = if (heightOffsetLimit != 0f) heightOffset / heightOffsetLimit else 0f

    val resolvedLargeTitleHeightPx: Int
        get() = if (largeTitleHeightPx > 0) largeTitleHeightPx else fallbackLargeTitleHeightPx

    val expandedHeightPx: Int
        get() = topInsetPx + collapsedHeightPx + resolvedLargeTitleHeightPx

    fun updateInsets(topInset: Int, collapsedHeight: Int, fallbackLargeTitleHeight: Int) {
        topInsetPx = topInset
        collapsedHeightPx = collapsedHeight
        fallbackLargeTitleHeightPx = fallbackLargeTitleHeight
    }

    fun updateLargeTitleHeight(height: Int) {
        if (height <= 0) return
        largeTitleHeightPx = height
        val limit = -height.toFloat()
        if (heightOffsetLimit != limit) {
            heightOffsetLimit = limit
            heightOffset = heightOffset.coerceIn(limit, 0f)
        }
    }

    /**
     * Programmatic scrolls (ScrollState.animateScrollTo/scrollTo) and accessibility scroll
     * actions bypass Modifier.nestedScroll, so they do not update [heightOffset]. In the
     * collapse-before-scroll model a non-zero scroll offset means the large title must be fully
     * collapsed; keep the bar in sync whenever the page content actually moves.
     */
    fun syncWithScrollPosition(scrollValue: Int) {
        if (scrollValue > 0) {
            heightOffset = heightOffsetLimit
        }
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: NestedScrollSource): androidx.compose.ui.geometry.Offset {
            // Scrolling up collapses the bar before the list starts moving.
            if (available.y >= 0f) return androidx.compose.ui.geometry.Offset.Zero
            val previous = heightOffset
            heightOffset += available.y
            // Return only the delta the bar actually absorbed. Miuix returns the full available
            // delta here; doing that when the bar reaches its limit drops the remainder and reads
            // as a small hitch. Returning the real delta lets the list pick up the remainder in
            // the same frame.
            val consumed = heightOffset - previous
            return if (consumed != 0f) androidx.compose.ui.geometry.Offset(0f, consumed) else androidx.compose.ui.geometry.Offset.Zero
        }

        override fun onPostScroll(
            consumed: androidx.compose.ui.geometry.Offset,
            available: androidx.compose.ui.geometry.Offset,
            source: NestedScrollSource
        ): androidx.compose.ui.geometry.Offset {
            contentOffset += consumed.y
            if (available.y < 0f || consumed.y < 0f) {
                val previous = heightOffset
                heightOffset += consumed.y
                return androidx.compose.ui.geometry.Offset(0f, heightOffset - previous)
            }
            if (available.y > 0f) {
                val previous = heightOffset
                heightOffset += available.y
                return androidx.compose.ui.geometry.Offset(0f, heightOffset - previous)
            }
            return androidx.compose.ui.geometry.Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (available.y > 0f) contentOffset = 0f
            val superConsumed = super.onPostFling(consumed, available)
            return superConsumed + settleCollapsingTopBar(this@CollapsingTopBarState, available.y)
        }
    }
}

@Composable
internal fun rememberCollapsingTopBarState(
    scrollState: ScrollState,
    estimatedLargeTitleHeight: Dp = 48.dp
): CollapsingTopBarState {
    val density = LocalDensity.current
    val topInsetPx = with(density) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding().roundToPx()
    }
    val collapsedPx = with(density) { TopBarCollapsedHeight.roundToPx() }
    val fallbackPx = with(density) { estimatedLargeTitleHeight.roundToPx() }
    val decay = rememberSplineBasedDecay<Float>()
    val snap = remember { spring<Float>(stiffness = 2500f) }
    val saver = remember(decay, snap, topInsetPx, collapsedPx, fallbackPx) {
        listSaver<CollapsingTopBarState, Float>(
            save = { listOf(it.heightOffsetLimit, it.heightOffset, it.contentOffset) },
            restore = {
                CollapsingTopBarState(
                    decayAnimationSpec = decay,
                    snapAnimationSpec = snap,
                    initialHeightOffsetLimit = it[0],
                    initialHeightOffset = it[1],
                    initialContentOffset = it[2],
                    initialTopInsetPx = topInsetPx,
                    initialCollapsedHeightPx = collapsedPx,
                    initialFallbackLargeTitleHeightPx = fallbackPx
                )
            }
        )
    }
    val state = rememberSaveable(saver = saver) {
        CollapsingTopBarState(
            decayAnimationSpec = decay,
            snapAnimationSpec = snap,
            initialTopInsetPx = topInsetPx,
            initialCollapsedHeightPx = collapsedPx,
            initialFallbackLargeTitleHeightPx = fallbackPx
        )
    }
    SideEffect { state.updateInsets(topInsetPx, collapsedPx, fallbackPx) }
    LaunchedEffect(state, scrollState) {
        snapshotFlow { scrollState.value }
            .collect { scrollValue -> state.syncWithScrollPosition(scrollValue) }
    }
    return state
}

private suspend fun settleCollapsingTopBar(state: CollapsingTopBarState, velocity: Float): Velocity {
    if (state.collapsedFraction < 0.01f || state.collapsedFraction == 1f) return Velocity.Zero
    var remainingVelocity = velocity
    if (abs(velocity) > 1f) {
        var lastValue = 0f
        AnimationState(initialValue = 0f, initialVelocity = velocity)
            .animateDecay(state.decayAnimationSpec) {
                val delta = value - lastValue
                val previous = state.heightOffset
                state.heightOffset = previous + delta
                lastValue = value
                remainingVelocity = this.velocity
                if (abs(delta - abs(previous - state.heightOffset)) > 0.5f) cancelAnimation()
            }
    }
    if (state.heightOffset < 0f && state.heightOffset > state.heightOffsetLimit) {
        AnimationState(initialValue = state.heightOffset).animateTo(
            targetValue = if (state.collapsedFraction < 0.5f) 0f else state.heightOffsetLimit,
            animationSpec = state.snapAnimationSpec
        ) {
            state.heightOffset = value
        }
    }
    return Velocity(0f, velocity - remainingVelocity)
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
        derivedStateOf { state.collapsedFraction * 3f >= 1f }
    }
    val density = LocalDensity.current
    val hiddenOffset = with(density) { 8.dp.toPx() }
    val initiallySmall = remember { state.collapsedFraction * 3f >= 1f }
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
        Layout(
            content = {
                Box(
                    Modifier
                        .layoutId("compact")
                        .graphicsLayer {
                            alpha = smallTitleAlpha.value
                            translationY = smallTitleTranslationY.value
                        }
                ) {
                    if (compactTitleContent != null) {
                        compactTitleContent()
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = title,
                                style = DW.TitleLarge.copy(
                                    color = t.ob,
                                    fontSize = 19.sp,
                                    lineHeight = 25.sp,
                                    fontWeight = if (t.isMiuix) FontWeight.Medium else FontWeight.SemiBold
                                ),
                                maxLines = 1
                            )
                            if (!subtitle.isNullOrEmpty()) {
                                Text(
                                    text = subtitle,
                                    style = DW.BodySmall.copy(
                                        color = t.osv,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                Box(
                    Modifier
                        .layoutId("large")
                        .fillMaxWidth()
                        .padding(start = TopBarTitlePadding, end = TopBarTitlePadding, bottom = 4.dp)
                        .onSizeChanged { state.updateLargeTitleHeight(it.height) }
                        .graphicsLayer {
                            val fraction = state.collapsedFraction.coerceIn(0f, 1f)
                            val fade = (fraction * 3f).coerceIn(0f, 1f)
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
                        largeTitleContent()
                    } else {
                        Column {
                            Text(
                                text = largeTitle,
                                style = DW.TitleLarge.copy(
                                    color = t.ob,
                                    fontSize = if (t.isMiuix) 34.sp else 32.sp,
                                    lineHeight = if (t.isMiuix) 42.sp else 40.sp,
                                    fontWeight = if (t.isMiuix) FontWeight.Normal else FontWeight.SemiBold,
                                    letterSpacing = if (t.isMiuix) (-0.4).sp else (-0.5).sp
                                )
                            )
                            if (!subtitle.isNullOrEmpty()) {
                                Text(
                                    text = subtitle,
                                    style = DW.BodySmall.copy(color = t.osv),
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { measurables, constraints ->
            val compact = measurables.first { it.layoutId == "compact" }
                .measure(constraints.copy(minWidth = 0, minHeight = 0))
            val large = measurables.first { it.layoutId == "large" }
                .measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
            val expansion = large.height
            val width = constraints.maxWidth
            // Fixed expanded height: scroll-driven collapse happens only in graphicsLayer below,
            // so this Layout (and its Text children) is not re-measured on every scroll frame.
            layout(width, state.topInsetPx + state.collapsedHeightPx + expansion) {
                val top = state.topInsetPx
                val collapsed = state.collapsedHeightPx
                compact.placeRelative(
                    x = (width - compact.width) / 2,
                    y = top + (collapsed - compact.height) / 2
                )
                large.placeRelative(
                    x = 0,
                    y = top + collapsed
                )
            }
        }
        TopBarTouchGuard(state)
        if (trailingAction != null) {
            val topInsetDp = with(density) { state.topInsetPx.toDp() }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = topInsetDp, end = 16.dp)
                    .height(TopBarCollapsedHeight),
                contentAlignment = Alignment.CenterEnd
            ) {
                trailingAction()
            }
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
        val expansion = state.resolvedLargeTitleHeightPx
        val fraction = state.collapsedFraction.coerceIn(0f, 1f)
        val height = state.topInsetPx + state.collapsedHeightPx +
            (expansion * (1f - fraction)).fastRoundToInt()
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
                if (state.collapsedFraction > 0f || prewarmBand) {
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
