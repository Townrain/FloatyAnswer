package com.hwb.aianswerer.ui.pages.models

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.ModelCapacityFormat
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

/**
 * 手动填写模型弹窗 — 直接填写自定义模型 ID 与基础能力，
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
    // null = 自动识别（继承目录/正则）；true = 强制支持视觉；false = 强制纯文本
    var visionMode by remember { mutableStateOf<Boolean?>(null) }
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
                Text("$providerName · 自定义模型能力与请求参数", style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp))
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

                Text("视觉 / 图片输入", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "自动识别", true to "支持视觉", false to "仅纯文本").forEach { (flag, label) ->
                        SelectableChip(label, visionMode == flag, Color(0xFF4A90D9), t) { visionMode = flag }
                    }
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
                                val modalities = when (visionMode) {
                                    true -> listOf("text", "image")
                                    false -> listOf("text")
                                    null -> null
                                }
                                onAdd(
                                    CustomModelConfig(
                                        id = trimmedId,
                                        displayName = displayName.trim().ifEmpty { null },
                                        inputModalities = modalities,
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
