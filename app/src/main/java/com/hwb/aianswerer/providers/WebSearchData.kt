package com.hwb.aianswerer.providers

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 联网搜索服务商配置
 * 数据来源：Cherry Studio webSearchProviders.ts
 */
data class WebSearchProviderEntry(
    val id: String,
    val name: String,
    val apiHost: String = "",
    val url: String = "",
    val requiresApiKey: Boolean = true,
    val requiresHost: Boolean = false,
    val supportsBasicAuth: Boolean = false,
    val websites: WebSearchWebsites? = null,
    /** API Key 在自建免鉴权实例下可选（如 Firecrawl：官方云服务仍需 API Key，改填自建 Host 后可留空） */
    val apiKeyOptional: Boolean = false
) {
    init {
        require(!(requiresApiKey && apiKeyOptional)) {
            "requiresApiKey and apiKeyOptional cannot both be true for provider '$id'"
        }
    }

    /** 当前填写的 Host 是否为区别于内置官方地址的有效自建 HTTP(S) Host。 */
    fun isSelfHostedHost(customApiHost: String?): Boolean =
        isCustomNonDefaultHost(apiHost, customApiHost)

    /** 在当前 Host 下是否必须提供 API Key（官方云端需 Key，自建免鉴权实例可留空）。 */
    fun requiresApiKeyForHost(customApiHost: String?): Boolean =
        requiresApiKey || (apiKeyOptional && !isSelfHostedHost(customApiHost))

    /** 自建实例且留空 API Key 的免鉴权模式。 */
    fun isSelfHostedKeyless(apiKey: String, customApiHost: String?): Boolean =
        apiKeyOptional && apiKey.isBlank() && isSelfHostedHost(customApiHost)

    /** 判断凭据/Host 是否满足最小就绪条件。 */
    fun hasValidCredentials(apiKey: String, customApiHost: String?): Boolean = when {
        requiresApiKeyForHost(customApiHost) -> apiKey.isNotBlank()
        requiresHost -> !customApiHost.isNullOrBlank()
        else -> true
    }
}

data class WebSearchWebsites(
    val official: String? = null,
    val apiKey: String? = null
)

/**
 * 用户的联网搜索服务商配置
 */
data class LocalWebSearchConfig(
    val id: String,
    val name: String,
    val apiHost: String,
    val url: String,
    val requiresApiKey: Boolean,
    val requiresHost: Boolean,
    val supportsBasicAuth: Boolean,
    val websites: WebSearchWebsites?,
    // 用户配置
    val apiKey: String = "",
    val enabled: Boolean = false,
    val customApiHost: String? = null,
    val basicAuthUsername: String = "",
    val basicAuthPassword: String = "",
    val apiKeyOptional: Boolean = false
) {
    init {
        require(!(requiresApiKey && apiKeyOptional)) {
            "requiresApiKey and apiKeyOptional cannot both be true for provider '$id'"
        }
    }

    private fun effectiveApiKeyOptional(): Boolean =
        apiKeyOptional || (!requiresApiKey && WebSearchProviders.PROVIDERS.any { it.id == id && it.apiKeyOptional })

    /** 是否指向内置官方默认 Host（用于区分 Firecrawl 官方云服务与自建免鉴权实例）。 */
    fun isOfficialDefaultHost(): Boolean {
        val defaultHost = WebSearchProviders.PROVIDERS.firstOrNull { it.id == id }?.apiHost.orEmpty()
        if (defaultHost.isBlank()) return false
        val effective = (customApiHost?.takeIf { it.isNotBlank() } ?: apiHost).trim()
        if (effective.isBlank()) return true
        return !isCustomNonDefaultHost(defaultHost, effective)
    }

    /** 当前生效 Host 下是否必须提供 API Key。 */
    fun requiresApiKeyForCurrentHost(): Boolean =
        requiresApiKey || (effectiveApiKeyOptional() && isOfficialDefaultHost())

    /** 当前是否为自建免鉴权实例模式（Key 可选、已留空且 Host 为非官方自建地址）。 */
    fun isSelfHostedKeyless(): Boolean =
        effectiveApiKeyOptional() && apiKey.isBlank() && !isOfficialDefaultHost()
}

