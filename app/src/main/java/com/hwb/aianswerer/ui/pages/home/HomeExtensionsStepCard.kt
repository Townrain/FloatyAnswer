package com.hwb.aianswerer.ui.pages.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19AccordionDrawer
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19FlushCard
import com.hwb.aianswerer.ui.components.V19HelpHint
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SelectionTile
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

/**
 * Step 03 · 扩展能力（联网搜索源、外部 MCP 摘要与调用策略抽屉）。
 * MCP 列表与调用策略状态仅驻留于本卡内部，切换 MCP 开关或策略时不触发整页重组。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeExtensionsStepCard(
    t: Th,
    llmSupportsTools: Boolean,
    searchGlobalEnabled: Boolean,
    activeSearchProviderName: String?,
    hasEnabledSearchProviders: Boolean,
    externalSyncVersion: Int,
    onOpenExtensionsTab: () -> Unit,
    onOpenSearchSheet: () -> Unit,
    onSearchGlobalEnabledChange: (Boolean) -> Unit,
    onWriteLocalConfig: (notifyOverlay: Boolean, block: () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val isPreview = LocalInspectionMode.current

    var toolPolicy by remember { mutableStateOf(if (isPreview) McpToolPolicy.AUTO else McpServerStorage.getToolPolicy()) }
    var mcpServers by remember {
        mutableStateOf<List<McpServerConfig>>(if (isPreview) emptyList() else McpServerStorage.getServers())
    }
    var drawerOpen by remember { mutableStateOf(false) }

    LaunchedEffect(externalSyncVersion) {
        if (isPreview || externalSyncVersion == 0) return@LaunchedEffect
        toolPolicy = McpServerStorage.getToolPolicy()
        mcpServers = McpServerStorage.getServers()
    }

    val enabledMcpServers = remember(mcpServers) { mcpServers.filter { it.enabled } }
    val searchActive = searchGlobalEnabled && activeSearchProviderName != null
    val mcpClientReady = McpRegistry.isClientReady()
    val mcpActive = enabledMcpServers.isNotEmpty() && mcpClientReady

    V19FlushCard(t = t, modifier = modifier) {
        val (extBadgeText, extBadgeTone) = when {
            !llmSupportsTools -> "已旁路" to BadgeTone.WARN
            searchActive && mcpActive -> "搜索 & MCP 就绪" to BadgeTone.OK
            mcpActive -> "MCP 就绪" to BadgeTone.OK
            searchActive -> "搜索就绪" to BadgeTone.OK
            else -> "已暂停" to BadgeTone.NEUTRAL
        }
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StepCardHeader(
                stepNumber = "03",
                title = "扩展能力",
                t = t,
                badges = { V19MicroBadge(extBadgeText, t, tone = extBadgeTone) },
                trailingLink = "全部扩展 ›",
                onTrailingClick = onOpenExtensionsTab
            )

            V19EqualHeightRow {
                V19SelectionTile(
                    topLabel = "联网搜索",
                    value = activeSearchProviderName ?: "已关闭",
                    subtitle = if (activeSearchProviderName != null) "默认源 · 点击切换" else "点击选择默认搜索源",
                    highlighted = searchGlobalEnabled && activeSearchProviderName != null && llmSupportsTools,
                    monoValue = false,
                    t = t,
                    onClick = {
                        if (!hasEnabledSearchProviders) onOpenExtensionsTab() else onOpenSearchSheet()
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                V19SelectionTile(
                    topLabel = "外部 MCP",
                    value = when {
                        enabledMcpServers.isNotEmpty() -> "${enabledMcpServers.size} 个已启用"
                        mcpClientReady -> "未启用"
                        else -> "预留接口"
                    },
                    subtitle = if (enabledMcpServers.isNotEmpty()) {
                        enabledMcpServers.joinToString(" · ") { it.name }
                    } else {
                        if (mcpClientReady) "点击管理 MCP" else "接口就绪 · 待接入协议"
                    },
                    highlighted = mcpActive && llmSupportsTools,
                    trailingHint = "›",
                    monoValue = false,
                    t = t,
                    onClick = onOpenExtensionsTab,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        }

        val policyLabel = if (toolPolicy == McpToolPolicy.AUTO) "按需自动调用" else "仅不确定时调用"
        V19AccordionDrawer(
            summary = "调用策略：$policyLabel · 联网搜索${if (searchGlobalEnabled) "开" else "关"}",
            expanded = drawerOpen,
            t = t,
            onToggle = { drawerOpen = !drawerOpen }
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("启用联网搜索 (Web Search)", style = DW.BodySmall.copy(color = t.ob, fontSize = 12.sp))
                    V19HelpHint(
                        title = "启用联网搜索",
                        message = "允许支持工具调用的 LLM 在需要时查询已配置的搜索源，补充近期信息并帮助核对时效性内容。它适合新闻、最新政策或版本信息等问题，通常能减少仅凭模型旧知识作答的情况。搜索需要已启用的搜索源和支持 Tools 的模型，响应可能稍慢，检索结果仍需结合来源判断。",
                        t = t
                    )
                }
                V19Switch(
                    checked = searchGlobalEnabled,
                    t = t,
                    onCheckedChange = onSearchGlobalEnabledChange
                )
            }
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
                    onWriteLocalConfig(false) { McpServerStorage.saveToolPolicy(policy) }
                }
            )
            if (mcpServers.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    mcpServers.forEach { server ->
                        V19ToggleChip(
                            label = server.name,
                            selected = server.enabled,
                            t = t,
                            onClick = {
                                if (!isPreview) {
                                    onWriteLocalConfig(false) {
                                        McpServerStorage.setServerEnabled(server.id, !server.enabled)
                                    }
                                    mcpServers = McpServerStorage.getServers()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
