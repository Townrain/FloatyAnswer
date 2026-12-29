package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.providers.LocalProviderConfig
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * 模型链路（LLM / VLM）可用性解析与连通探测：
 * - 统一供首页「一键测试」与「设置 → 进阶」单路诊断复用，避免两套探测逻辑漂移；
 * - 同模型直答（LLM 与 VLM 指向同一后端与模型）时自动复用单次请求结果，避免重复消耗额度。
 */
object ModelAvailabilityChecker {

    data class ModelCheckBundle(
        val llmItem: AvailabilityCheckItem,
        val vlmItem: AvailabilityCheckItem,
        val llmSupportsTools: Boolean
    )

    internal fun resolveLlmTarget(snapshot: AvailabilitySnapshot): ModelTargetResolution {
        val providers = snapshot.enabledProviders
        if (providers.isEmpty()) {
            if (snapshot.legacyLlmUrl.isNotBlank() && snapshot.legacyLlmKey.isNotBlank()) {
                val modelId = snapshot.llmModelId.ifBlank { "默认模型" }
                return ModelTargetResolution.Ready(
                    ResolvedModelTarget(
                        providerName = "自定义配置",
                        providerType = "openai",
                        apiHost = snapshot.legacyLlmUrl,
                        apiKey = snapshot.legacyLlmKey,
                        modelId = modelId,
                        supportsTools = ModelCapabilityChecker.isFunctionCallingModel(modelId),
                        isLegacyStandalone = true
                    )
                )
            }
            return ModelTargetResolution.Missing(
                badge = "缺厂商",
                detail = "尚未启用任何模型厂商，请前往「模型」页启用厂商并填写 API Key"
            )
        }

        val preferred = providers.firstOrNull { p ->
            snapshot.llmProviderId.isNotBlank() && p.id == snapshot.llmProviderId &&
                (snapshot.llmModelId.isBlank() || snapshot.llmModelId in p.selectedModels)
        } ?: providers.firstOrNull { p ->
            snapshot.llmModelId.isNotBlank() && snapshot.llmModelId in p.selectedModels
        } ?: providers.firstOrNull { p ->
            hasCompleteCredentials(p) && p.selectedModels.any { it.isNotBlank() }
        } ?: providers.first()

        val isOllama = preferred.type.equals("ollama", ignoreCase = true)
        if (preferred.apiHost.isBlank()) {
            return ModelTargetResolution.Missing(
                badge = "缺地址",
                detail = "厂商「${preferred.name}」未填写 Base URL / API Host"
            )
        }
        if (!isOllama && preferred.apiKey.isBlank()) {
            return ModelTargetResolution.Missing(
                badge = "缺 Key",
                detail = "厂商「${preferred.name}」未填写 API Key"
            )
        }
        val modelId = snapshot.llmModelId.takeIf { it.isNotBlank() && it in preferred.selectedModels }
            ?: preferred.selectedModels.firstOrNull { it.isNotBlank() }
            ?: return ModelTargetResolution.Missing(
                badge = "缺模型",
                detail = "厂商「${preferred.name}」尚未添加可用模型"
            )

        val customCfg = preferred.modelConfigs[modelId]
        val supportsTools = customCfg?.supportsTools ?: ModelCapabilityChecker.isFunctionCallingModel(modelId)
        return ModelTargetResolution.Ready(
            ResolvedModelTarget(
                providerName = preferred.name,
                providerType = preferred.type,
                apiHost = preferred.apiHost,
                apiKey = preferred.apiKey,
                modelId = modelId,
                supportsTools = supportsTools
            )
        )
    }

