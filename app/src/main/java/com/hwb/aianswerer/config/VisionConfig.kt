package com.hwb.aianswerer.config

import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ProviderConfigResolver
/**
 * Vision / VLM 视觉模型配置
 */
internal object VisionConfig {

    // ========== 视觉模型统一配置 ==========

    /**
     * 是否启用视觉过滤
     */
    fun isVisionEnabled(): Boolean {
        // 必须先有明确选中且可用的视觉模型。旧实现仅凭文本厂商回退出的 URL/Key
        // 就默认开启，导致只配置文本模型时也可能向该厂商发送截图。
        if (!isVisionConfigValid()) return false
        return ConfigStorage.requireMmkv().decodeBool(ConfigStorage.KEY_VISION_ENABLED, true)
    }

    /**
     * 检查视觉模型配置是否完整可用：
     * 1. 用户显式保存过视觉模型，且该模型具备图片输入能力；
     * 2. 模型归属于一个已启用且已配置 Key 的厂商，或旧配置里完整保存了独立的 URL + Key；
     * 3. 最终解析出的 URL / Key / 模型名非空，且不会把文本厂商的地址/密钥拼接给视觉模型。
     */
    fun isVisionConfigValid(): Boolean = try {
        val storedModel = readStoredVisionModelName().orEmpty()
        val provider = ProviderConfigResolver.resolveVisionProvider()
        val providerBaseUrl = if (provider != null) ProviderConfigResolver.resolveVisionBaseUrl() else ""
        isVisionSelectionUsable(
            storedModel = storedModel,
            storedBaseUrl = readStoredVisionBaseUrl(),
            storedApiKey = readStoredVisionApiKey(),
            provider = provider,
            providerBaseUrl = providerBaseUrl,
            isVisionCapable = ModelCapabilityChecker.isVisionModel(storedModel)
        )
    } catch (_: Exception) {
        false
    }

    /** 纯函数校验，便于单元测试覆盖“只配置文本模型”等边界。 */
    internal fun isVisionSelectionUsable(
        storedModel: String,
        storedBaseUrl: String,
        storedApiKey: String,
        provider: LocalProviderConfig?,
        providerBaseUrl: String,
        isVisionCapable: Boolean
    ): Boolean {
        val model = storedModel.trim()
        val baseUrl = storedBaseUrl.trim()
        val apiKey = storedApiKey.trim()
        if (model.isEmpty() || !isVisionCapable) return false

        val providerOwnsModel = provider != null &&
            provider.enabled &&
            provider.apiKey.isNotBlank() &&
            provider.apiHost.isNotBlank() &&
            provider.selectedModels.any { it.equals(model, ignoreCase = true) }
        val hasStandaloneConfig = baseUrl.isNotBlank() && apiKey.isNotBlank()
        if (!providerOwnsModel && !hasStandaloneConfig) return false

        // 只保存了旧配置的一部分时，必须与当前视觉模型所属厂商一致，避免混用别家的地址/密钥。
        if (providerOwnsModel && (baseUrl.isBlank() || apiKey.isBlank())) {
            if (baseUrl.isNotBlank() &&
                normalizeChatEndpoint(baseUrl) != normalizeChatEndpoint(providerBaseUrl)) return false
            if (apiKey.isNotBlank() && apiKey != provider.apiKey) return false
        }

        val effectiveUrl = if (baseUrl.isNotBlank()) baseUrl else providerBaseUrl
        val effectiveKey = if (apiKey.isNotBlank()) apiKey else provider?.apiKey.orEmpty()
        return effectiveUrl.isNotBlank() && effectiveKey.isNotBlank()
    }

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
    fun getVisionBaseUrl(): String {
        val saved = readStoredVisionBaseUrl()
        if (!saved.isNullOrBlank()) return saved
        // Fallback to provider system — resolve by vision model name
        return ProviderConfigResolver.resolveVisionBaseUrl()
    }

    /**
     * 保存视觉模型 API 地址
     */
    fun saveVisionBaseUrl(url: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_VISION_BASE_URL, url)
    }

    /**
     * 获取视觉模型 API Key（加密存储）
     */
    fun getVisionApiKey(): String {
        val result = readStoredVisionApiKey()
        if (result.isNotBlank()) return result
        // Fallback to provider system
        return ProviderConfigResolver.resolveVisionApiKey()
    }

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
    fun getVisionModelName(): String {
        val saved = readStoredVisionModelName()
        if (!saved.isNullOrBlank()) return saved
        // Fallback to provider default metadata
        return ProviderConfigResolver.resolveVisionModelName()
    }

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
    fun resetVisionToProviderDefaults() {
        saveVisionBaseUrl(ProviderConfigResolver.resolveVisionDefaultBaseUrl())
        saveVisionModelName(ProviderConfigResolver.resolveVisionDefaultModel())
    }

    /**
     * 判断当前视觉模型与语言模型是否指向完全相同的后端、密钥与模型 ID。
     * 为 true 且开启视觉功能时，可直接单次多模态直答，避免“VLM 提字 → 再转发同一 LLM 答题”的双重往返。
     */
    fun isSameModelAsLlm(): Boolean = try {
        isVisionConfigValid() && isSameModelConfig(
            llmUrl = ApiConfig.getApiUrl(),
            llmKey = ApiConfig.getApiKey(),
            llmModel = ApiConfig.getModelName(),
            visionUrl = getVisionBaseUrl(),
            visionKey = getVisionApiKey(),
            visionModel = getVisionModelName()
        )
    } catch (_: Exception) {
        false
    }

    internal fun normalizeChatEndpoint(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.endsWith("/chat/completions", ignoreCase = true) -> trimmed.lowercase()
            trimmed.matches(Regex(".*/v\\d+\\w*(?:/openai)?$", RegexOption.IGNORE_CASE)) ->
                "${trimmed.lowercase()}/chat/completions"
            else -> "${trimmed.lowercase()}/v1/chat/completions"
        }
    }

    internal fun isSameModelConfig(
        llmUrl: String,
        llmKey: String,
        llmModel: String,
        visionUrl: String,
        visionKey: String,
        visionModel: String
    ): Boolean {
        val normLlmModel = llmModel.trim()
        val normVisionModel = visionModel.trim()
        if (normLlmModel.isEmpty() || normVisionModel.isEmpty()) return false
        if (!normLlmModel.equals(normVisionModel, ignoreCase = true)) return false

        val normLlmUrl = normalizeChatEndpoint(llmUrl)
        val normVisionUrl = normalizeChatEndpoint(visionUrl)
        if (normLlmUrl.isEmpty() || normVisionUrl.isEmpty()) return false
        if (normLlmUrl != normVisionUrl) return false

        val normLlmKey = llmKey.trim()
        val normVisionKey = visionKey.trim()
        if (normLlmKey.isEmpty() || normVisionKey.isEmpty()) return false
        return normLlmKey == normVisionKey
    }

    private fun readStoredVisionModelName(): String? =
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
