package com.hwb.aianswerer.ui.navigation

/** 底部浮岛导航的四个一级页面。 */
internal enum class AppTab(val label: String) {
    HOME("主页"),
    MODELS("模型"),
    SETTINGS("设置"),
    ABOUT("关于")
}

/** 每个 tab 对应的手绘线条图标。 */
internal enum class TabGlyph {
    HOME,
    MODELS,
    SETTINGS,
    ABOUT
}

internal val AppTab.glyph: TabGlyph
    get() = when (this) {
        AppTab.HOME -> TabGlyph.HOME
        AppTab.MODELS -> TabGlyph.MODELS
        AppTab.SETTINGS -> TabGlyph.SETTINGS
        AppTab.ABOUT -> TabGlyph.ABOUT
    }
