package com.hwb.aianswerer.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.hwb.aianswerer.ui.theme.Th
import com.kyant.backdrop.backdrops.LayerBackdrop

/**
 * 独立预览等没有 AppTabsHost 的场景下，为页面补画与宿主共享底板一致的整屏渐变。
 *
 * 真实 App 内 [topBackdrop] 非空，AppTabsHost 的常驻静态层已经绘制同一渐变，
 * 这里直接不输出任何节点，避免重复叠色或转场时出现底色接缝。
 * 渐变参数（5 段色、左上 → 右下整屏）与 AppTabsHost.tabBaseBrush 保持一致。
 */
@Composable
internal fun PageBackground(topBackdrop: LayerBackdrop?, t: Th) {
    if (topBackdrop == null) {
        val brush = remember(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5) {
            Brush.linearGradient(
                listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
                start = Offset(0f, 0f),
                end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
            )
        }
        Box(Modifier.fillMaxSize().background(brush))
    }
}
