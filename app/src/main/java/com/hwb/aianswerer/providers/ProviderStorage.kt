package com.hwb.aianswerer.providers

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import com.tencent.mmkv.MMKV

/**
 * 厂商数据持久化管理
 *
 * 存储策略：
 * - 云端同步数据（厂商列表 + 模型）→ MMKV 存 JSON 字符串
 * - 用户 API Key → EncryptedSharedPreferences 加密存储
 * - 用户偏好（enabled/sortOrder）→ MMKV 存 JSON 字符串
 *
 * 同步时只覆盖厂商 metadata，保留用户 apiKey/enabled 状态
 */
object ProviderStorage {

    // MMKV keys
    private const val KEY_PROVIDER_DATA = "provider_data_json"
    private const val KEY_PROVIDER_DATA_VERSION = "provider_data_version"
    private const val KEY_USER_CONFIGS = "provider_user_configs"
    private const val KEY_SYNC_ETAG = "provider_sync_etag"
    private const val KEY_SYNC_LAST_MODIFIED = "provider_sync_last_modified"
    private const val KEY_SYNC_TIMESTAMP = "provider_sync_timestamp"

    private var mmkv: MMKV? = null
    private var securePrefs: SharedPreferences? = null

    fun init(context: Context) {
        mmkv = MMKV.defaultMMKV()
        // 首次启动或应用升级携带了更新版本/生成时间的内置 provider_data.json 时自动刷新目录（保留用户配置）
        try {
            val json = context.assets.open("provider_data.json").bufferedReader().use { it.readText() }
            val bundled = com.hwb.aianswerer.utils.JsonUtil.gson.fromJson(json, ProviderDataJson::class.java)
            if (bundled != null) {
                val existing = getProviderData()
                val shouldLoad = existing == null ||
                    bundled.version > existing.version ||
                    (bundled.version == existing.version && bundled.generatedAt > existing.generatedAt)
                if (shouldLoad) {
                    saveProviderData(bundled)
                    AppLog.d("ProviderStorage: Loaded from assets: v${bundled.version}, ${bundled.providerCount} providers, source=${bundled.source}")
                }
            }
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to load assets/provider_data.json", e)
        }
    }

