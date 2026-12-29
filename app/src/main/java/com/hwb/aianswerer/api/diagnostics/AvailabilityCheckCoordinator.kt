package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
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
        totalPermissionCount: Int
    ): AvailabilityReport {
        val snapshot = AvailabilitySnapshotCollector.collect(
            missingPermissionTitles = missingPermissionTitles,
            readyPermissionCount = readyPermissionCount,
            totalPermissionCount = totalPermissionCount
        )
        return runFullCheck(snapshot)
    }

    suspend fun runFullCheck(
        snapshot: AvailabilitySnapshot,
        probeModel: (suspend (ResolvedModelTarget) -> Result<Long>)? = null,
        probeSearch: (suspend (LocalWebSearchConfig) -> Result<Long>)? = null,
        probeMcp: (suspend (McpServerConfig) -> Result<Long>)? = null
    ): AvailabilityReport = coroutineScope {
        val envItem = PermissionAvailabilityChecker.check(snapshot)
        val llmSupportsTools = ModelAvailabilityChecker.resolveLlmSupportsTools(snapshot)

        val modelsDeferred = async {
            ModelAvailabilityChecker.checkLlmAndVlm(snapshot, probeModel)
        }
        val searchDeferred = async {
            ExtensionAvailabilityChecker.checkSearch(snapshot, llmSupportsTools, probeSearch)
        }
        val mcpDeferred = async {
            ExtensionAvailabilityChecker.checkMcp(snapshot, llmSupportsTools, probeMcp)
        }

        val modelBundle = modelsDeferred.await()
        AvailabilityReport(
            items = listOf(
                envItem,
                modelBundle.llmItem,
                modelBundle.vlmItem,
                searchDeferred.await(),
                mcpDeferred.await()
            )
        )
    }
}
