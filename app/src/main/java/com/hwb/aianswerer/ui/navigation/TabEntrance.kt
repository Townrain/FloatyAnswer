package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * 页面切换时的区块入场时钟（从上到下依次入场）。
 *
 * 方向（以底部导航选中指示条的滑动方向为准）：
 *   +1 前进（导航指示向右滑，如 主页 → 模型）：区块从左侧 32dp 处向右滑入（从左往右进）
 *   -1 后退（导航指示向左滑，如 关于 → 设置）：区块从右侧 32dp 处向左滑入（从右往左进）
 *
 * 顺序：同一页内按 index 从小到大（页面从上到下）依次启动，相邻错峰 [STAGGER_MILLIS]，
 * 单项 [ITEM_DURATION_MILLIS]，线性缓动。index 0 保留给不参与入场的顶栏，
 * 因此 index 1 的区块在入场时钟启动时立即开始，不再额外空等一个错峰周期。
 *
 * 性能取舍：
 * - 只动 translationX，不动 alpha：alpha < 1 会让每个区块各自走离屏合成，
 *   还会让外层 layerBackdrop 每帧重录底部/顶部条带；位移是渲染节点属性动画，不触发整页重绘；
 * - 方向由 [TabTransitionState] 的 State 提供，在绘制阶段读取，换向不会触发页面重组；
 * - CollapsingTopAppBar 不调用 tabEntrance。
 */
internal class TabEntranceState(
    val itemCount: Int,
    initialProgress: Float,
    private val directionState: State<Int>,
    private val skipAnimation: () -> Boolean = { false }
) {
    val clock = Animatable(initialProgress)

    /** +1 导航指示右滑（从左往右进），-1 导航指示左滑（从右往左进）。 */
    val direction: Int get() = directionState.value

    private val animatedItemCount: Int
        get() = (itemCount - 1).coerceAtLeast(0)

    /** 最后一个参与入场的区块完成所需的时间；不含启动前的整页横移延迟。 */
    val totalDurationMillis: Int
        get() = ITEM_DURATION_MILLIS + (animatedItemCount - 1).coerceAtLeast(0) * STAGGER_MILLIS

    /** 该区块相对区块时钟起点的延迟（毫秒）：index 1 为首个区块，延迟为 0。 */
    fun delayMillisAt(index: Int): Int = (index - 1).coerceAtLeast(0) * STAGGER_MILLIS

    fun easedProgressAt(index: Int): Float {
        if (skipAnimation()) return 1f
        val elapsed = clock.value * totalDurationMillis
        val local = ((elapsed - delayMillisAt(index)) / ITEM_DURATION_MILLIS).coerceIn(0f, 1f)
        return LinearEasing.transform(local)
    }

    companion object {
        const val ITEM_DURATION_MILLIS = 190

        /** 相邻元素（从上到下）之间的启动错峰。 */
        const val STAGGER_MILLIS = 22

        /** 区块按方向水平入场位移（dp）。 */
        const val ENTRANCE_DISTANCE_DP = 32

        /** 整页切换开始后多少毫秒再启动区块入场（与整页横移减速段重叠）。 */
        const val START_DELAY_MILLIS = 100
    }
}

/** 当前正在进场的页面入口；没有 Provider 时（例如单独的页面预览）返回 null，modifier 原样返回。 */
internal val LocalTabEntrance = compositionLocalOf<TabEntranceState?> { null }

internal const val MODELS_PROVIDER_ENTRANCE_FIRST_INDEX = 3
internal const val MODELS_PROVIDER_ENTRANCE_SLOT_COUNT = 8
internal const val SUB_TAB_ENTRANCE_MAX_SLOTS = 8

