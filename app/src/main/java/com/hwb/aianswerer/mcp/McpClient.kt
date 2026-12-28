package com.hwb.aianswerer.mcp

/**
 * 通用 MCP 协议客户端扩展接口。
 *
 * 后续接入 Streamable HTTP / SSE 协议栈时，实现该接口并在应用初始化时通过
 * [McpRegistry.registerClient] 注入即可与「扩展」页、首页状态卡及工具调度层无缝联动。
 */
interface McpClient {

    /** 当前是否已接入可用的 MCP 协议实现。 */
    val isImplemented: Boolean

    /**
     * 与目标 MCP Server 完成握手（initialize + tools/list），返回工具清单与耗时。
     */
    suspend fun testAndListTools(server: McpServerConfig): Result<McpHandshakeResult>

    /**
     * 调用目标 MCP Server 上的指定工具（tools/call）。
     */
    suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        argumentsJson: String
    ): Result<McpToolCallResult>
}

/**
 * 默认占位实现：在真实 MCP 协议栈尚未接入前，明确返回未实现错误，不静默伪造成功。
 */
object UnimplementedMcpClient : McpClient {

    override val isImplemented: Boolean = false

    override suspend fun testAndListTools(server: McpServerConfig): Result<McpHandshakeResult> =
        Result.failure(UnsupportedOperationException("通用 MCP 协议客户端尚未接入，请在 McpRegistry.registerClient 注册实现"))

    override suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        argumentsJson: String
    ): Result<McpToolCallResult> =
        Result.failure(UnsupportedOperationException("通用 MCP 协议客户端尚未接入，无法调用工具: $toolName"))
}
