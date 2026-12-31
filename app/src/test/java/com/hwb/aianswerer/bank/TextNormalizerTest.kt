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
    }
}
