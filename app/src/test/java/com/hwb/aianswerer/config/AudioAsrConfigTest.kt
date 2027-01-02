package com.hwb.aianswerer.config

import android.content.SharedPreferences
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.models.AudioSourceType
import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudioAsrConfigTest {
    private lateinit var mmkv: MMKV
    private lateinit var securePrefs: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private val mmkvValues = mutableMapOf<String, Any>()
    private val secureValues = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mmkvValues.clear()
        secureValues.clear()
        mmkv = mockk()
        securePrefs = mockk()
        editor = mockk()

        mockkObject(ConfigStorage)
        every { ConfigStorage.isInitialized() } returns true
        every { ConfigStorage.requireMmkv() } returns mmkv
        every { ConfigStorage.getSecurePrefs() } returns securePrefs
        every { mmkv.decodeString(any(), any()) } answers {
            mmkvValues[firstArg()] as? String ?: secondArg()
        }
        every { mmkv.decodeBool(any(), any()) } answers {
            mmkvValues[firstArg()] as? Boolean ?: secondArg()
        }
        every { mmkv.encode(any(), any<String>()) } answers {
            mmkvValues[firstArg()] = secondArg<String>()
            true
        }
        every { mmkv.encode(any(), any<Boolean>()) } answers {
            mmkvValues[firstArg()] = secondArg<Boolean>()
            true
        }
        every { securePrefs.getString(any(), any()) } answers {
            secureValues[firstArg()] ?: secondArg()
        }
        every { securePrefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            secureValues[firstArg()] = secondArg<String>()
            editor
        }
        every { editor.apply() } returns Unit
        every { editor.commit() } returns true
    }

    @After
    fun tearDown() {
        unmockkObject(ConfigStorage)
    }

    @Test
    fun `defaults are safe and enum wire values fall back`() {
        assertFalse(AudioAsrConfig.isEnabled())
        assertEquals(AudioSourceType.PLAYBACK_CAPTURE, AudioAsrConfig.getSourceType())
        assertEquals(AsrEngineMode.CLOUD_OPENAI, AudioAsrConfig.getEngineMode())
        assertEquals("", AudioAsrConfig.getEndpoint())
        assertEquals("", AudioAsrConfig.getLanguageHint())
        assertFalse(AudioAsrConfig.isAutoAnswerEnabled())
        assertFalse(AudioAsrConfig.isQuestionModeEnabled())
        mmkvValues["audio_asr_source"] = "invalid"
        mmkvValues["audio_asr_engine_mode"] = "invalid"
        assertEquals(AudioSourceType.PLAYBACK_CAPTURE, AudioAsrConfig.getSourceType())
        assertEquals(AsrEngineMode.CLOUD_OPENAI, AudioAsrConfig.getEngineMode())
    }

    @Test
    fun `settings round trip through MMKV and normalize text`() {
        AudioAsrConfig.saveEnabled(true)
        AudioAsrConfig.saveSourceType(AudioSourceType.MICROPHONE)
        AudioAsrConfig.saveEngineMode(AsrEngineMode.LOCAL_SHERPA)
        AudioAsrConfig.saveEndpoint("  http://127.0.0.1:8080/v1  ")
        AudioAsrConfig.saveModelId("  tiny-en  ")
        AudioAsrConfig.saveLanguageHint("  en  ")
        AudioAsrConfig.saveAutoAnswerEnabled(true)
        AudioAsrConfig.saveQuestionModeEnabled(true)

        assertTrue(AudioAsrConfig.isEnabled())
        assertEquals(AudioSourceType.MICROPHONE, AudioAsrConfig.getSourceType())
        assertEquals(AsrEngineMode.LOCAL_SHERPA, AudioAsrConfig.getEngineMode())
        assertEquals("http://127.0.0.1:8080/v1", AudioAsrConfig.getEndpoint())
        assertEquals("tiny-en", AudioAsrConfig.getModelId())
        assertEquals("en", AudioAsrConfig.getLanguageHint())
        assertTrue(AudioAsrConfig.isAutoAnswerEnabled())
        assertTrue(AudioAsrConfig.isQuestionModeEnabled())
    }

    @Test
    fun `API key is stored only in secure preferences`() {
        AudioAsrConfig.saveApiKey("  secret-value  ")

        assertEquals("secret-value", AudioAsrConfig.getApiKey())
        assertTrue(AudioAsrConfig.isSecureKeyStorageAvailable())
        assertFalse(mmkvValues.containsValue("secret-value"))
        verify(exactly = 1) { editor.putString("audio_asr_api_key", "secret-value") }
    }

    @Test
    fun `API key save fails closed when encrypted preferences are unavailable`() {
        every { ConfigStorage.getSecurePrefs() } returns null
        val revisionBefore = ConfigRevision.current

        assertThrows(IllegalStateException::class.java) {
            AudioAsrConfig.saveApiKey("secret-value")
        }

        assertEquals(revisionBefore, ConfigRevision.current)
        assertFalse(mmkvValues.containsValue("secret-value"))
        verify(exactly = 0) { mmkv.encode("audio_asr_api_key", any<String>()) }
    }

    @Test
    fun `AppConfig facade advances revision once per setting write`() {
        val revisionBefore = ConfigRevision.current

        AppConfig.saveAsrEndpoint("http://127.0.0.1:8080/v1")

        assertEquals(revisionBefore + 1, ConfigRevision.current)
        assertEquals("http://127.0.0.1:8080/v1", AppConfig.getAsrEndpoint())
    }

    @Test
    fun `saving ASR detail settings advances revision once`() {
        val revisionBefore = ConfigRevision.current

        AppConfig.saveAsrSettings(
            endpoint = " http://localhost/v1 ",
            apiKey = " key ",
            modelId = " whisper ",
            languageHint = " en ",
            source = AudioSourceType.MICROPHONE,
            engineMode = AsrEngineMode.CLOUD_OPENAI,
            autoAnswerEnabled = true,
            questionModeEnabled = false,
            enabled = true
        )

        assertEquals(revisionBefore + 1, ConfigRevision.current)
        assertEquals("http://localhost/v1", AppConfig.getAsrEndpoint())
        assertEquals("key", AudioAsrConfig.getApiKey())
        assertEquals("whisper", AppConfig.getAsrModelId())
        assertEquals("en", AppConfig.getAsrLanguageHint())
        assertEquals(AudioSourceType.MICROPHONE, AppConfig.getAudioSourceType())
        assertTrue(AppConfig.isAudioAsrEnabled())
    }
}
