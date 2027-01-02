package com.hwb.aianswerer.ui.pages

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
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
import com.hwb.aianswerer.R
import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.bank.BankMeta
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.rag.LocalBankRagEngine
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.WebSearchProviderEntry
import com.hwb.aianswerer.providers.WebSearchProviders
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19FlushCard
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.pages.extensions.AddMcpServerSheet
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalSubTabEntrance
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTabPageVisible
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.rememberSubTabEntranceState
import com.hwb.aianswerer.ui.navigation.subTabEntrance
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Preview(showSystemUi = true, showBackground = true, name = "扩展 v1.9 — Light")
@Composable private fun ExtensionsLightPreview() = Themed(LH) { t ->
    ExtensionsPage(t, onOpenSearchDetail = {}, onOpenMcpDetail = {}, onOpenAsrDetail = {})
}

@Preview(showSystemUi = true, showBackground = true, name = "扩展 v1.9 — Dark")
@Composable private fun ExtensionsDarkPreview() = Themed(DH) { t ->
    ExtensionsPage(t, onOpenSearchDetail = {}, onOpenMcpDetail = {}, onOpenAsrDetail = {})
}

private enum class ExtScope { ENABLED, ALL }

private data class RagModelOption(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val isLocal: Boolean
)

private fun buildRagModelOptions(isPreview: Boolean): List<RagModelOption> =
    if (isPreview) {
        listOf(
            RagModelOption("ollama", "Ollama", "qwen2.5:1.5b", isLocal = true),
            RagModelOption("deepseek", "DeepSeek", "deepseek-chat", isLocal = false)
        )
    } else {
        runCatching {
            ProviderStorage.getEnabledProvidersFromUserConfigs()
                .filter(ProviderConfigResolver::isProviderUsable)
                .flatMap { p ->
                    val local = p.type.equals("ollama", ignoreCase = true) ||
                        ProviderConfigResolver.isLoopbackUrl(p.apiHost)
                    p.selectedModels.filter { it.isNotBlank() }.map { mid ->
                        RagModelOption(
                            providerId = p.id,
                            providerName = p.name,
                            modelId = mid,
                            isLocal = local
                        )
                    }
                }
                .distinctBy { it.providerId to it.modelId }
        }.getOrDefault(emptyList())
    }

internal data class SearchRowModel(
    val entry: WebSearchProviderEntry,
    val enabled: Boolean,
    val hasCredential: Boolean,
    /** 自建免鉴权实例（API Key 可选且留空，已配置非官方自建 Host） */
    val selfHostedKeyless: Boolean = false
)

internal enum class SearchSectionBadgeTone { OK, WARN, NEUTRAL }

internal data class SearchSectionSummary(
    val enabledCount: Int,
    val totalCount: Int,
    val effectiveDefaultId: String?,
    val effectiveDefaultName: String?,
    val headerBadgeText: String,
    val headerBadgeTone: SearchSectionBadgeTone,
    val defaultBadgeText: String?,
    val defaultBadgeTone: SearchSectionBadgeTone,
    val subtitle: String,
    val defaultMissingCredential: Boolean
)

internal fun buildSearchSectionSummary(
    rows: List<SearchRowModel>,
    globalEnabled: Boolean,
    defaultSearchName: String
): SearchSectionSummary {
    val totalCount = rows.size
    val enabledRows = rows.filter { it.enabled }
    val enabledCount = enabledRows.size
    val defaultDisabled = defaultSearchName == WebSearchSelection.DISABLED_PROVIDER
    val effectiveDefaultRow = when {
        enabledRows.isEmpty() || defaultDisabled -> null
        else -> enabledRows.firstOrNull { it.entry.name == defaultSearchName } ?: enabledRows.first()
    }
    val defaultMissingCredential = effectiveDefaultRow != null && !effectiveDefaultRow.hasCredential

    val (headerBadgeText, headerBadgeTone) = when {
        enabledCount == 0 -> "未启用" to SearchSectionBadgeTone.NEUTRAL
        !globalEnabled -> "已暂停 · $enabledCount/$totalCount" to SearchSectionBadgeTone.NEUTRAL
        defaultDisabled -> "已关闭 · $enabledCount/$totalCount" to SearchSectionBadgeTone.NEUTRAL
        defaultMissingCredential -> "待配置 · $enabledCount/$totalCount" to SearchSectionBadgeTone.WARN
        else -> "已启用 $enabledCount/$totalCount" to SearchSectionBadgeTone.OK
    }

    val (defaultBadgeText, defaultBadgeTone) = when {
        effectiveDefaultRow == null -> null to SearchSectionBadgeTone.NEUTRAL
        !globalEnabled -> "默认 · ${effectiveDefaultRow.entry.name}" to SearchSectionBadgeTone.NEUTRAL
        defaultMissingCredential -> "默认 · ${effectiveDefaultRow.entry.name}" to SearchSectionBadgeTone.WARN
        else -> "默认 · ${effectiveDefaultRow.entry.name}" to SearchSectionBadgeTone.OK
    }

    val subtitle = when {
        enabledCount == 0 -> "暂未启用服务商 · 共 $totalCount 家可选"
        !globalEnabled -> "已启用 $enabledCount/$totalCount 家 · 联网总开关已关闭"
        defaultDisabled -> "已启用 $enabledCount/$totalCount 家 · 默认搜索源已关闭"
        defaultMissingCredential -> "${effectiveDefaultRow!!.entry.name} 待配置凭据 · 共 $totalCount 家"
        else -> {
            val orderedNames = buildList {
                effectiveDefaultRow?.let { add(it.entry.name) }
                enabledRows.forEach { r ->
                    if (r.entry.id != effectiveDefaultRow?.entry?.id) add(r.entry.name)
                }
            }
            val namesPreview = if (orderedNames.size <= 3) {
                orderedNames.joinToString("、")
            } else {
                orderedNames.take(2).joinToString("、") + " 等 ${orderedNames.size} 家"
            }
            "已启用：$namesPreview · 共 $totalCount 家"
        }
    }

    return SearchSectionSummary(
        enabledCount = enabledCount,
        totalCount = totalCount,
        effectiveDefaultId = effectiveDefaultRow?.entry?.id,
        effectiveDefaultName = effectiveDefaultRow?.entry?.name,
        headerBadgeText = headerBadgeText,
        headerBadgeTone = headerBadgeTone,
        defaultBadgeText = defaultBadgeText,
        defaultBadgeTone = defaultBadgeTone,
        subtitle = subtitle,
        defaultMissingCredential = defaultMissingCredential
    )
}

