package com.hwb.aianswerer.api.search

import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

private val gson = JsonUtil.gson
internal val searchJsonMediaType = "application/json; charset=utf-8".toMediaType()
internal const val EXA_MCP_PROTOCOL_VERSION = "2025-03-26"
internal const val LOCAL_SEARCH_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/**
 * 鉴权 API 搜索专用共享客户端：禁用 HTTP/SSL 重定向，防止 API Key / Basic Auth 凭据经重定向转发。
 */
internal val searchApiClient: OkHttpClient = OkHttpClient.Builder()
    .callTimeout(20, TimeUnit.SECONDS)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

/**
 * 免凭据本地网页搜索客户端（Google/Bing/Baidu HTML 抓取，不携带任何认证头，允许域名/区域重定向）。
 */
internal val localHtmlClient: OkHttpClient = OkHttpClient.Builder()
    .callTimeout(20, TimeUnit.SECONDS)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

/** 解析 MCP JSON-RPC 响应体：纯 JSON 或 SSE 流（取最后一条带 id 的 JSON-RPC 响应，忽略无 id 通知） */
internal fun parseMcpJsonRpcBody(body: String): com.google.gson.JsonObject? {
    val trimmed = body.trimStart()
    return if (trimmed.startsWith("{")) {
        try { gson.fromJson(trimmed, com.google.gson.JsonObject::class.java) } catch (_: Exception) { null }
    } else {
        trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.startsWith("{") }
            .mapNotNull { runCatching { gson.fromJson(it, com.google.gson.JsonObject::class.java) }.getOrNull() }
            .filter { it.has("id") }
            .lastOrNull()
    }
}

private suspend fun httpGetJson(url: String, vararg headers: Pair<String, String>): com.google.gson.JsonObject? =
    withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(url).get()
            for ((k, v) in headers) builder.addHeader(k, v)
            val resp = searchApiClient.newCall(builder.build()).execute()
            resp.use { r ->
                if (!r.isSuccessful) { AppLog.w("WebSearch: HTTP ${r.code}"); return@withContext null }
                gson.fromJson(r.body?.string(), com.google.gson.JsonObject::class.java)
            }
        } catch (e: Exception) { AppLog.e("WebSearch: GET failed", e); null }
    }

private suspend fun httpPostJson(url: String, body: String, vararg headers: Pair<String, String>): com.google.gson.JsonObject? =
    withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(url).post(body.toRequestBody(searchJsonMediaType))
            for ((k, v) in headers) builder.addHeader(k, v)
            val resp = searchApiClient.newCall(builder.build()).execute()
            resp.use { r ->
                if (!r.isSuccessful) { AppLog.w("WebSearch: HTTP ${r.code}"); return@withContext null }
                gson.fromJson(r.body?.string(), com.google.gson.JsonObject::class.java)
            }
        } catch (e: Exception) { AppLog.e("WebSearch: POST failed", e); null }
    }

private suspend fun httpGetString(url: String, vararg headers: Pair<String, String>): String? =
    withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(url).get()
            for ((k, v) in headers) builder.addHeader(k, v)
            val resp = localHtmlClient.newCall(builder.build()).execute()
            resp.use { r ->
                if (!r.isSuccessful) { AppLog.w("WebSearch: HTTP ${r.code}"); return@withContext null }
                r.body?.string()
            }
        } catch (e: Exception) { AppLog.e("WebSearch: GET html failed", e); null }
    }

// ══════════════════════════════════════════════════════════════════════════
class TavilySearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        if (apiKey.isBlank()) return emptyList()
        val body = gson.toJson(mapOf("query" to query, "max_results" to maxResults))
        val json = httpPostJson("$apiHost/search", body, "Authorization" to "Bearer $apiKey", "Content-Type" to "application/json") ?: return emptyList()
        val arr = json.getAsJsonArray("results") ?: return emptyList()
        return arr.map { r -> val o = r.asJsonObject; WebSearchResult(o.get("title")?.asString.orEmpty(), o.get("url")?.asString.orEmpty(), o.get("content")?.asString.orEmpty()) }
    }
}

class ZhipuSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        if (apiKey.isBlank()) return emptyList()
        val body = gson.toJson(mapOf("search_query" to query, "search_engine" to "search_std", "search_intent" to false))
        val json = httpPostJson(apiHost, body, "Authorization" to "Bearer $apiKey", "Content-Type" to "application/json") ?: return emptyList()
        val arr = json.getAsJsonArray("search_result") ?: return emptyList()
        return arr.take(maxResults).map { r -> val o = r.asJsonObject; WebSearchResult(o.get("title")?.asString.orEmpty(), o.get("link")?.asString.orEmpty(), o.get("content")?.asString.orEmpty()) }
    }
}

class BochaSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        if (apiKey.isBlank()) return emptyList()
        val body = gson.toJson(mapOf("query" to query, "count" to maxResults, "summary" to true, "page" to 1))
        val json = httpPostJson("$apiHost/v1/web-search", body, "Authorization" to "Bearer $apiKey", "Content-Type" to "application/json") ?: return emptyList()
        if (json.get("code")?.asInt != 200) return emptyList()
        val pages = json.getAsJsonObject("data")?.getAsJsonArray("value") ?: return emptyList()
        return pages.map { p -> val o = p.asJsonObject; WebSearchResult(o.get("name")?.asString.orEmpty(), o.get("url")?.asString.orEmpty(), o.get("summary")?.asString ?: o.get("snippet")?.asString.orEmpty()) }
    }
}

class ExaSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        if (apiKey.isBlank()) return emptyList()
        val body = gson.toJson(mapOf("query" to query, "numResults" to maxResults, "contents" to mapOf("text" to true)))
        val json = httpPostJson("$apiHost/search", body, "x-api-key" to apiKey, "Content-Type" to "application/json") ?: return emptyList()
        val arr = json.getAsJsonArray("results") ?: return emptyList()
        return arr.map { r -> val o = r.asJsonObject; WebSearchResult(o.get("title")?.asString.orEmpty(), o.get("url")?.asString.orEmpty(), o.get("text")?.asString.orEmpty()) }
    }
}

class QueritSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        if (apiKey.isBlank()) return emptyList()
        val body = gson.toJson(mapOf("query" to query, "count" to maxResults))
        val json = httpPostJson("$apiHost/v1/search", body, "Authorization" to "Bearer $apiKey", "Content-Type" to "application/json") ?: return emptyList()
        if (json.get("error_code")?.asInt != 200) return emptyList()
        val arr = json.getAsJsonObject("results")?.getAsJsonArray("result") ?: return emptyList()
        return arr.map { r -> val o = r.asJsonObject; WebSearchResult(o.get("title")?.asString.orEmpty(), o.get("url")?.asString.orEmpty(), o.get("snippet")?.asString.orEmpty()) }
    }
}

/** 搜索结果摘要上限：避免超长正文撑爆模型上下文 */
internal const val MAX_WEB_SEARCH_SNIPPET_CHARS = 1000

internal fun capSearchSnippet(text: String, max: Int = MAX_WEB_SEARCH_SNIPPET_CHARS): String {
    if (text.length <= max) return text
    // 不在代理对中间截断，避免产生孤立的高代理项
    var cut = max.coerceAtLeast(0)
    if (cut > 0 && Character.isHighSurrogate(text[cut - 1])) cut -= 1
    return text.take(cut).trimEnd() + "…"
}

/** 安全读取 JSON 字符串字段：缺失、JsonNull 或非基本类型一律返回空串 */
internal fun com.google.gson.JsonObject.optStringField(key: String): String {
    val el = get(key) ?: return ""
    return if (el.isJsonPrimitive) el.asString else ""
}

/** 安全读取 JSON 对象字段：缺失、JsonNull 或类型不符一律返回 null（避免 Gson unchecked checkcast 抛 ClassCastException） */
internal fun com.google.gson.JsonObject.optObjectField(key: String): com.google.gson.JsonObject? =
    get(key)?.takeIf { it.isJsonObject }?.asJsonObject

/** 安全读取 JSON 数组字段：缺失、JsonNull 或类型不符一律返回 null */
internal fun com.google.gson.JsonObject.optArrayField(key: String): com.google.gson.JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

/**
 * 读取错误字段的可读文案：字符串直接返回；对象优先取 message，缺失或非字符串时回退原始 JSON 文本；
 * 数组等其他类型同样回退原始 JSON 文本；字段缺失、JsonNull 或空对象/空数组返回空串。
 */
internal fun com.google.gson.JsonObject.optErrorText(key: String = "error"): String {
    val el = get(key) ?: return ""
    if (el.isJsonNull) return ""
    if (el.isJsonPrimitive) return el.asString
    if (el.isJsonObject) {
        el.asJsonObject.optStringField("message").takeIf { it.isNotBlank() }?.let { return it }
        if (el.asJsonObject.size() == 0) return ""
    }
    if (el.isJsonArray && el.asJsonArray.size() == 0) return ""
    return el.toString()
}

