package com.hwb.aianswerer.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextNormalizerTest {

    @Test
    fun `normalizeStem strips numbering, type tags, full-width chars, blanks and punctuation`() {
        assertEquals(
            "osi模型中负责端到端可靠传输的是哪一层",
            TextNormalizer.normalizeStem("12. （单选题）ＯＳＩ模型中，负责端到端可靠传输的是（  ）哪一层？")
        )
        assertEquals(
            "tcp是面向连接的协议",
            TextNormalizer.normalizeStem("第3题：TCP 是面向____连接的协议！")
        )
        assertEquals(
            "http默认端口号是80",
            TextNormalizer.normalizeStem("（1）HTTP 默认端口号是 ８０。")
        )
    }

    @Test
    fun `semantic operator signatures survive normalization and canonicalize equivalent glyphs`() {
        val lessThan = TextNormalizer.normalizeStem("x < 5")
        val greaterThan = TextNormalizer.normalizeStem("x > 5")
        val asciiLessThanOrEqual = TextNormalizer.normalizeStem("x <= 5")
        val unicodeLessThanOrEqual = TextNormalizer.normalizeStem("x ≤ 5")

        assertNotEquals("different comparison operators must remain distinguishable", lessThan, greaterThan)
        assertEquals("stem_hash stays stable for the indexed fast-recall path", TextNormalizer.computeStemHash(lessThan), TextNormalizer.computeStemHash(greaterThan))
        assertEquals("ASCII and Unicode forms of the same operator should normalize equally", asciiLessThanOrEqual, unicodeLessThanOrEqual)
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("x < 5", "x > 5"))
        assertFalse(TextNormalizer.hasSemanticSymbolDifference("x <= 5", "x ≤ 5"))
        assertFalse(TextNormalizer.hasSemanticSymbolDifference("x / 2", "x ÷ 2"))
        assertTrue("Floor division must stay distinct from ordinary division", TextNormalizer.hasSemanticSymbolDifference("x // 2", "x / 2"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("x // 2", "x ÷ 2"))
        assertFalse(TextNormalizer.hasSemanticSymbolDifference("x × 2", "x * 2"))
        assertFalse(TextNormalizer.hasSemanticSymbolDifference("x != 2", "x ≠ 2"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("!flag is set", "flag is set"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("!!flag is set", "!flag is set"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("String?", "String"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("value!", "value"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("value is 5! here", "value is 5 here"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("x² + 1", "x + 1"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("计算 θ 的值", "计算 α 的值"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("compute x*(y+z)", "compute x*y+z"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("x.y", "xy"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("f(x,y)", "f(xy)"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("\\frac{x}{y}", "fracxy"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("数值是 3.14", "数值是 314"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("数值是 .5", "数值是 5"))
        assertFalse("Sentence-final punctuation must stay ignored", TextNormalizer.hasSemanticSymbolDifference("连接协议！", "连接协议"))
        assertFalse("Sentence-final question marks must stay ignored", TextNormalizer.hasSemanticSymbolDifference("连接协议？", "连接协议"))
        assertFalse("Sentence-final ASCII exclamation marks must stay ignored", TextNormalizer.hasSemanticSymbolDifference("This is correct!", "This is correct"))
        assertTrue("Code underscores remain significant", TextNormalizer.hasSemanticSymbolDifference("__init__ is called", "init is called"))
        assertTrue("Subtraction remains part of the signature", TextNormalizer.hasSemanticSymbolDifference("x - 2", "x + 2"))
        assertEquals("x5", TextNormalizer.toSearchTokens(lessThan))
        assertEquals(
            TextNormalizer.toSearchTokens("计算的值"),
            TextNormalizer.toSearchTokens(TextNormalizer.normalizeStem("计算 θ 的值"))
        )
    }

    @Test
    fun `content hash distinguishes full blank synonym sets while ignoring alternative order`() {
        val stem = TextNormalizer.normalizeStem("HTTP 默认端口是什么？")
        val first = TextNormalizer.computeContentHash(
            normalizedStem = stem,
            options = emptyList(),
            answer = listOf("80"),
            blankAnswers = listOf(listOf("80", "eighty"))
        )
        val reordered = TextNormalizer.computeContentHash(
            normalizedStem = stem,
            options = emptyList(),
            answer = listOf("80"),
            blankAnswers = listOf(listOf("eighty", "80", "80"))
        )
        val expanded = TextNormalizer.computeContentHash(
            normalizedStem = stem,
            options = emptyList(),
            answer = listOf("80"),
            blankAnswers = listOf(listOf("80", "port 80"))
        )

        assertEquals(first, reordered)
        assertNotEquals(first, expanded)
        assertEquals(
            first,
            TextNormalizer.computeContentHash(
                normalizedStem = stem,
                options = emptyList(),
                answer = listOf("eighty"),
                blankAnswers = listOf(listOf("eighty", "80"))
            )
        )
    }

    @Test
    fun `toSearchTokens emits ASCII words and CJK bigrams with adjacent dedupe`() {
        assertEquals(
            "传输 输层 层协 协议",
            TextNormalizer.toSearchTokens("传输层协议")
        )
        // 单 CJK 字保留自身，多字滑窗 2-gram，ASCII 完整保留
        assertEquals(
            "osi 模型 型中 中负 负责 tcp 协议",
            TextNormalizer.toSearchTokens("osi模型中负责tcp协议")
        )
        assertEquals("单", TextNormalizer.toSearchTokens("单"))
    }

    @Test
    fun `selectQueryTokens filters common quiz stopwords and caps maxTokens`() {
        val norm = TextNormalizer.normalizeStem("下列关于操作系统进程调度算法的说法中，正确的是哪一项？")
        val tokens = TextNormalizer.selectQueryTokens(norm, maxTokens = 8)
        assertTrue(tokens.isNotEmpty())
        assertTrue(tokens.size <= 8)
        assertFalse("停用词 '下列' 应被过滤", "下列" in tokens)
        assertFalse("停用词 '正确' 应被过滤", "正确" in tokens)
        assertTrue("核心词应被保留", tokens.any { it.contains("调度") || it.contains("进程") || it.contains("操作") })
    }

    @Test
    fun `splitScreenInput separates stem and options for multiline and inline choices`() {
        val multiline = """
            1. OSI 模型中负责端到端可靠传输的是哪一层？
            A. 网络层
            B. 传输层
            C. 会话层
            D. 应用层
        """.trimIndent()
        val parsed = TextNormalizer.splitScreenInput(multiline)
        assertTrue(parsed.stem.contains("OSI"))
        assertEquals(4, parsed.options.size)
        assertEquals(BankOption("A", "网络层"), parsed.options[0])
        assertEquals(BankOption("B", "传输层"), parsed.options[1])
        assertEquals(BankOption("D", "应用层"), parsed.options[3])

        val inline = "地球是太阳系第几颗行星？ A. 第一颗 B. 第二颗 C. 第三颗 D. 第四颗"
        val parsedInline = TextNormalizer.splitScreenInput(inline)
        assertEquals("地球是太阳系第几颗行星?", parsedInline.stem)
        assertEquals(4, parsedInline.options.size)
        assertEquals("第三颗", parsedInline.options[2].text)

        val plain = "请简述 TCP 三次握手的过程。"
        val parsedPlain = TextNormalizer.splitScreenInput(plain)
        assertTrue(parsedPlain.options.isEmpty())
        assertEquals("请简述 TCP 三次握手的过程。", parsedPlain.stem)
    }

    @Test
    fun `contentHash distinguishes generic stems and swapped wrong answers while deduping remapped shuffled duplicates`() {
        val stem = TextNormalizer.normalizeStem("下列说法正确的是（）")
        val hash1 = TextNormalizer.computeContentHash(
            stem,
            listOf(BankOption("A", "TCP 面向连接"), BankOption("B", "UDP 面向连接")),
            listOf("A")
        )
        val hash2 = TextNormalizer.computeContentHash(
            stem,
            listOf(BankOption("A", "HTTP 无状态"), BankOption("B", "HTTP 有状态")),
            listOf("A")
        )
        // 选项乱序且答案同步重映射为 B（正确答案正文仍是 TCP 面向连接）→ 同一道题，哈希一致
        val hash1ShuffledSameMeaning = TextNormalizer.computeContentHash(
            stem,
            listOf(BankOption("A", "UDP 面向连接"), BankOption("B", "TCP 面向连接")),
            listOf("B")
        )
        // 选项互换但答案仍是 A（正确答案正文变成 UDP 面向连接）→ 语义相反，不得撞哈希！
        val hash1OppositeMeaning = TextNormalizer.computeContentHash(
            stem,
            listOf(BankOption("A", "UDP 面向连接"), BankOption("B", "TCP 面向连接")),
            listOf("A")
        )
        assertNotEquals("通用题干不同选项必须生成不同 contentHash", hash1, hash2)
        assertEquals("乱序且同步重映射答案的同一题应生成相同 hash", hash1, hash1ShuffledSameMeaning)
        assertNotEquals("选项互换导致正确答案语义变化时不得撞哈希", hash1, hash1OppositeMeaning)
    }

    @Test
    fun `contentHash includes operators in stems and option answer mapping`() {
        val lessStem = TextNormalizer.normalizeStem("x < 5 是否成立？")
        val greaterStem = TextNormalizer.normalizeStem("x > 5 是否成立？")
        val stemLessHash = TextNormalizer.computeContentHash(lessStem, emptyList(), listOf("是"))
        val stemGreaterHash = TextNormalizer.computeContentHash(greaterStem, emptyList(), listOf("是"))
        assertNotEquals("stem operator changes must not dedupe", stemLessHash, stemGreaterHash)

        val floorDivisionHash = TextNormalizer.computeContentHash(
            TextNormalizer.normalizeStem("整数除法 x // 2 的结果是什么？"), emptyList(), listOf("结果")
        )
        val divisionHash = TextNormalizer.computeContentHash(
            TextNormalizer.normalizeStem("整数除法 x / 2 的结果是什么？"), emptyList(), listOf("结果")
        )
        assertNotEquals("Floor division and ordinary division must not dedupe", floorDivisionHash, divisionHash)

        val commonStem = TextNormalizer.normalizeStem("选择与条件匹配的表达式")
        val optionHash = TextNormalizer.computeContentHash(
            commonStem,
            listOf(BankOption("A", "x < 5"), BankOption("B", "x > 5")),
            listOf("A")
        )
        val remappedSameMeaningHash = TextNormalizer.computeContentHash(
            commonStem,
            listOf(BankOption("A", "x > 5"), BankOption("B", "x < 5")),
            listOf("B")
        )
        val changedOperatorHash = TextNormalizer.computeContentHash(
            commonStem,
            listOf(BankOption("A", "x <= 5"), BankOption("B", "x > 5")),
            listOf("A")
        )
        assertEquals("shuffled options with answer remapped to the same expression should dedupe", optionHash, remappedSameMeaningHash)
        assertNotEquals("different option operators must not dedupe", optionHash, changedOperatorHash)
    }

    @Test
    fun `normalizeOptionText preserves leading single-letter words like C language and A binary tree`() {
        assertEquals("网络层", TextNormalizer.normalizeOptionText("A. 网络层"))
        assertEquals("传输层", TextNormalizer.normalizeOptionText("（B）传输层"))
        assertEquals("clanguage", TextNormalizer.normalizeOptionText("C language"))
        assertEquals("dlanguage", TextNormalizer.normalizeOptionText("D language"))
        assertEquals("abinarytree", TextNormalizer.normalizeOptionText("A binary tree"))
        assertNotEquals(
            TextNormalizer.normalizeOptionText("C language"),
            TextNormalizer.normalizeOptionText("D language")
        )
    }

    @Test
    fun `splitScreenInput does not misparse lowercase code assignments as choice options`() {
        val codeQuestion = """
            In C language, what is the output of:
            a = 1;
            b = 2;
            print(a + b)
        """.trimIndent()
        val parsed = TextNormalizer.splitScreenInput(codeQuestion)
        assertTrue("Lowercase code lines must not be split as A/B options, got ${parsed.options}", parsed.options.isEmpty())
        assertTrue(parsed.stem.contains("a = 1;"))
    }

    @Test
    fun `selectOptionQueryTokens extracts informative tokens from choice options`() {
        val opts = listOf(
            BankOption("A", "二叉树最多有两个子节点"),
            BankOption("B", "红黑树是自平衡二叉查找树")
        )
        val tokens = TextNormalizer.selectOptionQueryTokens(opts, maxTokens = 8)
        assertTrue(tokens.isNotEmpty())
        assertTrue(tokens.size <= 8)
        assertTrue(tokens.any { it.contains("二叉") || it.contains("红黑") })
    }

    @Test
    fun `hasPolarityOrNumberDifference catches negation and numeric flips`() {
        assertTrue(
            TextNormalizer.hasPolarityOrNumberDifference(
                TextNormalizer.normalizeStem("下列关于操作系统进程与线程的说法中正确的是"),
                TextNormalizer.normalizeStem("下列关于操作系统进程与线程的说法中不正确的是")
            )
        )
        assertTrue(
            TextNormalizer.hasPolarityOrNumberDifference(
                TextNormalizer.normalizeStem("TCP 建立连接需要三次握手"),
                TextNormalizer.normalizeStem("TCP 释放连接需要四次挥手")
            )
        )
        assertTrue(
            TextNormalizer.hasPolarityOrNumberDifference(
                TextNormalizer.normalizeStem("HTTP 默认端口是 80"),
                TextNormalizer.normalizeStem("HTTPS 默认端口是 443")
            )
        )
        assertFalse(
            TextNormalizer.hasPolarityOrNumberDifference(
                TextNormalizer.normalizeStem("OSI模型中负责端到端可靠传输的是哪一层"),
                TextNormalizer.normalizeStem("OSI模型中负责端到端可靠传榆的是哪一层")
            )
        )
        // Semantic signature codepoint digits (e.g. SYNTAX:28) must not leak into polarity/number guard
        assertFalse(
            TextNormalizer.hasPolarityOrNumberDifference(
                TextNormalizer.normalizeStem("Evaluate x*(y+z) carefully"),
                TextNormalizer.normalizeStem("Evaluate x*y+z carefully")
            )
        )
    }

    @Test
    fun `spaceless Chinese blanks and typographic quotes normalize safely while keeping code parentheses and literals`() {
        val underscore = TextNormalizer.normalizeStem("HTTP默认端口是____")
        val fullwidthEmpty = TextNormalizer.normalizeStem("HTTP默认端口是（）")
        val halfwidthAfterCjk = TextNormalizer.normalizeStem("HTTP默认端口是()")
        val leadingFullwidth = TextNormalizer.normalizeStem("（）是面向连接的协议")
        val leadingUnderscore = TextNormalizer.normalizeStem("____是面向连接的协议")
        val squareFullwidth = TextNormalizer.normalizeStem("【】是面向连接的协议")

        assertEquals(underscore, fullwidthEmpty)
        assertEquals(underscore, halfwidthAfterCjk)
        assertEquals(leadingUnderscore, leadingFullwidth)
        assertEquals(leadingUnderscore, squareFullwidth)

        // Code call foo() and Python empty tuple () / list [] keep semantic symbols
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("Call foo() in Python", "Call foo in Python"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("() 表示空元组", "[] 表示空元组"))

        // Typographic curly quotes match ASCII straight quotes; string literal vs bare number remains distinct
        assertFalse(TextNormalizer.hasSemanticSymbolDifference("关于“TCP”协议，What’s the port?", "关于\"TCP\"协议，What's the port?"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("'5' + 1", "5 + 1"))
        assertTrue(TextNormalizer.hasSemanticSymbolDifference("'a'", "\"a\""))

        // Pure symbol stem has zero searchable length
        assertEquals(0, TextNormalizer.normalizedTextLength(TextNormalizer.normalizeStem("()")))
        assertEquals(0, TextNormalizer.normalizedTextLength(TextNormalizer.normalizeStem("---")))
    }
}
