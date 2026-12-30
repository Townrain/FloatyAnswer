package com.hwb.aianswerer.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 通用 MCP 注册表：作为 UI、业务层与未来 MCP 协议实现之间的单一解耦入口。
 */
object McpRegistry {

    const val MAX_CONCURRENCY_TEST_REQUESTS = 50

    /** 默认接入真实 MCP 协议客户端（Streamable HTTP / 旧版 SSE）。 */
    @Volatile
    private var activeClient: McpClient = HttpMcpClient

    val client: McpClient
        get() = activeClient

    /** 注册自定义 MCP 协议实现（测试替身或后续扩展协议栈）。 */
    fun registerClient(client: McpClient) {
        activeClient = client
    }

    /** 重置为默认的真实协议客户端（主要用于测试清理）。 */
    fun resetClient() {
        activeClient = HttpMcpClient
    }

    /** 是否已接入真实可用的 MCP 客户端。 */
    fun isClientReady(): Boolean = activeClient.isImplemented

    /** 列出所有已启用 MCP Server 中处于开启状态的工具对 (Server, Tool)。 */
    fun getActiveServerTools(): List<Pair<McpServerConfig, McpToolDefinition>> =
        McpServerStorage.getEnabledServers().flatMap { server ->
            server.tools.filter { it.enabled }.map { tool -> server to tool }
        }

    /**
     * 合并新拉取的远程工具清单与本地已有工具状态：
     * - 同名工具保留用户此前设置的 [McpToolDefinition.enabled] 开关状态；
     * - 新发现的工具默认开启（沿用 [McpToolDefinition.enabled]）；
     * - 远端已移除的旧工具随之移除。
     */
    fun mergeRefreshedTools(
        existing: List<McpToolDefinition>,
        fetched: List<McpToolDefinition>
    ): List<McpToolDefinition> {
        val existingEnabledByName = existing.associate { it.name to it.enabled }
        return fetched.distinctBy { it.name }.map { tool ->
            val preserved = existingEnabledByName[tool.name]
            if (preserved != null) tool.copy(enabled = preserved) else tool
        }
    }

    /**
     * 对目标 MCP Server 执行 N 并发握手测试，全部成功返回总耗时（毫秒）。
     */
    suspend fun testConcurrency(server: McpServerConfig, concurrency: Int = 3): Result<Long> {
        if (!isClientReady()) {
            return Result.failure(UnsupportedOperationException("通用 MCP 协议客户端尚未接入，暂不支持并发测试"))
        }
        val ep = server.endpoint.trim()
        if (!ep.startsWith("http://") && !ep.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("Endpoint 必须以 http:// 或 https:// 开头"))
        }
        val n = concurrency.coerceIn(1, MAX_CONCURRENCY_TEST_REQUESTS)
        val start = System.currentTimeMillis()
        return try {
            val results = coroutineScope {
                (1..n).map { async { activeClient.testAndListTools(server) } }.awaitAll()
            }
            val ok = results.count { it.isSuccess }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            if (ok == n) {
                Result.success(elapsed)
            } else {
                val firstErr = results.firstOrNull { it.isFailure }?.exceptionOrNull()?.message
                val suffix = if (!firstErr.isNullOrBlank()) "：$firstErr" else "，请降低并发数或检查服务负载"
                Result.failure(Exception("并发测试 $ok/$n 成功（并发 $n）$suffix"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
