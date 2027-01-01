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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.api.diagnostics.ExtensionAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.ModelAvailabilityChecker
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.ui.components.AppTextField
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.navigation.excludeTabSwipe
import com.hwb.aianswerer.ui.navigation.subTabEntrance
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
import java.io.File
import kotlin.math.roundToInt
import java.util.Locale

private val CONCURRENCY_PRESETS = listOf(1, 3, 5, 10, 20, 50)

internal sealed class ConnTest {
    data object Idle : ConnTest()
    data object Testing : ConnTest()
    data class Ok(val ms: Int) : ConnTest()
    data class Fail(val msg: String) : ConnTest()
}

/**
 * 承载 3 项单路诊断结果的状态容器；由 [com.hwb.aianswerer.ui.pages.SettingsPage] 持有以在切换分段时保留结果，
 * 但仅在 [SettingsAdvancedSegment] 内读取，避免诊断进度变化触发外层设置页重组。
 */
@Stable
internal class SettingsDiagnosticsState {
    var llmTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var vlmTest by mutableStateOf<ConnTest>(ConnTest.Idle)
    var searchTest by mutableStateOf<ConnTest>(ConnTest.Idle)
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
    val focusManager = LocalFocusManager.current
    val handledRevision = remember { mutableIntStateOf(-1) }

