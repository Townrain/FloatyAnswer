package com.hwb.aianswerer.ui.pages.models

import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.pages.TestState
import com.hwb.aianswerer.ui.theme.*
import com.hwb.aianswerer.utils.ModelWhitelistUpdater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "模型厂商 — Light")
@Composable private fun ModelsLightPreview() { Themed { ModelsPage(it, {}) } }

@Preview(showSystemUi = true, showBackground = true, name = "模型厂商 — Dark")
@Composable private fun ModelsDarkPreview() { Themed(DH) { ModelsPage(it, {}) } }

private fun mapProviderType(type: String?): ModelProviderType = when (type?.lowercase()) {
    "anthropic" -> ModelProviderType.ANTHROPIC
    "ollama" -> ModelProviderType.OLLAMA
    "gemini" -> ModelProviderType.GEMINI
    "azure", "azure-openai" -> ModelProviderType.AZURE
    "custom" -> ModelProviderType.CUSTOM
    else -> ModelProviderType.OPENAI
}

private fun providerTypeToCode(type: ModelProviderType): String = when (type) {
    ModelProviderType.ANTHROPIC -> "anthropic"
    ModelProviderType.OLLAMA -> "ollama"
    ModelProviderType.GEMINI -> "gemini"
    ModelProviderType.AZURE -> "azure"
    ModelProviderType.CUSTOM -> "custom"
    ModelProviderType.OPENAI -> "openai"
}

private fun persistProviderState(ps: ProviderState) {
    val saved = ProviderStorage.getUserConfig(ps.def.id)
    ProviderStorage.saveUserApiKey(ps.def.id, ps.apiKey)
    ProviderStorage.saveUserConfig(
        ps.def.id,
        ProviderStorage.UserProviderConfig(
            enabled = ps.enabled,
            customApiHost = ps.customHost.ifBlank { null },
            selectedModels = ps.selectedModels,
            availableModels = ps.def.availableModels.ifEmpty { saved.availableModels },
            modelConfigs = ps.modelConfigs,
            customDisplayName = if (ps.isUserCustomProvider) ps.def.name else saved.customDisplayName,
            customProviderType = if (ps.isUserCustomProvider) providerTypeToCode(ps.def.type) else saved.customProviderType,
            isCustomProvider = ps.isUserCustomProvider || saved.isCustomProvider
        )
    )
}