/** Firecrawl 业务失败判定：仅当 success 字段明确为布尔 false 时视为失败，忽略非布尔值 */
internal fun com.google.gson.JsonObject.isExplicitSuccessFalse(): Boolean {
    val el = get("success") ?: return false
    return el.isJsonPrimitive && el.asJsonPrimitive.isBoolean && !el.asBoolean
}

/** 按 Unicode 码点截断，避免把代理对拆成半个字符 */
internal fun truncateToCodePoints(text: String, maxCodePoints: Int): String {
    if (maxCodePoints <= 0 || text.isEmpty()) return ""
    val count = text.codePointCount(0, text.length)
    if (count <= maxCodePoints) return text
    return text.substring(0, text.offsetByCodePoints(0, maxCodePoints))
}

/**
 * Firecrawl 搜索：POST {host}/v2/search，返回 data.web[]（title / url / description 或 markdown）。
 * 默认不附带 scrapeOptions，避免逐页渲染整页 Markdown 拖慢悬浮窗答题、额外消耗抓取额度与引入导航栏噪音。
 */
class FirecrawlSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return emptyList()
        if (config.requiresApiKeyForCurrentHost() && apiKey.isBlank()) {
            AppLog.w("Firecrawl", "search skipped: API key required for official Firecrawl endpoint")
            return emptyList()
        }
        val limit = maxResults.coerceIn(1, MAX_RESULTS)
        val body = gson.toJson(
            mapOf(
                "query" to truncateToCodePoints(trimmedQuery, MAX_QUERY_CHARS),
                "limit" to limit
            )
        )
        val headers = mutableListOf<Pair<String, String>>()
        if (apiKey.isNotBlank()) headers.add("Authorization" to "Bearer ${apiKey.trim()}")
        headers.add("Content-Type" to "application/json")
        val json = httpPostJson("$apiHost/v2/search", body, *headers.toTypedArray()) ?: return emptyList()
        if (json.isExplicitSuccessFalse()) {
            AppLog.w("Firecrawl", "search failed: ${json.optErrorText("error").ifBlank { "Firecrawl 返回错误" }}")
            return emptyList()
        }
        val arr = json.optObjectField("data")?.optArrayField("web") ?: return emptyList()
        return arr.asSequence()
            .mapNotNull { r ->
                if (!r.isJsonObject) return@mapNotNull null
                val o = r.asJsonObject
                val title = o.optStringField("title").trim()
                val description = o.optStringField("description").trim()
                val markdown = o.optStringField("markdown").trim()
                WebSearchResult(
                    title = title,
                    url = o.optStringField("url").trim(),
                    snippet = capSearchSnippet(description.ifEmpty { markdown })
                )
            }
            .take(limit)
            .toList()
    }

    companion object {
        /** Firecrawl /v2/search 的查询字符上限与 limit 上限 */
        const val MAX_QUERY_CHARS = 500
        const val MAX_RESULTS = 100
    }
}

/** DeepSeek 官方搜索：POST {host}/v1/tools/search，返回 results[]（title / url / content / summary / snippet） */
class DeepSeekSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        if (apiKey.isBlank()) return emptyList()
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return emptyList()
        val limit = maxResults.coerceIn(1, MAX_RESULTS)
        val body = gson.toJson(
            mapOf(
                "query" to truncateToCodePoints(trimmedQuery, MAX_QUERY_CHARS),
                "count" to limit
            )
        )
        val json = httpPostJson(
            "$apiHost/v1/tools/search",
            body,
            "Authorization" to "Bearer ${apiKey.trim()}",
            "Accept" to "application/json",
            "Content-Type" to "application/json"
        ) ?: return emptyList()
        val error = json.get("error")
        if (error != null && !error.isJsonNull) {
            AppLog.w("DeepSeekSearch", "search failed: ${json.optErrorText("error").ifBlank { "DeepSeek 搜索返回错误" }}")
            return emptyList()
        }
        val arr = json.optArrayField("results") ?: return emptyList()
        return arr.asSequence()
            .mapNotNull { r ->
                if (!r.isJsonObject) return@mapNotNull null
                val o = r.asJsonObject
                // summary 是面向模型的长摘要，snippet 是短摘要；优先 content → summary → snippet
                val snippet = o.optStringField("content").trim()
                    .ifEmpty { o.optStringField("summary").trim() }
                    .ifEmpty { o.optStringField("snippet").trim() }
                WebSearchResult(
                    title = o.optStringField("title").trim(),
                    url = o.optStringField("url").trim(),
                    snippet = capSearchSnippet(snippet)
                )
            }
            .take(limit)
            .toList()
    }

    companion object {
        /** DeepSeek Search API 单次查询长度与结果数上限 */
        const val MAX_QUERY_CHARS = 128
        const val MAX_RESULTS = 50
    }
}

class SearXNGSProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        val url = "$apiHost/search?q=${java.net.URLEncoder.encode(query, "UTF-8")}&format=json&language=auto"
        val headers = mutableListOf<Pair<String, String>>()
        if (config.basicAuthUsername.isNotBlank()) {
            headers.add("Authorization" to Credentials.basic(config.basicAuthUsername, config.basicAuthPassword, Charsets.UTF_8))
        }
        val json = httpGetJson(url, *headers.toTypedArray()) ?: return emptyList()
        val arr = json.getAsJsonArray("results") ?: return emptyList()
        return arr.take(maxResults).map { r -> val o = r.asJsonObject; WebSearchResult(o.get("title")?.asString.orEmpty(), o.get("url")?.asString.orEmpty(), o.get("content")?.asString ?: o.get("snippet")?.asString.orEmpty()) }
    }
}

class ExaMCPSearchProvider(config: LocalWebSearchConfig) : BaseWebSearchProvider(config) {
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        try {
            // MCP 会话握手：initialize 获取 Mcp-Session-Id（无状态服务器返回 null 亦可继续）
            val sessionId = mcpInitialize()
            val params = com.google.gson.JsonObject().apply {
                addProperty("name", "web_search")
                add("arguments", com.google.gson.JsonObject().apply {
                    addProperty("query", query)
                    addProperty("numResults", maxResults)
                })
            }
            val json = mcpRequest("tools/call", params, sessionId) ?: return emptyList()
            val result = json.getAsJsonObject("result") ?: run {
                AppLog.w("ExaMCP", "tools/call missing result: $json")
                return emptyList()
            }
            if (result.get("isError")?.asBoolean == true) {
                AppLog.w("ExaMCP", "tools/call isError: $result")
                return emptyList()
            }
            val content = result.getAsJsonArray("content") ?: return emptyList()
            return content.flatMap { elem ->
                val obj = elem.asJsonObject
                when (obj.get("type")?.asString) {
                    "text" -> parseTextResults(obj.get("text")?.asString ?: "")
                    else -> emptyList()
                }
            }.take(maxResults)
        } catch (e: Exception) {
            AppLog.e("ExaMCP", "search failed", e)
            return emptyList()
        }
    }

    /** MCP initialize 握手，返回服务器下发的会话 ID（无状态服务器返回 null 亦可继续） */
    private suspend fun mcpInitialize(): String? {
        val params = com.google.gson.JsonObject().apply {
            addProperty("protocolVersion", MCP_PROTOCOL_VERSION)
            add("capabilities", com.google.gson.JsonObject())
            add("clientInfo", com.google.gson.JsonObject().apply {
                addProperty("name", "FloatyAnswer")
                addProperty("version", "1.0")
            })
        }
        val resp = mcpRawRequest("initialize", params, null) ?: return null
        val err = resp.body.get("error")?.asJsonObject
        if (err != null) {
            AppLog.w("ExaMCP", "initialize error: ${err.get("message")?.asString ?: err}")
            return null
        }
        AppLog.d("ExaMCP", "initialize ok: ${resp.body.getAsJsonObject("result")}, session=${resp.sessionId ?: "(stateless)"}")
        return resp.sessionId
    }

    /** MCP JSON-RPC 请求（JSON / SSE 响应均可），返回响应体 */
    private suspend fun mcpRequest(method: String, params: com.google.gson.JsonObject?, sessionId: String?): com.google.gson.JsonObject? =
        mcpRawRequest(method, params, sessionId)?.body

    private data class McpRawResponse(val body: com.google.gson.JsonObject, val sessionId: String?)

    /** 发送 MCP JSON-RPC POST；支持 application/json 与 text/event-stream 两种传输 */
    private suspend fun mcpRawRequest(method: String, params: com.google.gson.JsonObject?, sessionId: String?): McpRawResponse? =
        withContext(Dispatchers.IO) {
            try {
                val rpc = com.google.gson.JsonObject().apply {
                    addProperty("jsonrpc", "2.0")
                    addProperty("id", System.nanoTime())
                    addProperty("method", method)
                    if (params != null) add("params", params)
                }
                val builder = Request.Builder()
                    .url(apiHost)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "application/json, text/event-stream")
                    .addHeader("MCP-Protocol-Version", EXA_MCP_PROTOCOL_VERSION)
                    .post(rpc.toString().toRequestBody(searchJsonMediaType))
                if (!apiKey.isBlank()) builder.addHeader("Authorization", "Bearer $apiKey")
                if (!sessionId.isNullOrBlank()) builder.addHeader("Mcp-Session-Id", sessionId)
                val resp = searchApiClient.newCall(builder.build()).execute()
                resp.use { r ->
                    if (!r.isSuccessful) { AppLog.w("ExaMCP: HTTP ${r.code}"); return@withContext null }
                    val newSession = r.header("Mcp-Session-Id")
                    val body = r.body?.string() ?: return@withContext null
                    val json = parseMcpJsonRpcBody(body) ?: run {
                        AppLog.w("ExaMCP: unparseable body (${body.take(200)})")
                        return@withContext null
                    }
                    McpRawResponse(json, newSession)
                }
            } catch (e: Exception) {
                AppLog.e("ExaMCP: POST failed", e)
                null
            }
        }

    private fun parseTextResults(text: String): List<WebSearchResult> {
        return try {
            val obj = gson.fromJson(text, com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("results") ?: return emptyList()
            arr.map { r ->
                val o = r.asJsonObject
                WebSearchResult(
                    o.get("title")?.asString.orEmpty(),
                    o.get("url")?.asString.orEmpty(),
                    o.get("text")?.asString ?: o.get("snippet")?.asString.orEmpty()
                )
            }
        } catch (_: Exception) {
            if (text.isNotBlank()) listOf(WebSearchResult("ExaMCP", "", text.take(500)))
            else emptyList()
        }
    }

    companion object {
        private const val MCP_PROTOCOL_VERSION = EXA_MCP_PROTOCOL_VERSION
    }
}

