package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.WebSearchStorage

/**
 * 配置快照采集器：唯一负责从持久化单例读取当前配置，避免各检测器直接耦合全局存储。
 */
object AvailabilitySnapshotCollector {

    fun collect(
        missingPermissionTitles: List<String> = emptyList(),
        readyPermissionCount: Int = 0,
        totalPermissionCount: Int = 0
    ): AvailabilitySnapshot {
        val enabledProviders = runCatching { ProviderStorage.getEnabledProvidersFromUserConfigs() }
            .getOrDefault(emptyList())
        val enabledSearch = runCatching { WebSearchStorage.getEnabledProviders() }
            .getOrDefault(emptyList())
        val enabledMcp = runCatching { McpServerStorage.getEnabledServers() }
            .getOrDefault(emptyList())
        return AvailabilitySnapshot(
            missingPermissionTitles = missingPermissionTitles,
            readyPermissionCount = readyPermissionCount,
            totalPermissionCount = totalPermissionCount,
            enabledProviders = enabledProviders,
            llmModelId = AppConfig.getModelName(),
            llmProviderId = AppConfig.getLlmProviderId(),
            legacyLlmUrl = AppConfig.getApiUrl(),
            legacyLlmKey = AppConfig.getApiKey(),
            visionEnabled = AppConfig.isVisionEnabled(),
            vlmModelId = AppConfig.getVisionModelName(),
            vlmProviderId = AppConfig.getVlmProviderId(),
            outputLanguage = AppConfig.getOutputLanguage(),
            searchGlobalEnabled = WebSearchStorage.isSearchEnabled(),
            selectedSearchName = AppConfig.getWebSearchProvider(),
            enabledSearchProviders = enabledSearch,
            enabledMcpServers = enabledMcp,
            mcpClientReady = McpRegistry.isClientReady()
        )
    }
}
