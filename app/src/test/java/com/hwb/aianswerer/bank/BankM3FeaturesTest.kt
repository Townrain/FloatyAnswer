package com.hwb.aianswerer.bank

import com.hwb.aianswerer.bank.importer.LlmAssistedCleaner
import com.hwb.aianswerer.bank.importer.ShirohaJsonImporter
import com.hwb.aianswerer.models.AIAnswer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BankM3FeaturesTest {

    private fun buildQuestion(
        type: QuestionType,
        stem: String,
        options: List<BankOption> = emptyList(),
        answer: List<String>,
        blankAnswers: List<List<String>> = emptyList(),
        analysis: String = "",
        category: String = ""
    ): BankQuestion {
        val norm = TextNormalizer.normalizeStem(stem)
        return BankQuestion(
            bankId = "bank_export",
            questionType = type,
            stem = stem,
            normalizedStem = norm,
            stemHash = TextNormalizer.computeStemHash(norm),
            contentHash = TextNormalizer.computeContentHash(norm, options, answer, blankAnswers),
            options = options,
            answer = answer,
            blankAnswers = blankAnswers,
            analysis = analysis,
            category = category
        )
    }

    @Test
    fun `Shiroha JSON export and re-import preserves all 5 question types losslessly`() {
        val meta = BankMeta(
            id = "bank_export",
            name = "往返保真测试库",
            description = "覆盖五种题型与嵌套填空答案",
            questionCount = 5
        )
        val original = listOf(
            buildQuestion(
                type = QuestionType.SINGLE,
                stem = "OSI 负责端到端可靠传输的是哪一层？",
                options = listOf(BankOption("A", "网络层"), BankOption("B", "传输层")),
                answer = listOf("B"),
                analysis = "TCP 位于传输层",
                category = "计算机网络"
            ),
            buildQuestion(
                type = QuestionType.MULTIPLE,
                stem = "以下属于传输层协议的是？",
                options = listOf(BankOption("A", "TCP"), BankOption("B", "UDP"), BankOption("C", "IP")),
                answer = listOf("A", "B"),
                analysis = "TCP 与 UDP 位于传输层",
                category = "计算机网络"
            ),
            buildQuestion(
                type = QuestionType.JUDGE,
                stem = "HTTP 默认基于 TCP 80 端口。",
                answer = listOf("正确"),
                analysis = "正确",
                category = "网络基础"
            ),
            buildQuestion(
                type = QuestionType.BLANK,
                stem = "HTTP 默认端口是____，HTTPS 默认端口是____。",
                answer = listOf("80", "443"),
                blankAnswers = listOf(listOf("80", "80端口"), listOf("443", "443端口")),
                analysis = "常见端口",
                category = "网络基础"
            ),
            buildQuestion(
                type = QuestionType.SHORT,
                stem = "简述 TCP 三次握手的作用。",
                answer = listOf("确认双方的发送与接收能力并同步初始序列号。"),
                analysis = "防止历史失效连接初始化",
                category = "传输层"
            )
        )

        val exportedJson = BankExporter.exportBankToShirohaJson(meta, original)
        val reimported = ShirohaJsonImporter.parseAll(
            bankId = "bank_reimport",
            fileName = "exported.json",
            openStream = { exportedJson.byteInputStream() }
        )

        assertEquals("往返保真测试库", reimported.bankName)
        assertEquals(0, reimported.failedRows)
        assertEquals(original.size, reimported.questions.size)

        original.zip(reimported.questions).forEach { (orig, back) ->
            assertEquals(orig.questionType, back.questionType)
            assertEquals(orig.stem, back.stem)
            assertEquals(orig.options, back.options)
            assertEquals(orig.answer, back.answer)
            assertEquals(orig.blankAnswers, back.blankAnswers)
            assertEquals(orig.analysis, back.analysis)
            assertEquals(orig.category, back.category)
            assertEquals(orig.stemHash, back.stemHash)
            assertEquals(orig.contentHash, back.contentHash)
        }
    }

    @Test
    fun `LlmAssistedCleaner splits chunks, strips think and fences, deduplicates, and tolerates chunk failures`() = runBlocking {
        val rawText = "段落一原始混乱题目内容\n\n段落二原始混乱题目内容"
        var callCount = 0
        val cleaner = LlmAssistedCleaner(
            completeChunk = { _, _ ->
                callCount++
                if (callCount == 1) {
                    Result.success(
                        """
                        <think>整理第一段</think>
                        ```json
                        {
                          "questions": [
                            {
                              "type": "single",
                              "question": "HTTP 默认端口是？",
                              "options": [{"key":"A","text":"80"},{"key":"B","text":"443"}],
                              "answer": ["A"],
                              "analysis": "HTTP 使用 80"
                            }
                          ]
                        }
                        ```
                        """.trimIndent()
                    )
                } else {
                    Result.failure(IOException("HTTP 503"))
                }
            },
            maxChunkChars = 15,
            maxChunks = 5
        )

        val progressEvents = mutableListOf<Pair<Int, Int>>()
        val result = cleaner.cleanText("b1", rawText) { done, total ->
            progressEvents.add(done to total)
        }

        assertEquals(2, result.totalChunks)
        assertEquals(1, result.failedChunks)
        assertEquals(1, result.questions.size)
        assertEquals("HTTP 默认端口是？", result.questions[0].stem)
        assertEquals(listOf("A"), result.questions[0].answer)
        assertEquals(listOf(1 to 2, 2 to 2), progressEvents)
        assertTrue(result.warnings.any { it.contains("HTTP 503") })
    }

    @Test
    fun `BankSaveBackHelper converts AIAnswer and splits inline analysis cleanly`() {
        val aiAnswer = AIAnswer(
            question = "以下哪层负责端到端可靠传输？",
            questionType = "选择题",
            answer = "B. 传输层\n【解析】TCP 协议位于传输层，提供可靠字节流。",
            options = listOf("A. 网络层", "B. 传输层", "C. 应用层")
        )

        val converted = BankSaveBackHelper.convertAiAnswer("bank_1", aiAnswer)
        assertNotNull(converted)
        assertEquals(QuestionType.SINGLE, converted!!.questionType)
        assertEquals(3, converted.options.size)
        assertEquals(listOf("B"), converted.answer)
        assertEquals("TCP 协议位于传输层，提供可靠字节流。", converted.analysis)
    }

    @Test
    fun `BankSaveBackHelper preserves multi-choice answers with full option text and prefixes`() {
        val multi = AIAnswer(
            question = "面向对象的基本特性包括？",
            questionType = "选择题",
            answer = "A. 封装\nB. 继承\nC. 多态",
            options = listOf("A. 封装", "B. 继承", "C. 多态", "D. 指针")
        )
        val convertedMulti = BankSaveBackHelper.convertAiAnswer("bank_1", multi)
        assertNotNull(convertedMulti)
        assertEquals(QuestionType.MULTIPLE, convertedMulti!!.questionType)
        assertEquals(listOf("A", "B", "C"), convertedMulti.answer)

        val prefixed = AIAnswer(
            question = "TCP 位于哪一层？",
            questionType = "选择题",
            answer = "答案：B. 传输层",
            options = listOf("A. 网络层", "B. 传输层")
        )
        val convertedSingle = BankSaveBackHelper.convertAiAnswer("bank_1", prefixed)
        assertNotNull(convertedSingle)
        assertEquals(QuestionType.SINGLE, convertedSingle!!.questionType)
        assertEquals(listOf("B"), convertedSingle.answer)
    }

    @Test
    fun `LlmAssistedCleaner emits truncation warning when paragraph count hits maxChunks below total char bound`() = runBlocking {
        // 3 段每段 8 字，总长仅 28 < 10 * 2? 改为 3 段每段 7 字，maxChunkChars=10, maxChunks=2 -> 3 段总长 25，
        // 若每段 6 字，6+6+2=14>10 导致每段占 1 chunk，总长 22 > 20；改 maxChunkChars=12, 每段 7 字，7+7+2=16>12，
        // 3 段总长 25 > 24；再改 3 段每段 7 字 + maxChunkChars=13 -> maxChunkChars*maxChunks=26 > 25 但仍触发 maxChunks=2 截断！
        val rawText = "1234567\n\nABCDEFG\n\nHIJKLMN"
        assertTrue(rawText.length < 13 * 2)
        val cleaner = LlmAssistedCleaner(
            completeChunk = { _, _ -> Result.success("""{"questions":[]}""") },
            maxChunkChars = 13,
            maxChunks = 2
        )
        val result = cleaner.cleanText("b1", rawText)
        assertEquals(2, result.totalChunks)
        assertTrue("Expected truncation warning, got ${result.warnings}", result.warnings.any { it.contains("前 2 段") })
    }
}
