package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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
    private val directionState: State<Int>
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

/** 每个一级页面要错开进场的主要区块数量（最大 index + 1；index 0 保留给不再参与动画的顶栏）。 */
internal fun AppTab.entranceItemCount(): Int = when (this) {
    // 首页：Hero 启停卡(1)、权限条(2)、Step 01(3)、Step 02(4)、Step 03(5)、一键可用性检测(6)
    AppTab.HOME -> 7
    // 模型：生效路由卡(1)、厂商管理入口(2)、已启用厂商摘要(3)
    AppTab.MODELS -> 4
    // 扩展：工具总控卡(1)、搜索源区块(2)、外部 MCP 区块(3)
    AppTab.EXTENSIONS -> 4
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
internal fun Modifier.tabEntrance(index: Int, distance: Dp = TabEntranceState.ENTRANCE_DISTANCE_DP.dp): Modifier {
    val state = LocalTabEntrance.current ?: return this
    val distancePx = with(LocalDensity.current) { distance.toPx() }
    return this.graphicsLayer {
        val progress = state.easedProgressAt(index)
        // direction = +1（导航指示向右滑）：起始偏左，向右到位（从左往右进）；
        // direction = -1（导航指示向左滑）：起始偏右，向左到位（从右往左进）。
        translationX = -state.direction * distancePx * (1f - progress)
    }
}
