package com.hwb.aianswerer.ui.pages

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.providers.WebSearchProviders
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.pages.models.ModelConfigField
import com.hwb.aianswerer.ui.pages.models.ModelLinkButton
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

// =============================================================================
// 1. Built-in Search Provider Detail Subpage
// =============================================================================

@Composable
fun SearchProviderDetailPage(
    t: Th,
    searchProviderId: String,
    onBack: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val entry = remember(searchProviderId) {
        WebSearchProviders.PROVIDERS.firstOrNull { it.id == searchProviderId }
    }
    if (entry == null) {
        onBack()
        return
    }

    val initialSaved = remember(searchProviderId) {
        if (isPreview) WebSearchStorage.UserWebSearchConfig(enabled = true)
        else WebSearchStorage.getUserConfig(searchProviderId)
    }

    var enabled by remember(searchProviderId) { mutableStateOf(initialSaved.enabled) }
    var customHost by remember(searchProviderId) { mutableStateOf(initialSaved.customApiHost ?: "") }
    var apiKey by remember(searchProviderId) { mutableStateOf(initialSaved.apiKey) }
    var basicUser by remember(searchProviderId) { mutableStateOf(initialSaved.basicAuthUsername) }
    var basicPass by remember(searchProviderId) { mutableStateOf(initialSaved.basicAuthPassword) }
    var hasUnsavedDraft by remember(searchProviderId) { mutableStateOf(false) }
    var isDefault by remember(searchProviderId) {
        mutableStateOf(!isPreview && AppConfig.getWebSearchProvider() == entry.name)
    }
    var testState by remember(searchProviderId) { mutableStateOf<TestState?>(null) }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bgBrush = Brush.linearGradient(
        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
        start = Offset.Zero,
        end = Offset(1200f, 2400f)
    )

    fun saveConfig(toastText: String? = null) {
        if (!isPreview) {
            WebSearchStorage.saveUserConfig(
                entry.id,
                WebSearchStorage.UserWebSearchConfig(
                    enabled = enabled,
                    apiKey = apiKey.trim(),
                    customApiHost = customHost.trim().ifBlank { null },
                    basicAuthUsername = basicUser.trim(),
                    basicAuthPassword = basicPass
                )
            )
        }
        hasUnsavedDraft = false
        if (toastText != null) Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
    }

    val badgeLabel = when {
        entry.id == "exa-mcp" -> "MCP · 免 Key"
        entry.requiresApiKey -> "API"
        entry.requiresHost -> "LOCAL"
        else -> "FREE"
    }

    Column(Modifier.fillMaxSize().background(bgBrush)) {
        SubpageTopHeader(
            title = entry.name,
            checked = enabled,
            t = t,
            onBack = onBack,
            onCheckedChange = { next ->
                enabled = next
                saveConfig()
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
                    Text("搜索服务连接配置", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasUnsavedDraft) V19MicroBadge("未保存", t, tone = BadgeTone.WARN)
                        val lat = (testState as? TestState.Success)?.ms
                        V19MicroBadge(
                            text = if (lat != null) "${lat}ms" else badgeLabel,
                            t = t,
                            tone = if (lat != null) BadgeTone.OK else BadgeTone.NEUTRAL,
                            mono = lat != null
                        )
                    }
                }

                if (entry.requiresHost || entry.apiHost.isNotBlank()) {
                    ModelConfigField(
                        t = t,
                        label = "API Host",
                        hint = entry.apiHost.ifBlank { "如 http://127.0.0.1:8080" },
                        value = customHost.ifBlank { entry.apiHost },
                        onValueChange = { customHost = it; hasUnsavedDraft = true }
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    Text(
                        "Endpoint：内置设备端直连 (${entry.url.ifBlank { "默认引擎" }})",
                        style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    )
                    Spacer(Modifier.height(10.dp))
                }

                if (entry.requiresApiKey) {
                    ModelConfigField(
                        t = t,
                        label = "API Key",
                        hint = "输入搜索服务 API Key...",
                        value = apiKey,
                        onValueChange = { apiKey = it; hasUnsavedDraft = true },
                        isPassword = true
                    )
                    Spacer(Modifier.height(10.dp))
                }

                if (entry.supportsBasicAuth) {
                    ModelConfigField(
                        t = t,
                        label = "Basic Auth 用户名（可选）",
                        hint = "留空则不启用认证",
                        value = basicUser,
                        onValueChange = { basicUser = it; hasUnsavedDraft = true }
                    )
                    Spacer(Modifier.height(8.dp))
                    ModelConfigField(
                        t = t,
                        label = "Basic Auth 密码（可选）",
                        hint = "输入认证密码...",
                        value = basicPass,
                        onValueChange = { basicPass = it; hasUnsavedDraft = true },
                        isPassword = true
                    )
                    Spacer(Modifier.height(10.dp))
                }

                if (entry.websites?.official != null || entry.websites?.apiKey != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        entry.websites.official?.let { ModelLinkButton(t, "官方网站", it) }
                        entry.websites.apiKey?.let { ModelLinkButton(t, "获取 API Key", it) }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V19ActionButton(
                        text = if (isDefault) "✓ 当前默认搜索源" else "设为默认搜索源",
                        t = t,
                        primary = !isDefault,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            enabled = true
                            saveConfig()
                            if (!isPreview) {
                                AppConfig.saveWebSearchProvider(entry.name)
                                WebSearchStorage.saveSearchEnabled(true)
                            }
                            isDefault = true
                            Toast.makeText(context, "已将 ${entry.name} 设为默认搜索源", Toast.LENGTH_SHORT).show()
                        }
                    )
                    V19ActionButton(
                        text = if (testState is TestState.Testing) "检测中..." else "⚡ 测试连接",
                        t = t,
                        enabled = testState !is TestState.Testing,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val endpoint = resolveSearchTestEndpoint(entry.id, customHost.ifBlank { entry.apiHost })
                            if (endpoint.isBlank()) {
                                testState = TestState.Success(0L)
                                return@V19ActionButton
                            }
                            testState = TestState.Testing
                            scope.launch {
                                testState = runSearchConnectivityTest(endpoint, apiKey.trim())
                            }
                        }
                    )
                }

                when (val ts = testState) {
                    is TestState.Success -> {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (ts.ms > 0) "✓ 连接正常 (${ts.ms}ms)" else "✓ 内置本地搜索就绪",
                            style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.5.sp)
                        )
                    }
                    is TestState.Error -> {
                        Spacer(Modifier.height(6.dp))
                        Text("✕ 测试失败：${ts.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp))
                    }
                    else -> Unit
                }

                Spacer(Modifier.height(10.dp))
                V19ActionButton(
                    text = if (hasUnsavedDraft) "保存配置 *" else "保存配置",
                    t = t,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { saveConfig("${entry.name} 配置已保存") }
                )
            }

            V19Card(t = t) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("暴露给模型的 Tool (1)", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
                    V19MicroBadge("Function Calling", t)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.subtleSurface())
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("web_search", style = DW.LabelMedium.copy(color = t.ob, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold))
                            V19MicroBadge("~150t", t, mono = true)
                        }
                        Text(
                            "按题干关键词检索实时网页摘要与外部参考资料",
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)
                        )
                    }
                    V19MicroBadge(if (enabled) "启用" else "停用", t, tone = if (enabled) BadgeTone.OK else BadgeTone.NEUTRAL)
                }
            }
        }
    }
}

