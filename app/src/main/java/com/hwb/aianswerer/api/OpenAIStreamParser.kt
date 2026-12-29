package com.hwb.aianswerer.api

import com.google.gson.JsonObject
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * SSE 流式响应的单个 chunk 数据类。
 * 用于解析 OpenAI 兼容 API 的 stream 模式下返回的 data: 行。
 */
internal data class ChatStreamChunk(
    val choices: List<StreamChoice>?
) {
    data class StreamChoice(
        val delta: StreamDelta?,
        val finish_reason: String?
    )
    data class StreamDelta(
        val content: String?,
        val reasoning_content: String? = null,
        val tool_calls: List<StreamToolCallDelta>? = null
    )
    data class StreamToolCallDelta(
        val index: Int,
        val id: String? = null,
        val function: StreamToolCallFunctionDelta? = null
    )
    data class StreamToolCallFunctionDelta(
        val name: String? = null,
        val arguments: String? = null
    )
}

/**
 * 流式读取结果：累积的文本内容 + 模型请求的工具调用列表。
 */
internal data class StreamResult(
    val content: String,
    val toolCalls: List<ParsedToolCall>
)

/**
 * 已解析的工具调用（跨 chunk 按 index 累积合并后的完整形态）。
 */
internal data class ParsedToolCall(
    val id: String,
    val name: String,
    val arguments: String
)

private class StreamToolCallAccumulator(
    var id: String? = null,
    var name: String? = null,
    val arguments: StringBuilder = StringBuilder()
)

/**
 * OpenAI SSE 流式解析、请求序列化与工具伪文本清洗工具集。
 */
internal object OpenAIStreamParser {

    private val NULL_FIELD_REGEX = Regex(""",\s*"[^"]+":\s*null""")

