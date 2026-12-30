package com.hwb.aianswerer.ui.pages.models

import androidx.compose.runtime.Composable
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.pages.SheetChoiceRow
import com.hwb.aianswerer.ui.theme.Th

internal enum class ModelsRouteSheet { LLM, VLM }

internal data class RoutableModel(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val isVision: Boolean
)

@Composable
internal fun ModelsRouteSwitcherSheets(
    routeSheet: ModelsRouteSheet?,
    t: Th,
    allRoutableModels: List<RoutableModel>,
    visionRoutableModels: List<RoutableModel>,
    activeLlm: RoutableModel?,
    activeVlm: RoutableModel?,
    visionEnabled: Boolean,
    onSelectLlm: (RoutableModel) -> Unit,
    onDisableVlm: () -> Unit,
    onSelectVlm: (RoutableModel) -> Unit,
    onDismiss: () -> Unit
) {
    when (routeSheet) {
        ModelsRouteSheet.LLM -> {
            V19SheetDialog(title = "选择主推理模型 (LLM)", t = t, onDismiss = onDismiss) {
                allRoutableModels.forEach { rm ->
                    val selected = rm.modelId == activeLlm?.modelId && rm.providerId == activeLlm.providerId
                    SheetChoiceRow(
                        title = rm.modelId,
                        subtitle = rm.providerName,
                        selected = selected,
                        monoTitle = true,
                        t = t,
                        onClick = {
                            onSelectLlm(rm)
                            requestDismiss()
                        }
                    )
                }
            }
        }
        ModelsRouteSheet.VLM -> {
            V19SheetDialog(title = "选择视觉模型 (VLM)", t = t, onDismiss = onDismiss) {
                SheetChoiceRow(
                    title = "关闭视觉模型",
                    subtitle = "仅使用本地 OCR",
                    selected = !visionEnabled,
                    monoTitle = false,
                    t = t,
                    onClick = {
                        onDisableVlm()
                        requestDismiss()
                    }
                )
                visionRoutableModels.forEach { rm ->
                    val selected = visionEnabled && rm.modelId == activeVlm?.modelId && rm.providerId == activeVlm.providerId
                    SheetChoiceRow(
                        title = rm.modelId,
                        subtitle = rm.providerName,
                        selected = selected,
                        monoTitle = true,
                        t = t,
                        onClick = {
                            onSelectVlm(rm)
                            requestDismiss()
                        }
                    )
                }
            }
        }
        null -> Unit
    }
}
