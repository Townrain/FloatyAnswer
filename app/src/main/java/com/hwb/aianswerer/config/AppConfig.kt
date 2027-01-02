package com.hwb.aianswerer.config

import android.content.Context
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.models.AudioSourceType
import com.hwb.aianswerer.overlay.StealthSelfTestCache
import com.hwb.aianswerer.providers.ResolvedModelRoute
import java.util.concurrent.atomic.AtomicLong

object AppConfig {
    // 配置写入统一入口：成功写入后推进 ConfigRevision，供常驻页面观察并刷新本地快照。
    private inline fun write(block: () -> Unit) {
        block()
        ConfigRevision.bump()
    }

    // ── Storage init ──
    fun init(context: Context) = ConfigStorage.init(context)
    fun initSecurePrefs(context: Context) = ConfigStorage.initSecurePrefs(context)

    // ── Constants (re-export for backward compat) ──
    const val LANGUAGE_ZH = ConfigStorage.LANGUAGE_ZH
    const val LANGUAGE_EN = ConfigStorage.LANGUAGE_EN
    const val LANGUAGE_JA = ConfigStorage.LANGUAGE_JA
    const val LANGUAGE_FR = ConfigStorage.LANGUAGE_FR
    const val LANGUAGE_DE = ConfigStorage.LANGUAGE_DE
    const val LANGUAGE_ES = ConfigStorage.LANGUAGE_ES
    const val LANGUAGE_PT = ConfigStorage.LANGUAGE_PT
    const val LANGUAGE_KO = ConfigStorage.LANGUAGE_KO
    const val LANGUAGE_RU = ConfigStorage.LANGUAGE_RU
    const val LANGUAGE_AR = ConfigStorage.LANGUAGE_AR
    const val LANGUAGE_OTHER = ConfigStorage.LANGUAGE_OTHER
    const val LANGUAGE_SYSTEM = ConfigStorage.LANGUAGE_SYSTEM
    const val CROP_MODE_FULL = ConfigStorage.CROP_MODE_FULL
    const val CROP_MODE_EACH = ConfigStorage.CROP_MODE_EACH
    const val CROP_MODE_ONCE = ConfigStorage.CROP_MODE_ONCE
    const val CAPTURE_MODE_SCREENSHOT = ConfigStorage.CAPTURE_MODE_SCREENSHOT
    const val CAPTURE_MODE_ACCESSIBILITY = ConfigStorage.CAPTURE_MODE_ACCESSIBILITY
    const val QUICK_BUTTON_LAYOUT_ARC = ConfigStorage.QUICK_BUTTON_LAYOUT_ARC
    const val QUICK_BUTTON_LAYOUT_HORIZONTAL = ConfigStorage.QUICK_BUTTON_LAYOUT_HORIZONTAL
    const val DEFAULT_THEME_PRESET = ConfigStorage.DEFAULT_THEME_PRESET
    const val REASONING_OFF = ConfigStorage.REASONING_OFF
    const val REASONING_LOW = ConfigStorage.REASONING_LOW
    const val REASONING_MEDIUM = ConfigStorage.REASONING_MEDIUM
    const val REASONING_HIGH = ConfigStorage.REASONING_HIGH
    const val REASONING_MAX = ConfigStorage.REASONING_MAX
    val REASONING_LEVELS: List<String> = ConfigStorage.REASONING_LEVELS
    const val QUICK_MODE_VLM = ConfigStorage.QUICK_MODE_VLM
    const val QUICK_MODE_SEARCH = ConfigStorage.QUICK_MODE_SEARCH
    const val QUICK_MODE_THINKING = ConfigStorage.QUICK_MODE_THINKING
    const val QUICK_MODE_RECORD = ConfigStorage.QUICK_MODE_RECORD
    const val QUICK_MODE_MULTI_IMAGE = ConfigStorage.QUICK_MODE_MULTI_IMAGE
    const val QUICK_MODE_FORCE_SHOT = ConfigStorage.QUICK_MODE_FORCE_SHOT
    const val QUICK_MODE_LISTEN = ConfigStorage.QUICK_MODE_LISTEN
    const val QUICK_MODE_AUDIO_ASK = ConfigStorage.QUICK_MODE_AUDIO_ASK
    val DEFAULT_QUICK_MODES: Set<String> = ConfigStorage.DEFAULT_QUICK_MODES.toSet()

