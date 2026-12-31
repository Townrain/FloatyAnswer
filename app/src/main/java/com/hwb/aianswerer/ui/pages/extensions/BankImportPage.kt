package com.hwb.aianswerer.ui.pages.extensions

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.bank.importer.BankImportRouter
import com.hwb.aianswerer.bank.importer.DelimitedTableImporter
import com.hwb.aianswerer.bank.importer.FieldMapping
import com.hwb.aianswerer.bank.importer.ImportCommitResult
import com.hwb.aianswerer.bank.importer.ImportFileTooLargeException
import com.hwb.aianswerer.bank.importer.ImportPreview
import com.hwb.aianswerer.bank.importer.LlmAssistedCleaner
import com.hwb.aianswerer.bank.importer.NoValidQuestionsException
import com.hwb.aianswerer.bank.importer.PlainTextQuizImporter
import com.hwb.aianswerer.bank.importer.ShirohaJsonImporter
import com.hwb.aianswerer.bank.importer.UnsupportedImportFormatException
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.themeBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * 本地题库导入二级页（SAF OpenDocument 选择文件 → 自动检测格式与字段映射 → 样例预览 → 分批事务落库）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BankImportPage(
    t: Th,
    onBack: () -> Unit,
    onOpenBankDetail: (bankId: String) -> Unit,
    repositoryProvider: () -> BankRepository = { BankRepository.getInstance() },
    initialImportFile: Pair<Uri, String>? = null,
    streamOpener: ((Uri) -> InputStream)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf("") }
    var answerUri by remember { mutableStateOf<Uri?>(null) }
    var answerFileName by remember { mutableStateOf("") }
    var bankName by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var preparedQuestions by remember { mutableStateOf<List<BankQuestion>?>(null) }
    var preparedFailedRows by remember { mutableIntStateOf(0) }
    var mapping by remember { mutableStateOf(FieldMapping()) }
    var showMappingEditor by remember { mutableStateOf(false) }

    var isParsing by remember { mutableStateOf(false) }
    var isCleaningWithAi by remember { mutableStateOf(false) }
    var aiCleanProgressText by remember { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }
    var progressProcessed by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var commitResult by remember { mutableStateOf<ImportCommitResult?>(null) }
    var previewGeneration by remember { mutableIntStateOf(0) }

    fun openUriStream(uri: Uri): InputStream =
        streamOpener?.invoke(uri)
            ?: context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException(context.getString(R.string.bank_import_open_file_failed))

    fun runPreview(
        uri: Uri,
        fileName: String,
        override: FieldMapping?,
        keepMappingEditorOpen: Boolean = false
    ) {
        val gen = ++previewGeneration
        isParsing = true
        if (!keepMappingEditorOpen) {
            preview = null
            showMappingEditor = false
        }
        mapping = override ?: FieldMapping()
        errorMessage = null
        commitResult = null
        preparedQuestions = null
        preparedFailedRows = 0
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) {
                    BankImportRouter.preview(
                        fileName = fileName,
                        openStream = { openUriStream(uri) },
                        mappingOverride = override
                    )
                }
                if (gen != previewGeneration) return@launch
                preview = p
                mapping = p.autoMapping
                if (bankName.isBlank() || override == null) {
                    bankName = p.suggestedBankName
                }
                showMappingEditor = if (keepMappingEditorOpen) true else p.needsManualMapping
            } catch (e: Exception) {
                if (gen != previewGeneration) return@launch
                preview = null
                errorMessage = importErrorMessage(context, e, R.string.bank_import_parse_failed)
            } finally {
                if (gen == previewGeneration) isParsing = false
            }
        }
    }

    LaunchedEffect(initialImportFile) {
        val initial = initialImportFile ?: return@LaunchedEffect
        selectedUri = initial.first
        selectedFileName = initial.second
        answerUri = null
        answerFileName = ""
        bankName = ""
        runPreview(initial.first, initial.second, override = null, keepMappingEditorOpen = false)
    }

    fun runDualTextPreview(qUri: Uri, qFileName: String, aUri: Uri) {
        val gen = ++previewGeneration
        isParsing = true
        preview = null
        mapping = FieldMapping()
        showMappingEditor = false
        errorMessage = null
        commitResult = null
        preparedQuestions = null
        preparedFailedRows = 0
        scope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    PlainTextQuizImporter.parseDualFiles(
                        bankId = "preview",
                        bankName = bankName.ifBlank { BankImportRouter.stripExtension(qFileName) },
                        questionsStream = { openUriStream(qUri) },
                        answersStream = { openUriStream(aUri) }
                    )
                }
                if (gen != previewGeneration) return@launch
                preparedQuestions = parsed.questions
                preparedFailedRows = parsed.failedRows
                preview = ImportPreview(
                    strategyId = PlainTextQuizImporter.id,
                    strategyName = context.getString(R.string.bank_import_dual_text_strategy),
                    suggestedBankName = parsed.bankName,
                    detectedFields = emptyList(),
                    autoMapping = FieldMapping(stemField = "stem", answerField = "answer"),
                    needsManualMapping = false,
                    sampleQuestions = parsed.questions.take(5),
                    totalEstimatedRows = parsed.questions.size,
                    warnings = if (parsed.questions.isEmpty()) {
                        listOf(context.getString(R.string.bank_import_dual_text_no_matches))
                    } else parsed.warnings
                )
                mapping = FieldMapping(stemField = "stem", answerField = "answer")
            } catch (e: Exception) {
                if (gen != previewGeneration) return@launch
                preview = null
                preparedQuestions = null
                preparedFailedRows = 0
                errorMessage = context.getString(
                    R.string.bank_import_dual_text_failed,
                    importErrorMessage(context, e)
                )
            } finally {
                if (gen == previewGeneration) isParsing = false
            }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = queryDisplayName(context, uri)
        selectedUri = uri
        selectedFileName = name
        answerUri = null
        answerFileName = ""
        bankName = ""
        runPreview(uri, name, override = null)
    }

    val answerFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val qUri = selectedUri ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        answerUri = uri
        answerFileName = queryDisplayName(context, uri)
        runDualTextPreview(qUri, selectedFileName, uri)
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(Modifier.fillMaxSize().themeBackdrop(t)) {
        Column(Modifier.fillMaxSize()) {
            // Top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = statusTop + 8.dp, start = 16.dp, end = 16.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.subtleSurface())
                        .border(1.dp, t.hairlineBorder(), RoundedCornerShape(10.dp))
                        .clickable(onClick = onBack)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(LocalIcons.ArrowBack, contentDescription = stringResource(R.string.bank_common_back), tint = t.ob, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.bank_common_back), style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold))
                }
                Text(
                    text = stringResource(R.string.bank_import_title),
                    style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 15.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                )
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .padding(bottom = 28.dp + navBottom),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── Step 1: SAF File Picker ──
                V19Card(t = t) {
                    Text(
                        text = stringResource(R.string.bank_import_step_choose_file),
                        style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.bank_import_supported_formats),
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 16.sp)
                    )
                    Spacer(Modifier.height(10.dp))
                    V19ActionButton(
                        text = stringResource(if (selectedFileName.isBlank()) R.string.bank_import_choose_file else R.string.bank_import_reselect_file),
                        t = t,
                        primary = selectedFileName.isBlank(),
                        enabled = !isImporting && !isParsing && !isCleaningWithAi,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            documentPicker.launch(
                                arrayOf(
                                    "application/json",
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/tab-separated-values",
                                    "text/plain",
                                    "*/*"
                                )
                            )
                        }
                    )
                    if (selectedFileName.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedFileName,
                                style = DW.LabelSmall.copy(color = t.ob, fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            preview?.let { p ->
                                val strategyLabel = when (p.strategyId) {
                                    ShirohaJsonImporter.id -> stringResource(R.string.bank_import_strategy_json)
                                    DelimitedTableImporter.id -> stringResource(R.string.bank_import_strategy_table)
                                    PlainTextQuizImporter.id -> if (p.strategyName == context.getString(R.string.bank_import_dual_text_strategy)) {
                                        stringResource(R.string.bank_import_dual_text_strategy)
                                    } else {
                                        stringResource(R.string.bank_import_strategy_text)
                                    }
                                    "llm_assisted_cleaner" -> stringResource(R.string.bank_import_ai_clean_strategy)
                                    else -> p.strategyName
                                }
                                V19MicroBadge(text = strategyLabel, t = t, tone = BadgeTone.OK)
                            }
                        }
                    }
                    if (isParsing || isCleaningWithAi) {
                        Spacer(Modifier.height(8.dp))
                        if (isCleaningWithAi && aiCleanProgressText.isNotBlank()) {
                            Text(
                                text = aiCleanProgressText,
                                style = DW.LabelSmall.copy(color = t.p, fontWeight = FontWeight.Medium)
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = t.p)
                    }
                }

                // ── Optional Plain-Text Tools: Dual-file merge & AI-assisted cleaning ──
                val activeUri = selectedUri
                if (activeUri != null && (preview == null ||
                        preview?.strategyId == PlainTextQuizImporter.id ||
                        preview?.strategyId == "llm_assisted_cleaner")
                ) {
                    V19Card(t = t, contentPadding = 12.dp) {
                        Text(
                            text = stringResource(R.string.bank_import_text_tools_title),
                            style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.bank_import_text_tools_description),
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            V19ActionButton(
                                text = stringResource(if (answerFileName.isBlank()) R.string.bank_import_attach_answer_file else R.string.bank_import_replace_answer_file),
                                t = t,
                                enabled = !isImporting && !isParsing && !isCleaningWithAi,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    answerFilePicker.launch(arrayOf("text/plain", "text/*", "*/*"))
                                }
                            )
                            V19ActionButton(
                                text = stringResource(if (isCleaningWithAi) R.string.bank_import_cleaning else R.string.bank_import_ai_clean),
                                t = t,
                                enabled = !isImporting && !isParsing && !isCleaningWithAi,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (isCleaningWithAi || isImporting || isParsing) return@V19ActionButton
                                    if (!AppConfig.isApiConfigValid()) {
                                        Toast.makeText(context, R.string.bank_import_configure_model_first, Toast.LENGTH_SHORT).show()
                                        return@V19ActionButton
                                    }
                                    val gen = ++previewGeneration
                                    isCleaningWithAi = true
                                    errorMessage = null
                                    commitResult = null
                                    aiCleanProgressText = context.getString(R.string.bank_import_reading_text)
                                    scope.launch {
                                        try {
                                            val cleaned = withContext(Dispatchers.IO) {
                                                val (rawText, _) = openUriStream(activeUri).use {
                                                    BankImportRouter.decodeStreamWithCharset(it)
                                                }
                                                LlmAssistedCleaner().cleanText(
                                                    bankId = "preview",
                                                    rawText = rawText,
                                                    onProgress = { done, total ->
                                                        scope.launch(Dispatchers.Main) {
                                                            if (gen == previewGeneration) {
                                                                aiCleanProgressText = context.getString(R.string.bank_import_cleaning_progress, done, total)
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                            if (gen != previewGeneration) return@launch
                                            preparedQuestions = cleaned.questions
                                            preparedFailedRows = cleaned.failedChunks
                                            val suggested = bankName.ifBlank {
                                                 BankImportRouter.stripExtension(selectedFileName).ifBlank { context.getString(R.string.bank_import_ai_bank_name) }
                                            }
                                            bankName = suggested
                                            preview = ImportPreview(
                                                strategyId = "llm_assisted_cleaner",
                                                strategyName = context.getString(R.string.bank_import_ai_clean_strategy),
                                                suggestedBankName = suggested,
                                                detectedFields = emptyList(),
                                                autoMapping = FieldMapping(stemField = "stem", answerField = "answer"),
                                                needsManualMapping = false,
                                                sampleQuestions = cleaned.questions.take(5),
                                                totalEstimatedRows = cleaned.questions.size,
                                                warnings = cleaned.warnings
                                            )
                                            mapping = FieldMapping(stemField = "stem", answerField = "answer")
                                            Toast.makeText(context, context.getString(R.string.bank_import_clean_complete, cleaned.questions.size), Toast.LENGTH_SHORT).show()
                                        } catch (e: Exception) {
                                            if (gen != previewGeneration) return@launch
                    errorMessage = context.getString(R.string.bank_import_clean_failed, importErrorMessage(context, e))
                                        } finally {
                                            if (gen == previewGeneration) {
                                                isCleaningWithAi = false
                                                aiCleanProgressText = ""
                                            }
                                        }
                                    }
                                }
                            )
                        }
                        if (answerFileName.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.bank_import_attached_answer_file, answerFileName),
                                style = DW.LabelSmall.copy(color = t.ok, fontSize = 10.5.sp)
                            )
                        }
                    }
                }

                errorMessage?.let { err ->
                    V19WarnBanner(text = err, tone = BadgeTone.ERR, t = t)
                }

                // ── Step 2: Preview & Field Mapping ──
                val currentPreview = preview
                if (currentPreview != null) {
                    currentPreview.warnings.forEach { warn ->
                        V19WarnBanner(text = localizeImportWarning(context, warn), tone = BadgeTone.WARN, t = t)
                    }

                    V19Card(t = t) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.bank_import_step_bank_mapping),
                                style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            )
                            V19MicroBadge(
                                text = stringResource(R.string.bank_import_estimated_rows, currentPreview.totalEstimatedRows),
                                t = t,
                                tone = BadgeTone.ACCENT
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = bankName,
                            onValueChange = {
                                bankName = it
                                commitResult = null
                            },
                            label = { Text(stringResource(R.string.bank_import_bank_name_label)) },
                            singleLine = true,
                            enabled = !isImporting && !isCleaningWithAi,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (mapping.isComplete) {
                                    stringResource(R.string.bank_import_mapping_ready, mapping.stemField.orEmpty(), mapping.answerField ?: mapping.blankAnswersField.orEmpty())
                                } else {
                                    stringResource(R.string.bank_import_mapping_incomplete)
                                },
                                style = DW.LabelSmall.copy(
                                    color = if (mapping.isComplete) t.ok else t.ac,
                                    fontSize = 11.sp
                                ),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            if (currentPreview.detectedFields.isNotEmpty()) {
                                V19ActionButton(
                                    text = stringResource(if (showMappingEditor) R.string.bank_import_hide_mapping else R.string.bank_import_edit_mapping),
                                    t = t,
                                    onClick = { showMappingEditor = !showMappingEditor }
                                )
                            }
                        }

                        if (showMappingEditor && currentPreview.detectedFields.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            FieldSelectorRow(
                                label = stringResource(R.string.bank_import_stem_field_required),
                                fields = currentPreview.detectedFields,
                                selected = mapping.stemField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(
                                        stemField = picked,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next, keepMappingEditorOpen = true) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldSelectorRow(
                                label = stringResource(
                                    if (mapping.blankAnswersField.isNullOrBlank()) {
                                        R.string.bank_import_answer_field_required
                                    } else {
                                        R.string.bank_import_answer_field_optional_alt
                                    }
                                ),
                                fields = currentPreview.detectedFields,
                                selected = mapping.answerField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(
                                        answerField = if (mapping.answerField == picked) null else picked,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next, keepMappingEditorOpen = true) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldSelectorRow(
                                label = stringResource(R.string.bank_import_options_field_optional),
                                fields = currentPreview.detectedFields,
                                selected = mapping.optionsField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(
                                        optionsField = if (mapping.optionsField == picked) null else picked,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next, keepMappingEditorOpen = true) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldSelectorRow(
                                label = stringResource(R.string.bank_import_analysis_field_optional),
                                fields = currentPreview.detectedFields,
                                selected = mapping.analysisField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(
                                        analysisField = if (mapping.analysisField == picked) null else picked,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next, keepMappingEditorOpen = true) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            BlankAnswersFieldSelector(
                                fields = currentPreview.detectedFields,
                                selected = mapping.blankAnswersField,
                                t = t,
                                onSelect = { selectedField ->
                                    val next = mapping.copy(
                                        blankAnswersField = selectedField,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next, keepMappingEditorOpen = true) }
                                }
                            )
                        }
                    }

                    // ── Step 3: Sample Preview ──
                    if (currentPreview.sampleQuestions.isNotEmpty()) {
                        V19Card(t = t) {
                            Text(
                        text = stringResource(R.string.bank_import_step_sample_preview, currentPreview.sampleQuestions.size),
                                style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                currentPreview.sampleQuestions.take(3).forEachIndexed { idx, q ->
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(t.subtleSurface())
                                            .border(0.75.dp, t.hairlineBorder(), RoundedCornerShape(12.dp))
                                            .padding(10.dp)
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                V19MicroBadge("#${idx + 1}", t)
                                                V19MicroBadge(importQuestionTypeLabel(q.questionType), t, tone = BadgeTone.ACCENT)
                                            }
                                            Text(
                                                text = q.stem,
                                                style = DW.BodySmall.copy(color = t.ob),
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (q.options.isNotEmpty()) {
                                                Text(
                                                    text = q.options.joinToString(" | ") { "${it.key}. ${it.text}" },
                                                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp),
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Text(
                                                text = stringResource(R.string.bank_answer_label, q.formatReferenceAnswer()),
                                                style = DW.LabelSmall.copy(color = t.ok, fontWeight = FontWeight.SemiBold)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ── Step 4: Execute Import ──
                    V19Card(t = t) {
                        if (isImporting) {
                            Text(
                                text = if (progressTotal > 0) {
                                    stringResource(R.string.bank_import_writing_progress, progressProcessed, progressTotal)
                                } else {
                                    stringResource(R.string.bank_import_writing)
                                },
                                style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold)
                            )
                            Spacer(Modifier.height(8.dp))
                            if (progressTotal > 0) {
                                LinearProgressIndicator(
                                    progress = { (progressProcessed.toFloat() / progressTotal).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = t.p
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = t.p)
                            }
                        } else {
                            val canStartImport = canStartBankImport(
                                hasPreview = true,
                                mappingComplete = mapping.isComplete,
                                hasSelectedFile = selectedUri != null,
                                estimatedRows = currentPreview.totalEstimatedRows,
                                isParsing = isParsing,
                                isImporting = isImporting,
                                isCleaningWithAi = isCleaningWithAi,
                                alreadyCompleted = commitResult != null
                            )
                            BankImportStartButton(
                                t = t,
                                alreadyCompleted = commitResult != null,
                                enabled = canStartImport,
                                onStart = startImport@{
                                    if (!canStartImport || isImporting || isParsing || isCleaningWithAi || commitResult != null) return@startImport
                                    val uri = selectedUri ?: return@startImport
                                    val finalName = bankName.trim().ifBlank { currentPreview.suggestedBankName }
                                    val preParsed = preparedQuestions
                                    isImporting = true
                                    errorMessage = null
                                    progressProcessed = 0
                                    progressTotal = currentPreview.totalEstimatedRows
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                val repo = repositoryProvider()
                                                if (preParsed != null) {
                                                    BankImportRouter.commitPreparedQuestions(
                                                        repository = repo,
                                                        bankName = finalName,
                                                        questions = preParsed,
                                                        failedRows = preparedFailedRows,
                                                        warnings = currentPreview.warnings,
                                                        onProgress = { done, total ->
                                                            scope.launch(Dispatchers.Main) {
                                                                progressProcessed = done
                                                                progressTotal = total
                                                            }
                                                        }
                                                    )
                                                } else {
                                                    BankImportRouter.importIntoRepository(
                                                        repository = repo,
                                                        fileName = selectedFileName,
                                                        openStream = { openUriStream(uri) },
                                                        bankNameOverride = finalName,
                                                        mappingOverride = mapping,
                                                        onProgress = { done, total ->
                                                            scope.launch(Dispatchers.Main) {
                                                                progressProcessed = done
                                                                progressTotal = total
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                            // 首次导入成功后若本地题库仍处于关闭状态，自动开启为「混合优先」
                                            if (result.imported > 0 && BankConfig.getMode() == BankMode.DISABLED) {
                                                BankConfig.saveMode(BankMode.HYBRID)
                                            }
                                            commitResult = result
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.bank_import_toast_complete, result.imported),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } catch (e: Exception) {
                errorMessage = context.getString(R.string.bank_import_failed, importErrorMessage(context, e))
                                        } finally {
                                            isImporting = false
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                // ── Import Result Card ──
                val result = commitResult
                if (result != null) {
                    V19Card(t = t) {
                        Text(
                            text = stringResource(R.string.bank_import_complete_bank, result.bank.name),
                            style = DW.TitleMedium.copy(color = t.ok, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.bank_import_result_summary, result.imported, result.skippedDuplicates, result.failedRows),
                            style = DW.BodySmall.copy(color = t.ob)
                        )
                        Spacer(Modifier.height(10.dp))
                        V19ActionButton(
                            text = stringResource(R.string.bank_import_view_bank),
                            t = t,
                            primary = true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenBankDetail(result.bank.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BlankAnswersFieldSelector(
    fields: List<String>,
    selected: String?,
    t: Th,
    onSelect: (String?) -> Unit
) {
    FieldSelectorRow(
        label = stringResource(R.string.bank_import_blank_answers_field_optional),
        fields = fields,
        selected = selected,
        t = t,
        onSelect = { picked -> onSelect(if (selected == picked) null else picked) }
    )
}

@Composable
private fun importQuestionTypeLabel(type: QuestionType): String = stringResource(
    when (type) {
        QuestionType.SINGLE -> R.string.bank_question_type_single
        QuestionType.MULTIPLE -> R.string.bank_question_type_multiple
        QuestionType.JUDGE -> R.string.bank_question_type_judge
        QuestionType.BLANK -> R.string.bank_question_type_blank
        QuestionType.SHORT -> R.string.bank_question_type_short
    }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldSelectorRow(
    label: String,
    fields: List<String>,
    selected: String?,
    t: Th,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = DW.LabelSmall.copy(color = t.osv, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            fields.forEach { field ->
                V19ToggleChip(
                    label = field,
                    selected = field == selected,
                    t = t,
                    onClick = { onSelect(field) }
                )
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "question_bank.json" } ?: "question_bank.json"
}

private fun importErrorMessage(context: Context, error: Exception, fallbackResId: Int = R.string.bank_import_unknown_error): String =
    when (error) {
        is ImportFileTooLargeException -> context.getString(R.string.bank_import_file_too_large)
        is UnsupportedImportFormatException -> context.getString(R.string.bank_import_unsupported_format)
        is NoValidQuestionsException -> context.getString(R.string.bank_import_no_valid_questions, error.failedRows)
        else -> error.message?.trim()?.takeIf { it.isNotEmpty() } ?: context.getString(fallbackResId)
    }

private fun localizeImportWarning(context: Context, warning: String): String = when {
    warning == context.getString(R.string.bank_import_dual_text_no_matches) -> warning
    warning == "未检测到表头行" -> context.getString(R.string.bank_import_warning_no_header)
    warning.startsWith("已自动按 ") && warning.endsWith(" 编码解析") -> {
        val charset = warning.removePrefix("已自动按 ").removeSuffix(" 编码解析")
        context.getString(R.string.bank_import_warning_encoding_fallback, charset)
    }
    warning == "检测到多题库数组结构，已自动合并题目至当前目标题库" ->
        context.getString(R.string.bank_import_warning_multiple_banks)
    warning == "文件内容为空" -> context.getString(R.string.bank_import_warning_empty_file)
    warning == "JSON 语法无效，无法解析题目列表" -> context.getString(R.string.bank_import_warning_invalid_json)
    warning.startsWith("规则解析未识别到完整题目") ->
        context.getString(R.string.bank_import_warning_plain_text_not_recognized)
    warning == "输入文本为空" -> context.getString(R.string.bank_import_warning_ai_empty)
    warning.startsWith("文本超出单次清洗上限") ->
        context.getString(R.string.bank_import_warning_ai_truncated)
    warning.startsWith("第 ") && warning.endsWith(" 段未返回有效 JSON") -> {
        val chunk = warning.removePrefix("第 ").removeSuffix(" 段未返回有效 JSON")
        context.getString(R.string.bank_import_warning_ai_invalid_chunk, chunk)
    }
    warning.startsWith("第 ") && warning.contains(" 段清洗失败：") -> {
        val chunk = warning.removePrefix("第 ").substringBefore(" 段清洗失败：")
        context.getString(R.string.bank_import_warning_ai_chunk_failed, chunk)
    }
    warning.startsWith("有 ") && warning.contains(" 行的填空答案 JSON 格式无效") -> {
        val count = warning.removePrefix("有 ").substringBefore(' ').toIntOrNull() ?: 1
        context.getString(R.string.bank_import_warning_malformed_blank_json, count)
    }
    else -> context.getString(R.string.bank_import_warning_generic)
}

internal fun canStartBankImport(
    hasPreview: Boolean,
    mappingComplete: Boolean,
    hasSelectedFile: Boolean,
    estimatedRows: Int,
    isParsing: Boolean,
    isImporting: Boolean,
    isCleaningWithAi: Boolean,
    alreadyCompleted: Boolean
): Boolean = hasPreview &&
    mappingComplete &&
    hasSelectedFile &&
    estimatedRows > 0 &&
    !isParsing &&
    !isImporting &&
    !isCleaningWithAi &&
    !alreadyCompleted

@Composable
internal fun BankImportStartButton(
    t: Th,
    alreadyCompleted: Boolean,
    enabled: Boolean,
    onStart: () -> Unit
) {
    val canInvoke = enabled && !alreadyCompleted
    V19ActionButton(
        text = stringResource(if (alreadyCompleted) R.string.bank_import_already_completed else R.string.bank_import_start),
        t = t,
        primary = !alreadyCompleted,
        enabled = canInvoke,
        modifier = Modifier.fillMaxWidth(),
        onClick = { if (canInvoke) onStart() }
    )
}
