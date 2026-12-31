package com.hwb.aianswerer.bank

import com.hwb.aianswerer.bank.importer.BankImportRouter
import com.hwb.aianswerer.bank.importer.DelimitedTableImporter
import com.hwb.aianswerer.bank.importer.PlainTextQuizImporter
import com.hwb.aianswerer.bank.importer.ShirohaJsonImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯文本题库解析器 Clean-Room 回归测试集（29 组覆盖标准、紧凑、尾部答案、双文件合并、编号解析守卫与代码防误拆）。
 */
class PlainTextQuizImporterTest {

    private fun parse(text: String) =
        PlainTextQuizImporter.parseText(bankId = "b1", bankName = "测试题库", rawText = text)

    @Test
    fun `01 standard numbered single choice with answer and analysis`() {
        val text = """
            1. OSI模型中负责端到端可靠传输的是哪一层？
            A. 网络层
            B. 传输层
            C. 会话层
            D. 应用层
            答案：B
            解析：TCP 位于传输层，提供可靠传输。
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        val q = res.questions[0]
        assertEquals(QuestionType.SINGLE, q.questionType)
        assertEquals(4, q.options.size)
        assertEquals(listOf("B"), q.answer)
        assertEquals("TCP 位于传输层，提供可靠传输。", q.analysis)
    }

    @Test
    fun `02 chinese Di-N-Ti numbering with bracketed answer and analysis`() {
        val text = """
            第1题：地球是太阳系中的第几颗行星？
            A、第一颗
            B、第二颗
            C、第三颗
            D、第四颗
            【答案】C
            【解析】水金地火木土天海。
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(listOf("C"), res.questions[0].answer)
        assertEquals("水金地火木土天海。", res.questions[0].analysis)
    }

    @Test
    fun `03 parenthesized half-width and full-width numbering`() {
        val text = """
            (1) HTTP 默认端口是？
            A. 21
            B. 80
            答案: B

            （2）HTTPS 默认端口是？
            A. 443
            B. 8080
            答案: A
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertEquals(listOf("A"), res.questions[1].answer)
    }

    @Test
    fun `04 Q-prefixed numbering`() {
        val text = """
            Q1: What protocol resolves IP to MAC?
            A. DNS
            B. ARP
            Answer: B
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
    }

    @Test
    fun `05 multiple choice with compact answer letters`() {
        val text = """
            1. （多选题）以下哪些属于传输层协议？
            A. TCP
            B. UDP
            C. IP
            D. SCTP
            答案：ABD
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(QuestionType.MULTIPLE, res.questions[0].questionType)
        assertEquals(listOf("A", "B", "D"), res.questions[0].answer)
    }

    @Test
    fun `06 multiple choice with separated Chinese delimiters`() {
        val text = """
            1. 面向对象的三大基本特征包括？
            A. 封装
            B. 继承
            C. 多态
            D. 指针
            正确答案：A、B、C
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(QuestionType.MULTIPLE, res.questions[0].questionType)
        assertEquals(listOf("A", "B", "C"), res.questions[0].answer)
    }

    @Test
    fun `07 inline options on single line`() {
        val text = """
            1. 下列哪种数据结构遵循先进先出原则？
            A. 栈  B. 队列  C. 堆  D. 二叉树
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(4, res.questions[0].options.size)
        assertEquals("队列", res.questions[0].options[1].text)
        assertEquals(listOf("B"), res.questions[0].answer)
    }

    @Test
    fun `08 parenthesized inline options`() {
        val text = """
            1. Linux 中查看当前目录路径的命令是？
            (A) ls (B) pwd (C) cd (D) rm
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(4, res.questions[0].options.size)
        assertEquals("pwd", res.questions[0].options[1].text)
    }

    @Test
    fun `09 compact inline answer inside stem parentheses blanks stem cleanly`() {
        val text = """
            1. OSI 模型中提供路由选择功能的是（B）。
            A. 数据链路层
            B. 网络层
            C. 传输层
            D. 表示层
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        val q = res.questions[0]
        assertEquals(listOf("B"), q.answer)
        assertTrue("Stem should blank out inline answer", !q.stem.contains("（B）"))
    }

    @Test
    fun `10 compact judge questions with checkmark and cross symbols`() {
        val text = """
            1. TCP 是面向连接的可靠传输协议。（√）
            2. UDP 需要经过三次握手建立连接。（×）
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(QuestionType.JUDGE, res.questions[0].questionType)
        assertEquals(listOf("正确"), res.questions[0].answer)
        assertEquals(QuestionType.JUDGE, res.questions[1].questionType)
        assertEquals(listOf("错误"), res.questions[1].answer)
    }

