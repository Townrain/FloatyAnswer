package com.hwb.aianswerer.providers

import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.utils.JsonUtil
import com.hwb.aianswerer.utils.ModelWhitelistUpdater
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 覆盖 deepseek-harness 上游目录同步与仿 deepseek-harness 模型自定义能力的单元测试
 */
class ModelCustomizationTest {

    @After
    fun tearDown() {
        try { unmockkObject(ProviderStorage) } catch (_: Exception) {}
        try { unmockkObject(AppConfig) } catch (_: Exception) {}
        ModelCapabilityChecker.invalidateCache()
    }

    private fun locateRepoFile(relativePath: String): File {
        val candidates = listOf(relativePath, "app/$relativePath")
        return candidates.map(::File).firstOrNull { it.exists() }
            ?: error("找不到文件: $relativePath")
    }

    // ── ModelCapacityFormat ───────────────────────────────────────────────────

    @Test
    fun `ModelCapacityFormat format 正确输出 M 与 K 简写`() {
        assertEquals("1M", ModelCapacityFormat.format(1_048_576))
        assertEquals("1M", ModelCapacityFormat.format(1_000_000))
        assertEquals("2M", ModelCapacityFormat.format(2_000_000))
        assertEquals("128K", ModelCapacityFormat.format(128_000))
        assertEquals("64K", ModelCapacityFormat.format(64_000))
        assertEquals("8192", ModelCapacityFormat.format(8192))
        assertEquals("", ModelCapacityFormat.format(null))
        assertEquals("", ModelCapacityFormat.format(0))
        assertEquals("", ModelCapacityFormat.format(-100))
    }

    @Test
    fun `ModelCapacityFormat parse 正确解析 K、M 与纯数字输入`() {
        assertEquals(1_000_000, ModelCapacityFormat.parse("1M"))
        assertEquals(1_500_000, ModelCapacityFormat.parse("1.5m"))
        assertEquals(128_000, ModelCapacityFormat.parse("128K"))
        assertEquals(65536, ModelCapacityFormat.parse("65,536"))
        assertEquals(131072, ModelCapacityFormat.parse("131_072"))
        assertNull(ModelCapacityFormat.parse(""))
        assertNull(ModelCapacityFormat.parse("   "))
        assertNull(ModelCapacityFormat.parse("invalid"))
        assertNull(ModelCapacityFormat.parse("0"))
        assertNull(ModelCapacityFormat.parse("-32K"))
    }

    // ── CustomModelConfig ─────────────────────────────────────────────────────

    @Test
    fun `CustomModelConfig hasCustomOverrides 准确识别是否存在自定义项`() {
        val empty = CustomModelConfig(id = "gpt-4o")
        assertFalse(empty.hasCustomOverrides())

        assertTrue(empty.copy(displayName = "主力视觉").hasCustomOverrides())
        assertTrue(empty.copy(inputModalities = listOf("text", "image")).hasCustomOverrides())
        assertTrue(empty.copy(supportsTools = false).hasCustomOverrides())
        assertTrue(empty.copy(contextWindow = 256_000).hasCustomOverrides())
        assertTrue(empty.copy(maxTokens = 16_384).hasCustomOverrides())
        assertTrue(empty.copy(reasoningEffort = "high").hasCustomOverrides())
        assertTrue(empty.copy(temperature = 0.2).hasCustomOverrides())
    }

    // ── ModelCapabilityChecker 自定义与上游元数据优先级 ─────────────────────────

    @Test
    fun `ModelCapabilityChecker 优先尊重单模型自定义配置，其次上游目录元数据`() {
        mockkObject(ProviderStorage)
        mockkObject(AppConfig)
        every { AppConfig.getDynamicVisionModels() } returns emptyList()
        every { AppConfig.getDynamicVisionExcluded() } returns emptyList()
        every { ProviderStorage.findModelConfig(any()) } returns null
        every { ProviderStorage.findCatalogModel(any()) } returns null

        // 1. 自定义模态覆盖：私有模型开启 image -> 识别为视觉模型
        every { ProviderStorage.findModelConfig("my-private-vlm-2026") } returns CustomModelConfig(
            id = "my-private-vlm-2026",
            inputModalities = listOf("text", "image"),
            supportsTools = true,
            reasoningEffort = "high"
        )
        assertTrue(ModelCapabilityChecker.isVisionModel("my-private-vlm-2026"))
        assertTrue(ModelCapabilityChecker.isFunctionCallingModel("my-private-vlm-2026"))
        assertTrue(ModelCapabilityChecker.isReasoningModel("my-private-vlm-2026"))

        // 2. 自定义显式关闭视觉/工具/推理：即使原本命中正则也被覆盖
        every { ProviderStorage.findModelConfig("gpt-4o") } returns CustomModelConfig(
            id = "gpt-4o",
            inputModalities = listOf("text"),
            supportsTools = false,
            reasoningEffort = "off"
        )
        assertFalse(ModelCapabilityChecker.isVisionModel("gpt-4o"))
        assertFalse(ModelCapabilityChecker.isFunctionCallingModel("gpt-4o"))
        assertFalse(ModelCapabilityChecker.isReasoningModel("gpt-4o"))

        // 3. 上游目录元数据生效（无用户覆盖时）
        every { ProviderStorage.findCatalogModel("catalog-vlm-x") } returns ModelEntry(
            id = "catalog-vlm-x",
            name = "Catalog VLM X",
            group = "Catalog",
            inputModalities = listOf("text", "image"),
            reasoning = true
        )
        assertTrue(ModelCapabilityChecker.isVisionModel("catalog-vlm-x"))
        assertTrue(ModelCapabilityChecker.isReasoningModel("catalog-vlm-x"))
    }

