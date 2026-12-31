package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.providers.ResolvedModelRoute

/**
 * 本地题库与 Tier 2 SLM RAG 可用性检测器（接入 [AvailabilityCheckCoordinator]）。
 */
internal object LocalBankAvailabilityChecker {

    suspend fun check(
        snapshot: AvailabilitySnapshot,
        probeRagModel: (suspend (ResolvedModelRoute) -> Result<Long>)? = null
    ): AvailabilityCheckItem {
        if (snapshot.bankMode == BankMode.DISABLED) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.LOCAL_BANK,
                title = "本地题库",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "已关闭",
                detail = "当前未启用本地题库检索"
            )
        }

        if (snapshot.enabledBankCount <= 0 || snapshot.enabledBankQuestionCount <= 0) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.LOCAL_BANK,
                title = "本地题库",
                status = AvailabilityStatus.MISSING,
                badgeText = "无可用题库",
                detail = "本地题库已设为「${snapshot.bankMode.displayLabel}」，但暂无已启用的非空题库，请前往「扩展」导入或启用",
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )
        }

        val bankSummary = "${snapshot.enabledBankCount} 个题库（共 ${snapshot.enabledBankQuestionCount} 题）"
        if (!snapshot.bankRagEnabled) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.LOCAL_BANK,
                title = "本地题库",
                status = AvailabilityStatus.OK,
                badgeText = "${snapshot.enabledBankQuestionCount} 题",
                detail = "$bankSummary · ${snapshot.bankMode.displayLabel}已就绪"
            )
        }

        val ragTarget = snapshot.bankRagTarget
            ?: return AvailabilityCheckItem(
                id = AvailabilityCheckId.LOCAL_BANK,
                title = "本地题库",
                status = AvailabilityStatus.MISSING,
                badgeText = "缺核对模型",
                detail = "$bankSummary，已开启本地 RAG 核对但尚未选择可用模型",
                remediation = AvailabilityRemediation.EXTENSION_CONFIG
            )

        val runProbe: suspend (ResolvedModelRoute) -> Result<Long> =
            probeRagModel ?: { ModelConnectivityProbe.probeText(it) }
        val ragName = "${ragTarget.providerName} / ${ragTarget.modelId}"
        return runProbe(ragTarget).fold(
            onSuccess = { ms ->
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.LOCAL_BANK,
                    title = "本地题库",
                    status = AvailabilityStatus.OK,
                    badgeText = if (ms > 0) "${ms}ms" else "就绪",
                    detail = "$bankSummary · RAG $ragName 连通正常"
                )
            },
            onFailure = { err ->
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.LOCAL_BANK,
                    title = "本地题库",
                    status = AvailabilityStatus.FAILED,
                    badgeText = "RAG 异常",
                    detail = "$bankSummary · RAG $ragName：${err.message ?: "连接失败"}",
                    remediation = AvailabilityRemediation.EXTENSION_CONFIG
                )
            }
        )
    }
}
