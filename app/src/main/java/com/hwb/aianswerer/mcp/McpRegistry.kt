package com.hwb.aianswerer.mcp

/**
 * 通用 MCP 注册表：作为 UI、业务层与未来 MCP 协议实现之间的单一解耦入口。
 */
object McpRegistry {

    @Volatile
    private var activeClient: McpClient = UnimplementedMcpClient

    val client: McpClient
        get() = activeClient

    /** 注册外部 MCP 协议实现（可在 MyApplication.onCreate 或模块初始化时调用）。 */
    fun registerClient(client: McpClient) {
        activeClient = client
    }

    /** 重置为默认占位实现（主要用于测试清理）。 */
    fun resetClient() {
        activeClient = UnimplementedMcpClient
    }

    /** 是否已接入真实可用的 MCP 客户端。 */
    fun isClientReady(): Boolean = activeClient.isImplemented

    /** 列出所有已启用 MCP Server 中处于开启状态的工具对 (Server, Tool)。 */
    fun getActiveServerTools(): List<Pair<McpServerConfig, McpToolDefinition>> =
        McpServerStorage.getEnabledServers().flatMap { server ->
            server.tools.filter { it.enabled }.map { tool -> server to tool }
        }
}
