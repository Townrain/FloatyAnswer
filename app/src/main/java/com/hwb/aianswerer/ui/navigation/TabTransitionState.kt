package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/**
 * 一次整页横移的不可变计划。
 *
 * [start] / [end] 按 [AppTab.ordinal] 存每个页面的位移系数（0 = 当前页，±1 = 横移中的相邻页，
 * ±2 = 停靠屏外）。计划替换后旧动画会被取消，新动画从当前屏幕位置继续，避免快速连点时闪回。
 */
internal class TabSlidePlan(
    val old: AppTab,
    val target: AppTab,
    val direction: Int,
    val start: FloatArray,
    val end: FloatArray,
    val swipeSettle: TabSwipeSettle? = null,
    val swipePreview: AppTab? = null
)

/**
 * 标签页横移状态机。
 *
 * 只在回调/effect 中写状态；组合阶段只读取，不产生副作用。
 * 页面位移只在绘制阶段通过 [offsetOf] 读取 [progress]，且未参与本次横移的页面不订阅
 * [progress]，因此逐帧动画不会触发页面重组。
 */
@Stable
internal class TabTransitionState(initialTab: AppTab) {

    /** 当前选中的目标页；横移过程中始终指向本次切换的目标。 */
    var currentTab: AppTab by mutableStateOf(initialTab)
        private set

    /** 正在执行的横移计划；null 表示已停靠。 */
    var plan: TabSlidePlan? by mutableStateOf(null)
        private set

    /** 当前计划的线性进度；只在绘制阶段被移动中的页面读取。 */
    var progress: Float by mutableFloatStateOf(1f)
        private set

    var isInteractiveDragging by mutableStateOf(false)
        private set
    private var dragOffset by mutableFloatStateOf(0f)
    private var dragNeighbor by mutableStateOf<AppTab?>(null)
    // Tab selected by completing a swipe gesture (drives bottom pill handoff without double-spring).
    private var swipeArrival by mutableStateOf<AppTab?>(null)
    // Tab whose section entrance is skipped because it was already revealed on screen without stagger
    // (either committed by swipe, or tapped while visibly previewed during drag/rebound).
    private var entranceSkippedTab by mutableStateOf<AppTab?>(null)

    internal val activeDragNeighbor: AppTab? get() = dragNeighbor

    fun skipSectionEntrance(tab: AppTab): Boolean =
        tab == dragNeighbor ||
            tab == plan?.swipePreview ||
            tab == swipeArrival ||
            tab == entranceSkippedTab

    fun wasSelectedBySwipe(tab: AppTab): Boolean = tab == swipeArrival && tab == currentTab

    /**
     * Read in the draw phase behind the outer [com.kyant.backdrop.backdrops.layerBackdrop] so the
     * bottom liquid-glass bar re-captures live frames during both interactive drag and settled
     * slide animations, while staying unsubscribed when settled.
     */
    fun backdropInvalidationKey(): Float = when {
        isInteractiveDragging -> dragOffset
        plan != null -> progress
        else -> currentTab.ordinal.toFloat()
    }

    /** Read by the navigation capsule's graphics layer, so swipe frames skip composition. */
    fun swipeIndicatorPosition(): Float? {
        if (!isInteractiveDragging && plan?.swipeSettle == null) return null
        return currentTab.ordinal - offsetOf(currentTab)
    }

    /**
     * Whether a horizontal drag in logical offset direction [logicalDelta] (negative reveals next
     * tab, positive reveals previous tab) should claim the gesture. Allows mid-rebound recapture
     * whenever the current page is already displaced, and otherwise requires an adjacent tab so
     * boundary overscrolls don't consume events or lock scrolling.
     */
    fun canBeginInteractiveDrag(logicalDelta: Float): Boolean {
        if (isInteractiveDragging || (plan != null && plan?.swipeSettle == null)) return false
        val startOffset = offsetOf(currentTab)
        if (startOffset != 0f) return true
        val ordinal = currentTab.ordinal
        return (logicalDelta < 0f && ordinal < AppTab.entries.lastIndex) ||
            (logicalDelta > 0f && ordinal > 0)
    }

    /** Start a pointer-driven transition without changing the selected tab yet. */
    fun beginInteractiveDrag(): Boolean {
        if (isInteractiveDragging || (plan != null && plan?.swipeSettle == null)) return false
        val start = offsetOf(currentTab)
        plan = null
        isInteractiveDragging = true
        updateInteractiveDrag(start)
        return true
    }

