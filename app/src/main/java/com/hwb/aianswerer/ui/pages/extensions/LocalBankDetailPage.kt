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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    onBack: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pageSize = 40

    var bank by remember(bankId) {
        val initial = if (isPreview) {
            BankMeta(id = bankId, name = "计算机网络示例题库", description = "示例", enabled = true, questionCount = 2)
        } else {
            null
        }
        mutableStateOf(initial)
    }
    var bankLoaded by remember(bankId) { mutableStateOf(isPreview) }

    LaunchedEffect(bankId, isPreview) {
        if (isPreview) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching { BankRepository.getInstance().getBank(bankId) }.getOrNull()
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
                    val all = BankRepository.getInstance().getAllQuestions(meta.id)
                    val json = BankExporter.exportBankToShirohaJson(meta, all)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("无法打开导出目标文件")
                    all.size
                }
                Toast.makeText(context, "已导出 $count 题（Shiroha JSON）", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "导出失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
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
                BankRepository.getInstance().getQuestionsPage(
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
                                BankRepository.getInstance().setBankEnabled(bankId, enable)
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
                                        "${current.questionCount} 题 · ${current.description}"
                                    } else {
                                        "共 ${current.questionCount} 道题目"
                                    },
                                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)
                                )
                            }
                            V19MicroBadge(
                                text = if (current.enabled) "已启用" else "已停用",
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
                                text = if (showRenameCard) "收起" else "编辑",
                                t = t,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    editingName = current.name
                                    editingDesc = current.description
                                    showRenameCard = !showRenameCard
                                }
                            )
                            V19ActionButton(
                                text = if (isExporting) "导出中…" else "导出 JSON",
                                t = t,
                                enabled = !isExporting && current.questionCount > 0,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val safeFileName = current.name
                                        .replace(Regex("""[\\/:*?"<>|]"""), "_")
                                        .ifBlank { "question_bank" }
                                    exportLauncher.launch("$safeFileName.json")
                                }
                            )
                            V19ActionButton(
                                text = "删除题库",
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
                                label = { Text("题库名称") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = editingDesc,
                                onValueChange = { editingDesc = it },
                                label = { Text("备注说明（可选）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            V19ActionButton(
                                text = "保存修改",
                                t = t,
                                primary = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val nextName = editingName.trim()
                                    if (nextName.isEmpty()) {
                                        Toast.makeText(context, "题库名称不能为空", Toast.LENGTH_SHORT).show()
                                        return@V19ActionButton
                                    }
                                    scope.launch {
                                        if (!isPreview) {
                                            withContext(Dispatchers.IO) {
                                                BankRepository.getInstance().updateBankMeta(bankId, nextName, editingDesc.trim())
                                            }
                                        }
                                        bank = bank?.copy(name = nextName, description = editingDesc.trim())
                                        showRenameCard = false
                                        Toast.makeText(context, "已更新题库信息", Toast.LENGTH_SHORT).show()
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
                            label = { Text("库内搜索题目、解析或分类") },
                            placeholder = { Text("输入关键词快速定位…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (searchQuery.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (isLoading) "正在检索…" else "当前匹配 ${questions.size}${if (hasMore) "+" else ""} 条",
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
                                    "未找到与「$searchQuery」匹配的题目。"
                                } else {
                                    "该题库暂无题目。"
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
                            text = if (isLoading) "加载中…" else "加载更多题目",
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
                title = "删除本地题库",
                message = "确定要删除「${current.name}」及其全部 ${current.questionCount} 道题目吗？此操作不可恢复。",
                confirmText = "确认删除",
                onConfirm = {
                    showDeleteBankConfirm = false
                    scope.launch {
                        if (!isPreview) {
                            withContext(Dispatchers.IO) {
                                BankRepository.getInstance().deleteBank(bankId)
                            }
                        }
                        Toast.makeText(context, "已删除题库「${current.name}」", Toast.LENGTH_SHORT).show()
                        onBack()
                    }
                },
                dismissText = "取消",
                onDismissAction = { showDeleteBankConfirm = false }
            )
        }

        val targetQuestion = pendingDeleteQuestion
        if (targetQuestion != null) {
            PremiumDialog(
                onDismiss = { pendingDeleteQuestion = null },
                title = "删除题目",
                message = "确定要从题库中删除这道题目吗？\n\n${targetQuestion.stem.take(80)}",
                confirmText = "删除",
                onConfirm = {
                    pendingDeleteQuestion = null
                    scope.launch {
                        if (!isPreview) {
                            withContext(Dispatchers.IO) {
                                BankRepository.getInstance().deleteQuestion(bankId, targetQuestion.id)
                            }
                            val refreshedBank = withContext(Dispatchers.IO) {
                                BankRepository.getInstance().getBank(bankId)
                            }
                            if (refreshedBank != null) bank = refreshedBank
                        }
                        questions = questions.filterNot { it.id == targetQuestion.id }
                        currentOffset = (currentOffset - 1).coerceAtLeast(0)
                        Toast.makeText(context, "已删除题目", Toast.LENGTH_SHORT).show()
                    }
                },
                dismissText = "取消",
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
                    text = question.questionType.displayLabel,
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
                Text("删除", style = DW.LabelSmall.copy(color = t.err, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold))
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
                text = "答案：${question.formatReferenceAnswer()}",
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
                text = "解析：${question.analysis}",
                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
