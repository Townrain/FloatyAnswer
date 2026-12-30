package com.hwb.aianswerer.ui.pages.extensions

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.pages.models.ModelConfigField
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.themeBackdrop
import kotlinx.coroutines.launch

@Composable
fun McpServerDetailPage(
    t: Th,
    mcpServerId: String,
    onBack: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var server by remember(mcpServerId) {
        val loaded = if (isPreview) {
            McpServerConfig(
                id = mcpServerId,
                name = "本地题库 MCP",
                transport = McpTransport.SSE,
                endpoint = "http://127.0.0.1:3001/sse"
            )
        } else {
            McpServerStorage.getServers().firstOrNull { it.id == mcpServerId }
        }
        mutableStateOf(loaded)
    }

    val current = server
    if (current == null) {
        LaunchedEffect(mcpServerId) { onBack() }
        return
    }

    var name by remember(mcpServerId) { mutableStateOf(current.name) }
    var transport by remember(mcpServerId) { mutableStateOf(current.transport) }
    var endpoint by remember(mcpServerId) { mutableStateOf(current.endpoint) }
    var token by remember(mcpServerId) { mutableStateOf(current.authToken) }
    var hasUnsavedDraft by remember(mcpServerId) { mutableStateOf(false) }
    var testing by remember(mcpServerId) { mutableStateOf(false) }
    var concurrencyTesting by remember(mcpServerId) { mutableStateOf(false) }
    var statusMessage by remember(mcpServerId) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var concurrencyStatus by remember(mcpServerId) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val concurrencyLimit = remember(isPreview) {
        if (isPreview) 10 else AppConfig.getMaxConcurrency().coerceIn(1, McpRegistry.MAX_CONCURRENCY_TEST_REQUESTS)
    }

    BackHandler(enabled = showDeleteConfirm) { showDeleteConfirm = false }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    fun connectionConfigMatches(a: McpServerConfig, b: McpServerConfig): Boolean =
        a.endpoint.trim() == b.endpoint.trim() &&
            a.transport == b.transport &&
            a.authToken.trim() == b.authToken.trim()

    fun loadLatestServer(): McpServerConfig? =
        if (isPreview) server else McpServerStorage.getServers().firstOrNull { it.id == mcpServerId }

    fun saveServer(next: McpServerConfig, saveDraft: Boolean = false, toastText: String? = null): Boolean {
        val currentToken = loadLatestServer()?.authToken ?: server?.authToken.orEmpty()
        val updateToken = saveDraft && next.authToken != currentToken
        if (!isPreview && !McpServerStorage.saveServer(next, updateToken = updateToken)) {
            statusMessage = false to context.getString(R.string.mcp_token_save_failed)
            return false
        }
        server = next
        if (saveDraft) {
            hasUnsavedDraft = name.trim().ifBlank { next.name } != next.name ||
                transport != next.transport || endpoint.trim() != next.endpoint || token.trim() != next.authToken
            statusMessage = null
        }
        if (toastText != null) Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
        return true
    }

    // 新添加的 MCP Server 首次进入详情页且尚无工具清单时，自动握手拉取 Tools，免去手动点击
    var autoHandshakeAttempted by rememberSaveable(mcpServerId) { mutableStateOf(false) }
    LaunchedEffect(mcpServerId) {
        val target = server ?: return@LaunchedEffect
        if (isPreview || autoHandshakeAttempted || !target.enabled || target.tools.isNotEmpty()) return@LaunchedEffect
        if (!McpRegistry.isClientReady()) return@LaunchedEffect
        autoHandshakeAttempted = true
        testing = true
        statusMessage = null
        val res = try {
            McpRegistry.client.testAndListTools(target)
        } finally {
            testing = false
        }
        res.fold(
            onSuccess = { hs ->
                val latest = loadLatestServer() ?: return@fold
                if (!connectionConfigMatches(latest, target)) {
                    statusMessage = false to "配置已在握手中变更，请重新测试刷新"
                    return@fold
                }
                val mergedTools = McpRegistry.mergeRefreshedTools(latest.tools, hs.tools)
                val updated = latest.copy(tools = mergedTools, lastLatencyMs = hs.latencyMs.toInt())
                if (saveServer(updated, saveDraft = false)) {
                    statusMessage = if (mergedTools.isEmpty()) {
                        false to "握手成功，但该 Server 未提供任何工具"
                    } else {
                        true to "已自动握手 · 发现 ${mergedTools.size} 个工具 (${hs.latencyMs}ms)"
                    }
                }
            },
            onFailure = { e ->
                statusMessage = false to ("自动握手失败：" + (e.message ?: "MCP 握手失败"))
            }
        )
    }

    Box(Modifier.fillMaxSize().themeBackdrop(t)) {
        Column(Modifier.fillMaxSize()) {
            ExtensionSubpageTopHeader(
                title = current.name,
                checked = current.enabled,
                t = t,
                onBack = onBack,
                onCheckedChange = { enable ->
                    val latest = loadLatestServer() ?: current
                    saveServer(latest.copy(enabled = enable))
                }
            )

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .padding(bottom = 28.dp + navBottom),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                V19Card(t = t) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("MCP Server 连接配置", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (hasUnsavedDraft) V19MicroBadge("未保存", t, tone = BadgeTone.WARN)
                            val lat = current.lastLatencyMs
                            V19MicroBadge(
                                text = if (lat != null) "${lat}ms" else if (McpRegistry.isClientReady()) "协议就绪" else "预留接口",
                                t = t,
                                tone = if (lat != null) BadgeTone.OK else BadgeTone.NEUTRAL,
                                mono = lat != null
                            )
                        }
                    }

                    ModelConfigField(
                        t = t,
                        label = "服务名称",
                        hint = "如：本地题库 MCP",
                        value = name,
                        onValueChange = { name = it; hasUnsavedDraft = true }
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("传输协议 (Transport)", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 6.dp))
                    V19SegmentedBar(
                        options = McpTransport.entries.map { SegmentOption(it, it.displayName) },
                        selected = transport,
                        compact = true,
                        t = t,
                        onSelect = { transport = it; hasUnsavedDraft = true }
                    )
                    Spacer(Modifier.height(10.dp))
                    ModelConfigField(
                        t = t,
                        label = "Endpoint URL",
                        hint = "http://127.0.0.1:3001/sse 或 https://.../mcp",
                        value = endpoint,
                        onValueChange = { endpoint = it; hasUnsavedDraft = true }
                    )
                    Spacer(Modifier.height(10.dp))
                    ModelConfigField(
                        t = t,
                        label = "鉴权 Token（可选，加密存储）",
                        hint = "Bearer ...",
                        value = token,
                        onValueChange = { token = it; hasUnsavedDraft = true },
                        isPassword = true
                    )

                    Spacer(Modifier.height(12.dp))
                    V19EqualHeightRow {
                        V19ActionButton(
                            text = if (testing) "握手中..." else "测试并刷新 Tools",
                            t = t,
                            enabled = !testing,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                if (isPreview) return@V19ActionButton
                                val base = loadLatestServer() ?: current
                                val candidate = base.copy(
                                    name = name.trim().ifBlank { base.name },
                                    transport = transport,
                                    endpoint = endpoint.trim(),
                                    authToken = token.trim()
                                )
                                testing = true
                                statusMessage = null
                                scope.launch {
                                    val res = try {
                                        McpRegistry.client.testAndListTools(candidate)
                                    } finally {
                                        testing = false
                                    }
                                    res.fold(
                                        onSuccess = { hs ->
                                            val latest = loadLatestServer() ?: return@fold
                                            if (connectionConfigMatches(latest, candidate)) {
                                                val mergedTools = McpRegistry.mergeRefreshedTools(latest.tools, hs.tools)
                                                val updated = latest.copy(
                                                    tools = mergedTools,
                                                    lastLatencyMs = hs.latencyMs.toInt()
                                                )
                                                if (saveServer(updated, saveDraft = false)) {
                                                    statusMessage = if (mergedTools.isEmpty()) {
                                                        false to "握手成功，但该 Server 未提供任何工具"
                                                    } else {
                                                        true to "握手成功 · 发现 ${mergedTools.size} 个工具 (${hs.latencyMs}ms)"
                                                    }
                                                }
                                            } else {
                                                val draftStillMatches =
                                                    endpoint.trim() == candidate.endpoint &&
                                                        transport == candidate.transport &&
                                                        token.trim() == candidate.authToken
                                                statusMessage = if (draftStillMatches) {
                                                    true to "测试连通成功 · 发现 ${hs.tools.size} 个工具 (${hs.latencyMs}ms)，请先点击「保存配置」再刷新工具清单"
                                                } else {
                                                    false to "配置已在测试过程中变更，请重新测试刷新"
                                                }
                                            }
                                        },
                                        onFailure = { e ->
                                            statusMessage = false to (e.message ?: "MCP 握手失败")
                                        }
                                    )
                                }
                            }
                        )
                        V19ActionButton(
                            text = if (concurrencyTesting) "并发检测中..." else "并发测试 ($concurrencyLimit)",
                            t = t,
                            enabled = !concurrencyTesting,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                if (isPreview) return@V19ActionButton
                                val candidate = current.copy(
                                    name = name.trim().ifBlank { current.name },
                                    transport = transport,
                                    endpoint = endpoint.trim(),
                                    authToken = token.trim()
                                )
                                concurrencyTesting = true
                                concurrencyStatus = null
                                scope.launch {
                                    val res = McpRegistry.testConcurrency(candidate, concurrencyLimit)
                                    concurrencyTesting = false
                                    res.fold(
                                        onSuccess = { ms ->
                                            concurrencyStatus = true to "并发测试 ($concurrencyLimit) 通过 (${ms}ms)"
                                        },
                                        onFailure = { e ->
                                            concurrencyStatus = false to (e.message ?: "MCP 并发测试失败")
                                        }
                                    )
                                }
                            }
                        )
                    }

                    statusMessage?.let { (ok, msg) ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (ok) "✓ $msg" else "✕ $msg",
                            style = DW.LabelSmall.copy(color = if (ok) t.ok else t.err, fontSize = 11.5.sp)
                        )
                    }

                    concurrencyStatus?.let { (ok, msg) ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (ok) "✓ $msg" else "✕ $msg",
                            style = DW.LabelSmall.copy(color = if (ok) t.ok else t.err, fontSize = 11.5.sp)
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    V19EqualHeightRow {
                        V19ActionButton(
                            text = if (hasUnsavedDraft) "保存配置 *" else "保存配置",
                            t = t,
                            primary = true,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                val trimmedEp = endpoint.trim()
                                if (!trimmedEp.startsWith("http://") && !trimmedEp.startsWith("https://")) {
                                    statusMessage = false to "Endpoint 必须以 http:// 或 https:// 开头"
                                    return@V19ActionButton
                                }
                                val latest = loadLatestServer() ?: current
                                val endpointOrTransportChanged =
                                    latest.endpoint.trim() != trimmedEp || latest.transport != transport
                                saveServer(
                                    latest.copy(
                                        name = name.trim().ifBlank { latest.name },
                                        transport = transport,
                                        endpoint = trimmedEp,
                                        authToken = token.trim(),
                                        tools = if (endpointOrTransportChanged) emptyList() else latest.tools,
                                        lastLatencyMs = if (endpointOrTransportChanged) null else latest.lastLatencyMs
                                    ),
                                    saveDraft = true,
                                    toastText = if (endpointOrTransportChanged) {
                                        "MCP Server 配置已保存，请重新刷新 Tools"
                                    } else {
                                        "MCP Server 配置已保存"
                                    }
                                )
                            }
                        )
                        V19ActionButton(
                            text = "删除",
                            t = t,
                            danger = true,
                            modifier = Modifier.fillMaxHeight(),
                            onClick = { showDeleteConfirm = true }
                        )
                    }
                }

                // ── Exposed Tools Card ──
                V19Card(t = t) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "暴露给模型的 Tools (${current.tools.size})",
                            style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        )
                        Text("按需开关节省上下文", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp))
                    }

                    if (current.tools.isEmpty()) {
                        Text(
                            text = if (McpRegistry.isClientReady()) {
                                "尚未拉取工具清单，点击上方「测试并刷新 Tools」完成握手即可发现该 Server 提供的所有工具。"
                            } else {
                                "当前已预留 McpClient 扩展接口，尚未注册 MCP 协议实现。后续通过 McpRegistry.registerClient(...) 接入后，点击上方刷新按钮即可在此逐个控制暴露给模型的 Tools。"
                            },
                            style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp, lineHeight = 18.sp)
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            current.tools.forEach { tool ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(t.subtleSurface())
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Text(
                                                tool.name,
                                                style = DW.LabelMedium.copy(color = t.ob, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (tool.estimatedTokens > 0) {
                                                V19MicroBadge("~${tool.estimatedTokens}t", t, mono = true)
                                            }
                                        }
                                        if (tool.description.isNotBlank()) {
                                            Text(
                                                tool.description,
                                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    V19Switch(
                                        checked = tool.enabled,
                                        t = t,
                                        onCheckedChange = { enableTool ->
                                            val latest = loadLatestServer() ?: current
                                            val updatedTools = latest.tools.map {
                                                if (it.name == tool.name) it.copy(enabled = enableTool) else it
                                            }
                                            saveServer(latest.copy(tools = updatedTools))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showDeleteConfirm) {
            PremiumDialog(
                onDismiss = { showDeleteConfirm = false },
                title = "删除 MCP Server",
                message = "确定要移除「${current.name}」及其加密令牌配置吗？",
                confirmText = "删除",
                onConfirm = {
                    showDeleteConfirm = false
                    if (isPreview || McpServerStorage.deleteServer(current.id)) {
                        onBack()
                    } else {
                        statusMessage = false to context.getString(R.string.mcp_token_save_failed)
                    }
                },
                dismissText = "取消",
                onDismissAction = { showDeleteConfirm = false }
            )
        }
    }
}