    internal fun resolveVlmTarget(snapshot: AvailabilitySnapshot): ModelTargetResolution {
        val providers = snapshot.enabledProviders
        if (providers.isEmpty()) {
            return ModelTargetResolution.Missing(
                badge = "缺厂商",
                detail = "已开启视觉模式，但未启用任何包含视觉模型的厂商"
            )
        }

        val candidates = providers.flatMap { p ->
            p.selectedModels
                .filter { it.isNotBlank() && isVisionCapable(p, it) }
                .map { mid -> p to mid }
        }
        if (candidates.isEmpty()) {
            return ModelTargetResolution.Missing(
                badge = "缺视觉模型",
                detail = "已开启视觉模式，但已启用厂商中尚未选择支持图片输入的模型"
            )
        }

        val (provider, modelId) = candidates.firstOrNull { (p, mid) ->
            mid == snapshot.vlmModelId && (snapshot.vlmProviderId.isBlank() || p.id == snapshot.vlmProviderId)
        } ?: candidates.firstOrNull { (_, mid) ->
            mid == snapshot.vlmModelId
        } ?: candidates.first()

        val isOllama = provider.type.equals("ollama", ignoreCase = true)
        if (provider.apiHost.isBlank()) {
            return ModelTargetResolution.Missing(
                badge = "缺地址",
                detail = "视觉厂商「${provider.name}」未填写 Base URL / API Host"
            )
        }
        if (!isOllama && provider.apiKey.isBlank()) {
            return ModelTargetResolution.Missing(
                badge = "缺 Key",
                detail = "视觉厂商「${provider.name}」未填写 API Key"
            )
        }

        val customCfg = provider.modelConfigs[modelId]
        val supportsTools = customCfg?.supportsTools ?: ModelCapabilityChecker.isFunctionCallingModel(modelId)
        return ModelTargetResolution.Ready(
            ResolvedModelTarget(
                providerName = provider.name,
                providerType = provider.type,
                apiHost = provider.apiHost,
                apiKey = provider.apiKey,
                modelId = modelId,
                supportsTools = supportsTools
            )
        )
    }

    internal fun resolveLlmSupportsTools(snapshot: AvailabilitySnapshot): Boolean =
        when (val res = resolveLlmTarget(snapshot)) {
            is ModelTargetResolution.Ready -> res.target.supportsTools
            is ModelTargetResolution.Missing -> snapshot.llmModelId.isBlank() ||
                ModelCapabilityChecker.isFunctionCallingModel(snapshot.llmModelId)
        }

    suspend fun checkLlmAndVlm(
        snapshot: AvailabilitySnapshot,
        probeModel: (suspend (ResolvedModelTarget) -> Result<Long>)? = null
    ): ModelCheckBundle = coroutineScope {
        val runProbe: suspend (ResolvedModelTarget) -> Result<Long> = probeModel ?: ::probeTarget
        val llmRes = resolveLlmTarget(snapshot)
        val llmSupportsTools = when (llmRes) {
            is ModelTargetResolution.Ready -> llmRes.target.supportsTools
            is ModelTargetResolution.Missing -> snapshot.llmModelId.isBlank() ||
                ModelCapabilityChecker.isFunctionCallingModel(snapshot.llmModelId)
        }
        val vlmRes = if (snapshot.visionEnabled) resolveVlmTarget(snapshot) else null
        val sameModelDirect = llmRes is ModelTargetResolution.Ready &&
            vlmRes is ModelTargetResolution.Ready &&
            isSameTarget(llmRes.target, vlmRes.target)

        val llmDeferred = async {
            evaluateSingleModel(
                id = AvailabilityCheckId.LLM,
                title = "主推理 LLM",
                resolution = llmRes,
                probeModel = runProbe
            )
        }

        val vlmDeferred = async {
            when {
                !snapshot.visionEnabled -> {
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
                }
                sameModelDirect -> {
                    val llmResult = llmDeferred.await()
                    val target = (vlmRes as ModelTargetResolution.Ready).target
                    if (llmResult.status == AvailabilityStatus.OK) {
                        AvailabilityCheckItem(
                            id = AvailabilityCheckId.VLM,
                            title = "视觉模型 VLM",
                            status = AvailabilityStatus.OK,
                            badgeText = "同模型",
                            detail = "${target.providerName} / ${target.modelId}（复用主模型连通结果 ${llmResult.badgeText}）"
                        )
                    } else {
                        AvailabilityCheckItem(
                            id = AvailabilityCheckId.VLM,
                            title = "视觉模型 VLM",
                            status = AvailabilityStatus.FAILED,
                            badgeText = "异常",
                            detail = "${target.providerName} / ${target.modelId}：与主模型共用接口，连通失败",
                            remediation = AvailabilityRemediation.MODEL_CONFIG
                        )
                    }
                }
                vlmRes != null -> evaluateSingleModel(
                    id = AvailabilityCheckId.VLM,
                    title = "视觉模型 VLM",
                    resolution = vlmRes,
                    probeModel = runProbe
                )
                else -> AvailabilityCheckItem(
                    id = AvailabilityCheckId.VLM,
                    title = "视觉模型 VLM",
                    status = AvailabilityStatus.SKIPPED,
                    badgeText = "已关闭",
                    detail = "仅使用本地 OCR 识别文字"
                )
            }
        }

        ModelCheckBundle(
            llmItem = llmDeferred.await(),
            vlmItem = vlmDeferred.await(),
            llmSupportsTools = llmSupportsTools
        )
    }

