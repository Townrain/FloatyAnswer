package com.hwb.aianswerer.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.themeBackdrop
import com.kyant.backdrop.backdrops.LayerBackdrop

/**
 * 独立预览等没有 AppTabsHost 的场景下，为页面补画与宿主共享底板一致的主题背景。
 * 真实 App 内 [topBackdrop] 非空，AppTabsHost 的常驻底板层已统一绘制背景，避免重复叠加。
 */
@Composable
internal fun PageBackground(topBackdrop: LayerBackdrop?, t: Th) {
    if (topBackdrop == null) {
        Box(Modifier.fillMaxSize().themeBackdrop(t, animate = false))
    }
}