    // ── API ──
    fun saveApiUrl(url: String) = write { ApiConfig.saveApiUrl(url) }
    fun getApiUrl(): String = ApiConfig.getApiUrl()
    fun saveApiKey(key: String) = write { ApiConfig.saveApiKey(key) }
    fun getApiKey(): String = ApiConfig.getApiKey()
    fun saveModelName(model: String) = write { ApiConfig.saveModelName(model) }
    fun getModelName(): String = ApiConfig.getModelName()
    fun saveLlmProviderId(providerId: String) = write { ApiConfig.saveLlmProviderId(providerId) }
    fun getLlmProviderId(): String = ApiConfig.getLlmProviderId()
    fun saveLlmSelection(modelId: String, providerId: String) = write { ApiConfig.saveSelection(modelId, providerId) }
    internal fun resolveLlmRoute(): ResolvedModelRoute? = ApiConfig.resolveRoute()
    internal fun matchesLlmSelection(modelId: String, providerId: String): Boolean {
        val selectedProvider = getLlmProviderId()
        return if (selectedProvider.isNotBlank()) {
            selectedProvider == providerId && ApiConfig.readSelectedModel() == modelId
        } else resolveLlmRoute()?.let { it.providerId == providerId && it.modelId == modelId } == true
    }
    fun isApiConfigValid(): Boolean = ApiConfig.isApiConfigValid()
    fun isApiConfigValid(url: String, key: String, model: String): Boolean = ApiConfig.isApiConfigValid(url, key, model)
    fun saveLlmTemperature(t: Double) = write { ApiConfig.saveLlmTemperature(t) }
    fun getLlmTemperature(): Double = ApiConfig.getLlmTemperature()
    fun saveReasoningEffort(enabled: Boolean) = write { ApiConfig.saveReasoningEffort(enabled) }
    fun getReasoningEffort(): String? = ApiConfig.getReasoningEffort()
    fun saveReasoningEffortLevel(level: String) = write { ApiConfig.saveReasoningEffortLevel(level) }
    fun getReasoningEffortLevel(): String = ApiConfig.getReasoningEffortLevel()
    const val MIN_CONCURRENCY = ApiConfig.MIN_CONCURRENCY
    const val MAX_CONCURRENCY = ApiConfig.MAX_CONCURRENCY
    fun isParallelModeEnabled(): Boolean = ApiConfig.isParallelModeEnabled()
    fun saveParallelMode(enabled: Boolean) = write { ApiConfig.saveParallelMode(enabled) }
    fun getMaxConcurrency(): Int = ApiConfig.getMaxConcurrency()
    fun saveMaxConcurrency(count: Int) = write { ApiConfig.saveMaxConcurrency(count) }
    fun saveCustomSystemPrompt(text: String) = write { ApiConfig.saveCustomSystemPrompt(text) }
    fun getCustomSystemPrompt(): String = ApiConfig.getCustomSystemPrompt()
    fun saveCustomVLMPrompt(text: String) = write { ApiConfig.saveCustomVLMPrompt(text) }
    fun getCustomVLMPrompt(): String = ApiConfig.getCustomVLMPrompt()

