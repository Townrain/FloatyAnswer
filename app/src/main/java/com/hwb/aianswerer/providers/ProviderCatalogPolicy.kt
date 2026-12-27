package com.hwb.aianswerer.providers

/**
 * 本地厂商目录裁剪策略。
 *
 * MiMo Token Plan 的三个地区入口和主入口 `mimo` 暴露的是同一批 3 个模型，
 * 在「模型厂商」里只是重复卡片，按低使用率/冗余条目一并移除。
 *
 * 在目录读、写和同步入口统一应用，避免在线更新目录后又被带回来。
 */
internal object ProviderCatalogPolicy {
    val EXCLUDED_PROVIDER_IDS: Set<String> = setOf(
        "xiaomi-token-plan-cn",
        "xiaomi-token-plan-sgp",
        "xiaomi-token-plan-ams"
    )

    fun isExcluded(providerId: String): Boolean = providerId in EXCLUDED_PROVIDER_IDS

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
