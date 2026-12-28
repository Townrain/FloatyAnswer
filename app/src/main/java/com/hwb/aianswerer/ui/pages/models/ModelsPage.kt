package com.hwb.aianswerer.ui.pages.models

import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.hwb.aianswerer.providers.ProviderDataJson
import com.hwb.aianswerer.providers.ProviderCatalogPolicy
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ProviderSyncManager
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.pages.TestState
import com.hwb.aianswerer.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =============================================================================
// Previews
// =============================================================================

// Preview-only overrides. 生产路径不会 provide 这些值，因此始终为 null / 空。
private val PreviewProvidersLocal = staticCompositionLocalOf<List<ProviderState>?> { null }
private val PreviewExpandedIdLocal = staticCompositionLocalOf<String?> { null }
private val PreviewTestStatesLocal = staticCompositionLocalOf<Map<String, TestState>> { emptyMap() }
private val PreviewCatalogMetaLocal = staticCompositionLocalOf<ProviderDataJson?> { null }

@Composable
private fun ModelsPagePreview(
    dark: Boolean,
    expandedId: String?,
    testStates: Map<String, TestState> = emptyMap()
) {
    Themed(if (dark) DH else LH) { t ->
        CompositionLocalProvider(
            PreviewProvidersLocal provides previewProviderStates(),
            PreviewExpandedIdLocal provides expandedId,
            PreviewTestStatesLocal provides testStates,
            PreviewCatalogMetaLocal provides previewCatalogMeta()
        ) {
            ModelsPage(t = t, onBack = {})
        }
    }
}

@Preview(showSystemUi = true, showBackground = true, name = "模型厂商 — Light")
@Composable
private fun ModelsLightPreview() = ModelsPagePreview(
    dark = false,
    expandedId = "deepseek",
    testStates = mapOf("deepseek" to TestState.Success(328L))
)

@Preview(showSystemUi = true, showBackground = true, name = "模型厂商 — Dark")
@Composable
private fun ModelsDarkPreview() = ModelsPagePreview(
    dark = true,
    expandedId = "deepseek",
    testStates = mapOf("deepseek" to TestState.Success(328L))
)

@Preview(showSystemUi = true, showBackground = true, name = "模型厂商 — 列表（浅色）")
@Composable
private fun ModelsListPreview() = ModelsPagePreview(
    dark = false,
    expandedId = null,
    testStates = mapOf("deepseek" to TestState.Success(328L))
)

internal fun mapProviderType(type: String?): ModelProviderType = when (type?.lowercase()) {
    "anthropic" -> ModelProviderType.ANTHROPIC
    "ollama" -> ModelProviderType.OLLAMA
    "gemini" -> ModelProviderType.GEMINI
    "azure", "azure-openai" -> ModelProviderType.AZURE
    "custom" -> ModelProviderType.CUSTOM
    else -> ModelProviderType.OPENAI
}

internal fun providerTypeToCode(type: ModelProviderType): String = when (type) {
    ModelProviderType.ANTHROPIC -> "anthropic"
    ModelProviderType.OLLAMA -> "ollama"
    ModelProviderType.GEMINI -> "gemini"
    ModelProviderType.AZURE -> "azure"
    ModelProviderType.CUSTOM -> "custom"
    ModelProviderType.OPENAI -> "openai"
}

