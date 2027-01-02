package com.hwb.aianswerer.config

import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class QuickModesMigrationTest {
    private val mmkv = mockk<MMKV>()
    private var storedModes = setOf(ConfigStorage.QUICK_MODE_VLM, ConfigStorage.QUICK_MODE_SEARCH)
    private var storedVersion = 1

    @Before
    fun setUp() {
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns mmkv
        every { mmkv.containsKey(ConfigStorage.KEY_QUICK_MODES) } returns true
        every { mmkv.decodeStringSet(ConfigStorage.KEY_QUICK_MODES, null) } answers { storedModes }
        every { mmkv.decodeInt(ConfigStorage.KEY_QUICK_MODES_VERSION, 0) } answers { storedVersion }
        every { mmkv.encode(ConfigStorage.KEY_QUICK_MODES, any<Set<String>>()) } answers {
            storedModes = secondArg()
            true
        }
        every { mmkv.encode(ConfigStorage.KEY_QUICK_MODES_VERSION, any<Int>()) } answers {
            storedVersion = secondArg()
            true
        }
    }

    @After
    fun tearDown() {
        unmockkObject(ConfigStorage)
    }

    @Test
    fun `version one users keep their choices and receive the single audio mode quick action`() {
        val before = storedModes

        val migrated = UIConfig.getQuickModes()

        assertEquals(before + ConfigStorage.QUICK_MODE_LISTEN, migrated)
        assertEquals(migrated, storedModes)
        assertEquals(ConfigStorage.QUICK_MODES_VERSION, storedVersion)
    }

    @Test
    fun `legacy audio_ask quick mode id is stripped when reading persisted modes`() {
        storedVersion = ConfigStorage.QUICK_MODES_VERSION
        storedModes = setOf(ConfigStorage.QUICK_MODE_VLM, ConfigStorage.QUICK_MODE_LISTEN, "audio_ask")

        val loaded = UIConfig.getQuickModes()

        assertEquals(setOf(ConfigStorage.QUICK_MODE_VLM, ConfigStorage.QUICK_MODE_LISTEN), loaded)
    }

    @Test
    fun `the migration version advances beyond the listen-only migration`() {
        assertTrue(ConfigStorage.QUICK_MODES_VERSION > 1)
        assertEquals(2, ConfigStorage.QUICK_MODES_VERSION)
    }
}
