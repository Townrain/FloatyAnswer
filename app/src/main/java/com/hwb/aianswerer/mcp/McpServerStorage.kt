package com.hwb.aianswerer.mcp

import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.config.ConfigStorage
import java.util.UUID

/**
 * 外部 MCP Server 配置与调用策略持久化存储。
 *
 * - 服务器列表与工具清单存 MMKV；
 * - 鉴权 Token 仅使用 EncryptedSharedPreferences。旧版 MMKV 凭据仅用于一次性加密迁移；
 * - 每次写入推进 [ConfigRevision]，确保首页与扩展页常驻状态即时刷新。
 */
object McpServerStorage {

    private const val KEY_MCP_SERVERS = "mcp_servers_json"
    private const val KEY_MCP_TOOL_POLICY = "mcp_tool_policy"
    private const val KEY_MCP_TOKEN_PREFIX = "mcp_token_"
    private const val TOKEN_REF = "tokenRef"

    private val gson = Gson()

    // 旧版记录没有 tokenRef，新建的无凭据记录用空串，避免复用服务 ID 时读到遗留凭据。
    private data class StoredServer(val config: McpServerConfig, val tokenRef: String?) {
        val tokenKey: String?
            get() = when (tokenRef) {
                null -> "$KEY_MCP_TOKEN_PREFIX${config.id}"
                "" -> null
                else -> "$KEY_MCP_TOKEN_PREFIX${config.id}_$tokenRef"
            }
    }

    // SharedPreferences 核心实现即使 commit 失败也可能更新进程内值。
    // 失败后只读取此前确认的值，直至后续提交成功。
    private val tokensBeforeFailedCommits = mutableMapOf<String, String?>()

    @Synchronized
    fun getServers(): List<McpServerConfig> = readServerMetadata().orEmpty().map { record ->
        record.config.copy(authToken = readToken(record).orEmpty())
    }

    private fun readServerMetadata(): List<StoredServer>? = runCatching {
        val raw = ConfigStorage.requireMmkv().decodeString(KEY_MCP_SERVERS, "") ?: ""
        if (raw.isBlank()) return@runCatching emptyList()
        gson.fromJson(raw, JsonArray::class.java).map { item ->
            // Gson bypasses Kotlin constructor defaults, so the transient token starts as null.
            val config = gson.fromJson(item, McpServerConfig::class.java).copy(authToken = "")
            val tokenRef = item.asJsonObject.get(TOKEN_REF)?.takeIf { !it.isJsonNull }?.asString
            StoredServer(config, tokenRef)
        }
    }.getOrNull()

    fun getEnabledServers(): List<McpServerConfig> = getServers().filter { it.enabled }

    /** Returns false before changing server metadata if the requested token cannot be stored securely. */
    @Synchronized
    fun saveServer(server: McpServerConfig, updateToken: Boolean = true): Boolean {
        val current = readServerMetadata()?.toMutableList() ?: return false
        val idx = current.indexOfFirst { it.config.id == server.id }
        val previous = current.getOrNull(idx)
        // 加密存储不可用时界面把令牌显示为空。拒绝把未核实的旧令牌带到新地址。
        if (!updateToken && previous != null && previous.config.endpoint != server.endpoint &&
            readToken(previous) != server.authToken
        ) return false
        val writeNewToken = updateToken && server.authToken.isNotBlank()
        val clearingExistingToken = updateToken && server.authToken.isBlank() && previous?.tokenKey != null
        val tokenRef = when {
            writeNewToken -> UUID.randomUUID().toString()
            updateToken && server.authToken.isBlank() -> ""
            previous != null -> previous.tokenRef
            else -> ""
        }
        val next = StoredServer(server.copy(authToken = ""), tokenRef)
        // 新令牌使用独立的加密键，地址与令牌引用通过一次 MMKV 写入同时生效。
        if (writeNewToken) {
            val prefs = ConfigStorage.getSecurePrefs() ?: return false
            if (!commitEncryptedToken(prefs, checkNotNull(next.tokenKey), server.authToken)) return false
        }
        if (idx >= 0) current[idx] = next else current.add(next)
        val saved = persistList(current)
        when {
            writeNewToken -> (if (saved) previous else next)?.let(::clearToken)
            clearingExistingToken && saved -> previous?.let(::clearToken)
        }
        return saved
    }

