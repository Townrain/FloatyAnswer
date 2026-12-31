package com.hwb.aianswerer.api

import com.google.gson.JsonParser
import com.hwb.aianswerer.api.diagnostics.ModelConnectivityProbe
import com.hwb.aianswerer.providers.ResolvedModelRoute
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelConnectivityProbeTest {
    private fun route(server: MockWebServer, apiKey: String = "") = ResolvedModelRoute(
        providerId = "ollama-local",
        providerName = "Ollama",
        providerType = "ollama",
        apiUrl = server.url("/v1/chat/completions").toString(),
        apiKey = apiKey,
        modelId = "local-vision",
        supportsTools = false,
        supportsVision = true
    )

    @Test
    fun `image probe uses the live endpoint and validates an actual image response`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody("""{"choices":[{"message":{"content":"{\"color\":\"blue\"}"}}]}""")
            )
            val sample = ModelConnectivityProbe.colorSamples.single { it.name == "blue" }
            val result = ModelConnectivityProbe.probeImage(route(server), jsonMode = true, sample = sample)

            assertTrue(result.isSuccess)
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.path)
            assertNull(request.getHeader("Authorization"))
            val body = JsonParser.parseString(request.body.readUtf8()).asJsonObject
            assertEquals("local-vision", body.get("model").asString)
            assertEquals("json_object", body.getAsJsonObject("response_format").get("type").asString)
            val parts = body.getAsJsonArray("messages")[0].asJsonObject.getAsJsonArray("content")
            assertEquals("text", parts[0].asJsonObject.get("type").asString)
            assertEquals("image_url", parts[1].asJsonObject.get("type").asString)
            assertEquals(
                "data:image/jpeg;base64,${sample.encodedJpeg}",
                parts[1].asJsonObject.getAsJsonObject("image_url").get("url").asString
            )
        }
    }

    @Test
    fun `successful text response cannot pass vision check on the same endpoint`() = runBlocking {
        MockWebServer().use { server ->
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            }
            val route = route(server, apiKey = "sample-key")

            assertTrue(ModelConnectivityProbe.probeText(route).isSuccess)
            assertTrue(ModelConnectivityProbe.probeImage(route, jsonMode = false).isFailure)
            assertEquals(2, server.requestCount)
            assertEquals("Bearer sample-key", server.takeRequest().getHeader("Authorization"))
            assertTrue(server.takeRequest().body.readUtf8().contains("image_url"))
        }
    }

    @Test
    fun `image probe accepts markdown-fenced JSON and natural color text while rejecting hedged answers`() = runBlocking {
        MockWebServer().use { server ->
            val red = ModelConnectivityProbe.colorSamples.single { it.name == "red" }
            server.enqueue(
                MockResponse().setBody("""{"choices":[{"message":{"content":"```json\n{\"color\":\"red\"}\n```"}}]}""")
            )
            server.enqueue(
                MockResponse().setBody("""{"choices":[{"message":{"content":"The dominant color is red."}}]}""")
            )
            server.enqueue(
                MockResponse().setBody("""{"choices":[{"message":{"content":"It could be red or blue."}}]}""")
            )

            assertTrue(ModelConnectivityProbe.probeImage(route(server), jsonMode = true, sample = red).isSuccess)
            assertTrue(ModelConnectivityProbe.probeImage(route(server), jsonMode = false, sample = red).isSuccess)
            assertTrue(ModelConnectivityProbe.probeImage(route(server), jsonMode = false, sample = red).isFailure)
        }
    }

    @Test
    fun `text probe handles content-part arrays and allocates reasoning headroom`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody("""{"choices":[{"message":{"content":[{"type":"text","text":"OK"}]}}]}""")
            )

            val result = ModelConnectivityProbe.probeText(route(server))

            assertTrue(result.isSuccess)
            val body = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals(2048, body.get("max_tokens").asInt)
        }
    }

    @Test
    fun `text probe rejects oversized response body for both fixed content-length and chunked responses`() = runBlocking {
        MockWebServer().use { server ->
            val oversized = """{"choices":[{"message":{"content":"${"x".repeat((ModelConnectivityProbe.MAX_RESPONSE_BYTES + 1024).toInt())}"}}]}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(oversized))
            server.enqueue(MockResponse().setResponseCode(200).setChunkedBody(oversized, 16 * 1024))

            val fixedRes = ModelConnectivityProbe.probeText(route(server))
            assertTrue("Oversized Content-Length response must fail", fixedRes.isFailure)
            assertTrue(
                "Expected size limit message, got: ${fixedRes.exceptionOrNull()?.message}",
                fixedRes.exceptionOrNull()?.message.orEmpty().contains("响应体过大")
            )

            val chunkedRes = ModelConnectivityProbe.probeText(route(server))
            assertTrue("Oversized chunked response must fail", chunkedRes.isFailure)
            assertTrue(
                "Expected size limit message, got: ${chunkedRes.exceptionOrNull()?.message}",
                chunkedRes.exceptionOrNull()?.message.orEmpty().contains("响应体过大")
            )
        }
    }
}
