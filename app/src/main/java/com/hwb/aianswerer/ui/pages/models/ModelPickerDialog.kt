package com.hwb.aianswerer.ui.pages.models

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.theme.*
import kotlinx.coroutines.launch

// =============================================================================
// Model Picker Dialog（LazyColumn 按需虚拟化渲染，400+ 模型零卡顿）
// =============================================================================
@Composable
internal fun ModelPickerDialog(
    t: Th, providerName: String, providerType: String, apiHost: String, apiKey: String,
    providerId: String, modelConfigs: Map<String, CustomModelConfig>,
    availableModels: List<String>, initiallySelected: Set<String>,
    onDismiss: () -> Unit, onConfirm: (selected: List<String>, fetchedModels: List<String>) -> Unit
) {
    var loading by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(availableModels) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var loadError by remember { mutableStateOf<String?>(null) }
    var hasFetched by remember { mutableStateOf(availableModels.isNotEmpty()) }
    val selected = remember { mutableStateListOf(*initiallySelected.toTypedArray()) }
    val collapsedGroups = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnConfirm by rememberUpdatedState(onConfirm)

    fun fetchModels() {
        if (apiHost.isBlank()) {
            loadError = "请先填写 API Host"
            return
        }
        if (apiKey.isBlank() && !providerType.equals("ollama", ignoreCase = true)) {
            loadError = "请先填写 API Key"
            return
        }
        loading = true; loadError = null
        scope.launch {
            val result = DynamicApiClient.fetchModelList(apiHost.trim(), apiKey.trim(), providerType)
            if (result.isSuccess) {
                val fetched = result.getOrNull() ?: emptyList()
                if (fetched.isNotEmpty()) {
                    models = fetched
                    fetchedModels = fetched
                    hasFetched = true
                } else loadError = "返回列表为空"
            } else {
                loadError = result.exceptionOrNull()?.message ?: "获取失败"
            }
            loading = false
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss
    )) {
        Box(
            Modifier.align(Alignment.Center).padding(horizontal = 24.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
        ) {
            Column(
                Modifier.clip(RoundedCornerShape(24.dp))
                    .background(t.floatingPanelBrush())
                    .border(1.dp, t.floatingPanelBorder(), RoundedCornerShape(24.dp))
                    .padding(24.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("获取模型列表", style = DW.TitleMedium.copy(color = t.ob))
                        Spacer(Modifier.height(2.dp))
                        Text(providerName, style = DW.BodySmall.copy(color = t.osv))
                    }
                    val refreshScale = remember { Animatable(1f) }
                    val refreshScope = rememberCoroutineScope()
                    val refreshRot by animateFloatAsState(
                        if (loading) 360f else 0f,
                        if (loading) infiniteRepeatable(tween(1000, easing = LinearEasing)) else tween(300), label = "rr"
                    )
                    Box(Modifier.size(40.dp).scale(refreshScale.value).clip(CircleShape)
                        .background(t.p.copy(alpha = 0.1f))
                        .pointerInput(loading) {
                            detectTapGestures(onPress = {
                                refreshScale.snapTo(0.85f); val released = tryAwaitRelease()
                                refreshScope.launch { refreshScale.animateTo(1f, spring(0.15f, 500f)) }
                                if (released && !loading) fetchModels()
                            })
                        }, contentAlignment = Alignment.Center) {
                        Text("\u21BB", style = TextStyle(fontSize = 20.sp, color = t.p),
                            modifier = Modifier.graphicsLayer { rotationZ = refreshRot })
                    }
                }

                Spacer(Modifier.height(16.dp))

                when {
                    loading -> {
                        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.5.dp, color = t.p)
                                Spacer(Modifier.height(12.dp))
                                Text("正在获取模型列表 …", style = DW.BodySmall.copy(color = t.osv))
                            }
                        }
                    }
                    loadError != null -> {
                        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(loadError!!, style = DW.BodySmall.copy(color = t.err))
                                Spacer(Modifier.height(12.dp))
                                Text("点击 \u21BB 重试", style = DW.LabelSmall.copy(color = t.osv))
                            }
                        }
                    }
                    !hasFetched -> {
                        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                            Text("点击 \u21BB 获取模型列表", style = DW.BodySmall.copy(color = t.osv))
                        }
                    }
                    else -> {
                        // 搜索框（方便在数百个模型中快速定位）
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(t.gb.copy(alpha = if (t.isLight) 0.65f else 0.08f))
                                .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.22f else 0.1f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    if (searchQuery.isEmpty()) {
                                        Text("筛选模型 ID (${models.size}) …", style = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.55f), fontSize = 12.sp))
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        singleLine = true,
                                        textStyle = DW.BodySmall.copy(color = t.ob, fontSize = 12.sp),
                                        cursorBrush = SolidColor(t.p),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (searchQuery.isNotEmpty()) {
                                    Text("\u2715", style = DW.LabelSmall.copy(color = t.osv),
                                        modifier = Modifier.clickable { searchQuery = "" }.padding(start = 6.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))

                        val filteredModels = remember(models, searchQuery) {
                            val q = searchQuery.trim()
                            if (q.isEmpty()) models else models.filter { it.contains(q, ignoreCase = true) }
                        }
                        val groups = remember(filteredModels) { groupModels(filteredModels) }
                        if (filteredModels.isEmpty()) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 100.dp), contentAlignment = Alignment.Center) {
                                Text("没有匹配的模型，可关闭弹窗后点击「+ 手动填写模型」", style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp))
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                groups.forEach { (groupName, groupModels) ->
                                    val isExpanded = collapsedGroups[groupName] != true
                                    item(key = "header_$groupName") {
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(8.dp))
                                                .background(t.ac.copy(alpha = 0.06f))
                                                .clickable { collapsedGroups[groupName] = isExpanded }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                if (isExpanded) "\u25BE" else "\u25B8",
                                                style = DW.LabelSmall.copy(color = t.osv)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(groupName, style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.Medium))
                                            Spacer(Modifier.weight(1f))
                                            Text("${groupModels.size}", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp))
                                        }
                                    }
                                    if (isExpanded) {
                                        items(items = groupModels, key = { "model_${groupName}_$it" }) { model ->
                                            val isSelected = model in selected
                                            val bg = if (isSelected) t.p.copy(alpha = 0.12f) else Color.Transparent
                                            val checkBg = if (isSelected) t.p else Color.Transparent
                                            val checkBorder = if (isSelected) t.p else t.osv.copy(alpha = 0.4f)
                                            val textColor = if (isSelected) t.ob else t.osv

                                            Row(
                                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg)
                                                    .clickable { if (isSelected) selected.remove(model) else selected.add(model) }
                                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Box(
                                                    Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                                        .background(checkBg).border(1.5.dp, checkBorder, RoundedCornerShape(6.dp)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (isSelected) {
                                                        Text("\u2713", style = TextStyle(fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Bold))
                                                    }
                                                }
                                                Spacer(Modifier.width(12.dp))
                                                Text(model, style = DW.BodyMedium.copy(color = textColor), modifier = Modifier.weight(1f))
                                                val config = modelConfigs[model]
                                                val isVision = remember(providerId, model, config) {
                                                    ModelCapabilityChecker.supportsVision(
                                                        model, config, ProviderStorage.findCatalogModel(model, providerId)
                                                    )
                                                }
                                                ModelCapabilityTags(isVision, t)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val cancelScale = remember { Animatable(1f) }
                    val cancelScope = rememberCoroutineScope()
                    Box(Modifier.weight(1f).scale(cancelScale.value).clip(RoundedCornerShape(14.dp))
                        .background(t.gb.copy(alpha = if (t.isLight) 0.5f else 0.1f))
                        .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.25f else 0.1f), RoundedCornerShape(14.dp))
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                cancelScale.snapTo(0.92f); val released = tryAwaitRelease()
                                cancelScope.launch { cancelScale.animateTo(1f, spring(0.15f, 500f)) }
                                if (released) currentOnDismiss()
                            })
                        }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                        Text("取消", style = DW.LabelLarge.copy(color = t.osv))
                    }
                    val confirmScale = remember { Animatable(1f) }
                    val confirmScope = rememberCoroutineScope()
                    Box(Modifier.weight(1f).scale(confirmScale.value).clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset.Infinite))
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                confirmScale.snapTo(0.92f); val released = tryAwaitRelease()
                                confirmScope.launch { confirmScale.animateTo(1f, spring(0.15f, 500f)) }
                                if (released) currentOnConfirm(selected.toList(), fetchedModels)
                            })
                        }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                        Text("确认 (${selected.size})", style = DW.LabelLarge.copy(color = Color.White))
                    }
                }
            }
        }
    }
}

