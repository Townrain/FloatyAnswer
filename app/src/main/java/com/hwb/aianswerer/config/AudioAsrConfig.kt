package com.hwb.aianswerer.config

import android.content.SharedPreferences
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.models.AudioSourceType

/**
 * Audio and ASR preferences.
 *
 * Non-secret values live in MMKV and every successful write advances [ConfigRevision].
 * The ASR API key is stored only in the existing EncryptedSharedPreferences instance.
 */
object AudioAsrConfig {

    private const val KEY_ENABLED = "audio_asr_enabled"
    private const val KEY_SOURCE = "audio_asr_source"
    private const val KEY_ENGINE_MODE = "audio_asr_engine_mode"
    private const val KEY_ENDPOINT = "audio_asr_endpoint"
    private const val KEY_MODEL_ID = "audio_asr_model_id"
    private const val KEY_LANGUAGE_HINT = "audio_asr_language_hint"
    private const val KEY_AUTO_ANSWER = "audio_asr_auto_answer"
    private const val KEY_QUESTION_MODE = "audio_asr_question_mode"
    private const val KEY_API_KEY = "audio_asr_api_key"

    private inline fun write(block: () -> Unit) {
        block()
        ConfigRevision.bump()
    }

    private fun readString(key: String, default: String = ""): String {
        if (!ConfigStorage.isInitialized()) return default
        return runCatching {
            ConfigStorage.requireMmkv().decodeString(key, default) ?: default
        }.getOrDefault(default)
    }

    private fun readBoolean(key: String, default: Boolean): Boolean {
        if (!ConfigStorage.isInitialized()) return default
        return runCatching { ConfigStorage.requireMmkv().decodeBool(key, default) }
            .getOrDefault(default)
    }

    fun isEnabled(): Boolean = readBoolean(KEY_ENABLED, false)

    fun saveEnabled(enabled: Boolean) = write {
        ConfigStorage.requireMmkv().encode(KEY_ENABLED, enabled)
    }

    fun getSourceType(): AudioSourceType = AudioSourceType.entries.firstOrNull {
        it.wireValue == readString(KEY_SOURCE).trim().lowercase()
    } ?: AudioSourceType.PLAYBACK_CAPTURE

    fun saveSourceType(source: AudioSourceType) = write {
        ConfigStorage.requireMmkv().encode(KEY_SOURCE, source.wireValue)
    }

    fun getEngineMode(): AsrEngineMode = AsrEngineMode.entries.firstOrNull {
        it.wireValue == readString(KEY_ENGINE_MODE).trim().lowercase()
    } ?: AsrEngineMode.CLOUD_OPENAI

    fun saveEngineMode(mode: AsrEngineMode) = write {
        ConfigStorage.requireMmkv().encode(KEY_ENGINE_MODE, mode.wireValue)
    }

    fun getEndpoint(): String = readString(KEY_ENDPOINT).trim()

    fun saveEndpoint(endpoint: String) = write {
        ConfigStorage.requireMmkv().encode(KEY_ENDPOINT, endpoint.trim())
    }

    fun getModelId(): String = readString(KEY_MODEL_ID).trim()

    fun saveModelId(modelId: String) = write {
        ConfigStorage.requireMmkv().encode(KEY_MODEL_ID, modelId.trim())
    }

    /** Blank means automatic language detection. */
    fun getLanguageHint(): String = readString(KEY_LANGUAGE_HINT).trim()

    fun saveLanguageHint(languageHint: String) = write {
        ConfigStorage.requireMmkv().encode(KEY_LANGUAGE_HINT, languageHint.trim())
    }

    fun isAutoAnswerEnabled(): Boolean = readBoolean(KEY_AUTO_ANSWER, false)

    fun saveAutoAnswerEnabled(enabled: Boolean) = write {
        ConfigStorage.requireMmkv().encode(KEY_AUTO_ANSWER, enabled)
    }

    fun isQuestionModeEnabled(): Boolean = readBoolean(KEY_QUESTION_MODE, false)

    fun saveQuestionModeEnabled(enabled: Boolean) = write {
        ConfigStorage.requireMmkv().encode(KEY_QUESTION_MODE, enabled)
    }

    fun isSecureKeyStorageAvailable(): Boolean = ConfigStorage.getSecurePrefs() != null

    fun getApiKey(): String = securePrefs()?.getString(KEY_API_KEY, "").orEmpty()

    /**
     * Saves a secret only when EncryptedSharedPreferences is initialized.
     * There is intentionally no MMKV fallback for this key.
     */
    fun saveApiKey(apiKey: String) = write {
        val prefs = securePrefs()
            ?: throw IllegalStateException("安全存储不可用，ASR API Key 未保存")
        check(prefs.edit().putString(KEY_API_KEY, apiKey.trim()).commit()) {
            "ASR API Key 写入失败"
        }
    }

    /** Persists the detail page as one observable configuration revision. */
    fun saveSettings(
        endpoint: String,
        apiKey: String,
        modelId: String,
        languageHint: String,
        source: AudioSourceType,
        engineMode: AsrEngineMode,
        autoAnswerEnabled: Boolean,
        questionModeEnabled: Boolean,
        enabled: Boolean
    ) {
        val mmkv = ConfigStorage.requireMmkv()
        val prefs = securePrefs()
        if (prefs == null && apiKey.isNotBlank()) {
            throw IllegalStateException("安全存储不可用，ASR API Key 未保存")
        }
        if (prefs != null) {
            check(prefs.edit().putString(KEY_API_KEY, apiKey.trim()).commit()) {
                "ASR API Key 写入失败"
            }
        }
        mmkv.encode(KEY_ENDPOINT, endpoint.trim())
        mmkv.encode(KEY_MODEL_ID, modelId.trim())
        mmkv.encode(KEY_LANGUAGE_HINT, languageHint.trim())
        mmkv.encode(KEY_SOURCE, source.wireValue)
        mmkv.encode(KEY_ENGINE_MODE, engineMode.wireValue)
        mmkv.encode(KEY_AUTO_ANSWER, autoAnswerEnabled)
        mmkv.encode(KEY_QUESTION_MODE, questionModeEnabled)
        mmkv.encode(KEY_ENABLED, enabled)
        ConfigRevision.bump()
    }

    private fun securePrefs(): SharedPreferences? = ConfigStorage.getSecurePrefs()
}
