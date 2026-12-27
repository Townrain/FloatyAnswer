package com.hwb.aianswerer.providers

import com.hwb.aianswerer.safelyInvoke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2-9：在真实 MMKV 可用时（Robolectric / 真机调试环境）验证 legacy MiMo Token Plan 配置在存储层与路由层的处理；
 * 纯 JVM 无 MMKV 时由 safelyInvoke 跳过，不引入 Android 依赖。
 */
class ProviderStorageLegacyRuntimeTest {

    private val cnId = "xiaomi-token-plan-cn"
    private val sgpId = "xiaomi-token-plan-sgp"
    private val amsId = "xiaomi-token-plan-ams"

    private val mimoEntry = ProviderEntry(
        id = "mimo", name = "MiMo (小米)", type = "openai",
        apiHost = "https://api.xiaomimimo.com/v1", anthropicApiHost = null,
        models = listOf(ModelEntry("mimo-v2.6-flash", "MiMo-V2.6-Flash", "MiMo")),
        websites = null
    )

    private val catalog = ProviderDataJson(
        version = 5, generatedAt = "2026-12-27T00:00:00Z",
        providerCount = 1, modelCount = 1, providers = listOf(mimoEntry)
    )

    @Test
    fun `getMergedProviders merges enabled legacy with custom host priority`() = safelyInvoke {
        ProviderStorage.clearAll()
        ProviderStorage.saveProviderData(catalog)
        ProviderStorage.saveUserApiKey(cnId, "sk-cn")
        ProviderStorage.saveUserConfig(
            cnId,
            ProviderStorage.UserProviderConfig(
                enabled = true,
                customApiHost = "https://proxy.example/v1",
                selectedModels = listOf("mimo-v2.6-pro"),
                modelConfigs = mapOf("mimo-v2.6-pro" to CustomModelConfig("mimo-v2.6-pro", temperature = 0.5))
            )
        )
        ProviderStorage.saveUserApiKey(sgpId, "sk-sgp")
        ProviderStorage.saveUserConfig(
            sgpId,
            ProviderStorage.UserProviderConfig(enabled = false, selectedModels = listOf("mimo-v2.6-flash"))
        )

        val merged = ProviderStorage.getMergedProviders()
        val cn = merged.firstOrNull { it.id == cnId }
        assertNotNull(cn)
        assertEquals("MiMo Token Plan (国内)", cn!!.name)
        assertEquals("https://proxy.example/v1", cn.apiHost)
        assertEquals("sk-cn", cn.apiKey)
        assertTrue(cn.enabled)
        assertEquals(listOf("mimo-v2.6-pro"), cn.selectedModels)
        assertEquals(0.5, cn.modelConfigs["mimo-v2.6-pro"]?.temperature)
        assertEquals(listOf("mimo-v2.6-flash", "mimo-v2.6-pro", "mimo-v2.6-pro-ultraspeed"), cn.models.map { it.id })

        val sgp = merged.firstOrNull { it.id == sgpId }
        assertNotNull(sgp)
        assertEquals("https://token-plan-sgp.xiaomimimo.com/v1", sgp!!.apiHost)
        assertFalse(sgp.enabled)
        assertFalse(merged.any { it.id == amsId })
        assertTrue(merged.any { it.id == "mimo" })
    }

    @Test
    fun `enabled legacy falls back to legacy metadata and routes by original host and key`() = safelyInvoke {
        ProviderStorage.clearAll()
        ProviderStorage.saveProviderData(catalog)
        ProviderStorage.saveUserApiKey(sgpId, "sk-sgp")
        ProviderStorage.saveUserConfig(
            sgpId,
            ProviderStorage.UserProviderConfig(
                enabled = true,
                selectedModels = listOf("mimo-v2.6-pro-ultraspeed"),
                modelConfigs = mapOf("mimo-v2.6-pro-ultraspeed" to CustomModelConfig("mimo-v2.6-pro-ultraspeed", temperature = 0.2))
            )
        )

        val enabled = ProviderStorage.getEnabledProvidersFromUserConfigs()
        val sgp = enabled.firstOrNull { it.id == sgpId }
        assertNotNull(sgp)
        assertEquals("MiMo Token Plan (新加坡)", sgp!!.name)
        assertEquals("https://token-plan-sgp.xiaomimimo.com/v1", sgp.apiHost)
        assertEquals("openai", sgp.type)
        assertEquals(listOf("mimo-v2.6-flash", "mimo-v2.6-pro", "mimo-v2.6-pro-ultraspeed"), sgp.models.map { it.id })
        assertTrue(ProviderStorage.getEnabledProviders().any { it.id == sgpId })
    }

    @Test
    fun `disabled legacy is hidden from enabled list but stays viewable in merged list`() = safelyInvoke {
        ProviderStorage.clearAll()
        ProviderStorage.saveProviderData(catalog)
        ProviderStorage.saveUserApiKey(cnId, "sk-cn")
        ProviderStorage.saveUserConfig(
            cnId,
            ProviderStorage.UserProviderConfig(enabled = false, selectedModels = listOf("mimo-v2.6-pro"))
        )
        assertTrue(ProviderStorage.getEnabledProvidersFromUserConfigs().none { it.id == cnId })
        assertTrue(ProviderStorage.getEnabledProviders().none { it.id == cnId })
        assertTrue(ProviderStorage.getMergedProviders().any { it.id == cnId })
    }
}