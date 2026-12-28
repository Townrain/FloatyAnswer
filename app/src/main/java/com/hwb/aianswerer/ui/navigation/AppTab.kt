package com.hwb.aianswerer.ui.navigation

/** 底部浮岛导航的四个一级页面（v1.9：首页 / 模型 / 扩展 / 设置）。 */
internal enum class AppTab(val label: String) {
    HOME("首页"),
    MODELS("模型"),
    EXTENSIONS("扩展"),
    SETTINGS("设置")
}

/** 每个 tab 对应的手绘线条图标。 */
internal enum class TabGlyph {
    HOME,
    MODELS,
    EXTENSIONS,
    SETTINGS
}

internal val AppTab.glyph: TabGlyph
    get() = when (this) {
        AppTab.HOME -> TabGlyph.HOME
        AppTab.MODELS -> TabGlyph.MODELS
        AppTab.EXTENSIONS -> TabGlyph.EXTENSIONS
        AppTab.SETTINGS -> TabGlyph.SETTINGS
    }