internal fun persistProviderState(ps: ProviderState) {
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

/**
 * 从单一数据源（ProviderStorage 持有的 provider_data.json + 用户自定义配置）构建厂商列表。
 * [draftOverrides] 用于在在线更新目录后保留用户尚未点击「保存」的 API Key / Custom Host 编辑态。
 *
 * 已被目录移除的 legacy 厂商（MiMo Token Plan 三个地区入口）仅在用户确实配置过时保留：
 * enabled、有 API Key、有自定义 Host 或已选模型非空之一成立即可，旧 ID 与旧 Host 原样保留，
 * 方便查看、编辑和停用；未配置过的 legacy 厂商不展示。
 */
internal fun buildInitialProviders(
    draftOverrides: Map<String, Pair<String, String>> = emptyMap()
): List<ProviderState> {
    val catalogData = try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
    val rawUserConfigs = try { ProviderStorage.getAllUserConfigs() } catch (_: Exception) { emptyMap() }
    return buildInitialProviders(
        catalogData = catalogData,
        rawUserConfigs = rawUserConfigs,
        draftOverrides = draftOverrides,
        readApiKey = { id: String -> try { ProviderStorage.getUserApiKey(id) } catch (_: Exception) { "" } }
    )
}

/**
 * [buildInitialProviders] 的纯逻辑实现：不直接访问 ProviderStorage，便于单测 legacy 保留/隐藏行为。
 * [readApiKey] 返回某厂商已保存的 API Key；未配置过的 legacy 厂商即使有卡片也不展示。
 */
internal fun buildInitialProviders(
    catalogData: ProviderDataJson?,
    rawUserConfigs: Map<String, ProviderStorage.UserProviderConfig>,
    draftOverrides: Map<String, Pair<String, String>> = emptyMap(),
    readApiKey: (String) -> String = { "" }
): List<ProviderState> {
    val catalogById = catalogData?.providers?.associateBy { it.id } ?: emptyMap()
    val configuredLegacyIds = ProviderCatalogPolicy.LEGACY_PROVIDER_IDS.filter { id ->
        val cfg = rawUserConfigs[id] ?: ProviderStorage.UserProviderConfig()
        val key = readApiKey(id)
        ProviderCatalogPolicy.isLegacyProviderConfigured(
            providerId = id,
            enabled = cfg.enabled,
            hasApiKey = key.isNotBlank(),
            customApiHost = cfg.customApiHost,
            selectedModels = cfg.selectedModels
        )
    }
    // 非 legacy 的配置全部保留；被裁剪的 legacy 仅保留确实配置过的（含仅有 Key 而无配置记录的情况）
    val allUserConfigs = rawUserConfigs.filterKeys { id ->
        if (!ProviderCatalogPolicy.isExcluded(id)) return@filterKeys true
        id in configuredLegacyIds
    }
    val userCustomProviders = allUserConfigs.filter { (_, cfg) -> cfg.isCustomProvider }.toList()

    val defs = mutableListOf<Pair<ProviderDef, Boolean>>()
    val addedIds = mutableSetOf<String>()
    // 目录厂商的模型 ID 列表只映射一次，后面组装 allModels 时直接复用（目录含 1400+ 模型）
    val catalogModelIds = HashMap<String, List<String>>()

    // 1. 默认自定义兼容入口置顶
    defs.add(DEFAULT_CUSTOM_PROVIDER to false)
    addedIds.add(DEFAULT_CUSTOM_PROVIDER.id)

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

    // 3. 单一目录源 provider_data.json（已按常用优先级排序）
    for (entry in catalogData?.providers ?: emptyList()) {
        if (entry.id !in addedIds) {
            val modelIds = entry.models.map { it.id }
            catalogModelIds[entry.id] = modelIds
            defs.add(
                ProviderDef(
                    id = entry.id,
                    name = entry.name,
                    type = mapProviderType(entry.type),
                    apiHost = entry.apiHost,
                    availableModels = modelIds,
                    officialUrl = entry.websites?.official,
                    apiKeyUrl = entry.websites?.apiKey
                ) to false
            )
            addedIds.add(entry.id)
        }
    }

    // 4. 兜底保留用户已配置但不在目录中的历史厂商 ID，确保升级不丢配置
    //    legacy 厂商（目录已移除）使用 ProviderCatalogPolicy 中的名称/Host/模型元数据，
    //    并保持旧 ID 保存，不把 key 迁移到 mimo 域名。
    val fallbackIds = allUserConfigs.keys + configuredLegacyIds.filter { it !in allUserConfigs }
    for (uid in fallbackIds) {
        if (uid in addedIds) continue
        val cfg = allUserConfigs[uid] ?: ProviderStorage.UserProviderConfig()
        val legacy = ProviderCatalogPolicy.legacyProvider(uid)
        defs.add(
            ProviderDef(
                id = uid,
                name = cfg.customDisplayName?.takeIf { it.isNotBlank() }
                    ?: legacy?.name
                    ?: uid,
                type = mapProviderType(cfg.customProviderType ?: legacy?.type),
                apiHost = cfg.customApiHost?.takeIf { it.isNotBlank() }
                    ?: legacy?.apiHost
                    ?: "",
                availableModels = (legacy?.models?.map { it.id } ?: emptyList()) + cfg.availableModels,
                officialUrl = legacy?.websites?.official,
                apiKeyUrl = legacy?.websites?.apiKey
            ) to cfg.isCustomProvider
        )
        addedIds.add(uid)
    }

    return defs.map { (def, isCustom) ->
        val saved = allUserConfigs[def.id] ?: ProviderStorage.UserProviderConfig()
        val storedApiKey = readApiKey(def.id)
        val draft = draftOverrides[def.id]
        val catalogModels = catalogModelIds[def.id] ?: catalogById[def.id]?.models?.map { it.id } ?: emptyList()
        // legacy fallback：目录/用户配置之外再补一层 legacy 元数据，确保旧用户仍能看到并编辑原 host/模型
        val legacyEntry = ProviderCatalogPolicy.legacyProvider(def.id)
        val legacyModels = legacyEntry?.models?.map { it.id } ?: emptyList()
        // 目录厂商的 catalogModels 与 def.availableModels 是同一份列表，不再重复拼接
        val defModels = if (catalogModels === def.availableModels) emptyList() else def.availableModels
        val allModels = (catalogModels + legacyModels + defModels + saved.availableModels + saved.selectedModels).distinct()
        ProviderState(
            def = def.copy(availableModels = allModels),
            apiKey = draft?.first ?: storedApiKey,
            customHost = draft?.second ?: (saved.customApiHost?.takeIf { it.isNotBlank() } ?: ""),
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
    val previewProviders = PreviewProvidersLocal.current
    val previewExpandedId = PreviewExpandedIdLocal.current
    val previewTestStates = PreviewTestStatesLocal.current
    val previewCatalogMeta = PreviewCatalogMetaLocal.current

    var searchText by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf(previewExpandedId) }
    var catalogSync by remember { mutableStateOf<CatalogSyncState>(CatalogSyncState.Idle) }
    val scope = rememberCoroutineScope()

    val providers = remember {
        val initial = previewProviders ?: buildInitialProviders()
        mutableStateListOf(*initial.toTypedArray())
    }
    var catalogMeta by remember {
        mutableStateOf(previewCatalogMeta ?: try { ProviderStorage.getProviderData() } catch (_: Exception) { null })
    }
    var testStates by remember { mutableStateOf(previewTestStates) }
    var showSaveToast by remember { mutableStateOf<String?>(null) }
    var pickerProviderId by remember { mutableStateOf<String?>(null) }
    var manualAddProviderId by remember { mutableStateOf<String?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    var pendingDeleteProvider by remember { mutableStateOf<ProviderState?>(null) }

    val filtered = remember(providers.toList(), searchText) {
        val q = searchText.trim()
        if (q.isEmpty()) providers.toList()
        else providers.filter {
            it.def.name.contains(q, ignoreCase = true) || it.def.id.contains(q, ignoreCase = true)
        }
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

            // 在线更新模型目录卡片
            Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(t.gb.copy(alpha = if (t.isLight) 0.5f else 0.08f))
                        .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.2f else 0.06f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("在线更新模型目录", style = DW.LabelMedium.copy(color = t.ob))
                        Spacer(Modifier.height(2.dp))
                        val metaDesc = catalogMeta?.let { d ->
                            "当前目录 v${d.version}（${d.providerCount} 厂商 / ${d.modelCount} 模型）"
                        } ?: "从云端同步最新厂商与模型列表"
                        Text(metaDesc, style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp))
                    }
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val scale = remember { Animatable(1f) }
                    LaunchedEffect(pressed) {
                        if (pressed) scale.snapTo(0.85f)
                        else scale.animateTo(1f, spring(dampingRatio = 0.15f, stiffness = 500f))
                    }
                    val isChecking = catalogSync is CatalogSyncState.Checking
                    Box(
                        Modifier.scale(scale.value).clip(RoundedCornerShape(12.dp))
                            .background(if (isChecking) t.p.copy(alpha = 0.15f) else t.p.copy(alpha = if (t.isLight) 0.1f else 0.15f))
                            .border(1.dp, t.p.copy(alpha = if (t.isLight) 0.3f else 0.2f), RoundedCornerShape(12.dp))
                            .clickable(interactionSource = interaction, indication = null) {
                                if (!isChecking) {
                                    catalogSync = CatalogSyncState.Checking
                                    scope.launch {
                                        val result = ProviderSyncManager.syncCatalog()
                                        if (result.success) {
                                            ModelCapabilityChecker.invalidateCache()
                                            catalogMeta = try { ProviderStorage.getProviderData() } catch (_: Exception) { null }
                                            // 保留当前卡片中尚未点击「保存」的 API Key / Host 草稿
                                            val unsavedDrafts = providers.associate { it.def.id to (it.apiKey to it.customHost) }
                                            providers.clear()
                                            providers.addAll(buildInitialProviders(unsavedDrafts))
                                            catalogSync = CatalogSyncState.Success(
                                                alreadyUpToDate = result.alreadyUpToDate,
                                                visionCount = result.visionCount,
                                                totalCount = result.totalCount,
                                                languageCount = result.languageCount,
                                                providerCount = result.providerCount,
                                                newProviderCount = result.newProviderCount,
                                                newModelCount = result.newModelCount
                                            )
                                        } else {
                                            catalogSync = CatalogSyncState.Fail(result.message)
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

            when (val state = catalogSync) {
                is CatalogSyncState.Success -> {
                    val text = if (state.alreadyUpToDate) {
                        "已是最新目录：共 ${state.providerCount} 厂商，${state.totalCount} 模型"
                    } else {
                        val providerInfo = if (state.newProviderCount > 0) "新增 ${state.newProviderCount} 个厂商" else "共 ${state.providerCount} 厂商"
                        val modelInfo = if (state.newModelCount > 0) "新增 ${state.newModelCount} 个模型" else "共 ${state.totalCount} 模型"
                        "同步完成：$providerInfo，$modelInfo"
                    }
                    Text(
                        text,
                        style = DW.BodySmall.copy(color = t.ok, fontSize = 11.sp),
                        modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp)
                    )
                }
                is CatalogSyncState.Fail -> {
                    Text(
                        "同步失败：${state.msg}",
                        style = DW.BodySmall.copy(color = t.err, fontSize = 11.sp),
                        modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp)
                    )
                }
                else -> {}
            }

            Spacer(Modifier.height(4.dp))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp)
            ) {
                items(items = filtered, key = { it.def.id }) { ps ->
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
                                // 防止重命名碰撞误删其他已选模型
                                if (newId != oldId && newId in current.selectedModels) {
                                    return@ModelProviderCard
                                }
                                val newSelected = current.selectedModels.map { if (it == oldId) newId else it }
                                val newConfigs = current.modelConfigs.toMutableMap().apply {
                                    remove(oldId)
                                    put(newId, updatedConfig.copy(id = newId))
                                }
                                // 仅在模型 ID 真正重命名时替换 availableModels 中的对应项，不累积残缺前缀
                                val newAvailable = if (newId != oldId) {
                                    (current.def.availableModels.map { if (it == oldId) newId else it } + newId).distinct()
                                } else {
                                    current.def.availableModels
                                }
                                val updated = current.copy(
                                    selectedModels = newSelected,
                                    modelConfigs = newConfigs,
                                    def = current.def.copy(availableModels = newAvailable)
                                )
                                providers[idx] = updated
                                persistProviderState(updated)
                                // 若当前激活的 LLM 或 VLM 模型正好是被重命名的模型，同步更新 AppConfig
                                if (newId != oldId) {
                                    try {
                                        if (AppConfig.getModelName() == oldId) AppConfig.saveModelName(newId)
                                        if (AppConfig.getVisionModelName() == oldId) AppConfig.saveVisionModelName(newId)
                                    } catch (_: Exception) {}
                                }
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
                            { pendingDeleteProvider = ps }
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
                    val insertIdx = (providers.indexOfFirst { it.def.id == "custom" } + 1).coerceIn(0, providers.size)
                    providers.add(insertIdx, newState)
                    persistProviderState(newState)
                    expandedId = newId
                    showAddProviderDialog = false
                }
            )
        }

        pendingDeleteProvider?.let { target ->
            PremiumDialog(
                onDismiss = { pendingDeleteProvider = null },
                title = "删除自定义厂商",
                message = "确定要删除「${target.def.name}」及其 API Key 和自定义模型配置吗？",
                confirmText = "删除",
                onConfirm = {
                    providers.removeAll { it.def.id == target.def.id }
                    ProviderStorage.deleteUserConfig(target.def.id)
                    if (expandedId == target.def.id) expandedId = null
                    pendingDeleteProvider = null
                },
                dismissText = "取消",
                onDismissAction = { pendingDeleteProvider = null }
            )
        }
    }
}
