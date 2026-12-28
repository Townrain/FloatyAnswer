package com.hwb.aianswerer.providers

import com.hwb.aianswerer.config.ConfigStorage
import com.hwb.aianswerer.ui.pages.models.ModelProviderType
import com.hwb.aianswerer.ui.pages.models.ProviderDef
import com.hwb.aianswerer.ui.pages.models.ProviderState
import com.hwb.aianswerer.ui.pages.models.filterProviderStates
import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

class Phase2ProviderRoutingAndFilterTest {

    private lateinit var mmkvMock: MMKV

    @Before
    fun setUp() {
        mmkvMock = mockk(relaxed = true)
        mockkObject(ConfigStorage)
        mockkObject(ProviderStorage)
        every { ConfigStorage.requireMmkv() } returns mmkvMock
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun provider(
        id: String,
        name: String,
        host: String,
        key: String,
        type: String = "openai",
        selectedModels: List<String> = listOf("gpt-4o")
    ) = LocalProviderConfig(
        id = id,
        name = name,
        type = type,
        apiHost = host,
        anthropicApiHost = null,
        models = selectedModels.map { ModelEntry(it, it, "chat") },
        websites = null,
        apiKey = key,
        enabled = true,
        selectedModels = selectedModels
    )

    @Test
    fun `resolveApiProvider uses persisted llmProviderId to disambiguate duplicate model IDs`() {
        val official = provider(
            id = "openai",
            name = "OpenAI",
            host = "https://api.openai.com/v1",
            key = "sk-official",
            selectedModels = listOf("gpt-4o")
        )
        val relay = provider(
            id = "custom_relay",
            name = "OneAPI Relay",
            host = "https://relay.example.com/v1",
            key = "sk-relay",
            selectedModels = listOf("gpt-4o")
        )
        every { ProviderStorage.getMergedProviders() } returns listOf(official, relay)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(official, relay)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "gpt-4o"
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns "custom_relay"

        val resolved = ProviderConfigResolver.resolveApiProvider()
        assertNotNull(resolved)
        assertSame(relay, resolved)
        assertEquals("https://relay.example.com/v1/chat/completions", ProviderConfigResolver.resolveApiUrl())
        assertEquals("sk-relay", ProviderConfigResolver.resolveApiKey())
    }

    @Test
    fun `resolveVisionProvider uses persisted vlmProviderId to disambiguate duplicate vision model IDs`() {
        val official = provider(
            id = "openai",
            name = "OpenAI",
            host = "https://api.openai.com/v1",
            key = "sk-official",
            selectedModels = listOf("gpt-4o")
        )
        val relay = provider(
            id = "custom_relay",
            name = "OneAPI Relay",
            host = "https://relay.example.com/v1",
            key = "sk-relay",
            selectedModels = listOf("gpt-4o")
        )
        every { ProviderStorage.getMergedProviders() } returns listOf(official, relay)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(official, relay)
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "gpt-4o"
        every { mmkvMock.decodeString(ConfigStorage.KEY_VLM_PROVIDER_ID, any()) } returns "custom_relay"

        val resolved = ProviderConfigResolver.resolveVisionProvider()
        assertNotNull(resolved)
        assertSame(relay, resolved)
        assertEquals("https://relay.example.com/v1/chat/completions", ProviderConfigResolver.resolveVisionBaseUrl())
        assertEquals("sk-relay", ProviderConfigResolver.resolveVisionApiKey())
    }

    @Test
    fun `resolveApiProvider falls back cleanly when persisted llmProviderId is no longer enabled`() {
        val official = provider(
            id = "openai",
            name = "OpenAI",
            host = "https://api.openai.com/v1",
            key = "sk-official",
            selectedModels = listOf("gpt-4o")
        )
        every { ProviderStorage.getMergedProviders() } returns listOf(official)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(official)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "gpt-4o"
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns "deleted_relay"

        val resolved = ProviderConfigResolver.resolveApiProvider()
        assertSame(official, resolved)
    }

    @Test
    fun `resolveApiProvider supports local Ollama provider without API key`() {
        val ollama = provider(
            id = "ollama",
            name = "Ollama",
            host = "http://127.0.0.1:11434/v1",
            key = "",
            type = "ollama",
            selectedModels = listOf("qwen3:8b")
        )
        every { ProviderStorage.getMergedProviders() } returns listOf(ollama)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(ollama)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "qwen3:8b"
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns "ollama"

        val resolved = ProviderConfigResolver.resolveApiProvider()
        assertSame(ollama, resolved)
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", ProviderConfigResolver.resolveApiUrl())
    }

    @Test
    fun `filterProviderStates filters by enabled scope and matches name, id, and model IDs`() {
        val list = listOf(
            ProviderState(
                def = ProviderDef("deepseek", "DeepSeek", ModelProviderType.OPENAI, "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner")),
                enabled = true,
                selectedModels = listOf("deepseek-chat")
            ),
            ProviderState(
                def = ProviderDef("gemini", "Google Gemini", ModelProviderType.GEMINI, "https://generativelanguage.googleapis.com/v1beta", listOf("gemini-2.5-flash")),
                enabled = false,
                selectedModels = emptyList()
            ),
            ProviderState(
                def = ProviderDef("ollama", "本地 Ollama", ModelProviderType.OLLAMA, "http://127.0.0.1:11434/v1", listOf("qwen3:8b")),
                enabled = true,
                selectedModels = listOf("qwen3:8b")
            )
        )

        assertEquals(listOf("deepseek", "ollama"), filterProviderStates(list, enabledOnly = true, query = "").map { it.def.id })
        assertEquals(listOf("gemini"), filterProviderStates(list, enabledOnly = false, query = "2.5-flash").map { it.def.id })
        assertEquals(listOf("ollama"), filterProviderStates(list, enabledOnly = true, query = "qwen3").map { it.def.id })
        assertEquals(listOf("deepseek"), filterProviderStates(list, enabledOnly = false, query = "reasoner").map { it.def.id })
    }
}