private fun buildInitialProviders(): List<ProviderState> {
    val catalogData = try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
    val catalogById = catalogData?.providers?.associateBy { it.id } ?: emptyMap()
    val dynamicProviderModels = try { AppConfig.getDynamicProviderModels() } catch (_: Exception) { emptyMap() }
    val dynamicProviderConfigs = try { AppConfig.getDynamicProviderConfigs() } catch (_: Exception) { emptyList() }
    val userCustomProviders = ProviderStorage.getCustomUserProviders()

    val defs = mutableListOf<Pair<ProviderDef, Boolean>>()
    val addedIds = mutableSetOf<String>()

    // 1. 默认自定义兼容入口置顶
    MODEL_PROVIDERS.find { it.id == "custom" }?.let {
        defs.add(it to false)
        addedIds.add(it.id)
    }

    // 2. 用户新建的多个自定义厂商紧随其后
    for ((cid, cfg) in userCustomProviders) {
        if (cid !in addedIds) {
            defs.add(
                ProviderDef(
                    id = cid,
                    name = cfg.customDisplayName?.takeIf { it.isNotBlank() } ?: cid,
                    type = mapProviderType(cfg.customProviderType),
                    apiHost = cfg.customApiHost ?: "",
                    availableModels = cfg.availableModels
                ) to true
            )
            addedIds.add(cid)
        }
    }

    // 3. 上游 deepseek-harness provider_data.json 厂商（已按常用优先级排序）
    for (entry in catalogData?.providers ?: emptyList()) {
        if (entry.id !in addedIds) {
            val staticDef = MODEL_PROVIDERS.find { it.id == entry.id }
            val catalogModels = entry.models.map { it.id }
            val mergedModels = (catalogModels + (staticDef?.availableModels ?: emptyList())).distinct()
            defs.add(
                ProviderDef(
                    id = entry.id,
                    name = entry.name,
                    type = mapProviderType(entry.type),
                    apiHost = entry.apiHost.ifBlank { staticDef?.apiHost ?: "" },
                    availableModels = mergedModels,
                    officialUrl = entry.websites?.official ?: staticDef?.officialUrl,
                    apiKeyUrl = entry.websites?.apiKey ?: staticDef?.apiKeyUrl
                ) to false
            )
            addedIds.add(entry.id)
        }
    }

    // 4. 其余静态预设厂商兜底
    for (def in MODEL_PROVIDERS) {
        if (def.id !in addedIds) {
            defs.add(def to false)
            addedIds.add(def.id)
        }
    }

    // 5. 动态同步厂商
    for (config in dynamicProviderConfigs) {
        if (config.id !in addedIds) {
            val dynamicModels = dynamicProviderModels[config.id] ?: emptyList()
            defs.add(
                ProviderDef(
                    id = config.id,
                    name = config.name,
                    type = mapProviderType(config.type),
                    apiHost = config.apiHost,
                    availableModels = dynamicModels
                ) to false
            )
            addedIds.add(config.id)
        }
    }

    return defs.map { (def, isCustom) ->
        val saved = try { ProviderStorage.getUserConfig(def.id) } catch (_: Exception) { ProviderStorage.UserProviderConfig() }
        val apiKey = try { ProviderStorage.getUserApiKey(def.id) } catch (_: Exception) { "" }
        val catalogModels = catalogById[def.id]?.models?.map { it.id } ?: emptyList()
        val dynamicModels = dynamicProviderModels[def.id] ?: emptyList()
        val allModels = (catalogModels + def.availableModels + saved.availableModels + dynamicModels).distinct()
        ProviderState(
            def = def.copy(availableModels = allModels),
            apiKey = apiKey,
            customHost = saved.customApiHost ?: "",
            enabled = saved.enabled,
            selectedModels = saved.selectedModels,
            modelConfigs = saved.modelConfigs,
            isUserCustomProvider = isCustom || saved.isCustomProvider
        )
    }
}

