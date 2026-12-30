package com.hwb.aianswerer.api

import com.hwb.aianswerer.api.search.WebSearchToolExecutor
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpToolExposure
import com.hwb.aianswerer.models.ToolCall
import com.hwb.aianswerer.models.ToolCallFunction
import com.hwb.aianswerer.models.ToolSpec
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

internal data class ResolvedModelParams(
    val temperature: Double,
    val maxTokens: Int,
    val reasoningEffort: String?
)

/**
 * 统一的流式 Function Calling 多轮执行循环与单模型覆盖参数解析器，
 * 供纯文本答题与同模型 VLM 图片直答共用。
 */
internal object OpenAIToolLoop {

    /**
     * 汇总单模型覆盖参数与全局默认参数（温度 / maxTokens / 5 档 reasoning_effort）。
     */
    fun resolveModelParams(
        modelOverride: CustomModelConfig?,
        defaultMaxTokens: Int,
        fallbackTemperature: Double? = null
    ): ResolvedModelParams {
        val effectiveTemp = modelOverride?.temperature ?: try {
            AppConfig.getLlmTemperature()
        } catch (_: Exception) {
            fallbackTemperature ?: 0.7
        }
        val effectiveMaxTokens = modelOverride?.maxTokens ?: defaultMaxTokens
        val effectiveReasoning = when (val effort = modelOverride?.reasoningEffort?.trim()) {
            null, "" -> try { AppConfig.getReasoningEffort() } catch (_: Exception) { null }
            "off" -> null
            else -> effort
        }
        return ResolvedModelParams(
            temperature = effectiveTemp,
            maxTokens = effectiveMaxTokens,
            reasoningEffort = effectiveReasoning
        )
    }

