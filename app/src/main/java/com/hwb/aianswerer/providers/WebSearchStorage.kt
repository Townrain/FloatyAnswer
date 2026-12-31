package com.hwb.aianswerer.providers

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import com.tencent.mmkv.MMKV

/**
 * 联网搜索服务商配置持久化
 *
 * 存储策略：
 * - 非敏感配置（enabled/customApiHost/basicAuthUsername）→ MMKV 存 JSON
 * - 敏感凭据（apiKey/basicAuthPassword）→ EncryptedSharedPreferences 加密存储（不可用时降级 MMKV）
 * - 全局搜索设置（regexFilter 等）→ 复用 AppConfig
 */
object WebSearchStorage {

    private const val KEY_USER_CONFIGS = "web_search_user_configs"
    private const val KEY_SEARCH_ENABLED = "web_search_enabled"

    @Volatile
    private var securePrefs: SharedPreferences? = null

    private fun mmkv(): MMKV = MMKV.defaultMMKV()

    /**
     * 初始化加密存储并迁移旧的明文搜索凭据（在 MyApplication.onCreate 中调用）
     */
    fun initSecurePrefs(context: Context) {
        if (securePrefs != null) return
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            securePrefs = EncryptedSharedPreferences.create(
                context,
                "ai_answerer_websearch_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            migratePlaintextSecretsIfNeeded()
        } catch (e: Exception) {
            securePrefs = null
            AppLog.w("WebSearchStorage", "EncryptedSharedPreferences init failed", e)
        }
    }

    private fun secretApiKeyKey(providerId: String) = "ws_key_$providerId"
    private fun secretPasswordKey(providerId: String) = "ws_pass_$providerId"

    private fun migratePlaintextSecretsIfNeeded() {
        val prefs = securePrefs ?: return
        val rawMap = loadRawConfigsFromMmkv()
        var changed = false
        val cleaned = rawMap.mapValues { (providerId, cfg) ->
            var mutated = cfg
            if (cfg.apiKey.isNotEmpty()) {
                if (prefs.getString(secretApiKeyKey(providerId), null).isNullOrEmpty()) {
                    prefs.edit().putString(secretApiKeyKey(providerId), cfg.apiKey).apply()
                }
                mutated = mutated.copy(apiKey = "")
                changed = true
            }
            if (cfg.basicAuthPassword.isNotEmpty()) {
                if (prefs.getString(secretPasswordKey(providerId), null).isNullOrEmpty()) {
                    prefs.edit().putString(secretPasswordKey(providerId), cfg.basicAuthPassword).apply()
                }
                mutated = mutated.copy(basicAuthPassword = "")
                changed = true
            }
            mutated
        }
        if (changed) {
            mmkv().encode(KEY_USER_CONFIGS, JsonUtil.gson.toJson(cleaned))
        }
    }

    /**
     * 用户配置 per-provider
     */
    data class UserWebSearchConfig(
        val enabled: Boolean = false,
        val apiKey: String = "",
        val customApiHost: String? = null,
        val basicAuthUsername: String = "",
        val basicAuthPassword: String = ""
    )

    fun saveUserConfig(providerId: String, config: UserWebSearchConfig) {
        val prefs = securePrefs
        val storedConfig = if (prefs != null) {
            prefs.edit()
                .putString(secretApiKeyKey(providerId), config.apiKey)
                .putString(secretPasswordKey(providerId), config.basicAuthPassword)
                .apply()
            config.copy(apiKey = "", basicAuthPassword = "")
        } else {
            config
        }

        val configs = loadRawConfigsFromMmkv().toMutableMap()
        configs[providerId] = storedConfig
        val json = JsonUtil.gson.toJson(configs)
        // 注意：不记录完整 JSON，仅记录 key 与掩码
        AppLog.d("WebSearchStorage", "saveUserConfig: providerId=$providerId, hasApiKey=${config.apiKey.isNotBlank()}")
        mmkv().encode(KEY_USER_CONFIGS, json)
        com.hwb.aianswerer.config.ConfigRevision.bump()
        val verify = mmkv().decodeString(KEY_USER_CONFIGS)
        AppLog.d("WebSearchStorage", "verify readback: length=${verify?.length ?: 0}")
    }

    fun getUserConfig(providerId: String): UserWebSearchConfig {
        val raw = loadRawConfigsFromMmkv()[providerId] ?: UserWebSearchConfig()
        val prefs = securePrefs ?: return raw
        val key = prefs.getString(secretApiKeyKey(providerId), null)
        val pass = prefs.getString(secretPasswordKey(providerId), null)
        return raw.copy(
            apiKey = key ?: raw.apiKey,
            basicAuthPassword = pass ?: raw.basicAuthPassword
        )
    }

    private fun loadRawConfigsFromMmkv(): Map<String, UserWebSearchConfig> {
        val json = mmkv().decodeString(KEY_USER_CONFIGS)
        // 不记录原始 JSON：其中可能包含旧版明文凭据
        if (json == null) return emptyMap()
        return try {
            val type = com.google.gson.reflect.TypeToken
                .getParameterized(Map::class.java, String::class.java, UserWebSearchConfig::class.java)
                .type
            val result = JsonUtil.gson.fromJson<Map<String, UserWebSearchConfig>>(json, type)
            // 仅记录供应商 id 列表，避免敏感信息落入日志文件/logcat
            AppLog.d("WebSearchStorage", "loadAllConfigs: providers=${result?.keys ?: emptySet()}")
            result ?: emptyMap()
        } catch (e: Exception) {
            // 解析失败时不打印原文，仅记录异常
            AppLog.e("WebSearchStorage", "Failed to parse configs", e)
            emptyMap()
        }
    }

    /**
     * 联网搜索全局开关
     */
    fun isSearchEnabled(): Boolean {
        return mmkv().decodeBool(KEY_SEARCH_ENABLED, false)
    }

    fun saveSearchEnabled(enabled: Boolean) {
        mmkv().encode(KEY_SEARCH_ENABLED, enabled)
        com.hwb.aianswerer.config.ConfigRevision.bump()
    }

    /**
     * 获取合并后的服务商列表（内置数据 + 用户配置）
     */
    fun getMergedProviders(): List<LocalWebSearchConfig> {
        return WebSearchProviders.PROVIDERS.map { entry ->
            val userConfig = getUserConfig(entry.id)
            LocalWebSearchConfig(
                id = entry.id,
                name = entry.name,
                apiHost = userConfig.customApiHost ?: entry.apiHost,
                url = entry.url,
                requiresApiKey = entry.requiresApiKey,
                requiresHost = entry.requiresHost,
                supportsBasicAuth = entry.supportsBasicAuth,
                websites = entry.websites,
                apiKey = userConfig.apiKey,
                enabled = userConfig.enabled,
                customApiHost = userConfig.customApiHost,
                basicAuthUsername = userConfig.basicAuthUsername,
                basicAuthPassword = userConfig.basicAuthPassword,
                apiKeyOptional = entry.apiKeyOptional
            )
        }
    }

    /**
     * 获取已启用的服务商（需要 API key 的也包含在内）
     */
    fun getEnabledProviders(): List<LocalWebSearchConfig> {
        return getMergedProviders().filter { it.enabled }
    }
}
