package com.hwb.aianswerer.bank

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.pages.extensions.BankImportPage
import com.hwb.aianswerer.ui.pages.extensions.BankImportStartButton
import com.hwb.aianswerer.ui.pages.extensions.BlankAnswersFieldSelector
import com.hwb.aianswerer.ui.pages.extensions.LocalBankDetailPage
import com.hwb.aianswerer.ui.pages.extensions.canStartBankImport
import com.hwb.aianswerer.ui.theme.LH
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream

@RunWith(AndroidJUnit4::class)
class LocalBankPagesComposeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var helper: BankDatabaseHelper
    private lateinit var repository: BankRepository

    @Before
    fun setUp() {
        val context = composeRule.activity
        context.deleteDatabase(TEST_DB_NAME)
        helper = BankDatabaseHelper(context, TEST_DB_NAME)
        repository = BankRepository(helper) {}
    }

    @After
    fun tearDown() {
        helper.close()
        composeRule.activity.deleteDatabase(TEST_DB_NAME)
    }

    @Test
    fun importPageShowsLocalizedEntryAndFileSelectionAction() {
        composeRule.setContent {
            MaterialTheme {
                BankImportPage(
                    t = LH,
                    onBack = {},
                    onOpenBankDetail = {},
                    repositoryProvider = { repository }
                )
            }
        }

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_import_title))
            .assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_import_choose_file))
            .assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_import_step_choose_file))
            .assertIsDisplayed()
    }

    @Test
    fun importPageSupportsManualBlankFieldMappingWithoutCollapsingAndCommitsToRepository() {
        val csvBytes = "题目,答案,填空答案\nHTTP 默认端口是____,旧占位,80|80端口\n".toByteArray(Charsets.UTF_8)
        val fakeUri = Uri.parse("content://test/blanks.csv")
        var openedBankId: String? = null

        composeRule.setContent {
            MaterialTheme {
                BankImportPage(
                    t = LH,
                    onBack = {},
                    onOpenBankDetail = { openedBankId = it },
                    repositoryProvider = { repository },
                    initialImportFile = fakeUri to "blanks.csv",
                    streamOpener = { ByteArrayInputStream(csvBytes) }
                )
            }
        }

        val editMappingLabel = composeRule.activity.getString(R.string.bank_import_edit_mapping)
        val hideMappingLabel = composeRule.activity.getString(R.string.bank_import_hide_mapping)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(editMappingLabel).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(editMappingLabel).performScrollTo().performClick()

        // Toggle off auto-detected 答案 column inside answer row; editor must remain expanded
        composeRule.onAllNodesWithText("答案")[1].performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(hideMappingLabel).assertIsDisplayed()

        val blankTypeLabel = composeRule.activity.getString(R.string.bank_question_type_blank)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(blankTypeLabel).fetchSemanticsNodes().isNotEmpty()
        }

        val startLabel = composeRule.activity.getString(R.string.bank_import_start)
        composeRule.onNodeWithText(startLabel).performScrollTo().assertIsEnabled().performClick()

        val viewBankLabel = composeRule.activity.getString(R.string.bank_import_view_bank)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(viewBankLabel).fetchSemanticsNodes().isNotEmpty()
        }
        val banks = repository.listBanks()
        assertEquals(1, banks.size)
        val questions = repository.getQuestionsPage(banks.single().id)
        assertEquals(1, questions.size)
        assertEquals(QuestionType.BLANK, questions.single().questionType)
        assertEquals(listOf(listOf("80", "80端口")), questions.single().blankAnswers)

        composeRule.onNodeWithText(viewBankLabel).performScrollTo().performClick()
        assertEquals(banks.single().id, openedBankId)
    }

    @Test
    fun blankAnswersFieldSelectorCanSelectAndClearAColumn() {
        val selectedField = androidx.compose.runtime.mutableStateOf<String?>(null)
        composeRule.setContent {
            MaterialTheme {
                BlankAnswersFieldSelector(
                    fields = listOf("blank_answers"),
                    selected = selectedField.value,
                    t = LH,
                    onSelect = { selectedField.value = it }
                )
            }
        }

        composeRule.onNodeWithText("blank_answers").performClick()
        composeRule.waitForIdle()
        assertEquals("blank_answers", selectedField.value)

        composeRule.onNodeWithText("blank_answers").performClick()
        composeRule.waitForIdle()
        assertNull(selectedField.value)
    }

    @Test
    fun importStartButtonStaysDisabledWhileParsingAndStartsAfterParsingFinishes() {
        val isParsing = androidx.compose.runtime.mutableStateOf(true)
        var startCount = 0
        composeRule.setContent {
            MaterialTheme {
                val canStart = canStartBankImport(
                    hasPreview = true,
                    mappingComplete = true,
                    hasSelectedFile = true,
                    estimatedRows = 3,
                    isParsing = isParsing.value,
                    isImporting = false,
                    isCleaningWithAi = false,
                    alreadyCompleted = false
                )
                BankImportStartButton(
                    t = LH,
                    alreadyCompleted = false,
                    enabled = canStart,
                    onStart = { startCount++ }
                )
            }
        }

        val startLabel = composeRule.activity.getString(R.string.bank_import_start)
        composeRule.onNodeWithText(startLabel).assertIsNotEnabled().performClick()
        assertEquals(0, startCount)

        composeRule.runOnUiThread { isParsing.value = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(startLabel).assertIsEnabled().performClick()
        assertEquals(1, startCount)
    }

    @Test
    fun detailPageLoadsBankMetadataAndQuestionFromInjectedRepository() {
        val bank = repository.createBank("Compose test bank", "UI fixture")
        val stem = "Which protocol uses port 443?"
        val normalized = TextNormalizer.normalizeStem(stem)
        val question = BankQuestion(
            bankId = bank.id,
            questionType = QuestionType.SHORT,
            stem = stem,
            normalizedStem = normalized,
            stemHash = TextNormalizer.computeStemHash(normalized),
            contentHash = TextNormalizer.computeContentHash(normalized, emptyList(), listOf("HTTPS")),
            answer = listOf("HTTPS")
        )
        repository.insertQuestionsBatch(bank.id, listOf(question))

        composeRule.setContent {
            MaterialTheme {
                LocalBankDetailPage(
                    t = LH,
                    bankId = bank.id,
                    onBack = {},
                    repository = repository
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(stem).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(bank.name).assertIsDisplayed()
        composeRule.onNodeWithText(stem).assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_answer_label, "HTTPS"))
            .assertIsDisplayed()
        assertEquals(1, repository.getBank(bank.id)?.questionCount)

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_common_edit)).performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_import_bank_name_label))
            .performTextClearance()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_import_bank_name_label))
            .performTextInput("Renamed by Compose test")
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_common_save_changes))
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            repository.getBank(bank.id)?.name == "Renamed by Compose test"
        }
        composeRule.onNodeWithText("Renamed by Compose test").assertIsDisplayed()
    }

    @Test
    fun detailPageFiltersBySearchPaginatesExportsAndDeletesBank() {
        val bank = repository.createBank("Pagination & Export Bank", "Full lifecycle")
        val batch = (1..45).map { idx ->
            val stem = if (idx == 1) "UniqueKernelSignal question #1" else "Paged networking question #$idx"
            val norm = TextNormalizer.normalizeStem(stem)
            BankQuestion(
                bankId = bank.id,
                questionType = QuestionType.SHORT,
                stem = stem,
                normalizedStem = norm,
                stemHash = TextNormalizer.computeStemHash(norm),
                contentHash = TextNormalizer.computeContentHash(norm, emptyList(), listOf("Answer $idx")),
                answer = listOf("Answer $idx")
            )
        }
        repository.insertQuestionsBatch(bank.id, batch)

        var exportedJson: String? = null
        var backCalled = false
        composeRule.setContent {
            MaterialTheme {
                LocalBankDetailPage(
                    t = LH,
                    bankId = bank.id,
                    onBack = { backCalled = true },
                    repository = repository,
                    onExportJsonOverride = { meta, questions ->
                        exportedJson = BankExporter.exportBankToShirohaJson(meta, questions)
                    }
                )
            }
        }

        // Initial page loads 40 newest rows (#45 down to #6) and exposes Load More
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Paged networking question #45").fetchSemanticsNodes().isNotEmpty()
        }
        val loadMoreLabel = composeRule.activity.getString(R.string.bank_detail_load_more)
        composeRule.onNodeWithText(loadMoreLabel).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("UniqueKernelSignal question #1").fetchSemanticsNodes().isNotEmpty()
        }

        // Search filters down to the single matching row
        val searchLabel = composeRule.activity.getString(R.string.bank_detail_search_label)
        composeRule.onNodeWithText(searchLabel).performScrollTo().performTextInput("UniqueKernelSignal")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Paged networking question #45").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithText("UniqueKernelSignal question #1").fetchSemanticsNodes().isNotEmpty()
        }

        // Export JSON exports all 45 rows
        val exportLabel = composeRule.activity.getString(R.string.bank_export_json)
        composeRule.onNodeWithText(exportLabel).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { exportedJson != null }
        assertTrue(exportedJson.orEmpty().contains("UniqueKernelSignal question #1"))
        assertTrue(exportedJson.orEmpty().contains("Paged networking question #45"))

        // Delete entire bank confirms dialog, deletes from DB, and calls onBack
        val deleteBankLabel = composeRule.activity.getString(R.string.bank_detail_delete_bank)
        composeRule.onNodeWithText(deleteBankLabel).performScrollTo().performClick()
        composeRule.onNodeWithTag("local_bank_delete_bank_confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { backCalled && repository.getBank(bank.id) == null }
        assertTrue(backCalled)
        assertNull(repository.getBank(bank.id))
    }

    @Test
    fun detailPageDeletesQuestionAndRefreshesBankCount() {
        val bank = repository.createBank("Delete question test")
        val stem = "Which protocol uses port 443?"
        val normalized = TextNormalizer.normalizeStem(stem)
        val question = BankQuestion(
            bankId = bank.id,
            questionType = QuestionType.SHORT,
            stem = stem,
            normalizedStem = normalized,
            stemHash = TextNormalizer.computeStemHash(normalized),
            contentHash = TextNormalizer.computeContentHash(normalized, emptyList(), listOf("HTTPS")),
            answer = listOf("HTTPS")
        )
        repository.insertQuestionsBatch(bank.id, listOf(question))

        composeRule.setContent {
            MaterialTheme {
                LocalBankDetailPage(
                    t = LH,
                    bankId = bank.id,
                    onBack = {},
                    repository = repository
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(stem).fetchSemanticsNodes().isNotEmpty()
        }
        val deleteLabel = composeRule.activity.getString(R.string.bank_detail_delete_question_action)
        composeRule.onAllNodesWithText(deleteLabel)[0].performClick()
        composeRule.onNodeWithTag("local_bank_delete_question_confirm").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            repository.getQuestionsPage(bank.id).isEmpty()
        }
        assertEquals(0, repository.getBank(bank.id)?.questionCount)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.bank_detail_empty_bank)).assertIsDisplayed()
    }

    companion object {
        private const val TEST_DB_NAME = "compose_local_bank_test.db"
    }
}
