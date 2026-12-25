package com.hwb.aianswerer.ui.pages.models

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.ModelCapacityFormat
import com.hwb.aianswerer.providers.ModelEntry
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

private val REASONING_CHOICES = listOf(
    "" to "跟随全局",
    "off" to "关闭",
    "low" to "Low",
    "medium" to "Medium",
    "high" to "High",
    "max" to "Max"
)

/**
 * 仿 deepseek-harness `ModelRow.tsx` 的可展开编辑模型行：
 * - 折叠态展示模型 ID、别名与能力标签（视觉/语言/联网/推理/容量）；
 * - 点击展开后可自由自定义模型 ID、显示名称、上下文窗口（支持 128K / 1M）、
 *   最大输出 Token、输入模态（文本 / 图片视觉）、工具调用开关、推理强度与温度覆盖。
 */
@Composable
internal fun EditableModelRow(
    t: Th,
    modelId: String,
    config: CustomModelConfig?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdateModel: (oldId: String, updated: CustomModelConfig) -> Unit,
    onResetConfig: (modelId: String) -> Unit,
    onRemove: () -> Unit
) {
    val catalogEntry: ModelEntry? = remember(modelId) { ProviderStorage.findCatalogModel(modelId) }
    val effectiveVision = remember(modelId, config, catalogEntry) {
        config?.inputModalities?.takeIf { it.isNotEmpty() }?.any { it.equals("image", ignoreCase = true) }
            ?: catalogEntry?.inputModalities?.takeIf { it.isNotEmpty() }?.any { it.equals("image", ignoreCase = true) }
            ?: ModelCapabilityChecker.isVisionModel(modelId)
    }
    val effectiveTools = remember(modelId, config) {
        config?.supportsTools ?: ModelCapabilityChecker.isFunctionCallingModel(modelId)
    }
    val effectiveReasoning = remember(modelId, config, catalogEntry) {
        config?.reasoningEffort?.takeIf { it.isNotBlank() }?.let { !it.equals("off", ignoreCase = true) }
            ?: catalogEntry?.reasoning
            ?: ModelCapabilityChecker.isReasoningModel(modelId)
    }
    val displayAlias = config?.displayName?.takeIf { it.isNotBlank() }
        ?: catalogEntry?.name?.takeIf { it.isNotBlank() && !it.equals(modelId, ignoreCase = true) }
    val ctxHint = ModelCapacityFormat.format(catalogEntry?.contextWindow).ifEmpty { "1M" }
    val maxTokHint = ModelCapacityFormat.format(catalogEntry?.maxTokens).ifEmpty { "16K" }
    val chevronRot by animateFloatAsState(if (expanded) 90f else 0f, tween(180), label = "mr_chev")

    // 草稿编辑状态（按 modelId + expanded 重置，避免输入过程中跳动）
    var draftId by remember(modelId) { mutableStateOf(modelId) }
    var draftName by remember(modelId, config?.displayName) { mutableStateOf(config?.displayName ?: "") }
    var draftContext by remember(modelId, config?.contextWindow) {
        mutableStateOf(ModelCapacityFormat.format(config?.contextWindow))
    }
    var draftMaxTokens by remember(modelId, config?.maxTokens) {
        mutableStateOf(ModelCapacityFormat.format(config?.maxTokens))
    }
    var draftTemp by remember(modelId, config?.temperature) {
        mutableStateOf(config?.temperature?.toString() ?: "")
    }

    fun emitUpdated(
        newId: String = draftId.trim().ifEmpty { modelId },
        displayName: String? = draftName.trim().ifEmpty { null },
        inputModalities: List<String>? = config?.inputModalities,
        supportsTools: Boolean? = config?.supportsTools,
        contextWindow: Int? = ModelCapacityFormat.parse(draftContext),
        maxTokens: Int? = ModelCapacityFormat.parse(draftMaxTokens),
        reasoningEffort: String? = config?.reasoningEffort,
        temperature: Double? = draftTemp.trim().toDoubleOrNull()?.coerceIn(0.0, 2.0)
    ) {
        onUpdateModel(
            modelId,
            CustomModelConfig(
                id = newId,
                displayName = displayName,
                inputModalities = inputModalities,
                supportsTools = supportsTools,
                contextWindow = contextWindow,
                maxTokens = maxTokens,
                reasoningEffort = reasoningEffort,
                temperature = temperature
            )
        )
    }

    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(t.p.copy(alpha = if (expanded) (if (t.isLight) 0.08f else 0.13f) else (if (t.isLight) 0.05f else 0.08f)))
            .border(
                1.dp,
                if (expanded) t.p.copy(alpha = 0.35f) else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        // ── 折叠行头 ──
        Row(
            Modifier.fillMaxWidth().clickable { onToggleExpand() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "\u25B8",
                style = DW.LabelSmall.copy(color = t.osv),
                modifier = Modifier.graphicsLayer { rotationZ = chevronRot }.padding(end = 6.dp)
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        modelId,
                        style = DW.BodySmall.copy(color = t.ob, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (config?.hasCustomOverrides() == true) {
                        Spacer(Modifier.width(5.dp))
                        MiniTag("自定义", t.p, t)
                    }
                }
                if (!displayAlias.isNullOrBlank()) {
                    Text(
                        displayAlias,
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (effectiveVision) MiniTag("视觉", Color(0xFF4A90D9), t)
                    MiniTag("语言", Color(0xFF34C759), t)
                    if (effectiveTools) MiniTag("联网", Color(0xFF9B8FF8), t)
                    if (effectiveReasoning) MiniTag("推理", Color(0xFFD4A853), t)
                    val shownCtx = ModelCapacityFormat.format(config?.contextWindow ?: catalogEntry?.contextWindow)
                    if (shownCtx.isNotEmpty()) MiniTag(shownCtx, t.osv, t)
                }
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(t.err.copy(alpha = 0.12f))
                    .clickable { onRemove() },
                contentAlignment = Alignment.Center
            ) {
                Text("\u2212", style = TextStyle(fontSize = 15.sp, color = t.err, fontWeight = FontWeight.Bold))
            }
        }

        // ── 展开态：仿 deepseek-harness 高级字段编辑 ──
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
        ) {
            Column(Modifier.padding(top = 10.dp)) {
                HorizontalDivider(color = t.ac.copy(alpha = 0.12f), thickness = 0.5.dp)
                Spacer(Modifier.height(10.dp))

                // 模型 ID + 显示名称
                CompactTextField(
                    t = t,
                    label = "模型 ID（请求时发送的 wire id）",
                    hint = "如 deepseek-flash / gpt-5",
                    value = draftId,
                    onValueChange = { draftId = it; if (it.isNotBlank()) emitUpdated(newId = it.trim()) }
                )
                Spacer(Modifier.height(8.dp))
                CompactTextField(
                    t = t,
                    label = "显示名称（选填）",
                    hint = catalogEntry?.name ?: modelId,
                    value = draftName,
                    onValueChange = { draftName = it; emitUpdated(displayName = it.trim().ifEmpty { null }) }
                )
                Spacer(Modifier.height(8.dp))

                // 上下文窗口 + 最大输出 Token（支持 128K / 1M 写法）
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        CompactTextField(
                            t = t,
                            label = "上下文窗口",
                            hint = ctxHint,
                            value = draftContext,
                            onValueChange = { draftContext = it; emitUpdated(contextWindow = ModelCapacityFormat.parse(it)) }
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        CompactTextField(
                            t = t,
                            label = "最大输出 Token",
                            hint = maxTokHint,
                            value = draftMaxTokens,
                            onValueChange = { draftMaxTokens = it; emitUpdated(maxTokens = ModelCapacityFormat.parse(it)) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                // 输入模态（仿 ModelInputTypes.tsx）
                Text("输入类型（控制是否可用于 VLM 截图识别）", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectableChip(label = "✓ 文本 (Text)", selected = true, accent = Color(0xFF34C759), t = t, onClick = {})
                    SelectableChip(
                        label = if (effectiveVision) "✓ 图片 / 视觉 (Image)" else "+ 图片 / 视觉 (Image)",
                        selected = effectiveVision,
                        accent = Color(0xFF4A90D9),
                        t = t,
                        onClick = {
                            val nextModalities = if (effectiveVision) listOf("text") else listOf("text", "image")
                            emitUpdated(inputModalities = nextModalities)
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))

                // 联网搜索 / 工具调用覆盖
                Text("工具调用 / 联网搜索", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "自动", true to "支持", false to "禁用").forEach { (flag, label) ->
                        SelectableChip(
                            label = label,
                            selected = config?.supportsTools == flag,
                            accent = Color(0xFF9B8FF8),
                            t = t,
                            onClick = { emitUpdated(supportsTools = flag) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                // 推理强度覆盖（仿 ModelReasoningEfforts.tsx）
                Text("推理强度覆盖（Reasoning Effort）", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(5.dp))
                val currentEffort = config?.reasoningEffort ?: ""
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    REASONING_CHOICES.chunked(3).forEach { rowChoices ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowChoices.forEach { (code, label) ->
                                SelectableChip(
                                    label = label,
                                    selected = currentEffort == code,
                                    accent = Color(0xFFD4A853),
                                    t = t,
                                    onClick = { emitUpdated(reasoningEffort = code.ifEmpty { null }) }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                // 温度覆盖 + 恢复默认
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        CompactTextField(
                            t = t,
                            label = "温度覆盖 (0.0~2.0，留空跟随全局)",
                            hint = "跟随全局",
                            value = draftTemp,
                            keyboardType = KeyboardType.Decimal,
                            onValueChange = {
                                draftTemp = it
                                emitUpdated(temperature = it.trim().toDoubleOrNull()?.coerceIn(0.0, 2.0))
                            }
                        )
                    }
                    if (config?.hasCustomOverrides() == true) {
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(t.ac.copy(alpha = 0.12f))
                                .clickable {
                                    draftName = ""
                                    draftContext = ""
                                    draftMaxTokens = ""
                                    draftTemp = ""
                                    onResetConfig(modelId)
                                }
                                .padding(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Text("恢复默认", style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 手动填写模型弹窗 — 仿 deepseek-harness 直接填写自定义模型 ID 与基础能力，
 * 即使厂商无 `/models` 接口或使用私有部署模型也能一键添加。
 */
@Composable
internal fun ManualAddModelDialog(
    t: Th,
    providerName: String,
    onDismiss: () -> Unit,
    onAdd: (CustomModelConfig) -> Unit
) {
    var modelId by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var contextText by remember { mutableStateOf("") }
    var maxTokensText by remember { mutableStateOf("") }
    var supportsVision by remember { mutableStateOf(false) }
    var supportsTools by remember { mutableStateOf<Boolean?>(null) }
    var reasoningEffort by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
    ) {
        Box(
            Modifier.align(Alignment.Center).padding(horizontal = 20.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
        ) {
            Column(
                Modifier.clip(RoundedCornerShape(24.dp))
                    .background(
                        if (t.isLight) Brush.verticalGradient(listOf(Color(0xFFF8F4F0), Color(0xFFF0EAE4)), endY = Float.POSITIVE_INFINITY)
                        else Brush.verticalGradient(listOf(Color(0xFF2A2030), Color(0xFF221A26)), endY = Float.POSITIVE_INFINITY)
                    )
                    .border(1.dp, if (t.isLight) Color(0xFFE0D8D0) else Color(0x40FFFFFF), RoundedCornerShape(24.dp))
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text("手动添加自定义模型", style = DW.TitleMedium.copy(color = t.ob))
                Spacer(Modifier.height(2.dp))
                Text("$providerName · 仿 deepseek-harness 自由定义参数", style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp))
                Spacer(Modifier.height(14.dp))

                CompactTextField(t, "模型 ID（必填）", "如 deepseek-flash / my-vlm-model", modelId) {
                    modelId = it; errorMsg = null
                }
                if (errorMsg != null) {
                    Text(errorMsg!!, style = DW.LabelSmall.copy(color = t.err), modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(10.dp))
                CompactTextField(t, "显示名称（选填）", "如 DeepSeek-V4.1-Flash", displayName) { displayName = it }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        CompactTextField(t, "上下文窗口", "如 128K / 1M", contextText) { contextText = it }
                    }
                    Box(Modifier.weight(1f)) {
                        CompactTextField(t, "最大输出 Token", "如 16K / 64K", maxTokensText) { maxTokensText = it }
                    }
                }
                Spacer(Modifier.height(12.dp))

                Text("输入类型", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectableChip("✓ 文本", true, Color(0xFF34C759), t) {}
                    SelectableChip(
                        if (supportsVision) "✓ 图片 / 视觉" else "+ 图片 / 视觉",
                        supportsVision,
                        Color(0xFF4A90D9),
                        t
                    ) { supportsVision = !supportsVision }
                }
                Spacer(Modifier.height(10.dp))

                Text("工具调用 / 联网搜索", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "自动", true to "支持", false to "禁用").forEach { (flag, label) ->
                        SelectableChip(label, supportsTools == flag, Color(0xFF9B8FF8), t) { supportsTools = flag }
                    }
                }
                Spacer(Modifier.height(10.dp))

                Text("推理强度", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    REASONING_CHOICES.chunked(3).forEach { rowChoices ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowChoices.forEach { (code, label) ->
                                SelectableChip(label, reasoningEffort == code, Color(0xFFD4A853), t) { reasoningEffort = code }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(t.gb.copy(alpha = if (t.isLight) 0.5f else 0.1f))
                            .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.25f else 0.1f), RoundedCornerShape(14.dp))
                            .clickable { onDismiss() }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) { Text("取消", style = DW.LabelLarge.copy(color = t.osv)) }
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset.Infinite))
                            .clickable {
                                val trimmedId = modelId.trim()
                                if (trimmedId.isEmpty()) {
                                    errorMsg = "请填写模型 ID"
                                    return@clickable
                                }
                                onAdd(
                                    CustomModelConfig(
                                        id = trimmedId,
                                        displayName = displayName.trim().ifEmpty { null },
                                        inputModalities = if (supportsVision) listOf("text", "image") else listOf("text"),
                                        supportsTools = supportsTools,
                                        contextWindow = ModelCapacityFormat.parse(contextText),
                                        maxTokens = ModelCapacityFormat.parse(maxTokensText),
                                        reasoningEffort = reasoningEffort.ifEmpty { null }
                                    )
                                )
                            }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) { Text("添加模型", style = DW.LabelLarge.copy(color = Color.White)) }
                }
            }
        }
    }
}

/**
 * 新增自定义厂商弹窗 — 允许添加任意多个自定义兼容服务商（如私有网关 / 中转站 / 本地 vLLM）。
 */
@Composable
internal fun AddCustomProviderDialog(
    t: Th,
    onDismiss: () -> Unit,
    onCreate: (name: String, apiHost: String, type: ModelProviderType) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var apiHost by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(ModelProviderType.OPENAI) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
    ) {
        Box(
            Modifier.align(Alignment.Center).padding(horizontal = 22.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
        ) {
            Column(
                Modifier.clip(RoundedCornerShape(24.dp))
                    .background(
                        if (t.isLight) Brush.verticalGradient(listOf(Color(0xFFF8F4F0), Color(0xFFF0EAE4)), endY = Float.POSITIVE_INFINITY)
                        else Brush.verticalGradient(listOf(Color(0xFF2A2030), Color(0xFF221A26)), endY = Float.POSITIVE_INFINITY)
                    )
                    .border(1.dp, if (t.isLight) Color(0xFFE0D8D0) else Color(0x40FFFFFF), RoundedCornerShape(24.dp))
                    .padding(22.dp)
            ) {
                Text("新增自定义厂商", style = DW.TitleMedium.copy(color = t.ob))
                Spacer(Modifier.height(4.dp))
                Text("支持添加多个自定义中转站、私有部署或本地模型端点", style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp))
                Spacer(Modifier.height(14.dp))

                CompactTextField(t, "厂商名称（必填）", "如 公司内部网关 / 自建 vLLM", name) { name = it; errorMsg = null }
                Spacer(Modifier.height(10.dp))
                CompactTextField(t, "API Host（必填）", "如 https://api.example.com/v1", apiHost) { apiHost = it; errorMsg = null }
                if (errorMsg != null) {
                    Text(errorMsg!!, style = DW.LabelSmall.copy(color = t.err), modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(12.dp))

                Text("接口协议", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ModelProviderType.OPENAI,
                        ModelProviderType.GEMINI,
                        ModelProviderType.OLLAMA
                    ).forEach { pt ->
                        SelectableChip(pt.label, selectedType == pt, pt.color, t) { selectedType = pt }
                    }
                }
                Spacer(Modifier.height(18.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(t.gb.copy(alpha = if (t.isLight) 0.5f else 0.1f))
                            .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.25f else 0.1f), RoundedCornerShape(14.dp))
                            .clickable { onDismiss() }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) { Text("取消", style = DW.LabelLarge.copy(color = t.osv)) }
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset.Infinite))
                            .clickable {
                                val n = name.trim()
                                val h = apiHost.trim()
                                if (n.isEmpty() || h.isEmpty()) {
                                    errorMsg = "请填写厂商名称和 API Host"
                                    return@clickable
                                }
                                onCreate(n, h, selectedType)
                            }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) { Text("创建厂商", style = DW.LabelLarge.copy(color = Color.White)) }
                }
            }
        }
    }
}

@Composable
private fun CompactTextField(
    t: Th,
    label: String,
    hint: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit
) {
    Column {
        Text(label, style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp), modifier = Modifier.padding(bottom = 4.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(t.gb.copy(alpha = if (t.isLight) 0.65f else 0.08f))
                .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.22f else 0.1f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (value.isEmpty()) {
                Text(hint, style = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.5f), fontSize = 12.sp))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                textStyle = DW.BodySmall.copy(color = t.ob, fontSize = 12.sp),
                cursorBrush = SolidColor(t.p),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SelectableChip(label: String, selected: Boolean, accent: Color, t: Th, onClick: () -> Unit) {
    val bg = if (selected) accent.copy(alpha = if (t.isLight) 0.18f else 0.25f) else t.gb.copy(alpha = if (t.isLight) 0.55f else 0.08f)
    val border = if (selected) accent.copy(alpha = 0.55f) else t.ac.copy(alpha = 0.18f)
    val fg = if (selected) (if (t.isLight) accent else Color.White) else t.osv
    Box(
        Modifier.clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(label, style = DW.LabelSmall.copy(color = fg, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal))
    }
}

@Composable
private fun MiniTag(label: String, color: Color, t: Th) {
    Box(
        Modifier.clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 1.5.dp)
    ) {
        Text(label, style = DW.LabelSmall.copy(color = if (t.isLight) color.copy(alpha = 0.9f) else color.copy(alpha = 0.85f), fontSize = 9.sp))
    }
}
