package com.hwb.aianswerer.ui.components

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset

// =============================================================================
// 数据类
// =============================================================================

data class QuickAction(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean,
    val onClick: () -> Unit
)

// =============================================================================
// 设计常量
// =============================================================================

internal object FWDims {
    // AppConfig 在 Compose Preview 中未初始化（MMKV 不可用），读取失败时退回默认尺寸。
    val pillHeight get() = runCatching { com.hwb.aianswerer.config.AppConfig.getFloatButtonSize() }.getOrDefault(36).dp
    val pillCornerRadius = 21.dp
    val pillIconSize get() = runCatching {
        (com.hwb.aianswerer.config.AppConfig.getFloatButtonSize() * 20 / 36 * com.hwb.aianswerer.config.AppConfig.getFloatIconScale()).dp
    }.getOrElse { 20.dp }
    val pillHPadding get() = runCatching { (com.hwb.aianswerer.config.AppConfig.getFloatButtonSize() * 10 / 36).dp }.getOrDefault(10.dp)
    val pillVPadding get() = runCatching { (com.hwb.aianswerer.config.AppConfig.getFloatButtonSize() * 8 / 36).dp }.getOrDefault(8.dp)
    val pillEdgeMargin = 8.dp
    /**
     * 答案/状态卡片与顶部悬浮栏（Window A 及展开时的 Window B）之间的视觉间距（dp）。
     * 由 OverlayLayoutGeometry 基于可见视觉边界直接计算，不再使用负偏移补偿。
     */
    val cardVisualGapDp = 8.dp
    /** 快捷栏外层阴影安全边距（dp），供 QuickToggles 与 OverlayLayoutGeometry 共同引用 */
    val quickPanelShadowPad = 8.dp
    /** 卡片左右最小屏幕留白（dp） */
    val cardHorizontalMarginDp = 8.dp

    val cardWidthRatio = 0.88f
    val cardWidthDp = 360.dp  // 三窗口下 Window C 固定宽度
    val cardCornerRadius = 20.dp
    val cardMaxHeight = 560.dp
    // 收起态（C 窗）紧凑摘要高度：header(~52dp) + 答案摘要区，超出滚动
    val cardCompactMaxHeight = 180.dp
    // 答案摘要模式（单行标题）窗口初始高度：贴合内容避免窗口大于内容产生透明触摸区
    val cardCompactInitHeight = 72.dp
    // 状态消息模式（1-2 行消息）窗口初始高度：不依赖 Compose 测量（真机上报被撑满到上限的假值）
    val cardStatusInitHeight = 96.dp
    val cardSectionSpacing = 10.dp
    val cardItemSpacing = 6.dp
    val cardPaddingH = 14.dp
    val cardPaddingV = 12.dp

    val quickBtnSize = 40.dp
    val quickBtnIconSize = 18.dp
    val quickBtnSpacing = 6.dp
    val quickPanelGap = 8.dp
    val quickPanelHPadding = 4.dp
    val quickPanelVPadding = 4.dp

    val progressStroke = 3.dp
    val progressInset = 1.dp
    val idleHeightPaddingDp = 16.dp
}

internal object FWAnim {
    val bouncyScale = 0.88f
    val bouncyScaleSpring = spring<Float>(0.7f, 300f)
    val expandSpring = spring<Float>(0.8f, 1200f)
    val collapseSpring = spring<Float>(0.8f, 1200f)
    val snapSpringX = spring<Float>(0.82f, 900f)
    val snapSpringY = spring<Float>(0.85f, 500f)
    val cardEnterSlideSpring = spring<IntOffset>(0.8f, 300f)
    val cardEnterScaleSpring = spring<Float>(0.8f, 300f)
    val fadeOutSpec = tween<Float>(200)
    const val shimmerDurationMs = 1200
    const val successBounceDurationMs = 250
    const val longPressDurationMs = 1000L
    const val staggerDelayMs = 30
    const val progressDrainMs = 200
    const val copyResetMs = 1500L
    const val pillTransitionMs = 200
}


// =============================================================================
// 图标定义
// =============================================================================

internal val IcVision: ImageVector get() = com.hwb.aianswerer.ui.icons.LocalIcons.Vision

