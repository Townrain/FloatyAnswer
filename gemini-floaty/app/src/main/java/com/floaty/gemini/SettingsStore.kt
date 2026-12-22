package com.floaty.gemini

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists user settings. The Gemini API key is encrypted with an AES-256-GCM key that
 * lives in the Android Keystore, so it never sits in plain text on disk.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, null)?.let { decrypt(it) }.orEmpty()
        set(value) {
            val trimmed = value.trim()
            prefs.edit().apply {
                if (trimmed.isEmpty()) remove(KEY_API_KEY) else putString(KEY_API_KEY, encrypt(trimmed))
            }.apply()
        }

    var model: String
        get() = prefs.getString(KEY_MODEL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL
        set(value) = prefs.edit()
            .putString(KEY_MODEL, GeminiApiClient.normalizeModelId(value).ifEmpty { DEFAULT_MODEL })
            .apply()

    var prompt: String
        get() = prefs.getString(KEY_PROMPT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_PROMPT
        set(value) = prefs.edit().putString(KEY_PROMPT, value.trim().ifEmpty { DEFAULT_PROMPT }).apply()

    /** When true, tapping the bubble opens the draw-to-select screen instead of sending the whole screen. */
    var drawToSelect: Boolean
        get() = prefs.getBoolean(KEY_DRAW_TO_SELECT, true)
        set(value) = prefs.edit().putBoolean(KEY_DRAW_TO_SELECT, value).apply()

    var bubbleX: Int
        get() = prefs.getInt(KEY_BUBBLE_X, 0)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_X, value).apply()

    var bubbleY: Int
        get() = prefs.getInt(KEY_BUBBLE_Y, 300)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_Y, value).apply()

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = try {
        val combined = Base64.decode(stored, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val payload = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(payload), Charsets.UTF_8)
    } catch (e: Exception) {
        // Keystore key was lost (e.g. app data restored to a new device): drop the unreadable value.
        prefs.edit().remove(KEY_API_KEY).apply()
        null
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        const val DEFAULT_PROMPT =
            "You are a helpful assistant. Look at this screenshot. If it contains a question " +
                "(multiple choice, fill-in-the-blank, math, or open-ended), give the correct answer " +
                "first, then a short explanation. Otherwise, briefly describe what is on screen and " +
                "answer anything the user is likely asking about it."

        private const val PREFS_NAME = "floaty_gemini_settings"
        private const val KEY_API_KEY = "api_key_enc"
        private const val KEY_MODEL = "model"
        private const val KEY_PROMPT = "prompt"
        private const val KEY_DRAW_TO_SELECT = "draw_to_select"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "floaty_gemini_api_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
    }
}
