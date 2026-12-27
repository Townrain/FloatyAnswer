package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.ui.pages.AboutPage
import com.hwb.aianswerer.ui.pages.HomePage
import com.hwb.aianswerer.ui.pages.ModelsHubPage
import com.hwb.aianswerer.ui.pages.SettingsPage
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed

// =============================================================================
// Previews — 四个一级页面接入 AppTabsHost 的真实页面预览（静态 / 点击选中态）
// =============================================================================
@Preview(name = "四标签实页 — 主页（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealHomePreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.HOME, {}) { _, bottomInset ->
            HomePage(t, onStartClick = {}, bottomInset = bottomInset)
        }
    }
}

@Preview(name = "四标签实页 — 模型（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealModelsPreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.MODELS, {}) { _, bottomInset ->
            ModelsHubPage(t, onModelsClick = {}, onWebSearchClick = {}, bottomInset = bottomInset)
        }
    }
}

@Preview(name = "四标签实页 — 设置（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealSettingsPreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.SETTINGS, {}) { _, bottomInset ->
            SettingsPage(t = t, bottomInset = bottomInset)
        }
    }
}

@Preview(name = "四标签实页 — 关于（浅色）", widthDp = 390, heightDp = 850, showBackground = true)
@Composable
private fun AppTabsRealAboutPreview() {
    Themed(LH) { t ->
        AppTabsHost(t, AppTab.ABOUT, {}) { _, bottomInset ->
            AboutPage(t, bottomInset = bottomInset)
        }
    }
}
