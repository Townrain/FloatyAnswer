package com.hwb.aianswerer.api.asr

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlinx.coroutines.test.runTest
import com.hwb.aianswerer.models.AsrEngineMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiAsrEngineTest {

    private val server = MockWebServer()

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `endpoint resolver handles common and explicit endpoint forms`() {
        val cases = listOf(
            "https://api.openai.com" to "https://api.openai.com/v1/audio/transcriptions",
            "https://api.example.test/v1" to "https://api.example.test/v1/audio/transcriptions",
            "https://api.example.test/v1/chat/completions" to "https://api.example.test/v1/audio/transcriptions",
            "https://api.example.test/v1/audio/transcriptions" to "https://api.example.test/v1/audio/transcriptions",
            "http://127.0.0.1:8080" to "http://127.0.0.1:8080/v1/audio/transcriptions",
            "http://127.0.0.1:8080/inference" to "http://127.0.0.1:8080/inference",
            "https://asr.example.test/custom" to "https://asr.example.test/custom/audio/transcriptions"
        )

        cases.forEach { (input, expected) ->
            assertEquals(expected, AsrEndpointResolver.resolve(input).toString())
        }
    }

    @Test
    fun `loopback endpoint accepts an empty key and remote endpoint does not`() {
        val local = OpenAiAsrEngine(
            client = OkHttpClient(),
            baseUrl = { "http://127.0.0.1:8080" },
            apiKey = { "" }
        )
        val remote = OpenAiAsrEngine(
            client = OkHttpClient(),
            baseUrl = { "https://api.example.test/v1" },
            apiKey = { "" }
        )

        assertTrue(local.isReady)
        assertTrue(local.isLoopbackEndpoint())
        assertFalse(remote.isReady)
        assertFalse(remote.isLoopbackEndpoint())
    }

    @Test
    fun `transcription sends multipart wav request and parses text`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"recognized words","language":"en"}"""))
        val baseUrl = server.url("/v1/chat/completions").newBuilder().host("127.0.0.1").build().toString()
        val engine = OpenAiAsrEngine(
            client = OkHttpClient(),
            baseUrl = { baseUrl },
            apiKey = { "local-key" },
            modelName = { "whisper-1" }
        )

        val result = engine.transcribe(shortArrayOf(10, -10), "en").getOrThrow()
        val request = server.takeRequest()

        assertEquals("recognized words", result.text)
        assertEquals("en", result.language)
        assertEquals(AsrEngineMode.CLOUD_OPENAI, result.engineMode)
        assertTrue(request.getHeader("Authorization").orEmpty().contains("Bearer local-key"))
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"))
        val multipartBody = request.body.readUtf8()
        assertTrue(multipartBody.contains("name=\"model\""))
        assertTrue(multipartBody.contains("name=\"language\""))
        assertTrue(multipartBody.contains("RIFF"))
    }

    @Test
    fun `empty transcript is a successful silence result`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":""}"""))
        val baseUrl = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
        val engine = OpenAiAsrEngine(OkHttpClient(), { baseUrl }, { "" })

        val result = engine.transcribe(shortArrayOf(0, 0)).getOrThrow()

        assertEquals("", result.text)
    }

    @Test
    fun `oversized response body is rejected`() = runTest {
        val text = "x".repeat(256 * 1024)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"$text"}"""))
        val baseUrl = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
        val engine = OpenAiAsrEngine(OkHttpClient(), { baseUrl }, { "" })

        val result = engine.transcribe(shortArrayOf(10))

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("exceeds"))
    }

    @Test
    fun `remote endpoint without key fails before making request`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"unused"}"""))
        val baseUrl = server.url("/v1").newBuilder().host("api.example.test").build().toString()
        val engine = OpenAiAsrEngine(
            client = OkHttpClient(),
            baseUrl = { baseUrl },
            apiKey = { "" }
        )

        val result = engine.transcribe(shortArrayOf(1))

        assertTrue(result.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `redirect is not followed`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/redirected"))
        val baseUrl = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
        val engine = OpenAiAsrEngine(
            client = OkHttpClient(),
            baseUrl = { baseUrl },
            apiKey = { "" }
        )

        val result = engine.transcribe(shortArrayOf(1))

        assertTrue(result.isFailure)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `non-2xx response includes sanitized server error summary`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"Audio file is too short"}}""")
        )
        val baseUrl = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
        val engine = OpenAiAsrEngine(OkHttpClient(), { baseUrl }, { "" })

        val result = engine.transcribe(shortArrayOf(1, 2))

        assertTrue(result.isFailure)
        val msg = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(msg.contains("400"))
        assertTrue(msg.contains("Audio file is too short"))
    }

    @Test
    fun `audio models compare PCM content by value`() {
        val frameA = com.hwb.aianswerer.models.AudioFrame(shortArrayOf(1, -2, 3), 100L)
        val frameB = com.hwb.aianswerer.models.AudioFrame(shortArrayOf(1, -2, 3), 100L)
        val segA = com.hwb.aianswerer.models.SpeechSegment(shortArrayOf(4, 5), 10L, 64L)
        val segB = com.hwb.aianswerer.models.SpeechSegment(shortArrayOf(4, 5), 10L, 64L)

        assertEquals(frameA, frameB)
        assertEquals(frameA.hashCode(), frameB.hashCode())
        assertEquals(segA, segB)
        assertEquals(segA.hashCode(), segB.hashCode())
    }
}
