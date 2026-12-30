package com.hwb.aianswerer.ui.pages.settings

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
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
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.ThemePresets
import com.hwb.aianswerer.ui.theme.ThemeState
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import kotlinx.coroutines.launch
import kotlin.math.hypot

@Composable
internal fun SettingsThemeSegment(
    t: Th,
    pageActive: Boolean,
    onToast: (String) -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val darkMode = if (isPreview) 0 else ThemeState.darkMode
    val followSystem = darkMode == 0
    // 选中态跟随"目标主题"立即切换：颜色还在渐变途中，卡片边框和 ✓ 就已经落到新卡片上
    val isLightActive = if (isPreview) {
        t.isLight
    } else when (darkMode) {
        1 -> true
        2 -> false
        else -> !isSystemInDarkTheme()
    }
    val supportsPredictiveBack = isPreview || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2).subTabEntrance(0)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "液态玻璃外观",
                    style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                )
                V19MicroBadge(
                    text = "Liquid Glass",
                    t = t,
                    tone = BadgeTone.ACCENT
                )
            }

            // 亮色 / 暗色两套静态光学预览卡片，点选即可直接切换
            V19EqualHeightRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidGlassModePreviewCard(
                    title = "浅色",
                    subtitle = "透亮白玻 · 冰蓝柔光",
                    previewTh = ThemePresets.LiquidGlassLight,
                    selected = isLightActive,
                    hostTheme = t,
                    onSelect = {
                        if (!isPreview) {
                            ThemeState.update(1)
                            onToast("已切换至浅色液态玻璃")
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                LiquidGlassModePreviewCard(
                    title = "深色",
                    subtitle = "深海晶玻 · 渊蓝柔光",
                    previewTh = ThemePresets.LiquidGlassDark,
                    selected = !isLightActive,
                    hostTheme = t,
                    onSelect = {
                        if (!isPreview) {
                            ThemeState.update(2)
                            onToast("已切换至深色液态玻璃")
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            Spacer(Modifier.height(14.dp))
            Sep(t)
            Spacer(Modifier.height(4.dp))

            SettingsSwitchRow(
                title = "跟随系统深浅色",
                subtitle = if (followSystem) {
                    "已开启：随系统深色模式自动切换浅色/深色液态玻璃"
                } else {
                    "已手动锁定为${if (isLightActive) "浅色" else "深色"}外观"
                },
                checked = followSystem,
                t = t,
                onCheckedChange = { enabled ->
                    if (!isPreview) {
                        ThemeState.update(if (enabled) 0 else if (isLightActive) 1 else 2)
                        onToast(if (enabled) "已开启跟随系统" else "已切换为手动模式")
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
            V19Card(t = t, modifier = Modifier.tabEntrance(3).subTabEntrance(1)) {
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

@Composable
private fun LiquidGlassModePreviewCard(
    title: String,
    subtitle: String,
    previewTh: Th,
    selected: Boolean,
    hostTheme: Th,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val outerShape = RoundedCornerShape(18.dp)
    val interactionSource = remember { MutableInteractionSource() }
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
            // selectable 置于 graphicsLayer 之前，确保按压缩放时命中热区不缩小
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = onSelect
            )
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(outerShape)
            .background(surfaceBg)
            .border(
                width = androidx.compose.ui.unit.lerp(1.dp, 2.dp, sel),
                color = borderColor,
                shape = outerShape
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LiquidGlassMiniPreviewStage(previewTh = previewTh, emphasis = emphasisProvider)

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(
                    text = title,
                    style = DW.LabelMedium.copy(
                        color = titleColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = DW.LabelSmall.copy(
                        color = hostTheme.osv,
                        fontSize = 9.5.sp,
                        lineHeight = 13.sp,
                        letterSpacing = 0.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        scaleX = radioPop.value
                        scaleY = radioPop.value
                    }
                    .clip(CircleShape)
                    .background(indicatorFill)
                    .border(1.5.dp, indicatorStroke, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                // ✓ 用路径按进度描出，而不是整块淡入；lambda 推迟到 Canvas 绘制阶段读取避免每帧重组卡片
                DrawnCheckTick(
                    progress = tickProgressProvider,
                    color = hostTheme.p.contrastOnColor(),
                    modifier = Modifier.size(12.dp)
                )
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

/** 液态玻璃迷你骨架预览：静态光学柔光底板 + 亮白/深海磨砂玻璃 + 1px 镜面高光边 */
@Composable
private fun LiquidGlassMiniPreviewStage(previewTh: Th, emphasis: () -> Float = { 1f }) {
    val stageShape = RoundedCornerShape(13.dp)
    val linePrimary = previewTh.ob.copy(alpha = 0.30f)
    val lineSecondary = previewTh.ob.copy(alpha = 0.14f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(126.dp)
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
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(previewTh.bg1, previewTh.bg3, previewTh.bg5),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = if (previewTh.isLight) {
                            listOf(Color(0xBB6EA2E0), Color(0x40B5D5F6), Color.Transparent)
                        } else {
                            listOf(Color(0xAA3A6699), Color(0x38152C4C), Color.Transparent)
                        },
                        center = Offset(size.width * 0.80f, size.height * 0.24f),
                        radius = size.maxDimension * 0.72f
                    ),
                    radius = size.maxDimension * 0.72f,
                    center = Offset(size.width * 0.80f, size.height * 0.24f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = if (previewTh.isLight) {
                            listOf(Color(0xCCFFFFFF), Color.Transparent)
                        } else {
                            listOf(Color(0x456BB8FF), Color.Transparent)
                        },
                        center = Offset(size.width * 0.22f, size.height * 0.75f),
                        radius = size.maxDimension * 0.55f
                    ),
                    radius = size.maxDimension * 0.55f,
                    center = Offset(size.width * 0.22f, size.height * 0.75f)
                )
            }
            .border(0.75.dp, previewTh.gb, stageShape)
            .padding(8.dp)
    ) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Brush.linearGradient(listOf(previewTh.p, previewTh.pe)))
                    .border(0.75.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(9.dp))
                    .padding(horizontal = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(46.dp).height(4.5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.90f)))
                Box(Modifier.width(16.dp).height(8.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.28f)))
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.verticalGradient(listOf(previewTh.gt, previewTh.gdp)))
                    .border(1.dp, previewTh.gb, RoundedCornerShape(10.dp))
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.width(48.dp).height(4.dp).clip(CircleShape).background(linePrimary))
                        Box(Modifier.width(32.dp).height(3.dp).clip(CircleShape).background(lineSecondary))
                    }
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(previewTh.p.copy(alpha = 0.85f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, previewTh.p.copy(alpha = 0.35f), Color.White.copy(alpha = 0.8f), Color.Transparent)
                            )
                        )
                )
                Box(Modifier.width(40.dp).height(3.5.dp).clip(CircleShape).background(lineSecondary))
            }

            Box(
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