    // ── ModelWhitelistUpdater 新上游统计与源码不变式 ────────────────────────────

    @Test
    fun `ModelWhitelistUpdater buildCheckResult 准确统计厂商、视觉与新增模型数`() {
        val prev = ProviderDataJson(
            version = 3,
            generatedAt = "2026-12-25T00:00:00Z",
            providerCount = 1,
            modelCount = 1,
            source = "deepseek-harness",
            providers = listOf(
                ProviderEntry(
                    id = "deepseek",
                    name = "DeepSeek",
                    type = "openai",
                    apiHost = "https://api.deepseek.com/v1",
                    anthropicApiHost = null,
                    models = listOf(
                        ModelEntry("deepseek-chat", "DeepSeek Chat", "DeepSeek", listOf("text"), false)
                    ),
                    websites = null
                )
            )
        )
        val remote = ProviderDataJson(
            version = 4,
            generatedAt = "2026-12-26T00:00:00Z",
            providerCount = 2,
            modelCount = 3,
            source = "deepseek-harness",
            providers = listOf(
                ProviderEntry(
                    id = "deepseek",
                    name = "DeepSeek",
                    type = "openai",
                    apiHost = "https://api.deepseek.com/v1",
                    anthropicApiHost = null,
                    models = listOf(
                        ModelEntry("deepseek-chat", "DeepSeek Chat", "DeepSeek", listOf("text"), false),
                        ModelEntry("deepseek-flash", "DeepSeek V4.1 Flash", "DeepSeek", listOf("text", "image"), true)
                    ),
                    websites = null
                ),
                ProviderEntry(
                    id = "mimo",
                    name = "MiMo",
                    type = "openai",
                    apiHost = "https://api.xiaomimimo.com/v1",
                    anthropicApiHost = null,
                    models = listOf(
                        ModelEntry("mimo-v2.6-pro", "MiMo V2.6 Pro", "MiMo", listOf("text", "image"), true)
                    ),
                    websites = null
                )
            )
        )

        val result = ModelWhitelistUpdater.buildCheckResult(prev, remote)
        assertTrue(result.success)
        assertEquals(2, result.providerCount)
        assertEquals(1, result.newProviderCount)
        assertEquals(3, result.totalCount)
        assertEquals(2, result.newModelCount)
        assertEquals(2, result.visionCount)
        assertEquals(1, result.languageCount)
        assertTrue(result.message.contains("deepseek-harness"))
    }

    @Test
    fun `ModelWhitelistUpdater 已移除旧版 CherryHQ 上游地址`() {
        val src = locateRepoFile("src/main/java/com/hwb/aianswerer/utils/ModelWhitelistUpdater.kt").readText()
        assertFalse("不应继续依赖 CherryHQ/cherry-studio 上游", src.contains("CherryHQ/cherry-studio"))
        assertTrue("应复用 ProviderSyncManager 上游地址", src.contains("ProviderSyncManager.DEFAULT_SYNC_URL"))
    }

    // ── 内置 assets/provider_data.json 完整性检查 ──────────────────────────────

    @Test
    fun `内置 provider_data json 符合 deepseek-harness 结构且包含关键模型元数据`() {
        val json = locateRepoFile("src/main/assets/provider_data.json").readText()
        val data = JsonUtil.gson.fromJson(json, ProviderDataJson::class.java)

        assertNotNull(data)
        assertEquals("deepseek-harness", data.source)
        assertEquals("deepseek-ai/deepseek-harness", data.upstreamRepo)
        assertFalse(data.upstreamCommit.isNullOrBlank())
        assertFalse(data.piAiVersion.isNullOrBlank())
        assertEquals(data.providers.size, data.providerCount)
        assertEquals(data.providers.sumOf { it.models.size }, data.modelCount)
        assertTrue("应包含至少 30 家厂商，实际: ${data.providerCount}", data.providerCount >= 30)
        assertTrue("应包含至少 500 个模型，实际: ${data.modelCount}", data.modelCount >= 500)

        val deepseek = data.providers.find { it.id == "deepseek" }
        assertNotNull("应包含 deepseek 厂商", deepseek)
        val deepseekFlash = deepseek!!.models.find { it.id == "deepseek-flash" }
        assertNotNull("deepseek 应包含官方 deepseek-flash", deepseekFlash)
        assertTrue(deepseekFlash!!.inputModalities?.contains("image") == true)
        assertEquals(1_048_576, deepseekFlash.contextWindow)

        val mimo = data.providers.find { it.id == "mimo" }
        assertNotNull("应包含 mimo 厂商", mimo)
        assertEquals("https://api.xiaomimimo.com/v1", mimo!!.apiHost)
    }
}
