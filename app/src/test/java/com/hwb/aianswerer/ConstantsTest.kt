package com.hwb.aianswerer

import org.junit.Assert.*
import org.junit.Test

/**
 * Tests for pure (non-Android-dependent) constants in Constants.kt.
 * These are compile-time string/int constants that don't need safelyInvoke.
 */
class ConstantsTest {

    @Test
    fun 通知渠道常量不应为空() {
        assertTrue("NOTIFICATION_CHANNEL_ID should not be blank", Constants.NOTIFICATION_CHANNEL_ID.isNotBlank())
    }

    @Test
    fun 通知ID应为正数() {
        assertTrue("NOTIFICATION_ID should be positive", Constants.NOTIFICATION_ID > 0)
    }

    @Test
    fun Intent动作常量格式正确() {
        assertTrue(
            "ACTION_REFRESH_SETTINGS should start with package prefix",
            Constants.ACTION_REFRESH_SETTINGS.startsWith("com.hwb.aianswerer.")
        )
    }

    @Test
    fun NOTIFICATION_CHANNEL_ID应等于预期值() {
        assertEquals("ai_answerer_service_v2", Constants.NOTIFICATION_CHANNEL_ID)
    }

    @Test
    fun NOTIFICATION_ID应等于预期值() {
        assertEquals(1001, Constants.NOTIFICATION_ID)
    }

    @Test
    fun ACTION常量应等于预期值() {
        assertEquals("com.hwb.aianswerer.REFRESH_SETTINGS", Constants.ACTION_REFRESH_SETTINGS)
    }
}
