package com.hwb.aianswerer.config

import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ResolvedModelRoute
/**
 * Vision / VLM 视觉模型配置
 */
internal object VisionConfig {

    // ========== 视觉模型统一配置 ==========

    fun isVisionEnabled(): Boolean = isVisionRequested() && resolveRoute() != null

    fun isVisionRequested(): Boolean = runCatching {
        ConfigStorage.requireMmkv().decodeBool(
            ConfigStorage.KEY_VISION_ENABLED,
            !readSelectedModel().isNullOrBlank()
        )
    }.getOrDefault(false)

    fun isVisionConfigValid(): Boolean = resolveRoute() != null

    @Synchronized
    fun resolveRoute(): ResolvedModelRoute? = runCatching {
        val modelId = readSelectedModel()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val preferredId = getVlmProviderId()
        ProviderConfigResolver.resolveVlmRoute(
            providers = runCatching { ProviderStorage.getEnabledProvidersFromUserConfigs() }.getOrDefault(emptyList()),
            modelId = modelId,
            preferredProviderId = preferredId,
            legacyUrl = if (preferredId.isBlank()) readStoredVisionBaseUrl() else "",
            legacyKey = if (preferredId.isBlank()) readStoredVisionApiKey() else ""
        )
    }.getOrNull()

    /**
     * 保存视觉过滤启用状态
     */
    fun saveVisionEnabled(enabled: Boolean) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_ENABLED, enabled)
    }

    /**
     * 获取视觉模型 Provider ID
     */
    fun getVisionProviderId(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, "openai_compat") ?: "openai_compat"
    }

    /**
     * 保存视觉模型 Provider ID
     */
    fun saveVisionProviderId(id: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_PROVIDER_ID, id)
    }

    /**
     * 获取视觉模型 API 地址
     */
    fun getVisionBaseUrl(): String = resolveRoute()?.apiUrl.orEmpty()

    /**
     * 保存视觉模型 API 地址
     */
    fun saveVisionBaseUrl(url: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_BASE_URL, url)
    }

    /**
     * 获取视觉模型 API Key（加密存储）
     */
    fun getVisionApiKey(): String = resolveRoute()?.apiKey.orEmpty()

    /**
     * 保存视觉模型 API Key（加密存储）
     */
    fun saveVisionApiKey(key: String) {
        val prefs = ConfigStorage.getSecurePrefs()
        if (prefs != null) {
            prefs.edit().putString(ConfigStorage.KEY_VISION_API_KEY, key).apply()
        } else {
            ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_API_KEY, key)
        }
    }

    /**
     * 获取视觉模型名称
     */
    fun getVisionModelName(): String = resolveRoute()?.modelId.orEmpty()

    /**
     * 保存视觉模型名称
     */
    fun saveVisionModelName(name: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_MODEL_NAME, name)
    }

    /**
     * 保存当前视觉模型所属厂商 ID（与旧 KEY_VISION_PROVIDER_ID 独立，避免与 "openai_compat" 冲突）
     */
    fun saveVlmProviderId(providerId: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VLM_PROVIDER_ID, providerId.trim())
    }

    @Synchronized
    fun saveSelection(modelId: String, providerId: String) {
        saveVisionModelName(modelId.trim())
        saveVlmProviderId(providerId)
    }

    /**
     * 获取当前视觉模型所属厂商 ID（空字符串表示未指定，回退按视觉模型名匹配）
     */
    fun getVlmProviderId(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VLM_PROVIDER_ID, "") ?: ""
    }

    /**
     * 获取视觉模型 Temperature
     */
    fun getVisionTemperature(): Double {
        return ConfigStorage.requireMmkv().decodeFloat(ConfigStorage.KEY_VISION_TEMPERATURE, 0.0f).toDouble()
    }

    /**
     * 保存视觉模型 Temperature
     */
    fun saveVisionTemperature(t: Double) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_TEMPERATURE, t.toFloat())
    }

    /**
     * 获取视觉模型 Max Tokens
     */
    fun getVisionMaxTokens(): Int {
        return ConfigStorage.requireMmkv().decodeInt(ConfigStorage.KEY_VISION_MAX_TOKENS, 4096)
    }

    /**
     * 保存视觉模型 Max Tokens
     */
    fun saveVisionMaxTokens(n: Int) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_MAX_TOKENS, n)
    }

    /**
     * 获取视觉模型 JSON 模式
     */
    fun getVisionJsonMode(): Boolean {
        return ConfigStorage.requireMmkv().decodeBool(ConfigStorage.KEY_VISION_JSON_MODE, true)
    }

    /**
     * 保存视觉模型 JSON 模式
     */
    fun saveVisionJsonMode(v: Boolean) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_JSON_MODE, v)
    }

    /**
     * 一键重置视觉模型配置到当前 Provider 默认值
     */
    @Synchronized
    fun resetVisionToProviderDefaults() {
        val providerId = getVisionProviderId()
        saveVisionBaseUrl(ProviderConfigResolver.defaultVisionBaseUrl(providerId))
        saveSelection(ProviderConfigResolver.defaultVisionModel(providerId), "")
    }

    /**
     * 同一端点、凭据与模型 ID 可使用单次多模态直答。
     */
    fun isSameModelAsLlm(): Boolean {
        val vision = resolveRoute() ?: return false
        return ApiConfig.resolveRoute()?.hasSameTarget(vision) == true
    }

    fun readSelectedModel(): String? =
        ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, null)

    private fun readStoredVisionBaseUrl(): String =
        ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VISION_BASE_URL, null).orEmpty()

    private fun readStoredVisionApiKey(): String {
        val prefs = ConfigStorage.getSecurePrefs()
        val stored = prefs?.getString(ConfigStorage.KEY_VISION_API_KEY, null)
            ?: ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VISION_API_KEY, null)
        return stored?.takeIf { it.isNotEmpty() } ?: ""
    }
}
