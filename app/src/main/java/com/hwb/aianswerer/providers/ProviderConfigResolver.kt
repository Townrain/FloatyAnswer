package com.hwb.aianswerer.providers

import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.api.vision.VisionProviderFactory
import com.hwb.aianswerer.config.ConfigStorage
import com.tencent.mmkv.MMKV

/**
 * Centralizes fallback resolution logic for API/Vision config methods,
 * keeping cross-layer dependencies (providers, api) out of the config files.
 */
object ProviderConfigResolver {

    // ============================================================
    //  API (LLM) fallback resolution
    // ============================================================

    private fun isCompleteProvider(p: LocalProviderConfig): Boolean =
        p.apiHost.isNotBlank() && (p.apiKey.isNotBlank() || p.type.equals("ollama", ignoreCase = true))

    /**
     * Find the enabled provider that owns the currently selected model.
     * Prefers explicitly persisted [ConfigStorage.KEY_LLM_PROVIDER_ID] when valid and owning [modelName],
     * eliminating cross-provider ambiguity when multiple providers enable the same model ID.
     * Falls back to the first enabled provider if no match.
     */
    fun resolveApiProvider(): LocalProviderConfig? {
        return try {
            val modelName = readRawModelName()
            val preferredProviderId = readRawLlmProviderId()
            val mergedProviders = ProviderStorage.getMergedProviders()
                .filter { it.enabled && (it.apiKey.isNotBlank() || it.type.equals("ollama", ignoreCase = true)) }
            val userConfigs = ProviderStorage.getEnabledProvidersFromUserConfigs()

            if (modelName.isNotBlank()) {
                // 1. 优先精确匹配已记录的 llmProviderId（解决同名模型跨厂商歧义）
                if (preferredProviderId.isNotBlank()) {
                    val preferredUser = userConfigs.firstOrNull {
                        it.id == preferredProviderId && it.selectedModels.contains(modelName)
                    }
                    if (preferredUser != null) {
                        val resolvedPreferred = mergedProviders.firstOrNull { it.id == preferredUser.id }
                            ?: preferredUser.takeIf { isCompleteProvider(it) }
                        if (resolvedPreferred != null) return resolvedPreferred
                    }
                }

                val target = userConfigs.firstOrNull { it.selectedModels.contains(modelName) }
                if (target != null) {
                    // 目标厂商配置完整时直接用
                    val resolved = mergedProviders.firstOrNull { it.id == target.id }
                        ?: target.takeIf { isCompleteProvider(it) }
                    if (resolved != null) return resolved
                    // 目标厂商不完整时，只允许回退到同样持有该模型的有效厂商（兼容内置目录与自定义厂商）：
                    // 否则会拿别的厂商的 Host/Key 去请求一个它并未选择的模型
                    mergedProviders.firstOrNull { it.selectedModels.contains(modelName) }
                        ?.let { return it }
                    userConfigs.firstOrNull {
                        it.selectedModels.contains(modelName) && isCompleteProvider(it)
                    }?.let { return it }
                    return null
                }
            }
            mergedProviders.firstOrNull()
                ?: userConfigs.firstOrNull { isCompleteProvider(it) }
        } catch (_: Exception) { null }
    }

    /**
     * Resolve API URL from the first enabled provider in the provider system.
     * @return resolved URL or null if no provider is available
     */
    fun resolveApiUrl(): String? {
        return try {
            val provider = resolveApiProvider() ?: return null
            val host = provider.apiHost.trimEnd('/')
            when {
                host.endsWith("/chat/completions") -> host
                host.matches(Regex(".*/v\\d+\\w*(?:/openai)?$")) -> "$host/chat/completions"
                else -> "$host/v1/chat/completions"
            }
        } catch (_: Exception) { null }
    }

    /**
     * Resolve API Key from the first enabled provider in the provider system.
     * @return API Key or empty string
     */
    fun resolveApiKey(): String {
        return try {
            resolveApiProvider()?.apiKey ?: ""
        } catch (_: Exception) { "" }
    }

    /**
     * Resolve the selected model using the same provider as the API URL and key.
     * @return model name or empty string
     */
    fun resolveModelName(): String {
        return try {
            val provider = resolveApiProvider() ?: return ""
            val modelName = readRawModelName()
            modelName.takeIf { it in provider.selectedModels }
                ?: provider.selectedModels.firstOrNull() ?: ""
        } catch (_: Exception) { "" }
    }

    /**
     * Delegate to ProviderStorage to check if any provider is configured.
     */
    fun isAnyProviderConfigured(): Boolean {
        return try {
            ProviderStorage.isAnyProviderConfigured()
        } catch (e: Exception) {
            false
        }
    }

