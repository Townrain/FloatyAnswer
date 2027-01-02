package com.hwb.aianswerer.ui.pages.settings

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.solidCardSurface
import com.hwb.aianswerer.ui.navigation.subTabEntrance
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.Sep
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.LocalThemeRevealController
import com.hwb.aianswerer.ui.theme.RevealTapOriginTracker
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.ThemeManager
import com.hwb.aianswerer.ui.theme.ThemePresets
import com.hwb.aianswerer.ui.theme.ThemeState
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.blend
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.ui.theme.displayFont
import com.hwb.aianswerer.ui.theme.trackRevealTapOrigin
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

private const val APPEARANCE_CARD_SWITCH_MS = 440
private const val APPEARANCE_CARD_FADE_IN_MS = 340
private const val APPEARANCE_CARD_EXIT_MS = 260
private const val APPEARANCE_HEADER_ENTER_MS = 260
private const val APPEARANCE_HEADER_ENTER_DELAY_MS = 90
private const val APPEARANCE_HEADER_EXIT_MS = 120
private const val PRESET_PREVIEW_MORPH_MS = 460
private const val PRESET_PREVIEW_STAGGER_MS = 35
private const val PRESET_PREVIEW_BREATH_DIP = 0.028f
private const val SELECTION_FRAME_MAX_STRETCH = 0.06f
private const val SELECTION_FRAME_STRETCH_KNEE = 6f
private val ThemeCardTransitionEasing = CubicBezierEasing(0.22f, 0f, 0.14f, 1f)

internal data class SelectionFrameRect(
    val left: Float,
    val width: Float
)

/**
 * 计算滑动选中「框框」的水平几何：
 * - 静止时与目标卡片槽位像素级对齐
 * - 滑动途中随速度轻微弹性拉长（最多 +6%），落位时自然收束，且始终钳制在容器边界内
 */
internal fun computeSelectionFrameRect(
    animatedIndex: Float,
    velocitySlotsPerSec: Float,
    count: Int,
    totalWidth: Float,
    gapPx: Float,
    isRtl: Boolean = false
): SelectionFrameRect {
    if (count <= 0 || totalWidth <= 0f) return SelectionFrameRect(0f, 0f)
    val safeGap = gapPx.coerceAtLeast(0f)
    val slotW = ((totalWidth - (count - 1) * safeGap) / count).coerceAtLeast(0f)
    val step = slotW + safeGap
    val visualIndex = if (isRtl) (count - 1) - animatedIndex else animatedIndex
    val centerX = visualIndex * step + slotW * 0.5f
    val speed = abs(velocitySlotsPerSec)
    val stretchFactor = if (speed > 0.01f) {
        SELECTION_FRAME_MAX_STRETCH * (speed / (speed + SELECTION_FRAME_STRETCH_KNEE))
    } else {
        0f
    }
    val frameW = (slotW * (1f + stretchFactor)).coerceAtMost(totalWidth)
    val maxLeft = (totalWidth - frameW).coerceAtLeast(0f)
    val left = (centerX - frameW * 0.5f).coerceIn(0f, maxLeft)
    return SelectionFrameRect(left = left, width = frameW)
}

/** 选中「框框」移动活跃度（0 = 静止落位，1 = 滑动中），用于驱动滑行途中的柔和主色光晕 */
internal fun selectionFrameTravelIntensity(
    animatedIndex: Float,
    targetIndex: Int,
    velocitySlotsPerSec: Float
): Float {
    val fromDist = (abs(targetIndex.toFloat() - animatedIndex) / 0.35f).coerceIn(0f, 1f)
    val fromVel = (abs(velocitySlotsPerSec) / 5f).coerceIn(0f, 1f)
    return maxOf(fromDist, fromVel)
}

/**
 * 切换主题预设时下方外观卡的方向判定：
 * - 向右侧预设切换返回 +1（新卡自右滑入、旧卡向左滑出）
 * - 向左侧预设切换返回 -1（新卡自左滑入、旧卡向右滑出）
 */
