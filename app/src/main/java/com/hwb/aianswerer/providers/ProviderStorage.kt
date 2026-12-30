package com.hwb.aianswerer.providers

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.JsonParser
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import com.tencent.mmkv.MMKV
import java.util.concurrent.ConcurrentHashMap

/**
 * 厂商数据持久化管理（单一数据源：assets/provider_data.json + 在线同步 + 用户配置）
 *
 * 存储策略：
 * - 云端/内置目录数据（厂商列表 + 模型）→ MMKV 存 JSON 字符串 + 内存缓存与 O(1) 模型索引
 * - 用户 API Key → EncryptedSharedPreferences 加密存储
 * - 用户偏好（enabled / customApiHost / selectedModels / modelConfigs）→ MMKV 存 JSON 字符串 + 内存缓存
 *
 * 同步时只覆盖厂商 metadata，完整保留用户 apiKey / enabled / 单模型自定义配置。
 */
object ProviderStorage {

    // MMKV keys
    private const val KEY_PROVIDER_DATA = "provider_data_json"
    private const val KEY_PROVIDER_DATA_VERSION = "provider_data_version"
    private const val KEY_USER_CONFIGS = "provider_user_configs"
    private const val KEY_SYNC_ETAG = "provider_sync_etag"
    private const val KEY_SYNC_LAST_MODIFIED = "provider_sync_last_modified"
    private const val KEY_SYNC_TIMESTAMP = "provider_sync_timestamp"

    private const val DEFAULT_CUSTOM_PROVIDER_NAME = "自定义 OpenAI 兼容"

    private var mmkv: MMKV? = null
    @Volatile private var securePrefs: SharedPreferences? = null

    // 内存缓存：避免主线程在模型列表/能力检测时重复反序列化 500KB+ 目录 JSON
    @Volatile private var cachedProviderData: ProviderDataJson? = null
    @Volatile private var cachedExactModels: Map<String, ModelEntry> = emptyMap()
    @Volatile private var cachedSuffixModels: Map<String, ModelEntry> = emptyMap()
    @Volatile private var cachedUserConfigs: Map<String, UserProviderConfig>? = null
    // API Key 内存缓存：EncryptedSharedPreferences 每次 getString 都要解密，
    // 模型页/主页切页时逐厂商读取会阻塞主线程；写操作同步更新或移除。
    private val cachedApiKeys = ConcurrentHashMap<String, String>()
    // 所有缓存回填与写/删/清操作共用此锁，避免「读到旧值 → 删除/保存 → 回填旧值」的竞态；
    // 无锁快速路径只读取 ConcurrentHashMap，不触碰底层存储。
    private val apiKeyLock = Any()

