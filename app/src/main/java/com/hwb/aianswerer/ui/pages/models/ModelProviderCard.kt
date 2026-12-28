package com.hwb.aianswerer.ui.pages.models

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.ui.pages.TestState
import com.hwb.aianswerer.ui.theme.*

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ModelProviderCard(
    t: Th, ps: ProviderState, expanded: Boolean, testState: TestState?,
    bringIntoViewRequester: BringIntoViewRequester,
    onToggleExpand: () -> Unit, onEnableToggle: () -> Unit,
    onApiKeyChange: (String) -> Unit, onHostChange: (String) -> Unit,
    onTest: () -> Unit, onSave: () -> Unit,
    onOpenPicker: () -> Unit,
    onOpenManualAdd: () -> Unit,
    onUpdateModel: (oldId: String, updated: CustomModelConfig) -> Unit,
    onResetModelConfig: (modelId: String) -> Unit,
    onRemoveModel: (String) -> Unit,
    onDeleteProvider: (() -> Unit)? = null
) {
    val borderColor by animateColorAsState(
        if (expanded) t.p.copy(alpha = if (t.isLight) 0.5f else 0.35f) else t.ac.copy(alpha = if (t.isLight) 0.2f else 0.06f),
        tween(300), label = "mcb")
    val cardBgAlpha by animateFloatAsState(
        if (expanded) (if (t.isLight) 0.95f else 0.18f) else (if (t.isLight) 0.85f else 0.06f),
        tween(300), label = "mcba")
    val chevronRot by animateFloatAsState(if (expanded) 180f else 0f, spring(0.6f, 400f), label = "mcv")
    var expandedModelId by remember(ps.def.id) { mutableStateOf<String?>(null) }

    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        .bringIntoViewRequester(bringIntoViewRequester)
        .clip(RoundedCornerShape(20.dp)).background(t.gb.copy(alpha = cardBgAlpha))
        .border(1.dp, borderColor, RoundedCornerShape(20.dp))
        .padding(horizontal = 20.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth().clickable { onToggleExpand() }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        ps.def.name,
                        style = DW.BodyLarge.copy(color = t.ob, fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    ModelTypeBadge(ps.def.type, t)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    ps.customHost.ifBlank { ps.def.apiHost }.ifEmpty { "自定义" },
                    style = DW.BodySmall.copy(color = t.osv, fontSize = 11.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Text("\u25BE", style = DW.LabelMedium.copy(color = t.osv),
                modifier = Modifier.graphicsLayer { rotationZ = chevronRot }.padding(horizontal = 6.dp))
            Spacer(Modifier.width(4.dp))
            val switchScale = remember { Animatable(1f) }
            // 首次进入组合（切页/列表回收后重建）停在静止状态，只有用户切换开关时才播放弹跳
            var isInitialSwitchState by remember { mutableStateOf(true) }
            LaunchedEffect(ps.enabled) {
                if (isInitialSwitchState) {
                    isInitialSwitchState = false
                    return@LaunchedEffect
                }
                switchScale.snapTo(0.82f)
                switchScale.animateTo(1f, spring(dampingRatio = 0.15f, stiffness = 500f))
            }
            Box(Modifier.scale(switchScale.value).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onEnableToggle
            )) {
                Switch(checked = ps.enabled, onCheckedChange = null,
                    colors = SwitchDefaults.colors(checkedThumbColor = t.w, checkedTrackColor = t.p,
                        uncheckedThumbColor = t.w, uncheckedTrackColor = t.to,
                        checkedBorderColor = Color.Transparent, uncheckedBorderColor = Color.Transparent),
                    modifier = Modifier.height(28.dp))
            }
        }

        AnimatedVisibility(visible = expanded,
            enter = expandVertically(spring(0.7f, 300f)) + fadeIn(tween(250)),
            exit = shrinkVertically(spring(0.7f, 400f)) + fadeOut(tween(200))) {
            Column(Modifier.padding(top = 16.dp)) {
                HorizontalDivider(color = t.ac.copy(alpha = 0.1f), thickness = 0.5.dp)
                Spacer(Modifier.height(16.dp))

                // API Host
                ModelConfigField(t, "API Host", ps.def.apiHost.ifEmpty { "输入 API 地址" }, ps.customHost, onHostChange)
                Spacer(Modifier.height(12.dp))

                // API Key
                ModelConfigField(t, "API Key", "输入 API Key", ps.apiKey, onApiKeyChange, isPassword = true)
                Spacer(Modifier.height(12.dp))

                // Test connection
                ModelTestButton(t, testState, onTest)
                Spacer(Modifier.height(12.dp))

                // Selected models — 可展开自定义模型行
                if (ps.selectedModels.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("已选模型 (${ps.selectedModels.size})", style = DW.LabelSmall.copy(color = t.osv))
                        Spacer(Modifier.weight(1f))
                        Text("点击任意行展开自定义参数", style = DW.LabelSmall.copy(color = t.osv.copy(alpha = 0.7f), fontSize = 10.sp))
                    }
                    val selectedSet = ps.selectedModels.toSet()
                    ps.selectedModels.forEach { model ->
                        key(model) {
                            EditableModelRow(
                                t = t,
                                modelId = model,
                                existingModelIds = selectedSet,
                                config = ps.modelConfigs[model],
                                expanded = expandedModelId == model,
                                onToggleExpand = { expandedModelId = if (expandedModelId == model) null else model },
                                onUpdateModel = { oldId, updated ->
                                    if (expandedModelId == oldId && updated.id != oldId) expandedModelId = updated.id
                                    onUpdateModel(oldId, updated)
                                },
                                onResetConfig = onResetModelConfig,
                                onRemove = {
                                    if (expandedModelId == model) expandedModelId = null
                                    onRemoveModel(model)
                                }
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // Dual add actions: 手动填写自定义模型 + 从目录/接口选取
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .border(1.dp, t.p.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                        .background(t.p.copy(alpha = if (t.isLight) 0.05f else 0.08f))
                        .clickable { onOpenPicker() }
                        .padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text("从列表选取 / 拉取", style = DW.LabelMedium.copy(color = t.p))
                    }
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .border(1.dp, t.ac.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .background(t.gb.copy(alpha = if (t.isLight) 0.55f else 0.1f))
                        .clickable { onOpenManualAdd() }
                        .padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text("+ 手动填写模型", style = DW.LabelMedium.copy(color = t.ob))
                    }
                }
                Spacer(Modifier.height(12.dp))

                // Links
                if (ps.def.officialUrl != null || ps.def.apiKeyUrl != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ps.def.officialUrl?.let { url -> ModelLinkButton(t, "官方网站", url) }
                        ps.def.apiKeyUrl?.let { url -> ModelLinkButton(t, "获取 Key", url) }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // Save (+ Delete for user-added custom providers)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        ModelSaveButton(t, onSave)
                    }
                    if (ps.isUserCustomProvider && onDeleteProvider != null) {
                        Box(
                            Modifier.clip(RoundedCornerShape(16.dp))
                                .background(t.err.copy(alpha = 0.12f))
                                .border(1.dp, t.err.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                .clickable { onDeleteProvider() }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("删除", style = DW.LabelMedium.copy(color = t.err))
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// Previews — 使用 ModelPreviewData 的内存假数据，不依赖 ProviderStorage / MMKV
// =============================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderCardPreview(
    dark: Boolean,
    expanded: Boolean,
    testState: TestState?,
    ps: ProviderState = previewProviderStates().first()
) {
    Themed(if (dark) DH else LH) { t ->
        Box(
            Modifier.fillMaxWidth().background(t.bg1)
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            ModelProviderCard(
                t = t,
                ps = ps,
                expanded = expanded,
                testState = testState,
                bringIntoViewRequester = remember { BringIntoViewRequester() },
                onToggleExpand = {},
                onEnableToggle = {},
                onApiKeyChange = {},
                onHostChange = {},
                onTest = {},
                onSave = {},
                onOpenPicker = {},
                onOpenManualAdd = {},
                onUpdateModel = { _, _ -> },
                onResetModelConfig = {},
                onRemoveModel = {}
            )
        }
    }
}

@Preview(name = "厂商卡片 — 折叠（浅色）", widthDp = 360, showBackground = true)
@Composable
private fun ProviderCardCollapsedPreview() = ProviderCardPreview(dark = false, expanded = false, testState = null)

@Preview(name = "厂商卡片 — 展开（浅色）", widthDp = 360, heightDp = 1040, showBackground = true)
@Composable
private fun ProviderCardExpandedPreview() = ProviderCardPreview(dark = false, expanded = true, testState = TestState.Success(328L))

@Preview(name = "厂商卡片 — 展开（深色 · 测试失败）", widthDp = 360, heightDp = 1040, showBackground = true)
@Composable
private fun ProviderCardExpandedDarkPreview() = ProviderCardPreview(
    dark = true,
    expanded = true,
    testState = TestState.Error("HTTP 401: Invalid API key")
)

// 长厂商名：验证不再挤压徽标；最多两行，超过后省略号。
@Preview(name = "厂商卡片 — 长厂商名两行（浅色）", widthDp = 360, showBackground = true)
@Composable
private fun ProviderCardLongNamePreview() = ProviderCardPreview(
    dark = false,
    expanded = false,
    testState = null,
    ps = previewLongNameProviderState("MiMo Token Plan (新加坡)")
)

@Preview(name = "厂商卡片 — 超长厂商名两行省略（浅色）", widthDp = 360, showBackground = true)
@Composable
private fun ProviderCardUltraLongNamePreview() = ProviderCardPreview(
    dark = false,
    expanded = false,
    testState = null,
    ps = previewLongNameProviderState("超长自定义模型厂商名称（用于验证两行后省略与徽标保持完整）")
)
