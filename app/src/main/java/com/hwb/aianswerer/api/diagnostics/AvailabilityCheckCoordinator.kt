package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.api.asr.AsrDiagnostics
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.ResolvedModelRoute
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * 全链路可用性自检并行编排器：
 * 仅负责并行调度各领域检测器并聚合最终 [AvailabilityReport]，不包含具体存储读写或协议细节。
 */
object AvailabilityCheckCoordinator {

    suspend fun runCurrentCheck(
        missingPermissionTitles: List<String>,
        readyPermissionCount: Int,
        totalPermissionCount: Int,
        overlayGranted: Boolean = true
    ): AvailabilityReport {
        val snapshot = AvailabilitySnapshotCollector.collect(
            missingPermissionTitles = missingPermissionTitles,
            readyPermissionCount = readyPermissionCount,
            totalPermissionCount = totalPermissionCount,
            overlayGranted = overlayGranted
        )
        return runFullCheck(snapshot)
    }

    internal suspend fun runFullCheck(
        snapshot: AvailabilitySnapshot,
        probeModel: (suspend (ResolvedModelRoute) -> Result<Long>)? = null,
        probeSearch: (suspend (LocalWebSearchConfig) -> Result<Long>)? = null,
        probeMcp: (suspend (McpServerConfig) -> Result<Long>)? = null,
        probeVision: (suspend (ResolvedModelRoute) -> Result<Long>)? = null,
        probeBankRag: (suspend (ResolvedModelRoute) -> Result<Long>)? = null,
        probeAsr: (suspend (String, String) -> Result<Long>)? = null
    ): AvailabilityReport = coroutineScope {
        val envItem = PermissionAvailabilityChecker.check(snapshot)
        val stealthItem = StealthProtectionAvailabilityChecker.check(snapshot)
        val llmSupportsTools = snapshot.llmTarget?.supportsTools == true

        val modelsDeferred = async {
            ModelAvailabilityChecker.checkLlmAndVlm(snapshot, probeModel, probeVision)
        }
        val searchDeferred = async {
            ExtensionAvailabilityChecker.checkSearch(snapshot, llmSupportsTools, probeSearch)
        }
        val mcpDeferred = async {
            ExtensionAvailabilityChecker.checkMcp(snapshot, llmSupportsTools, probeMcp)
        }
        val bankDeferred = async {
            LocalBankAvailabilityChecker.check(snapshot, probeBankRag)
        }
        val asrDeferred = async {
            val configItem = AsrAvailabilityChecker.check(snapshot)
            if (configItem.status != AvailabilityStatus.OK) {
                configItem
            } else {
                val runProbe: suspend (String, String) -> Result<Long> = probeAsr
                    ?: { endpoint, key -> AsrDiagnostics.testConnectivity(endpoint, key) }
                runProbe(snapshot.asrEndpoint, snapshot.asrApiKey).fold(
                    onSuccess = { latencyMs ->
                        configItem.copy(
                            badgeText = if (latencyMs > 0L) "${latencyMs}ms" else "已连通",
                            detail = "录音权限与 ASR 服务端点连通正常"
                        )
                    },
                    onFailure = { error ->
                        configItem.copy(
                            status = AvailabilityStatus.FAILED,
                            badgeText = "连接失败",
                            detail = error.message ?: "ASR 服务连接失败",
                            remediation = AvailabilityRemediation.AUDIO_CONFIG
                        )
                    }
                )
            }
        }

        val modelBundle = modelsDeferred.await()
        AvailabilityReport(
            items = listOf(
                envItem,
                stealthItem,
                modelBundle.llmItem,
                modelBundle.vlmItem,
                searchDeferred.await(),
                mcpDeferred.await(),
                bankDeferred.await(),
                asrDeferred.await()
            )
        )
    }
}