    fun init(context: Context) {
        mmkv = MMKV.defaultMMKV()
        invalidateCaches()
        // 首次启动或应用升级携带了更新版本/生成时间的内置 provider_data.json 时自动刷新目录（保留用户配置）
        try {
            val json = context.assets.open("provider_data.json").bufferedReader().use { it.readText() }
            val bundled = JsonUtil.gson.fromJson(json, ProviderDataJson::class.java)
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

    internal fun invalidateCaches() {
        cachedProviderData = null
        cachedExactModels = emptyMap()
        cachedSuffixModels = emptyMap()
        cachedUserConfigs = null
        synchronized(apiKeyLock) { cachedApiKeys.clear() }
    }

    private fun updateCatalogCache(data: ProviderDataJson?) {
        if (data == null) {
            cachedProviderData = null
            cachedExactModels = emptyMap()
            cachedSuffixModels = emptyMap()
            return
        }
        val exact = HashMap<String, ModelEntry>(data.modelCount.coerceAtLeast(64))
        val suffix = HashMap<String, ModelEntry>(data.modelCount.coerceAtLeast(64))
        for (provider in data.providers) {
            for (model in provider.models) {
                val lower = model.id.lowercase()
                exact.putIfAbsent(lower, model)
                val base = lower.substringAfterLast("/")
                suffix.putIfAbsent(base, model)
            }
        }
        cachedExactModels = exact
        cachedSuffixModels = suffix
        cachedProviderData = data
    }

    private fun requireMmkv(): MMKV {
        return mmkv ?: throw IllegalStateException("ProviderStorage.init() must be called first")
    }

    // ── 云端/内置目录数据读写 ─────────────────────────────────────────

    fun saveProviderData(data: ProviderDataJson) {
        val filtered = ProviderCatalogPolicy.apply(data)
        val json = JsonUtil.gson.toJson(filtered)
        requireMmkv().apply {
            encode(KEY_PROVIDER_DATA, json)
            encode(KEY_PROVIDER_DATA_VERSION, filtered.version)
        }
        updateCatalogCache(filtered)
        com.hwb.aianswerer.config.ConfigRevision.bump()
        AppLog.d("ProviderStorage: Saved provider data: v${filtered.version}, ${filtered.providerCount} providers, ${filtered.modelCount} models")
    }

    fun getProviderData(): ProviderDataJson? {
        cachedProviderData?.let { return it }
        val json = requireMmkv().decodeString(KEY_PROVIDER_DATA) ?: return null
        return try {
            val parsed = JsonUtil.gson.fromJson(json, ProviderDataJson::class.java)
            val filtered = ProviderCatalogPolicy.apply(parsed)
            updateCatalogCache(filtered)
            filtered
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

    private fun apiKeyPrefKey(providerId: String) = "provider_key_$providerId"

    fun saveUserApiKey(providerId: String, apiKey: String) {
        val key = apiKeyPrefKey(providerId)
        synchronized(apiKeyLock) {
            try {
                val editor = securePrefs?.edit()
                if (editor == null) {
                    cachedApiKeys.remove(providerId)
                    return
                }
                editor.putString(key, apiKey).apply()
                cachedApiKeys[providerId] = apiKey
                com.hwb.aianswerer.config.ConfigRevision.bump()
            } catch (e: Exception) {
                cachedApiKeys.remove(providerId)
                AppLog.e("ProviderStorage: Failed to save API key for $providerId", e)
            }
        }
    }

    fun getUserApiKey(providerId: String): String {
        cachedApiKeys[providerId]?.let { return it }
        return synchronized(apiKeyLock) {
            cachedApiKeys[providerId]?.let { return@synchronized it }
            // 加密存储尚未初始化或读取失败时不写入缓存，避免把临时失败当成真实 Key
            val prefs = securePrefs ?: return@synchronized ""
            try {
                val value = prefs.getString(apiKeyPrefKey(providerId), "") ?: ""
                cachedApiKeys[providerId] = value
                value
            } catch (e: Exception) {
                AppLog.e("ProviderStorage: Failed to read API key for $providerId", e)
                ""
            }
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
            cachedUserConfigs = configs.toMap()
            com.hwb.aianswerer.config.ConfigRevision.bump()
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
                cachedUserConfigs = configs.toMap()
            }
            removeUserApiKey(providerId)
            com.hwb.aianswerer.config.ConfigRevision.bump()
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to delete user config for $providerId", e)
        }
    }

    private fun removeUserApiKey(providerId: String) {
        synchronized(apiKeyLock) {
            try {
                securePrefs?.edit()?.remove(apiKeyPrefKey(providerId))?.apply()
            } catch (e: Exception) {
                AppLog.e("ProviderStorage: Failed to delete API key for $providerId", e)
            } finally {
                cachedApiKeys.remove(providerId)
            }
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
     * 查找指定模型 ID 的用户自定义配置。
     * - 当指定 [providerId] 时，仅检查该厂商（且处于启用状态）的自定义配置，避免跨厂商参数串扰；
     * - 当 [providerId] 为 null 时，仅从**已启用**厂商中查找，绝不读取已禁用厂商的残留覆盖。
     * JVM 单元测试或 MMKV 未初始化时安全返回 null。
     */
    fun findModelConfig(modelId: String, providerId: String? = null): CustomModelConfig? {
        if (modelId.isBlank()) return null
        return try {
            val all = loadAllUserConfigs()
            if (!providerId.isNullOrBlank()) {
                val cfg = all[providerId]
                if (cfg != null && cfg.enabled) return cfg.modelConfigs[modelId]
                return null
            }
            all.values.firstOrNull { it.enabled && it.modelConfigs.containsKey(modelId) }
                ?.modelConfigs?.get(modelId)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 从已加载的上游 provider_data.json 目录中查找指定模型的元数据（O(1) 哈希索引，支持 provider/model 后缀匹配）。
     */
    fun findCatalogModel(modelId: String, providerId: String? = null): ModelEntry? {
        if (modelId.isBlank()) return null
        return try {
            if (cachedProviderData == null) {
                getProviderData() ?: return null
            }
            val targetLower = modelId.lowercase()
            if (providerId != null) {
                val provider = cachedProviderData?.providers?.firstOrNull { it.id == providerId }
                    ?: ProviderCatalogPolicy.legacyProvider(providerId)
                return provider?.models?.firstOrNull { it.id.lowercase() == targetLower }
            }
            cachedExactModels[targetLower] ?: cachedSuffixModels[targetLower.substringAfterLast("/")]
        } catch (_: Exception) {
            null
        }
    }

    fun getUserConfig(providerId: String): UserProviderConfig {
        return loadAllUserConfigs()[providerId] ?: UserProviderConfig()
    }

    internal fun getAllUserConfigs(): Map<String, UserProviderConfig> = loadAllUserConfigs()

    private fun loadAllUserConfigs(): Map<String, UserProviderConfig> {
        cachedUserConfigs?.let { return it }
        val json = requireMmkv().decodeString(KEY_USER_CONFIGS) ?: return emptyMap()
        return try {
            val type = com.google.gson.reflect.TypeToken
                .getParameterized(Map::class.java, String::class.java, UserProviderConfig::class.java)
                .type
            val configs: Map<String, UserProviderConfig> = JsonUtil.gson.fromJson(json, type) ?: emptyMap()
            var migrated = false
            // 仅在检测到旧字段 "selectedModel" 时才做二次解析，常规读取只解析一次 JSON
            val legacyJsonObj = if (json.contains("\"selectedModel\"")) {
                try { JsonParser.parseString(json).asJsonObject } catch (_: Exception) { null }
            } else null

            val migratedConfigs = configs.mapValues { (id, rawConfig) ->
                // Gson 反序列化旧 JSON 时缺失的非空集合字段可能为 null，统一规范化
                @Suppress("SENSELESS_COMPARISON")
                val safeConfig = rawConfig.copy(
                    selectedModels = if (rawConfig.selectedModels == null) emptyList() else rawConfig.selectedModels,
                    availableModels = if (rawConfig.availableModels == null) emptyList() else rawConfig.availableModels,
                    modelConfigs = if (rawConfig.modelConfigs == null) emptyMap() else rawConfig.modelConfigs
                )
                if (safeConfig.selectedModels.isEmpty() && legacyJsonObj != null) {
                    val oldModel = legacyJsonObj.getAsJsonObject(id)?.get("selectedModel")
                        ?.takeIf { it.isJsonPrimitive }?.asString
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
            cachedUserConfigs = migratedConfigs
            migratedConfigs
        } catch (e: Exception) {
            AppLog.e("ProviderStorage: Failed to parse user configs", e)
            emptyMap()
        }
    }

    // ── 合并后的完整列表 ──────────────────────────────────────────────

    /**
     * 获取合并后的厂商列表（单一目录数据 + 用户配置）
     * 如果没有目录数据，返回空列表。
     *
     * 已从目录移除但旧用户仍保留配置的 legacy 厂商（如 MiMo Token Plan 三个地区入口）
     * 在这里按 [ProviderCatalogPolicy] 的 legacy 元数据补回，保证：
     * - 已配置用户的路由仍能解析 legacy 原 host + key；
     * - 未配置的 legacy 厂商继续隐藏；
     * - 自定义 Host 优先于 legacy 默认 Host，key/enabled/selectedModels/modelConfigs 原样保留。
     */
    fun getMergedProviders(): List<LocalProviderConfig> {
        val data = getProviderData() ?: return emptyList()
        val allUserConfigs = loadAllUserConfigs()
        val catalogProviders = data.providers.map { entry ->
            val userConfig = allUserConfigs[entry.id] ?: UserProviderConfig()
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
        val legacyProviders = ProviderCatalogPolicy.LEGACY_PROVIDER_IDS.mapNotNull { legacyId ->
            val legacy = ProviderCatalogPolicy.legacyProvider(legacyId) ?: return@mapNotNull null
            val userConfig = allUserConfigs[legacyId] ?: UserProviderConfig()
            val apiKey = getUserApiKey(legacyId)
            val configured = ProviderCatalogPolicy.isLegacyProviderConfigured(
                providerId = legacyId,
                enabled = userConfig.enabled,
                hasApiKey = apiKey.isNotBlank(),
                customApiHost = userConfig.customApiHost,
                selectedModels = userConfig.selectedModels
            )
            if (!configured) return@mapNotNull null
            LocalProviderConfig(
                id = legacy.id,
                name = legacy.name,
                type = legacy.type,
                apiHost = userConfig.customApiHost?.takeIf { it.isNotBlank() } ?: legacy.apiHost,
                anthropicApiHost = userConfig.customAnthropicApiHost ?: legacy.anthropicApiHost,
                models = legacy.models,
                websites = legacy.websites,
                apiKey = apiKey,
                enabled = userConfig.enabled,
                isSystem = true,
                dataVersion = data.version,
                selectedModels = userConfig.selectedModels,
                modelConfigs = userConfig.modelConfigs
            )
        }
        return catalogProviders + legacyProviders
    }

    /**
     * 获取已启用的厂商列表（需要目录数据）
     */
    fun getEnabledProviders(): List<LocalProviderConfig> {
        return getMergedProviders().filter {
            it.enabled && (it.apiKey.isNotBlank() || it.type.equals("ollama", ignoreCase = true))
        }
    }

    /**
     * 从用户配置中读取已启用的厂商（合并单一目录元数据 + 用户自定义厂商信息）
     * 目录中已移除的 legacy 厂商用 [ProviderCatalogPolicy] 的 legacy 元数据兜底名称/Host/模型。
     */
    fun getEnabledProvidersFromUserConfigs(): List<LocalProviderConfig> {
        val allConfigs = loadAllUserConfigs()
        val catalogById = getProviderData()?.providers?.associateBy { it.id } ?: emptyMap()
        return allConfigs.mapNotNull { (id, config) ->
            if (!config.enabled) return@mapNotNull null
            val apiKey = getUserApiKey(id)
            val catalog = catalogById[id] ?: ProviderCatalogPolicy.legacyProvider(id)
            val mergedName = config.customDisplayName?.takeIf { it.isNotBlank() }
                ?: catalog?.name
                ?: if (id == "custom") DEFAULT_CUSTOM_PROVIDER_NAME else id
            val resolvedHost = config.customApiHost?.takeIf { it.isNotBlank() }
                ?: catalog?.apiHost?.takeIf { it.isNotBlank() }
                ?: ""
            LocalProviderConfig(
                id = id,
                name = mergedName,
                type = config.customProviderType?.takeIf { it.isNotBlank() } ?: catalog?.type ?: "",
                apiHost = resolvedHost,
                anthropicApiHost = config.customAnthropicApiHost ?: catalog?.anthropicApiHost,
                models = catalog?.models ?: listOf(),
                websites = catalog?.websites,
                apiKey = apiKey,
                enabled = true,
                isSystem = !config.isCustomProvider && catalog != null,
                selectedModels = config.selectedModels,
                modelConfigs = config.modelConfigs
            )
        }
    }

    /**
     * 是否有启用的厂商具备完整的连接配置和至少一个选中模型。
     */
    fun isAnyProviderConfigured(): Boolean {
        return ProviderConfigResolver.resolveLlmRoute(
            providers = getEnabledProvidersFromUserConfigs(),
            modelId = "",
            preferredProviderId = "",
            legacyUrl = "",
            legacyKey = ""
        ) != null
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
        invalidateCaches()
        synchronized(apiKeyLock) {
            try {
                securePrefs?.edit()?.clear()?.apply()
            } catch (e: Exception) {
                AppLog.e("ProviderStorage: Failed to clear secure prefs", e)
            } finally {
                cachedApiKeys.clear()
            }
        }
        com.hwb.aianswerer.config.ConfigRevision.bump()
    }
}