    // ============================================================
    //  Vision fallback resolution
    // ============================================================

    /**
     * Find the enabled provider whose selectedModels match the current vision model name.
     * Prefers explicitly persisted [ConfigStorage.KEY_VLM_PROVIDER_ID] when valid and owning [visionModel].
     * Falls back to the first enabled provider if no match.
     */
    fun resolveVisionProvider(): LocalProviderConfig? {
        return try {
            val visionModel = readRawVisionModelName()
            val preferredVlmId = readRawVlmProviderId()
            val userConfigs = ProviderStorage.getEnabledProvidersFromUserConfigs()
            val allProviders = ProviderStorage.getMergedProviders()
                .filter { it.enabled && (it.apiKey.isNotBlank() || it.type.equals("ollama", ignoreCase = true)) }
            if (visionModel.isNotBlank()) {
                // 1. 优先精确匹配已记录的 vlmProviderId
                if (preferredVlmId.isNotBlank()) {
                    val preferredUser = userConfigs.firstOrNull {
                        it.id == preferredVlmId && it.selectedModels.contains(visionModel)
                    }
                    if (preferredUser != null) {
                        val resolvedPreferred = allProviders.firstOrNull { it.id == preferredUser.id }
                            ?: preferredUser.takeIf { isCompleteProvider(it) }
                        if (resolvedPreferred != null) return resolvedPreferred
                    }
                }

                val target = userConfigs.firstOrNull { it.selectedModels.contains(visionModel) }
                if (target != null) {
                    val resolved = allProviders.firstOrNull { it.id == target.id }
                        ?: target.takeIf { isCompleteProvider(it) }
                    if (resolved != null) return resolved
                    allProviders.firstOrNull { it.selectedModels.contains(visionModel) }
                        ?.let { return it }
                    userConfigs.firstOrNull {
                        it.selectedModels.contains(visionModel) && isCompleteProvider(it)
                    }?.let { return it }
                    return null
                }
            }
            allProviders.firstOrNull()
                ?: userConfigs.firstOrNull { isCompleteProvider(it) }
        } catch (_: Exception) { null }
    }

    /**
     * Resolve vision base URL from provider system, falling back to VisionProviderFactory defaults.
     */
    fun resolveVisionBaseUrl(): String {
        val provider = resolveVisionProvider()
        if (provider != null) {
            val host = provider.apiHost.trimEnd('/')
            return when {
                host.endsWith("/chat/completions") -> host
                host.matches(Regex(".*/v\\d+\\w*(?:/openai)?$")) -> "$host/chat/completions"
                else -> "$host/v1/chat/completions"
            }
        }
        val meta = VisionProviderFactory.REGISTERED_PROVIDERS[readVisionProviderId()]
        return meta?.defaultBaseUrl ?: "https://api.deepseek.com/v1/chat/completions"
    }

    /**
     * Resolve vision API key from the first enabled provider.
     */
    fun resolveVisionApiKey(): String {
        return resolveVisionProvider()?.apiKey ?: ""
    }

    /**
     * Resolve vision model name from VisionProviderFactory defaults.
     */
    fun resolveVisionModelName(): String {
        val meta = VisionProviderFactory.REGISTERED_PROVIDERS[readVisionProviderId()]
        return meta?.defaultModel ?: "deepseek-chat"
    }

    /**
     * Resolve default vision base URL from VisionProviderFactory.
     */
    fun resolveVisionDefaultBaseUrl(): String {
        val meta = VisionProviderFactory.REGISTERED_PROVIDERS[readVisionProviderId()]
        return meta?.defaultBaseUrl ?: "https://api.deepseek.com/v1/chat/completions"
    }

    /**
     * Resolve default vision model name from VisionProviderFactory.
     */
    fun resolveVisionDefaultModel(): String {
        val meta = VisionProviderFactory.REGISTERED_PROVIDERS[readVisionProviderId()]
        return meta?.defaultModel ?: "deepseek-chat"
    }

    // ============================================================
    //  Raw MMKV reads (avoid circular calls with config getters)
    // ============================================================

    private fun readRawModelName(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_MODEL_NAME, BuildConfig.API_MODEL) ?: ""
    }

    private fun readRawLlmProviderId(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, "") ?: ""
    }

    private fun readRawVisionModelName(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, null) ?: ""
    }

    private fun readRawVlmProviderId(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VLM_PROVIDER_ID, "") ?: ""
    }

    private fun readVisionProviderId(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, "openai_compat") ?: "openai_compat"
    }
}
