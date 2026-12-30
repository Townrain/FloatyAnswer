package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.ui.pages.ExtensionsPage
import com.hwb.aianswerer.ui.pages.HomePage
import com.hwb.aianswerer.ui.pages.SettingsPage
import com.hwb.aianswerer.ui.pages.models.ModelsTabPage
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed

// =============================================================================
// Previews — 四个一级页面接入 AppTabsHost 的真实页面预览（首页 / 模型 / 扩展 / 设置）
// =============================================================================
@Preview(name = "四标签实页 — 首页（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealHomePreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.HOME, {}) { _, bottomInset, _ ->
            HomePage(t, onStartClick = {}, bottomInset = bottomInset)
        }
    }
}

@Preview(name = "四标签实页 — 模型（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealModelsPreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.MODELS, {}) { _, bottomInset, _ ->
            ModelsTabPage(t, onOpenProviderDetail = {}, bottomInset = bottomInset)
        }
    }
}

@Preview(name = "四标签实页 — 扩展（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealExtensionsPreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.EXTENSIONS, {}) { _, bottomInset, _ ->
            ExtensionsPage(t, onOpenSearchDetail = {}, onOpenMcpDetail = {}, bottomInset = bottomInset)
        }
    }
}

@Preview(name = "四标签实页 — 设置（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealSettingsPreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.SETTINGS, {}) { _, bottomInset, _ ->
            SettingsPage(t = t, bottomInset = bottomInset)
        }
    }
}