    var parallelMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isParallelModeEnabled()) }
    var maxConcurrency by remember { mutableIntStateOf(if (isPreview) 10 else AppConfig.getMaxConcurrency()) }
    var sliderConcurrency by remember { mutableIntStateOf(maxConcurrency) }
    var customConcurrencyInput by remember { mutableStateOf(maxConcurrency.toString()) }
    var concurrencyError by remember { mutableStateOf<String?>(null) }
    var customSystemPrompt by remember { mutableStateOf(if (isPreview) "" else AppConfig.getCustomSystemPrompt()) }
    var customVLMPrompt by remember { mutableStateOf(if (isPreview) "" else AppConfig.getCustomVLMPrompt()) }
    var debugLog by remember { mutableStateOf(if (isPreview) false else AppConfig.isDebugLogEnabled()) }

    fun writeAdvancedConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        onNotifyFloatingSettings()
    }

    fun applyConcurrency(value: Int, showToast: Boolean = false) {
        val clamped = value.coerceIn(AppConfig.MIN_CONCURRENCY, AppConfig.MAX_CONCURRENCY)
        maxConcurrency = clamped
        sliderConcurrency = clamped
        customConcurrencyInput = clamped.toString()
        concurrencyError = null
        writeAdvancedConfig { AppConfig.saveMaxConcurrency(clamped) }
        if (showToast) onToast("最大并发数已设为 $clamped")
    }

    fun commitCustomConcurrency() {
        val parsed = customConcurrencyInput.trim().toIntOrNull()
        if (parsed == null || parsed !in AppConfig.MIN_CONCURRENCY..AppConfig.MAX_CONCURRENCY) {
            concurrencyError = "请输入 ${AppConfig.MIN_CONCURRENCY}–${AppConfig.MAX_CONCURRENCY} 之间的整数"
            return
        }
        focusManager.clearFocus()
        applyConcurrency(parsed, showToast = true)
    }

    SettingsConfigSyncEffect(
        isPreview = isPreview,
        pageActive = pageActive,
        handledRevision = handledRevision
    ) {
        parallelMode = AppConfig.isParallelModeEnabled()
        val synced = AppConfig.getMaxConcurrency()
        maxConcurrency = synced
        sliderConcurrency = synced
        customConcurrencyInput = synced.toString()
        concurrencyError = null
        customSystemPrompt = AppConfig.getCustomSystemPrompt()
        customVLMPrompt = AppConfig.getCustomVLMPrompt()
        debugLog = AppConfig.isDebugLogEnabled()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2).subTabEntrance(0)) {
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
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .alpha(if (parallelMode) 1f else 0.45f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSliderBlock(
                    title = "最大并发请求数 (${AppConfig.MIN_CONCURRENCY}–${AppConfig.MAX_CONCURRENCY})",
                    valueText = "$sliderConcurrency 题",
                    value = sliderConcurrency.toFloat(),
                    range = AppConfig.MIN_CONCURRENCY.toFloat()..AppConfig.MAX_CONCURRENCY.toFloat(),
                    t = t,
                    steps = 0,
                    enabled = parallelMode,
                    onValueChange = { value ->
                        if (!parallelMode) return@SettingsSliderBlock
                        focusManager.clearFocus()
                        val rounded = value.roundToInt().coerceIn(AppConfig.MIN_CONCURRENCY, AppConfig.MAX_CONCURRENCY)
                        if (rounded != sliderConcurrency) {
                            sliderConcurrency = rounded
                            customConcurrencyInput = rounded.toString()
                            concurrencyError = null
                        }
                    },
                    onValueChangeFinished = {
                        if (parallelMode && sliderConcurrency != maxConcurrency) {
                            applyConcurrency(sliderConcurrency)
                        }
                    }
                )

                V19EqualHeightRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CONCURRENCY_PRESETS.forEach { preset ->
                        V19ToggleChip(
                            label = "$preset",
                            selected = sliderConcurrency == preset,
                            t = t,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                if (!parallelMode) return@V19ToggleChip
                                focusManager.clearFocus()
                                applyConcurrency(preset)
                            }
                        )
                    }
                }

                val isDirty = customConcurrencyInput.trim() != maxConcurrency.toString()
                V19EqualHeightRow {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .excludeTabSwipe()
                            .clip(RoundedCornerShape(10.dp))
                            .background(t.subtleSurface())
                            .border(
                                1.dp,
                                if (concurrencyError != null) t.err.copy(alpha = 0.65f) else t.hairlineBorder(),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (customConcurrencyInput.isEmpty()) {
                            Text(
                                "自定义并发数 (${AppConfig.MIN_CONCURRENCY}–${AppConfig.MAX_CONCURRENCY})",
                                style = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.65f), fontSize = 12.sp)
                            )
                        }
                        BasicTextField(
                            value = customConcurrencyInput,
                            onValueChange = { raw ->
                                customConcurrencyInput = raw.filter { it.isDigit() }.take(3)
                                concurrencyError = null
                            },
                            enabled = parallelMode,
                            singleLine = true,
                            textStyle = DW.BodySmall.copy(
                                color = t.ob,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            ),
                            cursorBrush = SolidColor(t.p),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { commitCustomConcurrency() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    V19ActionButton(
                        text = "应用",
                        t = t,
                        primary = isDirty,
                        enabled = parallelMode && customConcurrencyInput.isNotBlank(),
                        modifier = Modifier.fillMaxHeight(),
                        onClick = { commitCustomConcurrency() }
                    )
                }

                concurrencyError?.let { err ->
                    Text(err, style = DW.LabelSmall.copy(color = t.err, fontSize = 11.sp))
                }
            }

            if (sliderConcurrency > 20) {
                Spacer(Modifier.height(8.dp))
                V19WarnBanner(
                    text = "并发数 > 20 可能触发模型厂商 API 限流 (HTTP 429)",
                    t = t
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "并发测试已接入各模型厂商及扩展详情页，将按此处并发数执行（单次压测上限 ${DynamicApiClient.MAX_CONCURRENCY_TEST_REQUESTS}）。",
                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp)
            )
        }

        // Single-link connectivity diagnostics reusing api/diagnostics checkers
        V19Card(t = t, modifier = Modifier.tabEntrance(3).subTabEntrance(1)) {
            CardTitleRow("全局链路诊断", t)
            V19EqualHeightRow {
                DiagActionTile("测试 LLM", diagnostics.llmTest, t, Modifier.weight(1f).fillMaxHeight()) {
                    if (diagnostics.llmTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    diagnostics.llmTest = ConnTest.Testing
                    actionScope.launch {
                        diagnostics.llmTest = ModelAvailabilityChecker.probeActiveLlm().fold(
                            { ms -> ConnTest.Ok(ms.toInt()) },
                            { e -> ConnTest.Fail(e.message ?: "连接失败") }
                        )
                    }
                }
                DiagActionTile("测试 VLM", diagnostics.vlmTest, t, Modifier.weight(1f).fillMaxHeight()) {
                    if (diagnostics.vlmTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    diagnostics.vlmTest = ConnTest.Testing
                    actionScope.launch {
                        diagnostics.vlmTest = ModelAvailabilityChecker.probeActiveVlm().fold(
                            { ms -> ConnTest.Ok(ms.toInt()) },
                            { e -> ConnTest.Fail(e.message ?: "连接失败") }
                        )
                    }
                }
                DiagActionTile("测试搜索", diagnostics.searchTest, t, Modifier.weight(1f).fillMaxHeight()) {
                    if (diagnostics.searchTest is ConnTest.Testing || isPreview) return@DiagActionTile
                    diagnostics.searchTest = ConnTest.Testing
                    actionScope.launch {
                        diagnostics.searchTest = ExtensionAvailabilityChecker.probeActiveSearch().fold(
                            { ms -> ConnTest.Ok(ms.toInt()) },
                            { e -> ConnTest.Fail(e.message ?: "搜索连接失败") }
                        )
                    }
                }
            }
            TestResultLine("LLM 连通", diagnostics.llmTest, t)
            TestResultLine("VLM 连通", diagnostics.vlmTest, t)
            TestResultLine("默认搜索", diagnostics.searchTest, t)
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(4).subTabEntrance(2)) {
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

        V19Card(t = t, modifier = Modifier.tabEntrance(4).subTabEntrance(3)) {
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
            V19EqualHeightRow {
                V19ActionButton(
                    text = if (diagnostics.isExporting) "导出中..." else "导出日志 ZIP",
                    t = t,
                    enabled = !diagnostics.isExporting,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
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
                    modifier = Modifier.weight(1f).fillMaxHeight(),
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

        V19Card(t = t, modifier = Modifier.tabEntrance(4).subTabEntrance(4)) {
            CardTitleRow("常见问题与使用手册", t)
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                HelpFaqItem(
                    question = "第一次使用时从哪里开始？",
                    answer = "先在「模型」页启用并配置模型厂商与 API Key，再到首页选择 LLM。需要识图时同时选择支持图片输入的 VLM。返回首页运行可用性自检，按结果补齐权限或连接配置。",
                    t = t
                )
                HelpFaqItem(
                    question = "LLM 和 VLM 可以选同一个模型吗？",
                    answer = "可以。若该模型同时支持文字和图片输入，在「当前生效路由」里将两项设为同一厂商、同一模型即可直接调用。若模型不支持图片输入，视觉请求仍无法使用。",
                    t = t
                )
                HelpFaqItem(
                    question = "什么时候应该启用联网搜索？",
                    answer = "问题涉及近期新闻、最新规定、产品版本等时可以启用。需先添加并启用搜索源，且当前 LLM 支持工具调用。检索到的信息也建议核对来源。",
                    t = t
                )
                HelpFaqItem(
                    question = "可用性检测失败后怎么处理？",
                    answer = "先查看失败项和提示，检查相关权限、默认模型或搜索源是否已配置。修正后重新测试。LLM/VLM/搜索的单项连通测试也可在本页的「全局链路诊断」中运行。",
                    t = t
                )
                HelpFaqItem(
                    question = "隐身防截屏的「完全隐身」和「黑块隐身」有什么区别？",
                    answer = "「完全隐身」表示系统放行了跳过截屏合成（setSkipScreenshot），截屏或录屏中会直接露出底层画面，完全隐藏悬浮窗且不留黑块；「黑块隐身」（若本机缺少该系统接口则显示「仅黑块隐身」）表示自动回退为 FLAG_SECURE 安全窗口保护——悬浮窗内容同样不会被截到，但原位置会显示为黑色遮挡块。Android 12+ 可在首页「可用性自检」实测本机效果，实测结果会在系统版本更新后自动重新提醒。",
                    t = t
                )
                HelpFaqItem(
                    question = "并发、提示词和日志分别影响什么？",
                    answer = "多题并发可缩短批量处理时间，但并发过高可能触发厂商限流。自定义提示词会补充 LLM 或 VLM 的任务要求，留空使用内置模板。排查问题时可临时启用调试日志并导出日志 ZIP，分享前请检查其中是否含有敏感内容。",
                    t = t
                )
            }
        }
    }
}

@Composable
private fun HelpFaqItem(question: String, answer: String, t: Th) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(question, style = DW.BodySmall.copy(color = t.ob, fontWeight = FontWeight.SemiBold, fontSize = 12.sp))
        Text(answer, style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 16.sp))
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
            .heightIn(min = 38.dp)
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
