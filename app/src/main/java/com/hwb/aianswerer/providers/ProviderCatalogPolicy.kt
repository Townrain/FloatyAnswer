package com.hwb.aianswerer.providers

/**
 * 本地厂商目录裁剪策略。
 *
 * MiMo Token Plan 的三个地区入口和主入口 `mimo` 暴露的是同一批 3 个模型，
 * 在「模型厂商」里只是重复卡片，按低使用率/冗余条目一并移除。
 *
 * 在目录读、写和同步入口统一应用，避免在线更新目录后又被带回来。
 *
 * 兼容旧用户：三个地区入口被移除前可能已有启用状态、API Key、自定义 Host 或已选模型。
 * 这里保留它们当年的元数据（名称、默认 Host、模型列表）以及“是否已配置”的纯函数判定：
 * - [ProviderStorage.getMergedProviders] 仅补回已配置的 legacy 厂商；
 * - [ProviderStorage.getEnabledProvidersFromUserConfigs] 用 legacy 元数据兜底名称/Host/模型；
 * - 设置页按旧 ID 展示与保存，不把密钥迁移到 `mimo` 域名；
 * - 目录本身仍不包含这些 ID，未配置的用户不会看到它们。
 */
internal object ProviderCatalogPolicy {
    private const val TOKEN_PLAN_CN_ID = "xiaomi-token-plan-cn"
    private const val TOKEN_PLAN_SGP_ID = "xiaomi-token-plan-sgp"
    private const val TOKEN_PLAN_AMS_ID = "xiaomi-token-plan-ams"

    val EXCLUDED_PROVIDER_IDS: Set<String> = setOf(
        TOKEN_PLAN_CN_ID,
        TOKEN_PLAN_SGP_ID,
        TOKEN_PLAN_AMS_ID
    )

    /** 已下线 legacy 厂商的固定顺序：国内、新加坡、欧美。 */
    val LEGACY_PROVIDER_IDS: List<String> = listOf(
        TOKEN_PLAN_CN_ID,
        TOKEN_PLAN_SGP_ID,
        TOKEN_PLAN_AMS_ID
    )

    private val LEGACY_MIMO_MODELS: List<ModelEntry> = listOf(
        ModelEntry(
            id = "mimo-v2.6-flash",
            name = "MiMo-V2.6-Flash",
            group = "MiMo",
            inputModalities = listOf("text", "image"),
            reasoning = true,
            reasoningEfforts = listOf("off", "high"),
            contextWindow = 1_048_576,
            maxTokens = 131_072
        ),
        ModelEntry(
            id = "mimo-v2.6-pro",
            name = "MiMo-V2.6-Pro",
            group = "MiMo",
            inputModalities = listOf("text", "image"),
            reasoning = true,
            reasoningEfforts = listOf("off", "high"),
            contextWindow = 1_048_576,
            maxTokens = 131_072
        ),
        ModelEntry(
            id = "mimo-v2.6-pro-ultraspeed",
            name = "MiMo-V2.6-Pro-UltraSpeed",
            group = "MiMo",
            inputModalities = listOf("text", "image"),
            reasoning = true,
            reasoningEfforts = listOf("off", "high"),
            contextWindow = 1_048_576,
            maxTokens = 131_072
        )
    )

    private val LEGACY_MIMO_WEBSITES = WebsiteInfo(
        official = "https://mimo.xiaomi.com",
        apiKey = "https://mimo.xiaomi.com/api-keys",
        docs = "https://mimo.xiaomi.com/docs",
        models = null
    )

    private fun legacyMimoProvider(id: String, name: String, apiHost: String): ProviderEntry = ProviderEntry(
        id = id,
        name = name,
        type = "openai",
        apiHost = apiHost,
        anthropicApiHost = null,
        models = LEGACY_MIMO_MODELS,
        websites = LEGACY_MIMO_WEBSITES
    )

    /**
     * 被目录裁剪掉的 MiMo Token Plan 地区入口 legacy 元数据。
     * key 为旧 provider id，value 沿用目录 [ProviderEntry] 结构，方便存储、路由和设置页直接复用。
     */
    val LEGACY_PROVIDERS: Map<String, ProviderEntry> = linkedMapOf(
        TOKEN_PLAN_CN_ID to legacyMimoProvider(
            id = TOKEN_PLAN_CN_ID,
            name = "MiMo Token Plan (国内)",
            apiHost = "https://token-plan-cn.xiaomimimo.com/v1"
        ),
        TOKEN_PLAN_SGP_ID to legacyMimoProvider(
            id = TOKEN_PLAN_SGP_ID,
            name = "MiMo Token Plan (新加坡)",
            apiHost = "https://token-plan-sgp.xiaomimimo.com/v1"
        ),
        TOKEN_PLAN_AMS_ID to legacyMimoProvider(
            id = TOKEN_PLAN_AMS_ID,
            name = "MiMo Token Plan (欧美)",
            apiHost = "https://token-plan-ams.xiaomimimo.com/v1"
        )
    )

    fun isExcluded(providerId: String): Boolean = providerId in EXCLUDED_PROVIDER_IDS

    fun isLegacyProvider(providerId: String): Boolean = providerId in LEGACY_PROVIDERS

    /** 返回被裁剪厂商的 legacy 元数据；非 legacy ID 返回 null。 */
    fun legacyProvider(providerId: String): ProviderEntry? = LEGACY_PROVIDERS[providerId]

    /**
     * 判断某个 legacy 厂商是否有需要保留的用户配置（纯函数，便于单测）。
     *
     * 只要 enabled、已有 API Key、填写过自定义 Host 或选过模型之一成立即视为已配置；
     * 空壳配置（例如被清空后残留的记录）返回 false，继续隐藏。
     */
    fun isLegacyProviderConfigured(
        providerId: String,
        enabled: Boolean,
        hasApiKey: Boolean,
        customApiHost: String?,
        selectedModels: List<String>
    ): Boolean {
        if (!isLegacyProvider(providerId)) return false
        return enabled ||
            hasApiKey ||
            !customApiHost.isNullOrBlank() ||
            selectedModels.any { it.isNotBlank() }
    }

    fun apply(data: ProviderDataJson): ProviderDataJson {
        if (data.providers.none { isExcluded(it.id) }) return data
        val kept = data.providers.filterNot { isExcluded(it.id) }
        return data.copy(
            providerCount = kept.size,
            modelCount = kept.sumOf { it.models.size },
            providers = kept
        )
    }
}
