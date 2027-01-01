package com.hwb.aianswerer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * 主题「材质层」token —— 与 [Th] 的基础调色板分离，描述卡片 / 浮层 / 导航等表面的质感：
 * 玻璃高光、投影色、细线、分段指示器、背景光晕等。
 *
 * 每套预设的浅色 / 深色各自给出一份；深浅色切换与主题预设切换时由 [blend] 连续插值，
 * 因此所有表面都随调色板一起柔和过渡，不会在某一帧突然跳色。
 *
 * 默认值 [LIQUID_GLASS_LIGHT] / [LIQUID_GLASS_DARK] 与原液态玻璃硬编码取色逐一对应，保证原主题观感不变。
 */
data class ThChrome(
    /** 次级浅表面（分段轨道、选择块、中性徽章） */
    val sub: Color,
    /** 通用细线 / 描边 */
    val hair: Color,
    /** 高不透明实心卡片底 */
    val solid: Color,
    /** 悬浮窗 / 弹窗底板顶色、底色、描边 */
    val pTop: Color,
    val pBot: Color,
    val pBdr: Color,
    /** 卡片顶边镜面高光 / 底边内反光（扁平主题设为透明） */
    val specT: Color,
    val specB: Color,
    /** 卡片外投影色（透明 = 无投影） */
    val shd: Color,
    /** 分段控件滑块：常规 / primaryContainer 模式 / 滑块描边 */
    val segI: Color,
    val segIPc: Color,
    val segB: Color,
    /** 底部导航浮岛容器色 / 静止指示胶囊色 */
    val tabC: Color,
    val tabI: Color,
    /** 主色实心表面（主按钮、首页主卡）上的内描边 */
    val rimOnP: Color,
    /** 主色彩色投影强度系数（0 = 无彩色光晕） */
    val glow: Float,
    /** 分割线：两端光泽色 / 中段虹彩色 */
    val shn: Color,
    val iri: Color,
    /** 背景三处光晕（内圈色 / 中段色） */
    val o1: Color, val o1m: Color,
    val o2: Color, val o2m: Color,
    val o3: Color, val o3m: Color,
    /** 快捷功能条未激活按钮底 */
    val qIdle: Color,
    /** 悬浮答案卡正文区底 */
    val body: Color,
    /** 列表图标状态点描边（贴合卡片面色） */
    val dotB: Color,
    /** 大标题 / 品牌字标使用衬线字体 */
    val serif: Boolean = false
) {
    companion object {
        val LIQUID_GLASS_LIGHT = ThChrome(
            sub = Color(0x70FFFFFF), hair = Color(0xB8FFFFFF), solid = Color(0xEBFFFFFF),
            pTop = Color(0xF5F4F8FD), pBot = Color(0xF0E8F1FC), pBdr = Color(0xD8FFFFFF),
            specT = Color(0xF2FFFFFF), specB = Color(0x59FFFFFF),
            shd = Color(0x331D3557),
            segI = Color(0xE0FFFFFF), segIPc = Color(0xD8FFFFFF), segB = Color(0xEBFFFFFF),
            tabC = Color(0x8FFFFFFF), tabI = Color(0x21156CDD),
            rimOnP = Color(0x55FFFFFF), glow = 1f,
            shn = Color(0x88FFFFFF), iri = Color(0x557CE2FF),
            o1 = Color(0x9673A2DD), o1m = Color(0x38B5D5F6),
            o2 = Color(0xB8FFFFFF), o2m = Color(0x33FFFFFF),
            o3 = Color(0x6692BEF2), o3m = Color(0x20D0E3F7),
            qIdle = Color(0xFFE4ECF8), body = Color(0xADFFFFFF), dotB = Color(0xFFF5F8FC)
        )

        val LIQUID_GLASS_DARK = ThChrome(
            sub = Color(0x14FFFFFF), hair = Color(0x38FFFFFF), solid = Color(0xEB152338),
            pTop = Color(0xF2101B2E), pBot = Color(0xF00B1424), pBdr = Color(0x45FFFFFF),
            specT = Color(0x4AFFFFFF), specB = Color(0x1AFFFFFF),
            shd = Color(0x6B000000),
            segI = Color(0xCC1B2E4B), segIPc = Color(0xCC1E385D), segB = Color(0x47FFFFFF),
            tabC = Color(0x8A0E1A2E), tabI = Color(0x24FFFFFF),
            rimOnP = Color(0x55FFFFFF), glow = 1f,
            shn = Color(0x28FFFFFF), iri = Color(0x3866D9FF),
            o1 = Color(0x94345780), o1m = Color(0x3A102038),
            o2 = Color.Transparent, o2m = Color.Transparent,
            o3 = Color(0x5221426B), o3m = Color(0x1C0D1B30),
            qIdle = Color(0xFF1D2C45), body = Color(0x0DFFFFFF), dotB = Color(0xFF111E32)
        )
    }
}

