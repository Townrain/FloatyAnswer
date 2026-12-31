package com.hwb.aianswerer.bank

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hwb.aianswerer.bank.importer.BankImportRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机 / 本地模拟器 Android SQLite + FTS4 集成测试：
 * 验证 10,000 题库导入、FTS4 检索召回、启用开关隔离、content_hash 去重、乱序选项拦截与删库清理。
 */
@RunWith(AndroidJUnit4::class)
class BankDatabaseAndMatcherInstrumentedTest {

    private lateinit var helper: BankDatabaseHelper
    private lateinit var repo: BankRepository
    private lateinit var matcher: BankMatcher
    private var mutationBumps = 0

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.deleteDatabase("test_local_bank.db")
        mutationBumps = 0
        helper = BankDatabaseHelper(ctx, "test_local_bank.db")
        repo = BankRepository(helper, onMutation = { mutationBumps++ })
        matcher = BankMatcher(repo)
    }

    @After
    fun tearDown() {
        helper.close()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.deleteDatabase("test_local_bank.db")
    }

    private fun buildQuestion(
        bankId: String,
        stem: String,
        options: List<BankOption>,
        answer: List<String>,
        type: QuestionType = QuestionType.SINGLE
    ): BankQuestion {
        val norm = TextNormalizer.normalizeStem(stem)
        return BankQuestion(
            bankId = bankId,
            questionType = type,
            stem = stem,
            normalizedStem = norm,
            stemHash = TextNormalizer.computeStemHash(norm),
            contentHash = TextNormalizer.computeContentHash(norm, options, answer),
            options = options,
            answer = answer
        )
    }

    @Test
    fun tenKBank_exactAndFuzzyFts4_enableFilter_dedupe_shuffledOptions() {
        val bank = repo.createBank("万题压测题库")
        val targetStem = "在计算机网络中负责端到端可靠字节流传输的协议是哪一个？"
        val targetOpts = listOf(
            BankOption("A", "IP协议"),
            BankOption("B", "TCP协议"),
            BankOption("C", "ARP协议"),
            BankOption("D", "ICMP协议")
        )

        val rows = ArrayList<BankQuestion>(10_005)
        for (i in 1..9_998) {
            val stem = "第${i}题：关于数据结构与算法编号${i}的知识点描述中，正确的是哪一项？"
            val opts = listOf(BankOption("A", "选项甲$i"), BankOption("B", "选项乙$i"))
            rows.add(buildQuestion(bank.id, stem, opts, listOf("A")))
        }
        // 目标题放在末尾（第 9999 行），专门检验深处 docid 不会被 LIMIT 截断漏召回
        val targetQ = buildQuestion(bank.id, targetStem, targetOpts, listOf("B"))
        rows.add(targetQ)
        // 重复题（与目标题完全相同，应被 content_hash 去重跳过）
        rows.add(targetQ)
        // 两道同为通用题干但选项不同的题（不应被误判重复！）
        rows.add(
            buildQuestion(
                bank.id,
                "下列说法正确的是（）",
                listOf(BankOption("A", "栈是后进先出"), BankOption("B", "队列是后进先出")),
                listOf("A")
            )
        )
        rows.add(
            buildQuestion(
                bank.id,
                "下列说法正确的是（）",
                listOf(BankOption("A", "二叉树最多有两个子节点"), BankOption("B", "图不能有环")),
                listOf("A")
            )
        )

        val stats = repo.insertQuestionsBatch(bank.id, rows, batchSize = 500)
        assertEquals(10_001, stats.inserted)
        assertEquals(1, stats.skippedDuplicates)
        assertEquals(10_001, repo.getBank(bank.id)?.questionCount)

        // 1. Stage 0 精确命中（末尾第 9999 行）
        val t0 = System.currentTimeMillis()
        val exactDecision = matcher.match(
            "$targetStem\nA. IP协议\nB. TCP协议\nC. ARP协议\nD. ICMP协议"
        )
        val exactElapsed = System.currentTimeMillis() - t0
        android.util.Log.i("BankBench", "10k exact Stage0 elapsed=${exactElapsed}ms")
        assertTrue("Expected ExactHit, got $exactDecision", exactDecision is BankMatchDecision.ExactHit)
        assertTrue("Exact lookup should be fast (<200ms), actual=${exactElapsed}ms", exactElapsed < 200)

        // 2. Stage 1 FTS4 模糊命中（带 OCR 噪声，仍能精准定位末尾第 9999 行）
        val t1 = System.currentTimeMillis()
        val fuzzyDecision = matcher.match(
            "在计算机网络中负责端到端可靠字节流传榆的协议是？\nA. IP协议\nB. TCP协议\nC. ARP协议\nD. ICMP协议"
        )
        val fuzzyElapsed = System.currentTimeMillis() - t1
        android.util.Log.i("BankBench", "10k fuzzy FTS4 Stage1 elapsed=${fuzzyElapsed}ms decision=$fuzzyDecision")
        assertTrue(
            "Fuzzy OCR match should hit ExactHit or NeedsRag, got $fuzzyDecision",
            fuzzyDecision is BankMatchDecision.ExactHit || fuzzyDecision is BankMatchDecision.NeedsRag
        )
        assertTrue("FTS4 fuzzy lookup should be fast (<300ms), actual=${fuzzyElapsed}ms", fuzzyElapsed < 300)

        // 3. 乱序选项绝对不能走 Tier 1
        val shuffledDecision = matcher.match(
            "$targetStem\nA. TCP协议\nB. IP协议\nC. ICMP协议\nD. ARP协议"
        )
        assertTrue("Shuffled options MUST route to Tier 2, got $shuffledDecision", shuffledDecision is BankMatchDecision.NeedsRag)

        // 4. 停用题库后应立即返回 Miss
        repo.setBankEnabled(bank.id, false)
        assertFalse(repo.hasEnabledQuestions())
        assertTrue(matcher.match("$targetStem\nA. IP协议\nB. TCP协议") is BankMatchDecision.Miss)

        // 5. 删除题库后 questions 与 questions_fts 均应清空
        repo.deleteBank(bank.id)
        assertTrue(repo.listBanks().isEmpty())
        helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM ${BankDatabaseHelper.TABLE_QUESTIONS_FTS}", null).use { c ->
            c.moveToFirst()
            assertEquals("FTS4 table must have 0 orphan rows after bank delete", 0, c.getInt(0))
        }
        assertTrue(mutationBumps >= 3)
    }

    @Test
    fun endToEnd_jsonImport_realSqlite_fts4SearchAndMatch() {
        val json = """
            {
              "name": "端到端测试题库",
              "questions": [
                {
                  "type": "single",
                  "question": "HTTPS 默认使用的端口号是？",
                  "options": [
                    { "key": "A", "text": "80" },
                    { "key": "B", "text": "443" },
                    { "key": "C", "text": "22" },
                    { "key": "D", "text": "3306" }
                  ],
                  "answer": ["B"],
                  "analysis": "HTTPS 默认 443"
                }
              ]
            }
        """.trimIndent()

        val commit = BankImportRouter.importIntoRepository(
            repository = repo,
            fileName = "https.json",
            openStream = { json.byteInputStream() }
        )
        assertEquals("端到端测试题库", commit.bank.name)
        assertEquals(1, commit.imported)
        assertEquals(0, commit.failedRows)

        val searchPage = repo.getQuestionsPage(commit.bank.id, query = "端口号")
        assertEquals(1, searchPage.size)

        val hit = matcher.match("1. HTTPS 默认使用的端口号是？\nA. 80\nB. 443\nC. 22\nD. 3306")
        assertTrue("Expected ExactHit after JSON import, got $hit", hit is BankMatchDecision.ExactHit)
        assertEquals("B. 443", (hit as BankMatchDecision.ExactHit).candidate.question.formatAnswerText())

        // 同一文件再次导入到同一题库，应全部按 content_hash 去重跳过
        val second = BankImportRouter.importIntoRepository(
            repository = repo,
            fileName = "https.json",
            openStream = { json.byteInputStream() },
            targetBankId = commit.bank.id
        )
        assertEquals(0, second.imported)
        assertEquals(1, second.skippedDuplicates)
    }

    @Test
    fun optionsTokensFts4Recall_findsGenericStemBeyondStage0Cap_andBackslashLikeEscapes() {
        val bank = repo.createBank("通用题干选项召回测试")
        val rows = ArrayList<BankQuestion>(65)
        for (i in 1..60) {
            rows.add(
                buildQuestion(
                    bank.id,
                    "下列说法正确的是（）",
                    listOf(BankOption("A", "普通干扰项甲$i"), BankOption("B", "普通干扰项乙$i")),
                    listOf("A")
                )
            )
        }
        // 第 61 条通用题干（超过 Stage 0 上限 50），必须依靠 options_tokens FTS4 精准召回
        rows.add(
            buildQuestion(
                bank.id,
                "下列说法正确的是（）",
                listOf(
                    BankOption("A", "红黑树是自平衡二叉查找树"),
                    BankOption("B", "哈希表查询必须有序遍历")
                ),
                listOf("A")
            )
        )
        rows.add(
            buildQuestion(
                bank.id,
                "Windows 路径 C:\\Users\\Admin 与 LaTeX \\frac{1}{2} 测试",
                emptyList(),
                listOf("路径测试"),
                type = QuestionType.SHORT
            )
        )
        repo.insertQuestionsBatch(bank.id, rows)

        val hit = matcher.match("下列说法正确的是（）\nA. 红黑树是自平衡二叉查找树\nB. 哈希表查询必须有序遍历")
        assertTrue("Expected ExactHit via options_tokens recall, got $hit", hit is BankMatchDecision.ExactHit)
        assertEquals("A. 红黑树是自平衡二叉查找树", (hit as BankMatchDecision.ExactHit).candidate.question.formatAnswerText())

        val slashHits = repo.getQuestionsPage(bank.id, query = "C:\\Users")
        assertEquals("Backslash LIKE search should match path safely", 1, slashHits.size)

        // 验证高频选项词（如 正确/错误）不会挤占题干 FTS4 召回配额导致 OCR 错字题干漏召回
        val commonOptRows = (1..60).map { i ->
            buildQuestion(
                bank.id,
                "完全无关的干扰题目编号${i}关于历史文化常识判断？",
                listOf(BankOption("A", "正确选项"), BankOption("B", "错误选项")),
                listOf("A")
            )
        } + buildQuestion(
            bank.id,
            "分布式一致性算法 Raft 通过任期编号和心跳机制选主？",
            listOf(BankOption("A", "正确选项"), BankOption("B", "错误选项")),
            listOf("A")
        )
        repo.insertQuestionsBatch(bank.id, commonOptRows)
        val fuzzyWithCommonOpts = matcher.match(
            "分布式一致性算法 Raft 通过任期编号和心跳机智选主？\nA. 正确选项\nB. 错误选项"
        )
        assertTrue(
            "Common option tokens must not starve stem FTS4 recall, got $fuzzyWithCommonOpts",
            fuzzyWithCommonOpts is BankMatchDecision.ExactHit || fuzzyWithCommonOpts is BankMatchDecision.NeedsRag
        )
    }
}
