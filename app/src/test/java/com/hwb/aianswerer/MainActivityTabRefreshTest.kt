package com.hwb.aianswerer

import com.hwb.aianswerer.ui.navigation.AppTab
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2-5：从「设置」切到其他底部标签时，若悬浮窗正在运行必须通知其重读设置；
 * 其余切换（非设置页出发 / 未运行 / 仍停留在设置）不应触发广播。
 */
class MainActivityTabRefreshTest {

    @Test
    fun `leaving settings while floating window is running triggers refresh`() {
        assertTrue(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.SETTINGS, AppTab.HOME))
        assertTrue(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.SETTINGS, AppTab.MODELS))
        assertTrue(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.SETTINGS, AppTab.EXTENSIONS))
    }

    @Test
    fun `leaving settings while floating window is stopped does not refresh`() {
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(false, AppTab.SETTINGS, AppTab.HOME))
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(false, AppTab.SETTINGS, AppTab.MODELS))
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(false, AppTab.SETTINGS, AppTab.EXTENSIONS))
    }

    @Test
    fun `switching between non settings tabs does not refresh`() {
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.HOME, AppTab.MODELS))
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.MODELS, AppTab.EXTENSIONS))
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.HOME, AppTab.EXTENSIONS))
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.EXTENSIONS, AppTab.HOME))
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.MODELS, AppTab.SETTINGS))
    }

    @Test
    fun `reselecting the settings tab does not refresh`() {
        assertFalse(shouldNotifyFloatingWindowOnTabSwitch(true, AppTab.SETTINGS, AppTab.SETTINGS))
    }
}
