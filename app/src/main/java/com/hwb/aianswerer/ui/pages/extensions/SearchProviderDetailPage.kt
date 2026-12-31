package com.hwb.aianswerer.ui.pages.extensions

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.api.search.WebSearchDiagnostics
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.WebSearchProviders
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.pages.TestState
import com.hwb.aianswerer.ui.pages.models.ModelConfigField
import com.hwb.aianswerer.ui.pages.models.ModelLinkButton
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.themeBackdrop
import kotlinx.coroutines.launch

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
        LaunchedEffect(searchProviderId) { onBack() }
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
    var concurrencyTestState by remember(searchProviderId) { mutableStateOf<TestState?>(null) }
    // 记录测试发起时是否走免 Key 模式，避免测试后改动 Key 输入框导致旧结果标注错位
    var testUsedKeyless by remember(searchProviderId) { mutableStateOf(false) }
    var concurrencyUsedKeyless by remember(searchProviderId) { mutableStateOf(false) }
    val concurrencyLimit = remember(isPreview) {
        if (isPreview) 10 else AppConfig.getMaxConcurrency().coerceIn(1, WebSearchDiagnostics.MAX_CONCURRENCY_TEST_REQUESTS)
    }
    // Key 可选且非必填的厂商（如 Firecrawl）在 Key 留空时走免 Key 模式
    val isOptionalKey = entry.apiKeyOptional && !entry.requiresApiKey

    fun buildDraftConfig(): LocalWebSearchConfig {
        val trimmedCustomHost = customHost.trim().ifBlank { null }
        return LocalWebSearchConfig(
            id = entry.id,
            name = entry.name,
            apiHost = trimmedCustomHost ?: entry.apiHost,
            url = entry.url,
            requiresApiKey = entry.requiresApiKey,
            requiresHost = entry.requiresHost,
            supportsBasicAuth = entry.supportsBasicAuth,
            websites = entry.websites,
            apiKey = apiKey.trim(),
            enabled = enabled,
            customApiHost = trimmedCustomHost,
            basicAuthUsername = basicUser.trim(),
            basicAuthPassword = basicPass
        )
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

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
        entry.apiKeyOptional -> "API · Key 可选"
        entry.requiresHost -> "LOCAL"
        else -> "FREE"
    }

    Column(Modifier.fillMaxSize().themeBackdrop(t)) {
        ExtensionSubpageTopHeader(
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

                if (entry.requiresApiKey || entry.apiKeyOptional) {
                    ModelConfigField(
                        t = t,
                        label = if (entry.requiresApiKey) "API Key" else "API Key（可选）",
                        hint = if (entry.requiresApiKey) "输入搜索服务 API Key..."
                        else "输入搜索服务 API Key（免 Key 试用或自建实例可留空）...",
                        value = apiKey,
                        onValueChange = { apiKey = it; hasUnsavedDraft = true },
                        isPassword = true
                    )
                    if (isOptionalKey) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "留空时按免 Key 模式调用官方服务：部分网络环境可直接放行，但有额度与速率限制，也可能被官方拒绝（HTTP 401/403）；填写 API Key 可获得稳定配额，自建免鉴权实例可一直留空。",
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 15.sp)
                        )
                    }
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

                V19EqualHeightRow {
                    V19ActionButton(
                        text = if (testState is TestState.Testing) "检测中..." else "测试连接",
                        t = t,
                        enabled = testState !is TestState.Testing,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = {
                            if (isPreview) return@V19ActionButton
                            val draftConfig = buildDraftConfig()
                            testUsedKeyless = isOptionalKey && apiKey.isBlank()
                            testState = TestState.Testing
                            scope.launch {
                                testState = WebSearchDiagnostics.testConnectivity(draftConfig).fold(
                                    { ms -> TestState.Success(ms) },
                                    { e -> TestState.Error(e.message ?: e.javaClass.simpleName) }
                                )
                            }
                        }
                    )
                    V19ActionButton(
                        text = if (concurrencyTestState is TestState.Testing) "并发检测中..." else "并发测试 ($concurrencyLimit)",
                        t = t,
                        enabled = concurrencyTestState !is TestState.Testing,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = {
                            if (isPreview) return@V19ActionButton
                            val draftConfig = buildDraftConfig()
                            concurrencyUsedKeyless = isOptionalKey && apiKey.isBlank()
                            concurrencyTestState = TestState.Testing
                            scope.launch {
                                concurrencyTestState = WebSearchDiagnostics.testConcurrency(
                                    config = draftConfig,
                                    concurrency = concurrencyLimit
                                ).fold(
                                    { ms -> TestState.Success(ms) },
                                    { e -> TestState.Error(e.message ?: e.javaClass.simpleName) }
                                )
                            }
                        }
                    )
                }

                when (val ts = testState) {
                    is TestState.Success -> {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when {
                                ts.ms <= 0 -> "✓ 内置本地搜索就绪"
                                testUsedKeyless -> "✓ 连接正常 (${ts.ms}ms) · 未填 Key，当前为免 Key 模式"
                                else -> "✓ 连接正常 (${ts.ms}ms)"
                            },
                            style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.5.sp)
                        )
                        if (testUsedKeyless) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "官方服务允许免 Key 试用（有额度与速率限制），建议填写 API Key 以获得稳定配额。",
                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 15.sp)
                            )
                        }
                    }
                    is TestState.Error -> {
                        Spacer(Modifier.height(6.dp))
                        Text("✕ 测试失败：${ts.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp))
                    }
                    else -> Unit
                }

                when (val cs = concurrencyTestState) {
                    is TestState.Success -> {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (concurrencyUsedKeyless) "✓ 并发测试 ($concurrencyLimit) 通过 (${cs.ms}ms) · 免 Key 模式"
                            else "✓ 并发测试 ($concurrencyLimit) 通过 (${cs.ms}ms)",
                            style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.5.sp)
                        )
                    }
                    is TestState.Error -> {
                        Spacer(Modifier.height(4.dp))
                        Text("✕ 并发失败：${cs.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp))
                    }
                    else -> Unit
                }

                Spacer(Modifier.height(10.dp))
                V19EqualHeightRow {
                    V19ActionButton(
                        text = if (isDefault) "✓ 当前默认搜索源" else "设为默认搜索源",
                        t = t,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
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
                        text = if (hasUnsavedDraft) "保存配置 *" else "保存配置",
                        t = t,
                        primary = true,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = { saveConfig("${entry.name} 配置已保存") }
                    )
                }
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
