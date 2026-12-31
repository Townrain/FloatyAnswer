package com.hwb.aianswerer.config

/**
 * 本地题库运行模式。
 */
enum class BankMode(val wireValue: String, val displayLabel: String) {
    DISABLED("disabled", "关闭"),
    HYBRID("hybrid", "混合优先"),
    OFFLINE_ONLY("offline_only", "仅本地离线");

    companion object {
        fun fromWireValue(raw: String?): BankMode = when (raw?.trim()?.lowercase()) {
            HYBRID.wireValue -> HYBRID
            OFFLINE_ONLY.wireValue -> OFFLINE_ONLY
            else -> DISABLED
        }
    }
}

/**
 * 本地题库配置（MMKV 持久化，写后统一推进 [ConfigRevision]）。
 *
 * 读取方法在 MMKV 未初始化（如隔离单元测试）时安全回落默认值，避免污染现有测试基线。
 */
object BankConfig {

    const val DEFAULT_EXACT_THRESHOLD = 0.92
    const val DEFAULT_CANDIDATE_THRESHOLD = 0.45

    private inline fun write(block: () -> Unit) {
        block()
        ConfigRevision.bump()
    }

    fun getMode(): BankMode {
        if (!ConfigStorage.isInitialized()) return BankMode.DISABLED
        val raw = runCatching {
            ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_BANK_MODE, BankMode.DISABLED.wireValue)
        }.getOrNull()
        return BankMode.fromWireValue(raw)
    }

    fun saveMode(mode: BankMode) = write {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_BANK_MODE, mode.wireValue)
    }

    fun isEnabled(): Boolean = getMode() != BankMode.DISABLED

    fun isOfflineOnly(): Boolean = getMode() == BankMode.OFFLINE_ONLY

    fun getExactThreshold(): Double {
        if (!ConfigStorage.isInitialized()) return DEFAULT_EXACT_THRESHOLD
        return runCatching {
            ConfigStorage.requireMmkv()
                .decodeFloat(ConfigStorage.KEY_BANK_EXACT_THRESHOLD, DEFAULT_EXACT_THRESHOLD.toFloat())
                .toDouble()
                .coerceIn(0.80, 0.99)
        }.getOrDefault(DEFAULT_EXACT_THRESHOLD)
    }

    fun saveExactThreshold(value: Double) = write {
        ConfigStorage.requireMmkv()
            .encode(ConfigStorage.KEY_BANK_EXACT_THRESHOLD, value.coerceIn(0.80, 0.99).toFloat())
    }

    fun getCandidateThreshold(): Double {
        if (!ConfigStorage.isInitialized()) return DEFAULT_CANDIDATE_THRESHOLD
        return runCatching {
            ConfigStorage.requireMmkv()
                .decodeFloat(ConfigStorage.KEY_BANK_CANDIDATE_THRESHOLD, DEFAULT_CANDIDATE_THRESHOLD.toFloat())
                .toDouble()
                .coerceIn(0.25, 0.85)
        }.getOrDefault(DEFAULT_CANDIDATE_THRESHOLD)
    }

    fun saveCandidateThreshold(value: Double) = write {
        ConfigStorage.requireMmkv()
            .encode(ConfigStorage.KEY_BANK_CANDIDATE_THRESHOLD, value.coerceIn(0.25, 0.85).toFloat())
    }

    // M2 预留：本地 SLM RAG 开关与模型槽位
    fun isRagEnabled(): Boolean {
        if (!ConfigStorage.isInitialized()) return false
        return runCatching {
            ConfigStorage.requireMmkv().decodeBool(ConfigStorage.KEY_BANK_RAG_ENABLED, false)
        }.getOrDefault(false)
    }

    fun saveRagEnabled(enabled: Boolean) = write {
        ConfigStorage.requireMmkv().encode(ConfigStorage.KEY_BANK_RAG_ENABLED, enabled)
    }

    fun getRagProviderId(): String {
        if (!ConfigStorage.isInitialized()) return ""
        return runCatching {
            ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_BANK_RAG_PROVIDER_ID, "") ?: ""
        }.getOrDefault("")
    }

    fun getRagModelId(): String {
        if (!ConfigStorage.isInitialized()) return ""
        return runCatching {
            ConfigStorage.requireMmkv().decodeString(ConfigStorage.KEY_BANK_RAG_MODEL_ID, "") ?: ""
        }.getOrDefault("")
    }

    fun saveRagModelSelection(providerId: String, modelId: String) = write {
        val mmkv = ConfigStorage.requireMmkv()
        mmkv.encode(ConfigStorage.KEY_BANK_RAG_PROVIDER_ID, providerId.trim())
        mmkv.encode(ConfigStorage.KEY_BANK_RAG_MODEL_ID, modelId.trim())
    }
}
