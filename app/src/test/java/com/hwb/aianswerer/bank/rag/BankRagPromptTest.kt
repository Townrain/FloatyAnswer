package com.hwb.aianswerer.bank.rag

import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.MatchCandidate
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.bank.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BankRagPromptTest {

    private fun candidate(index: Int, stem: String = "OSI模型中负责端到端可靠传输的是哪一层？"): MatchCandidate {
        val opts = listOf(BankOption("A", "网络层"), BankOption("B", "传输层"))
        val norm = TextNormalizer.normalizeStem(stem)
        val q = BankQuestion(
            id = index.toLong(),
            bankId = "b1",
            questionType = QuestionType.SINGLE,
            stem = stem,
            normalizedStem = norm,
            stemHash = TextNormalizer.computeStemHash(norm),
            contentHash = TextNormalizer.computeContentHash(norm, opts, listOf("B")),
            options = opts,
            answer = listOf("B"),
            analysis = "传输层（TCP）提供端到端可靠传输"
        )
        return MatchCandidate(q, 0.84, 0.84, 0.84, 1.0, false, false, 0.88)
    }

    @Test
    fun `parses valid 4-line FOUND response with option remapping`() {
        val raw = """
            STATUS: FOUND
            MATCH: 1
            ANSWER: A
            BRIEF: 原题答案为传输层，对应屏幕选项 A
        """.trimIndent()

        val result = BankRagPrompt.parseResponse(raw, candidateCount = 3)
        assertTrue(result is RagParseResult.Found)
        val found = result as RagParseResult.Found
        assertEquals(1, found.matchIndex)
        assertEquals("A", found.answer)
        assertEquals("原题答案为传输层，对应屏幕选项 A", found.brief)
    }

    @Test
    fun `tolerates think tags, markdown code fences, bold keys and full-width colons`() {
        val raw = """
            <think>
            原题正确答案是B传输层，屏幕里传输层排在C。
            </think>
            ```text
            **STATUS**：found
            MATCH：参考2
            ANSWER：C
            BRIEF：选项打乱后传输层位于 C
            ```
        """.trimIndent()

        val result = BankRagPrompt.parseResponse(raw, candidateCount = 3)
        assertTrue("Expected Found, got $result", result is RagParseResult.Found)
        val found = result as RagParseResult.Found
        assertEquals(2, found.matchIndex)
        assertEquals("C", found.answer)
    }

    @Test
    fun `rejects NOT_FOUND, missing fields, out-of-range match, and sentinel answers`() {
        val notFound = BankRagPrompt.parseResponse(
            "STATUS: NOT_FOUND\nMATCH: 0\nANSWER:\nBRIEF: 无匹配原题",
            candidateCount = 3
        )
        assertTrue(notFound is RagParseResult.NotFound)

        val missingAnswer = BankRagPrompt.parseResponse(
            "STATUS: FOUND\nMATCH: 1\nANSWER:   \nBRIEF: 空答案",
            candidateCount = 3
        )
        assertTrue(missingAnswer is RagParseResult.NotFound)

        val sentinelAnswer = BankRagPrompt.parseResponse(
            "STATUS: FOUND\nMATCH: 1\nANSWER: 未命中\nBRIEF: 无",
            candidateCount = 3
        )
        assertTrue(sentinelAnswer is RagParseResult.NotFound)

        val outOfRangeMatch = BankRagPrompt.parseResponse(
            "STATUS: FOUND\nMATCH: 3\nANSWER: A\nBRIEF: 越界",
            candidateCount = 2
        )
        assertTrue(outOfRangeMatch is RagParseResult.NotFound)

        val zeroMatch = BankRagPrompt.parseResponse(
            "STATUS: FOUND\nMATCH: 0\nANSWER: A\nBRIEF: 0号非法",
            candidateCount = 3
        )
        assertTrue(zeroMatch is RagParseResult.NotFound)

        val garbage = BankRagPrompt.parseResponse("不好意思，这道题我不太确定。", candidateCount = 3)
        assertTrue(garbage is RagParseResult.NotFound)
    }

    @Test
    fun `buildUserPrompt respects hard char budget and includes full option text`() {
        val hugeStem = "超长题干内容".repeat(200)
        val candidates = (1..5).map { candidate(it, stem = "候选$it：$hugeStem") }
        val prompt = BankRagPrompt.buildUserPrompt(
            screenText = "屏幕超长文本".repeat(200),
            candidates = candidates,
            maxChars = 1800
        )

        assertTrue("Prompt length ${prompt.length} must stay within 1800 char budget", prompt.length <= 1800)
        assertTrue(prompt.contains("[参考1]"))
        assertTrue("Must cap at 3 candidates", !prompt.contains("[参考4]"))
        assertTrue("Must include letter + full option text", prompt.contains("B（传输层）"))
    }

    @Test
    fun `SYSTEM_PROMPT warns against negation flips and parser distinguishes explicit NOT_FOUND from malformed output`() {
        assertTrue(BankRagPrompt.SYSTEM_PROMPT.contains("否定词"))
        val explicit = BankRagPrompt.parseResponse("STATUS: NOT_FOUND\nMATCH: 0\nANSWER:\nBRIEF: 否定词相反", 2)
        assertTrue(explicit is RagParseResult.NotFound && explicit.isExplicitNotFound)

        val malformed = BankRagPrompt.parseResponse("对不起，服务繁忙请重试", 2)
        assertTrue(malformed is RagParseResult.NotFound && !malformed.isExplicitNotFound)
    }
}
