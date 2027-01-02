package com.hwb.aianswerer.ui.pages.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19AccordionDrawer
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19FlushCard
import com.hwb.aianswerer.ui.components.V19HelpHint
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SelectionTile
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.navigation.excludeTabSwipe
import com.hwb.aianswerer.ui.pages.formatReasoningLevelLabel
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import java.util.Locale

/**
 * Step 02 · 模型与模式（LLM/VLM 槽位、5 档深度思考、全局温度与快捷面板自定义）。
 * 拖动温度滑块、切思考档位或改快捷栏项时仅重组本卡片，不波及整页或触发厂商列表重载。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeModelStepCard(
    t: Th,
    effectiveLlmId: String,
    effectiveLlmProvider: String,
    effectiveVlmId: String?,
    effectiveVlmProvider: String?,
    visionRequested: Boolean,
    sameModelDirect: Boolean,
    modelConfigured: Boolean,
    llmSupportsTools: Boolean,
    hasAnyModels: Boolean,
    hasVisionModels: Boolean,
    externalSyncVersion: Int,
    onOpenModelsTab: () -> Unit,
    onOpenLlmSheet: () -> Unit,
    onOpenVlmSheet: () -> Unit,
    onWriteLocalConfig: (notifyOverlay: Boolean, block: () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current

    var reasoningLevel by remember { mutableStateOf(if (isPreview) AppConfig.REASONING_MEDIUM else AppConfig.getReasoningEffortLevel()) }
    var llmTemperature by remember { mutableDoubleStateOf(if (isPreview) 0.3 else AppConfig.getLlmTemperature()) }
    var quickModes by remember { mutableStateOf(if (isPreview) AppConfig.DEFAULT_QUICK_MODES else AppConfig.getQuickModes()) }
    var drawerOpen by remember { mutableStateOf(false) }

    LaunchedEffect(externalSyncVersion) {
        if (isPreview || externalSyncVersion == 0) return@LaunchedEffect
        reasoningLevel = AppConfig.getReasoningEffortLevel()
        llmTemperature = AppConfig.getLlmTemperature()
        quickModes = AppConfig.getQuickModes()
    }

    V19FlushCard(t = t, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StepCardHeader(
                stepNumber = "02",
                title = "模型与模式",
                t = t,
                badges = {
                    if (sameModelDirect) V19MicroBadge("同模型直答", t, tone = BadgeTone.OK)
                    if (modelConfigured && !llmSupportsTools) V19MicroBadge("无 Tools", t, tone = BadgeTone.WARN)
                },
                trailingLink = "管理厂商 ›",
                onTrailingClick = onOpenModelsTab
            )

            V19EqualHeightRow {
                V19SelectionTile(
                    topLabel = "主推理 LLM",
                    value = effectiveLlmId,
                    subtitle = effectiveLlmProvider,
                    t = t,
                    onClick = {
                        if (!hasAnyModels) onOpenModelsTab() else onOpenLlmSheet()
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                V19SelectionTile(
                    topLabel = "视觉 VLM",
                    value = effectiveVlmId ?: stringResource(
                        if (visionRequested) R.string.models_vision_unavailable else R.string.models_vision_disabled
                    ),
                    subtitle = effectiveVlmProvider ?: stringResource(R.string.models_vision_local_ocr),
                    t = t,
                    onClick = {
                        if (!visionRequested && !hasVisionModels) onOpenModelsTab() else onOpenVlmSheet()
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        }

        val formattedTemp = String.format(Locale.US, "%.1f", llmTemperature)
        V19AccordionDrawer(
            summary = "思考 ${formatReasoningLevelLabel(reasoningLevel)} · 温度 $formattedTemp · 快捷栏 (${quickModes.size}/${AppConfig.DEFAULT_QUICK_MODES.size})",
            expanded = drawerOpen,
            t = t,
            onToggle = { drawerOpen = !drawerOpen }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("全局深度思考强度 (Reasoning Effort · 5 档)", style = DW.LabelSmall.copy(color = t.osv))
                V19HelpHint(
                    title = "全局深度思考强度",
                    message = "控制支持该参数的模型在回答前投入的推理程度。档位越高，复杂题目可能分析得更充分，也可能增加响应时间和用量。具体效果取决于模型厂商是否支持 Reasoning Effort。",
                    t = t
                )
            }
            V19SegmentedBar(
                options = listOf(
                    SegmentOption(AppConfig.REASONING_OFF, "关闭"),
                    SegmentOption(AppConfig.REASONING_LOW, "Low"),
                    SegmentOption(AppConfig.REASONING_MEDIUM, "Med"),
                    SegmentOption(AppConfig.REASONING_HIGH, "High"),
                    SegmentOption(AppConfig.REASONING_MAX, "Max")
                ),
                selected = reasoningLevel,
                compact = true,
                t = t,
                onSelect = { level ->
                    reasoningLevel = level
                    onWriteLocalConfig(true) { AppConfig.saveReasoningEffortLevel(level) }
                }
            )

            Column(Modifier.excludeTabSwipe()) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("全局温度 (Temperature)", style = DW.LabelSmall.copy(color = t.osv))
                        V19HelpHint(
                            title = "全局温度",
                            message = "调节生成结果的随机性。较低数值通常更稳定、直接，较高数值会增加表达和候选内容的变化。答题场景一般可从较低值开始尝试。部分模型或厂商可能固定或忽略此参数。",
                            t = t
                        )
                    }
                    V19MicroBadge(formattedTemp, t, tone = BadgeTone.ACCENT, mono = true)
                }
                Slider(
                    value = llmTemperature.toFloat(),
                    onValueChange = { raw ->
                        val snapped = kotlin.math.round(raw * 10.0) / 10.0
                        llmTemperature = snapped.coerceIn(0.0, 2.0)
                        onWriteLocalConfig(false) { AppConfig.saveLlmTemperature(llmTemperature) }
                    },
                    valueRange = 0f..2f,
                    steps = 19,
                    colors = SliderDefaults.colors(
                        thumbColor = t.p,
                        activeTrackColor = t.p,
                        inactiveTrackColor = t.to
                    )
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("长按悬浮球快捷面板自定义 (Window B)", style = DW.LabelSmall.copy(color = t.osv))
                V19HelpHint(
                    title = "快捷面板自定义",
                    message = "勾选的项目会显示在答题悬浮球的快捷面板中。运行答题模式时长按悬浮球即可打开面板，快速切换视觉识别、联网搜索、深度思考等功能。至少保留一项。",
                    t = t
                )
            }
            val quickItems = remember {
                listOf(
                    AppConfig.QUICK_MODE_VLM to "VLM 视觉",
                    AppConfig.QUICK_MODE_SEARCH to "联网搜索",
                    AppConfig.QUICK_MODE_THINKING to "深度思考",
                    AppConfig.QUICK_MODE_RECORD to "录制模式",
                    AppConfig.QUICK_MODE_MULTI_IMAGE to "多图采集",
                    AppConfig.QUICK_MODE_FORCE_SHOT to "直截 (Shizuku)",
                    AppConfig.QUICK_MODE_LISTEN to "语音监听",
                    AppConfig.QUICK_MODE_AUDIO_ASK to "语音提问"
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                quickItems.forEach { (id, label) ->
                    val isOn = id in quickModes
                    V19ToggleChip(
                        label = label,
                        selected = isOn,
                        t = t,
                        onClick = {
                            val visibleSelectedCount = quickItems.count { (itemId, _) -> itemId in quickModes }
                            if (isOn && visibleSelectedCount <= 1) {
                                Toast.makeText(context, "快捷面板至少保留 1 项功能", Toast.LENGTH_SHORT).show()
                                return@V19ToggleChip
                            }
                            val next = if (isOn) quickModes - id else quickModes + id
                            quickModes = next
                            onWriteLocalConfig(true) { AppConfig.saveQuickModes(next) }
                        }
                    )
                }
            }
        }
    }
}
