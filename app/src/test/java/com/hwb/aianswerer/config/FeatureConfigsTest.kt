package com.hwb.aianswerer.config

import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 每个用例从空存储开始，读取时沿用各配置类提供的默认值。 */
class FeatureConfigsTest {
    @Before
    fun setUp() {
        val values = mutableMapOf<String, Any>()
        val storage = mockk<MMKV>()
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns storage
        every { storage.decodeString(any(), any()) } answers { values[firstArg()] as String? ?: secondArg() }
        every { storage.decodeInt(any(), any()) } answers { values[firstArg()] as Int? ?: secondArg() }
        every { storage.decodeFloat(any(), any()) } answers { values[firstArg()] as Float? ?: secondArg() }
        every { storage.decodeBool(any(), any()) } answers { values[firstArg()] as Boolean? ?: secondArg() }
        every { storage.encode(any(), any<String>()) } answers { values[firstArg()] = secondArg<String>(); true }
        every { storage.encode(any(), any<Int>()) } answers { values[firstArg()] = secondArg<Int>(); true }
        every { storage.encode(any(), any<Float>()) } answers { values[firstArg()] = secondArg<Float>(); true }
        every { storage.encode(any(), any<Boolean>()) } answers { values[firstArg()] = secondArg<Boolean>(); true }
    }

    @After
    fun tearDown() = unmockkObject(ConfigStorage)


    // ─────────────────────────────────────────────
    // VisionConfig
    // ─────────────────────────────────────────────

    @Test
    fun `VisionConfig默认ProviderId为openai_compat`() {
        assertEquals("openai_compat", VisionConfig.getVisionProviderId())
    }

    @Test
    fun `VisionConfig默认Temperature为0_0`() {
        assertEquals(0.0, VisionConfig.getVisionTemperature(), 0.01)
    }

    @Test
    fun `VisionConfig默认MaxTokens为4096`() {
        assertEquals(4096, VisionConfig.getVisionMaxTokens())
    }

    @Test
    fun `VisionConfig默认JsonMode为true`() {
        assertTrue(VisionConfig.getVisionJsonMode())
    }

    @Test
    fun `VisionConfig保存ProviderId后读取应一致`() {
        VisionConfig.saveVisionProviderId("azure_openai")
        assertEquals("azure_openai", VisionConfig.getVisionProviderId())
        // 恢复默认
        VisionConfig.saveVisionProviderId("openai_compat")
    }

    @Test
    fun `VisionConfig保存Temperature后读取应一致`() {
        VisionConfig.saveVisionTemperature(0.7)
        assertEquals(0.7, VisionConfig.getVisionTemperature(), 0.01)
        VisionConfig.saveVisionTemperature(1.5)
        assertEquals(1.5, VisionConfig.getVisionTemperature(), 0.01)
        VisionConfig.saveVisionTemperature(0.0)
        assertEquals(0.0, VisionConfig.getVisionTemperature(), 0.01)
    }

    @Test
    fun `VisionConfig保存MaxTokens后读取应一致`() {
        VisionConfig.saveVisionMaxTokens(2048)
        assertEquals(2048, VisionConfig.getVisionMaxTokens())
        VisionConfig.saveVisionMaxTokens(8192)
        assertEquals(8192, VisionConfig.getVisionMaxTokens())
        VisionConfig.saveVisionMaxTokens(4096)
        assertEquals(4096, VisionConfig.getVisionMaxTokens())
    }

    @Test
    fun `VisionConfig保存JsonMode后读取应一致`() {
        VisionConfig.saveVisionJsonMode(false)
        assertFalse(VisionConfig.getVisionJsonMode())
        VisionConfig.saveVisionJsonMode(true)
        assertTrue(VisionConfig.getVisionJsonMode())
    }

    // ─────────────────────────────────────────────
    // SearchConfig
    // ─────────────────────────────────────────────

    @Test
    fun `SearchConfig默认Web搜索Provider为空字符串`() {
        assertEquals("", SearchConfig.getWebSearchProvider())
    }

    @Test
    fun `SearchConfig保存Web搜索Provider后读取应一致`() {
        SearchConfig.saveWebSearchProvider("tavily")
        assertEquals("tavily", SearchConfig.getWebSearchProvider())
        SearchConfig.saveWebSearchProvider("")
        assertEquals("", SearchConfig.getWebSearchProvider())
    }

