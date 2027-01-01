package com.hwb.aianswerer.config

import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CaptureChannelTest {
    private val storage = mockk<MMKV>()
    private var channel: String? = null
    private var oldRoot = false
    private var oldShizuku = false

    @Before fun setUp() {
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns storage
        every { storage.decodeString(ConfigStorage.KEY_CAPTURE_CHANNEL, null) } answers { channel }
        every { storage.decodeBool(ConfigStorage.KEY_SHIZUKU_MODE, false) } answers { oldShizuku }
        every { storage.decodeBool(ConfigStorage.KEY_ROOT_CAPTURE_MODE, false) } answers { oldRoot }
        every { storage.encode(ConfigStorage.KEY_CAPTURE_CHANNEL, any<String>()) } answers {
            channel = secondArg()
            true
        }
    }

    @After fun tearDown() = unmockkObject(ConfigStorage)

    @Test fun `empty preferences do not opt into a privileged channel`() {
        assertEquals(CaptureChannel.STANDARD, AppConfig.getCaptureChannel())
        assertFalse(AppConfig.isRootCaptureModeEnabled())
        assertFalse(AppConfig.isShizukuModeEnabled())
    }

    @Test fun `legacy single choice is preserved and conflicting flags never request root`() {
        oldRoot = true
        assertEquals(CaptureChannel.ROOT, AppConfig.getCaptureChannel())
        oldShizuku = true
        assertEquals(CaptureChannel.SHIZUKU, AppConfig.getCaptureChannel())
        assertTrue(AppConfig.isShizukuModeEnabled())
        assertFalse(AppConfig.isRootCaptureModeEnabled())
        oldRoot = false
        assertEquals(CaptureChannel.SHIZUKU, AppConfig.getCaptureChannel())
    }

    @Test fun `single write overrides legacy values in both directions`() {
        oldRoot = true
        oldShizuku = true
        AppConfig.saveRootCaptureMode(true)
        assertTrue(AppConfig.isRootCaptureModeEnabled())
        assertFalse(AppConfig.isShizukuModeEnabled())
        AppConfig.saveShizukuMode(true)
        assertTrue(AppConfig.isShizukuModeEnabled())
        assertFalse(AppConfig.isRootCaptureModeEnabled())
        AppConfig.saveRootCaptureMode(false)
        assertTrue(AppConfig.isShizukuModeEnabled())
        AppConfig.saveShizukuMode(false)
        assertEquals(CaptureChannel.STANDARD, AppConfig.getCaptureChannel())
        verify(exactly = 3) { storage.encode(ConfigStorage.KEY_CAPTURE_CHANNEL, any<String>()) }
    }

    @Test fun `invalid new setting does not revive old root selection`() {
        oldRoot = true
        channel = "unknown"
        assertEquals(CaptureChannel.STANDARD, AppConfig.getCaptureChannel())
    }
}
