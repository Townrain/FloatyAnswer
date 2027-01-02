package com.hwb.aianswerer.ui.pages.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckItem
import com.hwb.aianswerer.api.diagnostics.AvailabilityRemediation
import com.hwb.aianswerer.api.diagnostics.AvailabilityReport
import com.hwb.aianswerer.api.diagnostics.AvailabilityStatus
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19HelpHint
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.components.warnColor
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

/**
 * 首页底部「一键测试」可用性卡片：
 * 一键并行检查运行权限、主推理 LLM、视觉 VLM、默认联网搜索及外部 MCP，
 * 并直观指出缺失项或连接异常，支持直达对应配置页补全。
 */
@Composable
internal fun HomeAvailabilityCheckCard(
    t: Th,
    isTesting: Boolean,
    report: AvailabilityReport?,
    isStaleProvider: () -> Boolean,
    onRunTest: () -> Unit,
    onFixAction: (AvailabilityRemediation) -> Unit,
    modifier: Modifier = Modifier
) {
    val isStale = isStaleProvider()
    V19Card(t = t, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Text(
                        text = "可用性自检",
                        style = DW.TitleMedium.copy(
                            color = t.ob,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    V19HelpHint(
                        title = "可用性检测",
                        message = "一键并行检查运行权限、隐身防截屏状态、当前 LLM、视觉 VLM、默认搜索源和已启用扩展的可用状态。一键测试不弹系统录屏窗；开启隐身模式且为 Android 12+ 时，可点击「隐身防截屏」右侧按钮执行真帧实测。修改模型或扩展配置后可以重新测试刷新结果。",
                        t = t
                    )
                    val (badgeText, badgeTone) = when {
                        isTesting -> "检测中" to BadgeTone.ACCENT
                        report == null -> "待检测" to BadgeTone.NEUTRAL
                        isStale -> "待重新检测" to BadgeTone.WARN
                        report.allHealthy -> "全部可用 (${report.okCount}/${report.activeTotal})" to BadgeTone.OK
                        report.failedCount > 0 -> {
                            val label = if (report.missingCount > 0) {
                                "${report.failedCount} 异常 · ${report.missingCount} 缺失"
                            } else {
                                "${report.failedCount} 项异常"
                            }
                            label to BadgeTone.ERR
                        }
                        report.missingCount > 0 -> "${report.missingCount} 项缺失" to BadgeTone.WARN
                        else -> "已检测" to BadgeTone.NEUTRAL
                    }
                    V19MicroBadge(text = badgeText, t = t, tone = badgeTone)
                }
                V19ActionButton(
                    text = when {
                        isTesting -> "测试中..."
                        report != null -> "重新测试"
                        else -> "一键测试"
                    },
                    t = t,
                    primary = true,
                    enabled = !isTesting,
                    onClick = onRunTest
                )
            }

            if (isTesting) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.subtleSurface())
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = t.p
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在并行检测运行权限、主模型、视觉模型与扩展连通性...",
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)
                    )
                }
            } else if (report == null) {
                Text(
                    text = "一键检查当前运行权限、主推理模型、视觉模型与扩展服务配置是否完整可用，快速定位缺失项。",
                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 16.sp)
                )
            } else {
                if (isStale) {
                    Text(
                        text = "配置已更新，可点击「重新测试」刷新最新状态。",
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp)
                    )
                }

                val missingTitles = report.items
                    .filter { it.status == AvailabilityStatus.MISSING }
                    .map { it.title }
                val failedTitles = report.items
                    .filter { it.status == AvailabilityStatus.FAILED }
                    .map { it.title }

                if (missingTitles.isNotEmpty() || failedTitles.isNotEmpty()) {
                    val summaryMsg = buildString {
                        if (missingTitles.isNotEmpty()) {
                            append("缺失或受限：")
                            append(missingTitles.joinToString("、"))
                        }
                        if (failedTitles.isNotEmpty()) {
                            if (isNotEmpty()) append("；")
                            append("连通异常：")
                            append(failedTitles.joinToString("、"))
                        }
                    }
                    V19WarnBanner(
                        text = summaryMsg,
                        tone = if (failedTitles.isNotEmpty()) BadgeTone.ERR else BadgeTone.WARN,
                        t = t
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    report.items.forEach { item ->
                        AvailabilityResultRow(
                            item = item,
                            t = t,
                            onFixClick = { onFixAction(item.remediation) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AvailabilityResultRow(
    item: AvailabilityCheckItem,
    t: Th,
    onFixClick: () -> Unit
) {
    val dotColor = when (item.status) {
        AvailabilityStatus.OK -> t.ok
        AvailabilityStatus.MISSING -> t.warnColor()
        AvailabilityStatus.FAILED -> t.err
        AvailabilityStatus.SKIPPED -> t.osv.copy(alpha = 0.45f)
    }
    val badgeTone = when (item.status) {
        AvailabilityStatus.OK -> BadgeTone.OK
        AvailabilityStatus.MISSING -> BadgeTone.WARN
        AvailabilityStatus.FAILED -> BadgeTone.ERR
        AvailabilityStatus.SKIPPED -> BadgeTone.NEUTRAL
    }
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(t.subtleSurface())
            .border(0.75.dp, t.hairlineBorder(), shape)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).padding(end = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.padding(top = 5.dp)) {
                V19StatusDot(dotColor, size = 7.dp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    style = DW.LabelMedium.copy(
                        color = t.ob,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.detail,
                    style = DW.LabelSmall.copy(
                        color = if (item.status == AvailabilityStatus.FAILED) t.err else t.osv,
                        fontSize = 10.5.sp,
                        lineHeight = 14.5.sp,
                        letterSpacing = 0.sp
                    ),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        val fixLabel = remediationButtonLabel(item)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            V19MicroBadge(
                text = item.badgeText,
                t = t,
                tone = badgeTone,
                mono = item.badgeText.endsWith("ms")
            )
            if (fixLabel != null) {
                V19ActionButton(
                    text = fixLabel,
                    t = t,
                    onClick = onFixClick
                )
            }
        }
    }
}

private fun remediationButtonLabel(item: AvailabilityCheckItem): String? = when (item.remediation) {
    AvailabilityRemediation.NONE -> null
    AvailabilityRemediation.PERMISSIONS -> "去处理"
    AvailabilityRemediation.MODEL_CONFIG -> when {
        item.badgeText == "模型受限" -> "换模型"
        item.status == AvailabilityStatus.FAILED -> "去检查"
        else -> "去配置"
    }
    AvailabilityRemediation.EXTENSION_CONFIG -> when (item.status) {
        AvailabilityStatus.FAILED -> "去检查"
        else -> "去配置"
    }
    AvailabilityRemediation.STEALTH_SELF_TEST -> when (item.badgeText) {
        "待实测" -> "实测"
        "实测未完成" -> "重试"
        else -> "重测"
    }
    AvailabilityRemediation.AUDIO_CONFIG -> "去配置"
}
