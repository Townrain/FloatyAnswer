package com.hwb.aianswerer.ui.pages

import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.providers.WebSearchProviderEntry
import com.hwb.aianswerer.providers.WebSearchProviders
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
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

@Preview(showSystemUi = true, showBackground = true, name = "扩展 v1.9 — Light")
@Composable private fun ExtensionsLightPreview() = Themed(LH) { t ->
    ExtensionsPage(t, onOpenSearchDetail = {}, onOpenMcpDetail = {})
}

@Preview(showSystemUi = true, showBackground = true, name = "扩展 v1.9 — Dark")
@Composable private fun ExtensionsDarkPreview() = Themed(DH) { t ->
    ExtensionsPage(t, onOpenSearchDetail = {}, onOpenMcpDetail = {})
}

private enum class ExtScope { ENABLED, ALL }

private data class SearchRowModel(
    val entry: WebSearchProviderEntry,
    val enabled: Boolean,
    val hasCredential: Boolean,
    /** API Key 可选但未填写：走免 Key 试用模式 */
    val keylessMode: Boolean = false
)

private fun buildSearchRows(isPreview: Boolean): List<SearchRowModel> =
    if (isPreview) {
        WebSearchProviders.PROVIDERS.mapIndexed { idx, entry ->
            SearchRowModel(
                entry,
                enabled = idx == 0 || entry.id == "exa-mcp",
                hasCredential = true,
                keylessMode = entry.apiKeyOptional
            )
        }
    } else {
        WebSearchProviders.PROVIDERS.map { entry ->
            val cfg = WebSearchStorage.getUserConfig(entry.id)
            val credOk = when {
                entry.requiresApiKey -> cfg.apiKey.isNotBlank()
                entry.requiresHost -> !cfg.customApiHost.isNullOrBlank()
                else -> true
            }
            SearchRowModel(
                entry = entry,
                enabled = cfg.enabled,
                hasCredential = credOk,
                keylessMode = entry.apiKeyOptional && cfg.apiKey.isBlank()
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
    var scopeFilter by rememberSaveable { mutableStateOf(ExtScope.ALL) }
    var showAddMcpSheet by remember { mutableStateOf(false) }
    val subTabAnim = rememberSubTabEntranceState()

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
        handledRevision.intValue = revision
    }

    fun writeConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
    }

    LaunchedEffect(pageActive) {
        if (!pageActive) showAddMcpSheet = false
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
    val totalEnabled = enabledSearchCount + enabledMcpCount
    val totalAll = searchRows.size + mcpServers.size

    val visibleSearch = if (scopeFilter == ExtScope.ENABLED) searchRows.filter { it.enabled } else searchRows
    val visibleMcp = if (scopeFilter == ExtScope.ENABLED) mcpServers.filter { it.enabled } else mcpServers

    // 子标签内容入场：标题 + 行（无行时为空态卡）+ 标题 + 行 + 添加按钮，从上到下依次错峰。
    fun subTabItemCount(scope: ExtScope): Int {
        val searchCount = if (scope == ExtScope.ENABLED) searchRows.count { it.enabled } else searchRows.size
        val mcpCount = if (scope == ExtScope.ENABLED) mcpServers.count { it.enabled } else mcpServers.size
        return 1 + searchCount.coerceAtLeast(1) + 1 + mcpCount.coerceAtLeast(1) + 1
    }
    val mcpHeaderIndex = 1 + visibleSearch.size.coerceAtLeast(1)
    val addMcpIndex = mcpHeaderIndex + 1 + visibleMcp.size.coerceAtLeast(1)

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
                    Text(
                        "联网搜索（内置 · ${visibleSearch.size}）",
                        style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.Bold, fontSize = 11.5.sp),
                        modifier = Modifier.subTabEntrance(0).padding(horizontal = 4.dp)
                    )

                    if (visibleSearch.isEmpty()) {
                        V19Card(t = t, modifier = Modifier.subTabEntrance(1), contentPadding = 14.dp) {
                            Text("暂未启用任何联网搜索服务，请切换至「全部扩展」点击进入配置。", style = DW.BodySmall.copy(color = t.osv))
                        }
                    } else {
                        visibleSearch.forEachIndexed { rowIndex, row ->
                            val isDefault = row.enabled && (defaultSearchName == row.entry.name || (defaultSearchName.isBlank() && row == visibleSearch.firstOrNull { it.enabled }))
                            val badgeLabel = when {
                                row.entry.id == "exa-mcp" -> "MCP · 免 Key"
                                row.entry.requiresApiKey -> "API"
                                row.entry.apiKeyOptional -> "API · Key 可选"
                                row.entry.requiresHost -> "LOCAL"
                                else -> "FREE"
                            }
                            V19Card(
                                t = t,
                                modifier = Modifier.subTabEntrance(1 + rowIndex),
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
                                            .clickable { onOpenSearchDetail(row.entry.id) },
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
                                                    .border(1.5.dp, t.bg1, CircleShape)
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
                                                    !row.hasCredential -> "点击配置 API Key / Host"
                                                    row.enabled && row.keylessMode -> "1/1 Tool · 免 Key 模式（点此可填 Key）"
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
                                        onCheckedChange = { enable ->
                                            if (isPreview) return@V19Switch
                                            if (enable && !row.hasCredential) {
                                                Toast.makeText(context, "请先为 ${row.entry.name} 填写 API Key 或 Host", Toast.LENGTH_SHORT).show()
                                                onOpenSearchDetail(row.entry.id)
                                                return@V19Switch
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
                                    )
                                    Box(
                                        Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(t.subtleSurface())
                                            .border(1.dp, t.hairlineBorder(), RoundedCornerShape(8.dp))
                                            .clickable { onOpenSearchDetail(row.entry.id) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("›", style = DW.LabelLarge.copy(color = t.osv))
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