internal val IcGlobe: ImageVector by lazy {
    ImageVector.Builder("IcGlobe", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color(0xFF3B82F6))) {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            curveTo(2f, 17.52f, 6.48f, 22f, 12f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            curveTo(22f, 6.48f, 17.52f, 2f, 12f, 2f)
            close()
            moveTo(11f, 19.93f)
            curveTo(7.05f, 19.44f, 4f, 16.08f, 4f, 12f)
            curveTo(4f, 11.38f, 4.08f, 10.79f, 4.21f, 10.21f)
            lineTo(9f, 15f)
            verticalLineTo(16f)
            curveTo(9f, 17.1f, 9.9f, 18f, 11f, 18f)
            verticalLineTo(19.93f)
            close()
            moveTo(17.9f, 17.39f)
            curveTo(17.64f, 16.58f, 16.9f, 16f, 16f, 16f)
            horizontalLineTo(15f)
            verticalLineTo(13f)
            curveTo(15f, 12.45f, 14.55f, 12f, 14f, 12f)
            horizontalLineTo(8f)
            verticalLineTo(10f)
            horizontalLineTo(10f)
            curveTo(10.55f, 10f, 11f, 9.55f, 11f, 9f)
            verticalLineTo(7f)
            horizontalLineTo(13f)
            curveTo(13.55f, 7f, 14f, 6.55f, 14f, 6f)
            verticalLineTo(5.5f)
            curveTo(17.94f, 7.16f, 20f, 10.95f, 20f, 12f)
            curveTo(20f, 14.08f, 19.2f, 15.97f, 17.9f, 17.39f)
            close()
        }
    }.build()
}

internal val IcBulb: ImageVector by lazy {
    ImageVector.Builder("IcBulb", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color(0xFFF59E0B))) {
            moveTo(9f, 21f)
            curveTo(9f, 21.55f, 9.45f, 22f, 10f, 22f)
            horizontalLineTo(14f)
            curveTo(14.55f, 22f, 15f, 21.55f, 15f, 21f)
            verticalLineTo(20f)
            horizontalLineTo(9f)
            verticalLineTo(21f)
            close()
            moveTo(12f, 2f)
            curveTo(8.14f, 2f, 5f, 5.14f, 5f, 9f)
            curveTo(5f, 11.38f, 6.19f, 13.47f, 8f, 14.74f)
            verticalLineTo(17f)
            curveTo(8f, 17.55f, 8.45f, 18f, 9f, 18f)
            horizontalLineTo(15f)
            curveTo(15.55f, 18f, 16f, 17.55f, 16f, 17f)
            verticalLineTo(14.74f)
            curveTo(17.81f, 13.47f, 19f, 11.38f, 19f, 9f)
            curveTo(19f, 5.14f, 15.86f, 2f, 12f, 2f)
            close()
        }
    }.build()
}

internal val IcRecord: ImageVector by lazy {
    ImageVector.Builder("IcRecord", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color(0xFFEF4444))) {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            curveTo(2f, 17.52f, 6.48f, 22f, 12f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            curveTo(22f, 6.48f, 17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 17f)
            curveTo(9.24f, 17f, 7f, 14.76f, 7f, 12f)
            curveTo(7f, 9.24f, 9.24f, 7f, 12f, 7f)
            curveTo(14.76f, 7f, 17f, 9.24f, 17f, 12f)
            curveTo(17f, 14.76f, 14.76f, 17f, 12f, 17f)
            close()
        }
    }.build()
}