private fun resolveSearchTestEndpoint(id: String, baseHost: String): String {
    val clean = baseHost.trim().trimEnd('/')
    if (clean.isBlank()) return ""
    return when (id) {
        "tavily" -> "$clean/search"
        "bocha" -> "$clean/v1/web-search"
        "exa" -> "$clean/search"
        "querit" -> "$clean/v1/search"
        else -> clean
    }
}

private suspend fun runSearchConnectivityTest(endpoint: String, apiKey: String): TestState =
    withContext(Dispatchers.IO) {
        runCatching {
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val body = """{"query":"test","max_results":1}""".toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url(endpoint)
                .post(body)
                .addHeader("Content-Type", "application/json")
                .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
                .build()
            val start = System.currentTimeMillis()
            client.newCall(req).execute().use { resp ->
                val ms = System.currentTimeMillis() - start
                if (resp.isSuccessful) TestState.Success(ms)
                else TestState.Error("HTTP ${resp.code}")
            }
        }.getOrElse { e ->
            TestState.Error(e.message ?: e.javaClass.simpleName)
        }
    }

// =============================================================================
// 2. External MCP Server Detail Subpage
// =============================================================================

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
        onBack()
        return
    }

    var name by remember(mcpServerId) { mutableStateOf(current.name) }
    var transport by remember(mcpServerId) { mutableStateOf(current.transport) }
    var endpoint by remember(mcpServerId) { mutableStateOf(current.endpoint) }
    var token by remember(mcpServerId) { mutableStateOf(current.authToken) }
    var hasUnsavedDraft by remember(mcpServerId) { mutableStateOf(false) }
    var testing by remember(mcpServerId) { mutableStateOf(false) }
    var statusMessage by remember(mcpServerId) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    BackHandler(enabled = showDeleteConfirm) { showDeleteConfirm = false }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bgBrush = Brush.linearGradient(
        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
        start = Offset.Zero,
        end = Offset(1200f, 2400f)
    )

    fun saveServer(next: McpServerConfig, toastText: String? = null) {
        server = next
        if (!isPreview) McpServerStorage.saveServer(next)
        hasUnsavedDraft = false
        if (toastText != null) Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
    }

    Box(Modifier.fillMaxSize().background(bgBrush)) {
        Column(Modifier.fillMaxSize()) {
            SubpageTopHeader(
                title = current.name,
                checked = current.enabled,
                t = t,
                onBack = onBack,
                onCheckedChange = { enable -> saveServer(current.copy(enabled = enable)) }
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
                    V19ActionButton(
                        text = if (testing) "握手并拉取 Tools 中..." else "⚡ 测试连接并刷新 Tools",
                        t = t,
                        enabled = !testing,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (isPreview) return@V19ActionButton
                            val candidate = current.copy(
                                name = name.trim().ifBlank { current.name },
                                transport = transport,
                                endpoint = endpoint.trim(),
                                authToken = token.trim()
                            )
                            testing = true
                            statusMessage = null
                            scope.launch {
                                val res = McpRegistry.client.testAndListTools(candidate)
                                testing = false
                                res.fold(
                                    onSuccess = { hs ->
                                        val updated = candidate.copy(
                                            tools = hs.tools,
                                            lastLatencyMs = hs.latencyMs.toInt()
                                        )
                                        saveServer(updated)
                                        statusMessage = true to "握手成功 · 发现 ${hs.tools.size} 个工具 (${hs.latencyMs}ms)"
                                    },
                                    onFailure = { e ->
                                        statusMessage = false to (e.message ?: "MCP 握手失败")
                                    }
                                )
                            }
                        }
                    )

                    statusMessage?.let { (ok, msg) ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (ok) "✓ $msg" else "✕ $msg",
                            style = DW.LabelSmall.copy(color = if (ok) t.ok else t.err, fontSize = 11.5.sp)
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        V19ActionButton(
                            text = if (hasUnsavedDraft) "保存配置 *" else "保存配置",
                            t = t,
                            primary = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val trimmedEp = endpoint.trim()
                                if (!trimmedEp.startsWith("http://") && !trimmedEp.startsWith("https://")) {
                                    statusMessage = false to "Endpoint 必须以 http:// 或 https:// 开头"
                                    return@V19ActionButton
                                }
                                saveServer(
                                    current.copy(
                                        name = name.trim().ifBlank { current.name },
                                        transport = transport,
                                        endpoint = trimmedEp,
                                        authToken = token.trim()
                                    ),
                                    "MCP Server 配置已保存"
                                )
                            }
                        )
                        V19ActionButton(
                            text = "删除",
                            t = t,
                            danger = true,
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
                                "尚未拉取工具清单，点击上方「测试连接并刷新 Tools」完成握手即可发现该 Server 提供的所有工具。"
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
                                            val updatedTools = current.tools.map {
                                                if (it.name == tool.name) it.copy(enabled = enableTool) else it
                                            }
                                            saveServer(current.copy(tools = updatedTools))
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
                    if (!isPreview) McpServerStorage.deleteServer(current.id)
                    showDeleteConfirm = false
                    onBack()
                },
                dismissText = "取消",
                onDismissAction = { showDeleteConfirm = false }
            )
        }
    }
}

@Composable
private fun SubpageTopHeader(
    title: String,
    checked: Boolean,
    t: Th,
    onBack: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = statusTop + 8.dp, start = 16.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(t.subtleSurface())
                .border(1.dp, t.hairlineBorder(), RoundedCornerShape(10.dp))
                .clickable(onClick = onBack)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(LocalIcons.ArrowBack, contentDescription = "返回", tint = t.ob, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("返回", style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold))
        }
        Text(
            text = title,
            style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 15.5.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
        )
        V19Switch(checked = checked, t = t, onCheckedChange = onCheckedChange)
    }
}