// =============================================================================
// Page
// =============================================================================
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModelsPage(t: Th, onBack: () -> Unit) {
    var searchText by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var whitelistUpdate by remember { mutableStateOf<WhitelistUpdateState>(WhitelistUpdateState.Idle) }
    val scope = rememberCoroutineScope()

    val providers = remember { mutableStateListOf(*buildInitialProviders().toTypedArray()) }
    var catalogMeta by remember { mutableStateOf(try { ProviderStorage.getProviderData() } catch (_: Exception) { null }) }
    var testStates by remember { mutableStateOf(mapOf<String, TestState>()) }
    var showSaveToast by remember { mutableStateOf<String?>(null) }
    var pickerProviderId by remember { mutableStateOf<String?>(null) }
    var manualAddProviderId by remember { mutableStateOf<String?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }

    val filtered = providers.filter {
        searchText.isBlank() || it.def.name.contains(searchText, ignoreCase = true) || it.def.id.contains(searchText, ignoreCase = true)
    }

    val bringIntoViewRequesters = remember { mutableMapOf<String, BringIntoViewRequester>() }
    LaunchedEffect(expandedId) {
        expandedId?.let { id ->
            delay(100)
            bringIntoViewRequesters[id]?.bringIntoView()
        }
    }

    Box(Modifier.fillMaxSize().background(
        Brush.linearGradient(listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
            start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
    )) {
        Column(Modifier.fillMaxSize()) {
            ModelsTopBar(t, onBack)
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${providers.size} 厂商", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(t.p.copy(alpha = if (t.isLight) 0.1f else 0.16f))
                        .border(1.dp, t.p.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                        .clickable { showAddProviderDialog = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("+ 新增自定义厂商", style = DW.LabelSmall.copy(color = t.p))
                }
            }
            ModelsSearchBar(t, searchText) { searchText = it }
            Spacer(Modifier.height(6.dp))

            // 上游目录同步卡片（来源：deepseek-ai/deepseek-harness）
            Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(t.gb.copy(alpha = if (t.isLight) 0.5f else 0.08f))
                        .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.2f else 0.06f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("同步上游模型目录", style = DW.LabelMedium.copy(color = t.ob))
                        Spacer(Modifier.height(2.dp))
                        val metaDesc = catalogMeta?.let { d ->
                            val src = d.source ?: "deepseek-harness"
                            val ver = d.piAiVersion?.let { " · pi-ai $it" } ?: ""
                            "$src (${d.providerCount} 厂商 / ${d.modelCount} 模型$ver)"
                        } ?: "从 deepseek-harness 上游同步最新厂商与模型"
                        Text(metaDesc, style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp))
                    }
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val scale = remember { Animatable(1f) }
                    LaunchedEffect(pressed) {
                        if (pressed) scale.snapTo(0.85f)
                        else scale.animateTo(1f, spring(dampingRatio = 0.15f, stiffness = 500f))
                    }
                    val isChecking = whitelistUpdate is WhitelistUpdateState.Checking
                    Box(
                        Modifier.scale(scale.value).clip(RoundedCornerShape(12.dp))
                            .background(if (isChecking) t.p.copy(alpha = 0.15f) else t.p.copy(alpha = if (t.isLight) 0.1f else 0.15f))
                            .border(1.dp, t.p.copy(alpha = if (t.isLight) 0.3f else 0.2f), RoundedCornerShape(12.dp))
                            .clickable(interactionSource = interaction, indication = null) {
                                if (!isChecking) {
                                    whitelistUpdate = WhitelistUpdateState.Checking
                                    scope.launch {
                                        val result = ModelWhitelistUpdater.checkUpdate()
                                        if (result.success) {
                                            ModelCapabilityChecker.invalidateCache()
                                            catalogMeta = try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
                                            providers.clear()
                                            providers.addAll(buildInitialProviders())
                                            whitelistUpdate = WhitelistUpdateState.Success(
                                                result.visionCount,
                                                result.excludedCount,
                                                result.totalCount,
                                                result.languageCount,
                                                result.providerCount,
                                                result.newProviderCount,
                                                result.newModelCount
                                            )
                                        } else {
                                            whitelistUpdate = WhitelistUpdateState.Fail(result.message)
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp, color = t.p)
                        } else {
                            Text("检查更新", style = DW.LabelSmall.copy(color = t.p))
                        }
                    }
                }
            }

            when (val state = whitelistUpdate) {
                is WhitelistUpdateState.Success -> {
                    val providerInfo = if (state.newProviderCount > 0) "新增 ${state.newProviderCount} 个厂商" else "共 ${state.providerCount} 厂商"
                    val modelInfo = if (state.newModelCount > 0) "新增 ${state.newModelCount} 个模型" else "共 ${state.totalCount} 模型（已是最新）"
                    Text("同步完成：$providerInfo，$modelInfo",
                        style = DW.BodySmall.copy(color = t.ok, fontSize = 11.sp),
                        modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp))
                }
                is WhitelistUpdateState.Fail -> {
                    Text("同步失败：${state.msg}",
                        style = DW.BodySmall.copy(color = t.err, fontSize = 11.sp),
                        modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp))
                }
                else -> {}
            }

            Spacer(Modifier.height(4.dp))

            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                filtered.forEach { ps ->
                    val requester = bringIntoViewRequesters.getOrPut(ps.def.id) { BringIntoViewRequester() }
                    ModelProviderCard(
                        t = t,
                        ps = ps,
                        expanded = expandedId == ps.def.id,
                        testState = testStates[ps.def.id],
                        bringIntoViewRequester = requester,
                        onToggleExpand = { expandedId = if (expandedId == ps.def.id) null else ps.def.id },
                        onEnableToggle = {
                            val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                            if (idx >= 0) {
                                val updated = providers[idx].copy(enabled = !providers[idx].enabled)
                                providers[idx] = updated
                                persistProviderState(updated)
                            }
                        },
                        onApiKeyChange = { v ->
                            val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                            if (idx >= 0) providers[idx] = providers[idx].copy(apiKey = v)
                        },
                        onHostChange = { v ->
                            val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                            if (idx >= 0) providers[idx] = providers[idx].copy(customHost = v)
                        },
                        onTest = {
                            val host = ps.customHost.ifBlank { ps.def.apiHost }
                            val key = ps.apiKey
                            if (host.isBlank() || key.isBlank()) {
                                testStates = testStates + (ps.def.id to TestState.Error("请先填写 API Host 和 Key"))
                                return@ModelProviderCard
                            }
                            val model = ps.selectedModels.firstOrNull()
                            if (model.isNullOrBlank()) {
                                testStates = testStates + (ps.def.id to TestState.Error("请先添加并选择一个模型"))
                                return@ModelProviderCard
                            }
                            testStates = testStates + (ps.def.id to TestState.Testing)
                            scope.launch {
                                val typeStr = when (ps.def.type) {
                                    ModelProviderType.ANTHROPIC -> "anthropic"
                                    ModelProviderType.OLLAMA -> "ollama"
                                    else -> "openai"
                                }
                                val result = DynamicApiClient.testConnection(host, key, model, typeStr)
                                testStates = if (result.isSuccess) testStates + (ps.def.id to TestState.Success(result.getOrNull() ?: 0L))
                                else testStates + (ps.def.id to TestState.Error(result.exceptionOrNull()?.message ?: "未知错误"))
                            }
                        },
                        onSave = {
                            val current = providers.firstOrNull { it.def.id == ps.def.id } ?: ps
                            persistProviderState(current)
                            showSaveToast = current.def.name
                        },
                        onOpenPicker = { pickerProviderId = ps.def.id },
                        onOpenManualAdd = { manualAddProviderId = ps.def.id },
                        onUpdateModel = { oldId, updatedConfig ->
                            val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                            if (idx >= 0) {
                                val current = providers[idx]
                                val newId = updatedConfig.id.trim().ifEmpty { oldId }
                                val newSelected = current.selectedModels.map { if (it == oldId) newId else it }.distinct()
                                val newConfigs = current.modelConfigs.toMutableMap().apply {
                                    remove(oldId)
                                    put(newId, updatedConfig.copy(id = newId))
                                }
                                val newAvailable = (current.def.availableModels + newId).distinct()
                                val updated = current.copy(
                                    selectedModels = newSelected,
                                    modelConfigs = newConfigs,
                                    def = current.def.copy(availableModels = newAvailable)
                                )
                                providers[idx] = updated
                                persistProviderState(updated)
                            }
                        },
                        onResetModelConfig = { targetModelId ->
                            val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                            if (idx >= 0) {
                                val current = providers[idx]
                                val updated = current.copy(modelConfigs = current.modelConfigs - targetModelId)
                                providers[idx] = updated
                                persistProviderState(updated)
                            }
                        },
                        onRemoveModel = { model ->
                            val idx = providers.indexOfFirst { it.def.id == ps.def.id }
                            if (idx >= 0) {
                                val current = providers[idx]
                                val updated = current.copy(
                                    selectedModels = current.selectedModels - model,
                                    modelConfigs = current.modelConfigs - model
                                )
                                providers[idx] = updated
                                persistProviderState(updated)
                            }
                        },
                        onDeleteProvider = if (ps.isUserCustomProvider) {
                            {
                                providers.removeAll { it.def.id == ps.def.id }
                                ProviderStorage.deleteUserConfig(ps.def.id)
                                if (expandedId == ps.def.id) expandedId = null
                            }
                        } else null
                    )
                }
            }
        }

        showSaveToast?.let { name ->
            LaunchedEffect(name) { delay(1800); showSaveToast = null }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) {
                Box(Modifier.clip(RoundedCornerShape(20.dp)).background(t.p.copy(alpha = 0.92f))
                    .padding(horizontal = 24.dp, vertical = 12.dp)) {
                    Text("$name 配置已保存", style = DW.LabelMedium.copy(color = Color.White))
                }
            }
        }

        pickerProviderId?.let { pid ->
            val ps = providers.find { it.def.id == pid }
            if (ps != null) {
                val typeStr = when (ps.def.type) {
                    ModelProviderType.ANTHROPIC -> "anthropic"
                    ModelProviderType.OLLAMA -> "ollama"
                    else -> "openai"
                }
                ModelPickerDialog(
                    t = t,
                    providerName = ps.def.name,
                    providerType = typeStr,
                    apiHost = ps.customHost.ifBlank { ps.def.apiHost },
                    apiKey = ps.apiKey,
                    availableModels = ps.def.availableModels,
                    initiallySelected = ps.selectedModels.toSet(),
                    onDismiss = { pickerProviderId = null },
                    onConfirm = { selected, fetchedModels ->
                        val idx = providers.indexOfFirst { it.def.id == pid }
                        if (idx >= 0) {
                            val current = providers[idx]
                            // 保留已有的预设目录模型 + 新拉取模型，避免未点刷新时清空预设列表
                            val mergedAvailable = (fetchedModels + current.def.availableModels + selected).distinct()
                            val keptConfigs = current.modelConfigs.filterKeys { it in selected }
                            val updated = current.copy(
                                selectedModels = selected,
                                modelConfigs = keptConfigs,
                                def = current.def.copy(availableModels = mergedAvailable)
                            )
                            providers[idx] = updated
                            persistProviderState(updated)
                        }
                        pickerProviderId = null
                    }
                )
            }
        }

        manualAddProviderId?.let { pid ->
            val ps = providers.find { it.def.id == pid }
            if (ps != null) {
                ManualAddModelDialog(
                    t = t,
                    providerName = ps.def.name,
                    onDismiss = { manualAddProviderId = null },
                    onAdd = { customCfg ->
                        val idx = providers.indexOfFirst { it.def.id == pid }
                        if (idx >= 0) {
                            val current = providers[idx]
                            val newSelected = (current.selectedModels + customCfg.id).distinct()
                            val newAvailable = (current.def.availableModels + customCfg.id).distinct()
                            val updated = current.copy(
                                selectedModels = newSelected,
                                modelConfigs = current.modelConfigs + (customCfg.id to customCfg),
                                def = current.def.copy(availableModels = newAvailable)
                            )
                            providers[idx] = updated
                            persistProviderState(updated)
                        }
                        manualAddProviderId = null
                    }
                )
            }
        }

        if (showAddProviderDialog) {
            AddCustomProviderDialog(
                t = t,
                onDismiss = { showAddProviderDialog = false },
                onCreate = { name, apiHost, type ->
                    val newId = "custom_${System.currentTimeMillis()}"
                    val newState = ProviderState(
                        def = ProviderDef(id = newId, name = name, type = type, apiHost = apiHost),
                        customHost = apiHost,
                        enabled = true,
                        isUserCustomProvider = true
                    )
                    // 插入到默认 "custom" 卡片之后
                    val insertIdx = (providers.indexOfFirst { it.def.id == "custom" } + 1).coerceIn(0, providers.size)
                    providers.add(insertIdx, newState)
                    persistProviderState(newState)
                    expandedId = newId
                    showAddProviderDialog = false
                }
            )
        }
    }
}
