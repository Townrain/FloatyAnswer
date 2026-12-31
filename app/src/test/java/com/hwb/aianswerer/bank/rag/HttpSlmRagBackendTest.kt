package com.hwb.aianswerer.bank.rag

import com.google.gson.JsonParser
import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.MatchCandidate
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.bank.TextNormalizer
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ResolvedModelRoute
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class HttpSlmRagBackendTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun route(
        url: String = server.url("/v1/chat/completions").toString(),
        apiKey: String = "",
        providerType: String = "openai",
        modelId: String = "qwen2.5:1.5b"
    ) = ResolvedModelRoute(
        providerId = "local_slm",
        providerName = "Local SLM",
        providerType = providerType,
        apiUrl = url,
        apiKey = apiKey,
        modelId = modelId,
        supportsTools = false,
        supportsVision = false
    )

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
            answer = listOf("B")
        )
        return MatchCandidate(q, 0.85, 0.85, 0.85, 1.0, false, false, 0.88)
    }

    @Test
    fun `200 valid keyless loopback llama-server request omits auth, tools, and reasoning_effort`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": "STATUS: FOUND\nMATCH: 1\nANSWER: A\nBRIEF: 传输层对应屏幕 A"
                          }
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val backend = HttpSlmRagBackend(route = route(apiKey = "", providerType = "openai"))
        assertTrue("127.0.0.1/localhost endpoint must be marked local execution", backend.isLocalExecution)

        val res = backend.complete(BankRagPrompt.SYSTEM_PROMPT, "test user prompt")
        assertTrue("Expected success, got $res", res.isSuccess)
        assertTrue(res.getOrThrow().contains("STATUS: FOUND"))

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertNull("Keyless local endpoint must not send Authorization header", recorded.getHeader("Authorization"))
        val reqJson = JsonParser.parseString(recorded.body.readUtf8()).asJsonObject
        assertEquals("qwen2.5:1.5b", reqJson.get("model").asString)
        assertEquals(0.0, reqJson.get("temperature").asDouble, 1e-6)
        assertEquals(256, reqJson.get("max_tokens").asInt)
        assertFalse(reqJson.get("stream").asBoolean)
        assertFalse("RAG request must NOT attach tools", reqJson.has("tools"))
        assertFalse("RAG request must NOT attach tool_choice", reqJson.has("tool_choice"))
        assertFalse("RAG request must NOT attach reasoning_effort", reqJson.has("reasoning_effort"))
    }

    @Test
    fun `3xx redirect is strictly blocked without forwarding Authorization header`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", server.url("/evil").toString())
        )

        val backend = HttpSlmRagBackend(route = route(apiKey = "sk-secret-key"))
        val res = backend.complete(BankRagPrompt.SYSTEM_PROMPT, "user prompt")

        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("重定向") == true)
        assertEquals("Redirect must never be followed", 1, server.requestCount)
    }

    @Test
    fun `timeout degrades cleanly to NotFound in LocalBankRagEngine`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBodyDelay(2, TimeUnit.SECONDS)
                .setBody("""{"choices":[{"message":{"content":"STATUS: FOUND\nMATCH: 1\nANSWER: A\nBRIEF: late"}}]}""")
        )

        val backend = HttpSlmRagBackend(route = route(), timeoutMs = 150L)
        val engine = LocalBankRagEngine()
        val outcome = engine.verify("OSI 传输层？", listOf(sampleCandidate()), backend)

        assertTrue("Timeout must degrade safely to NotFound, got $outcome", outcome is BankRagOutcome.NotFound)
    }

    @Test
    fun `ProviderConfigResolver resolveRagRoute allows keyless loopback llama-server and rejects keyless remote`() {
        val localLlama = LocalProviderConfig(
            id = "custom_llama",
            name = "Termux llama-server",
            type = "openai",
            apiHost = "http://127.0.0.1:8080",
            anthropicApiHost = null,
            models = emptyList(),
            websites = null,
            apiKey = "",
            enabled = true,
            selectedModels = listOf("qwen2.5-1.5b")
        )
        val remoteNoKey = localLlama.copy(
            id = "remote_nokey",
            apiHost = "https://api.example.com"
        )
        val remoteWithKey = localLlama.copy(
            id = "remote_flash",
            apiHost = "https://api.example.com",
            apiKey = "sk-flash",
            selectedModels = listOf("gemini-2.5-flash")
        )

        val resolvedLocal = ProviderConfigResolver.resolveRagRoute(
            listOf(localLlama, remoteNoKey, remoteWithKey),
            providerId = "custom_llama",
            modelId = "qwen2.5-1.5b"
        )
        assertNotNull("Keyless 127.0.0.1 llama-server should resolve", resolvedLocal)
        assertTrue(resolvedLocal!!.isLoopbackEndpoint)
        assertEquals("http://127.0.0.1:8080/v1/chat/completions", resolvedLocal.apiUrl)

        val rejectedRemote = ProviderConfigResolver.resolveRagRoute(
            listOf(localLlama, remoteNoKey, remoteWithKey),
            providerId = "remote_nokey",
            modelId = "qwen2.5-1.5b"
        )
        assertNull("Keyless remote HTTPS provider must remain rejected", rejectedRemote)

        val resolvedFlash = ProviderConfigResolver.resolveRagRoute(
            listOf(localLlama, remoteNoKey, remoteWithKey),
            providerId = "remote_flash",
            modelId = "gemini-2.5-flash"
        )
        assertNotNull(resolvedFlash)
        assertFalse(resolvedFlash!!.isLoopbackEndpoint)
    }
}
