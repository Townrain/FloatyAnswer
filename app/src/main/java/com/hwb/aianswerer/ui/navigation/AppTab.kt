package com.hwb.aianswerer.ui.navigation

import androidx.annotation.StringRes
import com.hwb.aianswerer.R

/** 底部浮岛导航的四个一级页面（v1.9：首页 / 模型 / 扩展 / 设置）。 */
internal enum class AppTab(@StringRes val labelRes: Int) {
    HOME(R.string.tab_home),
    MODELS(R.string.tab_models),
    EXTENSIONS(R.string.tab_extensions),
    SETTINGS(R.string.tab_settings)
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
