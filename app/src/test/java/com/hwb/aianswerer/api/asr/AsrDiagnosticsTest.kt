package com.hwb.aianswerer.api.asr

import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class AsrDiagnosticsTest {
    private val server = MockWebServer()

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `remote probe uses authenticated models get route`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))

        val result = AsrDiagnostics.testConnectivity(
            baseUrl = server.url("/v1/chat/completions").newBuilder().host("api.example.test").build().toString(),
            apiKey = "configured-key",
            client = remoteTestClient()
        )

        assertTrue(result.isSuccess)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/models", request.path)
        assertEquals("Bearer configured-key", request.getHeader("Authorization"))
    }

    @Test
    fun `remote authentication rejection fails`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        val result = AsrDiagnostics.testConnectivity(
            baseUrl = server.url("/v1").newBuilder().host("api.example.test").build().toString(),
            apiKey = "invalid-key",
            client = remoteTestClient()
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("401"))
    }

    @Test
    fun `remote 405 cannot be treated as successful authentication`() = runTest {
        server.enqueue(MockResponse().setResponseCode(405))

        val result = AsrDiagnostics.testConnectivity(
            baseUrl = server.url("/v1").newBuilder().host("api.example.test").build().toString(),
            apiKey = "invalid-key",
            client = remoteTestClient()
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("405"))
    }

    @Test
    fun `loopback 405 confirms server is reachable without key validation`() = runTest {
        server.enqueue(MockResponse().setResponseCode(405))

        val result = AsrDiagnostics.testConnectivity(
            baseUrl = server.url("/inference").newBuilder().host("127.0.0.1").build().toString(),
            apiKey = "",
            client = remoteTestClient()
        )

        assertTrue(result.isSuccess)
        assertEquals("/inference", server.takeRequest().path)
    }

    @Test
    fun `redirect is not followed`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/redirected"))

        val result = AsrDiagnostics.testConnectivity(
            baseUrl = server.url("/v1").newBuilder().host("api.example.test").build().toString(),
            apiKey = "secret",
            client = remoteTestClient()
        )

        assertTrue(result.isFailure)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `validateEndpoint allows HTTPS and local cleartext while rejecting remote HTTP and ipv6 cleartext`() {
        org.junit.Assert.assertNull(AsrDiagnostics.validateEndpoint("https://api.openai.com/v1"))
        org.junit.Assert.assertNull(AsrDiagnostics.validateEndpoint("http://127.0.0.1:8080/v1"))
        org.junit.Assert.assertNull(AsrDiagnostics.validateEndpoint("http://localhost:8080/inference"))
        org.junit.Assert.assertNotNull(AsrDiagnostics.validateEndpoint(""))
        org.junit.Assert.assertNotNull(AsrDiagnostics.validateEndpoint("not-a-url"))
        org.junit.Assert.assertNotNull(AsrDiagnostics.validateEndpoint("http://api.example.test/v1"))
        org.junit.Assert.assertNotNull(AsrDiagnostics.validateEndpoint("http://[::1]:8080/v1"))
        org.junit.Assert.assertNotNull(AsrDiagnostics.validateEndpoint("https://user:pass@api.example.test/v1"))
    }

    private fun remoteTestClient() = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                listOf(InetAddress.getByName("127.0.0.1"))
        })
        .build()
}