/** 每个一级页面的最大进场 index 加 1；index 0 保留给不再参与动画的顶栏。 */
internal fun AppTab.entranceItemCount(): Int = when (this) {
    // 首页：Hero 启停卡(1)、权限条(2)、Step 01(3)、Step 02(4)、Step 03(5)、一键可用性检测(6)
    AppTab.HOME -> 7
    // 模型：生效路由卡(1)、筛选栏(2)、厂商卡片(3 起，列表末尾共用最后一个错峰位置)
    AppTab.MODELS -> MODELS_PROVIDER_ENTRANCE_FIRST_INDEX + MODELS_PROVIDER_ENTRANCE_SLOT_COUNT
    // 扩展：工具总控卡(1)、子标签切换条(2)、搜索源区块(3)、外部 MCP 区块(4)
    AppTab.EXTENSIONS -> 5
    // 设置：4 分段切换条(1)、实时画布/首卡(2)、次卡(3)、末卡(4)
    AppTab.SETTINGS -> 5
}

/**
 * 给页面主要区块加上“从上到下依次入场”的水平位移：
 * 导航指示向右滑（前进）时元素从左往右进，导航指示向左滑（后退）时从右往左进。
 * 延迟由 [TabEntranceState] 按 index 从小到大计算。
 * 只改绘制阶段的 translationX，不改 alpha、不改变测量尺寸和页面内容，
 * 避免每个区块离屏合成。
 */
@Composable
internal fun Modifier.tabEntrance(index: Int, distance: Dp = TabEntranceState.ENTRANCE_DISTANCE_DP.dp): Modifier =
    tabEntrance(distance) { index }

/** 在图层更新时读取进场顺序，让列表能使用本次切页记录的滚动位置。 */
@Composable
internal fun Modifier.tabEntrance(
    distance: Dp = TabEntranceState.ENTRANCE_DISTANCE_DP.dp,
    index: () -> Int
): Modifier {
    val state = LocalTabEntrance.current ?: return this
    val distancePx = with(LocalDensity.current) { distance.toPx() }
    val layoutSign = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    return this.graphicsLayer {
        translationX = if (state.clock.value >= 1f) {
            0f
        } else {
            // LTR 下 direction = +1 时从左往右进，-1 时从右往左进；RTL 镜像跟随导航指示方向。
            -state.direction * layoutSign * distancePx * (1f - state.easedProgressAt(index()))
        }
    }
}

/**
 * 子标签入场的节奏参数，各页面可按内容形态单独选用：
 * - [Default]：扩展、模型等长列表页（单项 280ms、错峰 24ms、12dp、近似 easeOutQuad）
 * - [Gentle]：设置页（区块是少量大卡片，单项 420ms、错峰 70ms、近似 easeOutCubic，逐张从容落位）
 */
@Immutable
internal data class SubTabEntranceSpec(
    val itemDurationMillis: Int = 280,
    val staggerMillis: Int = 24,
    val distanceDp: Int = 12,
    val easing: Easing = CubicBezierEasing(0.25f, 0.46f, 0.45f, 0.94f),
    val maxStaggerSlots: Int = SUB_TAB_ENTRANCE_MAX_SLOTS
) {
    companion object {
        val Default = SubTabEntranceSpec()

        /** 设置页专用：更慢、错峰更大、缓出更柔，避免大卡片“傻快”地掠过。 */
        val Gentle = SubTabEntranceSpec(
            itemDurationMillis = 420,
            staggerMillis = 70,
            easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)
        )
    }
}

/**
 * 子标签内容区的入场时钟（如扩展页的「已挂载 / 全部扩展」）。
 *
 * 四个主标签页是整页左右横移 + 区块左右错峰入场；子标签切换不换整页，
 * 改用纵向进场：内容区从上到下依次从上方 [SubTabEntranceSpec.distanceDp] 处向下滑入，
 * 相邻错峰 [SubTabEntranceSpec.staggerMillis]、单项 [SubTabEntranceSpec.itemDurationMillis]、
 * 缓出曲线（起步柔和、落位缓慢收住），节奏比主标签区块入场更舒缓。
 * index 从 0 开始（0 = 内容区最上方的元素）。节奏由 [spec] 决定，页面可按内容量单独选用。
 *
 * 与主标签入口时钟一样只改绘制阶段的 translationY，不动 alpha、不改测量尺寸；
 * 切换时由 [prepare] 在点击回调里同步复位，保证新内容首帧就在入场起点，
 * 不会先闪一下完成态再开始动。
 */
