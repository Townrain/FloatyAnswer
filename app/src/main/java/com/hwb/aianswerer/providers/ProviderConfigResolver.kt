package com.hwb.aianswerer.providers

import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.api.vision.VisionProviderFactory
import com.hwb.aianswerer.models.ModelCapabilityChecker
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class ResolvedModelRoute(
    val providerId: String,
    val providerName: String,
    val providerType: String,
    val apiUrl: String,
    val apiKey: String,
    val modelId: String,
    val supportsTools: Boolean,
    val supportsVision: Boolean,
    val modelConfig: CustomModelConfig? = null
) {
    val isLoopbackEndpoint: Boolean
        get() = ProviderConfigResolver.isLoopbackUrl(apiUrl)

    fun hasSameTarget(other: ResolvedModelRoute): Boolean =
        apiUrl == other.apiUrl && apiKey == other.apiKey && modelId == other.modelId

    override fun toString(): String =
        "ResolvedModelRoute(providerId=$providerId, modelId=$modelId)"
}

/** Resolves the provider and model as one route, keeping endpoint, credentials and overrides together. */
internal object ProviderConfigResolver {

    fun resolveLlmRoute(
        providers: List<LocalProviderConfig>,
        modelId: String,
        preferredProviderId: String,
        legacyUrl: String,
        legacyKey: String,
        defaultLegacyUrl: String = BuildConfig.API_URL,
        defaultLegacyModel: String = BuildConfig.API_MODEL
    ): ResolvedModelRoute? {
        val standalone = if (preferredProviderId.isBlank()) {
            standaloneRoute(modelId, legacyUrl, legacyKey)
        } else {
            null
        }
        val isExplicitStandalone = standalone != null &&
            legacyUrl.trim() != defaultLegacyUrl.trim() &&
            modelId.trim() != defaultLegacyModel.trim()
        // Explicit custom legacy URL + model + key supersedes unpinned providers;
        // build-default URL/model act as fallback sentinels so configured providers take precedence.
        if (isExplicitStandalone) return standalone

        val usable = providers.filter { isProviderUsable(it) && it.selectedModels.any(String::isNotBlank) }
        val selected = if (preferredProviderId.isNotBlank()) {
            // A pinned provider is also the user-approved data destination.
            usable.firstOrNull { it.id == preferredProviderId }
        } else {
            usable.firstOrNull { modelId in it.selectedModels } ?: usable.firstOrNull()
        }
        if (selected != null) {
            val effectiveModel = modelId.takeIf { it.isNotBlank() && it in selected.selectedModels }
                ?: selected.selectedModels.first { it.isNotBlank() }
            return providerRoute(selected, effectiveModel)
        }
        return standalone
    }

    fun resolveVlmRoute(
        providers: List<LocalProviderConfig>,
        modelId: String,
        preferredProviderId: String,
        legacyUrl: String,
        legacyKey: String
    ): ResolvedModelRoute? {
        if (modelId.isBlank()) return null
        if (preferredProviderId.isNotBlank()) {
            // If an explicit route stops working, never redirect screenshots to another provider or legacy URL.
            val provider = providers.firstOrNull { it.id == preferredProviderId && isProviderUsable(it) }
                ?: return null
            val effectiveModel = provider.selectedModels.firstOrNull { it == modelId } ?: return null
            return providerRoute(provider, effectiveModel)?.takeIf { it.supportsVision }
        }

        standaloneRoute(modelId, legacyUrl, legacyKey)?.let { return it.takeIf { it.supportsVision } }

        return providers.asSequence()
            .filter { isProviderUsable(it) && modelId in it.selectedModels }
            .mapNotNull { providerRoute(it, modelId) }
            .firstOrNull {
                it.supportsVision &&
                    (legacyUrl.isBlank() || normalizeChatEndpoint(legacyUrl) == it.apiUrl) &&
                    (legacyKey.isBlank() || legacyKey.trim() == it.apiKey)
            }
    }

