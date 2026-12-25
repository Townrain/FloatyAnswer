package com.hwb.aianswerer.ui.pages.models

import androidx.compose.ui.graphics.Color
import com.hwb.aianswerer.providers.CustomModelConfig

// =============================================================================
// UI Data Models（内置厂商列表已统一收敛至 assets/provider_data.json 单一数据源）
// =============================================================================
enum class ModelProviderType(val label: String, val color: Color) {
    OPENAI("OpenAI 兼容", Color(0xFF34C759)),
    ANTHROPIC("Anthropic", Color(0xFFD4A853)),
    GEMINI("Gemini", Color(0xFF4A90D9)),
    OLLAMA("Ollama", Color(0xFF9E9E9E)),
    AZURE("Azure", Color(0xFF0078D4)),
    CUSTOM("自定义", Color(0xFF9B8FF8))
}

data class ProviderDef(
    val id: String,
    val name: String,
    val type: ModelProviderType,
    val apiHost: String,
    val availableModels: List<String> = listOf(),
    val officialUrl: String? = null,
    val apiKeyUrl: String? = null
)

data class ProviderState(
    val def: ProviderDef,
    var apiKey: String = "",
    var customHost: String = "",
    var enabled: Boolean = false,
    var selectedModels: List<String> = listOf(),
    var modelConfigs: Map<String, CustomModelConfig> = emptyMap(),
    val isUserCustomProvider: Boolean = false
)

// Catalog sync state
internal sealed class CatalogSyncState {
    data object Idle : CatalogSyncState()
    data object Checking : CatalogSyncState()
    data class Success(
        val alreadyUpToDate: Boolean,
        val visionCount: Int,
        val totalCount: Int,
        val languageCount: Int,
        val providerCount: Int,
        val newProviderCount: Int,
        val newModelCount: Int
    ) : CatalogSyncState()
    data class Fail(val msg: String) : CatalogSyncState()
}

// 置顶的默认通用自定义兼容入口（其余全部内置厂商均由 assets/provider_data.json 单一目录驱动）
internal val DEFAULT_CUSTOM_PROVIDER = ProviderDef(
    id = "custom",
    name = "自定义 OpenAI 兼容",
    type = ModelProviderType.CUSTOM,
    apiHost = "",
    availableModels = emptyList(),
    officialUrl = null,
    apiKeyUrl = null
)
