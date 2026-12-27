package com.hwb.aianswerer.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2-9：路由层对 legacy 厂商的行为约束（纯函数断言，不依赖 MockK/MMKV 运行时）。
 * 存储层与真实路由联调由 [ProviderStorageLegacyRuntimeTest] 在 MMKV 可用时覆盖。
 */
class ProviderStorageLegacyTest {

    private val cnId = "xiaomi-token-plan-cn"
    private val sgpId = "xiaomi-token-plan-sgp"
    private val amsId = "xiaomi-token-plan-ams"

    @Test
    fun `legacy ids are excluded from catalog yet present in legacy metadata`() {
        for (id in listOf(cnId, sgpId, amsId)) {
            assertTrue(ProviderCatalogPolicy.isExcluded(id))
            assertTrue(ProviderCatalogPolicy.isLegacyProvider(id))
        }
    }

    @Test
    fun `legacy host used by routing is exactly the original regional endpoint`() {
        assertEquals("https://token-plan-cn.xiaomimimo.com/v1", ProviderCatalogPolicy.legacyProvider(cnId)?.apiHost)
        assertEquals("https://token-plan-sgp.xiaomimimo.com/v1", ProviderCatalogPolicy.legacyProvider(sgpId)?.apiHost)
        assertEquals("https://token-plan-ams.xiaomimimo.com/v1", ProviderCatalogPolicy.legacyProvider(amsId)?.apiHost)
    }
}