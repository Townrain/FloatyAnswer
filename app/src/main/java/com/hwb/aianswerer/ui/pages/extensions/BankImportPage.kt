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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.importer.BankImportRouter
import com.hwb.aianswerer.bank.importer.FieldMapping
import com.hwb.aianswerer.bank.importer.ImportCommitResult
import com.hwb.aianswerer.bank.importer.ImportPreview
import com.hwb.aianswerer.bank.importer.LlmAssistedCleaner
import com.hwb.aianswerer.bank.importer.PlainTextQuizImporter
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
    onOpenBankDetail: (bankId: String) -> Unit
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
        context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法打开所选文件，请重新选择")

    fun runPreview(uri: Uri, fileName: String, override: FieldMapping?) {
        val gen = ++previewGeneration
        scope.launch {
            isParsing = true
            errorMessage = null
            commitResult = null
            preparedQuestions = null
            preparedFailedRows = 0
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
                showMappingEditor = p.needsManualMapping
            } catch (e: Exception) {
                if (gen != previewGeneration) return@launch
                preview = null
                errorMessage = e.message ?: "文件解析失败"
            } finally {
                if (gen == previewGeneration) isParsing = false
            }
        }
    }

    fun runDualTextPreview(qUri: Uri, qFileName: String, aUri: Uri) {
        val gen = ++previewGeneration
        isParsing = true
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
                    strategyName = "纯文本双文件合并",
                    suggestedBankName = parsed.bankName,
                    detectedFields = emptyList(),
                    autoMapping = FieldMapping(stemField = "stem", answerField = "answer"),
                    needsManualMapping = false,
                    sampleQuestions = parsed.questions.take(5),
                    totalEstimatedRows = parsed.questions.size,
                    warnings = if (parsed.questions.isEmpty()) {
                        listOf("双文件合并未匹配到完整题目，请检查题号格式是否一致")
                    } else parsed.warnings
                )
                mapping = FieldMapping(stemField = "stem", answerField = "answer")
            } catch (e: Exception) {
                if (gen != previewGeneration) return@launch
                preview = null
                preparedQuestions = null
                preparedFailedRows = 0
                errorMessage = "双文件合并失败：${e.message ?: "未知错误"}"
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
                    Icon(LocalIcons.ArrowBack, contentDescription = "返回", tint = t.ob, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("返回", style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold))
                }
                Text(
                    text = "导入本地题库",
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
                        text = "1. 选择题库文件",
                        style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "支持 Shiroha 标准 JSON、扁平 JSON / JSONL、CSV / TSV 表格，以及纯文本 .txt（支持尾部答案区、双文件合并与 AI 辅助清洗）。",
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 16.sp)
                    )
                    Spacer(Modifier.height(10.dp))
                    V19ActionButton(
                        text = if (selectedFileName.isBlank()) "从设备选择文件" else "重新选择文件",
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
                                V19MicroBadge(text = p.strategyName, t = t, tone = BadgeTone.OK)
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
                            text = "纯文本增强导入（可选）",
                            style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "题目与答案分在两个文本文件时可附加答案文件合并；排版非常混乱时可先用主模型 AI 清洗再确认落库。",
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            V19ActionButton(
                                text = if (answerFileName.isBlank()) "附加答案文件" else "更换答案文件",
                                t = t,
                                enabled = !isImporting && !isParsing && !isCleaningWithAi,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    answerFilePicker.launch(arrayOf("text/plain", "text/*", "*/*"))
                                }
                            )
                            V19ActionButton(
                                text = if (isCleaningWithAi) "清洗中…" else "AI 辅助清洗",
                                t = t,
                                enabled = !isImporting && !isParsing && !isCleaningWithAi,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (isCleaningWithAi || isImporting || isParsing) return@V19ActionButton
                                    if (!AppConfig.isApiConfigValid()) {
                                        Toast.makeText(context, "请先在「模型」页配置可用的主模型", Toast.LENGTH_SHORT).show()
                                        return@V19ActionButton
                                    }
                                    val gen = ++previewGeneration
                                    isCleaningWithAi = true
                                    errorMessage = null
                                    commitResult = null
                                    aiCleanProgressText = "正在切片读取文本…"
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
                                                                aiCleanProgressText = "AI 清洗中（第 $done / $total 段）…"
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                            if (gen != previewGeneration) return@launch
                                            preparedQuestions = cleaned.questions
                                            preparedFailedRows = cleaned.failedChunks
                                            val suggested = bankName.ifBlank {
                                                BankImportRouter.stripExtension(selectedFileName).ifBlank { "AI 清洗题库" }
                                            }
                                            bankName = suggested
                                            preview = ImportPreview(
                                                strategyId = "llm_assisted_cleaner",
                                                strategyName = "AI 清洗预览",
                                                suggestedBankName = suggested,
                                                detectedFields = emptyList(),
                                                autoMapping = FieldMapping(stemField = "stem", answerField = "answer"),
                                                needsManualMapping = false,
                                                sampleQuestions = cleaned.questions.take(5),
                                                totalEstimatedRows = cleaned.questions.size,
                                                warnings = cleaned.warnings
                                            )
                                            mapping = FieldMapping(stemField = "stem", answerField = "answer")
                                            Toast.makeText(context, "AI 清洗完成，提取 ${cleaned.questions.size} 题，请预览后导入", Toast.LENGTH_SHORT).show()
                                        } catch (e: Exception) {
                                            if (gen != previewGeneration) return@launch
                                            errorMessage = "AI 清洗失败：${e.message ?: "未知错误"}"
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
                                text = "已附加答案文件：$answerFileName",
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
                        V19WarnBanner(text = warn, tone = BadgeTone.WARN, t = t)
                    }

                    V19Card(t = t) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "2. 题库信息与字段映射",
                                style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            )
                            V19MicroBadge(
                                text = "预计 ${currentPreview.totalEstimatedRows} 条",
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
                            label = { Text("目标题库名称") },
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
                                    "已自动匹配：题干(${mapping.stemField}) · 答案(${mapping.answerField ?: mapping.blankAnswersField})"
                                } else {
                                    "未能自动识别全部必需字段，请手动指定题干与答案列"
                                },
                                style = DW.LabelSmall.copy(
                                    color = if (mapping.isComplete) t.ok else t.ac,
                                    fontSize = 11.sp
                                ),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            if (currentPreview.detectedFields.isNotEmpty()) {
                                V19ActionButton(
                                    text = if (showMappingEditor) "收起映射" else "调整映射",
                                    t = t,
                                    onClick = { showMappingEditor = !showMappingEditor }
                                )
                            }
                        }

                        if (showMappingEditor && currentPreview.detectedFields.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            FieldSelectorRow(
                                label = "题干字段（必选）",
                                fields = currentPreview.detectedFields,
                                selected = mapping.stemField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(stemField = picked)
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldSelectorRow(
                                label = "答案字段（必选）",
                                fields = currentPreview.detectedFields,
                                selected = mapping.answerField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(answerField = picked)
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldSelectorRow(
                                label = "选项字段（可选，若已自动识别 A-D 分列可留空）",
                                fields = currentPreview.detectedFields,
                                selected = mapping.optionsField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(
                                        optionsField = if (mapping.optionsField == picked) null else picked,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next) }
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldSelectorRow(
                                label = "解析字段（可选）",
                                fields = currentPreview.detectedFields,
                                selected = mapping.analysisField,
                                t = t,
                                onSelect = { picked ->
                                    val next = mapping.copy(
                                        analysisField = if (mapping.analysisField == picked) null else picked,
                                        explicitOptionalFields = true
                                    )
                                    mapping = next
                                    selectedUri?.let { runPreview(it, selectedFileName, next) }
                                }
                            )
                        }
                    }

                    // ── Step 3: Sample Preview ──
                    if (currentPreview.sampleQuestions.isNotEmpty()) {
                        V19Card(t = t) {
                            Text(
                                text = "3. 解析样例预览（前 ${currentPreview.sampleQuestions.size} 题）",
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
                                                V19MicroBadge(q.questionType.displayLabel, t, tone = BadgeTone.ACCENT)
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
                                                text = "答案：${q.formatReferenceAnswer()}",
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
                                    "正在分批写入数据库与全文索引 ($progressProcessed / $progressTotal)…"
                                } else {
                                    "正在解析并写入题库…"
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
                            V19ActionButton(
                                text = if (commitResult != null) "已完成本次导入" else "开始导入本地题库",
                                t = t,
                                primary = commitResult == null,
                                enabled = commitResult == null &&
                                    mapping.isComplete &&
                                    selectedUri != null &&
                                    !isCleaningWithAi &&
                                    currentPreview.totalEstimatedRows > 0,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (isImporting || isCleaningWithAi || commitResult != null) return@V19ActionButton
                                    val uri = selectedUri ?: return@V19ActionButton
                                    val finalName = bankName.trim().ifBlank { currentPreview.suggestedBankName }
                                    val preParsed = preparedQuestions
                                    isImporting = true
                                    errorMessage = null
                                    progressProcessed = 0
                                    progressTotal = currentPreview.totalEstimatedRows
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                val repo = BankRepository.getInstance()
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
                                                "导入完成：新增 ${result.imported} 题",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } catch (e: Exception) {
                                            errorMessage = "导入失败：${e.message ?: "未知错误"}"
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
                            text = "导入完成：${result.bank.name}",
                            style = DW.TitleMedium.copy(color = t.ok, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "成功写入 ${result.imported} 题 · 跳过重复 ${result.skippedDuplicates} 题 · 解析失败 ${result.failedRows} 行",
                            style = DW.BodySmall.copy(color = t.ob)
                        )
                        Spacer(Modifier.height(10.dp))
                        V19ActionButton(
                            text = "查看该题库",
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
