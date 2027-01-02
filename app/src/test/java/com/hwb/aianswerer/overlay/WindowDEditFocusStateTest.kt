package com.hwb.aianswerer.overlay

import com.hwb.aianswerer.overlay.WindowDEditTarget.AUDIO_TRANSCRIPT
import com.hwb.aianswerer.overlay.WindowDEditTarget.FOLLOW_UP
import com.hwb.aianswerer.overlay.WindowDEditTarget.NONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowDEditFocusStateTest {
    @Test
    fun `late blur from either field cannot release its replacement`() {
        val focus = WindowDEditFocusState()

        focus.activate(FOLLOW_UP)
        focus.activate(AUDIO_TRANSCRIPT)
        assertFalse(focus.releaseIfCurrent(FOLLOW_UP))
        assertEquals(AUDIO_TRANSCRIPT, focus.activeTarget)

        focus.activate(FOLLOW_UP)
        assertFalse(focus.releaseIfCurrent(AUDIO_TRANSCRIPT))
        assertEquals(FOLLOW_UP, focus.activeTarget)
    }

    @Test
    fun `last field leaving edit mode and window teardown both clear focus ownership`() {
        val focus = WindowDEditFocusState()

        focus.activate(AUDIO_TRANSCRIPT)
        assertTrue(focus.releaseIfCurrent(AUDIO_TRANSCRIPT))
        assertEquals(NONE, focus.activeTarget)

        focus.activate(FOLLOW_UP)
        focus.clear()
        assertFalse(focus.releaseIfCurrent(FOLLOW_UP))
        assertEquals(NONE, focus.activeTarget)
    }
}