    /** Update the current page in screen-width units and return the adjacent page being revealed. */
    fun updateInteractiveDrag(offset: Float): AppTab? {
        if (!isInteractiveDragging) return null
        val ordinal = currentTab.ordinal
        val minOffset = if (ordinal < AppTab.entries.lastIndex) -1f else 0f
        val maxOffset = if (ordinal > 0) 1f else 0f
        dragOffset = offset.coerceIn(minOffset, maxOffset)
        dragNeighbor = when {
            dragOffset < 0f -> AppTab.entries[ordinal + 1]
            dragOffset > 0f -> AppTab.entries[ordinal - 1]
            else -> null
        }
        return dragNeighbor
    }

    fun dragBy(delta: Float): AppTab? = updateInteractiveDrag(dragOffset + delta)

    private fun clearInteractiveDrag() {
        isInteractiveDragging = false
        dragOffset = 0f
        dragNeighbor = null
    }

    /** Settle from the actual drag position. Return the new selection only when changing tabs. */
    fun settleInteractiveDrag(velocity: Float, isFling: Boolean, canceled: Boolean): AppTab? {
        if (!isInteractiveDragging) return null
        val origin = currentTab
        val neighbor = dragNeighbor
        val offset = dragOffset
        if (neighbor == null) {
            clearInteractiveDrag()
            return null
        }

        val direction = if (offset < 0f) 1 else -1
        val commit = !canceled && if (isFling) offset * velocity > 0f else abs(offset) >= 0.24f
        val target = if (commit) neighbor else origin
        val old = if (commit) origin else neighbor
        val endOffset = if (commit) -direction.toFloat() else 0f
        val start = FloatArray(AppTab.entries.size) { offsetOf(AppTab.entries[it]) }
        val end = FloatArray(AppTab.entries.size) { index ->
            when (AppTab.entries[index]) {
                origin -> endOffset
                neighbor -> endOffset + direction
                else -> settledOffset(AppTab.entries[index])
            }
        }
        val settle = TabSwipeSettle.fromRelease(offset, endOffset, if (canceled) 0f else velocity)

        if (commit) {
            directions[target.ordinal] = direction
            swipeArrival = target
            entranceSkippedTab = target
        }
        clearInteractiveDrag()
        currentTab = target
        progress = 0f
        plan = TabSlidePlan(old, target, if (commit) direction else -direction, start, end, settle, neighbor)
        return target.takeIf { commit }
    }

    /**
     * 每个标签最近一次作为目标页时的入场方向。只更新本次目标页，退场页保持原方向，
     * 避免旧页入场尚未结束就切走时，剩余区块朝新方向折返。
     */
    val directions = mutableStateListOf(*Array(AppTab.entries.size) { 1 })

