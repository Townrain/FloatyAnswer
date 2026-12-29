package com.hwb.aianswerer.models

import org.junit.Assert.assertEquals
import org.junit.Test

class AnswerCopyFormatterTest {

    private fun answer(text: String, type: String = "选择题") = AIAnswer("题目", type, text)

    @Test
    fun `选择题带选项内容时只保留选项字母`() {
        assertEquals("B", answer("B. 任天堂").toPureCopyAnswer())
        assertEquals("B", answer("B、任天堂").toPureCopyAnswer())
        assertEquals("B", answer("B. 任天堂（正确选项）").toPureCopyAnswer())
        assertEquals("B", answer("答案：B. 任天堂").toPureCopyAnswer())
        assertEquals("B", answer("正确答案是B").toPureCopyAnswer())
        assertEquals("B", answer("选B").toPureCopyAnswer())
        assertEquals("B", answer("故选B").toPureCopyAnswer())
        assertEquals("B", answer("本题选B").toPureCopyAnswer())
        assertEquals("B", answer("b").toPureCopyAnswer())
        assertEquals("B", answer("B").toPureCopyAnswer())
    }

    @Test
    fun `常见答案前缀与选项标记都应剥离`() {
        val variants = listOf(
            "选择B", "选项B", "应选择B", "故选择B", "本题选择B",
            "答案选B", "答案：选B", "答案：选择B", "答案选：B", "答案：选项B",
            "正确答案选B", "参考答案：B", "标准答案：B", "本题答案：B",
            "正确选项：B", "正确选项为B", "故选：B", "本题选：B",
            "答案应选B", "答案应该选择B", "答案：正确选项B", "正确选项应该为B",
            "选择题：B", "答案：选择题B", "b. 任天堂"
        )
        variants.forEach { raw ->
            assertEquals("应把 '$raw' 提取为 B", "B", answer(raw).toPureCopyAnswer())
        }
    }

    @Test
    fun `多选题保留所有选项字母`() {
        assertEquals("AC", answer("A、C").toPureCopyAnswer())
        assertEquals("AC", answer("A, C").toPureCopyAnswer())
        assertEquals("AC", answer("A C").toPureCopyAnswer())
        assertEquals("ABC", answer("ABC").toPureCopyAnswer())
        assertEquals("ACD", answer("A、C、D").toPureCopyAnswer())
        assertEquals("AC", answer("A和C").toPureCopyAnswer())
        assertEquals("AC", answer("A及C").toPureCopyAnswer())
        assertEquals("AC", answer("A与C").toPureCopyAnswer())
        assertEquals("AC", answer("A;C").toPureCopyAnswer())
        assertEquals("AC", answer("A；C").toPureCopyAnswer())
        assertEquals("AC", answer("A-C").toPureCopyAnswer())
        assertEquals("AC", answer("A：C").toPureCopyAnswer())
        assertEquals("AC", answer("a、c").toPureCopyAnswer())
        assertEquals("AC", answer("a,c").toPureCopyAnswer())
        assertEquals("AC", answer("a c").toPureCopyAnswer())
        assertEquals("AC", answer("a and c").toPureCopyAnswer())
        assertEquals("AC", answer("A and C are correct").toPureCopyAnswer())
        assertEquals("AC", answer("ac").toPureCopyAnswer())
        assertEquals("ABC", answer("abc").toPureCopyAnswer())
        assertEquals("AC", answer("A、C均正确").toPureCopyAnswer())
        assertEquals("AC", answer("a、c均正确").toPureCopyAnswer())
        assertEquals("AC", answer("A. 甲 C. 丙").toPureCopyAnswer())
        assertEquals("AC", answer("A. 甲；C. 丙").toPureCopyAnswer())
        assertEquals("ACD", answer("A. 甲 C. 丙 D. 丁").toPureCopyAnswer())
        assertEquals("AC", answer("a. 甲 c. 丙").toPureCopyAnswer())
        assertEquals("AC", answer("a. 甲 C. 丙").toPureCopyAnswer())
    }

    @Test
    fun `English option lists accept an Oxford comma and mixed-case conjunction`() {
        assertEquals("ACE", answer("A, C, and E", "multiple choice").toPureCopyAnswer())
        assertEquals("ACE", answer("A, C, And E are correct.", "multiple choice").toPureCopyAnswer())
        assertEquals("AC", answer("A And C", "multiple choice").toPureCopyAnswer())
    }

    @Test
    fun `选择题提取不到字母时原样保留`() {
        assertEquals("正确", answer("正确").toPureCopyAnswer())
        assertEquals("Apple", answer("Apple").toPureCopyAnswer())
        assertEquals("apple", answer("apple").toPureCopyAnswer())
        assertEquals("无法确定", answer("无法确定").toPureCopyAnswer())
    }

