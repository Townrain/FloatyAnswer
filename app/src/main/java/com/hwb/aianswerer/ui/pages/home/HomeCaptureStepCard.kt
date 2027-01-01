package com.hwb.aianswerer.ui.pages.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.capture.root.RootCaptureAccess
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19AccordionDrawer
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19FlushCard
import com.hwb.aianswerer.ui.components.V19HelpHint
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

/**
 * Step 01 · 获取内容（通道、降级、裁剪区域与题型抽屉）。
 * 抽屉开关、裁剪模式、题型勾选等仅属于本卡的状态留在卡片内部，避免联动重组整页。
 */
@Composable
internal fun HomeCaptureStepCard(
    t: Th,
    channel: CaptureChannel,
    shizukuStatus: ShizukuStatus,
    accessibilityMode: Boolean,
    visionEnabled: Boolean,
    shizukuForceVision: Boolean,
    hasVisionModels: Boolean,
    externalSyncVersion: Int,
    onChannelChange: (CaptureChannel) -> Unit,
    onAccessibilityModeChange: (Boolean) -> Unit,
    onVisionEnabledChange: (Boolean) -> Unit,
    onShizukuForceVisionChange: (Boolean) -> Unit,
    onWriteLocalConfig: (notifyOverlay: Boolean, block: () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val rootMode = channel == CaptureChannel.ROOT
    val shizukuMode = channel == CaptureChannel.SHIZUKU
    val rootAuthorized by if (isPreview) {
        remember { mutableStateOf(false) }
    } else {
        RootCaptureAccess.authorization.collectAsState()
    }

    var cropMode by remember { mutableStateOf(if (isPreview) AppConfig.CROP_MODE_FULL else AppConfig.getCropMode()) }
    var questionTypes by remember {
        mutableStateOf(if (isPreview) setOf("单选题", "多选题", "不定项", "填空题", "问答题") else AppConfig.getQuestionTypes())
    }
    var drawerOpen by remember { mutableStateOf(false) }

    LaunchedEffect(externalSyncVersion) {
        if (isPreview || externalSyncVersion == 0) return@LaunchedEffect
        cropMode = AppConfig.getCropMode()
        questionTypes = AppConfig.getQuestionTypes()
    }

    val allQuestionTypes = remember(isPreview) {
        if (isPreview) listOf("单选题", "多选题", "不定项", "填空题", "问答题")
        else listOf(
            MyApplication.getString(R.string.question_type_single),
            MyApplication.getString(R.string.question_type_multiple),
            MyApplication.getString(R.string.question_type_uncertain),
            MyApplication.getString(R.string.question_type_blank),
            MyApplication.getString(R.string.question_type_essay)
        )
    }

    V19FlushCard(t = t, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val (szBadgeText, szBadgeTone) = when {
                rootMode && rootAuthorized ->
                    stringResource(R.string.home_root_badge_ready) to BadgeTone.OK
                rootMode -> stringResource(R.string.home_root_badge_pending) to BadgeTone.WARN
                !shizukuMode -> "默认通道" to BadgeTone.NEUTRAL
                shizukuStatus == ShizukuStatus.READY -> "Shizuku 已就绪" to BadgeTone.OK
                shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED -> "待授权 Shizuku" to BadgeTone.WARN
                shizukuStatus == ShizukuStatus.NOT_RUNNING -> "Shizuku 未运行" to BadgeTone.WARN
                else -> "Shizuku 不可用" to BadgeTone.ERR
            }
            StepCardHeader(
                stepNumber = "01",
                title = "获取内容",
                t = t,
                badges = { V19MicroBadge(szBadgeText, t, tone = szBadgeTone) }
            )

            V19SegmentedBar(
                options = listOf(
                    SegmentOption(CaptureChannel.STANDARD, "默认模式", "录屏 / 无障碍"),
                    SegmentOption(CaptureChannel.SHIZUKU, "Shizuku", "静默读屏"),
                    SegmentOption(CaptureChannel.ROOT, "Root", "静默截屏")
                ),
                selected = channel,
                t = t,
                onSelect = { wantedMode ->
                    val wantShizuku = wantedMode == CaptureChannel.SHIZUKU
                    val wantRoot = wantedMode == CaptureChannel.ROOT
                    if (wantedMode == channel) return@V19SegmentedBar
                    if (wantRoot && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
                        Toast.makeText(context, R.string.root_requires_android_12, Toast.LENGTH_SHORT).show()
                        return@V19SegmentedBar
                    }
                    if (wantShizuku) {
                        if (!isPreview && FloatingWindowService.isRunning &&
                            ShizukuManager.getStatus(context) != ShizukuStatus.READY
                        ) {
                            Toast.makeText(context, "请先完成 Shizuku 授权，或停止答题模式后重新进入", Toast.LENGTH_SHORT).show()
                            return@V19SegmentedBar
                        }
                    } else if (wantRoot) {
                        if (!isPreview && FloatingWindowService.isRunning) {
                            Toast.makeText(context, R.string.root_switch_requires_stop, Toast.LENGTH_SHORT).show()
                            return@V19SegmentedBar
                        }
                    } else {
                        if (!isPreview && FloatingWindowService.isRunning &&
                            !FloatingWindowService.isScreenCaptureAuthorized &&
                            (!accessibilityMode || AppConfig.isVisionEnabled())
                        ) {
                            Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再切换", Toast.LENGTH_SHORT).show()
                            return@V19SegmentedBar
                        }
                    }
                    onChannelChange(wantedMode)
                }
            )

            if (rootMode) {
                Text(
                    stringResource(R.string.home_root_mode_desc),
                    style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("VLM 视觉模型", style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp))
                    V19ToggleChip(
                        label = stringResource(
                            if (visionEnabled) R.string.home_root_vlm_chip_on else R.string.home_root_vlm_chip_off
                        ),
                        selected = visionEnabled,
                        leadingDot = true,
                        t = t,
                        onClick = {
                            val enableVlm = !visionEnabled
                            if (enableVlm && !isPreview && FloatingWindowService.isRunning && !RootCaptureAccess.isAuthorized) {
                                Toast.makeText(context, R.string.root_vlm_requires_reauth, Toast.LENGTH_SHORT).show()
                                return@V19ToggleChip
                            }
                            onVisionEnabledChange(enableVlm)
                        }
                    )
                }
            } else if (shizukuMode) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("读屏降级", style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp))
                        V19HelpHint(
                            title = "读屏降级",
                            message = "Shizuku 读屏遇到图片、公式或无法读取的内容时，可自动改用视觉模型（VLM）识图，或改用本地 OCR 提取文字。选择哪种方式取决于右侧设置，VLM 需要已配置可用的视觉模型。",
                            t = t
                        )
                    }
                    Box(Modifier.width(196.dp)) {
                        V19SegmentedBar(
                            options = listOf(
                                SegmentOption(true, "降级 VLM"),
                                SegmentOption(false, "降级 OCR")
                            ),
                            selected = visionEnabled,
                            t = t,
                            compact = true,
                            onSelect = onVisionEnabledChange
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("静默直截", style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp))
                        V19HelpHint(
                            title = "静默直截",
                            message = "开启后通过 Shizuku 直接获取屏幕截图并交给视觉模型处理，跳过无障碍读屏。适合读屏内容不完整或题目主要由图片构成的页面，需要 Shizuku 授权以及可用的 VLM。",
                            t = t
                        )
                    }
                    V19ToggleChip(
                        label = if (shizukuForceVision) "已开：直截（跳过读屏）" else "直截（跳过读屏）",
                        selected = shizukuForceVision,
                        leadingDot = true,
                        t = t,
                        onClick = { onShizukuForceVisionChange(!shizukuForceVision) }
                    )
                }
            } else {
                // 分段条与 VLM 行编为一组（组内 8dp），行样式与 Shizuku 分支的「左标签 + 右侧 ToggleChip」保持一致
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    V19SegmentedBar(
                        options = listOf(
                            SegmentOption(false, "截图模式", "MediaProjection"),
                            SegmentOption(true, "屏幕读取", "无障碍节点树")
                        ),
                        selected = accessibilityMode,
                        t = t,
                        onSelect = { wantA11y ->
                            if (wantA11y == accessibilityMode) return@V19SegmentedBar
                            if (!wantA11y && !isPreview && FloatingWindowService.isRunning &&
                                !FloatingWindowService.isScreenCaptureAuthorized
                            ) {
                                Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再切换", Toast.LENGTH_SHORT).show()
                                return@V19SegmentedBar
                            }
                            onAccessibilityModeChange(wantA11y)
                        }
                    )
                    if (!accessibilityMode) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "VLM 视觉模型",
                                style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            V19ToggleChip(
                                label = "直传截图",
                                selected = visionEnabled,
                                leadingDot = true,
                                t = t,
                                onClick = {
                                    val enableVlm = !visionEnabled
                                    if (enableVlm && !isPreview && FloatingWindowService.isRunning &&
                                        !FloatingWindowService.isScreenCaptureAuthorized
                                    ) {
                                        Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再开启 VLM", Toast.LENGTH_SHORT).show()
                                        return@V19ToggleChip
                                    }
                                    onVisionEnabledChange(enableVlm)
                                }
                            )
                        }
                    }
                }
            }
        }

        val cropDisabled = !shizukuMode && !rootMode && accessibilityMode
        val cropSummaryLabel = when {
            cropDisabled -> "不可用"
            cropMode == AppConfig.CROP_MODE_EACH -> "逐题裁剪"
            cropMode == AppConfig.CROP_MODE_ONCE -> "单次固定"
            else -> "全屏"
        }

        V19AccordionDrawer(
            summary = "识别区域：$cropSummaryLabel · 题型 (${questionTypes.size}/${allQuestionTypes.size}) · 降级策略",
            expanded = drawerOpen,
            t = t,
            onToggle = { drawerOpen = !drawerOpen }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("识别区域", style = DW.LabelSmall.copy(color = t.osv))
                V19SegmentedBar(
                    options = listOf(
                        SegmentOption(AppConfig.CROP_MODE_FULL, "全屏"),
                        SegmentOption(AppConfig.CROP_MODE_EACH, "逐题裁剪"),
                        SegmentOption(AppConfig.CROP_MODE_ONCE, "单次固定")
                    ),
                    selected = cropMode,
                    enabled = !cropDisabled,
                    compact = true,
                    t = t,
                    onSelect = { mode ->
                        cropMode = mode
                        onWriteLocalConfig(true) { AppConfig.saveCropMode(mode) }
                    }
                )
                Text(
                    text = when {
                        cropDisabled -> "屏幕读取模式下不可用"
                        rootMode -> stringResource(R.string.home_root_crop_hint)
                        shizukuMode -> "单次固定同时限定读屏区域，逐题裁剪直接框选静默截屏"
                        else -> "支持全屏识图、逐题自由框选或复用固定答题区"
                    },
                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, letterSpacing = 0.sp)
                )
            }

            HorizontalDivider(color = t.hairlineBorder().copy(alpha = 0.6f), thickness = 0.5.dp)

            Text("识别题型 (${questionTypes.size}/${allQuestionTypes.size})", style = DW.LabelSmall.copy(color = t.osv))
            V19EqualHeightRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                allQuestionTypes.take(3).forEach { qt ->
                    V19ToggleChip(
                        label = qt,
                        selected = qt in questionTypes,
                        t = t,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = {
                            val next = if (qt in questionTypes) {
                                if (questionTypes.size > 1) questionTypes - qt else questionTypes
                            } else questionTypes + qt
                            questionTypes = next
                            onWriteLocalConfig(false) { AppConfig.saveQuestionTypes(next) }
                        }
                    )
                }
            }
            V19EqualHeightRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                allQuestionTypes.drop(3).forEach { qt ->
                    V19ToggleChip(
                        label = qt,
                        selected = qt in questionTypes,
                        t = t,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = {
                            val next = if (qt in questionTypes) {
                                if (questionTypes.size > 1) questionTypes - qt else questionTypes
                            } else questionTypes + qt
                            questionTypes = next
                            onWriteLocalConfig(false) { AppConfig.saveQuestionTypes(next) }
                        }
                    )
                }
            }
            Text(
                text = when {
                    rootMode && visionEnabled && hasVisionModels -> stringResource(R.string.home_root_pipeline_vlm_hint)
                    rootMode -> stringResource(R.string.home_root_pipeline_ocr_hint)
                    visionEnabled && hasVisionModels -> "遇到题图、公式图或节点不完整时自动静默降级至 VLM 视觉模型。"
                    else -> "遇到题图、公式图或节点不完整时自动静默降级至本地 OCR。"
                },
                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, letterSpacing = 0.sp)
            )
        }
    }
}
