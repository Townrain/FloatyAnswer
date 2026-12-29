package com.hwb.aianswerer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import com.hwb.aianswerer.api.JsonAnswerExtractor
import com.hwb.aianswerer.config.ConfigStorage
import com.hwb.aianswerer.providers.CustomModelConfig
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.ModelEntry
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.providers.ProviderDataJson
import com.hwb.aianswerer.providers.ProviderEntry
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ProviderSyncManager
import com.hwb.aianswerer.utils.JsonUtil
import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/**
 * 综合回归测试：覆盖本次代码审查修复的 P0/P1 缺陷、单一数据源防降级与 Android 14/15 截图令牌单次语义。
 */
class OptimizationRegressionTest {

    @After
    fun tearDown() {
        unmockkAll()
        ProviderStorage.invalidateCaches()
    }

    // ── 1. ProviderSyncManager 防降级与主备源切换 ─────────────────────────────

    @Test
    fun `ProviderSyncManager syncCatalog 绝不用旧版主源覆盖本地新版并自动尝试兜底源`() = runBlocking {
        val localV4 = ProviderDataJson(
            version = 4,
            generatedAt = "2026-12-26T00:00:00Z",
            providerCount = 1,
            modelCount = 1,
            source = "deepseek-harness",
            providers = listOf(
                ProviderEntry(
                    id = "deepseek", name = "DeepSeek", type = "openai",
                    apiHost = "https://api.deepseek.com/v1", anthropicApiHost = null,
                    models = listOf(ModelEntry("deepseek-flash", "DeepSeek Flash", "DeepSeek", listOf("text", "image"), true)),
                    websites = null
                )
            )
        )
        val staleV2 = localV4.copy(version = 2, generatedAt = "2026-08-01T00:00:00Z")
        val newerV5 = localV4.copy(
            version = 5,
            generatedAt = "2026-12-27T00:00:00Z",
            modelCount = 2,
            providers = listOf(
                localV4.providers[0].copy(
                    models = localV4.providers[0].models + ModelEntry("deepseek-v5", "DeepSeek V5", "DeepSeek", listOf("text"), true)
                )
            )
        )

        mockkObject(ProviderStorage)
        every { ProviderStorage.getProviderData() } returns localV4
        every { ProviderStorage.saveProviderData(any()) } returns Unit
        every { ProviderStorage.saveSyncMeta(any(), any()) } returns Unit

        val server = MockWebServer()
        server.start()
        try {
            // 场景 A：主源返回旧版 v2，兜底源也返回旧版 v2 -> 不覆盖本地 v4，返回 alreadyUpToDate
            server.enqueue(MockResponse().setResponseCode(200).setBody(JsonUtil.gson.toJson(staleV2)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(JsonUtil.gson.toJson(staleV2)))
            val resStale = ProviderSyncManager.syncCatalog(
                primaryUrl = server.url("/primary.json").toString(),
                fallbackUrl = server.url("/fallback.json").toString()
            )
            assertTrue(resStale.success)
            assertTrue(resStale.alreadyUpToDate)
            verify(exactly = 0) { ProviderStorage.saveProviderData(any()) }

            // 场景 B：主源返回旧版 v2，兜底源返回新版 v5 -> 跳过旧主源，采纳兜底源 v5
            server.enqueue(MockResponse().setResponseCode(200).setBody(JsonUtil.gson.toJson(staleV2)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(JsonUtil.gson.toJson(newerV5)))
            val resFallback = ProviderSyncManager.syncCatalog(
                primaryUrl = server.url("/primary.json").toString(),
                fallbackUrl = server.url("/fallback.json").toString()
            )
            assertTrue(resFallback.success)
            assertFalse(resFallback.alreadyUpToDate)
            assertEquals(1, resFallback.newModelCount)
            verify(exactly = 1) { ProviderStorage.saveProviderData(match { it.version == 5 }) }
        } finally {
            server.shutdown()
        }
    }

    // ── 2. ProviderStorage findModelConfig 按厂商隔离且不泄漏禁用厂商覆盖 ─────────

    @Test
    fun `ProviderStorage findModelConfig 忽略已禁用厂商并按 active providerId 精准隔离`() {
        val mmkvMock = mockk<MMKV>(relaxed = true)
        val field = ProviderStorage::class.java.getDeclaredField("mmkv").apply { isAccessible = true }
        val prevMmkv = field.get(ProviderStorage)
        try {
            field.set(ProviderStorage, mmkvMock)
            ProviderStorage.invalidateCaches()

            val configs = mapOf(
                "disabled_p" to ProviderStorage.UserProviderConfig(
                    enabled = false,
                    selectedModels = listOf("gpt-4o"),
                    modelConfigs = mapOf("gpt-4o" to CustomModelConfig("gpt-4o", temperature = 1.9))
                ),
                "enabled_a" to ProviderStorage.UserProviderConfig(
                    enabled = true,
                    selectedModels = listOf("gpt-4o"),
                    modelConfigs = mapOf("gpt-4o" to CustomModelConfig("gpt-4o", temperature = 0.2))
                ),
                "enabled_b" to ProviderStorage.UserProviderConfig(
                    enabled = true,
                    selectedModels = listOf("gpt-4o"),
                    modelConfigs = mapOf("gpt-4o" to CustomModelConfig("gpt-4o", temperature = 0.8))
                )
            )
            every { mmkvMock.decodeString("provider_user_configs") } returns JsonUtil.gson.toJson(configs)

            // 禁用厂商的覆盖绝不生效
            assertNull(ProviderStorage.findModelConfig("gpt-4o", providerId = "disabled_p"))
            // 按 providerId 精准匹配各自覆盖
            assertEquals(0.2, ProviderStorage.findModelConfig("gpt-4o", providerId = "enabled_a")?.temperature)
            assertEquals(0.8, ProviderStorage.findModelConfig("gpt-4o", providerId = "enabled_b")?.temperature)
            // 不传 providerId 时也只命中已启用厂商，不命中 disabled_p
            assertNotEquals(1.9, ProviderStorage.findModelConfig("gpt-4o")?.temperature)

            // 缓存生效：连续读取不再重复 decodeString
            verify(exactly = 1) { mmkvMock.decodeString("provider_user_configs") }
        } finally {
            ProviderStorage.invalidateCaches()
            field.set(ProviderStorage, prevMmkv)
        }
    }

    // ── 3. ProviderConfigResolver 不完整厂商可回退到有效自定义厂商 ───────────────

    @Test
    fun `ProviderConfigResolver 首个同名厂商缺少密钥时可回退到同模型自定义厂商`() {
        val mmkvMock = mockk<MMKV>(relaxed = true)
        mockkObject(ConfigStorage)
        mockkObject(ProviderStorage)
        every { ConfigStorage.requireMmkv() } returns mmkvMock
        every { mmkvMock.decodeString(ConfigStorage.KEY_MODEL_NAME, any()) } returns "my-model"

        val incomplete = LocalProviderConfig(
            id = "openai", name = "OpenAI", type = "openai",
            apiHost = "https://api.openai.com/v1", anthropicApiHost = null,
            models = emptyList(), websites = null,
            apiKey = "", enabled = true, selectedModels = listOf("my-model")
        )
        val validCustom = LocalProviderConfig(
            id = "custom_12345", name = "自建网关", type = "openai",
            apiHost = "https://gw.internal/v1", anthropicApiHost = null,
            models = emptyList(), websites = null,
            apiKey = "sk-internal", enabled = true, isSystem = false,
            selectedModels = listOf("my-model")
        )

        every { ProviderStorage.getMergedProviders() } returns emptyList()
        every { ProviderStorage.getEnabledProvidersFromUserConfigs() } returns listOf(incomplete, validCustom)

        val resolved = AppConfig.resolveLlmRoute()
        assertEquals(validCustom.id, resolved?.providerId)
        assertEquals("my-model", resolved?.modelId)
    }

    // ── 4. JsonAnswerExtractor 缺失 answer 字段时不抛 NPE ────────────────────

    @Test
    fun `JsonAnswerExtractor 遇到缺失 answer 字段的 JSON 对象时不崩溃`() {
        val extractor = JsonAnswerExtractor()
        val parsed = extractor.parseJsonAnswers("""[{"question":"1+1=?","questionType":"选择题"}]""")
        assertEquals(1, parsed.size)
        assertEquals("1+1=?", parsed[0].question)
        assertEquals("", parsed[0].answer)
    }

    // ── 5. ScreenCaptureManager Android 14+ 单次 Token 不可复用守卫 ────────────

    @Test
    fun `ScreenCaptureManager 在 Android 14+ 不会复用已消费的 MediaProjection Token 且 isReady 无副作用`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val pm = mockk<MediaProjectionManager>(relaxed = true)
        val projection = mockk<MediaProjection>(relaxed = true)
        val tokenIntent = mockk<Intent>(relaxed = true)
        val callbackSlot = slot<MediaProjection.Callback>()

        every { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) } returns pm
        every { pm.getMediaProjection(Activity.RESULT_OK, tokenIntent) } returns projection
        every { projection.registerCallback(capture(callbackSlot), any()) } returns Unit

        val scm = ScreenCaptureManager(context, sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE })
        assertFalse(scm.isReady)
        verify(exactly = 0) { pm.getMediaProjection(any(), any()) }

        scm.initMediaProjection(Activity.RESULT_OK, tokenIntent)
        assertTrue(scm.isReady)
        verify(exactly = 1) { pm.getMediaProjection(Activity.RESULT_OK, tokenIntent) }

        // 模拟系统撤销投影触发 onStop()
        callbackSlot.captured.onStop()
        assertFalse(scm.isReady)

        // Android 14+ 上检查 isReady 或再次截屏绝不能再次调用 getMediaProjection() 复用旧 Token
        assertFalse(scm.isReady)
        try {
            scm.captureScreen()
            fail("预期应抛出提示重新授权的异常")
        } catch (e: Exception) {
            assertTrue(e.message?.contains("重新授权") == true)
        }
        verify(exactly = 1) { pm.getMediaProjection(any(), any()) }
    }
}
