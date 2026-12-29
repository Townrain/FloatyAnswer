package com.hwb.aianswerer.config

import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ModelEntry
import com.hwb.aianswerer.providers.ProviderConfigResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionConfigSelectionTest {

    private fun provider(
        id: String = "p",
        host: String = "https://api.example.com/v1",
        key: String = "sk-test",
        enabled: Boolean = true,
        selected: List<String> = listOf("gpt-4o")
    ) = LocalProviderConfig(
        id = id,
        name = id,
        type = "openai",
        apiHost = host,
        anthropicApiHost = null,
        models = selected.map { ModelEntry(it, it, "chat") },
        websites = null,
        apiKey = key,
        enabled = enabled,
        selectedModels = selected
    )

    @Test
    fun `text only model is never a valid vision selection`() {
        assertNull(ProviderConfigResolver.resolveVlmRoute(
            listOf(provider(selected = listOf("deepseek-chat"))), "deepseek-chat", "p", "", ""
        ))
    }

    @Test
    fun `explicit vision model resolves to the owning provider`() {
        val route = requireNotNull(ProviderConfigResolver.resolveVlmRoute(
            listOf(provider()), "gpt-4o", "p", "", ""
        ))
        assertEquals("p", route.providerId)
        assertEquals("https://api.example.com/v1/chat/completions", route.apiUrl)
        assertEquals("sk-test", route.apiKey)
        assertEquals("gpt-4o", route.modelId)
        assertTrue(route.supportsVision)
    }

    @Test
    fun `disabled provider or model removed from selection does not reroute screenshots`() {
        val other = provider(id = "other")
        val legacyUrl = "https://legacy.example.com/v1/chat/completions"
        assertNull(ProviderConfigResolver.resolveVlmRoute(
            listOf(provider(enabled = false), other), "gpt-4o", "p", legacyUrl, "legacy-key"
        ))
        assertNull(ProviderConfigResolver.resolveVlmRoute(
            listOf(provider(selected = listOf("deepseek-chat")), other), "gpt-4o", "p", legacyUrl, "legacy-key"
        ))
    }

    @Test
    fun `missing provider key or vision model is invalid`() {
        assertNull(ProviderConfigResolver.resolveVlmRoute(listOf(provider(key = "")), "gpt-4o", "p", "", ""))
        assertNull(ProviderConfigResolver.resolveVlmRoute(listOf(provider()), "", "p", "", ""))
    }

    @Test
    fun `legacy standalone url plus key remains valid`() {
        val url = "https://legacy.example.com/v1/chat/completions"
        val route = requireNotNull(ProviderConfigResolver.resolveVlmRoute(emptyList(), "gpt-4o", "", url, "sk-legacy"))
        assertEquals("", route.providerId)
        assertEquals(url, route.apiUrl)
        assertEquals("sk-legacy", route.apiKey)
        assertNull(ProviderConfigResolver.resolveVlmRoute(emptyList(), "gpt-4o", "", url, ""))
    }

    @Test
    fun `partial legacy credentials must match owning provider`() {
        val candidates = listOf(provider())
        assertNull(ProviderConfigResolver.resolveVlmRoute(
            candidates, "gpt-4o", "", "https://other.example.com/v1/chat/completions", ""
        ))
        assertNull(ProviderConfigResolver.resolveVlmRoute(candidates, "gpt-4o", "", "", "wrong-key"))
        assertEquals("p", ProviderConfigResolver.resolveVlmRoute(
            candidates, "gpt-4o", "", "https://api.example.com/v1", ""
        )?.providerId)
        assertEquals("p", ProviderConfigResolver.resolveVlmRoute(candidates, "gpt-4o", "", "", "sk-test")?.providerId)
    }

    @Test
    fun `explicit provider selection supersedes legacy credentials and uses its own capabilities`() {
        val model = "shared-model"
        val textOnly = provider(id = "text", selected = listOf(model)).copy(
            modelConfigs = mapOf(model to CustomModelConfig(model, inputModalities = listOf("text")))
        )
        val image = provider(id = "image", host = "https://image.example.com", key = "sk-image", selected = listOf(model)).copy(
            modelConfigs = mapOf(model to CustomModelConfig(model, inputModalities = listOf("text", "image")))
        )
        val route = requireNotNull(ProviderConfigResolver.resolveVlmRoute(
            listOf(textOnly, image), model, "image", "https://legacy.example.com/v1/chat/completions", "legacy-key"
        ))
        assertEquals("image", route.providerId)
        assertEquals("https://image.example.com/v1/chat/completions", route.apiUrl)
        assertEquals("sk-image", route.apiKey)
        assertNull(ProviderConfigResolver.resolveVlmRoute(listOf(textOnly, image), model, "text", "", ""))
    }

    @Test
    fun `keyless Ollama can supply a vision route`() {
        val ollama = provider(host = "http://localhost:11434", key = "").copy(type = "ollama")
        val route = requireNotNull(ProviderConfigResolver.resolveVlmRoute(listOf(ollama), "gpt-4o", "p", "", ""))
        assertEquals("http://localhost:11434/v1/chat/completions", route.apiUrl)
        assertEquals("", route.apiKey)
    }
}