abstract class LocalSearchProvider(private val cfg: LocalWebSearchConfig) : BaseWebSearchProvider(cfg) {
    protected abstract fun parseResults(html: String, maxResults: Int): List<WebSearchResult>
    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> {
        val url = cfg.url.replace("%s", java.net.URLEncoder.encode(query, "UTF-8"))
        val html = httpGetString(url, "User-Agent" to LOCAL_SEARCH_USER_AGENT) ?: return emptyList()
        return parseResults(html, maxResults)
    }
}

class LocalGoogleSearchProvider(config: LocalWebSearchConfig) : LocalSearchProvider(config) {
    override fun parseResults(html: String, maxResults: Int): List<WebSearchResult> {
        val results = mutableListOf<WebSearchResult>()
        val blockRegex = Regex("""<a\s+href="(https?://[^"]+)"[^>]*>\s*<h3[^>]*>([^<]+)</h3>""", RegexOption.IGNORE_CASE)
        blockRegex.findAll(html).take(maxResults).forEach { m -> results.add(WebSearchResult(m.groupValues[2].trim(), m.groupValues[1], "")) }
        if (results.isEmpty()) {
            val simpleRegex = Regex("""<a\s+href="(https?://[^"]+)"[^>]*>([^<]{10,200})</a>""")
            simpleRegex.findAll(html).take(maxResults).forEach { m ->
                if (!m.groupValues[1].contains("google") && m.groupValues[1].startsWith("http"))
                    results.add(WebSearchResult(m.groupValues[2].trim(), m.groupValues[1], ""))
            }
        }
        return results
    }
}

class LocalBingSearchProvider(config: LocalWebSearchConfig) : LocalSearchProvider(config) {
    override fun parseResults(html: String, maxResults: Int): List<WebSearchResult> {
        val results = mutableListOf<WebSearchResult>()
        val regex = Regex("""<li\s+class="b_algo"[^>]*>.*?<a\s+href="(https?://[^"]+)"[^>]*>(.*?)</a>""", RegexOption.IGNORE_CASE)
        regex.findAll(html).take(maxResults).forEach { m -> results.add(WebSearchResult(m.groupValues[2].replace(Regex("<[^>]+>"), "").trim(), m.groupValues[1], "")) }
        return results
    }
}

class LocalBaiduSearchProvider(config: LocalWebSearchConfig) : LocalSearchProvider(config) {
    override fun parseResults(html: String, maxResults: Int): List<WebSearchResult> {
        val results = mutableListOf<WebSearchResult>()
        val regex = Regex("""<h3[^>]*>\s*<a\s+href="(https?://[^"]+)"[^>]*>(.+?)</a>""", RegexOption.IGNORE_CASE)
        regex.findAll(html).take(maxResults).forEach { m ->
            var title = m.groupValues[2].replace(Regex("<[^>]+>"), "").replace(Regex("</?em>"), "").trim()
            val url = m.groupValues[1]
            if (!url.contains("baidu.com/cb.php") && !url.contains("baidu.com/link")) results.add(WebSearchResult(title, url, ""))
        }
        return results
    }
}