@Stable
internal class SubTabEntranceState(val spec: SubTabEntranceSpec = SubTabEntranceSpec.Default) {
    /** 0 = 位于入场起点，1 = 全部完成；只在绘制阶段被 graphicsLayer 读取。 */
    var progress by mutableFloatStateOf(1f)
        internal set

    /** 本次入场参与错峰的位置数（内容区最下方元素 index + 1，受 [SubTabEntranceSpec.maxStaggerSlots] 封顶）。 */
    var itemCount: Int = 1
        private set

    /** 每次 [prepare] 自增，驱动入场动画重新启动；0 表示尚未切换过子标签。 */
    var generation by mutableIntStateOf(0)
        private set

    val totalDurationMillis: Int
        get() = spec.itemDurationMillis + (itemCount - 1).coerceAtLeast(0) * spec.staggerMillis

    /** 点击切换子标签时同步调用：复位到入场起点，并记下新内容参与错峰的位置数（封顶防止长列表拖慢动画）。 */
    fun prepare(count: Int) {
        itemCount = count.coerceIn(1, spec.maxStaggerSlots.coerceAtLeast(1))
        progress = 0f
        generation++
    }

    fun finish() {
        progress = 1f
    }

    fun easedProgressAt(index: Int): Float {
        // 封顶至最后一个已排期槽位：长列表超界项以及动画期间动态新增的尾部项都会随末槽平滑归位，不会在 finish 时瞬移。
        val slot = index.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
        val elapsed = progress * totalDurationMillis
        val local = ((elapsed - slot * spec.staggerMillis) / spec.itemDurationMillis).coerceIn(0f, 1f)
        return spec.easing.transform(local)
    }
}

/**
 * 创建并驱动子标签内容入场：每次 [SubTabEntranceState.prepare] 后，
 * 进度在 totalDurationMillis 内从 0 线性走到 1（系统关闭动画时由 tween 直接落位）。
 * 首次组合不播放，避免进入页面时与主标签的区块入场叠加。
 */
@Composable
internal fun rememberSubTabEntranceState(
    spec: SubTabEntranceSpec = SubTabEntranceSpec.Default
): SubTabEntranceState {
    val state = remember(spec) { SubTabEntranceState(spec) }
    LaunchedEffect(state, state.generation) {
        if (state.generation == 0) return@LaunchedEffect
        animate(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = tween(durationMillis = state.totalDurationMillis, easing = LinearEasing)
        ) { value, _ -> state.progress = value }
        state.finish()
    }
    return state
}

/** 当前页面子标签内容的入场时钟；未提供时（无子标签页面、单独预览）subTabEntrance(index) 原样返回。 */
internal val LocalSubTabEntrance = compositionLocalOf<SubTabEntranceState?> { null }

/**
 * 给子标签内容区块加上从上到下的错峰入场（index 从 0 开始，对应内容区从上到下的顺序）。
 * 由所属页面通过 [LocalSubTabEntrance] 提供时钟，并在子标签切换回调里调用
 * [SubTabEntranceState.prepare]；页面首次进入不播放，只响应子标签切换。
 */
@Composable
internal fun Modifier.subTabEntrance(index: Int): Modifier {
    val state = LocalSubTabEntrance.current ?: return this
    return subTabEntrance(state = state, index = { index }, distance = state.spec.distanceDp.dp)
}

/**
 * 子标签内容从上到下依次滑入：index 越大启动越晚。
 * 只改绘制阶段的 translationY（从上方 -distance 回到 0），不触发重组。
 */
@Composable
internal fun Modifier.subTabEntrance(
    state: SubTabEntranceState,
    index: () -> Int,
    distance: Dp = SubTabEntranceSpec.Default.distanceDp.dp
): Modifier {
    val distancePx = with(LocalDensity.current) { distance.toPx() }
    return graphicsLayer {
        translationY = if (state.progress >= 1f) {
            0f
        } else {
            -distancePx * (1f - state.easedProgressAt(index()))
        }
    }
}
