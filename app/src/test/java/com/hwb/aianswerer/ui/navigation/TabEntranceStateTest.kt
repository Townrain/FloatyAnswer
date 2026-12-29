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
        assertEquals(88, home.delayMillisAt(5))
        assertEquals(110, home.delayMillisAt(6))
        // 6 animated blocks: 190ms + 5 * 22ms stagger.
        assertEquals(300, home.totalDurationMillis)
    }

    @Test
    fun totalDurationsMatchEachPageAnimatedBlockCount() {
        assertEquals(234, stateFor(AppTab.MODELS).totalDurationMillis)
        assertEquals(234, stateFor(AppTab.EXTENSIONS).totalDurationMillis)
        assertEquals(256, stateFor(AppTab.SETTINGS).totalDurationMillis)
    }
}
