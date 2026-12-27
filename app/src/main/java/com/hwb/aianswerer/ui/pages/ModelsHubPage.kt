package com.hwb.aianswerer.ui.pages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.CardR
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed

/**
 * “模型”一级页：模型厂商设置与联网搜索设置已从“设置”页解耦，
 * 作为两个独立入口放在这里。
 */
@Composable
fun ModelsHubPage(
    t: Th,
    onModelsClick: () -> Unit,
    onWebSearchClick: () -> Unit,
    bottomInset: Dp = 0.dp
) {
    val bgGradient = Brush.linearGradient(
        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
        start = Offset(0f, 0f),
        end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
    )
    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 66.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 12.dp
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop).background(bgGradient)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .collapsingTopBarNestedScroll(topBarState)
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding, bottom = bottomInset + 40.dp)
            ) {
                ModelsHubEntry(
                    t = t,
                    icon = LocalIcons.Vision,
                    title = "模型厂商",
                    subtitle = "配置 API Key、模型与目录同步",
                    onClick = onModelsClick,
                    modifier = Modifier.tabEntrance(1)
                )
                Spacer(Modifier.height(12.dp))
                ModelsHubEntry(
                    t = t,
                    icon = LocalIcons.Globe,
                    title = "联网搜索",
                    subtitle = "配置 Tavily、智谱、Bocha 等搜索服务",
                    onClick = onWebSearchClick,
                    modifier = Modifier.tabEntrance(2)
                )
            }
        }
        CollapsingTopAppBar(
            t = t,
            title = "模型",
            subtitle = "管理答题模型与联网搜索服务",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f).tabEntrance(0)
        )
    }
}

@Composable
private fun ModelsHubEntry(
    t: Th,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed) {
        if (pressed) scale.snapTo(0.97f)
        else scale.animateTo(1f, spring(dampingRatio = 0.15f, stiffness = 500f))
    }
    val shape = RoundedCornerShape(CardR)
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .scale(scale.value)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(t.gt, t.gdp), endY = Float.POSITIVE_INFINITY))
            .border(1.dp, t.gb, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.p.copy(alpha = if (t.isLight) 0.12f else 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = t.p, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = DW.TitleMedium.copy(color = t.ob))
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = DW.BodySmall.copy(color = t.osv))
            }
            Spacer(Modifier.width(8.dp))
            Text("›", style = DW.TitleLarge.copy(color = t.osv))
        }
    }
}

@Preview(name = "模型入口 — 浅色", widthDp = 360, heightDp = 520, showBackground = true)
@Composable
private fun ModelsHubLightPreview() {
    Themed(LH) { t -> ModelsHubPage(t, onModelsClick = {}, onWebSearchClick = {}) }
}

@Preview(name = "模型入口 — 深色", widthDp = 360, heightDp = 520, showBackground = true)
@Composable
private fun ModelsHubDarkPreview() {
    Themed(DH) { t -> ModelsHubPage(t, onModelsClick = {}, onWebSearchClick = {}) }
}