    /**
     * 统一的流式 Function Calling 多轮执行循环：
     * - 模型返回 `tool_calls` 时执行联网搜索并回填 `role: tool`
     * - 搜索返回空内容时剥离工具并用干净对话强制直接作答（掐断死循环）
     * - 超过 [maxToolRounds] 且无正文时重建无工具对话做最后一轮兜底，避免输出 `<tool_calls>` 伪文本
     */
    suspend fun <M> runStreamingToolLoop(
        initialMessages: MutableList<M>,
        initialTools: List<ToolSpec>?,
        maxToolRounds: Int,
        timeoutMs: Long,
        httpClient: OkHttpClient,
        apiUrl: String,
        apiKey: String,
        fallbackQuery: String?,
        logPrefix: String,
        buildDirectAnswerMessages: (searchContext: String) -> MutableList<M>,
        buildAssistantToolMessage: (content: String?, toolCalls: List<ToolCall>) -> M,
        buildToolResultMessage: (content: String, toolCallId: String) -> M,
        buildRequestPayload: (messages: List<M>, tools: List<ToolSpec>?) -> Any
    ): String {
        var messages = initialMessages
        var tools = initialTools
        var answerContent = ""
        var rounds = 0
        val searchContextBuilder = StringBuilder()
        var forceDirectAnswer = false

        while (true) {
            rounds++
            if (forceDirectAnswer && tools != null) {
                AppLog.w("API", "$logPrefix: search yielded no useful info, rebuilding clean conversation without tools")
                messages = buildDirectAnswerMessages(searchContextBuilder.toString())
                tools = null
            }
            AppLog.d("TOOL", "round $rounds: sending chat request (messages=${messages.size}, tools=${tools != null})")

            val payload = buildRequestPayload(messages, tools)
            val request = OpenAIStreamParser.buildStreamingJsonRequest(apiUrl, apiKey, payload)
            val streamResult = withTimeout(timeoutMs) {
                OpenAIStreamParser.awaitStreamContent(httpClient.newCall(request))
            }

            if (streamResult.toolCalls.isNotEmpty() && rounds <= maxToolRounds && tools != null) {
                AppLog.i("API", "$logPrefix tool_calls received (round=$rounds): ${streamResult.toolCalls.size} calls")
                streamResult.toolCalls.forEach {
                    AppLog.d("TOOL", "round $rounds: model requested tool call id=${it.id}, name=${it.name}, argsLen=${it.arguments.length}")
                }
                messages.add(
                    buildAssistantToolMessage(
                        streamResult.content.ifBlank { null },
                        streamResult.toolCalls.map {
                            ToolCall(
                                id = it.id,
                                function = ToolCallFunction(name = it.name, arguments = it.arguments)
                            )
                        }
                    )
                )
                for (tc in streamResult.toolCalls) {
                    if (tc.name == WebSearchToolExecutor.TOOL_NAME) {
                        val parsed = OpenAIStreamParser.parseToolQuery(tc.arguments)
                        val rawQuery = parsed ?: fallbackQuery.orEmpty()
                        val query = OpenAIStreamParser.sanitizeToolQuery(rawQuery)
                        AppLog.d(
                            "TOOL",
                            "round $rounds: executing ${tc.name}: argsParsed=${parsed != null}, fallbackToQuestion=${parsed == null && !fallbackQuery.isNullOrBlank()}, queryLen=${query.length}"
                        )
                        val searchResult = if (query.isNotBlank()) {
                            WebSearchToolExecutor.execute(query, 2)
                        } else ""
                        AppLog.d("TOOL", "round $rounds: tool result: chars=${searchResult.length}, blank=${searchResult.isBlank()}")
                        if (searchResult.isBlank()) {
                            forceDirectAnswer = true
                        } else {
                            searchContextBuilder.append(searchResult).append('\n')
                        }
                        messages.add(
                            buildToolResultMessage(
                                searchResult.ifBlank { "（无搜索结果）" },
                                tc.id
                            )
                        )
                    } else {
                        val toolResult = executeMcpToolCall(tc.name, tc.arguments, rounds)
                        messages.add(
                            buildToolResultMessage(
                                toolResult.ifBlank { "（工具无返回内容）" },
                                tc.id
                            )
                        )
                    }
                }
                continue
            }

            if (streamResult.toolCalls.isNotEmpty() && rounds > maxToolRounds) {
                AppLog.w("API", "$logPrefix tool loop capped after $maxToolRounds rounds, forcing answer from remaining content (len=${streamResult.content.length})")
                if (streamResult.content.isBlank() && tools != null) {
                    AppLog.w("API", "$logPrefix tool loop capped with empty content, rebuilding clean conversation without tools")
                    messages = buildDirectAnswerMessages(searchContextBuilder.toString())
                    tools = null
                    continue
                }
            }

            answerContent = streamResult.content
            break
        }

        AppLog.d("TOOL", "$logPrefix tool loop finished: rounds=$rounds, answerLen=${answerContent.length}")
        return answerContent
    }

    /**
     * 执行模型请求的 MCP 工具调用：
     * 通过 [McpToolExposure] 将暴露给模型的函数名还原为 (Server, Tool)，
     * 再经 [McpRegistry.client] 调用 tools/call，并统一整理为回填给模型的文本。
     */
    private suspend fun executeMcpToolCall(functionName: String, arguments: String, round: Int): String {
        val exposed = McpToolExposure.resolve(functionName)
        if (exposed == null) {
            AppLog.w("TOOL", "round $round: unknown tool '$functionName' requested by model")
            return "未知工具：$functionName（当前未启用或不存在）"
        }
        if (!McpRegistry.isClientReady()) {
            AppLog.w("TOOL", "round $round: MCP client not ready for '$functionName'")
            return "MCP 客户端未就绪，无法调用工具 $functionName"
        }
        val args = arguments.trim().ifBlank { "{}" }
        AppLog.d(
            "TOOL",
            "round $round: executing MCP tool $functionName -> server='${exposed.server.name}', tool='${exposed.tool.name}', argsLen=${args.length}"
        )
        val result = McpRegistry.client.callTool(exposed.server, exposed.tool.name, args)
        val text = result.fold(
            onSuccess = { r ->
                if (r.isError) "工具返回错误：" + r.content.ifBlank { "（无详细信息）" } else r.content
            },
            onFailure = { e ->
                "工具调用失败：" + (e.message ?: "未知错误")
            }
        )
        AppLog.d("TOOL", "round $round: MCP tool $functionName result: chars=${text.length}, blank=${text.isBlank()}")
        return text
    }
}