    // ── Vision ──
    fun isVisionEnabled(): Boolean = VisionConfig.isVisionEnabled()
    fun isVisionRequested(): Boolean = VisionConfig.isVisionRequested()
    fun isVisionConfigValid(): Boolean = VisionConfig.isVisionConfigValid()
    fun saveVisionEnabled(enabled: Boolean) = write { VisionConfig.saveVisionEnabled(enabled) }
    fun getVisionProviderId(): String = VisionConfig.getVisionProviderId()
    fun saveVisionProviderId(id: String) = write { VisionConfig.saveVisionProviderId(id) }
    fun getVisionBaseUrl(): String = VisionConfig.getVisionBaseUrl()
    fun saveVisionBaseUrl(url: String) = write { VisionConfig.saveVisionBaseUrl(url) }
    fun getVisionApiKey(): String = VisionConfig.getVisionApiKey()
    fun saveVisionApiKey(key: String) = write { VisionConfig.saveVisionApiKey(key) }
    fun getVisionModelName(): String = VisionConfig.getVisionModelName()
    fun saveVisionModelName(name: String) = write { VisionConfig.saveVisionModelName(name) }
    fun getVlmProviderId(): String = VisionConfig.getVlmProviderId()
    fun saveVlmProviderId(providerId: String) = write { VisionConfig.saveVlmProviderId(providerId) }
    fun saveVlmSelection(modelId: String, providerId: String) = write { VisionConfig.saveSelection(modelId, providerId) }
    internal fun resolveVlmRoute(): ResolvedModelRoute? = VisionConfig.resolveRoute()
    internal fun matchesVlmSelection(modelId: String, providerId: String): Boolean {
        val selectedProvider = getVlmProviderId()
        return if (selectedProvider.isNotBlank()) {
            selectedProvider == providerId && VisionConfig.readSelectedModel() == modelId
        } else resolveVlmRoute()?.let { it.providerId == providerId && it.modelId == modelId } == true
    }
    fun getVisionTemperature(): Double = VisionConfig.getVisionTemperature()
    fun saveVisionTemperature(t: Double) = write { VisionConfig.saveVisionTemperature(t) }
    fun getVisionMaxTokens(): Int = VisionConfig.getVisionMaxTokens()
    fun saveVisionMaxTokens(n: Int) = write { VisionConfig.saveVisionMaxTokens(n) }
    fun getVisionJsonMode(): Boolean = VisionConfig.getVisionJsonMode()
    fun saveVisionJsonMode(v: Boolean) = write { VisionConfig.saveVisionJsonMode(v) }
    fun resetVisionToProviderDefaults() = write { VisionConfig.resetVisionToProviderDefaults() }
    fun isVlmSameAsLlm(): Boolean = VisionConfig.isSameModelAsLlm()
    // ── Search ──
    fun saveWebSearchProvider(name: String) = write { SearchConfig.saveWebSearchProvider(name) }
    fun getWebSearchProvider(): String = SearchConfig.getWebSearchProvider()

    // ── Capture ──
    // 截图范围/通道改变时立即作废待处理的采集，即使刷新广播尚未到达或迅速切回了原值。
    private val captureRevision = AtomicLong()
    internal val captureSettingsVersion: Long get() = captureRevision.get()
    private inline fun writeCaptureSetting(block: () -> Unit) = write {
        block()
        captureRevision.incrementAndGet()
    }