    /** 供「设置 → 进阶」单路 LLM 连通性测试复用。 */
    suspend fun probeActiveLlm(
        snapshot: AvailabilitySnapshot = AvailabilitySnapshotCollector.collect(),
        probeModel: (suspend (ResolvedModelTarget) -> Result<Long>)? = null
    ): Result<Long> = when (val res = resolveLlmTarget(snapshot)) {
        is ModelTargetResolution.Missing -> Result.failure(IllegalStateException(res.detail))
        is ModelTargetResolution.Ready -> (probeModel ?: ::probeTarget)(res.target)
    }

    /** 供「设置 → 进阶」单路 VLM 连通性测试复用。 */
    suspend fun probeActiveVlm(
        snapshot: AvailabilitySnapshot = AvailabilitySnapshotCollector.collect(),
        probeModel: (suspend (ResolvedModelTarget) -> Result<Long>)? = null
    ): Result<Long> {
        if (!snapshot.visionEnabled) {
            return Result.failure(IllegalStateException("请先在首页或模型页开启并选择视觉模型"))
        }
        return when (val res = resolveVlmTarget(snapshot)) {
            is ModelTargetResolution.Missing -> Result.failure(IllegalStateException(res.detail))
            is ModelTargetResolution.Ready -> (probeModel ?: ::probeTarget)(res.target)
        }
    }

    suspend fun probeTarget(target: ResolvedModelTarget): Result<Long> {
        return if (target.isLegacyStandalone) {
            OpenAIClient.getInstance().probeEndpoint(target.apiHost, target.apiKey, "/models")
        } else {
            DynamicApiClient.testConnection(
                apiHost = target.apiHost,
                apiKey = target.apiKey,
                modelName = target.modelId,
                type = target.providerType
            )
        }
    }

    private suspend fun evaluateSingleModel(
        id: AvailabilityCheckId,
        title: String,
        resolution: ModelTargetResolution,
        probeModel: suspend (ResolvedModelTarget) -> Result<Long>
    ): AvailabilityCheckItem = when (resolution) {
        is ModelTargetResolution.Missing -> AvailabilityCheckItem(
            id = id,
            title = title,
            status = AvailabilityStatus.MISSING,
            badgeText = resolution.badge,
            detail = resolution.detail,
            remediation = AvailabilityRemediation.MODEL_CONFIG
        )
        is ModelTargetResolution.Ready -> {
            val target = resolution.target
            probeModel(target).fold(
                onSuccess = { ms ->
                    AvailabilityCheckItem(
                        id = id,
                        title = title,
                        status = AvailabilityStatus.OK,
                        badgeText = "${ms}ms",
                        detail = "${target.providerName} / ${target.modelId} 可用"
                    )
                },
                onFailure = { err ->
                    AvailabilityCheckItem(
                        id = id,
                        title = title,
                        status = AvailabilityStatus.FAILED,
                        badgeText = "异常",
                        detail = "${target.providerName} / ${target.modelId}：${err.message ?: "连接失败"}",
                        remediation = AvailabilityRemediation.MODEL_CONFIG
                    )
                }
            )
        }
    }

    private fun hasCompleteCredentials(p: LocalProviderConfig): Boolean =
        p.apiHost.isNotBlank() && (p.apiKey.isNotBlank() || p.type.equals("ollama", ignoreCase = true))

    private fun isVisionCapable(p: LocalProviderConfig, modelId: String): Boolean {
        val cfg = p.modelConfigs[modelId]
        return cfg?.inputModalities?.takeIf { it.isNotEmpty() }
            ?.any { it.equals("image", ignoreCase = true) }
            ?: ModelCapabilityChecker.isVisionModel(modelId)
    }

    internal fun isSameTarget(a: ResolvedModelTarget, b: ResolvedModelTarget): Boolean {
        val urlA = DynamicApiClient.buildChatEndpointUrl(a.apiHost, a.providerType).lowercase()
        val urlB = DynamicApiClient.buildChatEndpointUrl(b.apiHost, b.providerType).lowercase()
        return urlA.isNotBlank() &&
            urlA == urlB &&
            a.apiKey.trim() == b.apiKey.trim() &&
            a.modelId.trim().equals(b.modelId.trim(), ignoreCase = true)
    }
}