/**
 * 将模型列表按厂商/系列分组。
 */
private fun groupModels(models: List<String>): List<Pair<String, List<String>>> {
    val groups = linkedMapOf<String, MutableList<String>>()
    for (model in models) {
        val key = when {
            model.contains("deepseek", ignoreCase = true) -> "DeepSeek"
            model.contains("qwen", ignoreCase = true) -> "Qwen"
            model.contains("gpt", ignoreCase = true) || model.contains("openai", ignoreCase = true) || model.startsWith("o1") || model.startsWith("o3") || model.startsWith("o4") -> "OpenAI"
            model.contains("claude", ignoreCase = true) || model.contains("anthropic", ignoreCase = true) -> "Anthropic"
            model.contains("gemini", ignoreCase = true) || model.contains("gemma", ignoreCase = true) -> "Google"
            model.contains("glm", ignoreCase = true) || model.startsWith("chatglm") || model.contains("cogview") -> "智谱"
            model.contains("kimi", ignoreCase = true) || model.contains("moonshot", ignoreCase = true) -> "Kimi"
            model.contains("doubao", ignoreCase = true) || model.contains("skylark", ignoreCase = true) -> "豆包"
            model.contains("hunyuan", ignoreCase = true) -> "混元"
            model.contains("yi-", ignoreCase = true) -> "零一"
            model.contains("llama", ignoreCase = true) -> "Llama"
            model.contains("mistral", ignoreCase = true) || model.contains("mixtral", ignoreCase = true) -> "Mistral"
            model.contains("grok", ignoreCase = true) -> "Grok"
            model.contains("minimax", ignoreCase = true) -> "MiniMax"
            model.contains("step-", ignoreCase = true) -> "阶跃"
            model.contains("baichuan", ignoreCase = true) -> "百川"
            model.contains("internvl", ignoreCase = true) || model.contains("internlm", ignoreCase = true) -> "书生"
            model.contains("mimo", ignoreCase = true) -> "MiMo"
            else -> "其他"
        }
        groups.getOrPut(key) { mutableListOf() }.add(model)
    }
    val result = groups.toList().toMutableList()
    val otherIdx = result.indexOfFirst { it.first == "其他" }
    if (otherIdx >= 0) {
        val other = result.removeAt(otherIdx)
        result.add(other)
    }
    return result
}