    @Synchronized
    fun deleteServer(serverId: String): Boolean {
        val current = readServerMetadata() ?: return false
        val previous = current.firstOrNull { it.config.id == serverId } ?: return true
        if (!persistList(current.filterNot { it.config.id == serverId })) return false
        clearToken(previous)
        return true
    }

    @Synchronized
    fun setServerEnabled(serverId: String, enabled: Boolean) {
        updateServer(serverId) { it.copy(enabled = enabled) }
    }

    @Synchronized
    fun setToolEnabled(serverId: String, toolName: String, enabled: Boolean) {
        updateServer(serverId) { server ->
            server.copy(tools = server.tools.map { tool ->
                if (tool.name == toolName) tool.copy(enabled = enabled) else tool
            })
        }
    }

    private fun updateServer(serverId: String, update: (McpServerConfig) -> McpServerConfig) {
        val current = readServerMetadata()?.toMutableList() ?: return
        val idx = current.indexOfFirst { it.config.id == serverId }
        if (idx < 0) return
        current[idx] = current[idx].copy(config = update(current[idx].config))
        persistList(current)
    }

    fun getToolPolicy(): McpToolPolicy {
        return try {
            val raw = ConfigStorage.requireMmkv().decodeString(KEY_MCP_TOOL_POLICY, McpToolPolicy.AUTO.wireValue)
            McpToolPolicy.fromWire(raw)
        } catch (_: Exception) {
            McpToolPolicy.AUTO
        }
    }

    fun saveToolPolicy(policy: McpToolPolicy) {
        try {
            ConfigStorage.requireMmkv().encode(KEY_MCP_TOOL_POLICY, policy.wireValue)
            ConfigRevision.bump()
        } catch (_: Exception) {
        }
    }

    private fun persistList(servers: List<StoredServer>): Boolean {
        val written = runCatching {
            val items = JsonArray()
            for (record in servers) {
                val item = gson.toJsonTree(record.config).asJsonObject
                record.tokenRef?.let { item.addProperty(TOKEN_REF, it) }
                items.add(item)
            }
            ConfigStorage.requireMmkv().encode(KEY_MCP_SERVERS, gson.toJson(items))
        }.getOrDefault(false)
        if (written) ConfigRevision.bump()
        return written
    }

    /** 空串代表未配置令牌，null 代表无法确认令牌。 */
    private fun readToken(record: StoredServer): String? = runCatching {
        val key = record.tokenKey ?: return@runCatching ""
        val prefs = ConfigStorage.getSecurePrefs() ?: return@runCatching null
        val secure = readEncryptedToken(prefs, key)
        if (record.tokenRef != null) return@runCatching secure
        val legacy = ConfigStorage.requireMmkv().decodeString(key, "")
        if (legacy.isNullOrBlank()) return@runCatching secure.orEmpty()

        // 若新旧存储都存在，新存储优先。空字符串也代表明确移除了凭据。
        val token = secure ?: legacy
        if (commitEncryptedToken(prefs, key, token)) {
            removeLegacyToken(key)
            token
        } else {
            secure
        }
    }.getOrNull()

    private fun clearToken(record: StoredServer) {
        val key = record.tokenKey ?: return
        ConfigStorage.getSecurePrefs()?.let { commitEncryptedToken(it, key, null) }
        if (record.tokenRef == null) removeLegacyToken(key)
    }

    private fun removeLegacyToken(key: String): Boolean = runCatching {
        ConfigStorage.requireMmkv().removeValueForKey(key)
    }.isSuccess

    private fun readEncryptedToken(prefs: SharedPreferences, key: String): String? =
        if (tokensBeforeFailedCommits.containsKey(key)) tokensBeforeFailedCommits[key] else prefs.getString(key, null)

    private fun commitEncryptedToken(prefs: SharedPreferences, key: String, token: String?): Boolean {
        val previous = runCatching { readEncryptedToken(prefs, key) }.getOrElse { return false }
        val written = runCatching { editEncryptedToken(prefs, key, token).commit() }.getOrDefault(false)
        if (written) {
            tokensBeforeFailedCommits.remove(key)
        } else {
            // 还原 SharedPreferences 的进程内值，避免其它配置写入顺带保存失败的凭据。
            tokensBeforeFailedCommits[key] = previous
            runCatching { editEncryptedToken(prefs, key, previous).apply() }
        }
        return written
    }

    private fun editEncryptedToken(prefs: SharedPreferences, key: String, token: String?): SharedPreferences.Editor =
        prefs.edit().let { editor -> if (token != null) editor.putString(key, token) else editor.remove(key) }
}