    fun saveCropMode(mode: String) = writeCaptureSetting { CaptureConfig.saveCropMode(mode) }
    fun getCropMode(): String = CaptureConfig.getCropMode()
    fun saveCaptureMode(mode: String) = writeCaptureSetting { CaptureConfig.saveCaptureMode(mode) }
    fun getCaptureMode(): String = CaptureConfig.getCaptureMode()
    fun isAccessibilityCaptureMode(): Boolean = CaptureConfig.isAccessibilityCaptureMode()
    internal fun getCaptureChannel(): CaptureChannel = CaptureConfig.getCaptureChannel()
    internal fun saveCaptureChannel(channel: CaptureChannel) = writeCaptureSetting { CaptureConfig.saveCaptureChannel(channel) }
    fun saveShizukuMode(enabled: Boolean) = writeCaptureSetting { CaptureConfig.saveShizukuMode(enabled) }
    fun isShizukuModeEnabled(): Boolean = getCaptureChannel() == CaptureChannel.SHIZUKU
    fun saveRootCaptureMode(enabled: Boolean) = writeCaptureSetting { CaptureConfig.saveRootCaptureMode(enabled) }
    fun isRootCaptureModeEnabled(): Boolean = getCaptureChannel() == CaptureChannel.ROOT
    fun saveShizukuForceVision(enabled: Boolean) = write { CaptureConfig.saveShizukuForceVision(enabled) }
    fun isShizukuForceVisionEnabled(): Boolean = CaptureConfig.isShizukuForceVisionEnabled()
    fun saveQuestionTypes(types: Set<String>) = write { CaptureConfig.saveQuestionTypes(types) }
    fun getQuestionTypes(): Set<String> = CaptureConfig.getQuestionTypes()
    fun saveAutoCopy(enabled: Boolean) = write { CaptureConfig.saveAutoCopy(enabled) }
    fun getAutoCopy(): Boolean = CaptureConfig.getAutoCopy()
    fun saveShowAnswerCardQuestion(show: Boolean) = write { CaptureConfig.saveShowAnswerCardQuestion(show) }
    fun getShowAnswerCardQuestion(): Boolean = CaptureConfig.getShowAnswerCardQuestion()
    fun saveShowAnswerCardOptions(show: Boolean) = write { CaptureConfig.saveShowAnswerCardOptions(show) }
    fun getShowAnswerCardOptions(): Boolean = CaptureConfig.getShowAnswerCardOptions()
    fun saveStealthMode(enabled: Boolean) = write { UIConfig.saveStealthMode(enabled) }
    fun isStealthModeEnabled(): Boolean = UIConfig.isStealthModeEnabled()
    fun saveStealthSelfTestCache(cache: StealthSelfTestCache?) = write { UIConfig.saveStealthSelfTestCache(cache) }
    fun getStealthSelfTestCache(): StealthSelfTestCache? = UIConfig.getStealthSelfTestCache()
    fun saveAutoExpandAnswer(enabled: Boolean) = write { UIConfig.saveAutoExpandAnswer(enabled) }
    fun isAutoExpandAnswerEnabled(): Boolean = UIConfig.isAutoExpandAnswerEnabled()

    // ── UI ──
    fun saveLanguage(code: String) = write { UIConfig.saveLanguage(code) }
    fun getLanguage(): String = UIConfig.getLanguage()
    fun saveDarkMode(mode: Int) = write { UIConfig.saveDarkMode(mode) }
    fun getDarkMode(): Int = UIConfig.getDarkMode()
    fun saveFloatButtonSize(size: Int) = write { UIConfig.saveFloatButtonSize(size) }
    fun getFloatButtonSize(): Int = UIConfig.getFloatButtonSize()
    fun saveFloatButtonAlpha(alpha: Float) = write { UIConfig.saveFloatButtonAlpha(alpha) }
    fun getFloatButtonAlpha(): Float = UIConfig.getFloatButtonAlpha()
    fun saveFloatCardAlpha(alpha: Float) = write { UIConfig.saveFloatCardAlpha(alpha) }
    fun getFloatCardAlpha(): Float = UIConfig.getFloatCardAlpha()
    fun saveFloatIconScale(scale: Float) = write { UIConfig.saveFloatIconScale(scale) }
    fun getFloatIconScale(): Float = UIConfig.getFloatIconScale()
    fun saveQuickButtonLayout(mode: String) = write { UIConfig.saveQuickButtonLayout(mode) }
    fun getQuickButtonLayout(): String = UIConfig.getQuickButtonLayout()
    fun saveQuickModes(modes: Set<String>) = write { UIConfig.saveQuickModes(modes) }
    fun getQuickModes(): Set<String> = UIConfig.getQuickModes()
    fun saveLongPressDuration(ms: Int) = write { UIConfig.saveLongPressDuration(ms) }
    fun getLongPressDuration(): Int = UIConfig.getLongPressDuration()
    fun isPredictiveBackAnimationEnabled(): Boolean = UIConfig.isPredictiveBackAnimationEnabled()
    fun savePredictiveBackAnimation(enabled: Boolean) = write { UIConfig.savePredictiveBackAnimation(enabled) }
    fun saveOutputLanguage(lang: String) = write { UIConfig.saveOutputLanguage(lang) }
    fun getOutputLanguage(): String = UIConfig.getOutputLanguage()
    fun isFirstLaunch(): Boolean = UIConfig.isFirstLaunch()
    fun setFirstLaunchComplete() = UIConfig.setFirstLaunchComplete()

