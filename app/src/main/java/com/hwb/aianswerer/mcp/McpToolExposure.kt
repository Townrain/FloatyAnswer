package com.hwb.aianswerer.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.models.FunctionSpec
import com.hwb.aianswerer.models.ToolSpec
import com.hwb.aianswerer.utils.AppLog
import java.security.MessageDigest

/**
 * 将已启用 MCP Server 中开启的工具映射为 OpenAI function calling 的 ToolSpec，
 * 并负责把模型返回的函数名还原到具体的 (Server, Tool)。
 *
 * 暴露策略完全独立于联网搜索开关，仅由各 MCP Server 及其工具自身的启用状态决定。
 * 函数名规则：默认 `mcp__<tool>`；多个 Server 存在同名工具时附带 Server ID 消歧，
 * 超过 64 字符或仍冲突时追加短哈希，保证符合 OpenAI function name 约束且全局唯一。
 */
object McpToolExposure {

    const val FUNCTION_PREFIX = "mcp__"
    const val MAX_EXPOSED_TOOLS = 64
    const val MAX_TOOL_DESCRIPTION_CHARS = 1024
    private const val MAX_FUNCTION_NAME_LEN = 64
    private const val RESERVED_WEB_SEARCH = "web_search"

    data class ExposedMcpTool(
        val functionName: String,
        val server: McpServerConfig,
        val tool: McpToolDefinition
    )

    /**
     * 单次推理请求级快照：在 resolveToolSetup 阶段一次性构建，
     * 避免工具循环中重复读取存储/解密 Token 以及工具名映射漂移。
     */
    data class ExposureSnapshot(
        val exposedTools: List<ExposedMcpTool>,
        val toolSpecs: List<ToolSpec>,
        val toolMap: Map<String, ExposedMcpTool>
    )

    /**
     * 读取当前启用的 MCP 工具并生成唯一、符合函数名约束且有数量上限的暴露列表。
     * 配置读取失败时返回空列表，不影响无 MCP 时的原有答题流程。
     */
    fun listExposedTools(maxTools: Int = MAX_EXPOSED_TOOLS): List<ExposedMcpTool> {
        val active = runCatching { McpRegistry.getActiveServerTools() }.getOrDefault(emptyList())
        if (active.isEmpty()) return emptyList()
        val limit = maxTools.coerceAtLeast(0)
        if (limit == 0) return emptyList()
        val capped = if (active.size > limit) {
            AppLog.w("MCP", "active MCP tools (${active.size}) exceeded cap $limit; truncating exposed tool list")
            active.take(limit)
        } else {
            active
        }

        val baseCounts = HashMap<String, Int>()
        capped.forEach { (_, tool) ->
            val base = FUNCTION_PREFIX + sanitize(tool.name).ifBlank { "tool" }
            baseCounts[base] = (baseCounts[base] ?: 0) + 1
        }

        val used = HashSet<String>()
        return capped.map { (server, tool) ->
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
     * 一次性生成请求级快照（ToolSpec 列表 + 函数名索引表）。
     */
    fun buildSnapshot(policyNote: String = "", maxTools: Int = MAX_EXPOSED_TOOLS): ExposureSnapshot {
        val exposed = listExposedTools(maxTools)
        val specs = exposed.map { toToolSpec(it, policyNote) }
        val map = exposed.associateBy { it.functionName }
        return ExposureSnapshot(exposedTools = exposed, toolSpecs = specs, toolMap = map)
    }

    /**
     * 构建发给模型的 ToolSpec 列表。MCP 工具清单为空时返回空列表。
     */
    fun buildToolSpecs(policyNote: String = ""): List<ToolSpec> =
        buildSnapshot(policyNote).toolSpecs

    /** 根据模型返回的函数名查找对应 MCP Server 与工具；找不到返回 null。 */
    fun resolve(functionName: String): ExposedMcpTool? =
        listExposedTools().firstOrNull { it.functionName == functionName }

    private fun toToolSpec(exposed: ExposedMcpTool, policyNote: String): ToolSpec {
        val suffix = buildString {
            append("\n(MCP Server: ")
            append(exposed.server.name.take(80))
            append(')')
            if (policyNote.isNotBlank()) {
                append(' ')
                append(policyNote)
            }
        }
        val baseDesc = exposed.tool.description.ifBlank { exposed.server.name + " / " + exposed.tool.name }
        val description = if (baseDesc.length + suffix.length <= MAX_TOOL_DESCRIPTION_CHARS) {
            baseDesc + suffix
        } else {
            val budget = (MAX_TOOL_DESCRIPTION_CHARS - suffix.length).coerceAtLeast(0)
            if (budget > 1) {
                baseDesc.take(budget - 1) + "…" + suffix
            } else {
                (baseDesc + suffix).take(MAX_TOOL_DESCRIPTION_CHARS)
            }
        }
        return ToolSpec(
            function = FunctionSpec(
                name = exposed.functionName,
                description = description,
                parameters = normalizeInputSchema(exposed.tool.inputSchemaJson)
            )
        )
    }

    /**
     * 规范化 MCP inputSchema：解析失败时回退为空 object schema；
     * 强制顶层 type 为 "object" 且 properties 为合法 JsonObject，并移除 $schema 声明。
     */
    internal fun normalizeInputSchema(raw: String): JsonObject {
        val obj = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: JsonObject()
        obj.remove("\$schema")
        val type = obj.get("type")
        val isObjectType = type != null &&
            type.isJsonPrimitive &&
            type.asJsonPrimitive.isString &&
            type.asString == "object"
        if (!isObjectType) {
            obj.addProperty("type", "object")
        }
        val props = obj.get("properties")
        if (props == null || !props.isJsonObject) {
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
