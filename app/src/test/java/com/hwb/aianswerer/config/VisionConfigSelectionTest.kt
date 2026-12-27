package com.hwb.aianswerer.config

import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ModelEntry
import org.junit.Assert.assertFalse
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
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "deepseek-chat",
                storedBaseUrl = "",
                storedApiKey = "",
                provider = provider(selected = listOf("deepseek-chat")),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = false
            )
        )
    }

    @Test
    fun `explicit vision model owned by enabled provider with key is valid`() {
        assertTrue(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o",
                storedBaseUrl = "",
                storedApiKey = "",
                provider = provider(),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
    }

    @Test
    fun `disabled provider or model removed from selection is invalid`() {
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o", storedBaseUrl = "", storedApiKey = "",
                provider = provider(enabled = false),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o", storedBaseUrl = "", storedApiKey = "",
                provider = provider(selected = listOf("deepseek-chat")),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
    }

    @Test
    fun `missing provider key or vision model is invalid`() {
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o", storedBaseUrl = "", storedApiKey = "",
                provider = provider(key = ""),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "", storedBaseUrl = "", storedApiKey = "",
                provider = provider(),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
    }

    @Test
    fun `legacy standalone url plus key remains valid`() {
        assertTrue(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o",
                storedBaseUrl = "https://legacy.example.com/v1/chat/completions",
                storedApiKey = "sk-legacy",
                provider = null,
                providerBaseUrl = "",
                isVisionCapable = true
            )
        )
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o",
                storedBaseUrl = "https://legacy.example.com/v1/chat/completions",
                storedApiKey = "",
                provider = null,
                providerBaseUrl = "",
                isVisionCapable = true
            )
        )
    }

    @Test
    fun `partial legacy host must match owning provider`() {
        assertFalse(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o",
                storedBaseUrl = "https://other.example.com/v1/chat/completions",
                storedApiKey = "",
                provider = provider(),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
        assertTrue(
            VisionConfig.isVisionSelectionUsable(
                storedModel = "gpt-4o",
                storedBaseUrl = "https://api.example.com/v1/chat/completions",
                storedApiKey = "",
                provider = provider(),
                providerBaseUrl = "https://api.example.com/v1/chat/completions",
                isVisionCapable = true
            )
        )
    }
}
