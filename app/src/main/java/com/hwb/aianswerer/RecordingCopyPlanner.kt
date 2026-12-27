package com.hwb.aianswerer

/** Result of deciding whether recording results can be safely auto-copied. */
internal data class RecordingAutoCopyPlan(
    val copyText: String,
    val paused: Boolean,
    val missingQuestionNumbers: List<Int>
)

/**
 * Build the final recording clipboard text without losing positional alignment.
 *
 * - No failed captures: pure answers are sorted by question index and joined by newline.
 * - Any failed capture: auto-copy is paused. Continuing with only successful answers would
 *   shift later answers onto the wrong question when pasted line by line.
 *   Missing numbers are reported only when there were no skipped duplicates, because a
 *   skipped duplicate is intentionally absent from the answer list and is not a failure.
 */
internal fun planRecordingAutoCopy(
    copyTexts: List<Pair<Int, String>>,
    failed: Int,
    skipped: Int
): RecordingAutoCopyPlan {
    val sorted = copyTexts.sortedBy { it.first }
    if (failed <= 0) {
        return RecordingAutoCopyPlan(
            copyText = sorted.map { it.second }.filter { it.isNotBlank() }.joinToString("\n"),
            paused = false,
            missingQuestionNumbers = emptyList()
        )
    }
    val present = sorted.map { it.first }.filter { it > 0 }.toSet()
    val maxQuestion = present.maxOrNull() ?: 0
    val missing = if (skipped == 0) {
        (1..maxQuestion).filter { it !in present }
    } else {
        emptyList()
    }
    return RecordingAutoCopyPlan(copyText = "", paused = true, missingQuestionNumbers = missing)
}