    @Test
    fun `11 compact judge questions with Chinese Dui and Cuo`() {
        val text = """
            1. 进程是操作系统资源分配的基本单位。（对）
            2. 线程之间不共享进程的地址空间。（错）
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(listOf("正确"), res.questions[0].answer)
        assertEquals(listOf("错误"), res.questions[1].answer)
    }

    @Test
    fun `12 explicit judge answers true false and Chinese`() {
        val text = """
            1. 死锁的四个必要条件缺一不可。
            答案：正确

            2. 快速排序在最坏情况下的时间复杂度是 O(n log n)。
            Answer: false
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(listOf("正确"), res.questions[0].answer)
        assertEquals(listOf("错误"), res.questions[1].answer)
    }

    @Test
    fun `13 section headers propagate QuestionType context`() {
        val text = """
            一、填空题
            1. 光合作用的主要场所是____。
            答案：叶绿体

            二、简答题
            1. 简述牛顿第一定律。
            答案：物体不受外力作用时保持静止或匀速直线运动状态。
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(QuestionType.BLANK, res.questions[0].questionType)
        assertEquals(QuestionType.SHORT, res.questions[1].questionType)
    }

    @Test
    fun `14 multi-blank answer split by Chinese semicolon`() {
        val text = """
            1. （填空题）TCP 建连需要____次握手，断连需要____次挥手。
            答案：三；四
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(QuestionType.BLANK, res.questions[0].questionType)
        assertEquals(listOf("三", "四"), res.questions[0].answer)
    }

    @Test
    fun `15 short answer with multiline body and multiline analysis`() {
        val text = """
            1. （简答题）请说明 HTTP 与 HTTPS 的主要区别？
            答案：HTTPS 在 HTTP 基础上加入了 SSL/TLS 加密层。
            默认端口分别为 80 和 443。
            解析：加密传输可防止中间人窃听。
            同时需要数字证书验证身份。
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertTrue(res.questions[0].answer.first().contains("80 和 443"))
        assertTrue(res.questions[0].analysis.contains("数字证书"))
    }

    @Test
    fun `16 inline answer and analysis on same line`() {
        val text = """
            1. 下列哪个协议用于发送电子邮件？
            A. POP3
            B. SMTP
            答案：B 解析：SMTP 负责邮件发送，POP3/IMAP 负责接收。
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertEquals("SMTP 负责邮件发送，POP3/IMAP 负责接收。", res.questions[0].analysis)
    }

    @Test
    fun `17 numbered analysis guard prevents splitting Q1 analysis steps into fake questions`() {
        val text = """
            1. 关于虚拟内存的说法正确的是？
            A. 虚拟内存容量受物理内存限制
            B. 虚拟内存通过页表映射物理页框
            答案：B
            解析：
            1. 虚拟内存突破了物理内存容量限制
            2. 操作系统借助页表与缺页中断实现按需调页

            2. 以下哪种算法可能导致饥饿？
            A. 先来先服务
            B. 短作业优先
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals("Numbered analysis steps must NOT split into extra questions", 2, res.questions.size)
        assertTrue(res.questions[0].analysis.contains("1. 虚拟内存突破了物理内存容量限制"))
        assertTrue(res.questions[0].analysis.contains("2. 操作系统借助页表与缺页中断实现按需调页"))
        assertEquals(listOf("B"), res.questions[1].answer)
    }

    @Test
    fun `18 numbered analysis guard on Q10 preserves points 1-3 and cleanly starts Q11`() {
        val text = """
            10. 关于 B+ 树索引的说法正确的是？
            A. 非叶子节点存储完整行记录
            B. 叶子节点通过指针顺序相连
            答案：B
            解析：
            1. B+ 树非叶子节点仅存索引键
            2. 所有数据记录都在叶子节点
            3. 叶子链表便于范围查询
            11. 数据库事务的 ACID 中 I 代表什么？
            A. 原子性
            B. 隔离性
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertTrue(res.questions[0].analysis.contains("3. 叶子链表便于范围查询"))
        assertTrue(res.questions[1].stem.contains("ACID"))
    }

    @Test
    fun `19 code fence guard preserves code snippet with numbered comments and member calls`() {
        val text = """
            1. 阅读以下 Java 代码，其输出结果是什么？
            ```java
            public class Demo {
                // 1. 初始化字符串
                String a = "hello";
                int n = a.length();
            }
            ```
            A. 4
            B. 5
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertTrue(res.questions[0].stem.contains("a.length()"))
        assertEquals(2, res.questions[0].options.size)
        assertEquals(listOf("B"), res.questions[0].answer)
    }

    @Test
    fun `20 unfenced indented code lines are not misparsed as options or questions`() {
        val text = """
            1. 下面代码段的时间复杂度是？
                for (int i = 0; i < n; i++) {
                    a.toString();
                }
            A. O(1)
            B. O(n)
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertTrue(res.questions[0].stem.contains("for (int i = 0; i < n; i++)"))
        assertEquals(2, res.questions[0].options.size)
        assertEquals(listOf("B"), res.questions[0].answer)
    }