internal fun themePresetSlideDirection(fromPresetId: String, toPresetId: String): Int {
    val ordered = ThemePresets.BUILT_IN.keys.toList()
    val fromIdx = ordered.indexOf(ThemePresets.normalizePresetId(fromPresetId))
    val toIdx = ordered.indexOf(ThemePresets.normalizePresetId(toPresetId))
    return when {
        toIdx > fromIdx -> 1
        toIdx < fromIdx -> -1
        else -> 0
    }
}

/** 切深浅色时上方三张主题预览图的左到右微错峰延迟（ms） */
internal fun presetPreviewStaggerDelayMs(index: Int): Int =
    index.coerceAtLeast(0) * PRESET_PREVIEW_STAGGER_MS

/** 切深浅色过程中迷你预览舞台的轻柔呼吸微缩：首尾严格为 1f，中段微收至 0.972f */
internal fun presetPreviewBreathScale(lightMix: Float): Float {
    val m = lightMix.coerceIn(0f, 1f)
    if (m <= 0f || m >= 1f) return 1f
    val dip = sin(PI * m).toFloat().coerceAtLeast(0f)
    return 1f - PRESET_PREVIEW_BREATH_DIP * dip
}

@Composable
internal fun SettingsThemeSegment(
    t: Th,
    pageActive: Boolean,
    onToast: (String) -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val revealController = LocalThemeRevealController.current
    val darkMode = if (isPreview) 0 else ThemeState.darkMode
    val followSystem = darkMode == 0
    val systemIsDark = if (isPreview) !t.isLight else isSystemInDarkTheme()
    // 选中态跟随"目标主题"立即切换：卡片边框和 ✓ 立即落位，与圆形波纹从点击处扩散同步衔接
    val isLightActive = if (isPreview) {
        t.isLight
    } else when (darkMode) {
        1 -> true
        2 -> false
        else -> !systemIsDark
    }
    val supportsPredictiveBack = isPreview || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    val currentPresetId = if (isPreview) ThemePresets.LIQUID_GLASS else ThemeManager.currentPresetId
    val toastFollowSystemOn = stringResource(R.string.theme_toast_follow_system_on)
    val toastManualMode = stringResource(R.string.theme_toast_manual_mode)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2).subTabEntrance(0)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.theme_style_section_title),
                    style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                )
                V19MicroBadge(
                    text = stringResource(R.string.theme_built_in_count, ThemePresets.BUILT_IN.size),
                    t = t,
                    tone = BadgeTone.NEUTRAL
                )
            }

            // 三套内置主题并排预览：选中框框在三张卡片间弹性滑移切换，点选触发全屏圆形波纹；切深浅色时三张迷你舞台按左→右轻错峰柔和渐变
            val builtInPresets = remember { ThemePresets.BUILT_IN.values.toList() }
            val selectedPresetIndex = builtInPresets.indexOfFirst { it.id == currentPresetId }.coerceAtLeast(0)
            SlidingSelectionFrameRow(
                count = builtInPresets.size,
                selectedIndex = selectedPresetIndex,
                cornerRadius = 16.dp,
                gap = 8.dp,
                hostTheme = t
            ) {
                builtInPresets.forEachIndexed { presetIndex, preset ->
                    val presetName = stringResource(preset.displayNameRes)
                    val presetSubtitle = stringResource(preset.subtitleRes)
                    val presetSwitchedToast = stringResource(R.string.theme_toast_switched_preset, presetName)
                    val targetPresetTheme = if (isLightActive) preset.light else preset.dark
                    val previewLightMixState = animateFloatAsState(
                        targetValue = if (isLightActive) 1f else 0f,
                        animationSpec = tween(
                            durationMillis = PRESET_PREVIEW_MORPH_MS,
                            delayMillis = presetPreviewStaggerDelayMs(presetIndex),
                            easing = ThemeCardTransitionEasing
                        ),
                        label = "presetPreviewMorph_${preset.id}"
                    )
                    val animatedPreviewTh = remember(preset.id, previewLightMixState.value) {
                        preset.dark.blend(preset.light, previewLightMixState.value)
                    }
                    val stageBreathProvider = remember(previewLightMixState) {
                        { presetPreviewBreathScale(previewLightMixState.value) }
                    }
                    LiquidGlassModePreviewCard(
                        title = presetName,
                        subtitle = presetSubtitle,
                        previewTh = animatedPreviewTh,
                        selected = preset.id == currentPresetId,
                        hostTheme = t,
                        onSelect = { origin ->
                            if (!isPreview && preset.id != currentPresetId) {
                                val apply = {
                                    ThemeManager.selectPreset(preset.id)
                                    onToast(presetSwitchedToast)
                                }
                                if (revealController != null) {
                                    revealController.switchWithReveal(
                                        originInRoot = origin,
                                        accentColor = targetPresetTheme.p,
                                        applyThemeChange = apply
                                    )
                                } else {
                                    apply()
                                }
                            }
                        },
                        compact = true,
                        drawSelectedBorder = false,
                        stageScale = stageBreathProvider,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            }
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(3).subTabEntrance(1)) {
            AnimatedContent(
                targetState = currentPresetId,
                transitionSpec = {
                    val dir = themePresetSlideDirection(initialState, targetState)
                    // 标题行采用先淡出再纵向微滑淡入（fade-through），避免左对齐文字横向错位重叠或裁切首字
                    val enter = slideInVertically(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_HEADER_ENTER_MS,
                            delayMillis = APPEARANCE_HEADER_ENTER_DELAY_MS,
                            easing = ThemeCardTransitionEasing
                        ),
                        initialOffsetY = { fullHeight -> (fullHeight * 0.35f * if (dir == 0) 1 else dir).toInt() }
                    ) + fadeIn(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_HEADER_ENTER_MS,
                            delayMillis = APPEARANCE_HEADER_ENTER_DELAY_MS,
                            easing = FastOutSlowInEasing
                        )
                    )
                    val exit = slideOutVertically(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_HEADER_EXIT_MS,
                            easing = FastOutSlowInEasing
                        ),
                        targetOffsetY = { fullHeight -> (-fullHeight * 0.30f * if (dir == 0) 1 else dir).toInt() }
                    ) + fadeOut(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_HEADER_EXIT_MS,
                            easing = FastOutSlowInEasing
                        )
                    )
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                label = "appearanceHeaderPresetSwitch"
            ) { presetId ->
                val headerSpec = ThemePresets.spec(presetId)
                val headerSpecName = stringResource(headerSpec.displayNameRes)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.theme_appearance_section_title, headerSpecName),
                        style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    )
                    V19MicroBadge(
                        text = headerSpec.badge,
                        t = t,
                        tone = BadgeTone.ACCENT
                    )
                }
            }

            // 当前主题的亮色 / 暗色两套预览卡片：切主题预设时按方向平滑滑动淡入；切浅/深色走整屏柔和渐变 + 选中框框横向滑移（不触发全屏波纹）
            AnimatedContent(
                targetState = currentPresetId,
                transitionSpec = {
                    val dir = themePresetSlideDirection(initialState, targetState)
                    val enter = slideInHorizontally(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_CARD_SWITCH_MS,
                            easing = ThemeCardTransitionEasing
                        ),
                        initialOffsetX = { fullWidth ->
                            if (dir == 0) 0 else (fullWidth * 0.22f * dir).toInt()
                        }
                    ) + fadeIn(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_CARD_FADE_IN_MS,
                            delayMillis = 40,
                            easing = FastOutSlowInEasing
                        )
                    ) + scaleIn(
                        initialScale = 0.965f,
                        animationSpec = tween(
                            durationMillis = APPEARANCE_CARD_SWITCH_MS,
                            easing = ThemeCardTransitionEasing
                        )
                    )
                    val exit = slideOutHorizontally(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_CARD_EXIT_MS,
                            easing = FastOutSlowInEasing
                        ),
                        targetOffsetX = { fullWidth ->
                            if (dir == 0) 0 else (-fullWidth * 0.18f * dir).toInt()
                        }
                    ) + fadeOut(
                        animationSpec = tween(
                            durationMillis = APPEARANCE_CARD_EXIT_MS,
                            easing = FastOutSlowInEasing
                        )
                    ) + scaleOut(
                        targetScale = 0.97f,
                        animationSpec = tween(
                            durationMillis = APPEARANCE_CARD_EXIT_MS,
                            easing = FastOutSlowInEasing
                        )
                    )
                    (enter togetherWith exit).apply {
                        targetContentZIndex = 1f
                    }.using(SizeTransform(clip = false))
                },
                modifier = Modifier.fillMaxWidth().clipToBounds(),
                label = "appearanceCardsPresetSwitch"
            ) { presetId ->
                val cardSpec = ThemePresets.spec(presetId)
                val cardSpecName = stringResource(cardSpec.displayNameRes)
                val cardToastLight = stringResource(R.string.theme_toast_switched_light, cardSpecName)
                val cardToastDark = stringResource(R.string.theme_toast_switched_dark, cardSpecName)
                SlidingSelectionFrameRow(
                    count = 2,
                    selectedIndex = if (isLightActive) 0 else 1,
                    cornerRadius = 18.dp,
                    gap = 10.dp,
                    hostTheme = t
                ) {
                    LiquidGlassModePreviewCard(
                        title = stringResource(R.string.theme_mode_light),
                        subtitle = stringResource(cardSpec.lightSubtitleRes),
                        previewTh = cardSpec.light,
                        selected = isLightActive,
                        hostTheme = t,
                        drawSelectedBorder = false,
                        onSelect = {
                            if (!isPreview && presetId == currentPresetId) {
                                ThemeState.update(1)
                                onToast(cardToastLight)
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    LiquidGlassModePreviewCard(
                        title = stringResource(R.string.theme_mode_dark),
                        subtitle = stringResource(cardSpec.darkSubtitleRes),
                        previewTh = cardSpec.dark,
                        selected = !isLightActive,
                        hostTheme = t,
                        drawSelectedBorder = false,
                        onSelect = {
                            if (!isPreview && presetId == currentPresetId) {
                                ThemeState.update(2)
                                onToast(cardToastDark)
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Sep(t)
            Spacer(Modifier.height(4.dp))

            SettingsSwitchRow(
                title = stringResource(R.string.theme_follow_system_title),
                subtitle = if (followSystem) {
                    stringResource(R.string.theme_follow_system_on_desc)
                } else {
                    stringResource(
                        if (isLightActive) R.string.theme_follow_system_locked_light
                        else R.string.theme_follow_system_locked_dark
                    )
                },
                checked = followSystem,
                t = t,
                onCheckedChange = { enabled ->
                    if (!isPreview) {
                        ThemeState.update(if (enabled) 0 else if (isLightActive) 1 else 2)
                        onToast(if (enabled) toastFollowSystemOn else toastManualMode)
                    }
                }
            )
        }

        if (supportsPredictiveBack) {
            val handledRevision = remember { mutableIntStateOf(-1) }
            var predictiveBackAnimation by remember {
                mutableStateOf(if (isPreview) true else AppConfig.isPredictiveBackAnimationEnabled())
            }
            SettingsConfigSyncEffect(
                isPreview = isPreview,
                pageActive = pageActive,
                handledRevision = handledRevision
            ) {
                predictiveBackAnimation = AppConfig.isPredictiveBackAnimationEnabled()
            }

            val toastOn = stringResource(R.string.predictive_back_toast_on)
            val toastOff = stringResource(R.string.predictive_back_toast_off)
            V19Card(t = t, modifier = Modifier.tabEntrance(4).subTabEntrance(2)) {
                CardTitleRow(stringResource(R.string.predictive_back_section_title), t)
                SettingsSwitchRow(
                    title = stringResource(R.string.predictive_back_title),
                    subtitle = stringResource(R.string.predictive_back_desc),
                    checked = predictiveBackAnimation,
                    t = t,
                    onCheckedChange = { enabled ->
                        predictiveBackAnimation = enabled
                        if (!isPreview) {
                            AppConfig.savePredictiveBackAnimation(enabled)
                            handledRevision.intValue = ConfigRevision.current
                            onToast(if (enabled) toastOn else toastOff)
                        }
                    }
                )
            }
        }
    }
}

/**
 * 等宽卡片行 + 共享弹性滑动选中「框框」覆盖层：
 * 切换卡片时，2dp 主色高亮边框带轻微速度拉伸与柔和外晕，直接从旧卡片平滑滑移并弹落到新卡片上。
 */
@Composable
private fun SlidingSelectionFrameRow(
    count: Int,
    selectedIndex: Int,
    cornerRadius: Dp,
    gap: Dp,
    hostTheme: Th,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val safeTarget = selectedIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
    val animatedIndex = remember(count) { Animatable(safeTarget.toFloat()) }
    LaunchedEffect(safeTarget) {
        if (animatedIndex.targetValue != safeTarget.toFloat() || abs(animatedIndex.value - safeTarget) > 0.001f) {
            animatedIndex.animateTo(
                targetValue = safeTarget.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = 240f
                )
            )
        }
    }

    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val gapPx = with(density) { gap.toPx() }
    val strokePx = with(density) { 2.dp.toPx() }
    val haloStrokePx = with(density) { 5.dp.toPx() }
    val cornerRadiusPx = with(density) { cornerRadius.toPx() }

    Box(modifier.fillMaxWidth()) {
        V19EqualHeightRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            content = content
        )
        Canvas(Modifier.matchParentSize()) {
            if (count <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
            val cur = animatedIndex.value
            val vel = animatedIndex.velocity
            val rect = computeSelectionFrameRect(
                animatedIndex = cur,
                velocitySlotsPerSec = vel,
                count = count,
                totalWidth = size.width,
                gapPx = gapPx,
                isRtl = isRtl
            )
            if (rect.width <= strokePx || size.height <= strokePx) return@Canvas

            val travel = selectionFrameTravelIntensity(cur, safeTarget, vel)
            val inset = strokePx * 0.5f
            val innerCorner = (cornerRadiusPx - inset).coerceAtLeast(0f)
            val frameTopLeft = Offset(rect.left + inset, inset)
            val frameSize = Size(rect.width - strokePx, size.height - strokePx)

            // 滑行途中在框框周围补一层柔和主色微光与极淡内洗色，静止落位时自然消散为利落 2dp 边框
            if (travel > 0.01f) {
                drawRoundRect(
                    color = hostTheme.p.copy(alpha = 0.07f * travel),
                    topLeft = frameTopLeft,
                    size = frameSize,
                    cornerRadius = CornerRadius(innerCorner)
                )
                drawRoundRect(
                    color = hostTheme.p.copy(alpha = 0.22f * travel),
                    topLeft = frameTopLeft,
                    size = frameSize,
                    cornerRadius = CornerRadius(innerCorner),
                    style = Stroke(width = haloStrokePx)
                )
            }
            drawRoundRect(
                color = hostTheme.p,
                topLeft = frameTopLeft,
                size = frameSize,
                cornerRadius = CornerRadius(innerCorner),
                style = Stroke(width = strokePx)
            )
        }
    }
}

@Composable
private fun LiquidGlassModePreviewCard(
    title: String,
    subtitle: String,
    previewTh: Th,
    selected: Boolean,
    hostTheme: Th,
    onSelect: (Offset?) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    drawSelectedBorder: Boolean = true,
    stageScale: () -> Float = { 1f }
) {
    val outerShape = RoundedCornerShape(if (compact) 16.dp else 18.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val originTracker = remember { RevealTapOriginTracker() }
    val pressed by interactionSource.collectIsPressedAsState()

    // 按压回弹：按下约 90ms 轻缩到 0.955，松手用弹簧回弹（带一点过冲），对应 demo 的 90ms / 340ms
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = if (pressed) {
            tween(durationMillis = 90, easing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f))
        } else {
            spring(dampingRatio = 0.55f, stiffness = 520f)
        },
        label = "lgModeCardPress"
    )
    // 选中态进度（约 240ms）：只负责"选中/取消选中"这一步的过渡，同时驱动预览图由暗到亮。
    // 颜色端点全部直接取正在随主题渐变的 hostTheme，不再用颜色 tween 去追主题动画——
    // 否则边框、标题、圆点会比整屏底色慢半拍（之前感觉"有延迟"的主因）。
    val selState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "lgModeCardSelected"
    )
    val sel = selState.value
    val borderColor = lerp(hostTheme.hairlineBorder(), hostTheme.p, sel)
    val titleColor = lerp(hostTheme.ob, hostTheme.p, sel)
    val indicatorFill = hostTheme.p.copy(alpha = hostTheme.p.alpha * sel)
    val indicatorStroke = hostTheme.osv.copy(alpha = 0.35f * (1f - sel))
    val emphasisProvider = remember(selState) { { selState.value } }

    // 按钮圆点弹入（选中时 0.7 → 1 弹簧放大，约 320ms 带轻微过冲）
    // + 打勾描出（先等圆点填色约 110ms，再沿笔画描出 ✓ 约 300ms；取消选中时 140ms 收回）
    val radioPop = remember { Animatable(1f) }
    val tickProgress = remember { Animatable(if (selected) 1f else 0f) }
    val tickProgressProvider = remember(tickProgress) { { tickProgress.value } }
    val firstPass = remember { booleanArrayOf(true) }
    LaunchedEffect(selected) {
        if (firstPass[0]) {
            // 首次进入页面直接呈现当前选中态，不播放入场动画
            firstPass[0] = false
            radioPop.snapTo(1f)
            tickProgress.snapTo(if (selected) 1f else 0f)
            return@LaunchedEffect
        }
        if (selected) {
            radioPop.snapTo(0.7f)
            launch { radioPop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 600f)) }
            tickProgress.snapTo(0f)
            tickProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 300,
                    delayMillis = 110,
                    easing = CubicBezierEasing(0.35f, 0f, 0.2f, 1f)
                )
            )
        } else {
            radioPop.snapTo(1f)
            tickProgress.animateTo(targetValue = 0f, animationSpec = tween(durationMillis = 140))
        }
    }

    // 卡片底色随调色板一起渐变（浅色 0.70 / 深色 0.78 的透明度也连续过渡）
    val surfaceBg = hostTheme.solidCardSurface().copy(alpha = 0.78f - 0.08f * hostTheme.lightMix)

    Column(
        modifier
            // 落点采样与 selectable 均置于 graphicsLayer 之前，确保按压缩放时命中热区与落点坐标不受缩放偏移
            .trackRevealTapOrigin(originTracker)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = { onSelect(originTracker.resolveOrigin()) }
            )
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(outerShape)
            .background(surfaceBg)
            .border(
                width = if (drawSelectedBorder) androidx.compose.ui.unit.lerp(1.dp, 2.dp, sel) else 1.dp,
                color = if (drawSelectedBorder) borderColor else hostTheme.hairlineBorder(),
                shape = outerShape
            )
            .padding(if (compact) 6.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
    ) {
        val radioBadge: @Composable (Modifier) -> Unit = { badgeMod ->
            val onPrimary = hostTheme.p.contrastOnColor()
            val badgeFill = if (compact) {
                lerp(previewTh.solidCardSurface().copy(alpha = 0.80f), hostTheme.p, sel)
            } else {
                indicatorFill
            }
            val badgeStroke = if (compact) {
                // 紧凑卡圆点叠放在预览顶栏（主色渐变）之上，选中态用高对比外环防止与顶栏融色
                lerp(previewTh.hairlineBorder(), onPrimary.copy(alpha = 0.92f), sel)
            } else {
                indicatorStroke
            }
            Box(
                badgeMod
                    .size(if (compact) 16.dp else 20.dp)
                    .graphicsLayer {
                        scaleX = radioPop.value
                        scaleY = radioPop.value
                    }
                    .clip(CircleShape)
                    .background(badgeFill)
                    .border(1.5.dp, badgeStroke, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                // ✓ 用路径按进度描出，而不是整块淡入；lambda 推迟到 Canvas 绘制阶段读取避免每帧重组卡片
                DrawnCheckTick(
                    progress = tickProgressProvider,
                    color = onPrimary,
                    modifier = Modifier.size(if (compact) 9.5.dp else 12.dp)
                )
            }
        }

        if (compact) {
            // 3 列紧凑卡把选中圆点叠放于预览图右上角，释放下方整行宽度避免 360dp 屏截断主题名
            Box(Modifier.fillMaxWidth()) {
                LiquidGlassMiniPreviewStage(
                    previewTh = previewTh,
                    emphasis = emphasisProvider,
                    stageScale = stageScale,
                    compact = true
                )
                radioBadge(Modifier.align(Alignment.TopEnd).padding(5.dp))
            }
        } else {
            LiquidGlassMiniPreviewStage(
                previewTh = previewTh,
                emphasis = emphasisProvider,
                stageScale = stageScale,
                compact = false
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = if (compact) 0.dp else 4.dp)) {
                Text(
                    text = title,
                    style = DW.LabelMedium.copy(
                        color = titleColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (compact) 12.sp else 13.sp,
                        fontFamily = if (compact) previewTh.displayFont else FontFamily.SansSerif
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = DW.LabelSmall.copy(
                        color = hostTheme.osv,
                        fontSize = if (compact) 9.sp else 9.5.sp,
                        lineHeight = if (compact) 12.sp else 13.sp,
                        letterSpacing = 0.sp
                    ),
                    maxLines = if (compact) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!compact) {
                radioBadge(Modifier)
            }
        }
    }
}

/** 沿笔画描出的 ✓（16 单位坐标盒，路径与 demo 一致：3.8,8.4 → 6.8,11.3 → 12.3,5.2） */
@Composable
private fun DrawnCheckTick(
    progress: () -> Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val p = progress().coerceIn(0f, 1f)
        if (p <= 0f) return@Canvas
        val u = size.minDimension / 16f
        val ax = 3.8f * u; val ay = 8.4f * u
        val bx = 6.8f * u; val by = 11.3f * u
        val cx = 12.3f * u; val cy = 5.2f * u
        val len1 = hypot(bx - ax, by - ay)
        val len2 = hypot(cx - bx, cy - by)
        val dist = p * (len1 + len2)
        val stroke = 2.1f * u
        if (dist <= len1) {
            val k = if (len1 > 0f) dist / len1 else 1f
            drawLine(
                color = color,
                start = Offset(ax, ay),
                end = Offset(ax + (bx - ax) * k, ay + (by - ay) * k),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        } else {
            drawLine(
                color = color,
                start = Offset(ax, ay),
                end = Offset(bx, by),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            val k = if (len2 > 0f) ((dist - len1) / len2).coerceIn(0f, 1f) else 1f
            drawLine(
                color = color,
                start = Offset(bx, by),
                end = Offset(bx + (cx - bx) * k, by + (cy - by) * k),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

/** 主题迷你骨架预览：背景光晕 + 卡片表面 + 主色标题条，全部取自预览主题的调色板与材质 token */
@Composable
private fun LiquidGlassMiniPreviewStage(
    previewTh: Th,
    emphasis: () -> Float = { 1f },
    stageScale: () -> Float = { 1f },
    compact: Boolean = false
) {
    val stageShape = RoundedCornerShape(if (compact) 11.dp else 13.dp)
    val linePrimary = previewTh.ob.copy(alpha = 0.30f)
    val lineSecondary = previewTh.ob.copy(alpha = 0.14f)
    val ch = previewTh.ch

    Box(
        Modifier
            .fillMaxWidth()
            .height(if (compact) 92.dp else 126.dp)
            .graphicsLayer {
                val s = stageScale()
                scaleX = s
                scaleY = s
            }
            .clip(stageShape)
            // 未选中时轻微压暗 + 去饱和，选中过程中由暗到亮（推迟到绘制阶段读取，避免每帧重组预览子树）
            .drawWithContent {
                drawContent()
                val dim = 1f - emphasis().coerceIn(0f, 1f)
                if (dim > 0.001f) {
                    drawRect(Color(0xFF808080), alpha = dim * 0.08f, blendMode = BlendMode.Saturation)
                    drawRect(Color.Black, alpha = dim * 0.07f)
                }
            }
            .drawBehind {
                if (size.width <= 0f || size.height <= 0f) return@drawBehind
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(previewTh.bg1, previewTh.bg3, previewTh.bg5),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )
                )
                val maxDim = size.maxDimension.coerceAtLeast(1f)
                if (ch.o1.alpha > 0.001f || ch.o1m.alpha > 0.001f) {
                    val r1 = maxDim * 0.72f
                    val c1 = Offset(size.width * 0.80f, size.height * 0.24f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(ch.o1, ch.o1m, Color.Transparent),
                            center = c1,
                            radius = r1
                        ),
                        radius = r1,
                        center = c1
                    )
                }
                // 左下角光晕优先取主题底部光晕 o3（避免 LinearDark 的极淡顶部白光 o2 掩盖左下靛紫光晕）
                val secondOrb = if (ch.o3.alpha > 0.001f) ch.o3 else ch.o2
                if (secondOrb.alpha > 0.001f) {
                    val r2 = maxDim * 0.55f
                    val c2 = Offset(size.width * 0.22f, size.height * 0.75f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(secondOrb, Color.Transparent),
                            center = c2,
                            radius = r2
                        ),
                        radius = r2,
                        center = c2
                    )
                }
            }
            .border(0.75.dp, previewTh.gb, stageShape)
            .padding(if (compact) 6.dp else 8.dp)
    ) {
        val headerShape = RoundedCornerShape(if (compact) 7.dp else 9.dp)
        val hasRimOnP = ch.rimOnP.alpha > 0.001f
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 6.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(if (compact) 18.dp else 26.dp)
                    .clip(headerShape)
                    .background(Brush.linearGradient(listOf(previewTh.p, previewTh.pe)))
                    .then(if (hasRimOnP) Modifier.border(0.75.dp, ch.rimOnP, headerShape) else Modifier)
                    .padding(horizontal = if (compact) 5.dp else 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val onP = previewTh.p.contrastOnColor()
                Box(Modifier.width(if (compact) 28.dp else 46.dp).height(if (compact) 3.5.dp else 4.5.dp).clip(CircleShape).background(onP.copy(alpha = 0.90f)))
                // 紧凑卡右上角叠放选中圆点，省略顶栏右侧装饰胶囊避免两者重叠
                if (!compact) {
                    Box(Modifier.width(16.dp).height(8.dp).clip(CircleShape).background(onP.copy(alpha = 0.28f)))
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(if (compact) 8.dp else 10.dp))
                    .background(Brush.verticalGradient(listOf(previewTh.gt, previewTh.gdp)))
                    .border(1.dp, previewTh.gb, RoundedCornerShape(if (compact) 8.dp else 10.dp))
                    .padding(horizontal = if (compact) 5.dp else 7.dp, vertical = if (compact) 5.dp else 6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.width(if (compact) 30.dp else 48.dp).height(4.dp).clip(CircleShape).background(linePrimary))
                        Box(Modifier.width(if (compact) 20.dp else 32.dp).height(3.dp).clip(CircleShape).background(lineSecondary))
                    }
                    Box(
                        Modifier
                            .size(if (compact) 9.dp else 12.dp)
                            .clip(CircleShape)
                            .background(previewTh.p.copy(alpha = 0.85f))
                            .then(if (hasRimOnP) Modifier.border(0.75.dp, ch.rimOnP, CircleShape) else Modifier)
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, ch.shn, previewTh.p.copy(alpha = 0.35f), ch.iri, Color.Transparent)
                            )
                        )
                )
                Box(Modifier.width(if (compact) 26.dp else 40.dp).height(3.5.dp).clip(CircleShape).background(lineSecondary))
            }

            if (!compact) Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .fillMaxWidth(0.74f)
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(previewTh.gt)
                    .border(0.75.dp, previewTh.gb, CircleShape)
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(Modifier.width(18.dp).height(6.dp).clip(CircleShape).background(previewTh.p.copy(alpha = 0.35f)))
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun SettingsThemeSegmentLightPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(16.dp)) {
            SettingsThemeSegment(t = t, pageActive = true, onToast = {})
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun SettingsThemeSegmentDarkPreview() {
    Themed(DH) { t ->
        Box(Modifier.background(t.bg1).padding(16.dp)) {
            SettingsThemeSegment(t = t, pageActive = true, onToast = {})
        }
    }
}
