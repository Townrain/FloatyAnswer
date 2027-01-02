package com.hwb.aianswerer.api

import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckCoordinator
import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckId
import com.hwb.aianswerer.api.diagnostics.AvailabilityRemediation
import com.hwb.aianswerer.api.diagnostics.AvailabilitySnapshot
import com.hwb.aianswerer.api.diagnostics.AvailabilityStatus
import com.hwb.aianswerer.api.diagnostics.AsrAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.ExtensionAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.LocalBankAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.ModelAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.PermissionAvailabilityChecker
import com.hwb.aianswerer.api.diagnostics.StealthProtectionAvailabilityChecker
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpToolDefinition
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.overlay.StealthProbeChannel
import com.hwb.aianswerer.overlay.StealthSelfTestCache
import com.hwb.aianswerer.overlay.StealthVerdict
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.ResolvedModelRoute
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.pages.settings.resolveStealthSettingsBadge
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AvailabilityDiagnosticsTest {

    private fun sampleRoute(
        providerId: String = "deepseek",
        providerName: String = "DeepSeek",
        providerType: String = "openai",
        apiUrl: String = "https://api.deepseek.com/v1/chat/completions",
        apiKey: String = "sk-test",
        modelId: String = "deepseek-chat",
        supportsTools: Boolean = true,
        supportsVision: Boolean = false
    ) = ResolvedModelRoute(
        providerId = providerId,
        providerName = providerName,
        providerType = providerType,
        apiUrl = apiUrl,
        apiKey = apiKey,
        modelId = modelId,
        supportsTools = supportsTools,
        supportsVision = supportsVision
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
        llmTarget: ResolvedModelRoute? = sampleRoute(),
        visionRequested: Boolean = false,
        vlmTarget: ResolvedModelRoute? = null,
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
        llmTarget = llmTarget,
        visionRequested = visionRequested,
        vlmTarget = vlmTarget,
        visionJsonMode = false,
        outputLanguage = outputLanguage,
        searchGlobalEnabled = searchGlobalEnabled,
        selectedSearchName = selectedSearchName,
        enabledSearchProviders = searchProviders,
        enabledMcpServers = mcpServers,
        mcpClientReady = mcpClientReady
    )

    @Test
    fun `ASR availability skips disabled and reports permission and local-engine blockers`() {
        val disabled = AsrAvailabilityChecker.check(baseSnapshot())
        assertEquals(AvailabilityCheckId.AUDIO_ASR, disabled.id)
        assertEquals(AvailabilityStatus.SKIPPED, disabled.status)

        val missingPermission = AsrAvailabilityChecker.check(
            baseSnapshot().copy(
                audioAsrEnabled = true,
                audioRecordPermissionGranted = false,
                asrEndpoint = "https://asr.example.test/v1",
                asrApiKey = "key"
            )
        )
        assertEquals(AvailabilityStatus.MISSING, missingPermission.status)
        assertEquals(AvailabilityRemediation.AUDIO_CONFIG, missingPermission.remediation)
        assertTrue(missingPermission.detail.contains("录音权限"))

        val localEngine = AsrAvailabilityChecker.check(
            baseSnapshot().copy(
                audioAsrEnabled = true,
                asrEngineMode = AsrEngineMode.LOCAL_SHERPA,
                asrEndpoint = "https://asr.example.test/v1",
                asrApiKey = "key"
            )
        )
        assertEquals(AvailabilityStatus.MISSING, localEngine.status)
        assertTrue(localEngine.detail.contains("Sherpa"))
    }

    @Test
    fun `ASR availability requires remote key but allows empty loopback key`() {
        val remoteMissingKey = AsrAvailabilityChecker.check(
            baseSnapshot().copy(
                audioAsrEnabled = true,
                asrEndpoint = "https://asr.example.test/v1",
                asrApiKey = ""
            )
        )
        assertEquals(AvailabilityStatus.MISSING, remoteMissingKey.status)
        assertTrue(remoteMissingKey.detail.contains("API Key"))

        val loopback = AsrAvailabilityChecker.check(
            baseSnapshot().copy(
                audioAsrEnabled = true,
                asrEndpoint = "http://127.0.0.1:8080",
                asrApiKey = ""
            )
        )
        assertEquals(AvailabilityStatus.OK, loopback.status)
        assertEquals("本机端点", loopback.badgeText)
    }

    @Test
    fun `homepage ASR check probes a configured endpoint and reports connection failure`() = runBlocking {
        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot().copy(
                audioAsrEnabled = true,
                asrEndpoint = "https://asr.example.test/v1",
                asrApiKey = "configured-key"
            ),
            probeModel = { Result.success(20L) },
            probeAsr = { endpoint, key ->
                assertEquals("https://asr.example.test/v1", endpoint)
                assertEquals("configured-key", key)
                Result.failure(IllegalStateException("ASR probe timed out"))
            }
        )

        val asr = report.items.single { it.id == AvailabilityCheckId.AUDIO_ASR }
        assertEquals(AvailabilityStatus.FAILED, asr.status)
        assertEquals("连接失败", asr.badgeText)
        assertTrue(asr.detail.contains("timed out"))
    }

    @Test
    fun `offline-only mode skips remote ASR probe while allowing local loopback ASR`() = runBlocking {
        val asrProbeCalls = AtomicInteger(0)
        val offlineRemoteReport = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot().copy(
                bankMode = BankMode.OFFLINE_ONLY,
                audioAsrEnabled = true,
                asrEndpoint = "https://asr.example.test/v1",
                asrApiKey = "configured-key"
            ),
            probeModel = { Result.success(20L) },
            probeAsr = { _, _ ->
                asrProbeCalls.incrementAndGet()
                Result.success(10L)
            }
        )

        val remoteItem = offlineRemoteReport.items.single { it.id == AvailabilityCheckId.AUDIO_ASR }
        assertEquals(AvailabilityStatus.SKIPPED, remoteItem.status)
        assertEquals("离线跳过", remoteItem.badgeText)
        assertEquals(0, asrProbeCalls.get())

        val cleartextIpv6 = AsrAvailabilityChecker.check(
            baseSnapshot().copy(
                audioAsrEnabled = true,
                asrEndpoint = "http://[::1]:8080/v1",
                asrApiKey = ""
            )
        )
        assertEquals(AvailabilityStatus.MISSING, cleartextIpv6.status)
        assertEquals("明文受限", cleartextIpv6.badgeText)

        val offlineLocalReport = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot().copy(
                bankMode = BankMode.OFFLINE_ONLY,
                audioAsrEnabled = true,
                asrEndpoint = "http://127.0.0.1:8080/v1",
                asrApiKey = ""
            ),
            probeModel = { Result.success(20L) },
            probeAsr = { _, _ ->
                asrProbeCalls.incrementAndGet()
                Result.success(12L)
            }
        )
        val localItem = offlineLocalReport.items.single { it.id == AvailabilityCheckId.AUDIO_ASR }
        assertEquals(AvailabilityStatus.OK, localItem.status)
        assertEquals(1, asrProbeCalls.get())
    }

    @Test
    fun `reports missing permissions, provider, and search without running probes`() = runBlocking {
        val modelProbeCalls = AtomicInteger(0)
        val searchProbeCalls = AtomicInteger(0)

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                missingPermissions = listOf("悬浮窗权限（未开启）"),
                llmTarget = null,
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
    fun `same-model LLM and VLM run independent text and image probes`() = runBlocking {
        val modelProbeCalls = AtomicInteger(0)
        val visionProbeCalls = AtomicInteger(0)
        val visionRoute = sampleRoute(
            providerId = "openai",
            providerName = "OpenAI",
            apiUrl = "https://api.openai.com/v1/chat/completions",
            modelId = "gpt-4o",
            supportsVision = true
        )

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                llmTarget = visionRoute,
                visionRequested = true,
                vlmTarget = visionRoute,
                searchGlobalEnabled = true,
                selectedSearchName = "Tavily",
                searchProviders = listOf(sampleSearch())
            ),
            probeModel = {
                modelProbeCalls.incrementAndGet()
                Result.success(188L)
            },
            probeVision = {
                visionProbeCalls.incrementAndGet()
                Result.failure(IllegalStateException("does not accept images"))
            },
            probeSearch = { Result.success(95L) }
        )

        assertFalse(report.allHealthy)
        assertEquals(1, modelProbeCalls.get())
        assertEquals(1, visionProbeCalls.get())
        assertEquals(AvailabilityStatus.OK, report.items.first { it.id == AvailabilityCheckId.LLM }.status)
        val vlm = report.items.first { it.id == AvailabilityCheckId.VLM }
        assertEquals(AvailabilityStatus.FAILED, vlm.status)
        assertTrue(vlm.detail.contains("does not accept images"))
        assertEquals(AvailabilityStatus.OK, report.items.first { it.id == AvailabilityCheckId.WEB_SEARCH }.status)
    }

    @Test
    fun `marks search as missing when LLM does not support tools`() = runBlocking {
        val searchProbeCalls = AtomicInteger(0)
        val noToolsRoute = sampleRoute(
            modelId = "custom-no-tools",
            supportsTools = false
        )

        val report = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                llmTarget = noToolsRoute,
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
                visionRequested = false,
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
            llmTarget = sampleRoute(providerType = "ollama", apiKey = "", modelId = "llama3"),
            visionRequested = false,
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

    @Test
    fun `search disabled selection skips both Home and advanced diagnostics`() = runBlocking {
        val snapshot = baseSnapshot(
            searchGlobalEnabled = true,
            selectedSearchName = "关闭",
            searchProviders = listOf(sampleSearch())
        )
        val unexpectedProbe: suspend (LocalWebSearchConfig) -> Result<Long> = { error("search is disabled") }
        val homeCheck = ExtensionAvailabilityChecker.checkSearch(snapshot, true, unexpectedProbe)
        assertEquals(AvailabilityStatus.SKIPPED, homeCheck.status)
        assertTrue(ExtensionAvailabilityChecker.probeActiveSearch(snapshot, unexpectedProbe).isFailure)
    }

    @Test
    fun `search check distinguishes missing LLM from tool-unsupported LLM`() = runBlocking {
        val snapshot = baseSnapshot(
            llmTarget = null,
            searchGlobalEnabled = true,
            selectedSearchName = "Tavily",
            searchProviders = listOf(sampleSearch())
        )
        val item = ExtensionAvailabilityChecker.checkSearch(snapshot, llmSupportsTools = false) {
            error("should not probe without LLM")
        }
        assertEquals(AvailabilityStatus.MISSING, item.status)
        assertEquals("缺主模型", item.badgeText)
        assertEquals(AvailabilityRemediation.MODEL_CONFIG, item.remediation)
    }

    @Test
    fun `restoring search provider clears the explicit disabled sentinel`() {
        assertEquals("Tavily", com.hwb.aianswerer.api.search.WebSearchSelection.restoredProviderName("关闭", listOf("Tavily", "Bing")))
        assertEquals("", com.hwb.aianswerer.api.search.WebSearchSelection.restoredProviderName("关闭", emptyList()))
        assertEquals(null, com.hwb.aianswerer.api.search.WebSearchSelection.restoredProviderName("Tavily", listOf("Bing")))
    }

    @Test
    fun `checkMcp runs independently of web search switch, checks enabled tools, and enforces probe timeout`() = runBlocking {
        val srvWithEnabledTool = McpServerConfig(
            id = "mcp_ok",
            name = "MathMCP",
            transport = McpTransport.STREAMABLE_HTTP,
            endpoint = "http://127.0.0.1:3001/mcp",
            enabled = true,
            tools = listOf(McpToolDefinition(name = "calc", enabled = true))
        )
        // 1) Web search switch is OFF, but MCP must still be checked and report OK when tools are enabled
        val okItem = ExtensionAvailabilityChecker.checkMcp(
            snapshot = baseSnapshot(
                searchGlobalEnabled = false,
                mcpServers = listOf(srvWithEnabledTool),
                mcpClientReady = true
            ),
            llmSupportsTools = true,
            probeMcp = { Result.success(25L) }
        )
        assertEquals(AvailabilityStatus.OK, okItem.status)
        assertEquals("25ms", okItem.badgeText)

        // 2) Server handshake succeeds, but all local tools are disabled -> MISSING ("0 工具开启")
        val allDisabledSrv = srvWithEnabledTool.copy(
            tools = listOf(McpToolDefinition(name = "calc", enabled = false))
        )
        val noToolsItem = ExtensionAvailabilityChecker.checkMcp(
            snapshot = baseSnapshot(
                searchGlobalEnabled = false,
                mcpServers = listOf(allDisabledSrv),
                mcpClientReady = true
            ),
            llmSupportsTools = true,
            probeMcp = { Result.success(20L) }
        )
        assertEquals(AvailabilityStatus.MISSING, noToolsItem.status)
        assertEquals("0 工具开启", noToolsItem.badgeText)
        assertEquals(AvailabilityRemediation.EXTENSION_CONFIG, noToolsItem.remediation)

        // 3) Slow probe exceeds probeTimeoutMs -> FAILED with timeout message
        val timeoutItem = ExtensionAvailabilityChecker.checkMcp(
            snapshot = baseSnapshot(
                searchGlobalEnabled = false,
                mcpServers = listOf(srvWithEnabledTool),
                mcpClientReady = true
            ),
            llmSupportsTools = true,
            probeMcp = {
                delay(5_000L)
                Result.success(5_000L)
            },
            probeTimeoutMs = 100L
        )
        assertEquals(AvailabilityStatus.FAILED, timeoutItem.status)
        assertTrue("Expected timeout detail, got: ${timeoutItem.detail}", timeoutItem.detail.contains("超时"))
    }

    @Test
    fun `search availability flags official Firecrawl missing key while allowing self-hosted keyless Firecrawl`() = runBlocking {
        val probeCalls = AtomicInteger(0)
        val officialMissingKey = sampleSearch(
            id = "firecrawl",
            name = "Firecrawl",
            apiHost = "https://api.firecrawl.dev",
            apiKey = "",
            requiresApiKey = false
        ).copy(apiKeyOptional = true)

        val missingItem = ExtensionAvailabilityChecker.checkSearch(
            snapshot = baseSnapshot(
                searchGlobalEnabled = true,
                selectedSearchName = "Firecrawl",
                searchProviders = listOf(officialMissingKey)
            ),
            llmSupportsTools = true,
            probeSearch = {
                probeCalls.incrementAndGet()
                Result.success(50L)
            }
        )
        assertEquals(AvailabilityStatus.MISSING, missingItem.status)
        assertEquals("缺 Key", missingItem.badgeText)
        assertEquals(0, probeCalls.get())

        val selfHostedKeyless = officialMissingKey.copy(
            apiHost = "http://192.168.1.20:3002",
            customApiHost = "http://192.168.1.20:3002"
        )
        val okItem = ExtensionAvailabilityChecker.checkSearch(
            snapshot = baseSnapshot(
                searchGlobalEnabled = true,
                selectedSearchName = "Firecrawl",
                searchProviders = listOf(selfHostedKeyless)
            ),
            llmSupportsTools = true,
            probeSearch = {
                probeCalls.incrementAndGet()
                Result.success(42L)
            }
        )
        assertEquals(AvailabilityStatus.OK, okItem.status)
        assertEquals("42ms", okItem.badgeText)
        assertEquals(1, probeCalls.get())
    }

    @Test
    fun `local bank availability covers disabled, empty, ready, RAG probe, and offline-only LLM skip`() = runBlocking {
        // 1. Disabled -> SKIPPED
        val skipped = LocalBankAvailabilityChecker.check(baseSnapshot())
        assertEquals(AvailabilityCheckId.LOCAL_BANK, skipped.id)
        assertEquals(AvailabilityStatus.SKIPPED, skipped.status)

        // 2. Enabled with 0 questions -> MISSING
        val empty = LocalBankAvailabilityChecker.check(
            baseSnapshot().copy(bankMode = BankMode.HYBRID, enabledBankCount = 0, enabledBankQuestionCount = 0)
        )
        assertEquals(AvailabilityStatus.MISSING, empty.status)
        assertEquals("无可用题库", empty.badgeText)
        assertEquals(AvailabilityRemediation.EXTENSION_CONFIG, empty.remediation)

        // 3. Enabled with banks, RAG disabled -> OK
        val bankOnlyOk = LocalBankAvailabilityChecker.check(
            baseSnapshot().copy(bankMode = BankMode.HYBRID, enabledBankCount = 2, enabledBankQuestionCount = 350)
        )
        assertEquals(AvailabilityStatus.OK, bankOnlyOk.status)
        assertEquals("350 题", bankOnlyOk.badgeText)

        // 4. RAG enabled without model -> MISSING
        val missingRag = LocalBankAvailabilityChecker.check(
            baseSnapshot().copy(
                bankMode = BankMode.HYBRID,
                enabledBankCount = 1,
                enabledBankQuestionCount = 100,
                bankRagEnabled = true,
                bankRagTarget = null
            )
        )
        assertEquals(AvailabilityStatus.MISSING, missingRag.status)
        assertEquals("缺核对模型", missingRag.badgeText)

        // 5. RAG enabled + probe OK / FAIL
        val ragRoute = sampleRoute(
            providerId = "ollama",
            providerName = "Ollama",
            providerType = "ollama",
            apiUrl = "http://127.0.0.1:11434/v1/chat/completions",
            apiKey = "",
            modelId = "qwen2.5:1.5b"
        )
        val ragOk = LocalBankAvailabilityChecker.check(
            baseSnapshot().copy(
                bankMode = BankMode.HYBRID,
                enabledBankCount = 1,
                enabledBankQuestionCount = 100,
                bankRagEnabled = true,
                bankRagTarget = ragRoute
            ),
            probeRagModel = { Result.success(38L) }
        )
        assertEquals(AvailabilityStatus.OK, ragOk.status)
        assertEquals("38ms", ragOk.badgeText)

        val ragFail = LocalBankAvailabilityChecker.check(
            baseSnapshot().copy(
                bankMode = BankMode.HYBRID,
                enabledBankCount = 1,
                enabledBankQuestionCount = 100,
                bankRagEnabled = true,
                bankRagTarget = ragRoute
            ),
            probeRagModel = { Result.failure(IllegalStateException("connection refused")) }
        )
        assertEquals(AvailabilityStatus.FAILED, ragFail.status)
        assertTrue(ragFail.detail.contains("connection refused"))

        // 6. Full coordinator in OFFLINE_ONLY mode without cloud LLM -> LLM is SKIPPED and report is healthy
        val offlineReport = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(llmTarget = null).copy(
                bankMode = BankMode.OFFLINE_ONLY,
                enabledBankCount = 1,
                enabledBankQuestionCount = 500
            )
        )
        assertTrue("Offline-only local bank report should be healthy", offlineReport.allHealthy)
        assertEquals(
            AvailabilityStatus.SKIPPED,
            offlineReport.items.first { it.id == AvailabilityCheckId.LLM }.status
        )
        assertEquals(
            AvailabilityStatus.OK,
            offlineReport.items.first { it.id == AvailabilityCheckId.LOCAL_BANK }.status
        )

        // 7. OFFLINE_ONLY with cloud LLM/VLM/Search/MCP configured -> all cloud checks SKIPPED without network probes
        var cloudProbed = false
        val offlineWithCloudConfigured = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot(
                llmTarget = sampleRoute(),
                vlmTarget = sampleRoute(modelId = "gpt-4o", supportsVision = true),
                visionRequested = true,
                searchGlobalEnabled = true,
                selectedSearchName = "Tavily",
                searchProviders = listOf(sampleSearch()),
                mcpServers = listOf(
                    McpServerConfig(
                        id = "mcp_1",
                        name = "RemoteMCP",
                        endpoint = "https://mcp.example.com/sse",
                        transport = McpTransport.STREAMABLE_HTTP,
                        enabled = true,
                        tools = listOf(McpToolDefinition("search", "search", enabled = true))
                    )
                ),
                mcpClientReady = true
            ).copy(
                bankMode = BankMode.OFFLINE_ONLY,
                enabledBankCount = 1,
                enabledBankQuestionCount = 200
            ),
            probeModel = { cloudProbed = true; Result.failure(IllegalStateException("offline")) },
            probeVision = { cloudProbed = true; Result.failure(IllegalStateException("offline")) },
            probeSearch = { cloudProbed = true; Result.failure(IllegalStateException("offline")) },
            probeMcp = { cloudProbed = true; Result.failure(IllegalStateException("offline")) }
        )
        assertTrue("OFFLINE_ONLY with configured cloud services must stay healthy offline", offlineWithCloudConfigured.allHealthy)
        assertTrue("Cloud probes must not run in OFFLINE_ONLY mode", !cloudProbed)
        assertEquals(AvailabilityStatus.SKIPPED, offlineWithCloudConfigured.items.first { it.id == AvailabilityCheckId.LLM }.status)
        assertEquals(AvailabilityStatus.SKIPPED, offlineWithCloudConfigured.items.first { it.id == AvailabilityCheckId.VLM }.status)
        assertEquals(AvailabilityStatus.SKIPPED, offlineWithCloudConfigured.items.first { it.id == AvailabilityCheckId.WEB_SEARCH }.status)
        assertEquals(AvailabilityStatus.SKIPPED, offlineWithCloudConfigured.items.first { it.id == AvailabilityCheckId.MCP }.status)
        assertEquals(AvailabilityStatus.OK, offlineWithCloudConfigured.items.first { it.id == AvailabilityCheckId.LOCAL_BANK }.status)
    }

    @Test
    fun `stealth protection checker covers all statuses, verdicts, and OS invalidation`() {
        val fp = "20260101.001"
        fun cache(
            verdict: StealthVerdict,
            channel: StealthProbeChannel = StealthProbeChannel.MEDIA_PROJECTION,
            osFingerprint: String = fp,
            sdkInt: Int = 34,
            reason: String? = null
        ) = StealthSelfTestCache(
            verdict = verdict,
            channel = channel,
            osFingerprint = osFingerprint,
            sdkInt = sdkInt,
            testedAtMs = 1_700_000_000_000L,
            detailReason = reason
        )

        // 1. Stealth OFF -> SKIPPED
        val off = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = false,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = null
        )
        assertEquals(AvailabilityCheckId.STEALTH_PROTECTION, off.id)
        assertEquals(AvailabilityStatus.SKIPPED, off.status)
        assertEquals("未开启", off.badgeText)
        assertEquals(AvailabilityRemediation.NONE, off.remediation)

        // 2. API < 31 -> OK (FLAG_SECURE black box)
        val legacy = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 30,
            overlayGranted = false,
            currentOsFingerprint = fp,
            cache = null
        )
        assertEquals(AvailabilityStatus.OK, legacy.status)
        assertEquals("黑块隐身", legacy.badgeText)
        assertEquals(AvailabilityRemediation.NONE, legacy.remediation)

        // 3. API >= 31 without overlay permission -> MISSING + PERMISSIONS
        val noOverlay = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = false,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.OMITTED_NO_BLACK_BOX)
        )
        assertEquals(AvailabilityStatus.MISSING, noOverlay.status)
        assertEquals("缺悬浮窗权限", noOverlay.badgeText)
        assertEquals(AvailabilityRemediation.PERMISSIONS, noOverlay.remediation)

        // 4. API >= 31 untested -> MISSING + STEALTH_SELF_TEST
        val untested = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = null
        )
        assertEquals(AvailabilityStatus.MISSING, untested.status)
        assertEquals("待实测", untested.badgeText)
        assertEquals(AvailabilityRemediation.STEALTH_SELF_TEST, untested.remediation)

        // 5. OMITTED_NO_BLACK_BOX -> OK with retest remediation
        val omitted = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.OMITTED_NO_BLACK_BOX, StealthProbeChannel.MEDIA_PROJECTION)
        )
        assertEquals(AvailabilityStatus.OK, omitted.status)
        assertEquals("完全隐身", omitted.badgeText)
        assertTrue(omitted.detail.contains("MediaProjection"))
        assertEquals(AvailabilityRemediation.STEALTH_SELF_TEST, omitted.remediation)

        val omittedShizuku = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.OMITTED_NO_BLACK_BOX, StealthProbeChannel.SHIZUKU)
        )
        assertEquals(AvailabilityStatus.OK, omittedShizuku.status)
        assertTrue(omittedShizuku.detail.contains("Shizuku"))
        assertTrue(omittedShizuku.detail.contains("差异"))

        // 6. MASKED_BLACK_BOX -> MISSING (yellow warning, not FAILED)
        val masked = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.MASKED_BLACK_BOX)
        )
        assertEquals(AvailabilityStatus.MISSING, masked.status)
        assertEquals("黑块隐身", masked.badgeText)
        assertEquals(AvailabilityRemediation.STEALTH_SELF_TEST, masked.remediation)

        // 7. EXPOSED_VISIBLE -> FAILED (red error)
        val exposed = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.EXPOSED_VISIBLE, StealthProbeChannel.ROOT)
        )
        assertEquals(AvailabilityStatus.FAILED, exposed.status)
        assertEquals("可能被截到", exposed.badgeText)
        assertTrue(exposed.detail.contains("Root"))
        assertEquals(AvailabilityRemediation.STEALTH_SELF_TEST, exposed.remediation)

        // 8. API_UNSUPPORTED -> MISSING with failure reason
        val apiUnsupported = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.API_UNSUPPORTED, reason = "NoSuchMethodException")
        )
        assertEquals(AvailabilityStatus.MISSING, apiUnsupported.status)
        assertEquals("仅黑块隐身", apiUnsupported.badgeText)
        assertTrue(apiUnsupported.detail.contains("NoSuchMethodException"))

        // 9. INCONCLUSIVE -> MISSING ("实测未完成")
        val inconclusive = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.INCONCLUSIVE, reason = "实测超时")
        )
        assertEquals(AvailabilityStatus.MISSING, inconclusive.status)
        assertEquals("实测未完成", inconclusive.badgeText)
        assertTrue(inconclusive.detail.contains("实测超时"))

        // 10. OS INCREMENTAL or SDK change invalidates cache back to "待实测"
        val afterOta = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = "20260201.002",
            cache = cache(StealthVerdict.OMITTED_NO_BLACK_BOX)
        )
        assertEquals(AvailabilityStatus.MISSING, afterOta.status)
        assertEquals("待实测", afterOta.badgeText)

        val afterSdkUpgrade = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 35,
            overlayGranted = true,
            currentOsFingerprint = fp,
            cache = cache(StealthVerdict.OMITTED_NO_BLACK_BOX, sdkInt = 34)
        )
        assertEquals(AvailabilityStatus.MISSING, afterSdkUpgrade.status)
        assertEquals("待实测", afterSdkUpgrade.badgeText)
    }

    @Test
    fun `coordinator integrates stealth check after environment without skewing health for SKIPPED or legacy API`() = runBlocking {
        // 1. Stealth OFF (SKIPPED) -> report remains allHealthy
        val offReport = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot().copy(
                stealthModeEnabled = false,
                sdkInt = 34,
                overlayGranted = true,
                currentOsFingerprint = "fp1"
            ),
            probeModel = { Result.success(50L) }
        )
        assertTrue(offReport.allHealthy)
        assertEquals(AvailabilityCheckId.ENVIRONMENT, offReport.items[0].id)
        assertEquals(AvailabilityCheckId.STEALTH_PROTECTION, offReport.items[1].id)
        assertEquals(AvailabilityStatus.SKIPPED, offReport.items[1].status)

        // 2. API < 31 with stealth ON -> OK, allHealthy remains true
        val legacyReport = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot().copy(
                stealthModeEnabled = true,
                sdkInt = 30,
                overlayGranted = true,
                currentOsFingerprint = "fp1"
            ),
            probeModel = { Result.success(50L) }
        )
        assertTrue(legacyReport.allHealthy)
        assertEquals(AvailabilityStatus.OK, legacyReport.items[1].status)

        // 3. API 34 with MASKED_BLACK_BOX -> missingCount=1, failedCount=0, allHealthy=false
        val maskedReport = AvailabilityCheckCoordinator.runFullCheck(
            snapshot = baseSnapshot().copy(
                stealthModeEnabled = true,
                sdkInt = 34,
                overlayGranted = true,
                currentOsFingerprint = "fp1",
                stealthSelfTestCache = StealthSelfTestCache(
                    verdict = StealthVerdict.MASKED_BLACK_BOX,
                    channel = StealthProbeChannel.MEDIA_PROJECTION,
                    osFingerprint = "fp1",
                    sdkInt = 34,
                    testedAtMs = 1L
                )
            ),
            probeModel = { Result.success(50L) }
        )
        assertFalse(maskedReport.allHealthy)
        assertEquals(1, maskedReport.missingCount)
        assertEquals(0, maskedReport.failedCount)

        // 4. In-place replacement updates only STEALTH_PROTECTION item
        val updatedOmitted = StealthProtectionAvailabilityChecker.check(
            stealthModeEnabled = true,
            sdkInt = 34,
            overlayGranted = true,
            currentOsFingerprint = "fp1",
            cache = StealthSelfTestCache(
                verdict = StealthVerdict.OMITTED_NO_BLACK_BOX,
                channel = StealthProbeChannel.MEDIA_PROJECTION,
                osFingerprint = "fp1",
                sdkInt = 34,
                testedAtMs = 2L
            )
        )
        val patched = maskedReport.copy(
            items = StealthProtectionAvailabilityChecker.replaceInItems(maskedReport.items, updatedOmitted)
        )
        assertTrue(patched.allHealthy)
        assertEquals(maskedReport.items.size, patched.items.size)
        assertEquals("完全隐身", patched.items[1].badgeText)
    }

    @Test
    fun `settings stealth badge reflects legacy API, cache verdicts, and OS invalidation`() {
        val legacy = resolveStealthSettingsBadge(sdkInt = 30, currentOsFingerprint = "fp", cache = null)
        assertEquals(BadgeTone.OK, legacy.tone)

        val untested = resolveStealthSettingsBadge(sdkInt = 34, currentOsFingerprint = "fp", cache = null)
        assertEquals("未实测", untested.text)
        assertEquals(BadgeTone.NEUTRAL, untested.tone)

        val omitted = resolveStealthSettingsBadge(
            sdkInt = 34,
            currentOsFingerprint = "fp",
            cache = StealthSelfTestCache(StealthVerdict.OMITTED_NO_BLACK_BOX, StealthProbeChannel.MEDIA_PROJECTION, "fp", 34, 1L)
        )
        assertEquals("本机实测：完全隐身", omitted.text)
        assertEquals(BadgeTone.OK, omitted.tone)

        val masked = resolveStealthSettingsBadge(
            sdkInt = 34,
            currentOsFingerprint = "fp",
            cache = StealthSelfTestCache(StealthVerdict.MASKED_BLACK_BOX, StealthProbeChannel.SHIZUKU, "fp", 34, 1L)
        )
        assertEquals("本机实测：黑块隐身", masked.text)
        assertEquals(BadgeTone.WARN, masked.tone)

        val exposed = resolveStealthSettingsBadge(
            sdkInt = 34,
            currentOsFingerprint = "fp",
            cache = StealthSelfTestCache(StealthVerdict.EXPOSED_VISIBLE, StealthProbeChannel.ROOT, "fp", 34, 1L)
        )
        assertEquals("可能被截到", exposed.text)
        assertEquals(BadgeTone.ERR, exposed.tone)

        val stale = resolveStealthSettingsBadge(
            sdkInt = 34,
            currentOsFingerprint = "fp-new",
            cache = StealthSelfTestCache(StealthVerdict.OMITTED_NO_BLACK_BOX, StealthProbeChannel.MEDIA_PROJECTION, "fp-old", 34, 1L)
        )
        assertEquals("未实测", stale.text)
        assertEquals(BadgeTone.NEUTRAL, stale.tone)
    }
}