private fun SearchSectionBadgeTone.toBadgeTone(): BadgeTone = when (this) {
    SearchSectionBadgeTone.OK -> BadgeTone.OK
    SearchSectionBadgeTone.WARN -> BadgeTone.WARN
    SearchSectionBadgeTone.NEUTRAL -> BadgeTone.NEUTRAL
}

private fun buildSearchRows(isPreview: Boolean): List<SearchRowModel> =
    if (isPreview) {
        WebSearchProviders.PROVIDERS.mapIndexed { idx, entry ->
            SearchRowModel(entry, enabled = idx == 0 || entry.id == "exa-mcp", hasCredential = true)
        }
    } else {
        WebSearchProviders.PROVIDERS.map { entry ->
            val cfg = WebSearchStorage.getUserConfig(entry.id)
            SearchRowModel(
                entry = entry,
                enabled = cfg.enabled,
                hasCredential = entry.hasValidCredentials(cfg.apiKey, cfg.customApiHost),
                selfHostedKeyless = entry.isSelfHostedKeyless(cfg.apiKey, cfg.customApiHost)
            )
        }
    }

/**
 * 「扩展」一级页面（Tab 3 · 阶段 2 完整内嵌版）：
 * - 统一管理内置联网搜索服务（点击直入内嵌 [SearchProviderDetailPage]）
 * - 统一管理外部 MCP Server（点击直入内嵌 [McpServerDetailPage]，底层走 [McpServerStorage] / [McpRegistry] 预留接口）
 */
