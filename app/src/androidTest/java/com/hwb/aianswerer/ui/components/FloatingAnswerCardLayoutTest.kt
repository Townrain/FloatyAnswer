package com.hwb.aianswerer.ui.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FloatingAnswerCardLayoutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun recordingCardKeepsHeaderAndFollowUpActionVisibleWhileBodyScrolls() {
        val answer = buildString {
            append("【答案】B\n")
            repeat(60) { line ->
                append("【解析】第 $line 行详细解释内容，用于验证答案卡正文可以独立滚动。\n")
            }
        }

        composeRule.setContent {
            Themed(LH) { theme ->
                RecordingResultCard(
                    t = theme,
                    answers = listOf(1 to answer),
                    onClose = {},
                    onCopyAnswer = {},
                    onSubmitFollowUp = {},
                    totalCount = 1,
                    maxHeightDp = 220.dp
                )
            }
        }

        val header = composeRule.activity.getString(R.string.recording_done_header, 1)
        composeRule.onNodeWithText(header).assertIsDisplayed()
        composeRule.onNodeWithText("继续追问").assertIsDisplayed()
        composeRule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        composeRule
            .onNodeWithText("第 59 行详细解释内容，用于验证答案卡正文可以独立滚动。")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText(header).assertIsDisplayed()
        composeRule.onNodeWithText("继续追问").assertIsDisplayed()
    }
}