/** Live audio monitor waveform. */
internal val IcListen: ImageVector by lazy {
    ImageVector.Builder("IcListen", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color(0xFF06B6D4))) {
            moveTo(5f, 10f)
            curveTo(5f, 10f, 6f, 10f, 6f, 12f)
            curveTo(6f, 14f, 7f, 14f, 7f, 14f)
            lineTo(7f, 10f)
            curveTo(7f, 8f, 9f, 8f, 9f, 10f)
            lineTo(9f, 16f)
            curveTo(9f, 16f, 10f, 17f, 10f, 15f)
            lineTo(10f, 7f)
            curveTo(10f, 5f, 13f, 5f, 13f, 7f)
            lineTo(13f, 17f)
            curveTo(13f, 19f, 15f, 19f, 15f, 17f)
            lineTo(15f, 10f)
            curveTo(15f, 8f, 18f, 8f, 18f, 10f)
            lineTo(18f, 14f)
            curveTo(18f, 14f, 19f, 14f, 19f, 12f)
            curveTo(19f, 10f, 20f, 10f, 20f, 10f)
            lineTo(20f, 14f)
            curveTo(20f, 17.87f, 16.87f, 21f, 13f, 21f)
            lineTo(11f, 21f)
            curveTo(7.69f, 21f, 5f, 18.31f, 5f, 15f)
            close()
        }
    }.build()
}

/** Speech bubble with a compact waveform for the immediate audio-question action. */
internal val IcAudioQuestion: ImageVector by lazy {
    ImageVector.Builder("IcAudioQuestion", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color(0xFF8B5CF6))) {
            moveTo(4f, 4f)
            curveTo(2.9f, 4f, 2f, 4.9f, 2f, 6f)
            verticalLineTo(15f)
            curveTo(2f, 16.1f, 2.9f, 17f, 4f, 17f)
            horizontalLineTo(7f)
            verticalLineTo(21f)
            lineTo(12f, 17f)
            horizontalLineTo(20f)
            curveTo(21.1f, 17f, 22f, 16.1f, 22f, 15f)
            verticalLineTo(6f)
            curveTo(22f, 4.9f, 21.1f, 4f, 20f, 4f)
            close()
            moveTo(7f, 10f)
            horizontalLineTo(9f)
            verticalLineTo(13f)
            horizontalLineTo(7f)
            close()
            moveTo(11f, 8f)
            horizontalLineTo(13f)
            verticalLineTo(13f)
            horizontalLineTo(11f)
            close()
            moveTo(15f, 6.5f)
            horizontalLineTo(17f)
            verticalLineTo(13f)
            horizontalLineTo(15f)
            close()
        }
    }.build()
}

/** 图片图标（相册），用于: 图片功能快捷开关 */
internal val IcImage: ImageVector by lazy {
    ImageVector.Builder("IcImage", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color(0xFFA855F7))) {
            moveTo(21f, 19f)
            verticalLineTo(5f)
            curveTo(21f, 3.9f, 20.1f, 3f, 19f, 3f)
            horizontalLineTo(5f)
            curveTo(3.9f, 3f, 3f, 3.9f, 3f, 5f)
            verticalLineTo(19f)
            curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f)
            horizontalLineTo(19f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f)
            close()
            moveTo(8.5f, 13.5f)
            lineToRelative(2.5f, 3.01f)
            lineTo(14.5f, 12f)
            lineToRelative(4.5f, 6f)
            horizontalLineTo(5f)
            lineToRelative(3.5f, -4.5f)
            close()
        }
    }.build()
}

/**
 * Shizuku 官方单色矢量图标（六边形轮廓 + 角色剪影，来源 RikkaApps/Shizuku，Apache 2.0）。
 * 用于: Shizuku「直截」（跳过读屏直接静默截屏）快捷开关，与 VLM 眼睛图标明确区分。
 */
internal val IcDirectShot: ImageVector by lazy {
    ImageVector.Builder("IcDirectShot", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = addPathNodes("M17,3.34l-10,0l-5,8.66l5,8.66l10,0l5,-8.66l-5,-8.66z"),
            fill = SolidColor(Color(0xFF3F51B5)),
            fillAlpha = 0.36f
        )
        addPath(
            pathData = addPathNodes(
                "M16.67,12.53a8.88,8.88 0,0 0,-3.38 0S11,10.93 9.91,11.13A5.75,5.75 0,0 0,7.4 8.44" +
                    "a4.85,4.85 0,0 0,-1.89 2.9,5.62 5.62,0,0,0 -2.76,1.93L7,20.66h7.87" +
                    "a7.85,7.85 0,0 0,0.81 -4.81A3.86,3.86 0,0 0,16.67 12.53Z"
            ),
            fill = SolidColor(Color(0xFF3F51B5)),
            fillAlpha = 1.0f
        )
    }.build()
}
