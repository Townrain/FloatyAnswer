package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.mutableIntStateOf
import org.junit.Assert.assertEquals
import org.junit.Test

class TabEntranceStateTest {

    private fun stateFor(tab: AppTab): TabEntranceState = TabEntranceState(
        itemCount = tab.entranceItemCount(),
        initialProgress = 0f,
        directionState = mutableIntStateOf(1)
    )

    @Test
    fun firstAnimatedBlockStartsAtZeroDelayAndTotalDurationHasNoIdleTail() {
        val home = stateFor(AppTab.HOME)
        // index 0 is reserved for the top bar; index 1 is the first block that actually animates.
        assertEquals(0, home.delayMillisAt(0))
        assertEquals(0, home.delayMillisAt(1))
        assertEquals(22, home.delayMillisAt(2))
        assertEquals(66, home.delayMillisAt(4))
        // 4 animated blocks: 190ms + 3 * 22ms stagger.
        assertEquals(256, home.totalDurationMillis)
    }

    @Test
    fun totalDurationsMatchEachPageAnimatedBlockCount() {
        assertEquals(212, stateFor(AppTab.MODELS).totalDurationMillis)
        assertEquals(278, stateFor(AppTab.ABOUT).totalDurationMillis)
        assertEquals(366, stateFor(AppTab.SETTINGS).totalDurationMillis)
    }
}
