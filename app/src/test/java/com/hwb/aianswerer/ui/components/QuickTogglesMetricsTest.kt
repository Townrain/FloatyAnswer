package com.hwb.aianswerer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickTogglesMetricsTest {

    @Test
    fun upToSixActionsKeepDefaultMetricsOn375dpPhone() {
        val m = resolveQuickToggleMetrics(actionCount = 6, maxPanelWidthDp = 311f)
        assertEquals(40f, m.buttonSizeDp, 0.01f)
        assertEquals(18f, m.iconSizeDp, 0.01f)
        assertEquals(6f, m.spacingDp, 0.01f)
    }

    @Test
    fun sevenActionsFitInside311dpBudgetWithoutClipping() {
        val m = resolveQuickToggleMetrics(actionCount = 7, maxPanelWidthDp = 311f)
        val totalWidth = 7 * m.buttonSizeDp + 6 * m.spacingDp + FWDims.quickPanelHPadding.value * 2f
        assertTrue("7 buttons should fit within 311dp, got $totalWidth", totalWidth <= 311f)
        assertTrue("button touch target should stay >= 34dp, got ${m.buttonSizeDp}", m.buttonSizeDp >= 34f)
    }

    @Test
    fun eightActionsFitInside311dpBudgetWithoutClipping() {
        val m = resolveQuickToggleMetrics(actionCount = 8, maxPanelWidthDp = 311f)
        val totalWidth = 8 * m.buttonSizeDp + 7 * m.spacingDp + FWDims.quickPanelHPadding.value * 2f
        assertTrue("8 buttons should fit within 311dp, got $totalWidth", totalWidth <= 311f)
        assertEquals(34f, m.buttonSizeDp, 0.01f)
    }

    @Test
    fun veryNarrowScreenNeverCrushesButtonBelowMinimumTouchTarget() {
        val m = resolveQuickToggleMetrics(actionCount = 8, maxPanelWidthDp = 240f)
        assertEquals(34f, m.buttonSizeDp, 0.01f)
        assertTrue(m.iconSizeDp >= 15f)
    }
}
