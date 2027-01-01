package com.hwb.aianswerer.ui.pages.models

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.mix

/**
 * 厂商列表图标：单色矢量，主体取自 anomalyco/opencode（`packages/ui/src/assets/icons/provider`），
 * Ollama 羊驼图标取自 Simple Icons（`icons/ollama.svg`，CC0）。
 * 列表行不垫色块底，按启用状态动态着色：启用时使用经深浅卡面对比度校正的厂商品牌色（或深浅自适应单色），
 * 未启用时按柔和灰淡态渲染；没有品牌图标的厂商回退为带柔和圆角底的名称首字母。
 */
@DrawableRes
internal fun providerIconRes(providerId: String): Int? = when (providerId) {
    "deepseek" -> R.drawable.ic_provider_deepseek
    "dashscope",
    "qwen-token-plan-cn", "qwen-token-plan",
    "qwen-token-plan-individual", "qwen-token-plan-individual-cn" -> R.drawable.ic_provider_alibaba
    "zhipu", "zai", "zai-coding-cn" -> R.drawable.ic_provider_zai
    "moonshot", "moonshotai", "kimi-coding" -> R.drawable.ic_provider_moonshotai
    "mimo",
    "xiaomi-token-plan-cn", "xiaomi-token-plan-sgp", "xiaomi-token-plan-ams" -> R.drawable.ic_provider_xiaomi
    "silicon" -> R.drawable.ic_provider_siliconflow
    "openai" -> R.drawable.ic_provider_openai
    "anthropic" -> R.drawable.ic_provider_anthropic
    "gemini" -> R.drawable.ic_provider_google
    "openrouter" -> R.drawable.ic_provider_openrouter
    "ollama" -> R.drawable.ic_provider_ollama
    "minimax", "minimax-global" -> R.drawable.ic_provider_minimax
    "hunyuan", "tencent-cloud-ti" -> R.drawable.ic_provider_tencent
    "groq" -> R.drawable.ic_provider_groq
    "grok" -> R.drawable.ic_provider_xai
    "together" -> R.drawable.ic_provider_togetherai
    "fireworks" -> R.drawable.ic_provider_fireworks_ai
    "huggingface" -> R.drawable.ic_provider_huggingface
    "mistral" -> R.drawable.ic_provider_mistral
    "nvidia" -> R.drawable.ic_provider_nvidia
    "cerebras" -> R.drawable.ic_provider_cerebras
    "aihubmix" -> R.drawable.ic_provider_aihubmix
    "azure-openai" -> R.drawable.ic_provider_azure
    "baseten" -> R.drawable.ic_provider_baseten
    "copilot" -> R.drawable.ic_provider_github_copilot
    "github" -> R.drawable.ic_provider_github_models
    "meta" -> R.drawable.ic_provider_meta
    "opencode-go" -> R.drawable.ic_provider_opencode_go
    "opencode-zen" -> R.drawable.ic_provider_opencode
    "perplexity" -> R.drawable.ic_provider_perplexity
    "poe" -> R.drawable.ic_provider_poe
    "vercel-ai-gateway" -> R.drawable.ic_provider_vercel
    "qiniu" -> R.drawable.ic_provider_qiniu_ai
    "stepfun" -> R.drawable.ic_provider_stepfun
    "modelscope" -> R.drawable.ic_provider_modelscope
    else -> null
}

/**
 * 启用状态下图标使用的厂商品牌色（随 [Th.lightMix] 在浅色/深色卡面之间平滑插值，
 * 确保在全部内置主题（液态玻璃 / Anthropic / Linear）的浅色与深色卡面上均满足 WCAG >= 3:1 非文本对比度）。
 * 返回 [Color.Unspecified] 表示官方为黑色/单色标识，由 [monochromeBrandColor] 按主题自适应。
 */
