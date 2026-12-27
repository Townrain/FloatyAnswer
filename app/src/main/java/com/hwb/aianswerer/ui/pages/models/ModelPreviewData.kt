package com.hwb.aianswerer.ui.pages.models

import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.ProviderDataJson

// =============================================================================
// @Preview 专用假数据 — 不读写 ProviderStorage / MMKV，也不会进入生产状态。
// =============================================================================

internal const val PREVIEW_MODEL_FLASH_ID = "deepseek-flash"

internal fun previewDeepSeekFlashConfig(): CustomModelConfig = CustomModelConfig(
    id = PREVIEW_MODEL_FLASH_ID,
    displayName = "DeepSeek V4.1 Flash",
    inputModalities = listOf("text", "image"),
    supportsTools = true,
    contextWindow = 1_048_576,
    maxTokens = 384_000,
    reasoningEffort = "high",
    temperature = 0.3
)

internal fun previewDeepSeekProConfig(): CustomModelConfig = CustomModelConfig(
    id = "deepseek-v4-pro",
    inputModalities = listOf("text"),
    supportsTools = true,
    contextWindow = 1_048_576,
    maxTokens = 384_000,
    reasoningEffort = "high"
)

/** 模型选择弹窗预览用：覆盖几个常见分组与「其他」。 */
internal fun previewPickerModels(): List<String> = listOf(
    "deepseek-flash",
    "deepseek-v4-pro",
    "deepseek-reasoner",
    "gpt-4o",
    "gpt-4.1-mini",
    "qwen3:8b",
    "qwen3:14b",
    "claude-sonnet-4",
    "gemini-2.5-flash",
    "glm-4.5",
    "kimi-k2",
    "llama-4-scout"
)

internal fun previewProviderStates(): List<ProviderState> = listOf(
    ProviderState(
        def = ProviderDef(
            id = "deepseek",
            name = "DeepSeek",
            type = ModelProviderType.OPENAI,
            apiHost = "https://api.deepseek.com/v1",
            availableModels = listOf(PREVIEW_MODEL_FLASH_ID, "deepseek-v4-pro", "deepseek-reasoner"),
            officialUrl = "https://platform.deepseek.com",
            apiKeyUrl = "https://platform.deepseek.com/api_keys"
        ),
        apiKey = "sk-preview-0123456789abcdef",
        enabled = true,
        selectedModels = listOf(PREVIEW_MODEL_FLASH_ID, "deepseek-v4-pro"),
        modelConfigs = mapOf(
            PREVIEW_MODEL_FLASH_ID to previewDeepSeekFlashConfig(),
            "deepseek-v4-pro" to previewDeepSeekProConfig()
        )
    ),
    ProviderState(
        def = ProviderDef(
            id = "openai",
            name = "OpenAI",
            type = ModelProviderType.OPENAI,
            apiHost = "https://api.openai.com/v1",
            availableModels = listOf("gpt-4o", "gpt-4.1-mini"),
            officialUrl = "https://platform.openai.com",
            apiKeyUrl = "https://platform.openai.com/api-keys"
        ),
        enabled = false,
        selectedModels = listOf("gpt-4o")
    ),
    ProviderState(
        def = ProviderDef(
            id = "custom_local_ollama",
            name = "本地 Ollama",
            type = ModelProviderType.OLLAMA,
            apiHost = "http://127.0.0.1:11434/v1",
            availableModels = listOf("qwen3:8b")
        ),
        customHost = "http://127.0.0.1:11434/v1",
        enabled = true,
        selectedModels = listOf("qwen3:8b"),
        isUserCustomProvider = true
    )
)

/** 长厂商名预览：复用 DeepSeek 假数据，仅替换显示名称与 host。 */
internal fun previewLongNameProviderState(name: String): ProviderState {
    val base = previewProviderStates().first()
    return base.copy(
        def = base.def.copy(
            id = "preview_long_name",
            name = name,
            apiHost = "https://token-plan-sgp.xiaomimimo.com/v1"
        ),
        enabled = false
    )
}

internal fun previewCatalogMeta(): ProviderDataJson = ProviderDataJson(
    version = 5,
    generatedAt = "2026-12-26T18:47:47Z",
    providerCount = 69,
    modelCount = 1430,
    source = "preview",
    providers = emptyList()
)
