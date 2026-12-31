package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.providers.ResolvedModelRoute
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * 首页与进阶设置使用实际答题路由。即使主模型和视觉模型相同，也要分别验证文本和图片输入。
 */
internal object ModelAvailabilityChecker {
    data class ModelCheckBundle(
        val llmItem: AvailabilityCheckItem,
        val vlmItem: AvailabilityCheckItem
    )

    suspend fun checkLlmAndVlm(
        snapshot: AvailabilitySnapshot,
        probeModel: (suspend (ResolvedModelRoute) -> Result<Long>)? = null,
        probeVision: (suspend (ResolvedModelRoute) -> Result<Long>)? = null
    ): ModelCheckBundle = coroutineScope {
        val isOfflineBankReady = snapshot.bankMode == BankMode.OFFLINE_ONLY &&
            snapshot.enabledBankQuestionCount > 0
        val llm = async {
            if (isOfflineBankReady) {
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.LLM,
                    title = "主推理 LLM",
                    status = AvailabilityStatus.SKIPPED,
                    badgeText = "离线跳过",
                    detail = "当前为「仅本地离线」模式，答题无需云端主模型"
                )
            } else {
                evaluateModel(
                    id = AvailabilityCheckId.LLM,
                    title = "主推理 LLM",
                    target = snapshot.llmTarget,
                    missingBadge = "缺模型",
                    missingDetail = "主模型未配置或不可用，请在「模型」页检查厂商地址、鉴权和模型",
                    probe = probeModel ?: { ModelConnectivityProbe.probeText(it) }
                )
            }
        }
        val vlm = async {
            if (isOfflineBankReady) {
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.VLM,
                    title = "视觉模型 VLM",
                    status = AvailabilityStatus.SKIPPED,
                    badgeText = "离线跳过",
                    detail = "当前为「仅本地离线」模式，将使用本地 OCR 或读屏查题库"
                )
            } else if (!snapshot.visionRequested) {
                if (snapshot.outputLanguage.contains("(VLM)")) {
                    AvailabilityCheckItem(
                        id = AvailabilityCheckId.VLM,
                        title = "视觉模型 VLM",
                        status = AvailabilityStatus.MISSING,
                        badgeText = "建议开启",
                        detail = "当前输出语言为「${snapshot.outputLanguage}」，建议开启视觉模型以保障识别准确率",
                        remediation = AvailabilityRemediation.MODEL_CONFIG
                    )
                } else {
                    AvailabilityCheckItem(
                        id = AvailabilityCheckId.VLM,
                        title = "视觉模型 VLM",
                        status = AvailabilityStatus.SKIPPED,
                        badgeText = "已关闭",
                        detail = "仅使用本地 OCR 识别文字"
                    )
                }
            } else {
                evaluateModel(
                    id = AvailabilityCheckId.VLM,
                    title = "视觉模型 VLM",
                    target = snapshot.vlmTarget,
                    missingBadge = "缺视觉模型",
                    missingDetail = "已开启视觉模式，请在「模型」页检查所选厂商及模型的图片输入能力",
                    probe = probeVision ?: { ModelConnectivityProbe.probeImage(it, snapshot.visionJsonMode) }
                )
            }
        }
        ModelCheckBundle(llm.await(), vlm.await())
    }

    suspend fun probeActiveLlm(
        snapshot: AvailabilitySnapshot = AvailabilitySnapshotCollector.collect(),
        probeModel: (suspend (ResolvedModelRoute) -> Result<Long>)? = null
    ): Result<Long> {
        val target = snapshot.llmTarget
            ?: return Result.failure(IllegalStateException("请先在「模型」页启用并配置主推理模型"))
        return if (probeModel != null) probeModel(target) else ModelConnectivityProbe.probeText(target)
    }

    suspend fun probeActiveVlm(
        snapshot: AvailabilitySnapshot = AvailabilitySnapshotCollector.collect(),
        probeModel: (suspend (ResolvedModelRoute) -> Result<Long>)? = null
    ): Result<Long> {
        val target = snapshot.vlmTarget.takeIf { snapshot.visionRequested }
            ?: return Result.failure(IllegalStateException("请先在首页或「模型」页开启并选择可用的视觉模型"))
        return if (probeModel != null) probeModel(target)
            else ModelConnectivityProbe.probeImage(target, snapshot.visionJsonMode)
    }

    private suspend fun evaluateModel(
        id: AvailabilityCheckId,
        title: String,
        target: ResolvedModelRoute?,
        missingBadge: String,
        missingDetail: String,
        probe: suspend (ResolvedModelRoute) -> Result<Long>
    ): AvailabilityCheckItem {
        if (target == null) {
            return AvailabilityCheckItem(
                id = id,
                title = title,
                status = AvailabilityStatus.MISSING,
                badgeText = missingBadge,
                detail = missingDetail,
                remediation = AvailabilityRemediation.MODEL_CONFIG
            )
        }
        val name = "${target.providerName} / ${target.modelId}"
        return probe(target).fold(
            onSuccess = { ms ->
                AvailabilityCheckItem(
                    id = id,
                    title = title,
                    status = AvailabilityStatus.OK,
                    badgeText = "${ms}ms",
                    detail = if (id == AvailabilityCheckId.VLM) "$name 图片输入已验证" else "$name 可用"
                )
            },
            onFailure = { err ->
                AvailabilityCheckItem(
                    id = id,
                    title = title,
                    status = AvailabilityStatus.FAILED,
                    badgeText = "异常",
                    detail = "$name：${err.message ?: "连接失败"}",
                    remediation = AvailabilityRemediation.MODEL_CONFIG
                )
            }
        )
    }
}
