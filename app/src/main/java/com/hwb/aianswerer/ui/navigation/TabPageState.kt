package com.hwb.aianswerer.ui.navigation

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * 当前常驻标签页是否处于活动状态。
 *
 * AppTabsHost 为每个常驻页面提供该值；独立预览没有 Host 时默认为 true。
 * 页面可据此在失活时收起下拉菜单、弹窗等瞬态浮层，并刷新外部配置。
 */
internal val LocalTabPageActive = compositionLocalOf { true }

/**
 * 当前常驻标签页是否在屏幕上可见（含横移 / 拖拽露出期间，但被二级详情页遮挡时为 false）。
 *
 * 预组合停靠屏外的页面该值为 false，零后台刷新；手指刚开始横滑揭开该页的首帧即翻为 true，
 * 便于页面在未提交前同步过期的配置修订，避免横滑过程看到旧数据、松手才突然跳变。
 */
internal val LocalTabPageVisible = compositionLocalOf { true }

/**
 * 非活动常驻页的无障碍 / 键盘焦点隔离。
 *
 * - [clearAndSetSemantics] 把整棵子树从语义树移除，TalkBack 不会线性扫到屏外页面。
 * - 真正的 Tab 隔离由 AppTabsHost 的自定义 Layout 完成：停靠屏外的页面不 place，
 *   `layoutNode.isPlaced=false` 会让整棵子树（包括滚动容器 FocusTarget 屏障下的控件）退出焦点搜索。
 * - 根上的 `focusProperties { canFocus=false; onEnter=... }` 是纵深防御，拦截主动焦点请求
 *   （注意 focusGroup 会成为 FocusTarget 屏障，因此不能只依赖根 canFocus 挡住滚动内容）。
 * - 220ms 横移期间旧页仍被 place 以便绘制；`onFocusChanged` 侦测到该子树获焦时立即清焦，
 *   既能释放切页前已聚焦的输入框，也能兜住过渡期 Tab 落入旧页；焦点在页外（如底部标签栏）
 *   时不会误清，键盘用户切页后仍可继续在标签栏上操作。
 */
@Composable
internal fun Modifier.isolateTabPageWhenInactive(inactive: Boolean): Modifier {
    val focusManager = LocalFocusManager.current
    if (!inactive) return this
    return this
        .focusProperties {
            canFocus = false
            onEnter = { cancelFocusChange() }
        }
        .onFocusChanged { state ->
            if (state.hasFocus) focusManager.clearFocus(force = true)
        }
        .focusGroup()
        .clearAndSetSemantics {}
}
