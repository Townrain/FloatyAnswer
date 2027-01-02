package com.hwb.aianswerer.ui.pages

import androidx.annotation.StringRes
import com.hwb.aianswerer.R
import com.hwb.aianswerer.api.diagnostics.AvailabilityReport
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig

/**
 * 首页动态运行环境检查项（按当前所选采集通道动态计算，避免对默认截图用户产生无障碍/Shizuku 误报焦虑）。
 */
internal enum class ReadinessItemId {
    OVERLAY,
    SHIZUKU,
    ROOT_COMPATIBILITY,
    ACCESSIBILITY,
    NOTIFICATIONS
}

internal enum class ReadinessSeverity { OK, WARN, ERR }

internal data class ReadinessItem(
    val id: ReadinessItemId,
    val title: String,
    val badgeText: String,
    val severity: ReadinessSeverity,
    val actionLabel: String? = null
)

internal data class HomeReadinessSummary(
    val items: List<ReadinessItem>,
    val note: String? = null
) {
    val totalCount: Int get() = items.size
    val readyCount: Int get() = items.count { it.severity == ReadinessSeverity.OK }
    val allReady: Boolean get() = readyCount == totalCount
}

internal data class HomeAvailabilityVersion(
    val configRevision: Int,
    val readiness: HomeReadinessSummary,
    val recordAudioPermissionGranted: Boolean
)

internal data class CheckedHomeAvailability(
    val report: AvailabilityReport,
    val version: HomeAvailabilityVersion
) {
    fun isStale(current: HomeAvailabilityVersion): Boolean = version != current
}

/**
 * 纯逻辑计算当前采集通道所需的运行权限与环境状态（便于单测）。
 */
internal fun computeHomeReadiness(
    shizukuMode: Boolean,
    rootMode: Boolean = false,
    accessibilityCaptureMode: Boolean,
    overlayGranted: Boolean,
    shizukuStatus: ShizukuStatus,
    accessibilityGranted: Boolean,
    notificationsRequired: Boolean,
    notificationsGranted: Boolean,
    rootSupportedOnDevice: Boolean = true
): HomeReadinessSummary {
    val items = mutableListOf<ReadinessItem>()

    items.add(
        ReadinessItem(
            id = ReadinessItemId.OVERLAY,
            title = "悬浮窗权限 (Overlay)",
            badgeText = if (overlayGranted) "已授权" else "未开启",
            severity = if (overlayGranted) ReadinessSeverity.OK else ReadinessSeverity.WARN,
            actionLabel = if (overlayGranted) null else "去系统设置"
        )
    )

    if (shizukuMode) {
        val (badge, severity, action) = when (shizukuStatus) {
            ShizukuStatus.READY -> Triple("Shizuku 已就绪", ReadinessSeverity.OK, null)
            ShizukuStatus.PERMISSION_REQUIRED -> Triple("待授权 Shizuku", ReadinessSeverity.WARN, "一键授权")
            ShizukuStatus.NOT_RUNNING -> Triple("Shizuku 未运行", ReadinessSeverity.WARN, "打开 Shizuku")
            ShizukuStatus.NOT_INSTALLED -> Triple("未安装 Shizuku", ReadinessSeverity.ERR, null)
            ShizukuStatus.UNSUPPORTED_VERSION -> Triple("Shizuku 版本过低", ReadinessSeverity.ERR, null)
        }
        items.add(
            ReadinessItem(
                id = ReadinessItemId.SHIZUKU,
                title = "Shizuku 静默通道",
                badgeText = badge,
                severity = severity,
                actionLabel = action
            )
        )
    } else if (rootMode) {
        if (!rootSupportedOnDevice) {
            items.add(
                ReadinessItem(
                    id = ReadinessItemId.ROOT_COMPATIBILITY,
                    title = "Root 静默截屏系统要求",
                    badgeText = "需 Android 12+",
                    severity = ReadinessSeverity.ERR,
                    actionLabel = null
                )
            )
        }
    } else if (accessibilityCaptureMode) {
        items.add(
            ReadinessItem(
                id = ReadinessItemId.ACCESSIBILITY,
                title = "无障碍读屏服务",
                badgeText = if (accessibilityGranted) "运行中" else "未开启",
                severity = if (accessibilityGranted) ReadinessSeverity.OK else ReadinessSeverity.WARN,
                actionLabel = if (accessibilityGranted) null else "去开启"
            )
        )
    }

    if (notificationsRequired) {
        items.add(
            ReadinessItem(
                id = ReadinessItemId.NOTIFICATIONS,
                title = "前台通知权限",
                badgeText = if (notificationsGranted) "已授权" else "建议开启",
                severity = if (notificationsGranted) ReadinessSeverity.OK else ReadinessSeverity.WARN,
                actionLabel = if (notificationsGranted) null else "去设置"
            )
        )
    }

    val note = when {
        shizukuMode -> "Shizuku 模式优先静默读屏，遇到题图或节点不完整时自动静默截屏降级。"
        rootMode && !rootSupportedOnDevice -> "当前设备低于 Android 12，不支持 Root 静默截屏，请切换至默认或 Shizuku 模式。"
        rootMode -> "Root 模式通过系统显示接口静默截屏；启动答题时检查 Root 授权。"
        !accessibilityCaptureMode -> "默认截图模式在启动时单次弹窗授权录屏 (Android 14+ MediaProjection)，不常驻占用。"
        else -> "默认屏幕读取模式无需录屏弹窗；若开启 VLM 视觉模型则需要录屏授权。"
    }

    return HomeReadinessSummary(items = items, note = note)
}

/** 格式化 5 档思考强度的友好展示标签。 */
internal fun formatReasoningLevelLabel(level: String): String = when (level.lowercase()) {
    AppConfig.REASONING_LOW -> "Low"
    AppConfig.REASONING_MEDIUM -> "Medium"
    AppConfig.REASONING_HIGH -> "High"
    AppConfig.REASONING_MAX -> "Max"
    else -> "关闭"
}

/** 构建首页 Hero 副标题中使用的采集方式摘要。 */
@StringRes
internal fun captureChannelLabelRes(
    shizukuMode: Boolean,
    accessibilityCaptureMode: Boolean,
    visionEnabled: Boolean,
    shizukuForceVision: Boolean,
    rootMode: Boolean = false
): Int = when {
    shizukuMode && shizukuForceVision && visionEnabled -> R.string.home_capture_shizuku_direct_vlm
    shizukuMode && shizukuForceVision -> R.string.home_capture_shizuku_direct_ocr
    shizukuMode && visionEnabled -> R.string.home_capture_shizuku_read_vlm
    shizukuMode -> R.string.home_capture_shizuku_read_ocr
    rootMode && visionEnabled -> R.string.home_capture_root_vlm
    rootMode -> R.string.home_capture_root_ocr
    accessibilityCaptureMode -> R.string.home_capture_accessibility
    visionEnabled -> R.string.home_capture_screenshot_vlm
    else -> R.string.home_capture_screenshot_ocr
}
