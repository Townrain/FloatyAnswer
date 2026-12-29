package com.hwb.aianswerer

import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.ui.theme.ThemePresets
import com.hwb.aianswerer.utils.ImageCropUtil
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 维护回归测试：锁定本次审查修复的安全与核心逻辑不变式。
 */
class MaintenanceSecurityRegressionTest {

    private fun mainSource(path: String): String {
        val candidates = listOf(
            "src/main/java/com/hwb/aianswerer/$path",
            "app/src/main/java/com/hwb/aianswerer/$path"
        )
        val file = candidates.map(::File).firstOrNull { it.exists() }
            ?: error("找不到源码: $path")
        return file.readText()
    }

    @Test
    fun `ProviderSyncManager must never disable TLS verification and legacy ModelWhitelistUpdater is removed`() {
        val src = mainSource("providers/ProviderSyncManager.kt")
        assertFalse("禁止存在自定义 X509TrustManager", src.contains("X509TrustManager"))
        assertFalse("禁止修改全局默认 SSLSocketFactory", src.contains("setDefaultSSLSocketFactory"))
        val legacyCandidates = listOf(
            "src/main/java/com/hwb/aianswerer/utils/ModelWhitelistUpdater.kt",
            "app/src/main/java/com/hwb/aianswerer/utils/ModelWhitelistUpdater.kt"
        )
        assertTrue("旧版 ModelWhitelistUpdater 应已彻底移除", legacyCandidates.none { File(it).exists() })
    }

    @Test
    fun `ProviderStorage has single-source architecture without UI layer dependency`() {
        val src = mainSource("providers/ProviderStorage.kt")
        assertFalse("ProviderStorage 不得反向依赖 UI 层 MODEL_PROVIDERS", src.contains("MODEL_PROVIDERS"))
        assertFalse("ProviderStorage 不得维护重复的 PROVIDER_DISPLAY_NAMES", src.contains("PROVIDER_DISPLAY_NAMES"))
    }

    @Test
    fun `DynamicApiClient guards HTTP logging behind BuildConfig DEBUG and redacts x-api-key`() {
        val src = mainSource("providers/DynamicApiClient.kt")
        assertTrue("HttpLoggingInterceptor 必须受 BuildConfig.DEBUG 守卫", src.contains("if (BuildConfig.DEBUG)"))
        assertTrue("必须脱敏 x-api-key 请求头", src.contains("redactHeader(\"x-api-key\")"))
        assertFalse("禁止残留生产 Log.e 调试日志", src.contains("testConnection ENTERED"))
    }

    @Test
    fun `single static Liquid Glass theme migrates all legacy preset IDs cleanly`() {
        assertEquals(setOf(ThemePresets.LIQUID_GLASS), ThemePresets.BUILT_IN.keys)
        assertEquals("liquid_glass", AppConfig.DEFAULT_THEME_PRESET)
        assertTrue(ThemePresets.LiquidGlassLight.isLight)
        assertTrue(ThemePresets.LiquidGlassLight.isLiquidGlass)
        assertFalse(ThemePresets.LiquidGlassDark.isLight)
        assertTrue(ThemePresets.LiquidGlassDark.isLiquidGlass)

        // 所有已移除旧主题 ID（含历史 8 套与临时 ksu_miuix）均平滑迁移至唯一液态玻璃主题
        val legacyIds = listOf(
            "ksu_miuix", "deep_cream", "aurora_flux", "soft_coral", "ocean_depths",
            "forest_calm", "rose_gold", "claude_warm", "midnight_slate", "", null
        )
        for (legacy in legacyIds) {
            assertEquals("旧主题 $legacy 应平滑迁移到液态玻璃", ThemePresets.LIQUID_GLASS, ThemePresets.normalizePresetId(legacy))
        }
        assertEquals(ThemePresets.LIQUID_GLASS, ThemePresets.normalizePresetId(ThemePresets.LIQUID_GLASS))
    }

    @Test
    fun `ImageCropUtil isValidTempCropPath blocks traversal and non-temp paths`() {
        val cacheDir = java.nio.file.Files.createTempDirectory("crop_guard_test_").toFile()
        try {
            val validFile = File(cacheDir, "temp_crop_123456.jpg")
            assertTrue(ImageCropUtil.isValidTempCropPath(validFile.absolutePath, cacheDir))

            // 路径穿越到上级目录
            val traversal = File(cacheDir, "../temp_crop_123456.jpg").absolutePath
            assertFalse(ImageCropUtil.isValidTempCropPath(traversal, cacheDir))

            // 缓存目录下但非 temp_crop_ 前缀
            val wrongPrefix = File(cacheDir, "other.jpg").absolutePath
            assertFalse(ImageCropUtil.isValidTempCropPath(wrongPrefix, cacheDir))

            // 子目录内的文件也不允许
            val nested = File(File(cacheDir, "logs"), "temp_crop_123456.jpg").absolutePath
            assertFalse(ImageCropUtil.isValidTempCropPath(nested, cacheDir))

            assertFalse(ImageCropUtil.isValidTempCropPath("", cacheDir))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `DynamicApiClient modelListPath supports v3, v4, and Gemini openai endpoints`() {
        val method = DynamicApiClient::class.java.getDeclaredMethod(
            "modelListPath", String::class.java, String::class.java
        ).apply { isAccessible = true }

        assertEquals("/models", method.invoke(DynamicApiClient, "openai", "https://open.bigmodel.cn/api/paas/v4"))
        assertEquals("/models", method.invoke(DynamicApiClient, "openai", "https://ark.cn-beijing.volces.com/api/v3"))
        assertEquals("/models", method.invoke(DynamicApiClient, "gemini", "https://generativelanguage.googleapis.com/v1beta/openai"))
        assertEquals("/v1/models", method.invoke(DynamicApiClient, "openai", "https://api.groq.com/openai"))

        val buildUrl = DynamicApiClient::class.java.getDeclaredMethod(
            "buildModelListUrl", String::class.java, String::class.java
        ).apply { isAccessible = true }
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/models",
            buildUrl.invoke(DynamicApiClient, "https://open.bigmodel.cn/api/paas/v4/chat/completions", "openai")
        )
        assertEquals(
            "https://ark.cn-beijing.volces.com/api/v3/models",
            buildUrl.invoke(DynamicApiClient, "https://ark.cn-beijing.volces.com/api/v3/chat/completions", "openai")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/models",
            buildUrl.invoke(DynamicApiClient, "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini")
        )
    }

    @Test
    fun `production sources never use anonymous TypeToken subclasses fragile under R8 full mode`() {
        val roots = listOf(File("src/main/java"), File("app/src/main/java"))
        val srcRoot = roots.firstOrNull { it.exists() } ?: error("找不到 src/main/java")
        val offenders = srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains(Regex("""object\s*:\s*(?:com\.google\.gson\.reflect\.)?TypeToken\s*<""")) }
            .map { it.name }
            .toList()
        assertTrue(
            "禁止在生产代码中使用匿名 TypeToken<...> 子类（R8 full mode 下会丢泛型签名导致启动闪退），请改用 TypeToken.getParameterized(...)，违规文件: $offenders",
            offenders.isEmpty()
        )
    }
}
