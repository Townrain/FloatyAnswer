package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Test

class CollapsingTopBarStateTest {

    @Test
    fun subtitleLessPageTracksScrollOneToOneAcrossMinCollapseDistance() {
        var scroll by mutableIntStateOf(0)
        val state = CollapsingTopBarState(
            scrollOffset = { scroll },
            initialTopInsetPx = 80,
            initialCollapsedHeightPx = 156,
            initialFallbackLargeTitleHeightPx = 132, // ~44dp at 3x
            initialExpandedTitleLiftPx = 84,          // 28dp at 3x -> visibleExpansion = 48px (16dp)
            initialMinCollapseDistancePx = 108        // 36dp at 3x
        )

        assertEquals(48, state.visibleExpansionPx)
        assertEquals(108, state.collapseDistancePx)
        assertEquals(0f, state.collapsedFraction, 0f)
        assertEquals(0f, state.heightOffset, 0f)

        scroll = 27
        assertEquals(0.25f, state.collapsedFraction, 0.0001f)
        assertEquals(-27f, state.heightOffset, 0.001f)

        scroll = 54
        assertEquals(0.5f, state.collapsedFraction, 0.0001f)
        assertEquals(-54f, state.heightOffset, 0.001f)

        scroll = 200
        assertEquals(1f, state.collapsedFraction, 0.0001f)
        assertEquals(-108f, state.heightOffset, 0.001f)
    }

    @Test
    fun smallFontScaleWithZeroVisibleExpansionStillCollapsesSmoothly() {
        var scroll by mutableIntStateOf(0)
        val state = CollapsingTopBarState(
            scrollOffset = { scroll },
            initialTopInsetPx = 60,
            initialCollapsedHeightPx = 156,
            initialFallbackLargeTitleHeightPx = 72, // <= expandedTitleLiftPx
            initialExpandedTitleLiftPx = 84,
            initialMinCollapseDistancePx = 108
        )

        assertEquals(0, state.visibleExpansionPx)
        assertEquals(108, state.collapseDistancePx)
        assertEquals(0, state.remainingExpansionPx)

        scroll = 54
        assertEquals(0.5f, state.collapsedFraction, 0.0001f)
        assertEquals(-54f, state.heightOffset, 0.001f)

        scroll = 108
        assertEquals(1f, state.collapsedFraction, 0.0001f)
        assertEquals(-108f, state.heightOffset, 0.001f)
    }

    @Test
    fun remainingExpansionShrinksOneToOneAndClampsAtZero() {
        var scroll by mutableIntStateOf(0)
        val state = CollapsingTopBarState(
            scrollOffset = { scroll },
            initialTopInsetPx = 80,
            initialCollapsedHeightPx = 156,
            initialFallbackLargeTitleHeightPx = 132,
            initialExpandedTitleLiftPx = 84,
            initialMinCollapseDistancePx = 108
        )

        assertEquals(48, state.remainingExpansionPx)
        scroll = 20
        assertEquals(28, state.remainingExpansionPx)
        scroll = 48
        assertEquals(0, state.remainingExpansionPx)
        scroll = 90
        assertEquals(0, state.remainingExpansionPx)
    }

    @Test
    fun tallLargeTitleUsesFullVisibleExpansionDistance() {
        var scroll by mutableIntStateOf(0)
        val state = CollapsingTopBarState(
            scrollOffset = { scroll },
            initialTopInsetPx = 80,
            initialCollapsedHeightPx = 156,
            initialFallbackLargeTitleHeightPx = 240,
            initialExpandedTitleLiftPx = 84,
            initialMinCollapseDistancePx = 108
        )

        assertEquals(156, state.visibleExpansionPx)
        assertEquals(156, state.collapseDistancePx)
        scroll = 78
        assertEquals(0.5f, state.collapsedFraction, 0.0001f)
        assertEquals(-78f, state.heightOffset, 0.001f)
    }
}
