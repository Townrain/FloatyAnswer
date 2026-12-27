package com.hwb.aianswerer.config

import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 不依赖 Android/MMKV 运行时，用 mock 的 MMKV 真正验证自动复制开关的默认值与持久化调用。
 */
class AutoCopyConfigTest {

    private lateinit var mmkv: MMKV
    private var storedValue: Boolean? = null

    @Before
    fun setUp() {
        mmkv = mockk(relaxed = true)
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns mmkv
        every { mmkv.encode(ConfigStorage.KEY_AUTO_COPY, any<Boolean>()) } answers {
            storedValue = secondArg()
            true
        }
        every { mmkv.decodeBool(ConfigStorage.KEY_AUTO_COPY, any()) } answers {
            storedValue ?: secondArg()
        }
    }

    @After
    fun tearDown() {
        unmockkObject(ConfigStorage)
    }

    @Test
    fun `自动复制默认关闭`() {
        assertFalse(CaptureConfig.getAutoCopy())
    }

    @Test
    fun `自动复制保存后读取应一致`() {
        CaptureConfig.saveAutoCopy(true)
        assertTrue(CaptureConfig.getAutoCopy())

        CaptureConfig.saveAutoCopy(false)
        assertFalse(CaptureConfig.getAutoCopy())
    }
}
