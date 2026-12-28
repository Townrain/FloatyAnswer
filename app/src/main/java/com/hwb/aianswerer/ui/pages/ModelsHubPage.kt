package com.hwb.aianswerer.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SelectionTile
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.components.V19VersionPill
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed

private enum class ModelsRouteSheet { LLM, VLM }

/**
 * 「模型」一级页（阶段 1）：
 * 顶部展示当前生效的 LLM / VLM 路由与快速切换弹窗，下方汇总已启用厂商状态并提供进入完整厂商与模型目录管理的入口。
 */
@Composable
fun ModelsHubPage(
    t: Th,
    onModelsClick: () -> Unit,
    bottomInset: Dp = 0.dp
) {
    val isPreview = LocalInspectionMode.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val pageActive = LocalTabPageActive.current
    val configRevision = if (pageActive) ConfigRevision.current else 0

    var resumeVersion by remember { mutableIntStateOf(0) }
    var llmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getModelName()) }
    var vlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getVisionModelName()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    var routeSheet by remember { mutableStateOf<ModelsRouteSheet?>(null) }

    LaunchedEffect(pageActive, configRevision, resumeVersion) {
        if (!pageActive) {
            routeSheet = null
            return@LaunchedEffect
        }
        if (isPreview) return@LaunchedEffect
        llmModel = AppConfig.getModelName()
        vlmModel = AppConfig.getVisionModelName()
        visionEnabled = AppConfig.isVisionEnabled()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeVersion++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val enabledProviders: List<LocalProviderConfig> = remember(resumeVersion, pageActive) {
        if (isPreview) emptyList() else ProviderStorage.getEnabledProvidersFromUserConfigs()
    }
    val allModels = remember(enabledProviders, isPreview) {
        if (isPreview) listOf("deepseek-flash" to "DeepSeek", "gemini-2.5-flash" to "Google Gemini")
        else enabledProviders.flatMap { p ->
            p.selectedModels.filter { it.isNotBlank() }.map { it to p.name }
        }.distinctBy { it.first }
    }
    val visionModels = remember(allModels, isPreview) {
        if (isPreview) allModels
        else allModels.filter { ModelCapabilityChecker.isVisionModel(it.first) }
    }

    val activeLlm = allModels.firstOrNull { it.first == llmModel } ?: allModels.firstOrNull()
    val activeVlm = if (!visionEnabled) null else visionModels.firstOrNull { it.first == vlmModel } ?: visionModels.firstOrNull()
    val sameDirect = activeLlm != null && activeVlm != null && activeLlm.first == activeVlm.first

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 62.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 6.dp

    Box(Modifier.fillMaxSize()) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .collapsingTopBarNestedScroll(topBarState)
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding, start = 16.dp, end = 16.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── 1. Current Active Routing Card ──
                V19Card(t = t, modifier = Modifier.tabEntrance(1)) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("当前生效路由", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp))
                            if (sameDirect) V19MicroBadge("同模型直答", t, tone = BadgeTone.OK)
                        }
                        Text(
                            "管理厂商 ›",
                            style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp),
                            modifier = Modifier.clickable(onClick = onModelsClick)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        V19SelectionTile(
                            topLabel = "主推理 LLM",
                            value = activeLlm?.first ?: "未配置",
                            subtitle = activeLlm?.second ?: "请先启用厂商并选模型",
                            t = t,
                            onClick = {
                                if (allModels.isEmpty()) onModelsClick() else routeSheet = ModelsRouteSheet.LLM
                            },
                            modifier = Modifier.weight(1f)
                        )
                        V19SelectionTile(
                            topLabel = "视觉 VLM",
                            value = activeVlm?.first ?: "已关闭",
                            subtitle = activeVlm?.second ?: "仅本地 OCR",
                            t = t,
                            onClick = {
                                if (visionModels.isEmpty()) onModelsClick() else routeSheet = ModelsRouteSheet.VLM
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // ── 2. Full Provider & Catalog Manager Entry ──
                V19Card(
                    t = t,
                    modifier = Modifier.tabEntrance(2).clickable(onClick = onModelsClick)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.p.copy(alpha = if (t.isLight) 0.13f else 0.20f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(LocalIcons.Vision, contentDescription = null, tint = t.p, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("模型厂商与目录管理", style = DW.TitleMedium.copy(color = t.ob, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "配置 API Key、自定义厂商、拉取远端模型与单模型参数",
                                style = DW.BodySmall.copy(color = t.osv, fontSize = 11.5.sp)
                            )
                        }
                        Text("›", style = DW.TitleLarge.copy(color = t.p))
                    }
                }

                // ── 3. Enabled Providers Overview ──
                Column(
                    Modifier.fillMaxWidth().tabEntrance(3),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "已启用厂商 (${enabledProviders.size})",
                        style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.Bold, fontSize = 11.5.sp),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    if (enabledProviders.isEmpty()) {
                        V19Card(t = t, contentPadding = 14.dp) {
                            Text(
                                "当前尚未启用任何模型厂商。点击上方「模型厂商与目录管理」选择 DeepSeek、Gemini、OpenAI 或本地 Ollama 并填入密钥。",
                                style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp, lineHeight = 18.sp)
                            )
                        }
                    } else {
                        enabledProviders.forEach { p ->
                            val hasKey = p.apiKey.isNotBlank() || p.type.equals("ollama", ignoreCase = true)
                            V19Card(
                                t = t,
                                cornerRadius = 17.dp,
                                contentPadding = 12.dp,
                                modifier = Modifier.clickable(onClick = onModelsClick)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(t.p),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            p.name.take(1).uppercase(),
                                            style = DW.LabelLarge.copy(color = Color.White, fontWeight = FontWeight.Bold)
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                p.name,
                                                style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            V19MicroBadge(p.type.uppercase(), t)
                                            V19MicroBadge(
                                                text = if (hasKey) "已就绪" else "缺 Key",
                                                t = t,
                                                tone = if (hasKey) BadgeTone.OK else BadgeTone.WARN
                                            )
                                        }
                                        Text(
                                            "${p.selectedModels.size} 个已选模型 · 点击配置",
                                            style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                                        )
                                    }
                                    Text("›", style = DW.TitleMedium.copy(color = t.osv))
                                }
                            }
                        }
                    }
                }
            }
        }

        CollapsingTopAppBar(
            t = t,
            title = "模型",
            subtitle = "管理答题模型路由与厂商配置",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f),
            trailingAction = { V19VersionPill("v${BuildConfig.VERSION_NAME}", t) }
        )

        when (routeSheet) {
            ModelsRouteSheet.LLM -> {
                V19SheetDialog(title = "切换主推理模型 (LLM)", t = t, onDismiss = { routeSheet = null }) {
                    allModels.forEach { (mid, providerName) ->
                        SheetChoiceRow(
                            title = mid,
                            subtitle = providerName,
                            selected = mid == activeLlm?.first,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                llmModel = mid
                                if (!isPreview) AppConfig.saveModelName(mid)
                                routeSheet = null
                            }
                        )
                    }
                }
            }
            ModelsRouteSheet.VLM -> {
                V19SheetDialog(title = "切换视觉模型 (VLM)", t = t, onDismiss = { routeSheet = null }) {
                    SheetChoiceRow(
                        title = "关闭视觉模型",
                        subtitle = "仅使用本地 OCR",
                        selected = !visionEnabled,
                        monoTitle = false,
                        t = t,
                        onClick = {
                            visionEnabled = false
                            if (!isPreview) AppConfig.saveVisionEnabled(false)
                            routeSheet = null
                        }
                    )
                    visionModels.forEach { (mid, providerName) ->
                        SheetChoiceRow(
                            title = mid,
                            subtitle = providerName,
                            selected = visionEnabled && mid == activeVlm?.first,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                vlmModel = mid
                                visionEnabled = true
                                if (!isPreview) {
                                    AppConfig.saveVisionModelName(mid)
                                    AppConfig.saveVisionEnabled(true)
                                }
                                routeSheet = null
                            }
                        )
                    }
                }
            }
            null -> Unit
        }
    }
}

@Preview(name = "模型入口 v1.9 — 浅色", widthDp = 390, heightDp = 760, showBackground = true)
@Composable
private fun ModelsHubLightPreview() {
    Themed(LH) { t -> ModelsHubPage(t, onModelsClick = {}) }
}

@Preview(name = "模型入口 v1.9 — 深色", widthDp = 390, heightDp = 760, showBackground = true)
@Composable
private fun ModelsHubDarkPreview() {
    Themed(DH) { t -> ModelsHubPage(t, onModelsClick = {}) }
}
