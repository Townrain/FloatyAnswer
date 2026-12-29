package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig

enum class AvailabilityCheckId {
    ENVIRONMENT,
    LLM,
    VLM,
    WEB_SEARCH,
    MCP
}

enum class AvailabilityStatus {
    OK,
    MISSING,
    FAILED,
    SKIPPED
}

/**
 * 领域层修复指向：仅标识缺失或异常归属的功能域，具体按钮文案与页面导航由 UI 层自行映射。
 */
enum class AvailabilityRemediation {
    NONE,
    PERMISSIONS,
    MODEL_CONFIG,
    EXTENSION_CONFIG
}

data class AvailabilityCheckItem(
    val id: AvailabilityCheckId,
    val title: String,
    val status: AvailabilityStatus,
    val badgeText: String,
    val detail: String,
    val remediation: AvailabilityRemediation = AvailabilityRemediation.NONE
)

data class AvailabilityReport(
    val items: List<AvailabilityCheckItem>,
    val checkedAtMs: Long = System.currentTimeMillis()
) {
    val missingCount: Int get() = items.count { it.status == AvailabilityStatus.MISSING }
    val failedCount: Int get() = items.count { it.status == AvailabilityStatus.FAILED }
    val okCount: Int get() = items.count { it.status == AvailabilityStatus.OK }
    val activeTotal: Int get() = items.count { it.status != AvailabilityStatus.SKIPPED }
    val allHealthy: Boolean get() = missingCount == 0 && failedCount == 0 && okCount > 0
}

/**
 * 全链路可用性检查的不可变输入快照（纯数据，便于单测，不反向依赖 UI 层）。
 */
data class AvailabilitySnapshot(
    val missingPermissionTitles: List<String>,
    val readyPermissionCount: Int,
    val totalPermissionCount: Int,
    val enabledProviders: List<LocalProviderConfig>,
    val llmModelId: String,
    val llmProviderId: String,
    val legacyLlmUrl: String,
    val legacyLlmKey: String,
    val visionEnabled: Boolean,
    val vlmModelId: String,
    val vlmProviderId: String,
    val outputLanguage: String,
    val searchGlobalEnabled: Boolean,
    val selectedSearchName: String,
    val enabledSearchProviders: List<LocalWebSearchConfig>,
    val enabledMcpServers: List<McpServerConfig>,
    val mcpClientReady: Boolean
)

/**
 * 解析后的模型探测目标。
 */
data class ResolvedModelTarget(
    val providerName: String,
    val providerType: String,
    val apiHost: String,
    val apiKey: String,
    val modelId: String,
    val supportsTools: Boolean,
    val isLegacyStandalone: Boolean = false
)

internal sealed class ModelTargetResolution {
    data class Ready(val target: ResolvedModelTarget) : ModelTargetResolution()
    data class Missing(val badge: String, val detail: String) : ModelTargetResolution()
}