    @Test
    fun `21 trailing answer section merges numbered answers back to questions`() {
        val text = """
            1. SQL 中用于去重的关键字是？
            A. UNIQUE
            B. DISTINCT
            2. 下列属于 NoSQL 数据库的是？
            A. Redis
            B. MongoDB
            C. MySQL

            参考答案
            1. B
            2. AB
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertEquals(listOf("A", "B"), res.questions[1].answer)
        assertEquals(QuestionType.MULTIPLE, res.questions[1].questionType)
    }

    @Test
    fun `22 trailing answer section supports compact range 1-5 ABCDA`() {
        val text = """
            1. 题目一？
            A. 甲
            B. 乙
            2. 题目二？
            A. 甲
            B. 乙
            3. 题目三？
            A. 甲
            B. 乙
            4. 题目四？
            A. 甲
            B. 乙
            5. 题目五？
            A. 甲
            B. 乙

            === 答案 ===
            1-5: ABABA
        """.trimIndent()
        val res = parse(text)
        assertEquals(5, res.questions.size)
        assertEquals(listOf("A"), res.questions[0].answer)
        assertEquals(listOf("B"), res.questions[1].answer)
        assertEquals(listOf("A"), res.questions[2].answer)
        assertEquals(listOf("B"), res.questions[3].answer)
        assertEquals(listOf("A"), res.questions[4].answer)
    }

    @Test
    fun `23 trailing answer section supports inline pairs 1A 2B 3C`() {
        val text = """
            1. 问题一？
            A. 一
            B. 二
            2. 问题二？
            A. 一
            B. 二
            3. 问题三？
            A. 一
            B. 二
            C. 三

            标准答案
            1.A  2.B  3.C
        """.trimIndent()
        val res = parse(text)
        assertEquals(3, res.questions.size)
        assertEquals(listOf("A"), res.questions[0].answer)
        assertEquals(listOf("B"), res.questions[1].answer)
        assertEquals(listOf("C"), res.questions[2].answer)
    }

    @Test
    fun `24 trailing answer section merges per-item analysis`() {
        val text = """
            1. DNS 默认使用哪个传输层协议进行常规查询？
            A. TCP
            B. UDP

            答案与解析
            1. B 解析：常规 DNS 查询报文短小，优先使用 UDP 53 端口。
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertTrue(res.questions[0].analysis.contains("UDP 53"))
    }

