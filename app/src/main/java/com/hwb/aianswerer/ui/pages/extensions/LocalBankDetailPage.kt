package com.hwb.aianswerer.ui.pages.extensions

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.bank.BankExporter
import com.hwb.aianswerer.bank.BankMeta
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.themeBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 本地题库详情二级页：
 * - 查看/编辑题库名称与启用开关
 * - 题库内 FTS4 + LIKE 检索与分页预览
 * - 删除单道题目 / 删除整本本地题库
 */
@Composable
fun LocalBankDetailPage(
    t: Th,
    bankId: String,
    onBack: () -> Unit,
    repository: BankRepository = BankRepository.getInstance(),
    onExportJsonOverride: ((BankMeta, List<BankQuestion>) -> Unit)? = null
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pageSize = 40

    var bank by remember(bankId) {
        val initial = if (isPreview) {
            BankMeta(
                id = bankId,
                name = context.getString(R.string.bank_detail_preview_name),
                description = context.getString(R.string.bank_detail_preview_description),
                enabled = true,
                questionCount = 2
            )
        } else {
            null
        }
        mutableStateOf(initial)
    }
    var bankLoaded by remember(bankId) { mutableStateOf(isPreview) }

    LaunchedEffect(bankId, isPreview) {
        if (isPreview) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching { repository.getBank(bankId) }.getOrNull()
        }
        bank = loaded
        bankLoaded = true
    }

    val current = bank
    if (current == null) {
        if (bankLoaded) {
            LaunchedEffect(bankId) { onBack() }
        } else {
            Box(Modifier.fillMaxSize().themeBackdrop(t))
        }
        return
    }

    var searchQuery by remember(bankId) { mutableStateOf("") }
    var questions by remember(bankId) { mutableStateOf<List<BankQuestion>>(emptyList()) }
    var currentOffset by remember(bankId) { mutableIntStateOf(0) }
    var hasMore by remember(bankId) { mutableStateOf(false) }
    var isLoading by remember(bankId) { mutableStateOf(false) }

    var editingName by remember(bankId) { mutableStateOf(current.name) }
    var editingDesc by remember(bankId) { mutableStateOf(current.description) }
    var showRenameCard by remember(bankId) { mutableStateOf(false) }
    var showDeleteBankConfirm by remember(bankId) { mutableStateOf(false) }
    var pendingDeleteQuestion by remember(bankId) { mutableStateOf<BankQuestion?>(null) }
    var isExporting by remember(bankId) { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null || isPreview) return@rememberLauncherForActivityResult
        val meta = bank ?: return@rememberLauncherForActivityResult
        scope.launch {
            isExporting = true
            try {
                val count = withContext(Dispatchers.IO) {
                    val all = repository.getAllQuestions(meta.id)
                    val json = BankExporter.exportBankToShirohaJson(meta, all)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException(context.getString(R.string.bank_export_open_target_failed))
                    all.size
                }
                Toast.makeText(context, context.getString(R.string.bank_export_complete, count), Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(
                    context,
                    context.getString(R.string.bank_export_failed, context.getString(R.string.bank_import_unknown_error)),
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                isExporting = false
            }
        }
    }

    BackHandler(enabled = showDeleteBankConfirm || pendingDeleteQuestion != null) {
        showDeleteBankConfirm = false
        pendingDeleteQuestion = null
    }

    suspend fun loadPage(query: String, offset: Int, append: Boolean) {
        if (isPreview) return
        isLoading = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                repository.getQuestionsPage(
                    bankId = bankId,
                    query = query,
                    limit = pageSize + 1,
                    offset = offset
                )
            }
            hasMore = loaded.size > pageSize
            val page = if (hasMore) loaded.take(pageSize) else loaded
            questions = if (append) questions + page else page
            currentOffset = offset + page.size
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(bankId, searchQuery) {
        if (isPreview) return@LaunchedEffect
        if (searchQuery.isNotEmpty()) delay(180)
        loadPage(searchQuery, offset = 0, append = false)
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(Modifier.fillMaxSize().themeBackdrop(t)) {
        Column(Modifier.fillMaxSize()) {
            ExtensionSubpageTopHeader(
                title = current.name,
                checked = current.enabled,
                t = t,
                onBack = onBack,
                onCheckedChange = { enable ->
                    if (!isPreview) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                repository.setBankEnabled(bankId, enable)
                            }
                            bank = bank?.copy(enabled = enable)
                        }
                    } else {
                        bank = bank?.copy(enabled = enable)
                    }
                }
            )

            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "meta_card") {
                    V19Card(t = t) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = current.name,
                                    style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 15.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = if (current.description.isNotBlank()) {
                                        stringResource(R.string.bank_detail_count_and_description, current.questionCount, current.description)
                                    } else {
                                        stringResource(R.string.bank_detail_question_count, current.questionCount)
                                    },
                                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)
                                )
                            }
                            V19MicroBadge(
                                text = stringResource(if (current.enabled) R.string.bank_common_enabled else R.string.bank_common_disabled),
                                t = t,
                                tone = if (current.enabled) BadgeTone.OK else BadgeTone.NEUTRAL
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            V19ActionButton(
                                text = stringResource(if (showRenameCard) R.string.bank_common_collapse else R.string.bank_common_edit),
                                t = t,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    editingName = current.name
                                    editingDesc = current.description
                                    showRenameCard = !showRenameCard
                                }
                            )
                            V19ActionButton(
                                text = stringResource(if (isExporting) R.string.bank_exporting else R.string.bank_export_json),
                                t = t,
                                enabled = !isExporting && current.questionCount > 0,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (onExportJsonOverride != null) {
                                        scope.launch {
                                            isExporting = true
                                            try {
                                                val all = withContext(Dispatchers.IO) {
                                                    repository.getAllQuestions(current.id)
                                                }
                                                onExportJsonOverride(current, all)
                                            } finally {
                                                isExporting = false
                                            }
                                        }
                                    } else {
                                        val safeFileName = current.name
                                            .replace(Regex("""[\\/:*?"<>|]"""), "_")
                                            .ifBlank { "question_bank" }
                                        exportLauncher.launch("$safeFileName.json")
                                    }
                                }
                            )
                            V19ActionButton(
                                text = stringResource(R.string.bank_detail_delete_bank),
                                t = t,
                                modifier = Modifier.weight(1f),
                                onClick = { showDeleteBankConfirm = true }
                            )
                        }
                        if (showRenameCard) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = editingName,
                                onValueChange = { editingName = it },
                                label = { Text(stringResource(R.string.bank_import_bank_name_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = editingDesc,
                                onValueChange = { editingDesc = it },
                                label = { Text(stringResource(R.string.bank_detail_description_optional)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            V19ActionButton(
                                text = stringResource(R.string.bank_common_save_changes),
                                t = t,
                                primary = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val nextName = editingName.trim()
                                    if (nextName.isEmpty()) {
                                        Toast.makeText(context, R.string.bank_detail_name_required, Toast.LENGTH_SHORT).show()
                                        return@V19ActionButton
                                    }
                                    scope.launch {
                                        if (!isPreview) {
                                            withContext(Dispatchers.IO) {
                                                repository.updateBankMeta(bankId, nextName, editingDesc.trim())
                                            }
                                        }
                                        bank = bank?.copy(name = nextName, description = editingDesc.trim())
                                        showRenameCard = false
                                        Toast.makeText(context, R.string.bank_detail_updated, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }

                item(key = "search_bar") {
                    V19Card(t = t, contentPadding = 12.dp) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text(stringResource(R.string.bank_detail_search_label)) },
                            placeholder = { Text(stringResource(R.string.bank_detail_search_placeholder)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (searchQuery.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (isLoading) stringResource(R.string.bank_detail_searching) else stringResource(
                                    R.string.bank_detail_search_count,
                                    questions.size,
                                    if (hasMore) "+" else ""
                                ),
                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp)
                            )
                        }
                    }
                }

                if (questions.isEmpty() && !isLoading) {
                    item(key = "empty_state") {
                        V19Card(t = t, contentPadding = 16.dp) {
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    stringResource(R.string.bank_detail_no_search_matches, searchQuery)
                                } else {
                                    stringResource(R.string.bank_detail_empty_bank)
                                },
                                style = DW.BodySmall.copy(color = t.osv)
                            )
                        }
                    }
                } else {
                    items(questions, key = { it.id }) { q ->
                        BankQuestionPreviewCard(
                            t = t,
                            question = q,
                            onDelete = { pendingDeleteQuestion = q }
                        )
                    }
                }

                if (hasMore) {
                    item(key = "load_more") {
                        V19ActionButton(
                            text = stringResource(if (isLoading) R.string.bank_detail_loading else R.string.bank_detail_load_more),
                            t = t,
                            enabled = !isLoading,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    loadPage(searchQuery, offset = currentOffset, append = true)
                                }
                            }
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(24.dp + navBottom))
                }
            }
        }

        if (showDeleteBankConfirm) {
            PremiumDialog(
                onDismiss = { showDeleteBankConfirm = false },
                title = stringResource(R.string.bank_detail_delete_bank_title),
                message = stringResource(R.string.bank_detail_delete_bank_message, current.name, current.questionCount),
                confirmText = stringResource(R.string.bank_common_confirm_delete),
                confirmTestTag = "local_bank_delete_bank_confirm",
                onConfirm = {
                    showDeleteBankConfirm = false
                    scope.launch {
                        if (!isPreview) {
                            withContext(Dispatchers.IO) {
                                repository.deleteBank(bankId)
                            }
                        }
                        Toast.makeText(context, context.getString(R.string.bank_detail_bank_deleted, current.name), Toast.LENGTH_SHORT).show()
                        onBack()
                    }
                },
                dismissText = stringResource(R.string.bank_common_cancel),
                onDismissAction = { showDeleteBankConfirm = false }
            )
        }

        val targetQuestion = pendingDeleteQuestion
        if (targetQuestion != null) {
            PremiumDialog(
                onDismiss = { pendingDeleteQuestion = null },
                title = stringResource(R.string.bank_detail_delete_question_title),
                message = stringResource(R.string.bank_detail_delete_question_message, targetQuestion.stem.take(80)),
                confirmText = stringResource(R.string.bank_detail_delete_question_action),
                confirmTestTag = "local_bank_delete_question_confirm",
                onConfirm = {
                    pendingDeleteQuestion = null
                    scope.launch {
                        if (!isPreview) {
                            withContext(Dispatchers.IO) {
                                repository.deleteQuestion(bankId, targetQuestion.id)
                            }
                            val refreshedBank = withContext(Dispatchers.IO) {
                                repository.getBank(bankId)
                            }
                            if (refreshedBank != null) bank = refreshedBank
                        }
                        questions = questions.filterNot { it.id == targetQuestion.id }
                        currentOffset = (currentOffset - 1).coerceAtLeast(0)
                        Toast.makeText(context, R.string.bank_detail_question_deleted, Toast.LENGTH_SHORT).show()
                    }
                },
                dismissText = stringResource(R.string.bank_common_cancel),
                onDismissAction = { pendingDeleteQuestion = null }
            )
        }
    }
}