    /** 工具调用伪文本块（XML 风格，大小写不敏感，跨行匹配） */
    private val TOOL_CALL_BLOCK_REGEXES = listOf(
        Regex("""<tool_calls>\s*</tool_calls>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("""<tool_calls>.*?</tool_calls>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("""<tool_call>.*?</tool_call>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("""<invoke[^>]*>.*?</invoke>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("""<parameter[^>]*>.*?</parameter>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
    )

    /**
     * 构建 JSON POST 请求并剔除 null 字段（避免部分 API 将 `reasoning_effort:null` 误解为启用推理）。
     */
    fun buildStreamingJsonRequest(apiUrl: String, apiKey: String, payload: Any): Request {
        val requestJson = JsonUtil.gson.toJson(payload).replace(NULL_FIELD_REGEX, "")
        val requestBody = requestJson.toRequestBody("application/json; charset=utf-8".toMediaType())
        return Request.Builder()
            .url(apiUrl)
            .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
            .addHeader("Content-Type", "application/json")
            .post(requestBody)
            .build()
    }

    /**
     * 将流式/网络层 IOException 映射为用户可读的本地化错误文案。
     */
    fun mapStreamIoErrorMessage(msg: String): String = when {
        msg.contains("stream returned empty content") ->
            MyApplication.getString(R.string.error_api_empty_stream)
        msg.startsWith("HTTP") -> {
            val code = msg.removePrefix("HTTP ").split(" ").firstOrNull()?.toIntOrNull() ?: 0
            MyApplication.getString(R.string.error_api_http_status, code)
        }
        msg.contains("Unable to resolve host") || msg.contains("UnknownHost") ->
            MyApplication.getString(R.string.error_api_unknown_host)
        msg.contains("timeout") || msg.contains("timed out") ->
            MyApplication.getString(R.string.error_api_timeout)
        msg.contains("SSL") || msg.contains("certificate") ->
            MyApplication.getString(R.string.error_api_ssl)
        else -> MyApplication.getString(R.string.error_llm_unknown, msg)
    }

    /**
     * 防伪工具文本：模型在无 tools 参数请求中仍可能输出 <tool_calls> 格式伪文本（受历史工具消息影响）。
     * 剥离工具调用标记块（XML/JSON 两种风格），保留其余文本；无可用内容则返回空串（交由解析层按失败处理）。
     */
    fun sanitizeToolCallText(content: String): String {
        val trimmed = content.trim()
        if (!containsToolCallMarkers(trimmed)) return content
        var cleaned = trimmed
        TOOL_CALL_BLOCK_REGEXES.forEach { cleaned = cleaned.replace(it, "") }
        cleaned = cleaned
            .replace(Regex(""""tool_calls"\s*:\s*\[[^\]]*]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex(""""tool_call_id"\s*:\s*"[^"]*"""", RegexOption.IGNORE_CASE), "")
        return cleaned.trim()
    }

    /**
     * 判断内容是否含工具调用标记（伪 <tool_calls> 或 JSON 风格 "tool_calls" 字段）。
     */
    fun containsToolCallMarkers(content: String): Boolean {
        val trimmed = content.trim()
        return trimmed.contains("<tool_calls", ignoreCase = true) || trimmed.contains("</tool_calls>", ignoreCase = true) ||
            trimmed.contains("<invoke", ignoreCase = true) || trimmed.contains("</invoke>", ignoreCase = true) ||
            trimmed.contains("<tool_call>", ignoreCase = true) || trimmed.contains("<parameter", ignoreCase = true) ||
            trimmed.contains("tool_call_id", ignoreCase = true) || trimmed.contains("\"tool_calls\"", ignoreCase = true)
    }

    /**
     * 流式读取 SSE 响应，累积所有 delta.content、delta.reasoning_content 与 delta.tool_calls 后返回。
     * 协程取消时调用 call.cancel() 中断 HTTP 连接。
     */
    suspend fun awaitStreamContent(call: Call): StreamResult =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                AppLog.w("API", "stream cancelled by timeout")
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    AppLog.e("API", "stream onFailure: ${e.message}", e)
                    if (!cont.isCancelled) {
                        cont.resumeWithException(e)
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    AppLog.net("API", "stream onResponse code=${response.code}")
                    if (cont.isCancelled) {
                        response.close()
                        return
                    }
                    try {
                        response.use { resp ->
                            if (!resp.isSuccessful) {
                                cont.resumeWithException(IOException("HTTP ${resp.code} ${resp.message}"))
                                return
                            }
                            val body = resp.body
                                ?: run { cont.resumeWithException(IOException("empty body")); return }
                            val reader = body.charStream().buffered()
                            val answerBuilder = StringBuilder()
                            val reasonBuilder = StringBuilder()
                            val toolCallAccumulators = LinkedHashMap<Int, StreamToolCallAccumulator>()
                            var chunkCount = 0
                            var contentChunks = 0
                            var reasonChunks = 0
                            reader.useLines { lines ->
                                for (line in lines) {
                                    if (!line.startsWith("data: ")) continue
                                    val data = line.removePrefix("data: ").trim()
                                    if (data == "[DONE]") break
                                    try {
                                        val chunk = JsonUtil.gson.fromJson(data, ChatStreamChunk::class.java)
                                        chunk.choices?.firstOrNull()?.delta?.let { delta ->
                                            delta.content?.let { answerBuilder.append(it); contentChunks++ }
                                            delta.reasoning_content?.let { reasonBuilder.append(it); reasonChunks++ }
                                            delta.tool_calls?.forEach { tc ->
                                                val acc = toolCallAccumulators.getOrPut(tc.index) { StreamToolCallAccumulator() }
                                                if (acc.id == null && !tc.id.isNullOrBlank()) acc.id = tc.id
                                                val name = tc.function?.name
                                                if (acc.name == null && !name.isNullOrBlank()) acc.name = name
                                                val args = tc.function?.arguments
                                                if (!args.isNullOrBlank()) acc.arguments.append(args)
                                            }
                                        }
                                        chunkCount++
                                    } catch (_: Exception) {
                                        // 跳过无法解析的 chunk（如注释行或空白 data）
                                    }
                                }
                            }
                            // 优先用 content；为空且无 tool_calls 时，仅在 reasoning_content 含 JSON 结构时回退
                            var content = answerBuilder.toString()
                            if (content.isBlank() && reasonBuilder.isNotEmpty() && toolCallAccumulators.isEmpty()) {
                                val reason = reasonBuilder.toString()
                                if (reason.contains('{') || reason.contains('[')) {
                                    AppLog.d("API", "content empty, falling back to reasoning_content (${reason.length} chars, contains JSON)")
                                    content = reason
                                } else {
                                    AppLog.w("API", "content empty, reasoning_content is non-JSON text (${reason.length} chars) — skipping fallback")
                                }
                            }
                            val toolCalls = toolCallAccumulators.values
                                .filter { !it.id.isNullOrBlank() && !it.name.isNullOrBlank() && it.arguments.isNotEmpty() }
                                .map { ParsedToolCall(id = it.id!!, name = it.name!!, arguments = it.arguments.toString()) }
                            if (content.isBlank() && toolCalls.isEmpty()) {
                                AppLog.w("API", "stream returned empty content (parsed $contentChunks content + $reasonChunks reasoning from $chunkCount total chunks)")
                                cont.resumeWithException(IOException("stream returned empty content"))
                            } else {
                                AppLog.d("API", "stream completed: ${content.length} chars (content=$contentChunks chunks, reasoning=$reasonChunks chunks, tools=${toolCalls.size}, total=$chunkCount)")
                                cont.resume(StreamResult(content = content, toolCalls = toolCalls))
                            }
                        }
                    } catch (e: Exception) {
                        if (!cont.isCancelled) {
                            cont.resumeWithException(e)
                        }
                    }
                }
            })
            AppLog.d("API", "stream enqueue sent")
        }

    /**
     * 解析工具调用的 arguments（JSON 字符串），提取 query 参数。
     */
    fun parseToolQuery(arguments: String): String? {
        return try {
            val obj = JsonUtil.gson.fromJson(arguments, JsonObject::class.java)
            obj.get("query")?.takeIf { it.isJsonPrimitive }?.asString
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 工具查询参数防护：剔除控制字符并限制长度。
     */
    fun sanitizeToolQuery(query: String): String =
        query.replace(Regex("[\\x00-\\x1f\\x7f]"), "").take(256)

    /**
     * 将 OkHttp 异步 Call 转换为可取消的挂起函数（非流式，用于连通性与并发诊断）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Suppress("DEPRECATION") // Keep the cancellation handler compatible with coroutines 1.7.
    suspend fun awaitCancellable(call: Call): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                AppLog.w("API", "call cancelled by timeout")
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    AppLog.e("API", "onFailure: ${e.message}", e)
                    if (!cont.isCancelled) {
                        cont.resumeWithException(e)
                    } else {
                        AppLog.w("API", "onFailure but cont already cancelled, ignoring")
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    AppLog.net("API", "onResponse code=${response.code}")
                    if (!cont.isCancelled) {
                        cont.resume(response) { response.close() }
                    } else {
                        AppLog.w("API", "onResponse but cont already cancelled")
                        response.close()
                    }
                }
            })
            AppLog.d("API", "enqueue sent")
        }
}
