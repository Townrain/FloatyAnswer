package com.hwb.aianswerer.api

import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckCoordinator
import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckId
import com.hwb.aianswerer.api.diagnostics.AvailabilityRemediation
import com.hwb.aianswerer.api.diagnostics.AvailabilitySnapshot
import com.hwb.aianswerer.api.diagnostics.AvailabilityStatus
import com.hwb.aianswerer.api.diagnostics.ExtensionAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.ModelAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.PermissionAvailabilityChecker
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AvailabilityDiagnosticsTest {

    private fun sampleProvider(
        id: String = "deepseek",
        name: String = "DeepSeek",
        type: String = "openai",
        apiHost: String = "https://api.deepseek.com/v1",
        apiKey: String = "sk-test",
        selectedModels: List<String> = listOf("deepseek-chat"),
        modelConfigs: Map<String, CustomModelConfig> = emptyMap()
    ) = LocalProviderConfig(
        id = id,
        name = name,
        type = type,
        apiHost = apiHost,
        anthropicApiHost = null,
        models = emptyList(),
        websites = null,
        apiKey = apiKey,
        enabled = true,
        selectedModels = selectedModels,
        modelConfigs = modelConfigs
    )

    private fun sampleSearch(
        id: String = "tavily",
        name: String = "Tavily",
        apiHost: String = "https://api.tavily.com",
        apiKey: String = "tvly-key",
        requiresApiKey: Boolean = true,
        requiresHost: Boolean = false
    ) = LocalWebSearchConfig(
        id = id,
        name = name,
        apiHost = apiHost,
        url = "",
        requiresApiKey = requiresApiKey,
        requiresHost = requiresHost,
        supportsBasicAuth = false,
        websites = null,
        apiKey = apiKey,
        enabled = true,
        customApiHost = null
    )

    private fun baseSnapshot(
        missingPermissions: List<String> = emptyList(),
        providers: List<LocalProviderConfig> = listOf(sampleProvider()),
        llmModelId: String = "deepseek-chat",
        llmProviderId: String = "deepseek",
        visionEnabled: Boolean = false,
        vlmModelId: String = "",
        vlmProviderId: String = "",
        outputLanguage: String = "中文",
        searchGlobalEnabled: Boolean = false,
        selectedSearchName: String = "关闭",
        searchProviders: List<LocalWebSearchConfig> = emptyList(),
        mcpServers: List<McpServerConfig> = emptyList(),
        mcpClientReady: Boolean = false
    ) = AvailabilitySnapshot(
        missingPermissionTitles = missingPermissions,
        readyPermissionCount = 3 - missingPermissions.size,
        totalPermissionCount = 3,
        enabledProviders = providers,
        llmModelId = llmModelId,
        llmProviderId = llmProviderId,
        legacyLlmUrl = "",
        legacyLlmKey = "",
        visionEnabled = visionEnabled,
        vlmModelId = vlmModelId,
        vlmProviderId = vlmProviderId,
        outputLanguage = outputLanguage,
        searchGlobalEnabled = searchGlobalEnabled,
        selectedSearchName = selectedSearchName,
        enabledSearchProviders = searchProviders,
        enabledMcpServers = mcpServers,
        mcpClientReady = mcpClientReady
    )

    @Test
    fun `reports missing permissions, provider, and search without running probes`() = runBlocking {
        val modelProbeCalls = AtomicInteger(0)
        val searchProbeCalls = AtomicInteger(0)

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                missingPermissions = listOf("悬浮窗权限（未开启）"),
                providers = emptyList(),
                searchGlobalEnabled = true,
                selectedSearchName = "Tavily",
                searchProviders = emptyList()
            ),
            probeModel = {
                modelProbeCalls.incrementAndGet()
                Result.success(100L)
            },
            probeSearch = {
                searchProbeCalls.incrementAndGet()
                Result.success(100L)
            }
        )

        assertEquals(0, modelProbeCalls.get())
        assertEquals(0, searchProbeCalls.get())
        assertFalse(report.allHealthy)
        assertEquals(3, report.missingCount)
        val env = report.items.first { it.id == AvailabilityCheckId.ENVIRONMENT }
        assertEquals(AvailabilityStatus.MISSING, env.status)
        assertEquals(AvailabilityRemediation.PERMISSIONS, env.remediation)
        val llm = report.items.first { it.id == AvailabilityCheckId.LLM }
        assertEquals(AvailabilityStatus.MISSING, llm.status)
        assertEquals(AvailabilityRemediation.MODEL_CONFIG, llm.remediation)
        val search = report.items.first { it.id == AvailabilityCheckId.WEB_SEARCH }
        assertEquals(AvailabilityStatus.MISSING, search.status)
        assertEquals(AvailabilityRemediation.EXTENSION_CONFIG, search.remediation)
    }

    @Test
    fun `same-model LLM and VLM reuses single connectivity probe`() = runBlocking {
        val modelProbeCalls = AtomicInteger(0)
        val visionProvider = sampleProvider(
            id = "openai",
            name = "OpenAI",
            apiHost = "https://api.openai.com/v1",
            selectedModels = listOf("gpt-4o"),
            modelConfigs = mapOf(
                "gpt-4o" to CustomModelConfig(
                    id = "gpt-4o",
                    inputModalities = listOf("text", "image"),
                    supportsTools = true
                )
            )
        )

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                providers = listOf(visionProvider),
                llmModelId = "gpt-4o",
                llmProviderId = "openai",
                visionEnabled = true,
                vlmModelId = "gpt-4o",
                vlmProviderId = "openai",
                searchGlobalEnabled = true,
                selectedSearchName = "Tavily",
                searchProviders = listOf(sampleSearch())
            ),
            probeModel = {
                modelProbeCalls.incrementAndGet()
                Result.success(188L)
            },
            probeSearch = { Result.success(95L) }
        )

        assertTrue(report.allHealthy)
        assertEquals(1, modelProbeCalls.get())
        val vlm = report.items.first { it.id == AvailabilityCheckId.VLM }
        assertEquals(AvailabilityStatus.OK, vlm.status)
        assertEquals("同模型", vlm.badgeText)
        assertEquals(AvailabilityStatus.OK, report.items.first { it.id == AvailabilityCheckId.WEB_SEARCH }.status)
    }

    @Test
    fun `marks search as missing when LLM does not support tools`() = runBlocking {
        val searchProbeCalls = AtomicInteger(0)
        val noToolsProvider = sampleProvider(
            selectedModels = listOf("custom-no-tools"),
            modelConfigs = mapOf(
                "custom-no-tools" to CustomModelConfig(id = "custom-no-tools", supportsTools = false)
            )
        )

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                providers = listOf(noToolsProvider),
                llmModelId = "custom-no-tools",
                searchGlobalEnabled = true,
                selectedSearchName = "Tavily",
                searchProviders = listOf(sampleSearch())
            ),
            probeModel = { Result.success(120L) },
            probeSearch = {
                searchProbeCalls.incrementAndGet()
                Result.success(80L)
            }
        )

        assertEquals(0, searchProbeCalls.get())
        val search = report.items.first { it.id == AvailabilityCheckId.WEB_SEARCH }
        assertEquals(AvailabilityStatus.MISSING, search.status)
        assertEquals("模型受限", search.badgeText)
        assertEquals(AvailabilityRemediation.MODEL_CONFIG, search.remediation)
    }

    @Test
    fun `surfaces probe failures and unimplemented MCP client clearly`() = runBlocking {
        val mcpServer = McpServerConfig(
            id = "mcp1",
            name = "本地题库",
            transport = McpTransport.SSE,
            endpoint = "http://127.0.0.1:3001/sse",
            enabled = true
        )

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                outputLanguage = "日本語 (VLM)",
                visionEnabled = false,
                searchGlobalEnabled = true,
                selectedSearchName = "Tavily",
                searchProviders = listOf(sampleSearch()),
                mcpServers = listOf(mcpServer),
                mcpClientReady = false
            ),
            probeModel = { Result.failure(Exception("HTTP 401")) },
            probeSearch = { Result.success(64L) }
        )

        assertEquals(1, report.failedCount)
        assertEquals(2, report.missingCount)
        val llm = report.items.first { it.id == AvailabilityCheckId.LLM }
        assertEquals(AvailabilityStatus.FAILED, llm.status)
        assertTrue(llm.detail.contains("401"))
        val vlm = report.items.first { it.id == AvailabilityCheckId.VLM }
        assertEquals(AvailabilityStatus.MISSING, vlm.status)
        val mcp = report.items.first { it.id == AvailabilityCheckId.MCP }
        assertEquals(AvailabilityStatus.MISSING, mcp.status)
        assertEquals("待接入", mcp.badgeText)
    }

    @Test
    fun `decoupled single-link probes work cleanly for Settings diagnostics reuse`() = runBlocking {
        val okSnapshot = baseSnapshot(
            providers = listOf(sampleProvider(type = "ollama", apiKey = "", selectedModels = listOf("llama3"))),
            llmModelId = "llama3",
            visionEnabled = false,
            searchGlobalEnabled = true,
            selectedSearchName = "Tavily",
            searchProviders = listOf(sampleSearch())
        )

        val llmOk = ModelAvailabilityChecker.probeActiveLlm(okSnapshot) { Result.success(42L) }
        assertTrue("Ollama without API key should be probed", llmOk.isSuccess)
        assertEquals(42L, llmOk.getOrNull())

        val vlmDisabled = ModelAvailabilityChecker.probeActiveVlm(okSnapshot) { Result.success(10L) }
        assertTrue("Disabled VLM should fail fast without probing", vlmDisabled.isFailure)

        val searchOk = ExtensionAvailabilityChecker.probeActiveSearch(okSnapshot) { Result.success(77L) }
        assertTrue(searchOk.isSuccess)
        assertEquals(77L, searchOk.getOrNull())

        val permOk = PermissionAvailabilityChecker.check(okSnapshot)
        assertEquals(AvailabilityStatus.OK, permOk.status)
        assertEquals("3/3", permOk.badgeText)
    }
}
