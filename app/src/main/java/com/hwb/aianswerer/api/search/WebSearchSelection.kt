package com.hwb.aianswerer.api.search

import com.hwb.aianswerer.providers.LocalWebSearchConfig

internal object WebSearchSelection {
    const val DISABLED_PROVIDER = "关闭"

    fun isEnabled(globalEnabled: Boolean, selectedName: String): Boolean =
        globalEnabled && selectedName != DISABLED_PROVIDER

    fun resolve(
        globalEnabled: Boolean,
        selectedName: String,
        enabledProviders: List<LocalWebSearchConfig>
    ): LocalWebSearchConfig? {
        if (!isEnabled(globalEnabled, selectedName)) return null
        return enabledProviders.firstOrNull { it.name == selectedName } ?: enabledProviders.firstOrNull()
    }

    /**
     * Re-enabling search via a global switch must clear the persisted "关闭" sentinel,
     * otherwise live execution and Home stay disabled even though the switch reads ON.
     */
    fun restoredProviderName(selectedName: String, enabledProviderNames: List<String>): String? {
        if (selectedName != DISABLED_PROVIDER) return null
        return enabledProviderNames.firstOrNull().orEmpty()
    }
}