    // ─────────────────────────────────────────────
    // UIConfig

    @Test
    fun `UIConfig默认语言为中文`() {
        assertEquals("zh", UIConfig.getLanguage())
    }

    @Test
    fun `UIConfig默认暗色模式为跟随系统`() {
        assertEquals(0, UIConfig.getDarkMode())
    }

    @Test
    fun `UIConfig默认快捷按钮布局为横向排列`() {
        assertEquals("horizontal", UIConfig.getQuickButtonLayout())
    }

    @Test
    fun `UIConfig默认悬浮按钮大小为40`() {
        assertEquals(40, UIConfig.getFloatButtonSize())
    }

    @Test
    fun `UIConfig默认悬浮按钮透明度为0_9`() {
        assertEquals(0.9f, UIConfig.getFloatButtonAlpha(), 0.01f)
    }

    @Test
    fun `UIConfig默认卡片透明度为0_85`() {
        assertEquals(0.85f, UIConfig.getFloatCardAlpha(), 0.01f)
    }

    @Test
    fun `UIConfig首次启动默认为true`() {
        assertTrue(UIConfig.isFirstLaunch())
    }

    @Test
    fun `UIConfig默认输出语言为中文`() {
        assertEquals("中文", UIConfig.getOutputLanguage())
    }

    @Test
    fun `UIConfig悬浮按钮大小超出范围应限制在32至80`() {
        UIConfig.saveFloatButtonSize(10)   // 过小
        assertEquals(32, UIConfig.getFloatButtonSize())
        UIConfig.saveFloatButtonSize(100)  // 过大
        assertEquals(80, UIConfig.getFloatButtonSize())
        UIConfig.saveFloatButtonSize(50)   // 合法值
        assertEquals(50, UIConfig.getFloatButtonSize())
    }

    @Test
    fun `UIConfig悬浮按钮透明度超出范围应限制在0_1至1_0`() {
        UIConfig.saveFloatButtonAlpha(0.0f) // 过小
        assertEquals(0.1f, UIConfig.getFloatButtonAlpha(), 0.01f)
        UIConfig.saveFloatButtonAlpha(2.0f) // 过大
        assertEquals(1.0f, UIConfig.getFloatButtonAlpha(), 0.01f)
        UIConfig.saveFloatButtonAlpha(0.5f) // 合法值
        assertEquals(0.5f, UIConfig.getFloatButtonAlpha(), 0.01f)
    }

    @Test
    fun `UIConfig卡片透明度超出范围应限制在0_1至1_0`() {
        UIConfig.saveFloatCardAlpha(0.0f)
        assertEquals(0.1f, UIConfig.getFloatCardAlpha(), 0.01f)
        UIConfig.saveFloatCardAlpha(1.5f)
        assertEquals(1.0f, UIConfig.getFloatCardAlpha(), 0.01f)
    }

    @Test
    fun `UIConfig语言保存和读取应一致`() {
        UIConfig.saveLanguage("en")
        assertEquals("en", UIConfig.getLanguage())
        UIConfig.saveLanguage("zh")
        assertEquals("zh", UIConfig.getLanguage())
    }

    @Test
    fun `UIConfig暗色模式保存和读取应一致`() {
        UIConfig.saveDarkMode(2)
        assertEquals(2, UIConfig.getDarkMode())
        UIConfig.saveDarkMode(1)
        assertEquals(1, UIConfig.getDarkMode())
        UIConfig.saveDarkMode(0)
        assertEquals(0, UIConfig.getDarkMode())
    }

    @Test
    fun `UIConfig快捷按钮布局保存和读取应一致`() {
        UIConfig.saveQuickButtonLayout("arc")
        assertEquals("arc", UIConfig.getQuickButtonLayout())
        UIConfig.saveQuickButtonLayout("horizontal")
        assertEquals("horizontal", UIConfig.getQuickButtonLayout())
    }

    @Test
    fun `UIConfig首次启动标记完成后应返回false`() {
        UIConfig.setFirstLaunchComplete()
        assertFalse(UIConfig.isFirstLaunch())
    }

    @Test
    fun `UIConfig预测性返回动画默认为true`() {
        assertTrue(UIConfig.isPredictiveBackAnimationEnabled())
    }