    @Test
    fun `选择题不把解释中的英文单词当作选项`() {
        assertEquals("B", answer("B. Apple is A fruit").toPureCopyAnswer())
        assertEquals("B", answer("B（A选项错误）").toPureCopyAnswer())
        assertEquals("B", answer("B. 任天堂（A选项错误）").toPureCopyAnswer())
        assertEquals("B", answer("B. 任天堂 and A fruit").toPureCopyAnswer())
        assertEquals("AC", answer("A. 甲 C. 丙（D选项错误）").toPureCopyAnswer())
    }

    @Test
    fun `选项正文中的大写字母不应被误认作其他选项`() {
        // 报告复现用例：独立大写字母出现在选项正文里，不能靠全局扫描字母提取。
        assertEquals("B", answer("B. 维生素C").toPureCopyAnswer())
        assertEquals("B", answer("B. A型血").toPureCopyAnswer())
        assertEquals("B", answer("B、DNA").toPureCopyAnswer())
        assertEquals("B", answer("B、BAD").toPureCopyAnswer())
        assertEquals("B", answer("B、CAB").toPureCopyAnswer())
        assertEquals("AC", answer("A. Apple C. Cherry").toPureCopyAnswer())
        assertEquals("AC", answer("A. 甲 C. 丙").toPureCopyAnswer())
        assertEquals("AC", answer("A、C").toPureCopyAnswer())
    }

    @Test
    fun `括号选项标记与英文缩写不应干扰提取`() {
        assertEquals("AC", answer("(A) Apple (C) Cherry").toPureCopyAnswer())
        assertEquals("AC", answer("（A）甲 （C）丙").toPureCopyAnswer())
        assertEquals("AC", answer("（A）甲（C）丙").toPureCopyAnswer())
        assertEquals("AC", answer("(A)Apple(C)Cherry").toPureCopyAnswer())
        assertEquals("AC", answer("A) 甲 C) 丙").toPureCopyAnswer())
        assertEquals("B", answer("B. U.S.A.").toPureCopyAnswer())
        assertEquals("B", answer("B. A.M.").toPureCopyAnswer())
    }

    @Test
    fun `选项列表的尾标点与正确性说明不应吞掉选项`() {
        assertEquals("AC", answer("A C.").toPureCopyAnswer())
        assertEquals("AC", answer("A, C。").toPureCopyAnswer())
        assertEquals("AC", answer("AC.").toPureCopyAnswer())
        assertEquals("AC", answer("A、C两项均正确").toPureCopyAnswer())
        assertEquals("AC", answer("A、C两项都对").toPureCopyAnswer())
        assertEquals("AC", answer("A、C两个都正确").toPureCopyAnswer())
        assertEquals("AC", answer("A、C（正确）").toPureCopyAnswer())
        assertEquals("AC", answer("A、C，均正确").toPureCopyAnswer())
        assertEquals("AC", answer("A and C are the correct answers").toPureCopyAnswer())
        assertEquals("AC", answer("A and C are both correct").toPureCopyAnswer())
        assertEquals("B", answer("B、U.S.A.").toPureCopyAnswer())
        assertEquals("B", answer("B、A.M.").toPureCopyAnswer())
        // 选项字母只收敛到 A-H；I 开头不再按选项提取，保持原样。
        assertEquals("I. 选项", answer("I. 选项").toPureCopyAnswer())
    }

    @Test
    fun `填空题和问答题原样输出`() {
        assertEquals("叶绿体；光；二氧化碳", answer("叶绿体；光；二氧化碳", "填空题").toPureCopyAnswer())
        assertEquals("  叶绿体  ".trim(), answer("  叶绿体  ", "填空题").toPureCopyAnswer())
        val essay = "物体在不受外力作用时，将保持静止或匀速直线运动状态。"
        assertEquals(essay, answer(essay, "问答题").toPureCopyAnswer())
        // 非选择题不按选项字母规则剥离内容
        assertEquals("B. 任天堂", answer("B. 任天堂", "问答题").toPureCopyAnswer())
    }

    @Test
    fun `题型未知或为空时原样输出`() {
        assertEquals("B. 任天堂", answer("B. 任天堂", "").toPureCopyAnswer())
        assertEquals("B. 任天堂", answer("B. 任天堂", "未知题型").toPureCopyAnswer())
    }

    @Test
    fun `判断题保留判断结果`() {
        assertEquals("正确", answer("正确", "判断题").toPureCopyAnswer())
        assertEquals("A", answer("A. 正确", "判断题").toPureCopyAnswer())
    }

    @Test
    fun `多题自动复制文本每题一行且不带题号`() {
        val answers = listOf(
            answer("B. 任天堂"),
            answer("叶绿体；光；二氧化碳", "填空题")
        )
        assertEquals("B\n叶绿体；光；二氧化碳", buildAutoCopyText(answers))
    }

    @Test
    fun `自动复制文本忽略空答案`() {
        assertEquals("B", buildAutoCopyText(listOf(answer("B. 任天堂"), answer("  ", "填空题"))))
        assertEquals("", buildAutoCopyText(emptyList()))
    }
}