@Composable
private fun BankQuestionPreviewCard(
    t: Th,
    question: BankQuestion,
    onDelete: () -> Unit
) {
    V19Card(t = t, cornerRadius = 16.dp, contentPadding = 12.dp) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                V19MicroBadge(
                    text = questionTypeLabel(question.questionType),
                    t = t,
                    tone = if (question.questionType == QuestionType.SINGLE || question.questionType == QuestionType.MULTIPLE) {
                        BadgeTone.ACCENT
                    } else {
                        BadgeTone.NEUTRAL
                    }
                )
                if (question.category.isNotBlank()) {
                    V19MicroBadge(text = question.category, t = t, tone = BadgeTone.NEUTRAL)
                }
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(t.err.copy(alpha = 0.08f))
                    .border(0.75.dp, t.err.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                    .clickable(onClick = onDelete)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(stringResource(R.string.bank_detail_delete_question_action), style = DW.LabelSmall.copy(color = t.err, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = question.stem,
            style = DW.BodySmall.copy(color = t.ob, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
        )
        if (question.options.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                question.options.forEach { opt ->
                    Text(
                        text = "${opt.key}. ${opt.text}",
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 16.sp)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(t.ok.copy(alpha = if (t.isLight) 0.09f else 0.14f))
                .padding(horizontal = 9.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(R.string.bank_answer_label, question.formatReferenceAnswer()),
                style = DW.LabelSmall.copy(
                    color = t.ok,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Default,
                    fontSize = 11.5.sp
                )
            )
        }
        if (question.analysis.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = stringResource(R.string.bank_analysis_label, question.analysis),
                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun questionTypeLabel(type: QuestionType): String = stringResource(
    when (type) {
        QuestionType.SINGLE -> R.string.bank_question_type_single
        QuestionType.MULTIPLE -> R.string.bank_question_type_multiple
        QuestionType.JUDGE -> R.string.bank_question_type_judge
        QuestionType.BLANK -> R.string.bank_question_type_blank
        QuestionType.SHORT -> R.string.bank_question_type_short
    }
)
