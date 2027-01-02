package com.hwb.aianswerer.config

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.tencent.mmkv.MMKV

/**
 * Shared MMKV + EncryptedSharedPreferences instances used by all domain configs.
 */
internal object ConfigStorage {

    // MMKV存储键名
    internal const val KEY_API_URL = "api_url"
    internal const val KEY_API_KEY = "api_key"
    internal const val KEY_MODEL_NAME = "model_name"
    internal const val KEY_LLM_PROVIDER_ID = "llm_provider_id"
    internal const val KEY_VLM_PROVIDER_ID = "vlm_provider_id"
    internal const val KEY_LANGUAGE = "language"
    internal const val KEY_AUTO_COPY = "auto_copy"
    internal const val KEY_QUESTION_TYPES = "question_types"
    internal const val KEY_IS_FIRST_LAUNCH = "is_first_launch"
    internal const val KEY_CROP_MODE = "crop_mode"
    internal const val KEY_SHOW_ANSWER_CARD_QUESTION = "show_answer_card_question"
    internal const val KEY_SHOW_ANSWER_CARD_OPTIONS = "show_answer_card_options"
    internal const val KEY_FLOAT_BUTTON_SIZE = "float_button_size"
    internal const val KEY_FLOAT_BUTTON_ALPHA = "float_button_alpha"
    internal const val KEY_FLOAT_CARD_ALPHA = "float_card_alpha"
    internal const val KEY_FLOAT_ICON_SCALE = "float_icon_scale"
    internal const val KEY_CUSTOM_SYSTEM_PROMPT = "custom_system_prompt"
    internal const val KEY_CUSTOM_VLM_PROMPT = "custom_vlm_prompt"
    internal const val KEY_VISION_ENABLED = "vision_enabled"
    internal const val KEY_VISION_PROVIDER_ID = "vision_provider_id"
    internal const val KEY_VISION_BASE_URL = "vision_base_url"
    internal const val KEY_VISION_API_KEY = "vision_api_key"
    internal const val KEY_VISION_MODEL_NAME = "vision_model_name"
    internal const val KEY_VISION_TEMPERATURE = "vision_temperature"
    internal const val KEY_VISION_MAX_TOKENS = "vision_max_tokens"
    internal const val KEY_VISION_JSON_MODE = "vision_json_mode"
    internal const val KEY_DARK_MODE = "dark_mode"
    internal const val KEY_PARALLEL_MODE = "parallel_mode"
    internal const val KEY_MAX_CONCURRENCY = "max_concurrency"
    internal const val KEY_LLM_TEMPERATURE = "llm_temperature"
    internal const val KEY_REASONING_EFFORT = "reasoning_effort"
    internal const val KEY_REASONING_EFFORT_LEVEL = "reasoning_effort_level"
    internal const val KEY_QUICK_MODES = "quick_modes"
    internal const val KEY_QUICK_MODES_VERSION = "quick_modes_version"
    internal const val KEY_CAPTURE_MODE = "capture_mode"
    internal const val KEY_CAPTURE_CHANNEL = "capture_channel"
    // 旧版本分别保存两个开关，仅在没有新配置时读取。
    internal const val KEY_SHIZUKU_MODE = "shizuku_mode"
    internal const val KEY_ROOT_CAPTURE_MODE = "root_capture_mode"
    internal const val KEY_SHIZUKU_FORCE_VISION = "shizuku_force_vision"
    internal const val KEY_STEALTH_MODE = "stealth_mode"
    internal const val KEY_STEALTH_SELF_TEST_CACHE = "stealth_self_test_cache"
    internal const val KEY_AUTO_EXPAND_ANSWER = "auto_expand_answer"
    internal const val KEY_WEB_SEARCH_PROVIDER = "web_search_provider"
    internal const val KEY_OUTPUT_LANGUAGE = "output_language"
    internal const val KEY_QUICK_BUTTON_LAYOUT = "quick_button_layout"
    internal const val KEY_THEME_PRESET = "theme_preset"
    internal const val KEY_LONG_PRESS_DURATION = "long_press_duration"
    internal const val KEY_DEBUG_LOG = "debug_log"
    internal const val KEY_PREDICTIVE_BACK_ANIMATION = "predictive_back_animation"
    internal const val KEY_BANK_MODE = "bank_mode"
    internal const val KEY_BANK_EXACT_THRESHOLD = "bank_exact_threshold"
    internal const val KEY_BANK_CANDIDATE_THRESHOLD = "bank_candidate_threshold"
    internal const val KEY_BANK_RAG_ENABLED = "bank_rag_enabled"
    internal const val KEY_BANK_RAG_PROVIDER_ID = "bank_rag_provider_id"
    internal const val KEY_BANK_RAG_MODEL_ID = "bank_rag_model_id"

