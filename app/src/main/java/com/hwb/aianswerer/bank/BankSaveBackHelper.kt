package com.hwb.aianswerer.bank

import com.hwb.aianswerer.bank.importer.ImportFieldHeuristics
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.toPureCopyAnswer

/**
 * 将悬浮窗中的 AI 答案回写存入本地题库的结果。
 */
data class SaveBackResult(
    val bankName: String,
    val inserted: Boolean,
    val alreadyExisted: Boolean,
    val errorMessage: String? = null
)

/**
 * 悬浮窗答案「存入本地题库」回写辅助工具：
 * - 优先写入当前已启用的首个题库；若无启用题库，自动创建/复用「我的收藏题库」
 * - 复用 [ImportFieldHeuristics.buildBankQuestion] 保证哈希、FTS4 索引与去重规则完全一致
 */
object BankSaveBackHelper {

    const val DEFAULT_COLLECTION_BANK_NAME = "我的收藏题库"
    private val OPTION_LINE_PREFIX = Regex("""^\s*[\(（]?\s*([A-Ha-h])\s*[\)）]?\s*[.、:：．)\s]\s*(.*)$""")
    private val INLINE_ANALYSIS_SPLIT = Regex("""\n+\s*(?:【\s*(?:答案)?(?:解析|详解)\s*】|\*\*(?:答案)?(?:解析|详解)\*\*)\s*[:：]?\s*""")

    fun saveAiAnswer(
        repository: BankRepository,
        aiAnswer: AIAnswer,
        targetBankId: String? = null
    ): SaveBackResult {
        val targetBank = resolveTargetBank(repository, targetBankId)
        val bankQuestion = convertAiAnswer(targetBank.id, aiAnswer)
            ?: return SaveBackResult(
                bankName = targetBank.name,
                inserted = false,
                alreadyExisted = false,
                errorMessage = "当前题目或答案内容不完整，无法存入题库"
            )

        val stats = repository.insertQuestionsBatch(targetBank.id, listOf(bankQuestion))
        return SaveBackResult(
            bankName = targetBank.name,
            inserted = stats.inserted > 0,
            alreadyExisted = stats.skippedDuplicates > 0
        )
    }

    internal fun convertAiAnswer(bankId: String, aiAnswer: AIAnswer): BankQuestion? {
        val rawQuestion = aiAnswer.question.trim()
        if (rawQuestion.isEmpty()) return null

        val parsedOptions = aiAnswer.options.orEmpty().mapIndexedNotNull { idx, rawOpt ->
            val trimmed = rawOpt.trim()
            if (trimmed.isEmpty()) return@mapIndexedNotNull null
            val m = OPTION_LINE_PREFIX.matchEntire(trimmed)
            if (m != null) {
                val body = m.groupValues[2].trim()
                if (body.isEmpty()) null else BankOption(m.groupValues[1].uppercase(), body)
            } else {
                BankOption(('A' + idx).toString(), trimmed)
            }
        }

        // 若云端 LLM 把【解析】混写在 answer 字符串里，顺手拆分进独立 analysis 字段
        var rawAnswer = aiAnswer.answer.trim()
        var analysis = aiAnswer.analysis.orEmpty().trim()
        val splitMatch = INLINE_ANALYSIS_SPLIT.find(rawAnswer)
        if (splitMatch != null) {
            val ansOnly = rawAnswer.substring(0, splitMatch.range.first).trim()
            val extractedAna = rawAnswer.substring(splitMatch.range.last + 1).trim()
            if (ansOnly.isNotEmpty()) rawAnswer = ansOnly
            if (extractedAna.isNotEmpty()) {
                analysis = if (analysis.isBlank()) extractedAna else "$analysis\n$extractedAna"
            }
        }

        // 对带选项的选择题，复用成熟的纯答案字母提取器，避免多选“A. 甲\nB. 乙”或“答案：B. 乙”被截断为单选项
        val normalizedRawAnswer = if (parsedOptions.size >= 2 && rawAnswer.isNotEmpty()) {
            val probeType = aiAnswer.questionType.ifBlank { "选择题" }
            aiAnswer.copy(questionType = probeType, answer = rawAnswer).toPureCopyAnswer().ifBlank { rawAnswer }
        } else {
            rawAnswer
        }

        return ImportFieldHeuristics.buildBankQuestion(
            bankId = bankId,
            rawStem = rawQuestion,
            rawType = aiAnswer.questionType,
            options = parsedOptions,
            rawAnswers = if (normalizedRawAnswer.isNotEmpty()) listOf(normalizedRawAnswer) else emptyList(),
            analysis = analysis
        )
    }

    private fun resolveTargetBank(repository: BankRepository, targetBankId: String?): BankMeta {
        if (!targetBankId.isNullOrBlank()) {
            repository.getBank(targetBankId)?.let { return it }
        }
        val banks = repository.listBanks()
        banks.firstOrNull { it.enabled }?.let { return it }
        banks.firstOrNull { it.name == DEFAULT_COLLECTION_BANK_NAME }?.let {
            repository.setBankEnabled(it.id, true)
            return it.copy(enabled = true)
        }
        return repository.createBank(
            name = DEFAULT_COLLECTION_BANK_NAME,
            description = "由悬浮窗答案一键收藏生成",
            enabled = true
        )
    }
}
