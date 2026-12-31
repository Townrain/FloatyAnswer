package com.hwb.aianswerer.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankMatcherTest {

    private fun makeQuestion(
        id: Long,
        type: QuestionType,
        stem: String,
        options: List<BankOption> = emptyList(),
        answer: List<String>,
        analysis: String = ""
    ): BankQuestion {
        val norm = TextNormalizer.normalizeStem(stem)
        return BankQuestion(
            id = id,
            bankId = "b1",
            questionType = type,
            stem = stem,
            normalizedStem = norm,
            stemHash = TextNormalizer.computeStemHash(norm),
            contentHash = TextNormalizer.computeContentHash(norm, options, answer),
            options = options,
            answer = answer,
            analysis = analysis
        )
    }

    @Test
    fun `exact stem and identical option order hits Tier 1 ExactHit`() {
        val q = makeQuestion(
            id = 1,
            type = QuestionType.SINGLE,
            stem = "OSI模型中负责端到端可靠传输的是哪一层？",
            options = listOf(
                BankOption("A", "网络层"),
                BankOption("B", "传输层"),
                BankOption("C", "会话层"),
                BankOption("D", "应用层")
            ),
            answer = listOf("B"),
            analysis = "传输层提供端到端可靠传输。"
        )
        val screen = TextNormalizer.splitScreenInput(
            "1. OSI模型中负责端到端可靠传输的是哪一层？\nA. 网络层\nB. 传输层\nC. 会话层\nD. 应用层"
        )
        val decision = BankMatcher.decideFromCandidates(screen, listOf(q))
        assertTrue("Expected ExactHit, got $decision", decision is BankMatchDecision.ExactHit)
        val hit = decision as BankMatchDecision.ExactHit
        assertTrue(hit.candidate.optionsOrderSame)
        assertEquals("B. 传输层", hit.candidate.question.formatAnswerText())
    }

    @Test
    fun `shuffled options NEVER short-circuit to Tier 1 and force Tier 2 NeedsRag`() {
        val q = makeQuestion(
            id = 1,
            type = QuestionType.SINGLE,
            stem = "OSI模型中负责端到端可靠传输的是哪一层？",
            options = listOf(
                BankOption("A", "网络层"),
                BankOption("B", "传输层"),
                BankOption("C", "会话层"),
                BankOption("D", "应用层")
            ),
            answer = listOf("B")
        )
        val shuffledScreen = TextNormalizer.splitScreenInput(
            "OSI模型中负责端到端可靠传输的是哪一层？\nA. 传输层\nB. 网络层\nC. 应用层\nD. 会话层"
        )
        val decision = BankMatcher.decideFromCandidates(shuffledScreen, listOf(q))
        assertTrue("Shuffled options MUST route to Tier 2, got $decision", decision is BankMatchDecision.NeedsRag)
        val rag = decision as BankMatchDecision.NeedsRag
        assertFalse(rag.candidates.first().optionsOrderSame)
    }

    @Test
    fun `single-character negation flip NEVER short-circuits to Tier 1 despite high similarity`() {
        val q = makeQuestion(
            id = 1,
            type = QuestionType.JUDGE,
            stem = "下列关于操作系统进程与线程管理的描述中，正确的是",
            answer = listOf("正确")
        )
        val flippedScreen = ScreenParsedInput(
            stem = "下列关于操作系统进程与线程管理的描述中，不正确的是",
            options = emptyList()
        )
        val decision = BankMatcher.decideFromCandidates(flippedScreen, listOf(q))
        assertTrue("Negation flip MUST NOT ExactHit, got $decision", decision is BankMatchDecision.NeedsRag)
        val rag = decision as BankMatchDecision.NeedsRag
        assertTrue(rag.candidates.first().hasPolarityOrNumberMismatch)
        assertTrue("Raw stemScore would have exceeded 0.92 without guard", rag.candidates.first().stemScore >= 0.92)
    }

    @Test
    fun `different comparison operators never short-circuit to Tier 1`() {
        val q = makeQuestion(
            id = 21,
            type = QuestionType.SHORT,
            stem = "当 x < 5 时条件是否成立？",
            answer = listOf("成立")
        )
        val flippedScreen = ScreenParsedInput("当 x > 5 时条件是否成立？", emptyList())

        val decision = BankMatcher.decideFromCandidates(flippedScreen, listOf(q))

        assertTrue("Operator flip MUST route to Tier 2, got $decision", decision is BankMatchDecision.NeedsRag)
        val rag = decision as BankMatchDecision.NeedsRag
        val candidate = rag.candidates.first()
        assertTrue(candidate.hasPolarityOrNumberMismatch)
        assertTrue("Operator differences should be called out", rag.reason.contains("符号差异"))
    }

    @Test
    fun `unary factorial superscript and Greek identifier differences never exact-hit`() {
        val cases = listOf(
            "Evaluate !flag in this condition" to "Evaluate flag in this condition",
            "What is 5! in this expression" to "What is 5 in this expression",
            "Compute x² + 1 in this formula" to "Compute x + 1 in this formula",
            "Divide x // 2 in this expression" to "Divide x / 2 in this expression",
            "计算 θ 的代数表达式结果" to "计算 α 的代数表达式结果"
        )

        cases.forEachIndexed { index, (screenStem, bankStem) ->
            val candidate = makeQuestion(
                id = 100L + index,
                type = QuestionType.SHORT,
                stem = bankStem,
                answer = listOf("candidate $index")
            )
            val decision = BankMatcher.decideFromCandidates(
                ScreenParsedInput(screenStem, emptyList()),
                listOf(candidate)
            )

            assertTrue("Semantic Unicode difference must not exact-hit for $screenStem, got $decision", decision is BankMatchDecision.NeedsRag)
            assertTrue((decision as BankMatchDecision.NeedsRag).candidates.first().hasPolarityOrNumberMismatch)
        }
    }

    @Test
    fun `expression grouping and separators never exact-hit after punctuation normalization`() {
        val question = makeQuestion(
            id = 1,
            type = QuestionType.SHORT,
            stem = "Evaluate x*(y+z) carefully",
            answer = listOf("One expression")
        )
        val decision = BankMatcher.decideFromCandidates(
            ScreenParsedInput(stem = "Evaluate x*y+z carefully", options = emptyList()),
            listOf(question)
        )
        assertTrue("Expression grouping must route to verification, got $decision", decision is BankMatchDecision.NeedsRag)
        val candidate = (decision as BankMatchDecision.NeedsRag).candidates.first()
        assertEquals("Semantic signature suffix must not degrade Levenshtein edit score", 1.0, candidate.editScore, 1e-6)
        assertEquals(1.0, candidate.stemScore, 1e-6)
    }

    @Test
    fun `spaceless Chinese blank brackets and typographic quotes still Tier 1 exact-hit`() {
        val blankBank = makeQuestion(
            id = 30,
            type = QuestionType.BLANK,
            stem = "HTTP默认端口是____",
            answer = listOf("80")
        )
        assertTrue(
            "Spaceless fullwidth （） must exact-hit ____",
            BankMatcher.decideFromCandidates(ScreenParsedInput("HTTP默认端口是（）", emptyList()), listOf(blankBank)) is BankMatchDecision.ExactHit
        )
        assertTrue(
            "Spaceless halfwidth () after CJK must exact-hit ____",
            BankMatcher.decideFromCandidates(ScreenParsedInput("HTTP默认端口是()", emptyList()), listOf(blankBank)) is BankMatchDecision.ExactHit
        )

        val quoteBank = makeQuestion(
            id = 31,
            type = QuestionType.SHORT,
            stem = "关于“TCP”协议的描述，What’s the default behavior?",
            answer = listOf("可靠传输")
        )
        val ocrStraightQuotes = ScreenParsedInput("关于\"TCP\"协议的描述，What's the default behavior?", emptyList())
        assertTrue(
            "Curly quotes vs OCR straight quotes must exact-hit",
            BankMatcher.decideFromCandidates(ocrStraightQuotes, listOf(quoteBank)) is BankMatchDecision.ExactHit
        )
    }

    @Test
    fun `symbol-only screen text does not bypass minimum searchable stem length`() {
        val candidate = makeQuestion(
            id = 32,
            type = QuestionType.SHORT,
            stem = "计算表达式 (a + b) 的值",
            answer = listOf("x")
        )
        val decision = BankMatcher.decideFromCandidates(
            ScreenParsedInput("()", emptyList()),
            listOf(candidate)
        )
        assertTrue("Symbol-only screen input must return Miss, got $decision", decision is BankMatchDecision.Miss)
    }

    @Test
    fun `legacy row without operator signature still exact-hits same operator text`() {
        val current = makeQuestion(
            id = 23,
            type = QuestionType.SHORT,
            stem = "当 x < 5 时条件是否成立？",
            answer = listOf("成立")
        )
        val legacyRow = current.copy(
            normalizedStem = current.normalizedStem.substringBefore('\uE000'),
            stemHash = TextNormalizer.computeStemHash(current.normalizedStem)
        )

        val decision = BankMatcher.decideFromCandidates(
            ScreenParsedInput("当 x < 5 时条件是否成立？", emptyList()),
            listOf(legacyRow)
        )

        assertTrue("Legacy row should keep exact-hit scoring, got $decision", decision is BankMatchDecision.ExactHit)
    }

    @Test
    fun `different operators inside same-order choice options never count as identical options`() {
        val q = makeQuestion(
            id = 22,
            type = QuestionType.SINGLE,
            stem = "选择符合条件的表达式",
            options = listOf(BankOption("A", "x < 5"), BankOption("B", "x > 5")),
            answer = listOf("A")
        )
        val screen = ScreenParsedInput(
            stem = "选择符合条件的表达式",
            options = listOf(BankOption("A", "x > 5"), BankOption("B", "x < 5"))
        )

        val decision = BankMatcher.decideFromCandidates(screen, listOf(q))

        assertTrue("Changed option operators MUST route to Tier 2, got $decision", decision is BankMatchDecision.NeedsRag)
        assertFalse((decision as BankMatchDecision.NeedsRag).candidates.first().optionsOrderSame)
    }

    @Test
    fun `generic short stem selects candidate by option overlap`() {
        val q1 = makeQuestion(
            id = 1,
            type = QuestionType.SINGLE,
            stem = "下列说法正确的是（）",
            options = listOf(
                BankOption("A", "TCP是面向连接的"),
                BankOption("B", "UDP提供可靠重传")
            ),
            answer = listOf("A")
        )
        val q2 = makeQuestion(
            id = 2,
            type = QuestionType.SINGLE,
            stem = "下列说法正确的是（）",
            options = listOf(
                BankOption("A", "Java不支持多线程"),
                BankOption("B", "Kotlin运行在JVM上")
            ),
            answer = listOf("B")
        )
        val screen = TextNormalizer.splitScreenInput(
            "下列说法正确的是（）\nA. Java不支持多线程\nB. Kotlin运行在JVM上"
        )
        val decision = BankMatcher.decideFromCandidates(screen, listOf(q1, q2))
        assertTrue(decision is BankMatchDecision.ExactHit)
        assertEquals(2L, (decision as BankMatchDecision.ExactHit).candidate.question.id)

        // 完全无关的选项不应误命中通用题干
        val unrelated = TextNormalizer.splitScreenInput(
            "下列说法正确的是（）\nA. 太阳从西边升起\nB. 月亮是恒星"
        )
        val miss = BankMatcher.decideFromCandidates(unrelated, listOf(q1, q2))
        assertTrue("Unrelated options on generic stem should Miss, got $miss", miss is BankMatchDecision.Miss)
    }

    @Test
    fun `conflicting answers across identical stems degrade to Tier 2`() {
        val q1 = makeQuestion(id = 1, type = QuestionType.SHORT, stem = "HTTP默认端口号是多少？", answer = listOf("80"))
        val q2 = makeQuestion(id = 2, type = QuestionType.SHORT, stem = "HTTP默认端口号是多少？", answer = listOf("8080"))
        val screen = ScreenParsedInput("HTTP默认端口号是多少？", emptyList())
        val decision = BankMatcher.decideFromCandidates(screen, listOf(q1, q2))
        assertTrue("Conflicting duplicate answers should downgrade to Tier 2", decision is BankMatchDecision.NeedsRag)
    }

    @Test
    fun `formatCandidatesAsSearchContext includes full answer text and stays bounded`() {
        val q = makeQuestion(
            id = 1,
            type = QuestionType.SINGLE,
            stem = "OSI模型中负责端到端可靠传输的是哪一层？",
            options = listOf(BankOption("A", "网络层"), BankOption("B", "传输层")),
            answer = listOf("B"),
            analysis = "TCP 位于传输层"
        )
        val cand = MatchCandidate(q, 0.88, 0.88, 0.88, 0.9, false, false, 0.88)
        val ctx = BankMatcher.formatCandidatesAsSearchContext(listOf(cand), maxChars = 600)
        assertTrue(ctx.contains("B（传输层）"))
        assertTrue(ctx.contains("TCP 位于传输层"))
        assertTrue(ctx.length <= 750)
    }

    @Test
    fun `shuffled options starting with single-letter English words never false-hit Tier 1`() {
        val q = makeQuestion(
            id = 10,
            type = QuestionType.SINGLE,
            stem = "Which programming language is used to build the Linux kernel?",
            options = listOf(
                BankOption("A", "C language"),
                BankOption("B", "D language")
            ),
            answer = listOf("A")
        )
        val shuffledScreen = TextNormalizer.splitScreenInput(
            "Which programming language is used to build the Linux kernel?\nA. D language\nB. C language"
        )
        val decision = BankMatcher.decideFromCandidates(shuffledScreen, listOf(q))
        assertTrue("Shuffled 'C language'/'D language' MUST route to Tier 2, got $decision", decision is BankMatchDecision.NeedsRag)
        assertFalse((decision as BankMatchDecision.NeedsRag).candidates.first().optionsOrderSame)
    }
}