internal fun providerBrandColor(providerId: String, t: Th): Color = when (providerId) {
    "deepseek" -> t.mix(Color(0xFF4D6BFE), Color(0xFF6B84FF))
    "dashscope",
    "qwen-token-plan-cn", "qwen-token-plan",
    "qwen-token-plan-individual", "qwen-token-plan-individual-cn" ->
        t.mix(Color(0xFF615CED), Color(0xFF807CFF))
    "zhipu", "zai", "zai-coding-cn" -> t.mix(Color(0xFF3859FF), Color(0xFF6A84FF))
    "moonshot", "moonshotai", "kimi-coding" -> Color.Unspecified
    "mimo",
    "xiaomi-token-plan-cn", "xiaomi-token-plan-sgp", "xiaomi-token-plan-ams" ->
        t.mix(Color(0xFFD65200), Color(0xFFFF6900))
    "silicon" -> t.mix(Color(0xFF6C5CE7), Color(0xFF8B7DF5))
    "openai" -> Color.Unspecified
    "anthropic" -> t.mix(Color(0xFFC25E3C), Color(0xFFD97757))
    "gemini" -> Color(0xFF4285F4)
    "openrouter" -> t.mix(Color(0xFF6467F2), Color(0xFF8184FF))
    "ollama" -> Color.Unspecified
    "minimax", "minimax-global" -> Color(0xFFF23A5B)
    "hunyuan", "tencent-cloud-ti" -> t.mix(Color(0xFF0052D9), Color(0xFF3B82F6))
    "groq" -> Color(0xFFF55036)
    "grok" -> Color.Unspecified
    "together" -> t.mix(Color(0xFF0F6FFF), Color(0xFF3D8BFF))
    "fireworks" -> t.mix(Color(0xFF7B2BF9), Color(0xFF9E63FF))
    "huggingface" -> t.mix(Color(0xFFB86E00), Color(0xFFF59E0B))
    "mistral" -> Color(0xFFFA520F)
    "nvidia" -> t.mix(Color(0xFF528600), Color(0xFF76B900))
    "cerebras" -> t.mix(Color(0xFFD64B00), Color(0xFFFF5C00))
    "aihubmix" -> t.mix(Color(0xFF5A67F2), Color(0xFF7580FF))
    "azure-openai" -> t.mix(Color(0xFF0078D4), Color(0xFF2997F5))
    "baseten" -> t.mix(Color(0xFF05875E), Color(0xFF10B981))
    "copilot" -> t.mix(Color(0xFF8250DF), Color(0xFF9E75F5))
    "github" -> Color.Unspecified
    "meta" -> t.mix(Color(0xFF0866FF), Color(0xFF448CFF))
    "opencode-go", "opencode-zen" -> Color.Unspecified
    "perplexity" -> t.mix(Color(0xFF20808D), Color(0xFF2DA0B0))
    "poe" -> t.mix(Color(0xFF5D5CDE), Color(0xFF807FFA))
    "vercel-ai-gateway" -> Color.Unspecified
    "qiniu" -> t.mix(Color(0xFF0077C8), Color(0xFF00A6FF))
    "stepfun" -> t.mix(Color(0xFF1668FF), Color(0xFF4A8BFF))
    "modelscope" -> t.mix(Color(0xFF624AFF), Color(0xFF8875FF))
    else -> Color.Unspecified
}

/** 单色/黑白品牌在对应主题下的平滑自适应颜色。 */
internal fun monochromeBrandColor(t: Th): Color =
    t.mix(Color(0xFF16181D), Color(0xFFF2F3F7))

/**
 * 厂商图标最终着色：启用时使用厂商品牌色或单色自适应色；
 * 未启用时灰淡，但对内置半透明子路径的图标（Together / Poe）提高未启用不透明度下限以保持清晰可辨。
 */
internal fun providerIconTint(providerId: String, enabled: Boolean, t: Th): Color {
    if (enabled) {
        val brand = providerBrandColor(providerId, t)
        return if (brand == Color.Unspecified) monochromeBrandColor(t) else brand
    }
    val inactiveAlpha = when (providerId) {
        "together", "poe" -> 0.82f
        else -> 0.58f
    }
    return t.osv.copy(alpha = inactiveAlpha)
}

