package com.hwb.aianswerer.providers

import org.junit.Assert.*
import org.junit.Test

/**
 * ProviderCatalogPolicy legacy 元数据与纯函数判定测试。
 *
 * 三个 MiMo Token Plan 地区入口已从目录移除；旧用户仍可能保留 enabled/key/customHost/selectedModels。
 */
class ProviderCatalogPolicyTest {

    private val expected: Map<String, Pair<String, String>> = mapOf(
        "xiaomi-token-plan-cn" to ("MiMo Token Plan (国内)" to "https://token-plan-cn.xiaomimimo.com/v1"),
        "xiaomi-token-plan-sgp" to ("MiMo Token Plan (新加坡)" to "https://token-plan-sgp.xiaomimimo.com/v1"),
        "xiaomi-token-plan-ams" to ("MiMo Token Plan (欧美)" to "https://token-plan-ams.xiaomimimo.com/v1")
    )

    private val expectedModels = listOf(
        "mimo-v2.6-flash",
        "mimo-v2.6-pro",
        "mimo-v2.6-pro-ultraspeed"
    )

    @Test
    fun `legacy providers expose name host type and all three models`() {
        assertEquals(expected.keys, ProviderCatalogPolicy.LEGACY_PROVIDERS.keys)
        assertEquals(expected.keys.toList(), ProviderCatalogPolicy.LEGACY_PROVIDER_IDS)
        for ((id, pair) in expected) {
            val entry = ProviderCatalogPolicy.legacyProvider(id)
            assertNotNull("缺少 legacy 元数据: $id", entry)
            assertEquals(pair.first, entry!!.name)
            assertEquals(pair.second, entry.apiHost)
            assertEquals("openai", entry.type)
            assertEquals(expectedModels, entry.models.map { it.id })
            assertTrue(ProviderCatalogPolicy.isLegacyProvider(id))
            assertTrue(ProviderCatalogPolicy.isExcluded(id))
        }
    }

    @Test
    fun `non legacy ids are neither legacy nor excluded`() {
        for (id in listOf("mimo", "deepseek", "custom", "")) {
            assertFalse(ProviderCatalogPolicy.isLegacyProvider(id))
            assertNull(ProviderCatalogPolicy.legacyProvider(id))
            assertFalse(ProviderCatalogPolicy.isLegacyProviderConfigured(id, true, true, "https://x/v1", listOf("m")))
        }
        assertFalse(ProviderCatalogPolicy.isExcluded("mimo"))
    }

    @Test
    fun `legacy is configured when any user signal exists`() {
        val id = "xiaomi-token-plan-cn"
        assertTrue(ProviderCatalogPolicy.isLegacyProviderConfigured(id, enabled = true, hasApiKey = false, customApiHost = null, selectedModels = emptyList()))
        assertTrue(ProviderCatalogPolicy.isLegacyProviderConfigured(id, enabled = false, hasApiKey = true, customApiHost = null, selectedModels = emptyList()))
        assertTrue(ProviderCatalogPolicy.isLegacyProviderConfigured(id, enabled = false, hasApiKey = false, customApiHost = "https://proxy.example/v1", selectedModels = emptyList()))
        assertTrue(ProviderCatalogPolicy.isLegacyProviderConfigured(id, enabled = false, hasApiKey = false, customApiHost = null, selectedModels = listOf("mimo-v2.6-pro")))
    }

    @Test
    fun `legacy with empty shell config stays hidden`() {
        val id = "xiaomi-token-plan-sgp"
        assertFalse(ProviderCatalogPolicy.isLegacyProviderConfigured(id, enabled = false, hasApiKey = false, customApiHost = null, selectedModels = emptyList()))
        // 仅空白字符/空白模型名不应误判为已配置
        assertFalse(ProviderCatalogPolicy.isLegacyProviderConfigured(id, enabled = false, hasApiKey = false, customApiHost = "  ", selectedModels = listOf("", " ")))
    }

    @Test
    fun `apply still removes legacy ids from synced catalog`() {
        val legacyEntry = ProviderEntry(
            id = "xiaomi-token-plan-cn", name = "MiMo Token Plan (国内)", type = "openai",
            apiHost = "https://token-plan-cn.xiaomimimo.com/v1", anthropicApiHost = null,
            models = listOf(ModelEntry("mimo-v2.6-flash", "flash", "MiMo")), websites = null
        )
        val kept = ProviderEntry(
            id = "mimo", name = "MiMo (小米)", type = "openai",
            apiHost = "https://api.xiaomimimo.com/v1", anthropicApiHost = null,
            models = listOf(ModelEntry("mimo-v2.6-flash", "flash", "MiMo")), websites = null
        )
        val data = ProviderDataJson(
            version = 7, generatedAt = "2026-12-27T00:00:00Z",
            providerCount = 2, modelCount = 2, providers = listOf(legacyEntry, kept)
        )
        val filtered = ProviderCatalogPolicy.apply(data)
        assertEquals(listOf("mimo"), filtered.providers.map { it.id })
        assertEquals(1, filtered.providerCount)
        assertEquals(1, filtered.modelCount)
    }
}