    // ── Audio / ASR ──
    fun isAudioAsrEnabled(): Boolean = AudioAsrConfig.isEnabled()
    fun saveAudioAsrEnabled(enabled: Boolean) = AudioAsrConfig.saveEnabled(enabled)
    fun getAudioSourceType(): AudioSourceType = AudioAsrConfig.getSourceType()
    fun saveAudioSourceType(source: AudioSourceType) = AudioAsrConfig.saveSourceType(source)
    fun getAsrEngineMode(): AsrEngineMode = AudioAsrConfig.getEngineMode()
    fun saveAsrEngineMode(mode: AsrEngineMode) = AudioAsrConfig.saveEngineMode(mode)
    fun getAsrEndpoint(): String = AudioAsrConfig.getEndpoint()
    fun saveAsrEndpoint(endpoint: String) = AudioAsrConfig.saveEndpoint(endpoint)
    fun getAsrModelId(): String = AudioAsrConfig.getModelId()
    fun saveAsrModelId(modelId: String) = AudioAsrConfig.saveModelId(modelId)
    fun getAsrLanguageHint(): String = AudioAsrConfig.getLanguageHint()
    fun saveAsrLanguageHint(languageHint: String) = AudioAsrConfig.saveLanguageHint(languageHint)
    fun isAudioAutoAnswerEnabled(): Boolean = AudioAsrConfig.isAutoAnswerEnabled()
    fun saveAudioAutoAnswerEnabled(enabled: Boolean) = AudioAsrConfig.saveAutoAnswerEnabled(enabled)
    fun isAudioQuestionModeEnabled(): Boolean = AudioAsrConfig.isQuestionModeEnabled()
    fun saveAudioQuestionModeEnabled(enabled: Boolean) = AudioAsrConfig.saveQuestionModeEnabled(enabled)
    fun getAsrApiKey(): String = AudioAsrConfig.getApiKey()
    fun saveAsrApiKey(apiKey: String) = AudioAsrConfig.saveApiKey(apiKey)
    fun isAsrKeySecureStorageAvailable(): Boolean = AudioAsrConfig.isSecureKeyStorageAvailable()
    fun saveAsrSettings(
        endpoint: String,
        apiKey: String,
        modelId: String,
        languageHint: String,
        source: AudioSourceType,
        engineMode: AsrEngineMode,
        autoAnswerEnabled: Boolean,
        questionModeEnabled: Boolean,
        enabled: Boolean
    ) = AudioAsrConfig.saveSettings(
        endpoint,
        apiKey,
        modelId,
        languageHint,
        source,
        engineMode,
        autoAnswerEnabled,
        questionModeEnabled,
        enabled
    )

    // ── Theme ──
    fun saveThemePresetId(id: String) = write { UIConfig.saveThemePresetId(id) }
    fun getThemePresetId(): String = UIConfig.getThemePresetId()

    // ── Debug ──
    fun isDebugLogEnabled(): Boolean = UIConfig.isDebugLogEnabled()
    fun saveDebugLogEnabled(enabled: Boolean) = write { UIConfig.saveDebugLogEnabled(enabled) }
}