    private fun providerRoute(provider: LocalProviderConfig, modelId: String): ResolvedModelRoute? {
        val endpoint = normalizeChatEndpoint(provider.apiHost) ?: return null
        val override = provider.modelConfigs[modelId]
        val catalogEntry = provider.models.firstOrNull { it.id.equals(modelId, ignoreCase = true) }
        return ResolvedModelRoute(
            providerId = provider.id,
            providerName = provider.name,
            providerType = provider.type,
            apiUrl = endpoint,
            apiKey = provider.apiKey.trim(),
            modelId = modelId,
            supportsTools = ModelCapabilityChecker.supportsTools(modelId, override),
            supportsVision = ModelCapabilityChecker.supportsVision(modelId, override, catalogEntry),
            modelConfig = override
        )
    }

    private fun standaloneRoute(modelId: String, url: String, key: String): ResolvedModelRoute? {
        if (modelId.isBlank() || key.isBlank()) return null
        val endpoint = url.trim().toHttpUrlOrNull() ?: return null
        return ResolvedModelRoute(
            providerId = "",
            providerName = "自定义配置",
            providerType = "openai",
            apiUrl = endpoint.toString(),
            apiKey = key.trim(),
            modelId = modelId,
            supportsTools = ModelCapabilityChecker.isFunctionCallingModel(modelId, ""),
            supportsVision = ModelCapabilityChecker.isVisionModel(modelId, "")
        )
    }

    /**
     * 解析本地题库 Tier 2 SLM RAG 专用模型路由：
     * 严格绑定用户指定的 `(providerId, modelId)`，不静默回退到其他厂商；
     * 支持无 Key 的 Ollama 与本机回环端点（127.0.0.1 / localhost / ::1 的 llama-server / vLLM）。
     */
    fun resolveRagRoute(
        providers: List<LocalProviderConfig>,
        providerId: String,
        modelId: String
    ): ResolvedModelRoute? {
        val trimmedProvider = providerId.trim()
        val trimmedModel = modelId.trim()
        if (trimmedProvider.isEmpty() || trimmedModel.isEmpty()) return null
        val provider = providers.firstOrNull { it.id == trimmedProvider && isProviderUsable(it) }
            ?: return null
        val effectiveModel = provider.selectedModels.firstOrNull { it == trimmedModel } ?: return null
        return providerRoute(provider, effectiveModel)
    }

    fun isProviderUsable(provider: LocalProviderConfig): Boolean = provider.enabled &&
        provider.apiHost.trim().toHttpUrlOrNull() != null &&
        (provider.apiKey.isNotBlank() ||
            provider.type.equals("ollama", ignoreCase = true) ||
            isLoopbackUrl(provider.apiHost))

    fun isLoopbackUrl(rawUrl: String): Boolean {
        val host = rawUrl.trim().toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
    }

    internal fun normalizeChatEndpoint(host: String): String? {
        val url = host.trim().toHttpUrlOrNull() ?: return null
        val path = url.encodedPath.trimEnd('/')
        if (path.endsWith("/chat/completions", ignoreCase = true)) {
            return url.newBuilder().encodedPath(path).build().toString()
        }
        val suffix = if (VERSION_PATH.matches(path)) "/chat/completions" else "/v1/chat/completions"
        return url.newBuilder().encodedPath(path + suffix).build().toString()
    }

    fun defaultVisionBaseUrl(visionProviderId: String): String =
        VisionProviderFactory.REGISTERED_PROVIDERS[visionProviderId]?.defaultBaseUrl
            ?: "https://api.deepseek.com/v1/chat/completions"

    fun defaultVisionModel(visionProviderId: String): String =
        VisionProviderFactory.REGISTERED_PROVIDERS[visionProviderId]?.defaultModel ?: "deepseek-chat"

    private val VERSION_PATH = Regex(".*/v\\d+\\w*(?:/openai)?$", RegexOption.IGNORE_CASE)
}
