package com.hwb.aianswerer.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.models.FunctionSpec
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.models.ToolSpec
import java.security.MessageDigest

/**
 * 将已启用 MCP Server 中开启的工具映射为 OpenAI function calling 的 ToolSpec，
 * 并负责把模型返回的函数名还原到具体的 (Server, Tool)。
 *
 * 函数名规则：默认 `mcp__<tool>`；多个 Server 存在同名工具时附带 Server ID 消歧，
 * 超过 64 字符或仍冲突时追加短哈希，保证符合 OpenAI function name 约束且全局唯一。
 */
object McpToolExposure {

    const val FUNCTION_PREFIX = "mcp__"
    private const val MAX_FUNCTION_NAME_LEN = 64
    private const val RESERVED_WEB_SEARCH = "web_search"

    data class ExposedMcpTool(
        val functionName: String,
        val server: McpServerConfig,
        val tool: McpToolDefinition
    )

    /**
     * 读取当前启用的 MCP 工具并生成唯一、符合函数名约束的暴露列表。
     * 配置读取失败时返回空列表，不影响无 MCP 时的原有答题流程。
     */
    fun listExposedTools(): List<ExposedMcpTool> {
        // 与「扩展工具总控」保持一致：总开关关闭时不向模型暴露任何 MCP 工具
        val globalEnabled = runCatching { WebSearchStorage.isSearchEnabled() }.getOrDefault(false)
        if (!globalEnabled) return emptyList()
        val active = runCatching { McpRegistry.getActiveServerTools() }.getOrDefault(emptyList())
        if (active.isEmpty()) return emptyList()

        val baseCounts = HashMap<String, Int>()
        active.forEach { (_, tool) ->
            val base = FUNCTION_PREFIX + sanitize(tool.name).ifBlank { "tool" }
            baseCounts[base] = (baseCounts[base] ?: 0) + 1
        }

        val used = HashSet<String>()
        return active.map { (server, tool) ->
            val cleanTool = sanitize(tool.name).ifBlank { "tool" }
            val cleanServer = sanitize(server.id).ifBlank { "server" }
            val base = FUNCTION_PREFIX + cleanTool
            var candidate = if ((baseCounts[base] ?: 0) > 1 || base == RESERVED_WEB_SEARCH) {
                FUNCTION_PREFIX + cleanServer + "__" + cleanTool
            } else {
                base
            }
            if (candidate.length > MAX_FUNCTION_NAME_LEN || candidate in used || candidate == RESERVED_WEB_SEARCH) {
                candidate = withHashSuffix(candidate, shortHash(server.id + "\u0000" + tool.name))
            }
            var attempt = 1
            while (candidate in used || candidate == RESERVED_WEB_SEARCH) {
                candidate = withHashSuffix(
                    FUNCTION_PREFIX + cleanServer + "__" + cleanTool,
                    shortHash(server.id + "\u0000" + tool.name + "\u0000" + attempt)
                )
                attempt++
            }
            used.add(candidate)
            ExposedMcpTool(functionName = candidate, server = server, tool = tool)
        }
    }

    /**
     * 构建发给模型的 ToolSpec 列表。MCP 工具清单为空时返回空列表。
     */
    fun buildToolSpecs(policyNote: String = ""): List<ToolSpec> = listExposedTools().map { exposed ->
        val description = buildString {
            append(exposed.tool.description.ifBlank { exposed.server.name + " / " + exposed.tool.name })
            append("\n(MCP Server: ")
            append(exposed.server.name)
            append(')')
            if (policyNote.isNotBlank()) {
                append(' ')
                append(policyNote)
            }
        }
        ToolSpec(
            function = FunctionSpec(
                name = exposed.functionName,
                description = description,
                parameters = normalizeInputSchema(exposed.tool.inputSchemaJson)
            )
        )
    }

    /** 根据模型返回的函数名查找对应 MCP Server 与工具；找不到返回 null。 */
    fun resolve(functionName: String): ExposedMcpTool? =
        listExposedTools().firstOrNull { it.functionName == functionName }

    /**
     * 规范化 MCP inputSchema：解析失败时回退为空 object schema；
     * 补齐缺失的 type / properties，并移除部分服务商不接受的 $schema 声明。
     */
    internal fun normalizeInputSchema(raw: String): JsonObject {
        val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: JsonObject()
        obj.remove("\$schema")
        val type = obj.get("type")
        if (type == null || !type.isJsonPrimitive || type.asJsonPrimitive.isString.not()) {
            obj.addProperty("type", "object")
        }
        if (obj.get("type")?.asString == "object" && !obj.has("properties")) {
            obj.add("properties", JsonObject())
        }
        return obj
    }

    internal fun sanitize(raw: String): String = buildString {
        raw.trim().forEach { ch ->
            val allowed = (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '_' || ch == '-'
            append(if (allowed) ch else '_')
        }
    }

    private fun withHashSuffix(candidate: String, hash: String): String {
        val suffix = "_" + hash
        val head = candidate.take((MAX_FUNCTION_NAME_LEN - suffix.length).coerceAtLeast(1))
        return head + suffix
    }

    private fun shortHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(4).joinToString("") { "%02x".format(it) }
    }
}
