package com.hwb.aianswerer.ui.pages.models

import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.ModelEntry
import com.hwb.aianswerer.providers.ProviderDataJson
import com.hwb.aianswerer.providers.ProviderEntry
import com.hwb.aianswerer.providers.ProviderStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2-9：ModelsPage 构建厂商列表时，只保留已配置的 legacy MiMo Token Plan 条目，
 * 未配置的继续隐藏；保留旧 ID / 旧 host / 旧模型，并允许编辑、停用。
 */
class ModelsPageLegacyProvidersTest {

    private val mimoEntry = ProviderEntry(
        id = "mimo", name = "MiMo (小米)", type = "openai",
        apiHost = "https://api.xiaomimimo.com/v1", anthropicApiHost = null,
        models = listOf(
            ModelEntry("mimo-v2.6-flash", "MiMo-V2.6-Flash", "MiMo"),
            ModelEntry("mimo-v2.6-pro", "MiMo-V2.6-Pro", "MiMo"),
            ModelEntry("mimo-v2.6-pro-ultraspeed", "MiMo-V2.6-Pro-UltraSpeed", "MiMo")
        ),
        websites = null
    )

    private val catalog = ProviderDataJson(
        version = 5, generatedAt = "2026-12-27T00:00:00Z",
        providerCount = 1, modelCount = 3, providers = listOf(mimoEntry)
    )

    @Test
    fun `unconfigured legacy providers stay hidden`() {
        val states = buildInitialProviders(catalogData = catalog, rawUserConfigs = emptyMap())
        val ids = states.map { it.def.id }
        assertTrue(ids.contains("custom"))
        assertTrue(ids.contains("mimo"))
        assertFalse(ids.contains("xiaomi-token-plan-cn"))
        assertFalse(ids.contains("xiaomi-token-plan-sgp"))
        assertFalse(ids.contains("xiaomi-token-plan-ams"))
    }

    @Test
    fun `configured legacy provider keeps old id name default host models and fields`() {
        val configs = mapOf(
            "xiaomi-token-plan-sgp" to ProviderStorage.UserProviderConfig(
                enabled = true,
                selectedModels = listOf("mimo-v2.6-pro"),
                modelConfigs = mapOf("mimo-v2.6-pro" to CustomModelConfig("mimo-v2.6-pro", temperature = 0.4))
            )
        )
        val states = buildInitialProviders(
            catalogData = catalog,
            rawUserConfigs = configs,
            readApiKey = { id: String -> if (id == "xiaomi-token-plan-sgp") "sk-sgp" else "" }
        )
        val legacy = states.firstOrNull { it.def.id == "xiaomi-token-plan-sgp" }
        assertNotNull("已配置 legacy 厂商应保留在 UI 中", legacy)
        assertEquals("MiMo Token Plan (新加坡)", legacy!!.def.name)
        assertEquals("https://token-plan-sgp.xiaomimimo.com/v1", legacy.def.apiHost)
        assertEquals("", legacy.customHost)
        assertEquals("sk-sgp", legacy.apiKey)
        assertTrue(legacy.enabled)
        assertEquals(listOf("mimo-v2.6-pro"), legacy.selectedModels)
        assertEquals(0.4, legacy.modelConfigs["mimo-v2.6-pro"]?.temperature)
        assertTrue(legacy.def.availableModels.containsAll(listOf("mimo-v2.6-flash", "mimo-v2.6-pro", "mimo-v2.6-pro-ultraspeed")))
        // 不把 key 迁移到 mimo 域名：mimo 卡片仍是独立条目
        val mimo = states.first { it.def.id == "mimo" }
        assertEquals("", mimo.apiKey)
        assertFalse(mimo.enabled)
    }

    @Test
    fun `legacy with only key or custom host or selected model is retained`() {
        val configs = mapOf(
            "xiaomi-token-plan-cn" to ProviderStorage.UserProviderConfig(enabled = false, customApiHost = "https://proxy.example/v1"),
            "xiaomi-token-plan-ams" to ProviderStorage.UserProviderConfig(enabled = false, selectedModels = listOf("mimo-v2.6-flash"))
        )
        val states = buildInitialProviders(
            catalogData = catalog,
            rawUserConfigs = configs,
            readApiKey = { id: String -> if (id == "xiaomi-token-plan-ams") "sk-ams" else "" }
        )
        val cn = states.first { it.def.id == "xiaomi-token-plan-cn" }
        assertEquals("MiMo Token Plan (国内)", cn.def.name)
        assertEquals("https://proxy.example/v1", cn.customHost)
        assertEquals("https://proxy.example/v1", cn.def.apiHost)
        assertFalse(cn.enabled)

        val ams = states.first { it.def.id == "xiaomi-token-plan-ams" }
        assertEquals("MiMo Token Plan (欧美)", ams.def.name)
        assertEquals("https://token-plan-ams.xiaomimimo.com/v1", ams.def.apiHost)
        assertEquals("sk-ams", ams.apiKey)
        assertEquals(listOf("mimo-v2.6-flash"), ams.selectedModels)
        assertFalse(ams.enabled)
    }

    @Test
    fun `legacy with only stored api key is retained even without user config record`() {
        val states = buildInitialProviders(
            catalogData = catalog,
            rawUserConfigs = emptyMap(),
            readApiKey = { id: String -> if (id == "xiaomi-token-plan-cn") "sk-only-key" else "" }
        )
        val cn = states.firstOrNull { it.def.id == "xiaomi-token-plan-cn" }
        assertNotNull(cn)
        assertEquals("sk-only-key", cn!!.apiKey)
        assertEquals("https://token-plan-cn.xiaomimimo.com/v1", cn.def.apiHost)
        assertFalse(cn.enabled)
        // 其余未配置的 legacy 仍隐藏
        assertFalse(states.any { it.def.id == "xiaomi-token-plan-sgp" })
        assertFalse(states.any { it.def.id == "xiaomi-token-plan-ams" })
    }

    @Test
    fun `disabled legacy provider with selected models stays visible and can be re-enabled`() {
        val configs = mapOf(
            "xiaomi-token-plan-cn" to ProviderStorage.UserProviderConfig(
                enabled = false,
                customApiHost = "https://token-plan-cn.xiaomimimo.com/v1",
                selectedModels = listOf("mimo-v2.6-pro-ultraspeed")
            )
        )
        val states = buildInitialProviders(
            catalogData = catalog,
            rawUserConfigs = configs,
            readApiKey = { id: String -> if (id == "xiaomi-token-plan-cn") "sk-cn" else "" }
        )
        val cn = states.first { it.def.id == "xiaomi-token-plan-cn" }
        assertFalse(cn.enabled)
        assertTrue(cn.def.availableModels.contains("mimo-v2.6-pro-ultraspeed"))
        // UI 保存逻辑会用同一 def.id（旧 ID）持久化，不迁移到 mimo
        assertEquals("xiaomi-token-plan-cn", cn.def.id)
    }
}