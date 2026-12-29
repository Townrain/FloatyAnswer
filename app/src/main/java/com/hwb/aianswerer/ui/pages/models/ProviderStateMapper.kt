package com.hwb.aianswerer.ui.pages.models

import com.hwb.aianswerer.providers.ProviderCatalogPolicy
import com.hwb.aianswerer.providers.ProviderDataJson
import com.hwb.aianswerer.providers.ProviderStorage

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
