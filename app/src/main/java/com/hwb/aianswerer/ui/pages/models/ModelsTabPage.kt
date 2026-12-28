package com.hwb.aianswerer.ui.pages.models

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.ProviderCatalogPolicy
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ProviderSyncManager
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SelectionTile
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.V19VersionPill
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.PageBackground
import com.hwb.aianswerer.ui.pages.SheetChoiceRow
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import kotlinx.coroutines.launch

private enum class ModelsScope { ENABLED, CATALOG }
private enum class ModelsRouteSheet { LLM, VLM }

private data class RoutableModel(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val isVision: Boolean
)

/**
 * 纯过滤函数：支持按「已启用 / 厂商库」筛选，以及按厂商名、厂商 ID 或模型 ID 模糊检索（便于单测）。
 */
internal fun filterProviderStates(
    providers: List<ProviderState>,
    enabledOnly: Boolean,
    query: String
): List<ProviderState> {
    val q = query.trim()
    return providers.filter { ps ->
        if (enabledOnly && !ps.enabled) return@filter false
        if (q.isEmpty()) return@filter true
        ps.def.name.contains(q, ignoreCase = true) ||
            ps.def.id.contains(q, ignoreCase = true) ||
            ps.selectedModels.any { it.contains(q, ignoreCase = true) } ||
            ps.def.availableModels.any { it.contains(q, ignoreCase = true) }
    }
}

/**
 * 「模型」一级页（v1.9 阶段 2 完整内嵌版）：
 * - 顶部生效路由（LLM / VLM 快切 + 同模型直答标 + 在线同步目录）
 * - 「已启用 / 厂商库」分段 + 厂商/模型搜索栏
 * - Keyed LazyColumn 展示全部 69+ 厂商，支持行内开关启停与点击进入全屏二级详情页
 * - 底部支持新建自定义厂商并直接进入配置
 */
