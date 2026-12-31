package com.hwb.aianswerer.config

import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ResolvedModelRoute
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
/**
 * API URL / Key / Model 配置
 */
internal object ApiConfig {

    // ========== API配置相关 ==========

    /**
     * 保存API URL
     */
    fun saveApiUrl(url: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_API_URL, url)
    }

    /**
     * 获取API URL
     * @return API URL，优先返回BuildConfig配置，其次返回用户设置值，最后返回默认值
     */
    fun getApiUrl(): String = resolveRoute()?.apiUrl.orEmpty()


    /**
     * 保存API Key（加密存储，降级时使用MMKV）
     */
    fun saveApiKey(key: String) {
        val prefs = ConfigStorage.getSecurePrefs()
        if (prefs != null) {
            prefs.edit().putString(ConfigStorage.KEY_API_KEY, key).apply()
        } else {
            // 降级到 MMKV
            ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_API_KEY, key)
        }
    }

    /**
     * 获取API Key（优先从加密存储读取，降级时从MMKV读取）
     * @return API Key，如果未配置则返回空字符串
     */
    fun getApiKey(): String = resolveRoute()?.apiKey.orEmpty()

    private fun readLegacyKey(): String {
        val prefs = ConfigStorage.getSecurePrefs()
        val stored = prefs?.getString(ConfigStorage.KEY_API_KEY, null)
            ?: ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_API_KEY, null)
        return stored.orEmpty()
    }

    /**
     * 保存模型名称
     */
    fun saveModelName(model: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_MODEL_NAME, model)
    }

    /**
     * 保存当前主推理模型所属厂商 ID（消除多厂商启用同名模型时的路由歧义）
     */
    fun saveLlmProviderId(providerId: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_LLM_PROVIDER_ID, providerId.trim())
    }

    @Synchronized
    fun saveSelection(modelId: String, providerId: String) {
        saveModelName(modelId.trim())
        saveLlmProviderId(providerId)
    }

    /**
     * 获取当前主推理模型所属厂商 ID（空字符串表示未指定，回退按模型名匹配）
     */
    fun getLlmProviderId(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_LLM_PROVIDER_ID, "") ?: ""
    }

    /**
     * 获取模型名称
     * @return 模型名称，优先返回BuildConfig配置，其次返回用户设置值，最后返回默认值
     */
    fun getModelName(): String = resolveRoute()?.modelId.orEmpty()

    @Synchronized
    fun readSelectedModel(): String =
        ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_MODEL_NAME, BuildConfig.API_MODEL).orEmpty()

    /**
     * 验证API配置是否完整
     * @return true表示配置完整，false表示缺少必要配置
     */
    @Synchronized
    fun resolveRoute(): ResolvedModelRoute? = runCatching {
        val preferredId = getLlmProviderId()
        ProviderConfigResolver.resolveLlmRoute(
            providers = runCatching { ProviderStorage.getEnabledProvidersFromUserConfigs() }.getOrDefault(emptyList()),
            modelId = readSelectedModel(),
            preferredProviderId = preferredId,
            legacyUrl = if (preferredId.isBlank()) {
                ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_API_URL, BuildConfig.API_URL).orEmpty()
            } else "",
            legacyKey = if (preferredId.isBlank()) readLegacyKey() else ""
        )
    }.getOrNull()

    fun isApiConfigValid(): Boolean = resolveRoute() != null

    fun isApiConfigValid(url: String, key: String, model: String): Boolean {
        val endpoint = url.trim().toHttpUrlOrNull() ?: return false
        if (model.isBlank()) return false
        if (key.isNotBlank()) return true
        if (ProviderConfigResolver.isLoopbackUrl(url)) return true
        return resolveRoute()?.let {
            it.providerType.equals("ollama", ignoreCase = true) &&
                it.apiUrl == endpoint.toString() && it.modelId == model && it.apiKey.isBlank()
        } == true
    }

    // ========== 并发答题设置相关 ==========

    const val MIN_CONCURRENCY = 1
    const val MAX_CONCURRENCY = 100

    /**
     * 获取并发模式是否启用
     * @return true表示启用并发模式，false表示使用串行模式，默认为false
     */
    fun isParallelModeEnabled(): Boolean {
        return ConfigStorage.requireMmkv().decodeBool(ConfigStorage.KEY_PARALLEL_MODE, true)
    }

    /**
     * 保存并发模式启用状态
     * @param enabled 是否启用并发模式
     */
    fun saveParallelMode(enabled: Boolean) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_PARALLEL_MODE, enabled)
    }

    /**
     * 获取最大并发数
     * @return 最大并发数，默认为10
     */
    fun getMaxConcurrency(): Int {
        return ConfigStorage.requireMmkv().decodeInt(ConfigStorage.KEY_MAX_CONCURRENCY, 10)
            .coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)
    }

    /**
     * 保存最大并发数
     * @param count 最大并发数，限制在 [MIN_CONCURRENCY, MAX_CONCURRENCY] 范围内
     */
    fun saveMaxConcurrency(count: Int) {
        ConfigStorage.requireMmkv().encode(
            ConfigStorage.KEY_MAX_CONCURRENCY,
            count.coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)
        )
    }

    // ========== LLM Temperature 相关 ==========

    /**
     * 获取LLM Temperature
     * @return Temperature值，默认为0.3（适合答题场景）
     */
    fun getLlmTemperature(): Double {
        return ConfigStorage.requireMmkv().decodeFloat(ConfigStorage.KEY_LLM_TEMPERATURE, 0.3f).toDouble()
    }

    /**
     * 保存LLM Temperature
     * @param temperature Temperature值，会被限制在0.0-2.0范围内
     */
    fun saveLlmTemperature(temperature: Double) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_LLM_TEMPERATURE, temperature.coerceIn(0.0, 2.0).toFloat())
    }

    // ========== 思考模式相关 ==========

    /**
     * 规范化深度思考强度字符串到 5 档枚举值（off / low / medium / high / max）。
     * 未知或空值一律回落为 off。
     */
    internal fun normalizeReasoningEffortLevel(raw: String?): String = when (raw?.trim()?.lowercase()) {
        ConfigStorage.REASONING_LOW -> ConfigStorage.REASONING_LOW
        ConfigStorage.REASONING_MEDIUM -> ConfigStorage.REASONING_MEDIUM
        ConfigStorage.REASONING_HIGH -> ConfigStorage.REASONING_HIGH
        ConfigStorage.REASONING_MAX -> ConfigStorage.REASONING_MAX
        else -> ConfigStorage.REASONING_OFF
    }

    /**
     * 获取 5 档思考强度（off / low / medium / high / max）。
     * 兼容历史布尔键 [ConfigStorage.KEY_REASONING_EFFORT]：若尚未写入新字符串键且旧键为 true，自动迁移为 medium。
     */
    fun getReasoningEffortLevel(): String {
        val mmkv = ConfigStorage.requireMmkv()
        if (mmkv.containsKey(ConfigStorage.KEY_REASONING_EFFORT_LEVEL)) {
            return normalizeReasoningEffortLevel(mmkv.decodeString(ConfigStorage.KEY_REASONING_EFFORT_LEVEL, null))
        }
        return if (mmkv.decodeBool(ConfigStorage.KEY_REASONING_EFFORT, false)) {
            ConfigStorage.REASONING_MEDIUM
        } else {
            ConfigStorage.REASONING_OFF
        }
    }

    /**
     * 获取思考模式的 reasoning_effort 请求参数值：
     * - "low" / "medium" / "high" / "max" 当启用；
     * - null 当禁用（off）。
     */
    fun getReasoningEffort(): String? {
        val level = getReasoningEffortLevel()
        return if (level == ConfigStorage.REASONING_OFF) null else level
    }

    /**
     * 保存 5 档思考强度（off / low / medium / high / max），并同步更新旧布尔键保持兼容。
     */
    fun saveReasoningEffortLevel(level: String) {
        val normalized = normalizeReasoningEffortLevel(level)
        val mmkv = ConfigStorage.requireMmkv()
        mmkv.encode(ConfigStorage.KEY_REASONING_EFFORT_LEVEL, normalized)
        mmkv.encode(ConfigStorage.KEY_REASONING_EFFORT, normalized != ConfigStorage.REASONING_OFF)
    }

    /**
     * 兼容旧布尔开关：true 启用 medium，false 关闭（off）。
     */
    fun saveReasoningEffort(enabled: Boolean) {
        saveReasoningEffortLevel(if (enabled) ConfigStorage.REASONING_MEDIUM else ConfigStorage.REASONING_OFF)
    }

    // ========== 自定义提示词 ==========

    fun saveCustomSystemPrompt(text: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_CUSTOM_SYSTEM_PROMPT, text)
    }

    fun getCustomSystemPrompt(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_CUSTOM_SYSTEM_PROMPT, "") ?: ""
    }

    fun saveCustomVLMPrompt(text: String) {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_CUSTOM_VLM_PROMPT, text)
    }

    fun getCustomVLMPrompt(): String {
        return ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_CUSTOM_VLM_PROMPT, "") ?: ""
    }
}