/** 在两份材质 token 之间插值（f = 0 → a，f = 1 → b） */
internal fun ThChrome.blend(b: ThChrome, f: Float): ThChrome {
    if (f <= 0f) return this
    if (f >= 1f) return b
    val a = this
    return ThChrome(
        sub = lerp(a.sub, b.sub, f), hair = lerp(a.hair, b.hair, f), solid = lerp(a.solid, b.solid, f),
        pTop = lerp(a.pTop, b.pTop, f), pBot = lerp(a.pBot, b.pBot, f), pBdr = lerp(a.pBdr, b.pBdr, f),
        specT = lerp(a.specT, b.specT, f), specB = lerp(a.specB, b.specB, f),
        shd = lerp(a.shd, b.shd, f),
        segI = lerp(a.segI, b.segI, f), segIPc = lerp(a.segIPc, b.segIPc, f), segB = lerp(a.segB, b.segB, f),
        tabC = lerp(a.tabC, b.tabC, f), tabI = lerp(a.tabI, b.tabI, f),
        rimOnP = lerp(a.rimOnP, b.rimOnP, f), glow = a.glow + (b.glow - a.glow) * f,
        shn = lerp(a.shn, b.shn, f), iri = lerp(a.iri, b.iri, f),
        o1 = lerp(a.o1, b.o1, f), o1m = lerp(a.o1m, b.o1m, f),
        o2 = lerp(a.o2, b.o2, f), o2m = lerp(a.o2m, b.o2m, f),
        o3 = lerp(a.o3, b.o3, f), o3m = lerp(a.o3m, b.o3m, f),
        qIdle = lerp(a.qIdle, b.qIdle, f), body = lerp(a.body, b.body, f), dotB = lerp(a.dotB, b.dotB, f),
        serif = if (f < 0.5f) a.serif else b.serif
    )
}

/** 在两套完整主题之间插值（调色板 + 材质 + 深浅色进度），用于深浅色与主题预设的连续过渡 */
internal fun Th.blend(b: Th, f: Float): Th {
    if (f <= 0f) return this
    if (f >= 1f) return b
    val a = this
    val mix = a.lightMix + (b.lightMix - a.lightMix) * f
    return Th(
        bg1 = lerp(a.bg1, b.bg1, f), bg2 = lerp(a.bg2, b.bg2, f),
        bg3 = lerp(a.bg3, b.bg3, f), bg4 = lerp(a.bg4, b.bg4, f),
        bg5 = lerp(a.bg5, b.bg5, f),
        p = lerp(a.p, b.p, f), pe = lerp(a.pe, b.pe, f),
        pd = lerp(a.pd, b.pd, f), pc = lerp(a.pc, b.pc, f),
        opc = lerp(a.opc, b.opc, f), ok = lerp(a.ok, b.ok, f),
        ob = lerp(a.ob, b.ob, f), osv = lerp(a.osv, b.osv, f),
        gt = lerp(a.gt, b.gt, f), gb = lerp(a.gb, b.gb, f),
        gdp = lerp(a.gdp, b.gdp, f),
        ht = lerp(a.ht, b.ht, f), hdp = lerp(a.hdp, b.hdp, f),
        ac = lerp(a.ac, b.ac, f), ua = lerp(a.ua, b.ua, f),
        ual = lerp(a.ual, b.ual, f), to = lerp(a.to, b.to, f),
        err = lerp(a.err, b.err, f), w = lerp(a.w, b.w, f),
        isLight = mix >= 0.5f,
        lightMix = mix,
        ch = a.ch.blend(b.ch, f)
    )
}