    /**
     * 准备切到 [target]。
     *
     * @param immediate 预览/检查模式直接落位，不启动横移动画。
     */
    fun prepare(target: AppTab, immediate: Boolean = false) {
        if (target == currentTab) return
        val old = currentTab
        val offsets = FloatArray(AppTab.entries.size) { index -> offsetOf(AppTab.entries[index]) }
        val previousPlan = plan
        // 若目标页正通过横滑拖拽或取消回弹无错峰地呈现在屏内，继续跳过二次错峰入场，
        // 避免屏内卡片瞬间跳偏 32dp；但底栏胶囊改为走普通点击弹簧（不沿用 swipeArrival）。
        val resumingSwipePreview =
            (isInteractiveDragging && dragNeighbor == target) ||
                previousPlan?.swipePreview == target
        swipeArrival = null
        entranceSkippedTab = if (resumingSwipePreview) target else null
        val direction = if (target.ordinal > old.ordinal) 1 else -1
        // 横移中途点回刚刚退场的旧页：页面滑动方向反转，但旧页区块入场可能尚未结束，
        // 保留它原来的入场方向，避免区块在屏幕上从一侧瞬间跳到另一侧。
        // 若上一计划是横滑回弹（swipeSettle != null），目标页并未在播点击错峰，正常更新方向。
        if (previousPlan?.old != target || previousPlan.swipeSettle != null) {
            directions[target.ordinal] = direction
        }
        if (immediate) {
            clearInteractiveDrag()
            currentTab = target
            plan = null
            progress = 1f
            return
        }

        // 以“当前已选中的目标页”为退场页：它此刻可能停在半路（快速连点），
        // 新计划必须从它当前的实际位移接续，而不是从 0 重新开始。
        val oldOffset = offsets[old.ordinal]
        val targetOffset = offsets[target.ordinal]
        val start = FloatArray(AppTab.entries.size)
        val end = FloatArray(AppTab.entries.size)

        // 双手并发或取消回弹中途点击跨页标签时，old 与 target 之间可能已有某相邻页正可见于屏内
        // （例如 HOME 拖到 -0.4f 露出 MODELS 在 +0.6f 时点 EXTENSIONS）。将该可见中间页沿退场侧顺推离屏，
        // 并把 target 紧贴其外缘排布，避免中间页与 target 重叠或交叉穿越。
        val minOrd = minOf(old.ordinal, target.ordinal)
        val maxOrd = maxOf(old.ordinal, target.ordinal)
        val visibleIntermediate = AppTab.entries
            .filter { it.ordinal in (minOrd + 1) until maxOrd && abs(offsets[it.ordinal]) < 1f }
            .maxByOrNull { offsets[it.ordinal] * direction }

        AppTab.entries.forEach { tab ->
            end[tab.ordinal] = when {
                tab == target -> 0f
                tab == old -> if (visibleIntermediate != null) -2f * direction else -direction.toFloat()
                tab == visibleIntermediate -> -direction.toFloat()
                tab.ordinal < minOrd -> -2f
                tab.ordinal > maxOrd -> 2f
                // 跨多页跳转时被越过的页面停在与入场方向相同的一侧，不横穿屏幕；
                // 动画结束后再在屏外统一停靠到 ±2。
                else -> 2f * direction
            }
        }

        val leadingEdgeOffset = visibleIntermediate?.let { offsets[it.ordinal] } ?: oldOffset
        AppTab.entries.forEach { tab ->
            val current = offsets[tab.ordinal]
            start[tab.ordinal] = when {
                tab == target -> when {
                    // 目标页本来就可见（例如切页中途点回上一页）：从当前可见位置继续。
                    abs(targetOffset) <= 1f -> targetOffset
                    // 目标页停在入场一侧的屏外：紧贴当前最外侧可见页的边缘入场，避免露底或重叠。
                    targetOffset * direction > 0f -> leadingEdgeOffset + direction
                    // 目标页停在另一侧屏外：直接换到入场侧边缘（全程屏外，无可见跳变）。
                    else -> direction.toFloat()
                }
                tab == old -> current
                tab == visibleIntermediate -> current
                // 已经在屏外的页面直接停到新的屏外位置，避免从一侧横穿到另一侧。
                abs(current) >= 1f -> end[tab.ordinal]
                else -> current
            }
        }

        // 先写计划参数再挂 plan，保证读取方看到自洽的一帧。
        clearInteractiveDrag()
        currentTab = target
        progress = 0f
        plan = TabSlidePlan(
            old = old,
            target = target,
            direction = direction,
            start = start,
            end = end
        )
    }

    fun onProgress(value: Float, plan: TabSlidePlan) {
        if (this.plan !== plan) return
        progress = value
    }

    /** 动画完成：当前页归零，其余页面统一停靠到 ±2。 */
    fun finish(plan: TabSlidePlan) {
        if (this.plan !== plan) return
        currentTab = plan.target
        this.plan = null
        progress = 1f
    }

    /**
     * 页面位移系数。只在绘制阶段调用：参与本次横移的页面读取 [progress]，
     * 其余页面直接返回常量 ±2，不会随逐帧进度失效。
     */
    fun offsetOf(tab: AppTab): Float {
        if (isInteractiveDragging) {
            if (tab == currentTab) return dragOffset
            if (tab == dragNeighbor) {
                return dragOffset + if (tab.ordinal > currentTab.ordinal) 1f else -1f
            }
        }
        val activePlan = plan ?: return settledOffset(tab)
        val start = activePlan.start[tab.ordinal]
        val end = activePlan.end[tab.ordinal]
        if (start == end) return end
        val p = progress
        return start + (end - start) * p
    }

    val isTransitioning: Boolean get() = plan != null || isInteractiveDragging

    /**
     * 该页是否需要在布局阶段被放置。
     *
     * 只 place 当前页与横移中仍可见的页面；停靠在屏外（逻辑位移 ±2）的页面保持组合与布局缓存，
     * 但不 place：Compose 的 1D/2D 焦点搜索要求 `layoutNode.isPlaced`，未放置页面的所有
     * FocusTarget（包括内部滚动容器的 FocusTarget 屏障下的按钮、开关、输入框）会自然退出
     * Tab/方向键遍历，同时释放离屏 layer、不再参与绘制。
     */
    fun isPagePlaced(tab: AppTab): Boolean {
        if (isInteractiveDragging) {
            return tab == currentTab || tab == dragNeighbor
        }
        val activePlan = plan ?: return tab == currentTab
        if (tab == activePlan.old || tab == activePlan.target) return true
        val start = activePlan.start[tab.ordinal]
        val end = activePlan.end[tab.ordinal]
        return abs(start) < 2f || abs(end) < 2f
    }

    private fun settledOffset(tab: AppTab): Float = when {
        tab == currentTab -> 0f
        tab.ordinal < currentTab.ordinal -> -2f
        else -> 2f
    }
}
