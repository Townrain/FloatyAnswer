package com.hwb.aianswerer.mcp

import com.google.gson.annotations.SerializedName

/**
 * 通用 MCP (Model Context Protocol) 传输方式。
 */
enum class McpTransport(val wireValue: String, val displayName: String) {
    STREAMABLE_HTTP("streamable_http", "Streamable HTTP"),
    SSE("sse", "SSE");

    companion object {
        fun fromWire(value: String?): McpTransport =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: STREAMABLE_HTTP
    }
}

/**
 * 扩展工具调用策略：
 * - [AUTO]：按需自动调用（常规 tool_choice=auto）
 * - [UNCERTAIN]：仅在模型对答案不确定时调用（通过系统提示词与工具描述约束模型）
 */
enum class McpToolPolicy(val wireValue: String) {
    AUTO("auto"),
    UNCERTAIN("uncertain");

    companion object {
        fun fromWire(value: String?): McpToolPolicy =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: AUTO
    }
}

/**
 * MCP Server 暴露给模型的单个工具元数据与启停状态。
 */
data class McpToolDefinition(
    @SerializedName("name") val name: String,
    @SerializedName("description") val description: String = "",
    @SerializedName("inputSchemaJson") val inputSchemaJson: String = "{}",
    @SerializedName("estimatedTokens") val estimatedTokens: Int = 0,
    @SerializedName("enabled") val enabled: Boolean = true
)

/**
 * 外部 MCP Server 配置模型。
 * 注：鉴权令牌 [authToken] 在持久化时剥离并单独存入加密存储，不落明文 JSON。
 */
data class McpServerConfig(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("transport") val transport: McpTransport = McpTransport.STREAMABLE_HTTP,
    @SerializedName("endpoint") val endpoint: String,
    @Transient val authToken: String = "",
    @SerializedName("enabled") val enabled: Boolean = true,
    @SerializedName("tools") val tools: List<McpToolDefinition> = emptyList(),
    @SerializedName("lastLatencyMs") val lastLatencyMs: Int? = null
)

/**
 * MCP Server 握手与 tools/list 拉取结果。
 */
data class McpHandshakeResult(
    val tools: List<McpToolDefinition>,
    val latencyMs: Long
)

/**
 * MCP tools/call 单次工具执行结果。
 */
data class McpToolCallResult(
    val content: String,
    val isError: Boolean = false
)
