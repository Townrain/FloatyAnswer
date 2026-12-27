package com.hwb.aianswerer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingCopyPlannerTest {

    @Test
    fun `no failure keeps sorted non-blank answers`() {
        val plan = planRecordingAutoCopy(
            copyTexts = listOf(2 to "B", 1 to "A", 3 to "  "),
            failed = 0,
            skipped = 1
        )
        assertFalse(plan.paused)
        assertEquals("A\nB", plan.copyText)
        assertTrue(plan.missingQuestionNumbers.isEmpty())
    }

    @Test
    fun `middle failure pauses copy and reports missing number`() {
        val plan = planRecordingAutoCopy(
            copyTexts = listOf(1 to "A", 3 to "C"),
            failed = 1,
            skipped = 0
        )
        assertTrue(plan.paused)
        assertEquals("", plan.copyText)
        assertEquals(listOf(2), plan.missingQuestionNumbers)
    }

    @Test
    fun `first failure pauses copy and reports missing number`() {
        val plan = planRecordingAutoCopy(
            copyTexts = listOf(2 to "B", 3 to "C"),
            failed = 1,
            skipped = 0
        )
        assertTrue(plan.paused)
        assertEquals(listOf(1), plan.missingQuestionNumbers)
    }

    @Test
    fun `last failure still pauses without claiming success`() {
        val plan = planRecordingAutoCopy(
            copyTexts = listOf(1 to "A", 2 to "B"),
            failed = 1,
            skipped = 0
        )
        assertTrue(plan.paused)
        assertEquals("", plan.copyText)
        assertTrue(plan.missingQuestionNumbers.isEmpty())
    }

    @Test
    fun `skipped duplicate is not reported as a missing failed question`() {
        val plan = planRecordingAutoCopy(
            copyTexts = listOf(1 to "A", 3 to "C"),
            failed = 1,
            skipped = 1
        )
        assertTrue(plan.paused)
        assertTrue(plan.missingQuestionNumbers.isEmpty())
    }
}
