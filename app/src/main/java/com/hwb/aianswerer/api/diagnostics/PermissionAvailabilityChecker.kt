package com.hwb.aianswerer.api.diagnostics

/**
 * 运行环境与系统权限可用性检测器（纯逻辑，不直接依赖 Android Context）。
 */
internal object PermissionAvailabilityChecker {

    fun check(snapshot: AvailabilitySnapshot): AvailabilityCheckItem {
        return if (snapshot.missingPermissionTitles.isEmpty()) {
            AvailabilityCheckItem(
                id = AvailabilityCheckId.ENVIRONMENT,
                title = "运行环境与权限",
                status = AvailabilityStatus.OK,
                badgeText = "${snapshot.readyPermissionCount}/${snapshot.totalPermissionCount}",
                detail = "所需权限与采集通道已全部就绪"
            )
        } else {
            AvailabilityCheckItem(
                id = AvailabilityCheckId.ENVIRONMENT,
                title = "运行环境与权限",
                status = AvailabilityStatus.MISSING,
                badgeText = "缺 ${snapshot.missingPermissionTitles.size} 项",
                detail = "缺失：${snapshot.missingPermissionTitles.joinToString("、")}",
                remediation = AvailabilityRemediation.PERMISSIONS
            )
        }
    }
}