@Composable
fun ModelsTabPage(
    t: Th,
    onOpenProviderDetail: (providerId: String) -> Unit,
    bottomInset: Dp = 0.dp
) {
    val isPreview = LocalInspectionMode.current
    val scope = rememberCoroutineScope()
    val pageActive = LocalTabPageActive.current
    val configRevision = if (pageActive) ConfigRevision.current else 0

    val providers = remember {
        val initial = if (isPreview) previewProviderStates() else buildInitialProviders()
        mutableStateListOf(*initial.toTypedArray())
    }
    var catalogMeta by remember {
        mutableStateOf(
            if (isPreview) previewCatalogMeta()
            else try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
        )
    }
    var catalogSync by remember { mutableStateOf<CatalogSyncState>(CatalogSyncState.Idle) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var scopeFilter by rememberSaveable {
        mutableStateOf(
            if (providers.any { it.enabled }) ModelsScope.ENABLED else ModelsScope.CATALOG
        )
    }
    var routeSheet by remember { mutableStateOf<ModelsRouteSheet?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }

    var llmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getModelName()) }
    var llmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getLlmProviderId()) }
    var vlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getVisionModelName()) }
    var vlmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getVlmProviderId()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }

    fun reloadFromStorage() {
        if (isPreview) return
        val refreshed = buildInitialProviders()
        providers.clear()
        providers.addAll(refreshed)
        catalogMeta = try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
        llmModel = AppConfig.getModelName()
        llmProviderId = AppConfig.getLlmProviderId()
        vlmModel = AppConfig.getVisionModelName()
        vlmProviderId = AppConfig.getVlmProviderId()
        visionEnabled = AppConfig.isVisionEnabled()
    }

    LaunchedEffect(pageActive, configRevision) {
        if (!pageActive) {
            routeSheet = null
            showAddProviderDialog = false
            return@LaunchedEffect
        }
        reloadFromStorage()
    }

    val providerSnapshot = providers.toList()
    val enabledCount = remember(providerSnapshot) { providerSnapshot.count { it.enabled } }
    val filtered = remember(providerSnapshot, scopeFilter, searchQuery) {
        filterProviderStates(
            providers = providerSnapshot,
            enabledOnly = scopeFilter == ModelsScope.ENABLED,
            query = searchQuery
        )
    }

    val allRoutableModels = remember(providerSnapshot, isPreview) {
        providerSnapshot
            .filter { it.enabled }
            .flatMap { ps ->
                ps.selectedModels.filter { it.isNotBlank() }.map { mid ->
                    val cfg = ps.modelConfigs[mid]
                    val isVis = cfg?.inputModalities?.takeIf { it.isNotEmpty() }
                        ?.any { it.equals("image", ignoreCase = true) }
                        ?: ModelCapabilityChecker.isVisionModel(mid)
                    RoutableModel(
                        providerId = ps.def.id,
                        providerName = ps.def.name,
                        modelId = mid,
                        isVision = isVis
                    )
                }
            }
            .distinctBy { it.providerId to it.modelId }
    }
    val visionRoutableModels = remember(allRoutableModels) { allRoutableModels.filter { it.isVision } }

    val activeLlm = allRoutableModels.firstOrNull {
        it.modelId == llmModel && (llmProviderId.isBlank() || it.providerId == llmProviderId)
    } ?: allRoutableModels.firstOrNull { it.modelId == llmModel } ?: allRoutableModels.firstOrNull()

    val activeVlm = if (!visionEnabled || visionRoutableModels.isEmpty()) null
    else visionRoutableModels.firstOrNull {
        it.modelId == vlmModel && (vlmProviderId.isBlank() || it.providerId == vlmProviderId)
    } ?: visionRoutableModels.firstOrNull { it.modelId == vlmModel } ?: visionRoutableModels.firstOrNull()

    val sameDirect = activeLlm != null && activeVlm != null &&
        activeLlm.modelId == activeVlm.modelId && activeLlm.providerId == activeVlm.providerId

    val listState = rememberLazyListState()
    val dummyScroll = androidx.compose.foundation.rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(dummyScroll, estimatedLargeTitleHeight = 62.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 6.dp

    LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            topBarState.syncWithScrollPosition(1)
        }
    }

    Box(Modifier.fillMaxSize()) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .collapsingTopBarNestedScroll(topBarState),
                contentPadding = PaddingValues(
                    top = contentTopPadding,
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 32.dp + bottomInset
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // ── 1. Current Active Routing + Catalog Sync ──
                item(key = "routing_card") {
                    V19Card(t = t, modifier = Modifier.tabEntrance(1)) {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "当前生效路由",
                                    style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                )
                                if (sameDirect) V19MicroBadge("同模型直答", t, tone = BadgeTone.OK)
                            }
                            val isSyncing = catalogSync is CatalogSyncState.Checking
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(t.subtleSurface())
                                    .border(1.dp, t.hairlineBorder(), RoundedCornerShape(10.dp))
                                    .clickable(enabled = !isSyncing && !isPreview) {
                                        catalogSync = CatalogSyncState.Checking
                                        scope.launch {
                                            val result = ProviderSyncManager.syncCatalog()
                                            if (result.success) {
                                                ModelCapabilityChecker.invalidateCache()
                                                reloadFromStorage()
                                                catalogSync = CatalogSyncState.Success(
                                                    alreadyUpToDate = result.alreadyUpToDate,
                                                    visionCount = result.visionCount,
                                                    totalCount = result.totalCount,
                                                    languageCount = result.languageCount,
                                                    providerCount = result.providerCount,
                                                    newProviderCount = result.newProviderCount,
                                                    newModelCount = result.newModelCount
                                                )
                                            } else {
                                                catalogSync = CatalogSyncState.Fail(result.message)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isSyncing) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = t.p)
                                    Text("同步中", style = DW.LabelSmall.copy(color = t.p, fontSize = 11.sp))
                                } else {
                                    Text("↻ 同步目录", style = DW.LabelSmall.copy(color = t.ob, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
                                }
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            V19SelectionTile(
                                topLabel = "主推理 LLM",
                                value = activeLlm?.modelId ?: "未配置",
                                subtitle = activeLlm?.providerName ?: "请启用厂商并选模型",
                                t = t,
                                onClick = {
                                    if (allRoutableModels.isNotEmpty()) routeSheet = ModelsRouteSheet.LLM
                                    else scopeFilter = ModelsScope.CATALOG
                                },
                                modifier = Modifier.weight(1f)
                            )
                            V19SelectionTile(
                                topLabel = "视觉 VLM",
                                value = activeVlm?.modelId ?: "已关闭",
                                subtitle = activeVlm?.providerName ?: "仅本地 OCR",
                                t = t,
                                onClick = {
                                    if (visionRoutableModels.isNotEmpty()) routeSheet = ModelsRouteSheet.VLM
                                    else scopeFilter = ModelsScope.CATALOG
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        when (val st = catalogSync) {
                            is CatalogSyncState.Success -> {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = if (st.alreadyUpToDate) {
                                        "✓ 已是最新目录（${st.providerCount} 厂商 / ${st.totalCount} 模型）"
                                    } else {
                                        "✓ 同步完成：共 ${st.providerCount} 厂商 / ${st.totalCount} 模型"
                                    },
                                    style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.sp)
                                )
                            }
                            is CatalogSyncState.Fail -> {
                                Spacer(Modifier.height(8.dp))
                                Text("✕ 目录同步失败：${st.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.sp))
                            }
                            else -> Unit
                        }
                    }
                }

                // ── 2. Scope Switcher + Search Input ──
                item(key = "scope_and_search") {
                    Column(
                        Modifier.fillMaxWidth().tabEntrance(2),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        V19SegmentedBar(
                            options = listOf(
                                SegmentOption(ModelsScope.ENABLED, "已启用 ($enabledCount)"),
                                SegmentOption(ModelsScope.CATALOG, "厂商库 (${catalogMeta?.providerCount ?: providerSnapshot.size})")
                            ),
                            selected = scopeFilter,
                            t = t,
                            onSelect = { scopeFilter = it }
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .background(t.gt)
                                .border(1.dp, t.hairlineBorder(), RoundedCornerShape(13.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(LocalIcons.Search, contentDescription = "搜索", tint = t.osv, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        "搜索厂商名称或模型 ID...",
                                        style = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.65f), fontSize = 12.5.sp)
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = DW.BodySmall.copy(color = t.ob, fontSize = 12.5.sp),
                                    cursorBrush = SolidColor(t.p),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(t.subtleSurface())
                                        .clickable { searchQuery = "" },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✕", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                                }
                            }
                        }
                    }
                }

                // ── 3. Provider Rows ──
                if (filtered.isEmpty()) {
                    item(key = "empty_state") {
                        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
                            Text(
                                text = if (scopeFilter == ModelsScope.ENABLED && searchQuery.isBlank()) {
                                    "当前尚未启用任何厂商。请切换至「厂商库」选择服务商或点击下方添加自定义厂商。"
                                } else {
                                    "未找到匹配「$searchQuery」的厂商或模型。"
                                },
                                style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp)
                            )
                        }
                    }
                } else {
                    items(items = filtered, key = { it.def.id }) { ps ->
                        val isLegacy = ProviderCatalogPolicy.isExcluded(ps.def.id)
                        val hasKey = ps.apiKey.isNotBlank() || ps.def.type == ModelProviderType.OLLAMA
                        val ready = ps.enabled && hasKey && ps.selectedModels.isNotEmpty()
                        V19Card(t = t, cornerRadius = 17.dp, contentPadding = 12.dp) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .clickable { onOpenProviderDetail(ps.def.id) },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.size(36.dp)) {
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(if (ps.enabled) ps.def.type.color else t.osv.copy(alpha = 0.42f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                ps.def.name.take(1).uppercase(),
                                                style = DW.LabelLarge.copy(color = Color.White, fontWeight = FontWeight.Bold)
                                            )
                                        }
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        ready -> t.ok
                                                        ps.enabled -> t.ac
                                                        else -> t.to
                                                    }
                                                )
                                                .border(1.5.dp, t.bg1, CircleShape)
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Text(
                                                ps.def.name,
                                                style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            V19MicroBadge(ps.def.type.label, t)
                                            if (isLegacy) V19MicroBadge("Legacy", t, tone = BadgeTone.WARN)
                                        }
                                        Text(
                                            text = buildString {
                                                append("${ps.selectedModels.size} 已选")
                                                if (ps.def.availableModels.isNotEmpty()) {
                                                    append(" / ${ps.def.availableModels.size} 模型")
                                                }
                                                if (ps.enabled) {
                                                    append(if (hasKey) " · 已就绪" else " · 待填 Key")
                                                } else {
                                                    append(" · 点击配置")
                                                }
                                            },
                                            style = DW.LabelSmall.copy(
                                                color = if (ps.enabled && !hasKey) t.ac else t.osv,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                V19Switch(
                                    checked = ps.enabled,
                                    t = t,
                                    onCheckedChange = { wantEnabled ->
                                        if (isPreview) return@V19Switch
                                        val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                                        if (idx >= 0) {
                                            val updated = providers[idx].copy(enabled = wantEnabled)
                                            providers[idx] = updated
                                            persistProviderState(updated)
                                        }
                                    }
                                )
                                Box(
                                    Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(t.subtleSurface())
                                        .border(1.dp, t.hairlineBorder(), RoundedCornerShape(8.dp))
                                        .clickable { onOpenProviderDetail(ps.def.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("›", style = DW.LabelLarge.copy(color = t.osv))
                                }
                            }
                        }
                    }
                }

                // ── 4. Add Custom Provider CTA ──
                item(key = "add_custom_provider") {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.p.copy(alpha = 0.08f))
                            .border(1.dp, t.p.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .clickable { showAddProviderDialog = true }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+ 添加自定义厂商", style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        CollapsingTopAppBar(
            t = t,
            title = "模型",
            subtitle = "配置厂商密钥、拉取模型并一键指派主/视槽位",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f),
            trailingAction = { V19VersionPill("v${BuildConfig.VERSION_NAME}", t) }
        )

        // ── Quick LLM / VLM Route Switcher Sheets ──
        when (routeSheet) {
            ModelsRouteSheet.LLM -> {
                V19SheetDialog(title = "选择主推理模型 (LLM)", t = t, onDismiss = { routeSheet = null }) {
                    allRoutableModels.forEach { rm ->
                        val selected = rm.modelId == activeLlm?.modelId && rm.providerId == activeLlm.providerId
                        SheetChoiceRow(
                            title = rm.modelId,
                            subtitle = rm.providerName,
                            selected = selected,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                llmModel = rm.modelId
                                llmProviderId = rm.providerId
                                if (!isPreview) {
                                    AppConfig.saveModelName(rm.modelId)
                                    AppConfig.saveLlmProviderId(rm.providerId)
                                }
                                routeSheet = null
                            }
                        )
                    }
                }
            }
            ModelsRouteSheet.VLM -> {
                V19SheetDialog(title = "选择视觉模型 (VLM)", t = t, onDismiss = { routeSheet = null }) {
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
                    visionRoutableModels.forEach { rm ->
                        val selected = visionEnabled && rm.modelId == activeVlm?.modelId && rm.providerId == activeVlm.providerId
                        SheetChoiceRow(
                            title = rm.modelId,
                            subtitle = rm.providerName,
                            selected = selected,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                vlmModel = rm.modelId
                                vlmProviderId = rm.providerId
                                visionEnabled = true
                                if (!isPreview) {
                                    AppConfig.saveVisionModelName(rm.modelId)
                                    AppConfig.saveVlmProviderId(rm.providerId)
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

        if (showAddProviderDialog) {
            AddCustomProviderDialog(
                t = t,
                onDismiss = { showAddProviderDialog = false },
                onCreate = { name, apiHost, type ->
                    val newId = "custom_${System.currentTimeMillis()}"
                    val newState = ProviderState(
                        def = ProviderDef(id = newId, name = name, type = type, apiHost = apiHost),
                        customHost = apiHost,
                        enabled = true,
                        isUserCustomProvider = true
                    )
                    if (!isPreview) {
                        persistProviderState(newState)
                        reloadFromStorage()
                    } else {
                        providers.add(1.coerceAtMost(providers.size), newState)
                    }
                    showAddProviderDialog = false
                    onOpenProviderDetail(newId)
                }
            )
        }
    }
}

@Preview(name = "模型 Tab v1.9 — 浅色", widthDp = 390, heightDp = 820, showBackground = true)
@Composable
private fun ModelsTabLightPreview() = Themed(LH) { t -> ModelsTabPage(t, onOpenProviderDetail = {}) }

@Preview(name = "模型 Tab v1.9 — 深色", widthDp = 390, heightDp = 820, showBackground = true)
@Composable
private fun ModelsTabDarkPreview() = Themed(DH) { t -> ModelsTabPage(t, onOpenProviderDetail = {}) }
