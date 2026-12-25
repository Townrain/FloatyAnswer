package com.hwb.aianswerer.providers

import com.google.gson.annotations.SerializedName

/**
 * 上游模型目录 provider_data.json 的数据结构（来源：deepseek-ai/deepseek-harness）
 * 兼容旧版 schema，并扩展单模型模态、推理能力、上下文窗口与最大输出 Token 元数据。
 */
data class ProviderDataJson(
    val version: Int,
    val generatedAt: String,
    val providerCount: Int,
    val modelCount: Int,
    val source: String? = null,
    val providers: List<ProviderEntry>,
    val upstreamRepo: String? = null,
    val upstreamCommit: String? = null,
    val piAiVersion: String? = null
)

data class ProviderEntry(
    val id: String,
    val name: String,
    val type: String,           // "openai", "anthropic", "gemini", "ollama", etc.
    val apiHost: String,
    val anthropicApiHost: String?,
    val models: List<ModelEntry>,
    val websites: WebsiteInfo?
)

data class ModelEntry(
    val id: String,
    val name: String,
    val group: String,
    val inputModalities: List<String>? = null,
    val reasoning: Boolean? = null,
    val reasoningEfforts: List<String>? = null,
    val contextWindow: Int? = null,
    val maxTokens: Int? = null
)

/**
 * 仿 deepseek-harness 的单模型自定义配置（按模型 ID 挂载在厂商用户配置下）。
 * 所有可选字段留空/为 null 时自动继承上游目录或应用全局默认设置。
 */
data class CustomModelConfig(
    @SerializedName("id") val id: String,
    @SerializedName("displayName") val displayName: String? = null,
    @SerializedName("inputModalities") val inputModalities: List<String>? = null,
    @SerializedName("supportsTools") val supportsTools: Boolean? = null,
    @SerializedName("contextWindow") val contextWindow: Int? = null,
    @SerializedName("maxTokens") val maxTokens: Int? = null,
    @SerializedName("reasoningEffort") val reasoningEffort: String? = null,
    @SerializedName("temperature") val temperature: Double? = null
) {
    fun hasCustomOverrides(): Boolean =
        !displayName.isNullOrBlank() ||
            !inputModalities.isNullOrEmpty() ||
            supportsTools != null ||
            contextWindow != null ||
            maxTokens != null ||
            !reasoningEffort.isNullOrBlank() ||
            temperature != null
}

/**
 * 仿 deepseek-harness 的上下文/Token 数量 K/M 简写格式化与解析工具。
 * 例如：1048576 / 1000000 ↔ "1M"，128000 ↔ "128K"，8192 ↔ "8192"。
 */
object ModelCapacityFormat {
    fun format(value: Int?): String {
        if (value == null || value <= 0) return ""
        return when {
            value % 1_000_000 == 0 -> "${value / 1_000_000}M"
            value == 1_048_576 -> "1M"
            value % 1_000 == 0 && value >= 10_000 -> "${value / 1_000}K"
            else -> value.toString()
        }
    }

    fun parse(raw: String): Int? {
        val text = raw.trim().replace(",", "").replace("_", "")
        if (text.isEmpty()) return null
        val lower = text.lowercase()
        val parsed = when {
            lower.endsWith("m") -> lower.dropLast(1).toDoubleOrNull()?.let { (it * 1_000_000).toLong() }
            lower.endsWith("k") -> lower.dropLast(1).toDoubleOrNull()?.let { (it * 1_000).toLong() }
            else -> text.toLongOrNull()
        } ?: return null
        if (parsed <= 0L || parsed > Int.MAX_VALUE) return null
        return parsed.toInt()
    }
}

data class WebsiteInfo(
    val official: String?,
    val apiKey: String?,
    val docs: String?,
    val models: String?
)

/**
 * 本地持久化的厂商配置（合并了云端数据 + 用户配置）
 */
data class LocalProviderConfig(
    val id: String,
    val name: String,
    val type: String,
    val apiHost: String,
    val anthropicApiHost: String?,
    val models: List<ModelEntry>,
    val websites: WebsiteInfo?,
    // 用户配置（同步时保留）
    val apiKey: String = "",
    val enabled: Boolean = false,
    val isSystem: Boolean = true,
    val dataVersion: Int = 0,
    val selectedModels: List<String> = listOf(),
    val modelConfigs: Map<String, CustomModelConfig> = emptyMap()
)
