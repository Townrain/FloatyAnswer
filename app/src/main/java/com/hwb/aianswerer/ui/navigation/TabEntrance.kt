package com.hwb.aianswerer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 页面切换时的元素入场时钟。
 *
 * [direction] 由标签顺序决定：
 *   +1 前进（如 主页 → 模型）：元素从下方 30dp 处向上滑入
 *   -1 后退（如 关于 → 设置）：元素从上方 30dp 处向下滑入
 * 每个元素按 index 错开 [STAGGER_MILLIS] 毫秒开始，整体时长由 itemCount 决定。
 */
internal class TabEntranceState(
    val direction: Int,
    val itemCount: Int
) {
    val clock = Animatable(0f)

    val totalDurationMillis: Int
        get() = ITEM_DURATION_MILLIS + (itemCount - 1).coerceAtLeast(0) * STAGGER_MILLIS

    fun easedProgressAt(index: Int): Float {
        val elapsed = clock.value * totalDurationMillis
        val local = ((elapsed - index * STAGGER_MILLIS) / ITEM_DURATION_MILLIS)
            .coerceIn(0f, 1f)
        return FastOutSlowInEasing.transform(local)
    }

    private companion object {
        const val ITEM_DURATION_MILLIS = 280
        const val STAGGER_MILLIS = 48
    }
}

/** 当前正在进场的页面入口；没有 Provider 时（例如单独的页面预览）返回 null，modifier 原样返回。 */
internal val LocalTabEntrance = compositionLocalOf<TabEntranceState?> { null }

/** 每个一级页面要错开进场的主要区块数量（最大 index + 1）。 */
internal fun AppTab.entranceItemCount(): Int = when (this) {
    AppTab.HOME -> 5
    AppTab.MODELS -> 3
    AppTab.SETTINGS -> 10
    AppTab.ABOUT -> 6
}

/**
 * 给页面主要区块加上错开进场：淡入 + 按当前页面方向做 30dp 的垂直位移。
 * 仅改变绘制阶段的 alpha / translationY，不改变测量尺寸和页面内容。
 */
@Composable
internal fun Modifier.tabEntrance(index: Int, distance: Dp = 30.dp): Modifier {
    val state = LocalTabEntrance.current ?: return this
    val distancePx = with(LocalDensity.current) { distance.toPx() }
    return this.graphicsLayer {
        val progress = state.easedProgressAt(index)
        alpha = progress
        translationY = state.direction * distancePx * (1f - progress)
    }
}
