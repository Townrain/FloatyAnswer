package com.hwb.aianswerer.ui.pages.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.vision.OpenAIVisionConfig
import com.hwb.aianswerer.api.vision.OpenAIVisionProvider
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.AppTextField
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.Sep
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal sealed class ConnTest {
    data object Idle : ConnTest()
    data object Testing : ConnTest()
    data class Ok(val ms: Int) : ConnTest()
    data class Fail(val msg: String) : ConnTest()
}

/**
 * 承载 5 项诊断结果的状态容器；由 [com.hwb.aianswerer.ui.pages.SettingsPage] 持有以在切换分段时保留结果，
 * 但仅在 [SettingsAdvancedSegment] 内读取，避免诊断进度变化触发外层设置页重组。
 */
@Stable
internal class SettingsDiagnosticsState {
    var llmTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var vlmTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var searchTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var llmConcurrencyTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var vlmConcurrencyTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var isExporting by mutableStateOf(false)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAdvancedSegment(
    t: Th,
    pageActive: Boolean,
    diagnostics: SettingsDiagnosticsState,
    actionScope: CoroutineScope,
    onExportLogs: (suspend () -> Boolean)?,
    onNotifyFloatingSettings: () -> Unit,
    onToast: (String) -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val handledRevision = remember { mutableIntStateOf(-1) }

    var parallelMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isParallelModeEnabled()) }
    var maxConcurrency by remember { mutableFloatStateOf(if (isPreview) 10f else AppConfig.getMaxConcurrency().toFloat()) }
    var customSystemPrompt by remember { mutableStateOf(if (isPreview) "" else AppConfig.getCustomSystemPrompt()) }
    var customVLMPrompt by remember { mutableStateOf(if (isPreview) "" else AppConfig.getCustomVLMPrompt()) }
    var debugLog by remember { mutableStateOf(if (isPreview) false else AppConfig.isDebugLogEnabled()) }

    fun writeAdvancedConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        onNotifyFloatingSettings()
    }

    SettingsConfigSyncEffect(
        isPreview = isPreview,
        pageActive = pageActive,
        handledRevision = handledRevision
    ) {
        parallelMode = AppConfig.isParallelModeEnabled()
        maxConcurrency = AppConfig.getMaxConcurrency().toFloat()
        customSystemPrompt = AppConfig.getCustomSystemPrompt()
        customVLMPrompt = AppConfig.getCustomVLMPrompt()
        debugLog = AppConfig.isDebugLogEnabled()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2)) {
            SettingsSwitchRow(
                title = "多题并发答题",
                subtitle = "批量录制与一图多题时并行请求模型",
                checked = parallelMode,
                t = t,
                onCheckedChange = {
                    parallelMode = it
                    writeAdvancedConfig { AppConfig.saveParallelMode(it) }
                }
            )
            Sep(t)
            SettingsSliderBlock(
                title = "最大并发请求数 (1–50)",
                valueText = "${maxConcurrency.roundToInt()} 题",
                value = maxConcurrency,
                range = 1f..50f,
                enabled = parallelMode,
                t = t,
                onValueChange = {
                    maxConcurrency = it
                    writeAdvancedConfig { AppConfig.saveMaxConcurrency(it.roundToInt()) }
                }
            )
            if (maxConcurrency > 20f) {
                Spacer(Modifier.height(4.dp))
                V19WarnBanner(
                    text = "⚠ 并发数 > 20 可能触发模型厂商 API 限流 (HTTP 429)",
                    t = t
                )
            }
        }

        // Full 5 diagnostics preserved: LLM/VLM/Search connection + LLM/VLM concurrency
        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
            CardTitleRow("全局链路诊断与并发压测", t, trailingText = "${maxConcurrency.roundToInt()} 并发")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DiagActionTile("⚡ 测试 LLM", diagnostics.llmTest, t, Modifier.weight(1f)) {
                    if (diagnostics.llmTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    val key = AppConfig.getApiKey()
                    val url = AppConfig.getApiUrl()
                    if (key.isBlank()) { onToast("请先在模型厂商设置中配置 LLM API Key"); return@DiagActionTile }
                    diagnostics.llmTest = ConnTest.Testing
                    actionScope.launch { diagnostics.llmTest = testConnection(url, key, "/models") }
                }
                DiagActionTile("⚡ 测试 VLM", diagnostics.vlmTest, t, Modifier.weight(1f)) {
                    if (diagnostics.vlmTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    val key = AppConfig.getVisionApiKey()
                    val url = AppConfig.getVisionBaseUrl()
                    if (key.isBlank()) { onToast("请先在视觉模型设置中配置 API Key"); return@DiagActionTile }
                    diagnostics.vlmTest = ConnTest.Testing
                    actionScope.launch { diagnostics.vlmTest = testConnection(url, key, "/models") }
                }
                DiagActionTile("🔍 测试搜索", diagnostics.searchTest, t, Modifier.weight(1f)) {
                    if (diagnostics.searchTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    val enabled = WebSearchStorage.getEnabledProviders()
                    if (enabled.isEmpty() || enabled.all { it.apiKey.isBlank() && it.requiresApiKey }) {
                        onToast("请先在扩展页启用并配置搜索服务商"); return@DiagActionTile
                    }
                    val provider = enabled.firstOrNull { it.apiKey.isNotBlank() } ?: enabled.first()
                    val targetHost = provider.customApiHost?.takeIf { it.isNotBlank() } ?: provider.apiHost.ifBlank { provider.url }
                    if (targetHost.isBlank()) { onToast("${provider.name} 无需外部连接测试"); return@DiagActionTile }
                    diagnostics.searchTest = ConnTest.Testing
                    actionScope.launch { diagnostics.searchTest = testConnection(targetHost, provider.apiKey) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DiagActionTile("🚀 LLM 并发压测", diagnostics.llmConcurrencyTest, t, Modifier.weight(1f), primary = true) {
                    if (diagnostics.llmConcurrencyTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    val key = AppConfig.getApiKey()
                    if (key.isBlank()) { onToast("请先在模型厂商设置中配置 LLM API Key"); return@DiagActionTile }
                    diagnostics.llmConcurrencyTest = ConnTest.Testing
                    val n = maxConcurrency.roundToInt()
                    actionScope.launch {
                        diagnostics.llmConcurrencyTest = OpenAIClient.getInstance().testConcurrency(concurrency = n).fold(
                            { ms -> ConnTest.Ok(ms.toInt()) },
                            { e -> ConnTest.Fail(e.message ?: "并发测试失败") }
                        )
                    }
                }
                DiagActionTile("🚀 VLM 并发压测", diagnostics.vlmConcurrencyTest, t, Modifier.weight(1f), primary = true) {
                    if (diagnostics.vlmConcurrencyTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    val key = AppConfig.getVisionApiKey()
                    if (key.isBlank()) { onToast("请先在视觉模型设置中配置 API Key"); return@DiagActionTile }
                    diagnostics.vlmConcurrencyTest = ConnTest.Testing
                    val n = maxConcurrency.roundToInt()
                    actionScope.launch {
                        diagnostics.vlmConcurrencyTest = OpenAIVisionProvider.testConcurrency(
                            OpenAIVisionConfig.fromAppConfig(), concurrency = n
                        ).fold(
                            { ms -> ConnTest.Ok(ms.toInt()) },
                            { e -> ConnTest.Fail(e.message ?: "并发测试失败") }
                        )
                    }
                }
            }
            TestResultLine("LLM 连通", diagnostics.llmTest, t)
            TestResultLine("VLM 连通", diagnostics.vlmTest, t)
            TestResultLine("默认搜索", diagnostics.searchTest, t)
            TestResultLine("LLM 并发", diagnostics.llmConcurrencyTest, t)
            TestResultLine("VLM 并发", diagnostics.vlmConcurrencyTest, t)
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(4)) {
            CardTitleRow("自定义提示词", t, trailingText = "留空用内置模板")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                listOf(
                    "+ 极简一行解析" to "请直接给出正确答案，并用一句话说明核心依据。",
                    "+ 标注易错陷阱" to "给出答案后，额外指出本题最容易选错的干扰项原因。",
                    "+ 严格纯答案" to "仅输出最终答案，不要附加多余解释。"
                ).forEach { (label, snippet) ->
                    V19ToggleChip(
                        label = label,
                        selected = false,
                        t = t,
                        onClick = {
                            customSystemPrompt = if (customSystemPrompt.isBlank()) snippet
                            else "$customSystemPrompt\n$snippet"
                            writeAdvancedConfig { AppConfig.saveCustomSystemPrompt(customSystemPrompt) }
                            onToast("已填入提示词模板")
                        }
                    )
                }
            }
            AppTextField(
                value = customSystemPrompt,
                onValueChange = {
                    customSystemPrompt = it
                    writeAdvancedConfig { AppConfig.saveCustomSystemPrompt(it) }
                },
                label = "LLM 系统提示词",
                placeholder = "留空使用内置答题提示词模板...",
                singleLine = false,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            AppTextField(
                value = customVLMPrompt,
                onValueChange = {
                    customVLMPrompt = it
                    writeAdvancedConfig { AppConfig.saveCustomVLMPrompt(it) }
                },
                label = "VLM 视觉提示词",
                placeholder = "留空使用内置图像提题模板...",
                singleLine = false,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(4)) {
            SettingsSwitchRow(
                title = context.getString(R.string.debug_log_toggle),
                subtitle = context.getString(R.string.debug_log_toggle_desc),
                checked = debugLog,
                t = t,
                onCheckedChange = {
                    debugLog = it
                    writeAdvancedConfig { AppConfig.saveDebugLogEnabled(it) }
                    AppLog.refreshDebugState()
                    if (it) AppLog.i("Debug", "Debug logging enabled by user")
                }
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V19ActionButton(
                    text = if (diagnostics.isExporting) "导出中..." else "导出日志 ZIP",
                    t = t,
                    enabled = !diagnostics.isExporting,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (diagnostics.isExporting || isPreview) return@V19ActionButton
                        diagnostics.isExporting = true
                        actionScope.launch {
                            val ok = onExportLogs?.invoke() ?: false
                            diagnostics.isExporting = false
                            onToast(
                                if (ok) context.getString(R.string.debug_export_success)
                                else context.getString(R.string.debug_no_logs)
                            )
                        }
                    }
                )
                V19ActionButton(
                    text = "清理临时缓存",
                    t = t,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (isPreview) return@V19ActionButton
                        actionScope.launch {
                            val freedMb = clearTempCache(context)
                            onToast(
                                if (freedMb > 0.01) {
                                    String.format(Locale.US, "已清理 %.2f MB 临时缓存", freedMb)
                                } else {
                                    "当前暂无可清理的临时缓存"
                                }
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun DiagActionTile(
    label: String,
    state: ConnTest,
    t: Th,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(11.dp)
    val bg = when (state) {
        is ConnTest.Ok -> t.ok.copy(alpha = 0.14f)
        is ConnTest.Fail -> t.err.copy(alpha = 0.14f)
        else -> if (primary) t.p else t.subtleSurface()
    }
    val fg = when (state) {
        is ConnTest.Ok -> t.ok
        is ConnTest.Fail -> t.err
        else -> if (primary) t.p.contrastOnColor() else t.ob
    }
    val border = when (state) {
        is ConnTest.Ok -> t.ok.copy(alpha = 0.35f)
        is ConnTest.Fail -> t.err.copy(alpha = 0.35f)
        else -> if (primary) t.p else t.hairlineBorder()
    }
    Box(
        modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        if (state is ConnTest.Testing) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = fg)
        } else {
            Text(
                text = when (state) {
                    is ConnTest.Ok -> "✓ ${state.ms}ms"
                    is ConnTest.Fail -> "✕ 失败"
                    else -> label
                },
                style = DW.LabelMedium.copy(color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TestResultLine(name: String, state: ConnTest, t: Th) {
    when (state) {
        is ConnTest.Ok -> Text(
            "✓ $name 成功 (${state.ms}ms)",
            style = DW.BodySmall.copy(color = t.ok, fontSize = 11.5.sp),
            modifier = Modifier.padding(top = 6.dp)
        )
        is ConnTest.Fail -> Text(
            "✕ $name 失败：${state.msg}",
            style = DW.BodySmall.copy(color = t.err, fontSize = 11.5.sp),
            modifier = Modifier.padding(top = 6.dp)
        )
        else -> Unit
    }
}

private suspend fun testConnection(apiUrl: String, apiKey: String, path: String = ""): ConnTest {
    return withContext(Dispatchers.IO) {
        try {
            val url = if (path.isNotEmpty()) {
                val base = apiUrl.trimEnd('/')
                val apiBase = if (base.matches(Regex(".*/v\\d+\\w*/.*"))) {
                    Regex("(.*/v\\d+\\w*)/.*").find(base)?.groupValues?.get(1) ?: base
                } else if (base.matches(Regex(".*/v\\d+\\w*$"))) {
                    base
                } else {
                    base.substringBeforeLast("/")
                }
                "$apiBase$path"
            } else apiUrl
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS).build()
            val reqBuilder = Request.Builder().url(url).get()
            if (apiKey.isNotBlank()) reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            val start = System.currentTimeMillis()
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val ms = (System.currentTimeMillis() - start).toInt()
                if (resp.isSuccessful) ConnTest.Ok(ms)
                else ConnTest.Fail("HTTP ${resp.code}")
            }
        } catch (e: Exception) {
            ConnTest.Fail(e.message ?: "未知错误")
        }
    }
}

private suspend fun clearTempCache(context: Context): Double = withContext(Dispatchers.IO) {
    val cacheDir = context.cacheDir ?: return@withContext 0.0
    var freedBytes = 0L
    fun deleteSafely(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteSafely(it) }
            if (file != cacheDir) file.delete()
        } else {
            val len = file.length()
            if (file.delete()) freedBytes += len
        }
    }
    cacheDir.listFiles()?.forEach { child ->
        // 保留调试日志目录，避免误删待导出日志
        if (child.isDirectory && child.name == "logs") return@forEach
        deleteSafely(child)
    }
    freedBytes / (1024.0 * 1024.0)
}
