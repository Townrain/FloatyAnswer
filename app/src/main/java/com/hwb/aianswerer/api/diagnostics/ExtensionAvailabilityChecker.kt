package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.api.search.WebSearchDiagnostics
import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout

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
        if (snapshot.bankMode == BankMode.OFFLINE_ONLY && snapshot.enabledBankQuestionCount > 0) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.WEB_SEARCH,
                title = "联网搜索",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "离线跳过",
                detail = "当前为「仅本地离线」模式，答题不发起联网搜索"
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

    internal const val MCP_PROBE_TIMEOUT_MS = 20_000L

    private data class McpProbeOutcome(
        val server: McpServerConfig,
        val latencyResult: Result<Long>,
        val remoteToolCount: Int?
    )

    suspend fun checkMcp(
        snapshot: AvailabilitySnapshot,
        llmSupportsTools: Boolean,
        probeMcp: (suspend (McpServerConfig) -> Result<Long>)? = null,
        probeTimeoutMs: Long = MCP_PROBE_TIMEOUT_MS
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
        if (snapshot.bankMode == BankMode.OFFLINE_ONLY && snapshot.enabledBankQuestionCount > 0) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "离线跳过",
                detail = "当前为「仅本地离线」模式，答题不调用外部 MCP"
            )
        }
        if (snapshot.llmTarget == null) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.MISSING,
                badgeText = "缺主模型",
                detail = "尚未配置可用的主推理模型，请先在「模型」页配置支持 Tools 的模型",
                remediation = AvailabilityRemediation.MODEL_CONFIG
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

        val outcomes = coroutineScope {
            enabled.map { server ->
                async {
                    try {
                        withTimeout(probeTimeoutMs) {
                            if (probeMcp != null) {
                                McpProbeOutcome(server, probeMcp(server), remoteToolCount = null)
                            } else {
                                val res = McpRegistry.client.testAndListTools(server)
                                McpProbeOutcome(
                                    server = server,
                                    latencyResult = res.map { it.latencyMs },
                                    remoteToolCount = res.getOrNull()?.tools?.size
                                )
                            }
                        }
                    } catch (e: TimeoutCancellationException) {
                        if (!currentCoroutineContext().isActive) throw e
                        McpProbeOutcome(
                            server = server,
                            latencyResult = Result.failure(IllegalStateException("握手超时")),
                            remoteToolCount = null
                        )
                    }
                }
            }.awaitAll()
        }
        val failures = outcomes.filter { it.latencyResult.isFailure }
        if (failures.isNotEmpty()) {
            val failedNames = failures.joinToString("、") { outcome ->
                "${outcome.server.name}(${outcome.latencyResult.exceptionOrNull()?.message ?: "失败"})"
            }
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.FAILED,
                badgeText = "${enabled.size - failures.size}/${enabled.size}",
                detail = "异常：$failedNames",
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        }

        val remoteTotalTools = outcomes.mapNotNull { it.remoteToolCount }.takeIf { it.isNotEmpty() }?.sum()
        if (remoteTotalTools == 0) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.MISSING,
                badgeText = "无可用工具",
                detail = "${enabled.size} 个 MCP Server 握手正常，但服务端未提供任何工具",
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        }

        val localEnabledTools = enabled.sumOf { srv -> srv.tools.count { it.enabled } }
        if (localEnabledTools == 0) {
            val hasCachedDisabled = enabled.any { it.tools.isNotEmpty() }
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.MCP,
                title = "外部 MCP",
                status = AvailabilityStatus.MISSING,
                badgeText = "0 工具开启",
                detail = if (hasCachedDisabled) {
                    "${enabled.size} 个 MCP Server 握手正常，但所有工具均已关闭，实际答题不会调用 MCP"
                } else {
                    "${enabled.size} 个 MCP Server 握手正常，请进入扩展详情页同步并开启所需工具"
                },
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        }

        val maxMs = outcomes.maxOfOrNull { it.latencyResult.getOrDefault(0L) } ?: 0L
        return AvailabilityCheckItem(
            id = AvailabilityCheckId.MCP,
            title = "外部 MCP",
            status = AvailabilityStatus.OK,
            badgeText = if (maxMs > 0) "${maxMs}ms" else "就绪",
            detail = "${enabled.size} 个 MCP Server 握手正常（已启用 $localEnabledTools 个工具）"
        )
    }

    private fun resolveActiveSearchProvider(snapshot: AvailabilitySnapshot): LocalWebSearchConfig? =
        WebSearchSelection.resolve(
            snapshot.searchGlobalEnabled,
            snapshot.selectedSearchName,
            snapshot.enabledSearchProviders
        )

    private fun validateSearchCredentials(active: LocalWebSearchConfig): Pair<String, String>? {
        if (active.requiresApiKeyForCurrentHost() && active.apiKey.isBlank()) {
            val detail = if (!active.requiresApiKey) {
                "搜索源「${active.name}」使用官方云服务时需填写 API Key（自建免鉴权实例请修改 API Host）"
            } else {
                "搜索源「${active.name}」未填写 API Key"
            }
            return "缺 Key" to detail
        }
        val effectiveHost = active.customApiHost?.takeIf { it.isNotBlank() } ?: active.apiHost
        if (active.requiresHost && effectiveHost.isBlank()) {
            return "缺 Host" to "搜索源「${active.name}」未填写 API Host"
        }
        return null
    }
}
