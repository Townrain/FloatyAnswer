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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

    private const val DEFAULT_TOOL_TIMEOUT_MS = 30_000L
    private const val MAX_PARALLEL_TOOL_CALLS = 4
    private const val MAX_REBUILD_TOOL_SNIPPET_CHARS = 8_000
    private const val MAX_REBUILD_CONTEXT_CHARS = 24_000

    private data class ExecutedToolCall(
        val toolCallId: String,
        val toolMessageContent: String,
        val rebuildContextEntry: String? = null,
        val isEmptyWebSearch: Boolean = false,
        val isUsefulMcpResult: Boolean = false
    )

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
     * - 模型返回 `tool_calls` 时按请求级快照执行联网搜索与外部 MCP 工具并回填 `role: tool`
     * - 单次工具执行受 [toolTimeoutMs] 约束，多工具调用受有限并发控制
     * - 搜索返回空内容且本轮无有效 MCP 结果时，剥离工具并用已收集的全部工具/搜索上下文强制作答
     * - 超过 [maxToolRounds] 且无正文时，同样携带全部已收集工具/搜索上下文重建无工具对话做最后一轮兜底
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
        webSearchActive: Boolean = false,
        mcpToolsByFunctionName: Map<String, McpToolExposure.ExposedMcpTool> = emptyMap(),
        toolTimeoutMs: Long = minOf(timeoutMs, DEFAULT_TOOL_TIMEOUT_MS),
        buildDirectAnswerMessages: (collectedToolContext: String) -> MutableList<M>,
        buildAssistantToolMessage: (content: String?, toolCalls: List<ToolCall>) -> M,
        buildToolResultMessage: (content: String, toolCallId: String) -> M,
        buildRequestPayload: (messages: List<M>, tools: List<ToolSpec>?) -> Any
    ): String {
        var messages = initialMessages
        var tools = initialTools
        var answerContent = ""
        var rounds = 0
        val toolContextBuilder = StringBuilder()
        var forceDirectAnswer = false

        while (true) {
            rounds++
            if (forceDirectAnswer && tools != null) {
                AppLog.w("API", "$logPrefix: search yielded no useful info, rebuilding clean conversation without tools")
                messages = buildDirectAnswerMessages(toolContextBuilder.toString().trim())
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
                                function = ToolCallFunction(
                                    name = it.name,
                                    arguments = it.arguments.ifBlank { "{}" }
                                )
                            )
                        }
                    )
                )

                val executedCalls = if (streamResult.toolCalls.size == 1) {
                    listOf(
                        executeSingleToolCall(
                            tc = streamResult.toolCalls.first(),
                            round = rounds,
                            webSearchActive = webSearchActive,
                            fallbackQuery = fallbackQuery,
                            mcpToolsByFunctionName = mcpToolsByFunctionName,
                            toolTimeoutMs = toolTimeoutMs
                        )
                    )
                } else {
                    val semaphore = Semaphore(MAX_PARALLEL_TOOL_CALLS)
                    coroutineScope {
                        streamResult.toolCalls.map { tc ->
                            async {
                                semaphore.withPermit {
                                    executeSingleToolCall(
                                        tc = tc,
                                        round = rounds,
                                        webSearchActive = webSearchActive,
                                        fallbackQuery = fallbackQuery,
                                        mcpToolsByFunctionName = mcpToolsByFunctionName,
                                        toolTimeoutMs = toolTimeoutMs
                                    )
                                }
                            }
                        }.awaitAll()
                    }
                }

                for (executed in executedCalls) {
                    messages.add(buildToolResultMessage(executed.toolMessageContent, executed.toolCallId))
                    executed.rebuildContextEntry?.let { entry ->
                        appendBoundedRebuildContext(toolContextBuilder, entry)
                    }
                }

                val hadEmptyWebSearch = executedCalls.any { it.isEmptyWebSearch }
                val hadUsefulMcp = executedCalls.any { it.isUsefulMcpResult }
                if (hadEmptyWebSearch && !hadUsefulMcp) {
                    forceDirectAnswer = true
                }
                continue
            }

            if (streamResult.toolCalls.isNotEmpty() && rounds > maxToolRounds) {
                AppLog.w("API", "$logPrefix tool loop capped after $maxToolRounds rounds, forcing answer from remaining content (len=${streamResult.content.length})")
                if (streamResult.content.isBlank() && tools != null) {
                    AppLog.w("API", "$logPrefix tool loop capped with empty content, rebuilding clean conversation without tools")
                    messages = buildDirectAnswerMessages(toolContextBuilder.toString().trim())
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

    private suspend fun executeSingleToolCall(
        tc: ParsedToolCall,
        round: Int,
        webSearchActive: Boolean,
        fallbackQuery: String?,
        mcpToolsByFunctionName: Map<String, McpToolExposure.ExposedMcpTool>,
        toolTimeoutMs: Long
    ): ExecutedToolCall {
        if (tc.name == WebSearchToolExecutor.TOOL_NAME) {
            if (!webSearchActive) {
                AppLog.w("TOOL", "round $round: model called web_search while web search is disabled")
                return ExecutedToolCall(
                    toolCallId = tc.id,
                    toolMessageContent = "工具 web_search 当前未启用，请勿调用 web_search；如需外部信息请使用已提供的工具，否则直接作答。"
                )
            }
            val parsed = OpenAIStreamParser.parseToolQuery(tc.arguments)
            val rawQuery = parsed ?: fallbackQuery.orEmpty()
            val query = OpenAIStreamParser.sanitizeToolQuery(rawQuery)
            AppLog.d(
                "TOOL",
                "round $round: executing ${tc.name}: argsParsed=${parsed != null}, fallbackToQuestion=${parsed == null && !fallbackQuery.isNullOrBlank()}, queryLen=${query.length}"
            )
            val searchResult = if (query.isNotBlank()) {
                try {
                    withTimeout(toolTimeoutMs) { WebSearchToolExecutor.execute(query, 2) }
                } catch (e: TimeoutCancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                    AppLog.w("TOOL", "round $round: web_search timed out after ${toolTimeoutMs}ms")
                    ""
                }
            } else ""
            AppLog.d("TOOL", "round $round: tool result: chars=${searchResult.length}, blank=${searchResult.isBlank()}")
            return ExecutedToolCall(
                toolCallId = tc.id,
                toolMessageContent = searchResult.ifBlank { "（无搜索结果）" },
                rebuildContextEntry = searchResult.takeIf { it.isNotBlank() },
                isEmptyWebSearch = searchResult.isBlank()
            )
        }
        return executeMcpToolCall(tc, round, mcpToolsByFunctionName, toolTimeoutMs)
    }

    /**
     * 执行模型请求的 MCP 工具调用：
     * 直接从单次请求级快照 [mcpToolsByFunctionName] 还原 (Server, Tool)，
     * 再经 [McpRegistry.client] 带单次超时调用 tools/call，并统一整理为回填文本与重建上下文。
     */
    private suspend fun executeMcpToolCall(
        tc: ParsedToolCall,
        round: Int,
        mcpToolsByFunctionName: Map<String, McpToolExposure.ExposedMcpTool>,
        toolTimeoutMs: Long
    ): ExecutedToolCall {
        val exposed = mcpToolsByFunctionName[tc.name]
        if (exposed == null) {
            AppLog.w("TOOL", "round $round: unknown tool '${tc.name}' requested by model")
            return ExecutedToolCall(
                toolCallId = tc.id,
                toolMessageContent = "未知工具：${tc.name}（当前未启用或不存在）"
            )
        }
        if (!McpRegistry.isClientReady()) {
            AppLog.w("TOOL", "round $round: MCP client not ready for '${tc.name}'")
            return ExecutedToolCall(
                toolCallId = tc.id,
                toolMessageContent = "MCP 客户端未就绪，无法调用工具 ${tc.name}"
            )
        }
        val args = tc.arguments.trim().ifBlank { "{}" }
        AppLog.d(
            "TOOL",
            "round $round: executing MCP tool ${tc.name} -> server='${exposed.server.name}', tool='${exposed.tool.name}', argsLen=${args.length}"
        )
        val result = try {
            withTimeout(toolTimeoutMs) {
                McpRegistry.client.callTool(exposed.server, exposed.tool.name, args)
            }
        } catch (e: TimeoutCancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            AppLog.w("TOOL", "round $round: MCP tool ${tc.name} timed out after ${toolTimeoutMs}ms")
            Result.failure(IllegalStateException("工具调用超时（${(toolTimeoutMs / 1000L).coerceAtLeast(1L)}s）"))
        }
        val mcpSuccess = result.getOrNull()
        val isUseful = mcpSuccess != null && !mcpSuccess.isError && mcpSuccess.content.isNotBlank()
        val text = result.fold(
            onSuccess = { r ->
                if (r.isError) "工具返回错误：" + r.content.ifBlank { "（无详细信息）" } else r.content
            },
            onFailure = { e ->
                "工具调用失败：" + (e.message ?: "未知错误")
            }
        )
        val rebuildEntry = if (isUseful) {
            "【MCP 工具 ${exposed.server.name} / ${exposed.tool.name}】\n" +
                mcpSuccess!!.content.take(MAX_REBUILD_TOOL_SNIPPET_CHARS)
        } else {
            null
        }
        AppLog.d("TOOL", "round $round: MCP tool ${tc.name} result: chars=${text.length}, blank=${text.isBlank()}, useful=$isUseful")
        return ExecutedToolCall(
            toolCallId = tc.id,
            toolMessageContent = text.ifBlank { "（工具无返回内容）" },
            rebuildContextEntry = rebuildEntry,
            isUsefulMcpResult = isUseful
        )
    }

    private fun appendBoundedRebuildContext(builder: StringBuilder, entry: String) {
        val remaining = MAX_REBUILD_CONTEXT_CHARS - builder.length
        if (remaining <= 0) return
        if (builder.isNotEmpty() && remaining > 1) {
            builder.append('\n')
        }
        val budget = MAX_REBUILD_CONTEXT_CHARS - builder.length
        if (budget > 0) {
            builder.append(entry.take(budget))
        }
    }
}
