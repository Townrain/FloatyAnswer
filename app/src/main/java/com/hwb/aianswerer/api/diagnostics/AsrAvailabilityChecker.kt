package com.hwb.aianswerer.api.diagnostics

import com.hwb.aianswerer.api.asr.AsrEndpointResolver
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.models.AsrEngineMode

/** Configuration and permission check for optional live audio transcription. */
internal object AsrAvailabilityChecker {

    fun check(snapshot: AvailabilitySnapshot): AvailabilityCheckItem {
        if (!snapshot.audioAsrEnabled) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.AUDIO_ASR,
                title = "语音监听与转写",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "已关闭",
                detail = "语音监听功能未启用"
            )
        }

        if (!snapshot.audioRecordPermissionGranted) {
            return missing("缺录音权限", "语音监听需要授予录音权限后才能采集音频", AvailabilityRemediation.AUDIO_CONFIG)
        }

        if (snapshot.asrEngineMode == AsrEngineMode.LOCAL_SHERPA) {
            return missing("引擎不可用", "当前版本尚未集成本地 Sherpa 推理，请在扩展设置中选择云端 ASR", AvailabilityRemediation.AUDIO_CONFIG)
        }

        val endpoint = runCatching { AsrEndpointResolver.resolve(snapshot.asrEndpoint) }.getOrNull()
            ?: return missing("缺有效端点", "请在扩展设置中填写有效的 HTTP 或 HTTPS ASR 地址", AvailabilityRemediation.AUDIO_CONFIG)
        val isLoopback = AsrEndpointResolver.isLoopback(endpoint)
        if (snapshot.bankMode == BankMode.OFFLINE_ONLY && !isLoopback) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.AUDIO_ASR,
                title = "语音监听与转写",
                status = AvailabilityStatus.SKIPPED,
                badgeText = "离线跳过",
                detail = "当前为「仅本地离线」模式，云端 ASR 已跳过；如需语音监听请改用本机回环端点"
            )
        }
        if (endpoint.scheme == "http" && !AsrEndpointResolver.isCleartextAllowedLoopback(endpoint)) {
            return missing(
                "明文受限",
                "系统仅允许 http://127.0.0.1 或 http://localhost 明文回环，远端或其他回环地址请改用 HTTPS",
                AvailabilityRemediation.AUDIO_CONFIG
            )
        }
        if (!isLoopback && snapshot.asrApiKey.isBlank()) {
            return missing("缺 API Key", "远端 ASR 服务需要 API Key。回环地址可留空", AvailabilityRemediation.AUDIO_CONFIG)
        }

        val modelNote = if (snapshot.asrModelId.isBlank()) {
            "（未填模型名，将默认使用 whisper-1）"
        } else {
            "（模型：${snapshot.asrModelId.trim()}）"
        }
        return AvailabilityCheckItem(
            id = AvailabilityCheckId.AUDIO_ASR,
            title = "语音监听与转写",
            status = AvailabilityStatus.OK,
            badgeText = if (isLoopback) "本机端点" else "配置就绪",
            detail = "采集权限与 ASR 配置已就绪$modelNote，服务连通性会在首次转写时确认"
        )
    }

    private fun missing(
        badge: String,
        detail: String,
        remediation: AvailabilityRemediation
    ) = AvailabilityCheckItem(
        id = AvailabilityCheckId.AUDIO_ASR,
        title = "语音监听与转写",
        status = AvailabilityStatus.MISSING,
        badgeText = badge,
        detail = detail,
        remediation = remediation
    )
}