    // 语言代码常量 — OCR 支持的语言（zh/en/ja/fr/de/es/pt/ko 本地 OCR，ru/ar 需 VLM）
    internal const val LANGUAGE_ZH = "zh"
    internal const val LANGUAGE_EN = "en"
    internal const val LANGUAGE_JA = "ja"
    internal const val LANGUAGE_FR = "fr"
    internal const val LANGUAGE_DE = "de"
    internal const val LANGUAGE_ES = "es"
    internal const val LANGUAGE_PT = "pt"
    internal const val LANGUAGE_KO = "ko"
    internal const val LANGUAGE_RU = "ru"
    internal const val LANGUAGE_AR = "ar"
    internal const val LANGUAGE_OTHER = "other"
    internal const val LANGUAGE_SYSTEM = "system"

    // 截图识别模式常量
    internal const val CROP_MODE_FULL = "full"           // 全屏
    internal const val CROP_MODE_EACH = "each"           // 部分识别（每次）
    internal const val CROP_MODE_ONCE = "once"           // 部分识别（单次）

    // 采集模式常量
    internal const val CAPTURE_MODE_SCREENSHOT = "screenshot"  // 截图 + OCR/VLM
    internal const val CAPTURE_MODE_ACCESSIBILITY = "accessibility"  // 无障碍读取屏幕

    // 快捷按钮布局模式常量
    internal const val QUICK_BUTTON_LAYOUT_ARC = "arc"           // 半圆弧形排列
    internal const val QUICK_BUTTON_LAYOUT_HORIZONTAL = "horizontal"  // 横向排列

    // 默认主题预设 ID（与 ui.theme.ThemePresets.LIQUID_GLASS 共享单一真源，避免 config 反向依赖 ui）
    internal const val DEFAULT_THEME_PRESET = "liquid_glass"

    // 深度思考强度档位（5 档）
    internal const val REASONING_OFF = "off"
    internal const val REASONING_LOW = "low"
    internal const val REASONING_MEDIUM = "medium"
    internal const val REASONING_HIGH = "high"
    internal const val REASONING_MAX = "max"
    internal val REASONING_LEVELS = listOf(
        REASONING_OFF, REASONING_LOW, REASONING_MEDIUM, REASONING_HIGH, REASONING_MAX
    )

    // 长按悬浮球快捷面板（Window B）可定制项 ID
    internal const val QUICK_MODE_VLM = "vlm"
    internal const val QUICK_MODE_SEARCH = "search"
    internal const val QUICK_MODE_THINKING = "thinking"
    internal const val QUICK_MODE_RECORD = "record"
    internal const val QUICK_MODE_MULTI_IMAGE = "multi_image"
    internal const val QUICK_MODE_FORCE_SHOT = "force_shot"
    internal const val QUICK_MODE_LISTEN = "listen"
    internal const val QUICK_MODE_AUDIO_ASK = "audio_ask"
    /** Increment when a new default quick action must be merged into persisted user lists. */
    internal const val QUICK_MODES_VERSION = 2
    internal val DEFAULT_QUICK_MODES = linkedSetOf(
        QUICK_MODE_VLM,
        QUICK_MODE_SEARCH,
        QUICK_MODE_THINKING,
        QUICK_MODE_RECORD,
        QUICK_MODE_MULTI_IMAGE,
        QUICK_MODE_FORCE_SHOT,
        QUICK_MODE_LISTEN,
        QUICK_MODE_AUDIO_ASK
    )

    private var mmkv: MMKV? = null
    private var securePrefs: SharedPreferences? = null

    internal fun isInitialized(): Boolean = mmkv != null

    /**
     * 安全获取MMKV实例，未初始化时抛出明确异常
     */
    internal fun requireMmkv(): MMKV {
        return mmkv ?: throw IllegalStateException("AppConfig.init() must be called before accessing MMKV")
    }

    internal fun getSecurePrefs(): SharedPreferences? = securePrefs

    /**
     * 初始化MMKV（在attachBaseContext中调用）
     */
    fun init(context: Context) {
        MMKV.initialize(context)
        mmkv = MMKV.defaultMMKV()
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
                "ai_answerer_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )

            // 迁移旧的明文API Key到加密存储
            migrateApiKeyIfNeeded()
        } catch (e: Exception) {
            securePrefs = null
            android.util.Log.w("AppConfig", "EncryptedSharedPreferences初始化失败，API密钥将以明文形式存储在MMKV中", e)
        }
    }

    /**
     * 将旧的明文API Key（LLM + 视觉模型）迁移到加密存储
     */
    private fun migrateApiKeyIfNeeded() {
        val prefs = securePrefs ?: return
        val mmkvInstance = requireMmkv()
        listOf(KEY_API_KEY, KEY_VISION_API_KEY).forEach { key ->
            val mmkvKey = mmkvInstance.decodeString(key, null)
            if (!mmkvKey.isNullOrEmpty() && prefs.getString(key, null).isNullOrEmpty()) {
                prefs.edit().putString(key, mmkvKey).apply()
                mmkvInstance.removeValueForKey(key)
            }
        }
    }
}
