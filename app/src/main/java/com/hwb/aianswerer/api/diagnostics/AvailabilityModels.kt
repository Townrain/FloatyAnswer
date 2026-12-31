package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.ResolvedModelRoute

enum class AvailabilityCheckId {
    ENVIRONMENT,
    LLM,
    VLM,
    WEB_SEARCH,
    MCP,
    LOCAL_BANK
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
internal data class AvailabilitySnapshot(
    val missingPermissionTitles: List<String>,
    val readyPermissionCount: Int,
    val totalPermissionCount: Int,
    val llmTarget: ResolvedModelRoute?,
    val visionRequested: Boolean,
    val vlmTarget: ResolvedModelRoute?,
    val visionJsonMode: Boolean,
    val outputLanguage: String,
    val searchGlobalEnabled: Boolean,
    val selectedSearchName: String,
    val enabledSearchProviders: List<LocalWebSearchConfig>,
    val enabledMcpServers: List<McpServerConfig>,
    val mcpClientReady: Boolean,
    val bankMode: BankMode = BankMode.DISABLED,
    val enabledBankCount: Int = 0,
    val enabledBankQuestionCount: Int = 0,
    val bankRagEnabled: Boolean = false,
    val bankRagTarget: ResolvedModelRoute? = null
)
