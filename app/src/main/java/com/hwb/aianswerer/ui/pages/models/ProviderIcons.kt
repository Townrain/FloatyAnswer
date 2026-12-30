package com.hwb.aianswerer.ui.pages.models

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.hwb.aianswerer.R

/**
 * 厂商列表图标：单色矢量，取自 anomalyco/opencode 的 provider icons
 * （packages/ui/src/assets/icons/provider，Ollama 取自 services/site/public/logos/providers）。
 * 图标统一用白色 tint 画在厂商色块里；没有对应图标的厂商仍回退为名称首字母。
 */
@DrawableRes
internal fun providerIconRes(providerId: String): Int? = when (providerId) {
    "deepseek" -> R.drawable.ic_provider_deepseek
    "dashscope" -> R.drawable.ic_provider_alibaba
    "zhipu" -> R.drawable.ic_provider_zhipuai
    "moonshot", "moonshotai" -> R.drawable.ic_provider_moonshotai
    "mimo" -> R.drawable.ic_provider_xiaomi
    "silicon" -> R.drawable.ic_provider_siliconflow
    "openai" -> R.drawable.ic_provider_openai
    "anthropic" -> R.drawable.ic_provider_anthropic
    "gemini" -> R.drawable.ic_provider_google
    "openrouter" -> R.drawable.ic_provider_openrouter
    "ollama" -> R.drawable.ic_provider_ollama
    "minimax", "minimax-global" -> R.drawable.ic_provider_minimax
    "hunyuan" -> R.drawable.ic_provider_tencent
    "zai" -> R.drawable.ic_provider_zai
    "zai-coding-cn" -> R.drawable.ic_provider_zai_coding_plan
    "kimi-coding" -> R.drawable.ic_provider_kimi_for_coding
    "qwen-token-plan-cn" -> R.drawable.ic_provider_alibaba_coding_plan_cn
    "qwen-token-plan" -> R.drawable.ic_provider_alibaba_coding_plan
    "qwen-token-plan-individual" -> R.drawable.ic_provider_alibaba
    "qwen-token-plan-individual-cn" -> R.drawable.ic_provider_alibaba_cn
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
 * 启用状态下图标使用的厂商品牌色；返回 [Color.Unspecified] 表示官方为黑色/单色标识，
 * 由界面按深浅主题自适应（浅色模式近黑、深色模式近白），避免黑底上看不见。
 */
internal fun providerBrandColor(providerId: String): Color = when (providerId) {
    "deepseek" -> Color(0xFF4D6BFE)
    "dashscope",
    "qwen-token-plan-cn", "qwen-token-plan",
    "qwen-token-plan-individual", "qwen-token-plan-individual-cn" -> Color(0xFF615CED)
    "zhipu", "zai", "zai-coding-cn" -> Color(0xFF3859FF)
    "moonshot", "moonshotai", "kimi-coding" -> Color.Unspecified
    "mimo" -> Color(0xFFFF6900)
    "silicon" -> Color(0xFF6C5CE7)
    "openai" -> Color.Unspecified
    "anthropic" -> Color(0xFFD97757)
    "gemini" -> Color(0xFF4285F4)
    "openrouter" -> Color(0xFF6467F2)
    "ollama" -> Color.Unspecified
    "minimax", "minimax-global" -> Color(0xFFF23A5B)
    "hunyuan" -> Color(0xFF0052D9)
    "groq" -> Color(0xFFF55036)
    "grok" -> Color.Unspecified
    "together" -> Color(0xFF0F6FFF)
    "fireworks" -> Color(0xFF7B2BF9)
    "huggingface" -> Color(0xFFF59E0B)
    "mistral" -> Color(0xFFFA520F)
    "nvidia" -> Color(0xFF76B900)
    "cerebras" -> Color(0xFFFF5C00)
    "aihubmix" -> Color(0xFF5A67F2)
    "azure-openai" -> Color(0xFF0078D4)
    "baseten" -> Color(0xFF10B981)
    "copilot" -> Color(0xFF8250DF)
    "github" -> Color.Unspecified
    "meta" -> Color(0xFF0866FF)
    "opencode-go", "opencode-zen" -> Color.Unspecified
    "perplexity" -> Color(0xFF20808D)
    "poe" -> Color(0xFF5D5CDE)
    "vercel-ai-gateway" -> Color.Unspecified
    "qiniu" -> Color(0xFF00A6FF)
    "stepfun" -> Color(0xFF1668FF)
    "modelscope" -> Color(0xFF624AFF)
    else -> Color.Unspecified
}

/** 单色/黑白品牌在对应主题下的自适应颜色。 */
internal fun monochromeBrandColor(isLight: Boolean): Color =
    if (isLight) Color(0xFF16181D) else Color(0xFFF2F3F7)