    @Test
    fun `UIConfig预测性返回动画保存和读取应一致`() {
        UIConfig.savePredictiveBackAnimation(false)
        assertFalse(UIConfig.isPredictiveBackAnimationEnabled())
        UIConfig.savePredictiveBackAnimation(true)
        assertTrue(UIConfig.isPredictiveBackAnimationEnabled())
    }

    // ─────────────────────────────────────────────
    // CaptureConfig
    // ─────────────────────────────────────────────

    @Test
    fun `CaptureConfig默认题型为单选题`() {
        assertEquals(setOf("单选题"), CaptureConfig.getQuestionTypes())
    }

    @Test
    fun `CaptureConfig默认答题卡片显示题目为true`() {
        assertTrue(CaptureConfig.getShowAnswerCardQuestion())
    }

    @Test
    fun `CaptureConfig默认答题卡片显示选项为true`() {
        assertTrue(CaptureConfig.getShowAnswerCardOptions())
    }

    @Test
    fun `CaptureConfig默认识别模式为全屏`() {
        assertEquals("full", CaptureConfig.getCropMode())
    }

    @Test
    fun `CaptureConfig默认采集模式为截图`() {
        assertEquals("screenshot", CaptureConfig.getCaptureMode())
    }

    @Test
    fun `CaptureConfig默认非无障碍模式`() {
        assertFalse(CaptureConfig.isAccessibilityCaptureMode())
    }

    @Test
    fun `隐身模式默认为true`() {
        assertTrue(UIConfig.isStealthModeEnabled())
    }

    @Test
    fun `CaptureConfig题型保存和读取应一致`() {
        val types = setOf("单选题", "多选题", "判断题")
        CaptureConfig.saveQuestionTypes(types)
        assertEquals(types, CaptureConfig.getQuestionTypes())
    }

    @Test
    fun `CaptureConfig空题型保存后应返回默认单选题`() {
        CaptureConfig.saveQuestionTypes(emptySet())
        // 内部保存空串 → isBlank → 返回 setOf("单选题")
        assertEquals(setOf("单选题"), CaptureConfig.getQuestionTypes())
    }

    @Test
    fun `CaptureConfig答题卡片显示设置保存后应一致`() {
        CaptureConfig.saveShowAnswerCardQuestion(false)
        assertFalse(CaptureConfig.getShowAnswerCardQuestion())
        CaptureConfig.saveShowAnswerCardQuestion(true)
        assertTrue(CaptureConfig.getShowAnswerCardQuestion())

        CaptureConfig.saveShowAnswerCardOptions(false)
        assertFalse(CaptureConfig.getShowAnswerCardOptions())
        CaptureConfig.saveShowAnswerCardOptions(true)
        assertTrue(CaptureConfig.getShowAnswerCardOptions())
    }

    @Test
    fun `CaptureConfig截图识别模式保存后应一致`() {
        CaptureConfig.saveCropMode("once")
        assertEquals("once", CaptureConfig.getCropMode())
        CaptureConfig.saveCropMode("full")
        assertEquals("full", CaptureConfig.getCropMode())
    }

    @Test
    fun `CaptureConfig采集模式保存后无障碍判断应正确`() {
        CaptureConfig.saveCaptureMode("accessibility")
        assertTrue(CaptureConfig.isAccessibilityCaptureMode())
        CaptureConfig.saveCaptureMode("screenshot")
        assertFalse(CaptureConfig.isAccessibilityCaptureMode())
    }

    @Test
    fun `隐身模式保存后应一致`() {
        UIConfig.saveStealthMode(false)
        assertFalse(UIConfig.isStealthModeEnabled())
        UIConfig.saveStealthMode(true)
        assertTrue(UIConfig.isStealthModeEnabled())
    }

    @Test
    fun `crop or channel changes invalidate old requests even when switched back`() {
        val before = AppConfig.captureSettingsVersion
        AppConfig.saveStealthMode(false)
        assertEquals(before, AppConfig.captureSettingsVersion)
        AppConfig.saveCropMode(AppConfig.CROP_MODE_EACH)
        AppConfig.saveCropMode(AppConfig.CROP_MODE_FULL)
        val afterCrop = AppConfig.captureSettingsVersion
        assertTrue(afterCrop > before)
        AppConfig.saveCaptureChannel(CaptureChannel.ROOT)
        AppConfig.saveCaptureChannel(CaptureChannel.STANDARD)
        assertTrue(AppConfig.captureSettingsVersion > afterCrop)
    }
}
