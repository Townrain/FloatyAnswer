package com.hwb.aianswerer.bank

import com.hwb.aianswerer.bank.importer.BankImportRouter
import com.hwb.aianswerer.bank.importer.DelimitedTableImporter
import com.hwb.aianswerer.bank.importer.FieldMapping
import com.hwb.aianswerer.bank.importer.ShirohaJsonImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.Charset

class BankImporterTest {

    @Test
    fun `imports Shiroha wrapped JSON with options and blankAnswers`() {
        val json = """
            {
              "name": "计算机网络精选",
              "questions": [
                {
                  "type": "single",
                  "question": "OSI模型中负责端到端可靠传输的是哪一层？",
                  "options": [
                    { "key": "A", "text": "网络层" },
                    { "key": "B", "text": "传输层" }
                  ],
                  "answer": ["B"],
                  "blankAnswers": [],
                  "analysis": "传输层（TCP）提供端到端可靠传输。",
                  "category": "网络"
                },
                {
                  "type": "blank",
                  "question": "HTTP 默认端口是____，HTTPS 默认端口是____。",
                  "options": [],
                  "answer": [],
                  "blankAnswers": [["80"], ["443"]],
                  "analysis": "常见端口"
                }
              ]
            }
        """.trimIndent()

        val preview = BankImportRouter.preview("net.json", { json.byteInputStream() })
        assertEquals(ShirohaJsonImporter.id, preview.strategyId)
        assertEquals("计算机网络精选", preview.suggestedBankName)
        assertFalse(preview.needsManualMapping)
        assertEquals(2, preview.totalEstimatedRows)

        val parsed = ShirohaJsonImporter.parseAll("b1", "net.json", { json.byteInputStream() })
        assertEquals(2, parsed.questions.size)
        assertEquals(0, parsed.failedRows)
        assertEquals(QuestionType.SINGLE, parsed.questions[0].questionType)
        assertEquals(listOf("B"), parsed.questions[0].answer)
        assertEquals(QuestionType.BLANK, parsed.questions[1].questionType)
        assertEquals(listOf("80", "443"), parsed.questions[1].answer)
        assertEquals(listOf(listOf("80"), listOf("443")), parsed.questions[1].blankAnswers)
    }

    @Test
    fun `imports flat JSON with aliases, object options, string array options, and malformed rows`() {
        val json = """
            [
              {
                "题干": "Java 中哪个关键字用于继承？",
                "options": { "A": "implements", "B": "extends" },
                "正确答案": "B",
                "解析": "类继承使用 extends"
              },
              {
                "题干": "下列属于面向对象特性的是？",
                "options": ["A. 封装", "B. 继承", "C. 多态", "D. 指针"],
                "正确答案": "A、B、C"
              },
              {
                "题干": "",
                "正确答案": "A"
              },
              "broken_non_object_entry"
            ]
        """.trimIndent()

        val parsed = ShirohaJsonImporter.parseAll("b1", "flat.json", { json.byteInputStream() })
        assertEquals(2, parsed.questions.size)
        assertEquals(2, parsed.failedRows)
        assertEquals(QuestionType.SINGLE, parsed.questions[0].questionType)
        assertEquals(listOf("B"), parsed.questions[0].answer)
        assertEquals(QuestionType.MULTIPLE, parsed.questions[1].questionType)
        assertEquals(listOf("A", "B", "C"), parsed.questions[1].answer)
    }

    @Test
    fun `imports JSONL resiliently skipping corrupt lines`() {
        val jsonl = """
            {"question":"TCP 是无连接协议吗？","type":"judge","answer":false}
            {invalid json line
            {"question":"UDP 首部长度固定为几字节？","type":"short","answer":"8字节"}
        """.trimIndent()

        val parsed = ShirohaJsonImporter.parseAll("b1", "data.jsonl", { jsonl.byteInputStream() })
        assertEquals(2, parsed.questions.size)
        assertEquals(1, parsed.failedRows)
        assertEquals(QuestionType.JUDGE, parsed.questions[0].questionType)
        assertEquals(listOf("错误"), parsed.questions[0].answer)
    }

    @Test
    fun `streams CSV with UTF-8 BOM, quoted multiline cells, escaped quotes, and A-D columns`() {
        val csv = "\uFEFF题目,A,B,C,D,答案,解析\r\n" +
            "\"第一行题干\n第二行补充，含\"\"引号\"\"\",网络层,传输层,会话层,应用层,B,\"解析，带逗号\"\r\n" +
            "缺少答案的脏行,甲,乙,丙,丁,,\r\n"

        val preview = BankImportRouter.preview("quiz.csv", { csv.byteInputStream() })
        assertEquals(DelimitedTableImporter.id, preview.strategyId)
        assertFalse(preview.needsManualMapping)
        assertEquals(2, preview.totalEstimatedRows)

        val parsed = DelimitedTableImporter.parseAll("b1", "quiz.csv", { csv.byteInputStream() })
        assertEquals(1, parsed.questions.size)
        assertEquals(1, parsed.failedRows)
        val q = parsed.questions[0]
        assertTrue(q.stem.contains("第一行题干\n第二行补充，含\"引号\""))
        assertEquals(4, q.options.size)
        assertEquals(listOf("B"), q.answer)
        assertEquals("解析，带逗号", q.analysis)
    }

