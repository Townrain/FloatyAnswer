package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.api.search.WebSearchDiagnostics
import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 扩展能力（联网搜索 / 外部 MCP）可用性检测器：
 * 统一供首页「一键测试」与「设置 → 进阶」默认搜索连通测试复用。
 */
internal object ExtensionAvailabilityChecker {

    suspend fun checkSearch(
        snapshot: AvailabilitySnapshot,
        llmSupportsTools: Boolean,
        probeSearch: (suspend (LocalWebSearchConfig) -> Result<Long>)? = null
    ): AvailabilityCheckItem {
        if (!WebSearchSelection.isEnabled(snapshot.searchGlobalEnabled, snapshot.selectedSearchName)) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.WEB_SEARCH,
                title = "联网搜索",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "已关闭",
                detail = "当前仅依靠模型自身知识作答"
            )
        }
        val active = resolveActiveSearchProvider(snapshot)
            ?: return AvailabilityCheckItem(
                id = AvailabilityCheckId.WEB_SEARCH,
                title = "联网搜索",
                status = AvailabilityStatus.MISSING,
                badgeText = "缺搜索源",
                detail = "扩展总开关已开启，但尚未启用任何联网搜索服务商",
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        if (snapshot.llmTarget == null) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.WEB_SEARCH,
                title = "联网搜索",
                status = AvailabilityStatus.MISSING,
                badgeText = "缺主模型",
                detail = "尚未配置可用的主推理模型，请先在「模型」页配置支持 Tools 的模型",
                remediation = AvailabilityRemediation.MODEL_CONFIG
            )
        }
        if (!llmSupportsTools) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.WEB_SEARCH,
                title = "联网搜索",
                status = AvailabilityStatus.MISSING,
                badgeText = "模型受限",
                detail = "当前主推理模型不支持 Tools，联网搜索将被自动旁路",
                remediation = AvailabilityRemediation.MODEL_CONFIG
            )
        }

        validateSearchCredentials(active)?.let { (badge, detail) ->
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.WEB_SEARCH,
                title = "联网搜索",
                status = AvailabilityStatus.MISSING,
                badgeText = badge,
                detail = detail,
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        }

        val runProbe: suspend (LocalWebSearchConfig) -> Result<Long> =
            probeSearch ?: { WebSearchDiagnostics.testConnectivity(it) }
        return runProbe(active).fold(
            onSuccess = { ms ->
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.WEB_SEARCH,
                    title = "联网搜索",
                    status = AvailabilityStatus.OK,
                    badgeText = if (ms > 0) "${ms}ms" else "就绪",
                    detail = "${active.name} 搜索连通正常"
                )
            },
            onFailure = { err ->
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.WEB_SEARCH,
                    title = "联网搜索",
                    status = AvailabilityStatus.FAILED,
                    badgeText = "异常",
                    detail = "${active.name}：${err.message ?: "搜索连接失败"}",
                    remediation = AvailabilityRemediation.EXTENSION_CONFIG
                )
            }
        )
    }

    /** 供「设置 → 进阶」单路默认搜索测试复用。 */
    suspend fun probeActiveSearch(
        snapshot: AvailabilitySnapshot = AvailabilitySnapshotCollector.collect(),
        probeSearch: (suspend (LocalWebSearchConfig) -> Result<Long>)? = null
    ): Result<Long> {
        val active = resolveActiveSearchProvider(snapshot)
            ?: return Result.failure(IllegalStateException("请先在扩展页启用并配置搜索服务商"))
        validateSearchCredentials(active)?.let { (_, detail) ->
            return Result.failure(IllegalStateException(detail))
        }
        val runProbe: suspend (LocalWebSearchConfig) -> Result<Long> =
            probeSearch ?: { WebSearchDiagnostics.testConnectivity(it) }
        return runProbe(active)
    }

    suspend fun checkMcp(
        snapshot: AvailabilitySnapshot,
        llmSupportsTools: Boolean,
        probeMcp: (suspend (McpServerConfig) -> Result<Long>)? = null
    ): AvailabilityCheckItem {
        val enabled = snapshot.enabledMcpServers
        if (enabled.isEmpty()) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "未启用",
                detail = "未挂载外部 MCP Server"
            )
        }
        if (!snapshot.searchGlobalEnabled) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "已暂停",
                detail = "扩展总开关已关闭（${enabled.size} 个 MCP 待启用）"
            )
        }
        if (!llmSupportsTools) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.MISSING,
                badgeText = "模型受限",
                detail = "当前主推理模型不支持 Tools，${enabled.size} 个 MCP 将被旁路",
                remediation = AvailabilityRemediation.MODEL_CONFIG
            )
        }
        if (!snapshot.mcpClientReady) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.MISSING,
                badgeText = "待接入",
                detail = "已配置 ${enabled.size} 个 MCP Server，但协议客户端尚未接入"
            )
        }

        val runMcpProbe: suspend (McpServerConfig) -> Result<Long> = probeMcp ?: { server ->
            McpRegistry.client.testAndListTools(server).map { it.latencyMs }
        }
        val results = coroutineScope {
            enabled.map { server -> async { server to runMcpProbe(server) } }.awaitAll()
        }
        val failures = results.filter { it.second.isFailure }
        return if (failures.isEmpty()) {
            val maxMs = results.maxOfOrNull { it.second.getOrDefault(0L) } ?: 0L
            AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.OK,
                badgeText = if (maxMs > 0) "${maxMs}ms" else "就绪",
                detail = "${enabled.size} 个 MCP Server 全部握手正常"
            )
        } else {
            val failedNames = failures.joinToString("、") { (srv, res) ->
                "${srv.name}(${res.exceptionOrNull()?.message ?: "失败"})"
            }
            AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.FAILED,
                badgeText = "${enabled.size - failures.size}/${enabled.size}",
                detail = "异常：$failedNames",
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        }
    }

    private fun resolveActiveSearchProvider(snapshot: AvailabilitySnapshot): LocalWebSearchConfig? =
        WebSearchSelection.resolve(
            snapshot.searchGlobalEnabled,
            snapshot.selectedSearchName,
            snapshot.enabledSearchProviders
        )

    private fun validateSearchCredentials(active: LocalWebSearchConfig): Pair<String, String>? {
        if (active.requiresApiKey && active.apiKey.isBlank()) {
            return "缺 Key" to "搜索源「${active.name}」未填写 API Key"
        }
        val effectiveHost = active.customApiHost?.takeIf { it.isNotBlank() } ?: active.apiHost
        if (active.requiresHost && effectiveHost.isBlank()) {
            return "缺 Host" to "搜索源「${active.name}」未填写 API Host"
        }
        return null
    }
}
