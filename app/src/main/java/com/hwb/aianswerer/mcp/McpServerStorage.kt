package com.hwb.aianswerer.mcp

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.config.ConfigStorage

/**
 * 外部 MCP Server 配置与调用策略持久化存储。
 *
 * - 服务器列表与工具清单存 MMKV；
 * - 鉴权 Token 优先存 EncryptedSharedPreferences（与 API Key 同级保护），降级时存 MMKV；
 * - 每次写入推进 [ConfigRevision]，确保首页与扩展页常驻状态即时刷新。
 */
object McpServerStorage {

    private const val KEY_MCP_SERVERS = "mcp_servers_json"
    private const val KEY_MCP_TOOL_POLICY = "mcp_tool_policy"
    private const val KEY_MCP_TOKEN_PREFIX = "mcp_token_"

    private val gson = Gson()
    private val serverListType = TypeToken.getParameterized(
        List::class.java,
        McpServerConfig::class.java
    ).type

    fun getServers(): List<McpServerConfig> {
        return try {
            val raw = ConfigStorage.requireMmkv().decodeString(KEY_MCP_SERVERS, "") ?: ""
            if (raw.isBlank()) return emptyList()
            val parsed: List<McpServerConfig> = gson.fromJson(raw, serverListType) ?: emptyList()
            parsed.map { cfg -> cfg.copy(authToken = readToken(cfg.id)) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getEnabledServers(): List<McpServerConfig> = getServers().filter { it.enabled }

    fun saveServer(server: McpServerConfig) {
        val current = getServers().toMutableList()
        val idx = current.indexOfFirst { it.id == server.id }
        if (idx >= 0) current[idx] = server else current.add(server)
        writeToken(server.id, server.authToken)
        persistList(current)
    }

    fun deleteServer(serverId: String) {
        val updated = getServers().filterNot { it.id == serverId }
        clearToken(serverId)
        persistList(updated)
    }

    fun setServerEnabled(serverId: String, enabled: Boolean) {
        val current = getServers()
        val target = current.firstOrNull { it.id == serverId } ?: return
        saveServer(target.copy(enabled = enabled))
    }

    fun setToolEnabled(serverId: String, toolName: String, enabled: Boolean) {
        val current = getServers()
        val target = current.firstOrNull { it.id == serverId } ?: return
        val updatedTools = target.tools.map { tool ->
            if (tool.name == toolName) tool.copy(enabled = enabled) else tool
        }
        saveServer(target.copy(tools = updatedTools))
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

    private fun persistList(servers: List<McpServerConfig>) {
        try {
            val sanitized = servers.map { it.copy(authToken = "") }
            ConfigStorage.requireMmkv().encode(KEY_MCP_SERVERS, gson.toJson(sanitized, serverListType))
            ConfigRevision.bump()
        } catch (_: Exception) {
        }
    }

    private fun tokenKey(serverId: String): String = "$KEY_MCP_TOKEN_PREFIX$serverId"

    private fun readToken(serverId: String): String {
        val key = tokenKey(serverId)
        val prefs = ConfigStorage.getSecurePrefs()
        val secure = prefs?.getString(key, null)
        if (!secure.isNullOrEmpty()) return secure
        return try {
            ConfigStorage.requireMmkv().decodeString(key, "") ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun writeToken(serverId: String, token: String) {
        val key = tokenKey(serverId)
        val prefs = ConfigStorage.getSecurePrefs()
        if (prefs != null) {
            prefs.edit().putString(key, token).apply()
            try {
                ConfigStorage.requireMmkv().removeValueForKey(key)
            } catch (_: Exception) {
            }
        } else {
            try {
                ConfigStorage.requireMmkv().encode(key, token)
            } catch (_: Exception) {
            }
        }
    }

    private fun clearToken(serverId: String) {
        val key = tokenKey(serverId)
        ConfigStorage.getSecurePrefs()?.edit()?.remove(key)?.apply()
        try {
            ConfigStorage.requireMmkv().removeValueForKey(key)
        } catch (_: Exception) {
        }
    }
}