@Composable
fun ExtensionsPage(
    t: Th,
    onOpenSearchDetail: (searchProviderId: String) -> Unit,
    onOpenMcpDetail: (mcpServerId: String) -> Unit,
    onOpenAsrDetail: () -> Unit = {},
    onOpenBankDetail: (bankId: String) -> Unit = {},
    onOpenBankImport: () -> Unit = {},
    bottomInset: Dp = 0.dp
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val pageActive = LocalTabPageActive.current
    val pageVisible = LocalTabPageVisible.current
    // Record the revision before loading initial fields without subscribing composition to
    // every config write; the visible observer catches any later revision.
    val handledRevision = remember {
        mutableIntStateOf(Snapshot.withoutReadObservation { ConfigRevision.current })
    }

    var searchGlobalEnabled by remember { mutableStateOf(if (isPreview) true else WebSearchStorage.isSearchEnabled()) }
    var defaultSearchName by remember { mutableStateOf(if (isPreview) "Tavily" else AppConfig.getWebSearchProvider()) }
    var toolPolicy by remember { mutableStateOf(if (isPreview) McpToolPolicy.AUTO else McpServerStorage.getToolPolicy()) }
    var currentRoute by remember { mutableStateOf(if (isPreview) null else AppConfig.resolveLlmRoute()) }
    // 同步初始化列表数据：AppTabsHost 以 pageActive = false 预组合相邻页时，
    // 首次手指横滑揭开扩展页即可直接呈现真实列表，避免全程显示空态直到松手提交才闪现。
    var searchRows by remember { mutableStateOf(buildSearchRows(isPreview)) }
    var mcpServers by remember { mutableStateOf(if (isPreview) emptyList() else McpServerStorage.getServers()) }
    var bankMode by remember { mutableStateOf(if (isPreview) BankMode.HYBRID else BankConfig.getMode()) }
    var bankRagEnabled by remember { mutableStateOf(if (isPreview) false else BankConfig.isRagEnabled()) }
    var bankRagProviderId by remember { mutableStateOf(if (isPreview) "" else BankConfig.getRagProviderId()) }
    var bankRagModelId by remember { mutableStateOf(if (isPreview) "" else BankConfig.getRagModelId()) }
    var ragModelOptions by remember { mutableStateOf(buildRagModelOptions(isPreview)) }
    var ragResolvedRoute by remember { mutableStateOf(if (isPreview) null else LocalBankRagEngine.resolveConfiguredRoute()) }
    var audioAsrEnabled by remember { mutableStateOf(!isPreview && AppConfig.isAudioAsrEnabled()) }
    val coroutineScope = rememberCoroutineScope()
    var localBanks by remember {
        mutableStateOf(
            if (isPreview) {
                listOf(
                    BankMeta(
                        id = "preview_bank",
                        name = context.getString(R.string.bank_extension_preview_name),
                        enabled = true,
                        questionCount = 420
                    )
                )
            } else {
                emptyList()
            }
        )
    }
    var localBanksGen by remember { mutableIntStateOf(0) }
    var scopeFilter by rememberSaveable { mutableStateOf(ExtScope.ALL) }
    var searchProvidersExpanded by rememberSaveable { mutableStateOf(false) }
    var showAddMcpSheet by remember { mutableStateOf(false) }
    var showRagModelSheet by remember { mutableStateOf(false) }
    val subTabAnim = rememberSubTabEntranceState()

    fun reloadLocalBanksAsync() {
        if (isPreview) return
        val gen = ++localBanksGen
        coroutineScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { BankRepository.getInstance().listBanks() }.getOrDefault(emptyList())
            }
            if (gen != localBanksGen) return@launch
            localBanks = loaded
        }
    }

    LaunchedEffect(isPreview) {
        if (!isPreview) reloadLocalBanksAsync()
    }

    fun reloadAll() {
        if (isPreview) {
            searchRows = buildSearchRows(isPreview = true)
            return
        }
        val revision = ConfigRevision.current
        searchGlobalEnabled = WebSearchStorage.isSearchEnabled()
        defaultSearchName = AppConfig.getWebSearchProvider()
        toolPolicy = McpServerStorage.getToolPolicy()
        currentRoute = AppConfig.resolveLlmRoute()
        searchRows = buildSearchRows(isPreview = false)
        mcpServers = McpServerStorage.getServers()
        bankMode = BankConfig.getMode()
        bankRagEnabled = BankConfig.isRagEnabled()
        bankRagProviderId = BankConfig.getRagProviderId()
        bankRagModelId = BankConfig.getRagModelId()
        ragModelOptions = buildRagModelOptions(isPreview = false)
        ragResolvedRoute = LocalBankRagEngine.resolveConfiguredRoute()
        audioAsrEnabled = AppConfig.isAudioAsrEnabled()
        handledRevision.intValue = revision
        reloadLocalBanksAsync()
    }

    fun writeConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
    }

    LaunchedEffect(pageActive) {
        if (!pageActive) {
            showAddMcpSheet = false
            showRagModelSheet = false
        }
    }

    LaunchedEffect(pageVisible, isPreview) {
        if (!pageVisible || isPreview) return@LaunchedEffect
        if (ConfigRevision.current != handledRevision.intValue) {
            reloadAll()
        }
        snapshotFlow { ConfigRevision.current }.collect { rev ->
            if (rev == handledRevision.intValue) return@collect
            reloadAll()
        }
    }

    val currentPageActive by rememberUpdatedState(pageActive)
    val currentReloadAll by rememberUpdatedState(::reloadAll)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && currentPageActive) currentReloadAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 46.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 6.dp

    val enabledSearchCount = searchRows.count { it.enabled }
    val enabledMcpCount = mcpServers.count { it.enabled }
    val enabledBankCount = localBanks.count { it.enabled }
    val enabledBankQuestionCount = localBanks.filter { it.enabled }.sumOf { it.questionCount }
    val totalEnabled = enabledSearchCount + enabledMcpCount + enabledBankCount + if (audioAsrEnabled) 1 else 0
    val totalAll = searchRows.size + mcpServers.size + localBanks.size + 1

    val visibleSearch = if (scopeFilter == ExtScope.ENABLED) searchRows.filter { it.enabled } else searchRows
    val visibleMcp = if (scopeFilter == ExtScope.ENABLED) mcpServers.filter { it.enabled } else mcpServers
    val visibleBanks = if (scopeFilter == ExtScope.ENABLED) localBanks.filter { it.enabled } else localBanks
    val searchSummary = remember(searchRows, searchGlobalEnabled, defaultSearchName) {
        buildSearchSectionSummary(
            rows = searchRows,
            globalEnabled = searchGlobalEnabled,
            defaultSearchName = defaultSearchName
        )
    }
    val searchVisualItemCount = if (scopeFilter == ExtScope.ENABLED) visibleSearch.size.coerceAtLeast(1) else 1

    // 子标签内容入场：联网搜索 + 外部 MCP + 本地题库 + 语音转写，从上到下依次错峰。
    fun subTabItemCount(scope: ExtScope): Int {
        val searchCount = if (scope == ExtScope.ENABLED) searchRows.count { it.enabled }.coerceAtLeast(1) else 1
        val mcpCount = if (scope == ExtScope.ENABLED) mcpServers.count { it.enabled } else mcpServers.size
        val bankCount = if (scope == ExtScope.ENABLED) localBanks.count { it.enabled } else localBanks.size
        val audioCount = if (scope == ExtScope.ALL || audioAsrEnabled) 1 else 0
        return 1 + searchCount + 1 + mcpCount.coerceAtLeast(1) + 1 + 1 + 1 + bankCount.coerceAtLeast(1) + 1 + audioCount
    }
    val mcpHeaderIndex = 1 + searchVisualItemCount
    val addMcpIndex = mcpHeaderIndex + 1 + visibleMcp.size.coerceAtLeast(1)
    val bankHeaderIndex = addMcpIndex + 1
    val addBankIndex = bankHeaderIndex + 2 + visibleBanks.size.coerceAtLeast(1)

    fun toggleSearchProvider(row: SearchRowModel, enable: Boolean) {
        if (isPreview) return
        if (enable && !row.hasCredential) {
            Toast.makeText(context, "请先为 ${row.entry.name} 填写 API Key 或 Host", Toast.LENGTH_SHORT).show()
            onOpenSearchDetail(row.entry.id)
            return
        }
        val saved = WebSearchStorage.getUserConfig(row.entry.id)
        writeConfig {
            WebSearchStorage.saveUserConfig(row.entry.id, saved.copy(enabled = enable))
            if (enable && (defaultSearchName.isBlank() || defaultSearchName == WebSearchSelection.DISABLED_PROVIDER)) {
                AppConfig.saveWebSearchProvider(row.entry.name)
            }
        }
        reloadAll()
    }

    val currentModel = if (isPreview) "deepseek-flash" else currentRoute?.modelId.orEmpty()
    val modelSupportsTools = isPreview || currentRoute?.supportsTools == true
    val mcpClientReady = McpRegistry.isClientReady()

    Box(Modifier.fillMaxSize()) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            CompositionLocalProvider(LocalSubTabEntrance provides subTabAnim) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding, start = 16.dp, end = 16.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── 1. Global Tools Master Control ──
                V19Card(t = t, modifier = Modifier.tabEntrance(1)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("联网搜索开关 & 调用策略", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp))
                            Spacer(Modifier.height(2.dp))
                            Text("${WebSearchProviders.PROVIDERS.size} 家内置搜索总开关（外部 MCP 独立按服务启停）", style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp))
                        }
                        V19Switch(
                            checked = searchGlobalEnabled,
                            t = t,
                            onCheckedChange = { enabled ->
                                searchGlobalEnabled = enabled
                                val restoredName = if (enabled) {
                                    WebSearchSelection.restoredProviderName(
                                        defaultSearchName,
                                        searchRows.filter { it.enabled }.map { it.entry.name }
                                    )
                                } else null
                                if (restoredName != null) defaultSearchName = restoredName
                                writeConfig {
                                    if (restoredName != null) AppConfig.saveWebSearchProvider(restoredName)
                                    WebSearchStorage.saveSearchEnabled(enabled)
                                }
                            }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    V19SegmentedBar(
                        options = listOf(
                            SegmentOption(McpToolPolicy.AUTO, "按需自动调用"),
                            SegmentOption(McpToolPolicy.UNCERTAIN, "仅不确定时调用")
                        ),
                        selected = toolPolicy,
                        compact = true,
                        t = t,
                        onSelect = { policy ->
                            toolPolicy = policy
                            writeConfig { McpServerStorage.saveToolPolicy(policy) }
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    if (modelSupportsTools) {
                        V19WarnBanner(
                            text = "● 主模型 ${currentModel.ifBlank { "默认" }} 支持 Function Calling，扩展已就绪",
                            tone = BadgeTone.OK,
                            t = t
                        )
                    } else {
                        V19WarnBanner(
                            text = if (currentModel.isBlank()) "请先配置主模型"
                            else "当前主模型 $currentModel 不支持 Tools，联网搜索与 MCP 扩展将被自动旁路",
                            tone = BadgeTone.WARN,
                            t = t
                        )
                    }
                }

                // ── 2. Scope Switcher ──
                V19SegmentedBar(
                    options = listOf(
                        SegmentOption(ExtScope.ENABLED, "已挂载 ($totalEnabled)"),
                        SegmentOption(ExtScope.ALL, "全部扩展 ($totalAll)")
                    ),
                    selected = scopeFilter,
                    t = t,
                    onSelect = { scope ->
                        // 切换子标签时先同步复位入场时钟，新内容首帧直接从上方开始滑入。
                        if (scope != scopeFilter) subTabAnim.prepare(subTabItemCount(scope))
                        scopeFilter = scope
                    },
                    modifier = Modifier.tabEntrance(2)
                )

                // ── 3. Built-in Web Search Section ──
                Column(
                    Modifier.fillMaxWidth().tabEntrance(3),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().subTabEntrance(0).padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "联网搜索（内置 · ${visibleSearch.size}）",
                            style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                        )
                        V19MicroBadge(
                            text = searchSummary.headerBadgeText,
                            t = t,
                            tone = searchSummary.headerBadgeTone.toBadgeTone()
                        )
                    }

                    if (scopeFilter == ExtScope.ENABLED) {
                        if (visibleSearch.isEmpty()) {
                            V19Card(
                                t = t,
                                modifier = Modifier
                                    .subTabEntrance(1)
                                    .clickable {
                                        searchProvidersExpanded = true
                                        subTabAnim.prepare(subTabItemCount(ExtScope.ALL))
                                        scopeFilter = ExtScope.ALL
                                    },
                                contentPadding = 14.dp
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "暂未启用任何联网搜索服务，点击前往「全部扩展」展开配置",
                                        style = DW.BodySmall.copy(color = t.osv),
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    Text("›", style = DW.LabelLarge.copy(color = t.osv))
                                }
                            }
                        } else {
                            visibleSearch.forEachIndexed { rowIndex, row ->
                                V19Card(
                                    t = t,
                                    modifier = Modifier.subTabEntrance(1 + rowIndex),
                                    cornerRadius = 17.dp,
                                    contentPadding = 12.dp
                                ) {
                                    SearchProviderRowContent(
                                        t = t,
                                        row = row,
                                        isDefault = row.entry.id == searchSummary.effectiveDefaultId,
                                        onOpenDetail = { onOpenSearchDetail(row.entry.id) },
                                        onToggleEnabled = { enable -> toggleSearchProvider(row, enable) }
                                    )
                                }
                            }
                        }
                    } else {
                        val chevRot by animateFloatAsState(
                            targetValue = if (searchProvidersExpanded) 180f else 0f,
                            animationSpec = spring(dampingRatio = 0.75f, stiffness = 420f),
                            label = "searchProvidersChev"
                        )
                        val summaryDotColor = when {
                            searchSummary.enabledCount == 0 || !searchGlobalEnabled || searchSummary.effectiveDefaultId == null -> t.to
                            searchSummary.defaultMissingCredential -> t.ac
                            else -> t.ok
                        }
                        V19FlushCard(
                            t = t,
                            modifier = Modifier.subTabEntrance(1),
                            cornerRadius = 17.dp
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { searchProvidersExpanded = !searchProvidersExpanded }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        V19StatusDot(color = summaryDotColor, size = 7.dp)
                                        Text(
                                            "内置搜索服务商",
                                            style = DW.BodyMedium.copy(
                                                color = t.ob,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.5.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        searchSummary.defaultBadgeText?.let { badgeText ->
                                            V19MicroBadge(
                                                text = badgeText,
                                                t = t,
                                                tone = searchSummary.defaultBadgeTone.toBadgeTone(),
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                        }
                                    }
                                    Text(
                                        text = searchSummary.subtitle,
                                        style = DW.LabelSmall.copy(
                                            color = if (searchSummary.defaultMissingCredential && searchGlobalEnabled) t.ac else t.osv,
                                            fontSize = 11.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(t.subtleSurface())
                                        .border(1.dp, t.hairlineBorder(), RoundedCornerShape(9.dp))
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val toggleColor = if (searchProvidersExpanded) t.osv else t.ob
                                    Text(
                                        text = if (searchProvidersExpanded) "收起" else "展开",
                                        style = DW.LabelSmall.copy(
                                            color = toggleColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                    Text(
                                        text = "▾",
                                        style = DW.LabelMedium.copy(color = toggleColor),
                                        modifier = Modifier.graphicsLayer { rotationZ = chevRot }
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = searchProvidersExpanded,
                                enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeIn(tween(180)),
                                exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 500f)) + fadeOut(tween(140))
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    HorizontalDivider(color = t.hairlineBorder(), thickness = 0.75.dp)
                                    searchRows.forEachIndexed { rowIndex, row ->
                                        if (rowIndex > 0) {
                                            HorizontalDivider(
                                                color = t.hairlineBorder().copy(alpha = 0.65f),
                                                thickness = 0.5.dp,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            )
                                        }
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                        ) {
                                            SearchProviderRowContent(
                                                t = t,
                                                row = row,
                                                isDefault = row.entry.id == searchSummary.effectiveDefaultId,
                                                onOpenDetail = { onOpenSearchDetail(row.entry.id) },
                                                onToggleEnabled = { enable -> toggleSearchProvider(row, enable) }
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = t.hairlineBorder(), thickness = 0.75.dp)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .background(t.subtleSurface())
                                            .clickable { searchProvidersExpanded = false }
                                            .padding(vertical = 9.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "收起服务商列表",
                                            style = DW.LabelSmall.copy(
                                                color = t.osv,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "▴",
                                            style = DW.LabelSmall.copy(color = t.osv)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // ── 4. External MCP Servers (Extensible Interface) ──
                Column(
                    Modifier.fillMaxWidth().tabEntrance(4),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().subTabEntrance(mcpHeaderIndex).padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "外部 MCP Server (${visibleMcp.size})",
                            style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                        )
                        V19MicroBadge(
                            text = if (mcpClientReady) "协议已接入" else "已留接口 · 待接入协议",
                            t = t,
                            tone = if (mcpClientReady) BadgeTone.OK else BadgeTone.NEUTRAL
                        )
                    }

                    if (visibleMcp.isEmpty()) {
                        V19Card(t = t, modifier = Modifier.subTabEntrance(mcpHeaderIndex + 1), contentPadding = 14.dp) {
                            Text(
                                text = if (scopeFilter == ExtScope.ENABLED && mcpServers.isNotEmpty()) {
                                    "当前没有已启用的外部 MCP Server，请切换至「全部扩展」开启。"
                                } else {
                                    "尚未添加外部 MCP Server。点击下方「+ 添加自定义 MCP Server」登记服务地址，保存并进入详情页后会自动握手拉取可用 Tools，开启的工具将暴露给支持 Function Calling 的模型。"
                                },
                                style = DW.BodySmall.copy(color = t.osv, fontSize = 11.5.sp, lineHeight = 17.sp)
                            )
                        }
                    } else {
                        visibleMcp.forEachIndexed { serverIndex, server ->
                            val activeTools = server.tools.count { it.enabled }
                            val totalTools = server.tools.size
                            V19Card(
                                t = t,
                                modifier = Modifier.subTabEntrance(mcpHeaderIndex + 1 + serverIndex),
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
                                            .clickable { onOpenMcpDetail(server.id) },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(if (server.enabled) t.p else t.osv.copy(alpha = 0.42f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                server.name.take(1).uppercase(),
                                                style = DW.LabelLarge.copy(
                                                    color = if (server.enabled) t.p.contrastOnColor() else Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            )
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Text(
                                                    server.name,
                                                    style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                V19MicroBadge(server.transport.displayName, t)
                                            }
                                            Text(
                                                text = buildString {
                                                    append("$activeTools/$totalTools Tools")
                                                    server.lastLatencyMs?.let { append(" · ${it}ms") }
                                                        ?: append(" · 点击配置")
                                                },
                                                style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    V19Switch(
                                        checked = server.enabled,
                                        t = t,
                                        onCheckedChange = { enable ->
                                            if (!isPreview) {
                                                writeConfig { McpServerStorage.setServerEnabled(server.id, enable) }
                                                reloadAll()
                                            }
                                        }
                                    )
                                    Box(
                                        Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(t.subtleSurface())
                                            .border(1.dp, t.hairlineBorder(), RoundedCornerShape(8.dp))
                                            .clickable { onOpenMcpDetail(server.id) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("›", style = DW.LabelLarge.copy(color = t.osv))
                                    }
                                }
                            }
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .subTabEntrance(addMcpIndex)
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.p.copy(alpha = 0.08f))
                            .border(1.dp, t.p.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .clickable { showAddMcpSheet = true }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+ 添加自定义 MCP Server", style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.Bold))
                    }
                }

                // ── 5. Local Question Bank Section ──
                Column(
                    Modifier.fillMaxWidth().tabEntrance(5),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().subTabEntrance(bankHeaderIndex).padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.bank_extension_count, visibleBanks.size),
                            style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                        )
                        V19MicroBadge(
                            text = when (bankMode) {
                                BankMode.DISABLED -> stringResource(R.string.bank_mode_disabled)
                                BankMode.HYBRID -> stringResource(R.string.bank_mode_hybrid_count, enabledBankQuestionCount)
                                BankMode.OFFLINE_ONLY -> stringResource(R.string.bank_mode_offline_count, enabledBankQuestionCount)
                            },
                            t = t,
                            tone = if (bankMode != BankMode.DISABLED && enabledBankQuestionCount > 0) BadgeTone.OK else BadgeTone.NEUTRAL
                        )
                    }

                    V19Card(
                        t = t,
                        modifier = Modifier.subTabEntrance(bankHeaderIndex + 1),
                        cornerRadius = 17.dp,
                        contentPadding = 12.dp
                    ) {
                        Text(
                            text = stringResource(R.string.bank_routing_mode_title),
                            style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.bank_routing_mode_description),
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp)
                        )
                        Spacer(Modifier.height(8.dp))
                        V19SegmentedBar(
                            options = BankMode.entries.map { mode ->
                                val label = when (mode) {
                                    BankMode.DISABLED -> stringResource(R.string.bank_mode_disabled)
                                    BankMode.HYBRID -> stringResource(R.string.bank_mode_hybrid)
                                    BankMode.OFFLINE_ONLY -> stringResource(R.string.bank_mode_offline_only)
                                }
                                SegmentOption(mode, label)
                            },
                            selected = bankMode,
                            compact = true,
                            t = t,
                            onSelect = { nextMode ->
                                bankMode = nextMode
                                writeConfig { BankConfig.saveMode(nextMode) }
                            }
                        )

                        if (bankMode != BankMode.DISABLED) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                    Text(
                                        text = stringResource(R.string.bank_rag_title),
                                        style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.bank_rag_description),
                                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 14.5.sp)
                                    )
                                }
                                V19Switch(
                                    checked = bankRagEnabled,
                                    t = t,
                                    onCheckedChange = { enable ->
                                        bankRagEnabled = enable
                                        writeConfig { BankConfig.saveRagEnabled(enable) }
                                        ragResolvedRoute = if (isPreview) null else LocalBankRagEngine.resolveConfiguredRoute()
                                    }
                                )
                            }

                            if (bankRagEnabled) {
                                Spacer(Modifier.height(8.dp))
                                val activeRag = ragResolvedRoute
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(t.subtleSurface())
                                        .border(1.dp, t.hairlineBorder(), RoundedCornerShape(12.dp))
                                        .clickable { showRagModelSheet = true }
                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.bank_rag_model_slot),
                                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp)
                                        )
                                        Text(
                                            text = activeRag?.modelId ?: bankRagModelId.ifBlank { stringResource(R.string.bank_rag_choose_model) },
                                            style = DW.LabelMedium.copy(
                                                color = if (activeRag != null) t.ob else t.ac,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 12.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (activeRag != null) {
                                            val isLocal = activeRag.isLoopbackEndpoint ||
                                                activeRag.providerType.equals("ollama", ignoreCase = true)
                                            Text(
                                                text = if (isLocal) {
                                                    stringResource(R.string.bank_rag_local_model_detail, activeRag.providerName)
                                                } else {
                                                    stringResource(R.string.bank_rag_remote_model_detail, activeRag.providerName)
                                                },
                                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        V19MicroBadge(
                                            text = stringResource(if (activeRag != null) R.string.bank_common_ready else R.string.bank_rag_pending),
                                            t = t,
                                            tone = if (activeRag != null) BadgeTone.OK else BadgeTone.WARN
                                        )
                                        Text("›", style = DW.LabelLarge.copy(color = t.osv))
                                    }
                                }
                                if (activeRag == null) {
                                    Spacer(Modifier.height(6.dp))
                                    V19WarnBanner(
                                        text = stringResource(R.string.bank_rag_model_not_selected),
                                        tone = BadgeTone.WARN,
                                        t = t
                                    )
                                }
                            }
                        }
                    }

                    if (visibleBanks.isEmpty()) {
                        V19Card(t = t, modifier = Modifier.subTabEntrance(bankHeaderIndex + 2), contentPadding = 14.dp) {
                            Text(
                                text = if (scopeFilter == ExtScope.ENABLED && localBanks.isNotEmpty()) {
                                    stringResource(R.string.bank_extension_none_enabled)
                                } else {
                                    stringResource(R.string.bank_extension_empty)
                                },
                                style = DW.BodySmall.copy(color = t.osv, fontSize = 11.5.sp, lineHeight = 17.sp)
                            )
                        }
                    } else {
                        visibleBanks.forEachIndexed { bankIdx, bank ->
                            V19Card(
                                t = t,
                                modifier = Modifier.subTabEntrance(bankHeaderIndex + 2 + bankIdx),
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
                                            .clickable { onOpenBankDetail(bank.id) },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(if (bank.enabled) t.ok else t.osv.copy(alpha = 0.42f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                bank.name.take(1).uppercase(),
                                                style = DW.LabelLarge.copy(
                                                    color = if (bank.enabled) t.ok.contrastOnColor() else Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            )
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Text(
                                                    bank.name,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                    style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                V19MicroBadge(stringResource(R.string.bank_question_count, bank.questionCount), t)
                                            }
                                            Text(
                                                text = if (bank.description.isNotBlank()) bank.description else stringResource(R.string.bank_extension_manage_hint),
                                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    V19Switch(
                                        checked = bank.enabled,
                                        t = t,
                                        onCheckedChange = { enable ->
                                            if (!isPreview) {
                                                localBanks = localBanks.map {
                                                    if (it.id == bank.id) it.copy(enabled = enable) else it
                                                }
                                                coroutineScope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        BankRepository.getInstance().setBankEnabled(bank.id, enable)
                                                    }
                                                    handledRevision.intValue = ConfigRevision.current
                                                    reloadLocalBanksAsync()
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
                                            .clickable { onOpenBankDetail(bank.id) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("›", style = DW.LabelLarge.copy(color = t.osv))
                                    }
                                }
                            }
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .subTabEntrance(addBankIndex)
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.p.copy(alpha = 0.08f))
                            .border(1.dp, t.p.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .clickable { onOpenBankImport() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.bank_extension_import_button), style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.Bold))
                    }
                }

                if (scopeFilter == ExtScope.ALL || audioAsrEnabled) {
                    V19Card(
                        t = t,
                        modifier = Modifier
                            .fillMaxWidth()
                            .subTabEntrance(addBankIndex + 1)
                            .clickable { onOpenAsrDetail() },
                        cornerRadius = 17.dp,
                        contentPadding = 14.dp
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    stringResource(R.string.asr_extension_card_title),
                                    style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Bold)
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    stringResource(R.string.asr_extension_card_detail),
                                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)
                                )
                            }
                            V19MicroBadge(
                                stringResource(
                                    if (audioAsrEnabled) R.string.asr_extension_enabled
                                    else R.string.asr_extension_configure
                                ),
                                t,
                                tone = if (audioAsrEnabled) BadgeTone.OK else BadgeTone.NEUTRAL
                            )
                        }
                    }
                }
            }
            }
        }

        CollapsingTopAppBar(
            t = t,
            title = stringResource(R.string.tab_extensions),
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f)
        )

        if (showRagModelSheet) {
            V19SheetDialog(
                title = stringResource(R.string.bank_rag_select_model_title),
                t = t,
                onDismiss = { showRagModelSheet = false }
            ) {
                if (ragModelOptions.isEmpty()) {
                    Text(
                        text = stringResource(R.string.bank_rag_no_models),
                        style = DW.BodySmall.copy(color = t.osv, lineHeight = 18.sp)
                    )
                } else {
                    ragModelOptions.forEach { opt ->
                        val selected = opt.providerId == bankRagProviderId && opt.modelId == bankRagModelId
                        SheetChoiceRow(
                            title = opt.modelId,
                            subtitle = if (opt.isLocal) {
                                stringResource(R.string.bank_rag_local_model_picker_detail, opt.providerName)
                            } else {
                                opt.providerName
                            },
                            selected = selected,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                bankRagProviderId = opt.providerId
                                bankRagModelId = opt.modelId
                                writeConfig { BankConfig.saveRagModelSelection(opt.providerId, opt.modelId) }
                                ragResolvedRoute = if (isPreview) null else LocalBankRagEngine.resolveConfiguredRoute()
                                requestDismiss()
                            }
                        )
                    }
                }
            }
        }

        if (showAddMcpSheet) {
            AddMcpServerSheet(
                t = t,
                onDismiss = { showAddMcpSheet = false },
                onSave = { name, transport, endpoint, token ->
                    val newId = "mcp_${System.currentTimeMillis()}"
                    if (!isPreview) {
                        val saved = McpServerStorage.saveServer(
                            McpServerConfig(
                                id = newId,
                                name = name,
                                transport = transport,
                                endpoint = endpoint,
                                authToken = token,
                                enabled = true
                            )
                        )
                        if (!saved) {
                            Toast.makeText(context, R.string.mcp_token_save_failed, Toast.LENGTH_LONG).show()
                            return@AddMcpServerSheet null
                        }
                        reloadAll()
                        Toast.makeText(context, "已保存 MCP 配置：$name", Toast.LENGTH_SHORT).show()
                    }
                    { onOpenMcpDetail(newId) }
                }
            )
        }
    }
}

