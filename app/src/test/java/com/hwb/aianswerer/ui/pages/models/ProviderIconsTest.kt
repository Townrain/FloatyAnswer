package com.hwb.aianswerer.ui.pages.models

import androidx.compose.ui.graphics.Color
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.theme.ThemePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class ProviderIconsTest {

    private val lightTheme = ThemePresets.LiquidGlassLight
    private val darkTheme = ThemePresets.LiquidGlassDark

    @Test
    fun `去重后的阿里、智谱、Moonshot 别名映射到统一矢量资源`() {
        listOf(
            "dashscope",
            "qwen-token-plan-cn",
            "qwen-token-plan",
            "qwen-token-plan-individual",
            "qwen-token-plan-individual-cn"
        ).forEach { id ->
            assertEquals("Alibaba alias $id", R.drawable.ic_provider_alibaba, providerIconRes(id))
        }

        listOf("zhipu", "zai", "zai-coding-cn").forEach { id ->
            assertEquals("Zhipu alias $id", R.drawable.ic_provider_zai, providerIconRes(id))
        }

        listOf("moonshot", "moonshotai", "kimi-coding").forEach { id ->
            assertEquals("Moonshot alias $id", R.drawable.ic_provider_moonshotai, providerIconRes(id))
        }
    }

    @Test
    fun `补齐的腾讯 TI、legacy MiMo 与 Ollama 映射正确`() {
        assertEquals(R.drawable.ic_provider_tencent, providerIconRes("hunyuan"))
        assertEquals(R.drawable.ic_provider_tencent, providerIconRes("tencent-cloud-ti"))
        assertEquals(
            providerBrandColor("hunyuan", lightTheme),
            providerBrandColor("tencent-cloud-ti", lightTheme)
        )
        assertEquals(
            providerBrandColor("hunyuan", darkTheme),
            providerBrandColor("tencent-cloud-ti", darkTheme)
        )

        listOf(
            "mimo",
            "xiaomi-token-plan-cn",
            "xiaomi-token-plan-sgp",
            "xiaomi-token-plan-ams"
        ).forEach { id ->
            assertEquals("MiMo alias $id", R.drawable.ic_provider_xiaomi, providerIconRes(id))
            assertEquals(
                providerBrandColor("mimo", darkTheme),
                providerBrandColor(id, darkTheme)
            )
            assertEquals(
                providerBrandColor("mimo", lightTheme),
                providerBrandColor(id, lightTheme)
            )
        }

        assertEquals(R.drawable.ic_provider_ollama, providerIconRes("ollama"))
        assertNull(providerIconRes("custom_user_provider"))
        assertEquals(Color.Unspecified, providerBrandColor("custom_user_provider", lightTheme))
    }

    @Test
    fun `所有厂商启用态图标着色在全部内置主题浅色与深色卡面上均满足 WCAG 3比1 对比度`() {
        val allMappedProviders = listOf(
            "deepseek", "dashscope", "zhipu", "moonshot", "mimo", "silicon",
            "openai", "anthropic", "gemini", "openrouter", "ollama", "minimax",
            "hunyuan", "tencent-cloud-ti", "zai", "zai-coding-cn", "kimi-coding",
            "qwen-token-plan-cn", "qwen-token-plan", "qwen-token-plan-individual",
            "qwen-token-plan-individual-cn", "xiaomi-token-plan-cn",
            "xiaomi-token-plan-sgp", "xiaomi-token-plan-ams",
            "groq", "grok", "together", "fireworks", "huggingface", "mistral",
            "nvidia", "cerebras", "aihubmix", "azure-openai", "baseten",
            "copilot", "github", "meta", "opencode-go", "opencode-zen",
            "perplexity", "poe", "vercel-ai-gateway", "qiniu", "stepfun", "modelscope"
        )

        ThemePresets.BUILT_IN.values.forEach { spec ->
            listOf("light" to spec.light, "dark" to spec.dark).forEach { (mode, theme) ->
                val cardFace = theme.ch.dotB
                allMappedProviders.forEach { id ->
                    val tint = providerIconTint(id, enabled = true, t = theme)
                    val cr = contrastRatio(tint, cardFace)
                    assertTrue(
                        "Provider '$id' on ${spec.id}/$mode contrast ${"%.2f".format(cr)} < 3.0",
                        cr >= 3.0
                    )
                }
            }
        }
    }

    @Test
    fun `深浅对比度自适应品牌色随 lightMix 平滑插值`() {
        val midTheme = darkTheme.copy(lightMix = 0.5f)
        listOf(
            "deepseek", "dashscope", "zhipu", "silicon", "openrouter",
            "together", "aihubmix", "azure-openai", "copilot", "meta",
            "perplexity", "poe", "stepfun", "modelscope",
            "hunyuan", "tencent-cloud-ti", "fireworks",
            "huggingface", "nvidia", "baseten", "qiniu",
            "mimo", "cerebras", "anthropic", "openai"
        ).forEach { id ->
            val lightColor = providerIconTint(id, enabled = true, t = lightTheme)
            val darkColor = providerIconTint(id, enabled = true, t = darkTheme)
            val midColor = providerIconTint(id, enabled = true, t = midTheme)

            assertNotEquals("Provider '$id' should adapt between light and dark", lightColor, darkColor)
            assertNotEquals("Provider '$id' midColor should interpolate away from light", lightColor, midColor)
            assertNotEquals("Provider '$id' midColor should interpolate away from dark", darkColor, midColor)
        }
    }

    @Test
    fun `半透明子路径图标在未启用态具有更高可见度下限`() {
        val togetherInactive = providerIconTint("together", enabled = false, t = darkTheme)
        val poeInactive = providerIconTint("poe", enabled = false, t = darkTheme)
        val standardInactive = providerIconTint("openai", enabled = false, t = darkTheme)

        assertTrue(togetherInactive.alpha > standardInactive.alpha)
        assertTrue(poeInactive.alpha > standardInactive.alpha)
        assertTrue(togetherInactive.alpha >= 0.8f)
        assertTrue(poeInactive.alpha >= 0.8f)
    }

    private fun contrastRatio(c1: Color, c2: Color): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun relativeLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
