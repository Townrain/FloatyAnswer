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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ProviderCatalogPolicy
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ProviderSyncManager
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.BouncySearchInput
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.dismissSearchOutside
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19HelpHint
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SelectionTile
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalSubTabEntrance
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTabPageVisible
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.MODELS_PROVIDER_ENTRANCE_FIRST_INDEX
import com.hwb.aianswerer.ui.navigation.MODELS_PROVIDER_ENTRANCE_SLOT_COUNT
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.rememberSubTabEntranceState
import com.hwb.aianswerer.ui.navigation.subTabEntrance
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.PageBackground
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.mix
import kotlinx.coroutines.launch

private enum class ModelsScope { ENABLED, CATALOG }

// The routing card and filter bar are the two lazy items above the provider rows.
private const val PROVIDER_LIST_HEADER_COUNT = 2

internal fun ProviderState.toRoutingProviderConfig(
    catalogModels: List<com.hwb.aianswerer.providers.ModelEntry> = emptyList()
): LocalProviderConfig = LocalProviderConfig(
    id = def.id,
    name = def.name,
    type = providerTypeToCode(def.type),
    apiHost = customHost.ifBlank { def.apiHost },
    anthropicApiHost = null,
    models = catalogModels,
    websites = null,
    apiKey = apiKey,
    enabled = enabled,
    selectedModels = selectedModels,
    modelConfigs = modelConfigs
)