@Composable
private fun SearchProviderRowContent(
    t: Th,
    row: SearchRowModel,
    isDefault: Boolean,
    onOpenDetail: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit
) {
    val badgeLabel = when {
        row.entry.id == "exa-mcp" -> "MCP · 免 Key"
        row.entry.requiresApiKey -> "API"
        row.entry.apiKeyOptional -> "API · 自建免 Key"
        row.entry.requiresHost -> "LOCAL"
        else -> "FREE"
    }
    val dotBorderColor = if (t.isLiquidGlass) t.ch.dotB else t.gt
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onOpenDetail),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.size(36.dp)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (row.enabled) t.p else t.osv.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        row.entry.name.take(1).uppercase(),
                        style = DW.LabelLarge.copy(
                            color = if (row.enabled) t.p.contrastOnColor() else Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                row.enabled && row.hasCredential -> t.ok
                                row.enabled -> t.ac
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
                        row.entry.name,
                        modifier = Modifier.weight(1f, fill = false),
                        style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    V19MicroBadge(badgeLabel, t)
                    if (isDefault) V19MicroBadge("默认", t, tone = BadgeTone.OK)
                }
                Text(
                    text = when {
                        !row.hasCredential ->
                            if (row.entry.apiKeyOptional) "点击填写 API Key 或自建 Host"
                            else "点击配置 API Key / Host"
                        row.enabled && row.selfHostedKeyless -> "1/1 Tool · 自建免鉴权"
                        row.enabled -> "1/1 Tool · 已就绪"
                        else -> "点击进入详情配置"
                    },
                    style = DW.LabelSmall.copy(
                        color = if (!row.hasCredential && row.enabled) t.ac else t.osv,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        V19Switch(
            checked = row.enabled,
            t = t,
            onCheckedChange = onToggleEnabled
        )
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(t.subtleSurface())
                .border(1.dp, t.hairlineBorder(), RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenDetail),
            contentAlignment = Alignment.Center
        ) {
            Text("›", style = DW.LabelLarge.copy(color = t.osv))
        }
    }
}