// =============================================================================
// Previews — 使用 ModelPreviewData 的内存假数据，不依赖 ProviderStorage / MMKV
// =============================================================================

@Composable
private fun ModelPickerPreview(dark: Boolean, models: List<String>) {
    Themed(if (dark) DH else LH) { t ->
        Box(Modifier.fillMaxSize().background(t.bg1)) {
            ModelPickerDialog(
                t = t,
                providerName = "DeepSeek",
                providerId = "deepseek",
                modelConfigs = emptyMap(),
                providerType = "openai",
                apiHost = "https://api.deepseek.com/v1",
                apiKey = "sk-preview-0123456789abcdef",
                availableModels = models,
                initiallySelected = setOf(PREVIEW_MODEL_FLASH_ID, "deepseek-v4-pro", "gpt-4o"),
                onDismiss = {},
                onConfirm = { _, _ -> }
            )
        }
    }
}

@Preview(name = "模型选择器 — 浅色", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ModelPickerLightPreview() = ModelPickerPreview(dark = false, models = previewPickerModels())

@Preview(name = "模型选择器 — 深色", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ModelPickerDarkPreview() = ModelPickerPreview(dark = true, models = previewPickerModels())

@Preview(name = "模型选择器 — 空态（浅色）", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ModelPickerEmptyPreview() = ModelPickerPreview(dark = false, models = emptyList())
