package com.hwb.aianswerer.config

import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 不依赖 Android/MMKV 运行时，使用 mock 的 MMKV 验证预测性返回动画开关的默认值、
 * 读写一致性以及通过 AppConfig 写入时推进 ConfigRevision。
 */
class PredictiveBackConfigTest {

    private lateinit var mmkv: MMKV
    private var storedValue: Boolean? = null

    @Before
    fun setUp() {
        mmkv = mockk(relaxed = true)
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns mmkv
        every { mmkv.encode(ConfigStorage.KEY_PREDICTIVE_BACK_ANIMATION, any<Boolean>()) } answers {
            storedValue = secondArg()
            true
        }
        every { mmkv.decodeBool(ConfigStorage.KEY_PREDICTIVE_BACK_ANIMATION, any()) } answers {
            storedValue ?: secondArg()
        }
    }

    @After
    fun tearDown() {
        unmockkObject(ConfigStorage)
    }

    @Test
    fun `predictive back animation defaults to enabled`() {
        assertTrue(UIConfig.isPredictiveBackAnimationEnabled())
        assertTrue(AppConfig.isPredictiveBackAnimationEnabled())
    }

    @Test
    fun `UIConfig predictive back animation persists false and true`() {
        UIConfig.savePredictiveBackAnimation(false)
        assertFalse(UIConfig.isPredictiveBackAnimationEnabled())

        UIConfig.savePredictiveBackAnimation(true)
        assertTrue(UIConfig.isPredictiveBackAnimationEnabled())
    }

    @Test
    fun `AppConfig predictive back animation write updates value and bumps ConfigRevision`() {
        val revisionBefore = ConfigRevision.current
        AppConfig.savePredictiveBackAnimation(false)
        assertFalse(AppConfig.isPredictiveBackAnimationEnabled())
        assertEquals(revisionBefore + 1, ConfigRevision.current)

        AppConfig.savePredictiveBackAnimation(true)
        assertTrue(AppConfig.isPredictiveBackAnimationEnabled())
        assertEquals(revisionBefore + 2, ConfigRevision.current)
    }
}
