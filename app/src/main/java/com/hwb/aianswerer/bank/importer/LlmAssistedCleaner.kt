package com.hwb.aianswerer.bank.importer

import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.utils.AppLog
import java.io.ByteArrayInputStream

/**
 * AI 辅助清洗结果（供导入页先预览确认，再由用户决定是否落库）。
 */
data class LlmCleanResult(
    val questions: List<BankQuestion>,
    val totalChunks: Int,
    val failedChunks: Int,
    val warnings: List<String> = emptyList()
)

/**
 * 非标准文本 AI 辅助清洗器：
 * 将排版混乱的 PDF/Word/网页复制题库按段落切片，经由现有主模型（[OpenAIClient.completeRawText]）
 * 转为 Shiroha 标准 JSON，再交由 [ShirohaJsonImporter] 解析并去重汇总供用户预览确认。
 */
class LlmAssistedCleaner(
    private val completeChunk: suspend (systemPrompt: String, userPrompt: String) -> Result<String> = { sys, user ->
        OpenAIClient.getInstance().completeRawText(sys, user, temperature = 0.0, maxTokens = 4096)
    },
    private val maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS,
    private val maxChunks: Int = DEFAULT_MAX_CHUNKS
) {

    suspend fun cleanText(
        bankId: String,
        rawText: String,
        onProgress: ((completedChunks: Int, totalChunks: Int) -> Unit)? = null
    ): LlmCleanResult {
        val split = splitIntoChunksWithStatus(rawText, maxChunkChars, maxChunks)
        val chunks = split.chunks
        if (chunks.isEmpty()) {
            return LlmCleanResult(emptyList(), totalChunks = 0, failedChunks = 0, warnings = listOf("输入文本为空"))
        }

        val warnings = mutableListOf<String>()
        if (split.truncated) {
            warnings.add("文本超出单次清洗上限，仅处理前 $maxChunks 段（末尾剩余内容未包含）")
        }

        val allQuestions = mutableListOf<BankQuestion>()
        var failedChunks = 0

        chunks.forEachIndexed { idx, chunk ->
            val userPrompt = "请将以下原始题库文本整理为标准 JSON：\n\n$chunk"
            val resp = completeChunk(SYSTEM_PROMPT, userPrompt)
            resp.fold(
                onSuccess = { content ->
                    val jsonPayload = extractJsonPayload(content)
                    if (jsonPayload.isNullOrBlank()) {
                        failedChunks++
                        warnings.add("第 ${idx + 1} 段未返回有效 JSON")
                    } else {
                        val parsed = ShirohaJsonImporter.parseAll(
                            bankId = bankId,
                            fileName = "chunk_${idx + 1}.json",
                            openStream = { ByteArrayInputStream(jsonPayload.toByteArray(Charsets.UTF_8)) }
                        )
                        allQuestions.addAll(parsed.questions)
                    }
                },
                onFailure = { err ->
                    failedChunks++
                    AppLog.w("LlmCleaner", "chunk ${idx + 1} failed: ${err.message}")
                    warnings.add("第 ${idx + 1} 段清洗失败：${err.message ?: "请求异常"}")
                }
            )
            onProgress?.invoke(idx + 1, chunks.size)
        }

        val deduped = allQuestions.distinctBy { it.contentHash }
        return LlmCleanResult(
            questions = deduped,
            totalChunks = chunks.size,
            failedChunks = failedChunks,
            warnings = warnings
        )
    }

    companion object {
        const val DEFAULT_MAX_CHUNK_CHARS = 3000
        const val DEFAULT_MAX_CHUNKS = 20

        private val THINK_BLOCK_REGEX = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
        private val CODE_FENCE_REGEX = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE)

        val SYSTEM_PROMPT: String = """
你是题库结构化清洗助手。请将用户提供的非标准纯文本题库整理为严格合法的 Shiroha 标准 JSON。
输出格式必须为 JSON 对象，禁止输出任何解释或 Markdown 围栏：
{
  "questions": [
    {
      "type": "single | multiple | judge | blank | short",
      "question": "完整题干（去除开头题号，保留填空下划线或括号）",
      "options": [{"key": "A", "text": "选项内容"}],
      "answer": ["B"],
      "blankAnswers": [],
      "analysis": "解析文本（无则留空）",
      "category": "分类（无则留空）"
    }
  ]
}
规则：
1. 严格忠实原文，禁止编造原文中不存在的题目或答案；无答案的残缺条目请跳过。
2. 选择题 options 仅保留 A-H 字母和正文；answer 数组只放正确选项字母（如 ["A","C"]）。
3. 判断题 answer 统一写 ["正确"] 或 ["错误"]；填空题每空作为 answer 数组一项。
        """.trimIndent()

        internal data class ChunkSplitResult(
            val chunks: List<String>,
            val truncated: Boolean
        )

        /**
         * 按空行/换行边界切分长文本，尽量避免在单道题目中间截断。
         */
        internal fun splitIntoChunks(rawText: String, maxChunkChars: Int, maxChunks: Int): List<String> =
            splitIntoChunksWithStatus(rawText, maxChunkChars, maxChunks).chunks

        internal fun splitIntoChunksWithStatus(rawText: String, maxChunkChars: Int, maxChunks: Int): ChunkSplitResult {
            val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (normalized.isEmpty()) return ChunkSplitResult(emptyList(), truncated = false)
            if (normalized.length <= maxChunkChars) return ChunkSplitResult(listOf(normalized), truncated = false)

            val chunks = mutableListOf<String>()
            val current = StringBuilder()
            val paragraphs = normalized.split(Regex("""\n{2,}"""))
            var truncated = false

            fun flush() {
                val s = current.toString().trim()
                if (s.isNotEmpty()) {
                    if (chunks.size < maxChunks) {
                        chunks.add(s)
                    } else {
                        truncated = true
                    }
                }
                current.setLength(0)
            }

            for (para in paragraphs) {
                val trimmedPara = para.trim()
                if (trimmedPara.isEmpty()) continue
                if (chunks.size >= maxChunks) {
                    truncated = true
                    break
                }
                if (current.length + trimmedPara.length + 2 <= maxChunkChars) {
                    if (current.isNotEmpty()) current.append("\n\n")
                    current.append(trimmedPara)
                } else if (trimmedPara.length <= maxChunkChars) {
                    flush()
                    if (chunks.size >= maxChunks) {
                        truncated = true
                        break
                    }
                    current.append(trimmedPara)
                } else {
                    // 单段超长，退回按单行切分
                    for (line in trimmedPara.lineSequence()) {
                        val l = line.trimEnd()
                        if (l.isEmpty()) continue
                        if (chunks.size >= maxChunks) {
                            truncated = true
                            break
                        }
                        if (current.length + l.length + 1 > maxChunkChars && current.isNotEmpty()) {
                            flush()
                            if (chunks.size >= maxChunks) {
                                truncated = true
                                break
                            }
                        }
                        if (l.length > maxChunkChars) {
                            var offset = 0
                            while (offset < l.length) {
                                if (chunks.size >= maxChunks) {
                                    truncated = true
                                    break
                                }
                                val end = minOf(offset + maxChunkChars, l.length)
                                chunks.add(l.substring(offset, end))
                                offset = end
                            }
                        } else {
                            if (current.isNotEmpty()) current.append('\n')
                            current.append(l)
                        }
                    }
                }
            }
            flush()
            return ChunkSplitResult(chunks, truncated)
        }

        internal fun extractJsonPayload(raw: String): String? {
            val cleaned = THINK_BLOCK_REGEX.replace(raw, "").trim()
            if (cleaned.isEmpty()) return null
            val fenced = CODE_FENCE_REGEX.find(cleaned)?.groupValues?.get(1)?.trim()
            val target = fenced?.takeIf { it.isNotEmpty() } ?: cleaned

            val firstObj = target.indexOf('{')
            val firstArr = target.indexOf('[')
            val start = when {
                firstObj >= 0 && firstArr >= 0 -> minOf(firstObj, firstArr)
                firstObj >= 0 -> firstObj
                firstArr >= 0 -> firstArr
                else -> return null
            }
            val closeChar = if (target[start] == '{') '}' else ']'
            val end = target.lastIndexOf(closeChar)
            if (end <= start) return null
            return target.substring(start, end + 1)
        }
    }
}
