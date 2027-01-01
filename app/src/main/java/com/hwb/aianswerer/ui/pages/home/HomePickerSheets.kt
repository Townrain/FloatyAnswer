package com.hwb.aianswerer.ui.pages.home

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.R
import com.hwb.aianswerer.capture.root.RootCaptureAccess
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.pages.SheetChoiceRow
import com.hwb.aianswerer.ui.theme.Th

@Composable
internal fun HomePickerSheets(
    activeSheet: HomeSheet?,
    t: Th,
    shizukuMode: Boolean,
    rootMode: Boolean = false,
    visionEnabled: Boolean,
    allModelChoices: List<ModelChoiceItem>,
    visionModelChoices: List<ModelChoiceItem>,
    effectiveLlmChoice: ModelChoiceItem?,
    effectiveVlmChoice: ModelChoiceItem?,
    enabledSearchProviders: List<LocalWebSearchConfig>,
    activeSearchProvider: LocalWebSearchConfig?,
    onSelectLlm: (ModelChoiceItem) -> Unit,
    onDisableVlm: () -> Unit,
    onSelectVlm: (ModelChoiceItem) -> Unit,
    onDisableSearch: () -> Unit,
    onSelectSearch: (LocalWebSearchConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current

    when (activeSheet) {
        HomeSheet.LLM -> {
            V19SheetDialog(
                title = "选择主推理模型 (LLM)",
                t = t,
                onDismiss = onDismiss
            ) {
                allModelChoices.forEach { choice ->
                    val selected = choice.modelId == effectiveLlmChoice?.modelId &&
                        choice.providerId == effectiveLlmChoice.providerId
                    SheetChoiceRow(
                        title = choice.modelId,
                        subtitle = buildString {
                            append(choice.providerName)
                            if (!choice.supportsTools) append(" · 不支持 Tools")
                            if (choice.isVision) append(" · 支持视觉")
                        },
                        selected = selected,
                        monoTitle = true,
                        t = t,
                        onClick = {
                            onSelectLlm(choice)
                            requestDismiss()
                        }
                    )
                }
            }
        }
        HomeSheet.VLM -> {
            V19SheetDialog(
                title = "选择视觉模型 (VLM)",
                t = t,
                onDismiss = onDismiss
            ) {
                SheetChoiceRow(
                    title = "关闭视觉模型",
                    subtitle = "仅使用本地 OCR 识别文字",
                    selected = !visionEnabled,
                    monoTitle = false,
                    t = t,
                    onClick = {
                        onDisableVlm()
                        requestDismiss()
                    }
                )
                visionModelChoices.forEach { choice ->
                    val selected = visionEnabled &&
                        choice.modelId == effectiveVlmChoice?.modelId &&
                        choice.providerId == effectiveVlmChoice.providerId
                    SheetChoiceRow(
                        title = choice.modelId,
                        subtitle = choice.providerName,
                        selected = selected,
                        monoTitle = true,
                        t = t,
                        onClick = {
                            if (!isPreview && FloatingWindowService.isRunning) {
                                if (rootMode && !RootCaptureAccess.isAuthorized) {
                                    Toast.makeText(context, R.string.root_vlm_requires_reauth, Toast.LENGTH_SHORT).show()
                                    return@SheetChoiceRow
                                }
                                val privilegedReady = shizukuMode || (rootMode && RootCaptureAccess.isAuthorized)
                                if (!privilegedReady && !FloatingWindowService.isScreenCaptureAuthorized) {
                                    Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再开启 VLM", Toast.LENGTH_SHORT).show()
                                    return@SheetChoiceRow
                                }
                            }
                            onSelectVlm(choice)
                            requestDismiss()
                        }
                    )
                }
            }
        }
        HomeSheet.SEARCH -> {
            V19SheetDialog(
                title = "选择默认联网搜索源",
                t = t,
                onDismiss = onDismiss
            ) {
                SheetChoiceRow(
                    title = "关闭联网搜索",
                    subtitle = "答题时不调用外部搜索引擎",
                    selected = activeSearchProvider == null,
                    monoTitle = false,
                    t = t,
                    onClick = {
                        onDisableSearch()
                        requestDismiss()
                    }
                )
                enabledSearchProviders.forEach { sp ->
                    val selected = activeSearchProvider?.id == sp.id
                    SheetChoiceRow(
                        title = sp.name,
                        subtitle = sp.apiHost.ifBlank { sp.url }.ifBlank { "内置搜索源" },
                        selected = selected,
                        monoTitle = false,
                        t = t,
                        onClick = {
                            onSelectSearch(sp)
                            requestDismiss()
                        }
                    )
                }
            }
        }
        null -> Unit
    }
}