internal fun ProviderState.isUsableForModelRouting(): Boolean =
    ProviderConfigResolver.isProviderUsable(toRoutingProviderConfig())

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
    val pageVisible = LocalTabPageVisible.current
    val focusManager = LocalFocusManager.current
    // Record the revision before loading the initial fields, without subscribing the page
    // composition to every config write. The visible observer catches any later revision.
    val handledRevision = remember {
        mutableIntStateOf(Snapshot.withoutReadObservation { ConfigRevision.current })
    }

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
    // 错误态是一次性的交互反馈：不随页面保存恢复，离开页面或点空白处即复位
    var searchInvalid by remember { mutableStateOf(false) }
    var scopeFilter by rememberSaveable {
        mutableStateOf(
            if (providers.any { it.enabled }) ModelsScope.ENABLED else ModelsScope.CATALOG
        )
    }
    var routeSheet by remember { mutableStateOf<ModelsRouteSheet?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    val subTabAnim = rememberSubTabEntranceState()

    val initialLlm = remember { if (isPreview) null else AppConfig.resolveLlmRoute() }
    val initialVlm = remember { if (isPreview) null else AppConfig.resolveVlmRoute() }
    var llmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else initialLlm?.modelId.orEmpty()) }
    var llmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else initialLlm?.providerId.orEmpty()) }
    var vlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else initialVlm?.modelId.orEmpty()) }
    var vlmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else initialVlm?.providerId.orEmpty()) }
    var visionRequested by remember { mutableStateOf(isPreview || AppConfig.isVisionRequested()) }
    var sameRuntimeTarget by remember {
        mutableStateOf(initialVlm != null && initialLlm?.hasSameTarget(initialVlm) == true)
    }

    fun refreshActiveRoutes() {
        val llm = AppConfig.resolveLlmRoute()
        val vlm = AppConfig.resolveVlmRoute()
        llmModel = llm?.modelId.orEmpty()
        llmProviderId = llm?.providerId.orEmpty()
        vlmModel = vlm?.modelId.orEmpty()
        vlmProviderId = vlm?.providerId.orEmpty()
        visionRequested = AppConfig.isVisionRequested()
        sameRuntimeTarget = vlm != null && llm?.hasSameTarget(vlm) == true
    }

    fun reloadFromStorage() {
        if (isPreview) return
        val revision = ConfigRevision.current
        val refreshed = buildInitialProviders()
        providers.clear()
        providers.addAll(refreshed)
        catalogMeta = try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
        refreshActiveRoutes()
        handledRevision.intValue = revision
    }

    fun writeConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
    }

    val listState = rememberLazyListState()
    val firstProviderAtEntrance = remember { mutableIntStateOf(0) }
    LaunchedEffect(pageActive) {
        // 切入与离页都同步记录当前滚动位置：既保持入场期间错峰顺序固定，
        // 也能在快速切回（entrance.clock 尚未归零）时避免首帧读到旧索引而跳变。
        firstProviderAtEntrance.intValue =
            (listState.firstVisibleItemIndex - PROVIDER_LIST_HEADER_COUNT).coerceAtLeast(0)
        if (!pageActive) {
            routeSheet = null
            showAddProviderDialog = false
            // 仅复位空值错误提示；页内焦点由 TabPageState.isolateTabPageWhenInactive 按子树自动释放，
            // 绝不无条件调用全局 focusManager.clearFocus() 以免误清底部标签栏的键盘焦点
            searchInvalid = false
        }
    }
    LaunchedEffect(pageVisible, isPreview) {
        if (!pageVisible || isPreview) return@LaunchedEffect
        if (ConfigRevision.current != handledRevision.intValue) {
            reloadFromStorage()
        }
        snapshotFlow { ConfigRevision.current }.collect { rev ->
            if (rev == handledRevision.intValue) return@collect
            reloadFromStorage()
        }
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

    // 子标签内容入场：厂商行（无匹配时为 1 张空态卡）+ 末尾「添加自定义厂商」按钮，从上到下错峰。
    fun subTabItemCount(scope: ModelsScope): Int {
        val count = filterProviderStates(
            providers = providers.toList(),
            enabledOnly = scope == ModelsScope.ENABLED,
            query = searchQuery
        ).size
        return count.coerceAtLeast(1) + 1
    }
    fun switchScope(target: ModelsScope) {
        if (target != scopeFilter) subTabAnim.prepare(subTabItemCount(target))
        scopeFilter = target
    }
    val addProviderIndex = filtered.size.coerceAtLeast(1)

    val allRoutableModels = remember(providerSnapshot, isPreview) {
        providerSnapshot
            .filter { if (isPreview) it.enabled else it.isUsableForModelRouting() }
            .flatMap { ps ->
                ps.selectedModels.filter { it.isNotBlank() }.map { mid ->
                    val cfg = ps.modelConfigs[mid]
                    val isVis = ModelCapabilityChecker.supportsVision(
                        mid, cfg, ProviderStorage.findCatalogModel(mid, ps.def.id)
                    )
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
        it.modelId == llmModel && it.providerId == llmProviderId
    } ?: llmModel.takeIf { it.isNotBlank() && llmProviderId.isBlank() }?.let {
        RoutableModel("", "自定义配置", it, isVision = false)
    }

    val activeVlm = if (!visionRequested) null
    else visionRoutableModels.firstOrNull {
        it.modelId == vlmModel && it.providerId == vlmProviderId
    } ?: vlmModel.takeIf { it.isNotBlank() && vlmProviderId.isBlank() }?.let {
        RoutableModel("", "自定义配置", it, isVision = true)
    }

    val sameDirect = visionRequested && if (isPreview) {
        activeLlm != null && activeVlm != null &&
            activeLlm.modelId == activeVlm.modelId && activeLlm.providerId == activeVlm.providerId
    } else sameRuntimeTarget

    val topBarState = rememberCollapsingTopBarState(listState, estimatedLargeTitleHeight = 46.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 6.dp

    Box(
        Modifier
            .fillMaxSize()
            // 点击搜索框以外的空白处：取消聚焦（等待输入态）并复位空值错误态
            .dismissSearchOutside {
                focusManager.clearFocus()
                searchInvalid = false
            }
    ) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            CompositionLocalProvider(LocalSubTabEntrance provides subTabAnim) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "当前生效路由",
                                        style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    )
                                    V19HelpHint(
                                        title = "当前生效路由",
                                        message = "这里显示实际用于主推理（LLM）和视觉识别（VLM）的模型。若 LLM 与 VLM 选择的是同一厂商下的同一个模型，且该模型支持图像输入，应用可直接用它处理文字和图片，无需另外配置独立的 VLM。是否支持图片输入仍以厂商和模型能力为准。",
                                        t = t
                                    )
                                }
                                if (sameDirect) {
                                    V19MicroBadge(
                                        stringResource(R.string.home_same_model_answer),
                                        t,
                                        tone = BadgeTone.OK
                                    )
                                }
                            }
                            val isSyncing = catalogSync is CatalogSyncState.Checking
                            Row(
                                Modifier
                                    .widthIn(min = 96.dp)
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
                                    Text(
                                        "同步中",
                                        maxLines = 1,
                                        softWrap = false,
                                        style = DW.LabelSmall.copy(color = t.p, fontSize = 11.sp)
                                    )
                                } else {
                                    Text(
                                        "↻ 同步目录",
                                        maxLines = 1,
                                        softWrap = false,
                                        style = DW.LabelSmall.copy(color = t.ob, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    )
                                }
                            }
                        }

                        V19EqualHeightRow {
                            V19SelectionTile(
                                topLabel = "主推理 LLM",
                                value = activeLlm?.modelId ?: "未配置",
                                subtitle = activeLlm?.providerName ?: "请启用厂商并选模型",
                                t = t,
                                onClick = {
                                    if (allRoutableModels.isNotEmpty()) routeSheet = ModelsRouteSheet.LLM
                                    else switchScope(ModelsScope.CATALOG)
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                            V19SelectionTile(
                                topLabel = "视觉 VLM",
                                value = activeVlm?.modelId ?: stringResource(
                                    if (visionRequested) R.string.models_vision_unavailable else R.string.models_vision_disabled
                                ),
                                subtitle = activeVlm?.providerName ?: stringResource(R.string.models_vision_local_ocr),
                                t = t,
                                onClick = {
                                    if (visionRequested || visionRoutableModels.isNotEmpty()) routeSheet = ModelsRouteSheet.VLM
                                    else switchScope(ModelsScope.CATALOG)
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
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
                            onSelect = ::switchScope
                        )
                        BouncySearchInput(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "搜索厂商名称或模型 ID...",
                            t = t,
                            invalid = searchInvalid,
                            onInvalidChange = { searchInvalid = it }
                        )
                    }
                }

                // ── 3. Provider Rows ──
                if (filtered.isEmpty()) {
                    item(key = "empty_state") {
                        V19Card(t = t, modifier = Modifier.tabEntrance(MODELS_PROVIDER_ENTRANCE_FIRST_INDEX).subTabEntrance(0)) {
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
                    itemsIndexed(items = filtered, key = { _, ps -> ps.def.id }) { index, ps ->
                        val isLegacy = ProviderCatalogPolicy.isExcluded(ps.def.id)
                        val hasKey = ps.apiKey.isNotBlank() || ps.def.type == ModelProviderType.OLLAMA
                        val hasSelectedModel = ps.selectedModels.any(String::isNotBlank)
                        val usable = ps.isUsableForModelRouting()
                        val ready = usable && hasSelectedModel
                        val status = stringResource(
                            when {
                                !ps.enabled -> R.string.models_provider_configure
                                ready -> R.string.models_provider_ready
                                !hasKey -> R.string.models_provider_key_required
                                !usable -> R.string.models_provider_url_required
                                else -> R.string.models_provider_select_model
                            }
                        )
                        V19Card(
                            t = t,
                            modifier = Modifier.tabEntrance {
                                val relativeIndex = index - firstProviderAtEntrance.intValue
                                MODELS_PROVIDER_ENTRANCE_FIRST_INDEX +
                                    relativeIndex.coerceIn(0, MODELS_PROVIDER_ENTRANCE_SLOT_COUNT - 1)
                            }.subTabEntrance(index),
                            cornerRadius = 17.dp,
                            contentPadding = 12.dp
                        ) {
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
                                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                        // 品牌图标直接呈现不垫色块底；无品牌图标的厂商用柔和圆角底承载首字母，
                                        // 右下角状态点描边贴合卡片面色而非窗口底色，并避让图标主体。
                                        val iconRes = providerIconRes(ps.def.id)
                                        val iconTint = providerIconTint(ps.def.id, ps.enabled, t)
                                        val dotBorderColor = if (t.isLiquidGlass) {
                                            t.mix(Color(0xFFF5F8FC), Color(0xFF111E32))
                                        } else {
                                            t.gt
                                        }
                                        if (iconRes != null) {
                                            Icon(
                                                painter = painterResource(iconRes),
                                                contentDescription = null,
                                                tint = iconTint,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        } else {
                                            Box(
                                                Modifier
                                                    .size(32.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(t.subtleSurface())
                                                    .border(1.dp, t.hairlineBorder(), RoundedCornerShape(10.dp)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    ps.def.name.take(1).uppercase(),
                                                    style = DW.LabelLarge.copy(color = iconTint, fontWeight = FontWeight.Bold)
                                                )
                                            }
                                        }
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        ready -> t.ok
                                                        ps.enabled -> t.ac
                                                        else -> t.to
                                                    }
                                                )
                                                .border(1.5.dp, dotBorderColor, CircleShape)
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
                                                append(" · ").append(status)
                                            },
                                            style = DW.LabelSmall.copy(
                                                color = if (ps.enabled && !ready) t.ac else t.osv,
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
                                            writeConfig {
                                                persistProviderState(updated)
                                                refreshActiveRoutes()
                                            }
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
                            .tabEntrance {
                                val relativeIndex = addProviderIndex - firstProviderAtEntrance.intValue
                                MODELS_PROVIDER_ENTRANCE_FIRST_INDEX +
                                    relativeIndex.coerceIn(0, MODELS_PROVIDER_ENTRANCE_SLOT_COUNT - 1)
                            }
                            .subTabEntrance(addProviderIndex)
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
        }

        CollapsingTopAppBar(
            t = t,
            title = stringResource(R.string.tab_models),
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f)
        )

        // ── Quick LLM / VLM Route Switcher Sheets ──
        ModelsRouteSwitcherSheets(
            routeSheet = routeSheet,
            t = t,
            allRoutableModels = allRoutableModels,
            visionRoutableModels = visionRoutableModels,
            activeLlm = activeLlm,
            activeVlm = activeVlm,
            visionEnabled = visionRequested,
            onSelectLlm = { rm ->
                llmModel = rm.modelId
                llmProviderId = rm.providerId
                writeConfig {
                    AppConfig.saveLlmSelection(rm.modelId, rm.providerId)
                    refreshActiveRoutes()
                }
            },
            onDisableVlm = {
                visionRequested = false
                writeConfig { AppConfig.saveVisionEnabled(false) }
            },
            onSelectVlm = { rm ->
                vlmModel = rm.modelId
                vlmProviderId = rm.providerId
                visionRequested = true
                writeConfig {
                    AppConfig.saveVlmSelection(rm.modelId, rm.providerId)
                    AppConfig.saveVisionEnabled(true)
                    refreshActiveRoutes()
                }
            },
            onDismiss = { routeSheet = null }
        )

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