internal fun isCustomNonDefaultHost(defaultApiHost: String, effectiveHost: String?): Boolean {
    val custom = effectiveHost?.trim()?.trimEnd('/').orEmpty()
    if (custom.isEmpty()) return false
    val customUrl = custom.toHttpUrlOrNull() ?: return false
    val default = defaultApiHost.trim().trimEnd('/')
    if (default.isEmpty()) return true
    val defaultUrl = default.toHttpUrlOrNull() ?: return !custom.equals(default, ignoreCase = true)
    return customUrl.scheme != defaultUrl.scheme ||
        !customUrl.host.equals(defaultUrl.host, ignoreCase = true) ||
        customUrl.port != defaultUrl.port ||
        customUrl.encodedPath.trimEnd('/') != defaultUrl.encodedPath.trimEnd('/')
}

/**
 * 内置联网搜索服务商列表（来自 Cherry Studio）
 */
object WebSearchProviders {

    val PROVIDERS = listOf(
        WebSearchProviderEntry(
            id = "tavily",
            name = "Tavily",
            apiHost = "https://api.tavily.com",
            requiresApiKey = true,
            websites = WebSearchWebsites(
                official = "https://tavily.com",
                apiKey = "https://app.tavily.com/home"
            )
        ),
        WebSearchProviderEntry(
            id = "zhipu",
            name = "Zhipu",
            apiHost = "https://open.bigmodel.cn/api/paas/v4/web_search",
            requiresApiKey = true,
            websites = WebSearchWebsites(
                official = "https://docs.bigmodel.cn/cn/guide/tools/web-search",
                apiKey = "https://zhipuaishengchan.datasink.sensorsdata.cn/t/yv"
            )
        ),
        WebSearchProviderEntry(
            id = "bocha",
            name = "Bocha",
            apiHost = "https://api.bochaai.com",
            requiresApiKey = true,
            websites = WebSearchWebsites(
                official = "https://bochaai.com",
                apiKey = "https://open.bochaai.com/overview"
            )
        ),
        WebSearchProviderEntry(
            id = "exa",
            name = "Exa",
            apiHost = "https://api.exa.ai",
            requiresApiKey = true,
            websites = WebSearchWebsites(
                official = "https://exa.ai",
                apiKey = "https://dashboard.exa.ai/api-keys"
            )
        ),
        WebSearchProviderEntry(
            id = "querit",
            name = "Querit",
            apiHost = "https://api.querit.ai",
            requiresApiKey = true,
            websites = WebSearchWebsites(
                official = "https://querit.ai",
                apiKey = "https://www.querit.ai/en/dashboard/api-keys"
            )
        ),
        WebSearchProviderEntry(
            id = "firecrawl",
            name = "Firecrawl",
            apiHost = "https://api.firecrawl.dev",
            requiresApiKey = false,
            apiKeyOptional = true,
            websites = WebSearchWebsites(
                official = "https://firecrawl.dev",
                apiKey = "https://firecrawl.dev/app/api-keys"
            )
        ),
        WebSearchProviderEntry(
            id = "deepseek",
            name = "DeepSeek Search",
            apiHost = "https://api.deepseek.com",
            requiresApiKey = true,
            websites = WebSearchWebsites(
                official = "https://api-docs.deepseek.com/guides/search",
                apiKey = "https://platform.deepseek.com/api_keys"
            )
        ),
        WebSearchProviderEntry(
            id = "searxng",
            name = "Searxng",
            apiHost = "",
            requiresApiKey = false,
            requiresHost = true,
            supportsBasicAuth = true,
            websites = WebSearchWebsites(
                official = "https://docs.searxng.org"
            )
        ),
        WebSearchProviderEntry(
            id = "exa-mcp",
            name = "ExaMCP",
            apiHost = "https://mcp.exa.ai/mcp",
            requiresApiKey = false,
            websites = WebSearchWebsites(
                official = "https://exa.ai"
            )
        ),
        WebSearchProviderEntry(
            id = "local-google",
            name = "Google",
            url = "https://www.google.com/search?q=%s",
            requiresApiKey = false,
            websites = WebSearchWebsites(
                official = "https://www.google.com"
            )
        ),
        WebSearchProviderEntry(
            id = "local-bing",
            name = "Bing",
            url = "https://cn.bing.com/search?q=%s&ensearch=1",
            requiresApiKey = false,
            websites = WebSearchWebsites(
                official = "https://www.bing.com"
            )
        ),
        WebSearchProviderEntry(
            id = "local-baidu",
            name = "Baidu",
            url = "https://www.baidu.com/s?wd=%s",
            requiresApiKey = false,
            websites = WebSearchWebsites(
                official = "https://www.baidu.com"
            )
        )
    )
}
