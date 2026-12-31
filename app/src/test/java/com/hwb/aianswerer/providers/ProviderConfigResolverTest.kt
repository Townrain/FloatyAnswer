package com.hwb.aianswerer.providers

import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigStorage
import com.tencent.mmkv.MMKV
import io.mockk.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ProviderConfigResolverTest {

    private lateinit var mmkvMock: MMKV

    @Before
    fun setUp() {
        mmkvMock = mockk(relaxed = true)
        mockkObject(ConfigStorage)
        mockkObject(ProviderStorage)
        every { ConfigStorage.requireMmkv() } returns mmkvMock
        every { ConfigStorage.getSecurePrefs() } returns null
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private fun createTestProvider(
        id: String = "test-provider",
        name: String = "Test Provider",
        apiHost: String = "https://api.test.com",
        apiKey: String = "sk-test-key",
        enabled: Boolean = true,
        selectedModels: List<String> = listOf("gpt-4"),
        models: List<ModelEntry> = listOf(ModelEntry("gpt-4", "GPT-4", "chat"))
    ): LocalProviderConfig = LocalProviderConfig(
        id = id, name = name, type = "openai",
        apiHost = apiHost, anthropicApiHost = null,
        models = models, websites = null,
        apiKey = apiKey, enabled = enabled,
        selectedModels = selectedModels
    )


    // ═══════════════════════════════════════════════════════════════════
    //  resolveApiProvider()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveApiProvider - no enabled providers returns null`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()

        val result = AppConfig.resolveLlmRoute()
        assertNull(result)
    }

    @Test
    fun `resolveApiProvider - exact model match returns matching provider`() {
        val providerA = createTestProvider(id = "p-a", name = "Provider A", selectedModels = listOf("gpt-4"))
        val providerB = createTestProvider(id = "p-b", name = "Provider B", selectedModels = listOf("claude-3"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(providerA, providerB)
        // UserConfig selectedModels contain "gpt-4" → targetId = "p-a"
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf<LocalProviderConfig>(
            createTestProvider(id = "p-a", selectedModels = listOf("gpt-4")),
            createTestProvider(id = "p-b", selectedModels = listOf("claude-3"))
        )
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "gpt-4"

        val result = AppConfig.resolveLlmRoute()
        assertNotNull(result)
        assertEquals("p-a", result!!.providerId)
        assertEquals(providerA.id, result?.providerId)
    }

    @Test
    fun `resolveApiProvider - custom-only saved configuration supplies URL key and model`() {
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://api.deepseek.com",
            apiKey = "sk-custom-key",
            selectedModels = listOf("deepseek-flash")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(customProvider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "deepseek-flash"

        assertEquals(customProvider.id, AppConfig.resolveLlmRoute()?.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", AppConfig.resolveLlmRoute()?.apiUrl)
        assertEquals("sk-custom-key", AppConfig.getApiKey())
        assertEquals("deepseek-flash", AppConfig.getModelName())
    }

    @Test
    fun `resolveApiProvider - selected custom provider takes precedence over other enabled providers`() {
        val catalogProvider = createTestProvider()
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://api.deepseek.com/v1",
            apiKey = "sk-custom-key",
            selectedModels = listOf("deepseek-flash")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(catalogProvider)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(catalogProvider, customProvider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "deepseek-flash"

        assertEquals(customProvider.id, AppConfig.resolveLlmRoute()?.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", AppConfig.resolveLlmRoute()?.apiUrl)
        assertEquals("sk-custom-key", AppConfig.getApiKey())
    }

    @Test
    fun `incomplete selected custom provider never mixes its model with another provider credentials`() {
        val catalogProvider = createTestProvider()
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://api.deepseek.com",
            apiKey = "",
            selectedModels = listOf("deepseek-flash")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(catalogProvider)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(catalogProvider, customProvider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "deepseek-flash"

        assertEquals("gpt-4", AppConfig.resolveLlmRoute()?.modelId)
        assertEquals("https://api.test.com/v1/chat/completions", AppConfig.resolveLlmRoute()?.apiUrl)
        assertEquals("sk-test-key", AppConfig.getApiKey())

        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(
            catalogProvider, customProvider.copy(apiHost = "", apiKey = "sk-custom-key")
        )

        assertEquals("gpt-4", AppConfig.resolveLlmRoute()?.modelId)
        assertEquals("https://api.test.com/v1/chat/completions", AppConfig.resolveLlmRoute()?.apiUrl)
        assertEquals("sk-test-key", AppConfig.getApiKey())
    }

    @Test
    fun `resolveApiProvider - custom-only configuration works before model selection is persisted`() {
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://api.deepseek.com",
            selectedModels = listOf("deepseek-flash")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(customProvider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        assertEquals(customProvider.id, AppConfig.resolveLlmRoute()?.providerId)
    }

    @Test
    fun `resolveApiProvider - incomplete selected provider does not block a valid complete one`() {
        // 回归用例：不完整厂商排在前面时，不能让后面可用的厂商失效
        val completeProvider = createTestProvider(
            id = "deepseek",
            apiHost = "https://api.deepseek.com/v1",
            apiKey = "sk-real-key",
            selectedModels = listOf("deepseek-flash")
        )
        val incompleteProvider = createTestProvider(
            id = "custom",
            apiHost = "https://x.example.com",
            apiKey = "",
            selectedModels = listOf("deepseek-flash")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(completeProvider)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(
            incompleteProvider, completeProvider
        )
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "deepseek-flash"

        assertEquals(completeProvider.id, AppConfig.resolveLlmRoute()?.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", AppConfig.resolveLlmRoute()?.apiUrl)
        assertEquals("sk-real-key", AppConfig.getApiKey())
    }

    @Test
    fun `resolveApiProvider - model not matched falls back to first enabled`() {
        val providerA = createTestProvider(id = "p-a", name = "Provider A", selectedModels = listOf("gpt-4"))
        val providerB = createTestProvider(id = "p-b", name = "Provider B", selectedModels = listOf("claude-3"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(providerA, providerB)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf<LocalProviderConfig>(
            createTestProvider(id = "p-a", selectedModels = listOf("gpt-4")),
            createTestProvider(id = "p-b", selectedModels = listOf("claude-3"))
        )
        // Model "gemini-pro" not in any user config → fallback to first
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "gemini-pro"

        val result = AppConfig.resolveLlmRoute()
        assertNotNull(result)
        assertEquals("p-a", result!!.providerId)
    }

    @Test
    fun `resolveApiProvider - empty modelName returns first enabled`() {
        val providerA = createTestProvider(id = "p-a", name = "First")
        val providerB = createTestProvider(id = "p-b", name = "Second")
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(providerA, providerB)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveLlmRoute()
        assertNotNull(result)
        assertEquals("p-a", result!!.providerId)
    }

    @Test
    fun `resolveApiProvider - exception returns null`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } throws RuntimeException("Test exception")

        val result = AppConfig.resolveLlmRoute()
        assertNull(result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveApiUrl()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveApiUrl - no provider returns null`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveLlmRoute()?.apiUrl
        assertNull(result)
    }

    @Test
    fun `resolveApiUrl - host ends with v1 appends chat completions`() {
        val provider = createTestProvider(apiHost = "https://api.openai.com/v1")
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveLlmRoute()?.apiUrl
        assertEquals("https://api.openai.com/v1/chat/completions", result)
    }

    @Test
    fun `resolveApiUrl - host contains v1 slash appends chat completions`() {
        val provider = createTestProvider(apiHost = "https://api.openai.com/v1/")
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveLlmRoute()?.apiUrl
        assertEquals("https://api.openai.com/v1/chat/completions", result)
    }

    @Test
    fun `resolveApiUrl - host without v1 appends full path`() {
        val provider = createTestProvider(apiHost = "https://api.openai.com")
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveLlmRoute()?.apiUrl
        assertEquals("https://api.openai.com/v1/chat/completions", result)
    }

    @Test
    fun `resolveApiUrl - host with trailing slash and v1 in path`() {
        val provider = createTestProvider(apiHost = "https://api.example.com/v1/chat")
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveLlmRoute()?.apiUrl
        // Non-version-ending host falls back to default /v1/chat/completions append
        assertEquals("https://api.example.com/v1/chat/v1/chat/completions", result)
    }

    @Test
    fun `resolveApiUrl - supports Gemini v1beta openai, Zhipu v4, Doubao v3, and Perplexity full URL`() {
        val cases = listOf(
            "https://generativelanguage.googleapis.com/v1beta/openai" to "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            "https://open.bigmodel.cn/api/paas/v4" to "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            "https://ark.cn-beijing.volces.com/api/v3" to "https://ark.cn-beijing.volces.com/api/v3/chat/completions",
            "https://api.example.com/V1" to "https://api.example.com/V1/chat/completions",
            "https://api.perplexity.ai/chat/completions" to "https://api.perplexity.ai/chat/completions",
            "https://api.perplexity.ai/CHAT/COMPLETIONS/" to "https://api.perplexity.ai/CHAT/COMPLETIONS"
        )
        for ((host, expected) in cases) {
            every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(createTestProvider(apiHost = host))
            every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""
            assertEquals("Failed for host=$host", expected, AppConfig.resolveLlmRoute()?.apiUrl)
        }
    }

    @Test
    fun `resolveApiUrl - exception returns null`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } throws RuntimeException("Test exception")

        val result = AppConfig.resolveLlmRoute()?.apiUrl
        assertNull(result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveApiKey()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveApiKey - provider with key returns key`() {
        val provider = createTestProvider(apiKey = "sk-my-secret-key")
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.getApiKey()
        assertEquals("sk-my-secret-key", result)
    }

    @Test
    fun `resolveApiKey - no enabled providers returns empty`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.getApiKey()
        assertEquals("", result)
    }

    @Test
    fun `resolveApiKey - exception returns empty`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } throws RuntimeException("Test exception")

        val result = AppConfig.getApiKey()
        assertEquals("", result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveModelName()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveModelName - provider with selected models returns first name`() {
        val provider = createTestProvider(selectedModels = listOf("gpt-4-turbo", "gpt-4"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns ""

        val result = AppConfig.getModelName()
        assertEquals("gpt-4-turbo", result)
    }

    @Test
    fun `resolveModelName - no enabled providers returns empty`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()

        val result = AppConfig.getModelName()
        assertEquals("", result)
    }

    @Test
    fun `resolveModelName - exception returns empty`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } throws RuntimeException("Test exception")

        val result = AppConfig.getModelName()
        assertEquals("", result)
    }

    @Test
    fun `AppConfig - selecting the build default model keeps the custom URL key and model together`() {
        val catalogProvider = createTestProvider(
            id = "deepseek",
            apiHost = "https://api.deepseek.com/v1",
            selectedModels = listOf("deepseek-flash")
        )
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://custom.example.com/v1",
            apiKey = "sk-custom-key",
            selectedModels = listOf("custom-first-model", BuildConfig.API_MODEL)
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(catalogProvider)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(catalogProvider, customProvider)
        every { ConfigStorage.getSecurePrefs() } returns null
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_URL, any()) } returns BuildConfig.API_URL
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_KEY, any()) } returns null
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns BuildConfig.API_MODEL

        assertEquals("https://custom.example.com/v1/chat/completions", AppConfig.getApiUrl())
        assertEquals("sk-custom-key", AppConfig.getApiKey())
        assertEquals(BuildConfig.API_MODEL, AppConfig.getModelName())
    }

    @Test
    fun `AppConfig - upgraded legacy key with build-default URL and model does not bypass configured provider`() {
        val provider = createTestProvider(
            id = "deepseek",
            apiHost = "https://api.deepseek.com/v1",
            apiKey = "sk-deepseek",
            selectedModels = listOf("deepseek-chat")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { ConfigStorage.getSecurePrefs() } returns null
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns ""
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_URL, any()) } returns BuildConfig.API_URL
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_KEY, any()) } returns "sk-legacy-old"
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns BuildConfig.API_MODEL

        val route = AppConfig.resolveLlmRoute()
        assertNotNull(route)
        assertEquals("deepseek", route!!.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", route.apiUrl)
        assertEquals("sk-deepseek", route.apiKey)
        assertEquals("deepseek-chat", route.modelId)
    }

    @Test
    fun `AppConfig - upgraded legacy key with build-default URL and provider model still routes to provider`() {
        val provider = createTestProvider(
            id = "deepseek",
            apiHost = "https://api.deepseek.com/v1",
            apiKey = "sk-deepseek",
            selectedModels = listOf("deepseek-chat")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { ConfigStorage.getSecurePrefs() } returns null
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns ""
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_URL, any()) } returns BuildConfig.API_URL
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_KEY, any()) } returns "sk-legacy-old"
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "deepseek-chat"

        val route = AppConfig.resolveLlmRoute()
        assertNotNull(route)
        assertEquals("deepseek", route!!.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", route.apiUrl)
        assertEquals("sk-deepseek", route.apiKey)
        assertEquals("deepseek-chat", route.modelId)
    }

    @Test
    fun `AppConfig - legacy key with build defaults still works when no provider is configured`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { ConfigStorage.getSecurePrefs() } returns null
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns ""
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_URL, any()) } returns BuildConfig.API_URL
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_KEY, any()) } returns "sk-legacy-only"
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns BuildConfig.API_MODEL

        val route = AppConfig.resolveLlmRoute()
        assertNotNull(route)
        assertEquals("", route!!.providerId)
        assertEquals(BuildConfig.API_URL, route.apiUrl)
        assertEquals("sk-legacy-only", route.apiKey)
        assertEquals(BuildConfig.API_MODEL, route.modelId)
    }

    @Test
    fun `AppConfig - explicit custom legacy URL and model supersedes unpinned provider while pinned provider still wins`() {
        val provider = createTestProvider(
            id = "deepseek",
            apiHost = "https://api.deepseek.com/v1",
            apiKey = "sk-deepseek",
            selectedModels = listOf("deepseek-chat")
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { ConfigStorage.getSecurePrefs() } returns null
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_URL, any()) } returns "https://legacy-proxy.example.com/v1/chat/completions"
        every { mmkvMock.decodeString(ConfigStorage.KEY_API_KEY, any()) } returns "sk-legacy-proxy"
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "custom-legacy-model"

        // Unpinned: explicit custom legacy route is respected
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns ""
        val legacyRoute = AppConfig.resolveLlmRoute()
        assertNotNull(legacyRoute)
        assertEquals("", legacyRoute!!.providerId)
        assertEquals("https://legacy-proxy.example.com/v1/chat/completions", legacyRoute.apiUrl)
        assertEquals("sk-legacy-proxy", legacyRoute.apiKey)
        assertEquals("custom-legacy-model", legacyRoute.modelId)

        // Pinned: explicit provider selection supersedes legacy settings
        every { mmkvMock.decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, any()) } returns "deepseek"
        val pinnedRoute = AppConfig.resolveLlmRoute()
        assertNotNull(pinnedRoute)
        assertEquals("deepseek", pinnedRoute!!.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", pinnedRoute.apiUrl)
        assertEquals("sk-deepseek", pinnedRoute.apiKey)
        assertEquals("deepseek-chat", pinnedRoute.modelId)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveVisionProvider()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveVisionProvider - exact vision model match returns provider`() {
        val providerA = createTestProvider(id = "v-a", name = "Vision A", selectedModels = listOf("gpt-4-vision"))
        val providerB = createTestProvider(id = "v-b", name = "Vision B", selectedModels = listOf("claude-vision"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(providerA, providerB)
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf<LocalProviderConfig>(
            createTestProvider(id = "v-a", selectedModels = listOf("gpt-4-vision")),
            createTestProvider(id = "v-b", selectedModels = listOf("claude-vision"))
        )
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "gpt-4-vision"

        val result = AppConfig.resolveVlmRoute()
        assertNotNull(result)
        assertEquals("v-a", result!!.providerId)
        assertEquals(providerA.id, result?.providerId)
    }

    @Test
    fun `resolveVisionProvider - saved custom provider supplies vision URL and key without catalog entry`() {
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://api.deepseek.com",
            apiKey = "sk-custom-vision-key",
            selectedModels = listOf("deepseek-flash"),
            models = listOf(ModelEntry("deepseek-flash", "DeepSeek Flash", "chat", inputModalities = listOf("image")))
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(createTestProvider())
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(customProvider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "deepseek-flash"

        assertEquals(customProvider.id, AppConfig.resolveVlmRoute()?.providerId)
        assertEquals("https://api.deepseek.com/v1/chat/completions", AppConfig.getVisionBaseUrl())
        assertEquals("sk-custom-vision-key", AppConfig.getVisionApiKey())
    }

    @Test
    fun `resolveVisionProvider - custom provider without API key remains unavailable`() {
        val customProvider = createTestProvider(
            id = "custom",
            apiHost = "https://api.deepseek.com",
            apiKey = "",
            selectedModels = listOf("deepseek-flash"),
            models = listOf(ModelEntry("deepseek-flash", "DeepSeek Flash", "chat", inputModalities = listOf("image")))
        )
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(customProvider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "deepseek-flash"

        assertNull(AppConfig.resolveVlmRoute())
        assertEquals("", AppConfig.getVisionApiKey())
    }

    @Test
    fun `resolveVisionProvider - no providers returns null`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns ""

        val result = AppConfig.resolveVlmRoute()
        assertNull(result)
    }

    @Test
    fun `resolveVisionProvider - exception returns null`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } throws RuntimeException("Test exception")

        val result = AppConfig.resolveVlmRoute()
        assertNull(result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveVisionBaseUrl()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveVisionBaseUrl - from provider host`() {
        val provider = createTestProvider(apiHost = "https://vision.api.com/v1", selectedModels = listOf("gpt-4-vision"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "gpt-4-vision"

        val result = AppConfig.getVisionBaseUrl()
        assertEquals("https://vision.api.com/v1/chat/completions", result)
    }

    @Test
    fun `resolveVisionBaseUrl - from provider host without v1`() {
        val provider = createTestProvider(apiHost = "https://custom.vision.com", selectedModels = listOf("gpt-4o"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "gpt-4o"

        val result = AppConfig.getVisionBaseUrl()
        assertEquals("https://custom.vision.com/v1/chat/completions", result)
    }

    @Test
    fun `vision route without selected model has no live endpoint`() {
        // No providers → resolveVisionProvider returns null
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns ""
        // readVisionProviderId() → "openai_compat" via default
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "openai_compat"

        val result = AppConfig.getVisionBaseUrl()
        assertEquals("", result)
    }

    @Test
    fun `unknown vision provider type does not imply a live endpoint`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns ""
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "unknown_provider"

        val result = AppConfig.getVisionBaseUrl()
        assertEquals("", result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveVisionApiKey()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveVisionApiKey - from provider api key`() {
        val provider = createTestProvider(apiKey = "sk-vision-key", selectedModels = listOf("gpt-4-vision"))
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(provider)
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns "gpt-4-vision"

        val result = AppConfig.getVisionApiKey()
        assertEquals("sk-vision-key", result)
    }

    @Test
    fun `resolveVisionApiKey - no provider returns empty`() {
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns emptyList()
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_MODEL_NAME, any()) } returns ""

        val result = AppConfig.getVisionApiKey()
        assertEquals("", result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveVisionModelName()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveVisionModelName - from openai_compat default model`() {
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "openai_compat"

        val result = ProviderConfigResolver.defaultVisionModel(AppConfig.getVisionProviderId())
        assertEquals("deepseek-chat", result)
    }

    @Test
    fun `resolveVisionModelName - default fallback when provider not registered`() {
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "unknown"

        val result = ProviderConfigResolver.defaultVisionModel(AppConfig.getVisionProviderId())
        assertEquals("deepseek-chat", result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveVisionDefaultBaseUrl()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveVisionDefaultBaseUrl - from openai_compat default`() {
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "openai_compat"

        val result = ProviderConfigResolver.defaultVisionBaseUrl(AppConfig.getVisionProviderId())
        assertEquals("https://api.deepseek.com/v1/chat/completions", result)
    }

    @Test
    fun `resolveVisionDefaultBaseUrl - fallback when provider not registered`() {
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "unknown"

        val result = ProviderConfigResolver.defaultVisionBaseUrl(AppConfig.getVisionProviderId())
        assertEquals("https://api.deepseek.com/v1/chat/completions", result)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  resolveVisionDefaultModel()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `resolveVisionDefaultModel - from openai_compat default`() {
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "openai_compat"

        val result = ProviderConfigResolver.defaultVisionModel(AppConfig.getVisionProviderId())
        assertEquals("deepseek-chat", result)
    }

    @Test
    fun `resolveVisionDefaultModel - fallback when provider not registered`() {
        every { mmkvMock.decodeString(ConfigStorage.KEY_VISION_PROVIDER_ID, any()) } returns "unknown"

        val result = ProviderConfigResolver.defaultVisionModel(AppConfig.getVisionProviderId())
        assertEquals("deepseek-chat", result)
    }
}
