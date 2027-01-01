package com.hwb.aianswerer

import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.ApiConfig
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpClient
import com.hwb.aianswerer.mcp.McpHandshakeResult
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpToolCallResult
import com.hwb.aianswerer.mcp.McpToolDefinition
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.ui.pages.ReadinessItemId
import com.hwb.aianswerer.ui.pages.ReadinessSeverity
import com.hwb.aianswerer.ui.pages.computeHomeReadiness
import com.hwb.aianswerer.ui.pages.captureChannelLabelRes
import com.hwb.aianswerer.ui.pages.formatReasoningLevelLabel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1V19UiAndMcpTest {

    @After
    fun tearDown() {
        McpRegistry.resetClient()
    }

    @Test
    fun `reasoning effort normalization supports 5 levels including max`() {
        assertEquals(AppConfig.REASONING_OFF, ApiConfig.normalizeReasoningEffortLevel(null))
        assertEquals(AppConfig.REASONING_OFF, ApiConfig.normalizeReasoningEffortLevel(""))
        assertEquals(AppConfig.REASONING_OFF, ApiConfig.normalizeReasoningEffortLevel("off"))
        assertEquals(AppConfig.REASONING_OFF, ApiConfig.normalizeReasoningEffortLevel("unknown"))
        assertEquals(AppConfig.REASONING_LOW, ApiConfig.normalizeReasoningEffortLevel("LOW"))
        assertEquals(AppConfig.REASONING_MEDIUM, ApiConfig.normalizeReasoningEffortLevel(" medium "))
        assertEquals(AppConfig.REASONING_HIGH, ApiConfig.normalizeReasoningEffortLevel("High"))
        assertEquals(AppConfig.REASONING_MAX, ApiConfig.normalizeReasoningEffortLevel("MAX"))
        assertEquals("Max", formatReasoningLevelLabel(AppConfig.REASONING_MAX))
        assertEquals("关闭", formatReasoningLevelLabel(AppConfig.REASONING_OFF))
    }

    @Test
    fun `default MCP client is implemented and custom client can be registered`() = runBlocking {
        assertTrue(McpRegistry.isClientReady())
        val server = McpServerConfig(
            id = "mcp_1",
            name = "Test MCP",
            transport = McpTransport.SSE,
            endpoint = "http://127.0.0.1:3001/sse"
        )
        // 非法 Endpoint 必须立即失败，不得伪造成功
        val invalidServer = server.copy(endpoint = "invalid-endpoint")
        assertTrue(McpRegistry.client.testAndListTools(invalidServer).isFailure)
        assertTrue(McpRegistry.client.callTool(invalidServer, "ping", "{}").isFailure)

        val stubClient = object : McpClient {
            override val isImplemented: Boolean = true
            override suspend fun testAndListTools(server: McpServerConfig): Result<McpHandshakeResult> =
                Result.success(McpHandshakeResult(listOf(McpToolDefinition("search_bank", "desc", estimatedTokens = 120)), 32L))

            override suspend fun callTool(server: McpServerConfig, toolName: String, argumentsJson: String): Result<McpToolCallResult> =
                Result.success(McpToolCallResult("ok:$toolName"))
        }

        McpRegistry.registerClient(stubClient)
        assertTrue(McpRegistry.isClientReady())
        val hs = McpRegistry.client.testAndListTools(server).getOrThrow()
        assertEquals(1, hs.tools.size)
        assertEquals("search_bank", hs.tools.first().name)
        assertEquals("ok:search_bank", McpRegistry.client.callTool(server, "search_bank", "{}").getOrThrow().content)

        assertEquals(McpTransport.SSE, McpTransport.fromWire("sse"))
        assertEquals(McpTransport.STREAMABLE_HTTP, McpTransport.fromWire("invalid"))
        assertEquals(McpToolPolicy.UNCERTAIN, McpToolPolicy.fromWire("uncertain"))
        assertEquals(McpToolPolicy.AUTO, McpToolPolicy.fromWire(null))
    }

    @Test
    fun `home readiness does not require shizuku or accessibility for default screenshot mode`() {
        val summary = computeHomeReadiness(
            shizukuMode = false,
            accessibilityCaptureMode = false,
            overlayGranted = true,
            shizukuStatus = ShizukuStatus.NOT_INSTALLED,
            accessibilityGranted = false,
            notificationsRequired = false,
            notificationsGranted = true
        )
        assertTrue(summary.allReady)
        assertEquals(1, summary.totalCount)
        assertEquals(ReadinessItemId.OVERLAY, summary.items.single().id)
    }

    @Test
    fun `home readiness checks shizuku when shizuku mode enabled and accessibility when screen read enabled`() {
        val szPending = computeHomeReadiness(
            shizukuMode = true,
            accessibilityCaptureMode = false,
            overlayGranted = true,
            shizukuStatus = ShizukuStatus.PERMISSION_REQUIRED,
            accessibilityGranted = false,
            notificationsRequired = true,
            notificationsGranted = true
        )
        assertFalse(szPending.allReady)
        assertEquals(3, szPending.totalCount)
        assertEquals(2, szPending.readyCount)
        val szItem = szPending.items.first { it.id == ReadinessItemId.SHIZUKU }
        assertEquals(ReadinessSeverity.WARN, szItem.severity)
        assertEquals("一键授权", szItem.actionLabel)

        val a11yPending = computeHomeReadiness(
            shizukuMode = false,
            accessibilityCaptureMode = true,
            overlayGranted = true,
            shizukuStatus = ShizukuStatus.NOT_INSTALLED,
            accessibilityGranted = false,
            notificationsRequired = false,
            notificationsGranted = true
        )
        assertFalse(a11yPending.allReady)
        assertEquals(2, a11yPending.totalCount)
        assertTrue(a11yPending.items.any { it.id == ReadinessItemId.ACCESSIBILITY && it.severity == ReadinessSeverity.WARN })

        val rootReadiness = computeHomeReadiness(
            shizukuMode = false,
            rootMode = true,
            accessibilityCaptureMode = true,
            overlayGranted = true,
            shizukuStatus = ShizukuStatus.NOT_INSTALLED,
            accessibilityGranted = false,
            notificationsRequired = false,
            notificationsGranted = true
        )
        assertTrue(rootReadiness.allReady)
        assertEquals(1, rootReadiness.totalCount)
        assertTrue(rootReadiness.note.orEmpty().contains("Root"))

        val rootUnsupported = computeHomeReadiness(
            shizukuMode = false,
            rootMode = true,
            accessibilityCaptureMode = false,
            overlayGranted = true,
            shizukuStatus = ShizukuStatus.NOT_INSTALLED,
            accessibilityGranted = false,
            notificationsRequired = false,
            notificationsGranted = true,
            rootSupportedOnDevice = false
        )
        assertFalse(rootUnsupported.allReady)
        assertTrue(rootUnsupported.items.any {
            it.id == ReadinessItemId.ROOT_COMPATIBILITY && it.severity == ReadinessSeverity.ERR
        })

        // Shizuku 与 Root 若异常同时为 true，readiness items/note/label 优先级保持一致（Shizuku 优先）
        val bothTrue = computeHomeReadiness(
            shizukuMode = true,
            rootMode = true,
            accessibilityCaptureMode = false,
            overlayGranted = true,
            shizukuStatus = ShizukuStatus.READY,
            accessibilityGranted = false,
            notificationsRequired = false,
            notificationsGranted = true
        )
        assertTrue(bothTrue.items.any { it.id == ReadinessItemId.SHIZUKU })
        assertTrue(bothTrue.note.orEmpty().contains("Shizuku"))
        assertEquals(
            R.string.home_capture_shizuku_read_vlm,
            captureChannelLabelRes(
                shizukuMode = true,
                accessibilityCaptureMode = false,
                visionEnabled = true,
                shizukuForceVision = false,
                rootMode = true
            )
        )
    }

    @Test
    fun `capture channel label reflects shizuku direct and default modes`() {
        assertEquals(R.string.home_capture_shizuku_direct_vlm, captureChannelLabelRes(shizukuMode = true, accessibilityCaptureMode = false, visionEnabled = true, shizukuForceVision = true))
        assertEquals(R.string.home_capture_shizuku_read_ocr, captureChannelLabelRes(shizukuMode = true, accessibilityCaptureMode = false, visionEnabled = false, shizukuForceVision = false))
        assertEquals(R.string.home_capture_accessibility, captureChannelLabelRes(shizukuMode = false, accessibilityCaptureMode = true, visionEnabled = false, shizukuForceVision = false))
        assertEquals(R.string.home_capture_screenshot_vlm, captureChannelLabelRes(shizukuMode = false, accessibilityCaptureMode = false, visionEnabled = true, shizukuForceVision = false))
        assertEquals(R.string.home_capture_root_vlm, captureChannelLabelRes(shizukuMode = false, accessibilityCaptureMode = false, visionEnabled = true, shizukuForceVision = false, rootMode = true))
        assertEquals(R.string.home_capture_root_ocr, captureChannelLabelRes(shizukuMode = false, accessibilityCaptureMode = false, visionEnabled = false, shizukuForceVision = false, rootMode = true))
    }
}
