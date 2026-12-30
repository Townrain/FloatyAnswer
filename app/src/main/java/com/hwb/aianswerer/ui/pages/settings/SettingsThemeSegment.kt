package com.hwb.aianswerer.ui.pages.settings

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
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

@Composable
internal fun SettingsThemeSegment(
    t: Th,
    pageActive: Boolean,
    onToast: (String) -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val darkMode = if (isPreview) 0 else ThemeState.darkMode
    val followSystem = darkMode == 0
    val isLightActive = t.isLight
    val supportsPredictiveBack = isPreview || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2)) {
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
            V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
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
    val borderColor by animateColorAsState(
        targetValue = if (selected) hostTheme.p else hostTheme.hairlineBorder(),
        animationSpec = tween(200),
        label = "lgModeCardBorder"
    )
    val surfaceBg = hostTheme.solidCardSurface().copy(alpha = if (hostTheme.isLight) 0.70f else 0.78f)

    Column(
        modifier
            .clip(outerShape)
            .background(surfaceBg)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = outerShape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onSelect
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LiquidGlassMiniPreviewStage(previewTh = previewTh)

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(
                    text = title,
                    style = DW.LabelMedium.copy(
                        color = if (selected) hostTheme.p else hostTheme.ob,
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
                    .clip(CircleShape)
                    .background(if (selected) hostTheme.p else Color.Transparent)
                    .border(
                        width = if (selected) 0.dp else 1.5.dp,
                        color = if (selected) Color.Transparent else hostTheme.osv.copy(alpha = 0.35f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Text(
                        text = "✓",
                        style = DW.LabelSmall.copy(
                            color = hostTheme.p.contrastOnColor(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }
}

/** 液态玻璃迷你骨架预览：静态光学柔光底板 + 亮白/深海磨砂玻璃 + 1px 镜面高光边 */
@Composable
private fun LiquidGlassMiniPreviewStage(previewTh: Th) {
    val stageShape = RoundedCornerShape(13.dp)
    val linePrimary = previewTh.ob.copy(alpha = 0.30f)
    val lineSecondary = previewTh.ob.copy(alpha = 0.14f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(126.dp)
            .clip(stageShape)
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