    @Test
    fun `CSV auto-detects GBK encoding and supports manual field mapping`() {
        val gbk = Charset.forName("GBK")
        val csvText = "col_x,col_y\n中国的首都是哪里？,北京\n"
        val bytes = csvText.toByteArray(gbk)

        val autoPreview = DelimitedTableImporter.preview("gbk.csv", { ByteArrayInputStream(bytes) })
        assertTrue("Unknown column names should require manual mapping", autoPreview.needsManualMapping)
        assertEquals(listOf("col_x", "col_y"), autoPreview.detectedFields)

        val manual = FieldMapping(stemField = "col_x", answerField = "col_y")
        val parsed = DelimitedTableImporter.parseAll("b1", "gbk.csv", { ByteArrayInputStream(bytes) }, mappingOverride = manual)
        assertEquals(1, parsed.questions.size)
        assertEquals("中国的首都是哪里？", parsed.questions[0].stem)
        assertEquals(listOf("北京"), parsed.questions[0].answer)
    }

    @Test
    fun `large UTF-8 Chinese CSV split mid-character at 16KB sample boundary decodes cleanly as UTF-8`() {
        // 构造无 BOM UTF-8 中文 CSV，精确让第 16384 字节落在 3 字节中文字符中间（测试 1 字节和 2 字节两种截断偏移）
        for (padSpaces in 0..2) {
            val sb = StringBuilder()
            sb.append("题目,A,B,答案\n")
            sb.append(" ".repeat(padSpaces))
            var idx = 1
            while (sb.toString().toByteArray(Charsets.UTF_8).size < 20_000) {
                sb.append("第${idx}题：计算机网络传输层协议核心特性说明，可靠传输甲,网络层,传输层,B\n")
                idx++
            }
            val bytes = sb.toString().toByteArray(Charsets.UTF_8)
            assertTrue(bytes.size > 16 * 1024)

            val preview = DelimitedTableImporter.preview("large_utf8.csv", { ByteArrayInputStream(bytes) })
            assertFalse("UTF-8 CSV must not be misdetected as GBK (pad=$padSpaces)", preview.warnings.any { it.contains("GB") })
            assertEquals("题目", preview.detectedFields.first())
            assertTrue(preview.sampleQuestions.first().stem.contains("计算机网络传输层协议"))

            val parsed = DelimitedTableImporter.parseAll("b1", "large_utf8.csv", { ByteArrayInputStream(bytes) })
            assertEquals(idx - 1, parsed.questions.size)
            assertEquals(0, parsed.failedRows)
            assertTrue(parsed.questions.last().stem.contains("计算机网络传输层协议"))
        }
    }

    @Test
    fun `explicitOptionalFields override clears auto-detected optionsField and analysisField`() {
        val csv = "题目,选项,答案,解析\n\"HTTP端口是？\",\"A. 80 | B. 443\",A,\"默认80端口\"\n"
        val initial = DelimitedTableImporter.preview("opt.csv", { csv.byteInputStream() })
        assertEquals("选项", initial.autoMapping.optionsField)
        assertEquals("解析", initial.autoMapping.analysisField)

        val cleared = initial.autoMapping.copy(
            optionsField = null,
            analysisField = null,
            explicitOptionalFields = true
        )
        val updated = DelimitedTableImporter.preview("opt.csv", { csv.byteInputStream() }, mappingOverride = cleared)
        assertEquals(null, updated.autoMapping.optionsField)
        assertEquals(null, updated.autoMapping.analysisField)
        assertEquals("", updated.sampleQuestions.first().analysis)
    }

    @Test
    fun `CSV explicit optionsField takes precedence over auto-detected A-B columns`() {
        val csv = "题目,A,B,合并选项,答案\n\"传输层协议是？\",干扰A,干扰B,\"A. IP | B. TCP\",B\n"
        val custom = FieldMapping(
            stemField = "题目",
            answerField = "答案",
            optionsField = "合并选项",
            explicitOptionalFields = true
        )
        val parsed = DelimitedTableImporter.parseAll("b1", "both.csv", { csv.byteInputStream() }, mappingOverride = custom)
        assertEquals(1, parsed.questions.size)
        assertEquals("IP", parsed.questions[0].options[0].text)
        assertEquals("TCP", parsed.questions[0].options[1].text)
    }
}