    @Test
    fun `25 dual-file merge combines separate questions file and answers file`() {
        val qText = """
            1. Git 中创建并切换新分支的命令是？
            A. git branch
            B. git checkout -b
            2. Docker 镜像是只读模板。
        """.trimIndent()
        val aText = """
            1. B
            解析：git switch -c 或 git checkout -b 均可创建并切换。
            2. 正确
        """.trimIndent()
        val res = PlainTextQuizImporter.parseDualFiles(
            bankId = "b1",
            bankName = "开发工具题库",
            questionsStream = { qText.byteInputStream() },
            answersStream = { aText.byteInputStream() }
        )
        assertEquals(2, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertTrue(res.questions[0].analysis.contains("git switch -c"))
        assertEquals(QuestionType.JUDGE, res.questions[1].questionType)
        assertEquals(listOf("正确"), res.questions[1].answer)
    }

    @Test
    fun `26 unnumbered questions separated by blank lines`() {
        val text = """
            水的化学式是什么？
            A. H2O
            B. CO2
            答案：A

            二氧化碳的化学式是什么？
            A. O2
            B. CO2
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(2, res.questions.size)
        assertEquals(listOf("A"), res.questions[0].answer)
        assertEquals(listOf("B"), res.questions[1].answer)
    }

    @Test
    fun `27 multiline wrapped option text concatenates cleanly`() {
        val text = """
            1. 关于 RESTful API 设计规范的描述正确的是？
            A. 所有请求都必须使用 POST
            B. GET 请求应当保持幂等性，
            不应产生服务端副作用
            答案：B
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(2, res.questions[0].options.size)
        assertTrue(res.questions[0].options[1].text.contains("不应产生服务端副作用"))
    }

    @Test
    fun `28 answerless malformed question is skipped and counted in failedRows`() {
        val text = """
            1. 这道题漏掉了答案
            A. 选项一
            B. 选项二

            2. 这道题有完整答案？
            A. 选项一
            B. 选项二
            答案：A
        """.trimIndent()
        val res = parse(text)
        assertEquals(1, res.questions.size)
        assertEquals(1, res.failedRows)
        assertEquals(listOf("A"), res.questions[0].answer)
    }

    @Test
    fun `29 router selects PlainTextQuizImporter for txt without stealing json or csv`() {
        val txtStrategy = BankImportRouter.detectStrategy("exam.txt") {
            "1. 题目？\nA. 甲\nB. 乙\n答案：A".byteInputStream()
        }
        assertEquals(PlainTextQuizImporter.id, txtStrategy?.id)

        val jsonStrategy = BankImportRouter.detectStrategy("exam.json") {
            """{"name":"t","questions":[]}""".byteInputStream()
        }
        assertEquals(ShirohaJsonImporter.id, jsonStrategy?.id)

        val csvStrategy = BankImportRouter.detectStrategy("exam.csv") {
            "题目,A,B,答案\n题1,甲,乙,A".byteInputStream()
        }
        assertEquals(DelimitedTableImporter.id, csvStrategy?.id)
    }

    @Test
    fun `30 compact no-blank-line quiz with Q1 single-line analysis does not swallow Q2 and Q3`() {
        val text = """
            1. 进程是操作系统资源分配的基本单位。
            答案：对
            解析：进程拥有独立地址空间。
            2. 线程是 CPU 调度的基本单位。
            答案：对
            解析：线程共享进程资源。
            3. 死锁具有四个必要条件。
            答案：对
        """.trimIndent()
        val res = parse(text)
        assertEquals("Compact questions after single-line analysis must NOT be swallowed", 3, res.questions.size)
        assertTrue(res.questions[0].stem.contains("进程"))
        assertTrue(res.questions[1].stem.contains("线程"))
        assertTrue(res.questions[2].stem.contains("死锁"))
        assertEquals("进程拥有独立地址空间。", res.questions[0].analysis)
        assertEquals("线程共享进程资源。", res.questions[1].analysis)
    }

    @Test
    fun `31 standalone per-question reference answer and analysis headings do not truncate remaining questions`() {
        val text = """
            1. OSI 模型中负责可靠传输的是哪一层？
            A. 网络层
            B. 传输层
            参考答案
            B
            答案解析
            TCP 位于传输层。

            2. HTTP 默认端口是多少？
            A. 80
            B. 443
            参考答案
            A
            答案解析
            HTTP 使用 80 端口。
        """.trimIndent()
        val res = parse(text)
        assertEquals("Per-question standalone 参考答案/答案解析 must NOT truncate Q2", 2, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertEquals("TCP 位于传输层。", res.questions[0].analysis)
        assertEquals(listOf("A"), res.questions[1].answer)
        assertEquals("HTTP 使用 80 端口。", res.questions[1].analysis)
    }

    @Test
    fun `32 multi-section trailing answer section with reset numbering maps each section accurately`() {
        val text = """
            一、单选题
            1. 负责可靠传输的协议是？
            A. UDP
            B. TCP
            2. 负责路由转发的是？
            A. 路由器
            B. 集线器

            二、多选题
            1. 以下属于传输层协议的是？
            A. TCP
            B. UDP
            C. IP
            2. 面向对象特征包括？
            A. 封装
            B. 继承
            C. 指针

            参考答案
            一、单选题
            1. B
            2. A
            二、多选题
            1. AB
            2. AB
        """.trimIndent()
        val res = parse(text)
        assertEquals(4, res.questions.size)
        assertEquals(listOf("B"), res.questions[0].answer)
        assertEquals(listOf("A"), res.questions[1].answer)
        assertEquals(listOf("A", "B"), res.questions[2].answer)
        assertEquals(listOf("A", "B"), res.questions[3].answer)
    }

    @Test
    fun `33 optionless judge quiz with standalone per-question reference answer headings is not truncated`() {
        val text = """
            1. TCP 是面向连接的可靠传输协议。
            参考答案
            正确

            2. UDP 需要经过三次握手建立连接。
            参考答案
            错误

            3. HTTP 默认端口是 80。
            参考答案
            正确
        """.trimIndent()
        val res = parse(text)
        assertEquals("All 3 optionless judge questions must be preserved", 3, res.questions.size)
        assertEquals(listOf("正确"), res.questions[0].answer)
        assertEquals(listOf("错误"), res.questions[1].answer)
        assertEquals(listOf("正确"), res.questions[2].answer)
    }

    @Test
    fun `34 reset-numbered multi-section quiz with missing section 2 answers does not leak section 1 answers`() {
        val text = """
            一、单选题
            1. 负责可靠传输的协议是？
            A. UDP
            B. TCP

            二、多选题
            1. 面向对象特征包括？
            A. 封装
            B. 继承

            参考答案
            1. B
        """.trimIndent()
        val res = parse(text)
        assertEquals("Only section 1 Q1 has an answer; section 2 Q1 must NOT steal section 1's answer", 1, res.questions.size)
        assertEquals(1, res.failedRows)
        assertTrue(res.questions[0].stem.contains("可靠传输"))
        assertEquals(listOf("B"), res.questions[0].answer)
    }
}