    /**
     * 初始化EncryptedSharedPreferences（在onCreate中调用，需要可用的Application context）
     */
    fun initSecurePrefs(context: Context) {
        if (securePrefs != null) return
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            securePrefs = EncryptedSharedPreferences.create(
                context,
                "ai_answerer_provider_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to init EncryptedSharedPreferences", e)
        }
    }

    private fun requireMmkv(): MMKV {
        return mmkv ?: throw IllegalStateException("ProviderStorage.init() must be called first")
    }

    // ── 云端数据读写 ──────────────────────────────────────────────────

    fun saveProviderData(data: ProviderDataJson) {
        val json = JsonUtil.gson.toJson(data)
        requireMmkv().apply {
            encode(KEY_PROVIDER_DATA, json)
            encode(KEY_PROVIDER_DATA_VERSION, data.version)
        }
        AppLog.d("ProviderStorage: Saved provider data: v${data.version}, ${data.providerCount} providers, ${data.modelCount} models")
    }

    fun getProviderData(): ProviderDataJson? {
        val json = requireMmkv().decodeString(KEY_PROVIDER_DATA) ?: return null
        return try {
            JsonUtil.gson.fromJson(json, ProviderDataJson::class.java)
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to parse provider data", e)
            null
        }
    }

    fun getDataVersion(): Int = requireMmkv().decodeInt(KEY_PROVIDER_DATA_VERSION, 0)

    // ── 同步元数据 ────────────────────────────────────────────────────

    fun saveSyncMeta(etag: String?, lastModified: String?) {
        requireMmkv().apply {
            etag?.let { encode(KEY_SYNC_ETAG, it) }
            lastModified?.let { encode(KEY_SYNC_LAST_MODIFIED, it) }
            encode(KEY_SYNC_TIMESTAMP, System.currentTimeMillis())
        }
    }

    fun getSyncEtag(): String? = requireMmkv().decodeString(KEY_SYNC_ETAG)
    fun getSyncLastModified(): String? = requireMmkv().decodeString(KEY_SYNC_LAST_MODIFIED)
    fun getSyncTimestamp(): Long = requireMmkv().decodeLong(KEY_SYNC_TIMESTAMP, 0)

    // ── 用户配置（API Key / enabled / 自定义厂商）───────────────────

    fun saveUserApiKey(providerId: String, apiKey: String) {
        val key = "provider_key_$providerId"
        try {
            securePrefs?.edit()?.putString(key, apiKey)?.apply()
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to save API key for $providerId", e)
        }
    }

    fun getUserApiKey(providerId: String): String {
        val key = "provider_key_$providerId"
        return try {
            securePrefs?.getString(key, "") ?: ""
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to read API key for $providerId", e)
            ""
        }
    }

    /**
     * 用户配置 per-provider: enabled 状态 + 自定义 apiHost + 选中的模型列表 + 单模型自定义参数 + 自定义厂商元数据
     */
    data class UserProviderConfig(
        val enabled: Boolean = false,
        val customApiHost: String? = null,
        val customAnthropicApiHost: String? = null,
        val selectedModels: List<String> = listOf(),
        val availableModels: List<String> = listOf(),
        val modelConfigs: Map<String, CustomModelConfig> = emptyMap(),
        val customDisplayName: String? = null,
        val customProviderType: String? = null,
        val isCustomProvider: Boolean = false
    )

    fun saveUserConfig(providerId: String, config: UserProviderConfig) {
        try {
            val configs = loadAllUserConfigs().toMutableMap()
            configs[providerId] = config
            val json = JsonUtil.gson.toJson(configs)
            requireMmkv().encode(KEY_USER_CONFIGS, json)
            AppLog.d("ProviderStorage: Saved user config for $providerId: enabled=${config.enabled}, models=${config.selectedModels.size}")
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to save user config for $providerId", e)
        }
    }

    fun deleteUserConfig(providerId: String) {
        try {
            val configs = loadAllUserConfigs().toMutableMap()
            if (configs.remove(providerId) != null) {
                requireMmkv().encode(KEY_USER_CONFIGS, JsonUtil.gson.toJson(configs))
            }
            securePrefs?.edit()?.remove("provider_key_$providerId")?.apply()
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to delete user config for $providerId", e)
        }
    }

    fun getCustomUserProviders(): List<Pair<String, UserProviderConfig>> {
        return try {
            loadAllUserConfigs()
                .filter { (_, cfg) -> cfg.isCustomProvider }
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * 查找指定模型 ID 的用户自定义配置（优先从已启用厂商查找，再查所有厂商）。
     * JVM 单元测试或 MMKV 未初始化时安全返回 null。
     */
    fun findModelConfig(modelId: String): CustomModelConfig? {
        if (modelId.isBlank()) return null
        return try {
            val all = loadAllUserConfigs()
            all.values.firstOrNull { it.enabled && it.modelConfigs.containsKey(modelId) }?.modelConfigs?.get(modelId)
                ?: all.values.firstOrNull { it.modelConfigs.containsKey(modelId) }?.modelConfigs?.get(modelId)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 从已加载的上游 provider_data.json 目录中查找指定模型的元数据（支持 provider/model 后缀匹配）。
     */
    fun findCatalogModel(modelId: String): ModelEntry? {
        if (modelId.isBlank()) return null
        return try {
            val data = getProviderData() ?: return null
            val targetLower = modelId.lowercase()
            val baseLower = targetLower.substringAfterLast("/")
            var fuzzyMatch: ModelEntry? = null
            for (provider in data.providers) {
                for (model in provider.models) {
                    val mLower = model.id.lowercase()
                    if (mLower == targetLower) return model
                    if (fuzzyMatch == null && mLower.substringAfterLast("/") == baseLower) {
                        fuzzyMatch = model
                    }
                }
            }
            fuzzyMatch
        } catch (_: Exception) {
            null
        }
    }

    fun getUserConfig(providerId: String): UserProviderConfig {
        return loadAllUserConfigs()[providerId] ?: UserProviderConfig()
    }

    private fun loadAllUserConfigs(): Map<String, UserProviderConfig> {
        val json = requireMmkv().decodeString(KEY_USER_CONFIGS) ?: return emptyMap()
        return try {
            val type = com.google.gson.reflect.TypeToken
                .getParameterized(Map::class.java, String::class.java, UserProviderConfig::class.java)
                .type
            val configs: Map<String, UserProviderConfig> = JsonUtil.gson.fromJson(json, type) ?: emptyMap()
            // 迁移旧数据：selectedModel (String) → selectedModels (List)
            var migrated = false
            val rawMap: Map<String, Map<String, Any>>? = try {
                val rawType = com.google.gson.reflect.TypeToken
                    .getParameterized(Map::class.java, String::class.java, Object::class.java)
                    .type
                @Suppress("UNCHECKED_CAST")
                JsonUtil.gson.fromJson<Map<String, Any>>(json, rawType) as? Map<String, Map<String, Any>>
            } catch (_: Exception) { null }
            val migratedConfigs = configs.mapValues { (id, rawConfig) ->
                // Gson 反序列化旧 JSON 时缺失的非空集合字段可能为 null，统一规范化
                @Suppress("SENSELESS_COMPARISON")
                val safeConfig = rawConfig.copy(
                    selectedModels = if (rawConfig.selectedModels == null) emptyList() else rawConfig.selectedModels,
                    availableModels = if (rawConfig.availableModels == null) emptyList() else rawConfig.availableModels,
                    modelConfigs = if (rawConfig.modelConfigs == null) emptyMap() else rawConfig.modelConfigs
                )
                if (safeConfig.selectedModels.isEmpty()) {
                    val oldModel = rawMap?.get(id)?.get("selectedModel") as? String
                    if (!oldModel.isNullOrBlank()) {
                        migrated = true
                        safeConfig.copy(selectedModels = listOf(oldModel))
                    } else safeConfig
                } else safeConfig
            }
            if (migrated) {
                val newJson = JsonUtil.gson.toJson(migratedConfigs)
                requireMmkv().encode(KEY_USER_CONFIGS, newJson)
            }
            migratedConfigs
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to parse user configs", e)
            emptyMap()
        }
    }

    // ── 合并后的完整列表 ──────────────────────────────────────────────

    /**
     * 获取合并后的厂商列表（云端数据 + 用户配置）
     * 如果没有云端数据，返回空列表（调用方应 fallback 到 assets）
     */
    fun getMergedProviders(): List<LocalProviderConfig> {
        val data = getProviderData() ?: return emptyList()
        return data.providers.map { entry ->
            val userConfig = getUserConfig(entry.id)
            val apiKey = getUserApiKey(entry.id)
            LocalProviderConfig(
                id = entry.id,
                name = entry.name,
                type = entry.type,
                apiHost = userConfig.customApiHost ?: entry.apiHost,
                anthropicApiHost = userConfig.customAnthropicApiHost ?: entry.anthropicApiHost,
                models = entry.models,
                websites = entry.websites,
                apiKey = apiKey,
                enabled = userConfig.enabled,
                isSystem = true,
                dataVersion = data.version,
                selectedModels = userConfig.selectedModels,
                modelConfigs = userConfig.modelConfigs
            )
        }
    }

    /**
     * 获取已启用的厂商列表（需要云端数据）
     */
    fun getEnabledProviders(): List<LocalProviderConfig> {
        return getMergedProviders().filter { it.enabled && it.apiKey.isNotBlank() }
    }

    /**
     * 从用户配置中读取已启用的厂商（不需要云端数据，用于主页菜单回退）
     */
    private val PROVIDER_DISPLAY_NAMES = mapOf(
        "openai" to "OpenAI", "anthropic" to "Anthropic", "deepseek" to "DeepSeek",
        "gemini" to "Google Gemini", "silicon" to "硅基流动", "qwen" to "通义千问",
        "dashscope" to "阿里百炼", "zhipu" to "智谱清言", "moonshot" to "Kimi",
        "mimo" to "MiMo", "openrouter" to "OpenRouter",
        "ollama" to "Ollama (本地)", "azure-openai" to "Azure OpenAI", "custom" to "自定义"
    )

    fun getEnabledProvidersFromUserConfigs(): List<LocalProviderConfig> {
        val allConfigs = loadAllUserConfigs()
        val mergedList = getMergedProviders()
        return allConfigs.mapNotNull { (id, config) ->
            if (!config.enabled) return@mapNotNull null
            val apiKey = getUserApiKey(id)
            // 尝试从云端数据或内置 UI 定义补全名称与默认 Host（解决 silicon/moonshot/gemini 等 ID 差异）
            val merged = mergedList.find { it.id == id }
            val builtIn = com.hwb.aianswerer.ui.pages.models.MODEL_PROVIDERS.find { it.id == id }
            val mergedName = config.customDisplayName?.takeIf { it.isNotBlank() }
                ?: merged?.name
                ?: builtIn?.name
                ?: PROVIDER_DISPLAY_NAMES[id] ?: id
            val resolvedHost = config.customApiHost?.takeIf { it.isNotBlank() }
                ?: merged?.apiHost?.takeIf { it.isNotBlank() }
                ?: builtIn?.apiHost?.takeIf { it.isNotBlank() }
                ?: ""
            LocalProviderConfig(
                id = id, name = mergedName, type = config.customProviderType?.takeIf { it.isNotBlank() } ?: merged?.type ?: "",
                apiHost = resolvedHost, anthropicApiHost = merged?.anthropicApiHost,
                models = merged?.models ?: listOf(), websites = merged?.websites,
                apiKey = apiKey, enabled = true, isSystem = !config.isCustomProvider,
                selectedModels = config.selectedModels, modelConfigs = config.modelConfigs
            )
        }
    }

    /**
     * 轻量级检查：是否有任何已启用且配置了 API Key 的厂商
     * 不依赖云端数据，用于 AppConfig.isApiConfigValid() 快速判断
     */
    fun isAnyProviderConfigured(): Boolean {
        val allConfigs = loadAllUserConfigs()
        android.util.Log.d("ProviderStorage", "isAnyProviderConfigured: ${allConfigs.size} configs found, ids=${allConfigs.keys}")
        for ((id, config) in allConfigs) {
            if (!config.enabled) continue
            val apiKey = getUserApiKey(id)
            android.util.Log.d("ProviderStorage", "  $id: enabled=${config.enabled}, apiKey=${if (apiKey.isNotBlank()) "present" else "absent"}")
            if (apiKey.isNotBlank()) return true
        }
        return false
    }

    /**
     * 根据 ID 查找厂商配置
     */
    fun getProvider(id: String): LocalProviderConfig? {
        return getMergedProviders().find { it.id == id }
    }

    /**
     * 清除所有数据
     */
    fun clearAll() {
        requireMmkv().apply {
            remove(KEY_PROVIDER_DATA)
            remove(KEY_PROVIDER_DATA_VERSION)
            remove(KEY_USER_CONFIGS)
            remove(KEY_SYNC_ETAG)
            remove(KEY_SYNC_LAST_MODIFIED)
            remove(KEY_SYNC_TIMESTAMP)
        }
        try {
            securePrefs?.edit()?.clear()?.apply()
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to clear secure prefs", e)
        }
    }
}
