package com.hwb.aianswerer.bank.rag

import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.bank.BankMatchDecision
import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.LocalBankLookupEngine
import com.hwb.aianswerer.bank.LocalBankLookupResult
import com.hwb.aianswerer.bank.MatchCandidate
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.bank.TextNormalizer
import com.hwb.aianswerer.config.BankMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LocalBankRagConcurrencyTest {

    private fun sampleCandidate(): MatchCandidate {
        val opts = listOf(BankOption("A", "网络层"), BankOption("B", "传输层"))
        val norm = TextNormalizer.normalizeStem("OSI模型中负责端到端可靠传输的是哪一层？")
        val q = BankQuestion(
            id = 1,
            bankId = "b1",
            questionType = QuestionType.SINGLE,
            stem = "OSI模型中负责端到端可靠传输的是哪一层？",
            normalizedStem = norm,
            stemHash = TextNormalizer.computeStemHash(norm),
            contentHash = TextNormalizer.computeContentHash(norm, opts, listOf("B")),
            options = opts,
            answer = listOf("B"),
            analysis = "TCP 位于传输层"
        )
        return MatchCandidate(q, 0.88, 0.88, 0.88, 1.0, false, false, 0.90)
    }

    @Test
    fun `parallel recording calls targeting local SLM strictly serialize through Semaphore(1)`() = runBlocking {
        val inFlight = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        val localBackend = object : BankRagBackend {
            override val isLocalExecution: Boolean = true
            override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> {
                val now = inFlight.incrementAndGet()
                maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, now) }
                try {
                    delay(60)
                    return Result.success("STATUS: FOUND\nMATCH: 1\nANSWER: A\nBRIEF: 串行测试")
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        }

        val engine = LocalBankRagEngine(localSerialSemaphore = Semaphore(1))
        val cand = sampleCandidate()
        val results = (1..6).map { i ->
            async(Dispatchers.Default) {
                engine.verify("第${i}题：OSI 传输层？\nA. 传输层\nB. 网络层", listOf(cand), localBackend)
            }
        }.awaitAll()

        assertEquals(
            "Local SLM must strictly serialize with max concurrency 1",
            1,
            maxObservedConcurrency.get()
        )
        assertTrue(results.all { it is BankRagOutcome.Found })
    }

    @Test
    fun `remote Flash RAG backend is not serialized by local Semaphore(1)`() = runBlocking {
        val inFlight = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        val remoteBackend = object : BankRagBackend {
            override val isLocalExecution: Boolean = false
            override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> {
                val now = inFlight.incrementAndGet()
                maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, now) }
                try {
                    delay(120)
                    return Result.success("STATUS: FOUND\nMATCH: 1\nANSWER: A\nBRIEF: 远程并发测试")
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        }

        val engine = LocalBankRagEngine(localSerialSemaphore = Semaphore(1))
        val cand = sampleCandidate()
        val results = (1..4).map {
            async(Dispatchers.Default) {
                engine.verify("OSI 传输层？\nA. 传输层\nB. 网络层", listOf(cand), remoteBackend)
            }
        }.awaitAll()

        assertTrue(
            "Remote backend should allow concurrent requests (>1), observed=${maxObservedConcurrency.get()}",
            maxObservedConcurrency.get() > 1
        )
        assertTrue(results.all { it is BankRagOutcome.Found })
    }

    @Test
    fun `LocalBankLookupEngine routes Tier 2 RAG FOUND to DirectHit and NOT_FOUND to Tier 3`() = runBlocking {
        val cand = sampleCandidate()
        val foundBackend = object : BankRagBackend {
            override val isLocalExecution: Boolean = true
            override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> =
                Result.success("STATUS: FOUND\nMATCH: 1\nANSWER: A\nBRIEF: 选项乱序重映射")
        }
        val notFoundBackend = object : BankRagBackend {
            override val isLocalExecution: Boolean = true
            override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> =
                Result.success("STATUS: NOT_FOUND\nMATCH: 0\nANSWER:\nBRIEF: 无匹配")
        }

        // 1. Tier 2 RAG FOUND -> DirectHit with LOCAL_BANK_RAG ("题库核对")
        val hitEngine = LocalBankLookupEngine(
            modeProvider = { BankMode.HYBRID },
            matchProvider = { BankMatchDecision.NeedsRag(listOf(cand), "选项乱序") },
            ragBackendProvider = { foundBackend },
            ragEngine = LocalBankRagEngine(Semaphore(1))
        )
        val hit = hitEngine.resolve("OSI 传输层？\nA. 传输层\nB. 网络层")
        assertTrue("Expected DirectHit, got $hit", hit is LocalBankLookupResult.DirectHit)
        val direct = hit as LocalBankLookupResult.DirectHit
        assertEquals(AnswerSource.LOCAL_BANK_RAG, direct.source)
        assertEquals("A", direct.answers.first().answer)
        assertEquals(AnswerSource.LOCAL_BANK_RAG.wireValue, direct.answers.first().source)

        // 2. Tier 2 RAG NOT_FOUND in HYBRID -> Miss (Tier 3 cloud fallback)
        val missHybridEngine = LocalBankLookupEngine(
            modeProvider = { BankMode.HYBRID },
            matchProvider = { BankMatchDecision.NeedsRag(listOf(cand), "模糊候选") },
            ragBackendProvider = { notFoundBackend },
            ragEngine = LocalBankRagEngine(Semaphore(1))
        )
        assertEquals(LocalBankLookupResult.Miss, missHybridEngine.resolve("无关题目"))

        // 3. Tier 2 RAG NOT_FOUND in OFFLINE_ONLY -> OfflineMiss
        val missOfflineEngine = LocalBankLookupEngine(
            modeProvider = { BankMode.OFFLINE_ONLY },
            matchProvider = { BankMatchDecision.NeedsRag(listOf(cand), "模糊候选") },
            ragBackendProvider = { notFoundBackend },
            ragEngine = LocalBankRagEngine(Semaphore(1))
        )
        val offlineMiss = missOfflineEngine.resolve("无关题目")
        assertTrue(offlineMiss is LocalBankLookupResult.OfflineMiss)
    }

    @Test
    fun `transient RAG backend failure degrades to WithContext in HYBRID and BestGuess in OFFLINE_ONLY`() = runBlocking {
        val cand = sampleCandidate()
        val failingBackend = object : BankRagBackend {
            override val isLocalExecution: Boolean = true
            override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> =
                Result.failure(java.net.SocketTimeoutException("RAG timeout"))
        }

        val hybridEngine = LocalBankLookupEngine(
            modeProvider = { BankMode.HYBRID },
            matchProvider = { BankMatchDecision.NeedsRag(listOf(cand), "选项乱序") },
            ragBackendProvider = { failingBackend },
            ragEngine = LocalBankRagEngine(Semaphore(1))
        )
        val hybridOutcome = hybridEngine.resolve("OSI 传输层？\nA. 传输层\nB. 网络层")
        assertTrue("Transient RAG failure in HYBRID should degrade to WithContext, got $hybridOutcome", hybridOutcome is LocalBankLookupResult.WithContext)

        val offlineEngine = LocalBankLookupEngine(
            modeProvider = { BankMode.OFFLINE_ONLY },
            matchProvider = { BankMatchDecision.NeedsRag(listOf(cand), "选项乱序") },
            ragBackendProvider = { failingBackend },
            ragEngine = LocalBankRagEngine(Semaphore(1))
        )
        val offlineOutcome = offlineEngine.resolve("OSI 传输层？\nA. 传输层\nB. 网络层")
        assertTrue("Transient RAG failure in OFFLINE_ONLY should degrade to BestGuess DirectHit, got $offlineOutcome", offlineOutcome is LocalBankLookupResult.DirectHit)
        assertEquals(AnswerSource.LOCAL_BANK_BEST_GUESS, (offlineOutcome as LocalBankLookupResult.DirectHit).source)
    }
}
