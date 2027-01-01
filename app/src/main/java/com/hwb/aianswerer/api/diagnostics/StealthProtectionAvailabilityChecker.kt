package com.hwb.aianswerer.api.diagnostics

import android.os.Build
import com.hwb.aianswerer.overlay.StealthProbeChannel
import com.hwb.aianswerer.overlay.StealthSelfTestCache
import com.hwb.aianswerer.overlay.StealthVerdict

/**
 * 悬浮窗隐身防截屏可用性检测器（纯领域逻辑，不依赖 Android Context）：
 * 根据隐身开关、系统 SDK 版本、悬浮窗权限以及与当前系统指纹匹配的实测缓存输出诊断条目。
 */
internal object StealthProtectionAvailabilityChecker {

    const val ITEM_TITLE = "隐身防截屏"

    fun check(snapshot: AvailabilitySnapshot): AvailabilityCheckItem = check(
        stealthModeEnabled = snapshot.stealthModeEnabled,
        sdkInt = snapshot.sdkInt,
        overlayGranted = snapshot.overlayGranted,
        currentOsFingerprint = snapshot.currentOsFingerprint,
        cache = snapshot.stealthSelfTestCache
    )

    fun check(
        stealthModeEnabled: Boolean,
        sdkInt: Int,
        overlayGranted: Boolean,
        currentOsFingerprint: String,
        cache: StealthSelfTestCache?
    ): AvailabilityCheckItem {
        if (!stealthModeEnabled) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.SKIPPED,
                badgeText = "未开启",
                detail = "隐身模式已关闭，截屏与录屏将正常显示悬浮窗"
            )
        }

        if (sdkInt < Build.VERSION_CODES.S) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.OK,
                badgeText = "黑块隐身",
                detail = "当前系统低于 Android 12，使用 FLAG_SECURE 保护（截屏显示黑块）"
            )
        }

        if (!overlayGranted) {
            return AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.MISSING,
                badgeText = "缺悬浮窗权限",
                detail = "需要悬浮窗权限才能实测本机防截屏效果",
                remediation = AvailabilityRemediation.PERMISSIONS
            )
        }

        val validCache = cache?.takeIf { it.isValidFor(currentOsFingerprint, sdkInt) }
            ?: return AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.MISSING,
                badgeText = "待实测",
                detail = "点击实测判断本机截屏/录屏是完全隐身还是黑块隐身",
                remediation = AvailabilityRemediation.STEALTH_SELF_TEST
            )

        val channelLabel = validCache.channel.displayLabel
        val reason = validCache.detailReason?.takeIf { it.isNotBlank() }
        return when (validCache.verdict) {
            StealthVerdict.OMITTED_NO_BLACK_BOX -> {
                val note = if (validCache.channel != StealthProbeChannel.MEDIA_PROJECTION) {
                    "（不同录屏应用策略可能存在差异）"
                } else {
                    ""
                }
                AvailabilityCheckItem(
                    id = AvailabilityCheckId.STEALTH_PROTECTION,
                    title = ITEM_TITLE,
                    status = AvailabilityStatus.OK,
                    badgeText = "完全隐身",
                    detail = "已通过 $channelLabel 实测：截屏/录屏中完全隐藏悬浮窗，不留黑块$note",
                    remediation = AvailabilityRemediation.STEALTH_SELF_TEST
                )
            }

            StealthVerdict.MASKED_BLACK_BOX -> AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.MISSING,
                badgeText = "黑块隐身",
                detail = "已通过 $channelLabel 实测：系统未放行无痕隐藏，当前由 FLAG_SECURE 遮黑保护",
                remediation = AvailabilityRemediation.STEALTH_SELF_TEST
            )

            StealthVerdict.EXPOSED_VISIBLE -> AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.FAILED,
                badgeText = "可能被截到",
                detail = "已通过 $channelLabel 实测：悬浮窗出现在截图中，请检查系统或通道限制",
                remediation = AvailabilityRemediation.STEALTH_SELF_TEST
            )

            StealthVerdict.API_UNSUPPORTED -> AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.MISSING,
                badgeText = "仅黑块隐身",
                detail = if (reason != null) {
                    "本机不支持无痕隐藏（$reason），由 FLAG_SECURE 兜底遮黑"
                } else {
                    "本机不支持无痕隐藏，由 FLAG_SECURE 兜底遮黑"
                },
                remediation = AvailabilityRemediation.STEALTH_SELF_TEST
            )

            StealthVerdict.INCONCLUSIVE -> AvailabilityCheckItem(
                id = AvailabilityCheckId.STEALTH_PROTECTION,
                title = ITEM_TITLE,
                status = AvailabilityStatus.MISSING,
                badgeText = "实测未完成",
                detail = if (reason != null) {
                    "未采集到有效参考画面（$reason），请重试"
                } else {
                    "未采集到有效参考画面（可能中途切出页面或超时），请重试"
                },
                remediation = AvailabilityRemediation.STEALTH_SELF_TEST
            )
        }
    }

    /** 在已有报告列表中原地替换或插入 [AvailabilityCheckId.STEALTH_PROTECTION] 条目，避免重跑其他探活。 */
    fun replaceInItems(
        items: List<AvailabilityCheckItem>,
        updated: AvailabilityCheckItem
    ): List<AvailabilityCheckItem> {
        val existingIdx = items.indexOfFirst { it.id == AvailabilityCheckId.STEALTH_PROTECTION }
        if (existingIdx >= 0) {
            return items.toMutableList().apply { set(existingIdx, updated) }
        }
        val envIdx = items.indexOfFirst { it.id == AvailabilityCheckId.ENVIRONMENT }
        return items.toMutableList().apply {
            add(if (envIdx >= 0) envIdx + 1 else 0, updated)
        }
    }
}
