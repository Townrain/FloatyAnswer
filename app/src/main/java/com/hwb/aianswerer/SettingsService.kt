package com.hwb.aianswerer

import androidx.compose.runtime.mutableStateOf
import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.utils.AppLog

/**
 * Centralised settings reader for the floating window service.
 *
 * Holds one [androidx.compose.runtime.State] per setting so that Compose
 * recomposition picks up changes, and exposes a single [refresh] entry-point.
 */
class SettingsService {
    val visionEnabled = mutableStateOf(AppConfig.isVisionEnabled())
    val searchEnabled = mutableStateOf(isWebSearchEnabled())
    val reasoningEnabled = mutableStateOf(AppConfig.getReasoningEffort() != null)
    val imageEnabled = mutableStateOf(false)  // TODO: 接入图片功能时改为从 AppConfig 读取
    val audioAsrEnabled = mutableStateOf(AppConfig.isAudioAsrEnabled())
    val quickModes = mutableStateOf(AppConfig.getQuickModes())

    // Floating-window appearance
    val floatButtonAlpha = mutableStateOf(AppConfig.getFloatButtonAlpha())
    val stealthMode = mutableStateOf(AppConfig.isStealthModeEnabled())
    val autoExpandAnswer = mutableStateOf(AppConfig.isAutoExpandAnswerEnabled())
    val shizukuMode = mutableStateOf(AppConfig.isShizukuModeEnabled())
    val shizukuForceVision = mutableStateOf(AppConfig.isShizukuForceVisionEnabled())
    val floatButtonSizeDp = mutableStateOf(AppConfig.getFloatButtonSize())
    val floatCardAlpha = mutableStateOf(AppConfig.getFloatCardAlpha())
    val longPressDuration = mutableStateOf(AppConfig.getLongPressDuration())

    /** Re-read every setting from persistent storage and push to state holders. */
    fun refresh() {
        visionEnabled.value = AppConfig.isVisionEnabled()
        searchEnabled.value = isWebSearchEnabled()
        reasoningEnabled.value = AppConfig.getReasoningEffort() != null
        stealthMode.value = AppConfig.isStealthModeEnabled()
        autoExpandAnswer.value = AppConfig.isAutoExpandAnswerEnabled()
        shizukuMode.value = AppConfig.isShizukuModeEnabled()
        shizukuForceVision.value = AppConfig.isShizukuForceVisionEnabled()
        floatButtonAlpha.value = AppConfig.getFloatButtonAlpha()
        floatButtonSizeDp.value = AppConfig.getFloatButtonSize()
        floatCardAlpha.value = AppConfig.getFloatCardAlpha()
        longPressDuration.value = AppConfig.getLongPressDuration()
        audioAsrEnabled.value = AppConfig.isAudioAsrEnabled()
        quickModes.value = AppConfig.getQuickModes()
        AppLog.d("SettingsService", "settings refreshed from app")
    }

    private fun isWebSearchEnabled(): Boolean =
        WebSearchSelection.isEnabled(WebSearchStorage.isSearchEnabled(), AppConfig.getWebSearchProvider()) &&
            WebSearchStorage.getEnabledProviders().isNotEmpty()
}
