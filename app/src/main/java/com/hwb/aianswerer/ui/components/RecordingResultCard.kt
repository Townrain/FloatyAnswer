package com.hwb.aianswerer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.ui.theme.floatingPanelBorder
import com.hwb.aianswerer.ui.theme.floatingPanelBrush
import com.hwb.aianswerer.ui.theme.mix
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private suspend fun FocusRequester.requestEditorFocus(windowInfo: WindowInfo): Boolean {
    withTimeoutOrNull(1_000L) {
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
    } ?: return false
    try {
        requestFocus()
    } catch (_: IllegalStateException) {
        // 视图可能在等待窗口焦点期间被移除。
        return false
    }
    // 等输入框建立输入连接，再请求显示键盘。
    withFrameNanos { }
    return true
}

// ===== extracted from FloatingWindowContent.kt =====

// =============================================================================
// RecordingResultCard — compact summary + expandable detail (from sandbox)
// =============================================================================

/**
 * 从完整答案文本中提取简短摘要（第一行非空内容）
 */
private fun extractShortAnswer(fullText: String): String {
    val lines = fullText.lines().filter { it.isNotBlank() }
    // 找到答案段 (【答案】或 **答案** 之后的内容)
    for (i in lines.indices) {
        val trimmed = lines[i].trim()
        if ((trimmed.startsWith("**答案") || trimmed.startsWith("【答案】")) && i + 1 < lines.size) {
            val answerLine = lines[i + 1].trim()
            if (answerLine.length in 1..60 && !answerLine.startsWith("**") && !answerLine.startsWith("【")) {
                return answerLine
            }
        }
    }
    // Fallback: 尝试找不含标记的短行作为摘要
    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.startsWith("**答案") || trimmed.startsWith("【答案】")) continue
        if (trimmed.length in 1..60 && !trimmed.startsWith("**") && !trimmed.startsWith("【")) {
            return trimmed
        }
    }
    return lines.firstOrNull()?.take(60) ?: "..."
}

@Composable
internal fun RecordingResultCard(
    t: com.hwb.aianswerer.ui.theme.Th,
    answers: List<Pair<Int, String>>,
    onClose: () -> Unit,
    onCopyAnswer: (String) -> Unit,
    isProcessing: Boolean = false,
    processedCount: Int = 0,
    totalCount: Int = 0,
    // 折叠功能：D 窗提供收起回调时，header 显示收起按钮（D 窗 → C 窗）
    onCollapse: (() -> Unit)? = null,
    // 悬浮窗内多轮追问状态与回调
    followUpTurns: List<FollowUpTurn> = emptyList(),
    isFollowUpLoading: Boolean = false,
    followUpError: String? = null,
    isFollowUpInputVisible: Boolean = false,
    onToggleFollowUpInput: ((Boolean) -> Unit)? = null,
    onFollowUpInputFocusChanged: ((Boolean) -> Unit)? = null,
    onSubmitFollowUp: ((String) -> Unit)? = null,
    audioTranscriptEditor: String = "",
    isAudioQuestion: Boolean = false,
    isAudioSubmitting: Boolean = false,
    audioSubmitError: String? = null,
    onAudioTranscriptChange: ((String) -> Unit)? = null,
    onAudioTranscriptFocusChanged: ((Boolean) -> Unit)? = null,
    onSubmitAudioTranscript: (() -> Unit)? = null,
    // 本地题库来源徽标（1-based 展示位 -> 文案）、一键存入本地题库与「改用主模型重答」回调
    answerSourceBadges: Map<Int, String> = emptyMap(),
    savedQuestionNums: Set<Int> = emptySet(),
    onSaveToLocalBank: ((Int) -> Unit)? = null,
    onRetryWithMainModel: (() -> Unit)? = null,
    isRetryingWithMainModel: Boolean = false,
    retryError: String? = null,
    maxHeightDp: androidx.compose.ui.unit.Dp = FWDims.cardMaxHeight
) {
    com.hwb.aianswerer.utils.AppLog.d("RRC", "RecordingResultCard: answers.size=${answers.size}")
    val cardR = FWDims.cardCornerRadius
    val cardShape = RoundedCornerShape(cardR)

    val currentOnFollowUpInputFocusChanged by rememberUpdatedState(onFollowUpInputFocusChanged)
    val currentOnAudioTranscriptFocusChanged by rememberUpdatedState(onAudioTranscriptFocusChanged)
    val focusRequester = remember { FocusRequester() }
    val audioTranscriptFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val windowInfo = LocalWindowInfo.current
    var draftQuestion by remember { mutableStateOf("") }
    var hadFocus by remember(isFollowUpInputVisible) { mutableStateOf(false) }
    var isFollowUpEditing by remember(isFollowUpInputVisible) { mutableStateOf(isFollowUpInputVisible) }
    var isAudioTranscriptEditing by remember(isAudioQuestion) { mutableStateOf(false) }
    var hadAudioTranscriptFocus by remember(isAudioQuestion) { mutableStateOf(false) }

    val finishAudioTranscriptEditing = {
        if (isAudioTranscriptEditing) {
            isAudioTranscriptEditing = false
            if (hadAudioTranscriptFocus) {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
            currentOnAudioTranscriptFocusChanged?.invoke(false)
        }
    }

    // Pagination state (always show expanded content, no collapse/expand toggle)
    val itemsPerPage = 1
    var curPage by remember { mutableStateOf(0) }
    LaunchedEffect(answers.size) { curPage = 0 }
    LaunchedEffect(answers) { draftQuestion = "" }

    // 卡片销毁（关闭或收起 D 窗）时始终通知 WindowManager 恢复 FLAG_NOT_FOCUSABLE
    DisposableEffect(Unit) {
        onDispose {
            currentOnFollowUpInputFocusChanged?.invoke(false)
            currentOnAudioTranscriptFocusChanged?.invoke(false)
        }
    }

    // 先允许窗口聚焦，再等系统确认窗口获得焦点，避免输入法与窗口切换时序冲突。
    // 若系统长时间拒绝赋予窗口焦点，自动退回不可聚焦态，避免劫持底层应用的返回键。
    LaunchedEffect(isFollowUpEditing, isFollowUpLoading) {
        if (isFollowUpEditing && !isFollowUpLoading) {
            currentOnFollowUpInputFocusChanged?.invoke(true)
            if (focusRequester.requestEditorFocus(windowInfo)) {
                keyboardController?.show()
            } else if (!windowInfo.isWindowFocused && !hadFocus) {
                isFollowUpEditing = false
                currentOnFollowUpInputFocusChanged?.invoke(false)
            }
        } else {
            currentOnFollowUpInputFocusChanged?.invoke(false)
        }
    }
    // Window D starts with FLAG_NOT_FOCUSABLE, so a text field cannot initiate its own
    // focus transition. The explicit edit action first enables the window, then focuses it.
    LaunchedEffect(isAudioTranscriptEditing) {
        if (isAudioTranscriptEditing) {
            currentOnAudioTranscriptFocusChanged?.invoke(true)
            if (audioTranscriptFocusRequester.requestEditorFocus(windowInfo)) {
                keyboardController?.show()
            } else if (!windowInfo.isWindowFocused && !hadAudioTranscriptFocus) {
                isAudioTranscriptEditing = false
                currentOnAudioTranscriptFocusChanged?.invoke(false)
            }
        } else {
            currentOnAudioTranscriptFocusChanged?.invoke(false)
        }
    }
    val totalPages = (answers.size + itemsPerPage - 1) / itemsPerPage
    val pageAnswers = answers.drop(curPage * itemsPerPage).take(itemsPerPage)

    Box(
        Modifier
            .shadow(12.dp, cardShape, spotColor = Color.Black.copy(alpha = t.mix(0.14f, 0.30f)))
            .clip(cardShape)
            .background(t.floatingPanelBrush())
            .border(if (t.isLiquidGlass) 1.dp else 0.75.dp, t.floatingPanelBorder(), cardShape)
            .heightIn(max = maxHeightDp)
    ) {
        Column {
            // Header: title + copy all + page nav + close
            Row(Modifier.fillMaxWidth().padding(horizontal = FWDims.cardPaddingH, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isProcessing) {
                        stringResource(R.string.recording_processing_header, processedCount, totalCount)
                    } else {
                        stringResource(R.string.recording_done_header, totalCount)
                    },
                    style = DW.BodyMedium.copy(fontWeight = FontWeight.SemiBold, color = t.ob),
                    modifier = Modifier.weight(1f)
                )
                Row {
                    if (onCollapse != null) {
                        // 折叠功能：收起回到紧凑 C 窗
                        Bouncy(onClick = onCollapse) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(t.ob.copy(alpha = t.mix(0.06f, 0.09f))),
                                contentAlignment = Alignment.Center) {
                                Icon(LocalIcons.ExpandLess, "收起", tint = t.osv, modifier = Modifier.size(14.dp))
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    CopyBtn(t, onCopy = {
                        onCopyAnswer(answers.joinToString("\n") { "${it.first}. ${extractShortAnswer(it.second)}" })
                    })
                    Spacer(Modifier.width(4.dp))
                    CloseBtn(t, onClose, isBusy = false)
                }
            }

            // Full expanded content: paginated questions with detail
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FWDims.cardPaddingH)
                    .padding(bottom = 8.dp)
            ) {
                if (isAudioQuestion && onAudioTranscriptChange != null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.ac.copy(alpha = t.mix(0.06f, 0.12f)))
                            .border(0.5.dp, t.ac.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.audio_transcript_editor_label),
                                modifier = Modifier.weight(1f).padding(end = 6.dp),
                                style = DW.LabelMedium.copy(color = t.ac, fontWeight = FontWeight.SemiBold)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!isAudioSubmitting) {
                                    Bouncy(onClick = {
                                        if (isAudioTranscriptEditing) {
                                            finishAudioTranscriptEditing()
                                        } else {
                                            if (!hadFocus) isFollowUpEditing = false
                                            isAudioTranscriptEditing = true
                                        }
                                    }) {
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(t.ac.copy(alpha = t.mix(0.14f, 0.20f)))
                                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                        ) {
                                            Text(
                                                text = stringResource(
                                                    if (isAudioTranscriptEditing) R.string.audio_transcript_edit_done
                                                    else R.string.audio_transcript_edit
                                                ),
                                                style = DW.LabelSmall.copy(color = t.ac, fontWeight = FontWeight.SemiBold)
                                            )
                                        }
                                    }
                                }
                                if (onSubmitAudioTranscript != null) {
                                    if (isAudioSubmitting) {
                                        Row(
                                            Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(t.ac.copy(alpha = t.mix(0.12f, 0.18f)))
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(11.dp),
                                                strokeWidth = 1.5.dp,
                                                color = t.ac
                                            )
                                            Text(
                                                text = stringResource(R.string.audio_transcript_submitting),
                                                style = DW.LabelSmall.copy(color = t.ac, fontWeight = FontWeight.SemiBold)
                                            )
                                        }
                                    } else {
                                        Bouncy(onClick = {
                                            finishAudioTranscriptEditing()
                                            onSubmitAudioTranscript()
                                        }) {
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(t.ac.copy(alpha = t.mix(0.14f, 0.20f)))
                                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.audio_transcript_submit),
                                                    style = DW.LabelSmall.copy(color = t.ac, fontWeight = FontWeight.SemiBold)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(t.mix(Color.White.copy(alpha = 0.78f), Color.White.copy(alpha = 0.06f)))
                                .border(0.5.dp, t.ac.copy(alpha = 0.16f), RoundedCornerShape(9.dp))
                                .clickable(enabled = !isAudioTranscriptEditing && !isAudioSubmitting) {
                                    if (!hadFocus) isFollowUpEditing = false
                                    isAudioTranscriptEditing = true
                                }
                        ) {
                            BasicTextField(
                                value = audioTranscriptEditor,
                                onValueChange = onAudioTranscriptChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(audioTranscriptFocusRequester)
                                    .onFocusChanged { focus ->
                                        if (focus.isFocused) {
                                            hadAudioTranscriptFocus = true
                                            currentOnAudioTranscriptFocusChanged?.invoke(true)
                                        } else if (hadAudioTranscriptFocus) {
                                            hadAudioTranscriptFocus = false
                                            isAudioTranscriptEditing = false
                                            currentOnAudioTranscriptFocusChanged?.invoke(false)
                                        }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 8.dp),
                                enabled = isAudioTranscriptEditing && !isAudioSubmitting,
                                textStyle = DW.BodySmall.copy(color = t.ob),
                                cursorBrush = SolidColor(t.p),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = {
                                    finishAudioTranscriptEditing()
                                    onSubmitAudioTranscript?.invoke()
                                }),
                                maxLines = 4,
                                decorationBox = { innerTextField ->
                                    Box {
                                        if (audioTranscriptEditor.isBlank()) {
                                            Text(
                                                text = stringResource(R.string.audio_transcript_editor_hint),
                                                style = DW.BodySmall.copy(color = t.osv)
                                            )
                                        }
                                        innerTextField()
                                    }
                                }
                            )
                        }
                        if (!audioSubmitError.isNullOrBlank() && !isAudioSubmitting) {
                            Spacer(Modifier.height(6.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(t.err.copy(alpha = t.mix(0.08f, 0.14f)))
                                    .border(0.5.dp, t.err.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = audioSubmitError,
                                    style = DW.LabelSmall.copy(color = t.err)
                                )
                            }
                        }
                    }
                }
                pageAnswers.forEachIndexed { localIdx, (num, fullText) ->
                    val slotNum = curPage * itemsPerPage + localIdx + 1
                    val sections = remember(fullText) { parseSections(fullText) }
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.mix(Color.White.copy(alpha = 0.60f), Color.White.copy(alpha = 0.04f)))
                        .border(0.5.dp, t.ac.copy(alpha = t.mix(0.08f, 0.04f)), RoundedCornerShape(12.dp))
                        .padding(10.dp)) {
                        Column {
                            val badge = answerSourceBadges[slotNum]
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.float_question_index, num), style = DW.LabelMedium.copy(color = t.osv, fontWeight = FontWeight.SemiBold))
                                    if (!badge.isNullOrBlank()) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(t.ok.copy(alpha = t.mix(0.14f, 0.22f)))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = localizeBankSourceBadge(badge),
                                                style = DW.LabelSmall.copy(
                                                    color = t.ok,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 10.sp
                                                )
                                            )
                                        }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (onSaveToLocalBank != null && !isProcessing && !isRetryingWithMainModel && badge != AnswerSource.LOCAL_BANK_EXACT.badgeLabel) {
                                        val isSaved = slotNum in savedQuestionNums
                                        Bouncy(onClick = { onSaveToLocalBank(slotNum) }) {
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(
                                                        if (isSaved) t.ok.copy(alpha = 0.14f)
                                                        else t.p.copy(alpha = t.mix(0.10f, 0.16f))
                                                    )
                                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (isSaved) R.string.bank_overlay_saved_label
                                                        else R.string.bank_overlay_save_action
                                                    ),
                                                    style = DW.LabelSmall.copy(
                                                        color = if (isSaved) t.ok else t.p,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 10.5.sp
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    CopyBtn(t, onCopy = { onCopyAnswer(fullText) })
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            sections.forEach { sec ->
                                if (sec.label.isNotBlank()) { Text(sec.label, style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)); Spacer(Modifier.height(2.dp)) }
                                when {
                                    sec.isAnswer -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                        .background(t.ok.copy(alpha = t.mix(0.08f, 0.12f))).padding(8.dp)) {
                                        Text(sec.content, style = DW.BodyMedium.copy(fontWeight = FontWeight.SemiBold, color = t.ob))
                                    }
                                    sec.isExplanation -> Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                        Box(Modifier.width(3.dp).heightIn(min = 24.dp).clip(RoundedCornerShape(2.dp)).background(t.p))
                                        Spacer(Modifier.width(8.dp))
                                        Text(sec.content, style = DW.LabelLarge.copy(color = t.osv), modifier = Modifier.weight(1f))
                                    }
                                    else -> Column {
                                        sec.content.split("\n").filter { it.isNotBlank() }.forEach { line ->
                                            val ok = line.contains("✓") || line.contains("√")
                                            Text(line.trim(), style = DW.LabelLarge.copy(
                                                fontWeight = if (ok) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (ok) t.ob else t.osv))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // M12: 获取中提示 — 剩余答案仍在生成，明确告知用户
                if (isProcessing) {
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.Center) {
                        Text(stringResource(R.string.recording_more_coming),
                            style = DW.LabelSmall.copy(color = t.osv))
                    }
                }

                // Pagination controls — 获取中不显示翻页（分页数=已获取答案数，避免"不可翻页"困惑），完成后才可翻页
                if (totalPages > 1 && !isProcessing) {
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        if (curPage > 0) {
                            Bouncy(onClick = { curPage-- }) {
                                Text("◀ ${stringResource(R.string.float_prev_page)}", style = DW.LabelMedium.copy(color = t.p), modifier = Modifier.padding(8.dp))
                            }
                        } else {
                            Text("◀ ${stringResource(R.string.float_prev_page)}", style = DW.LabelMedium.copy(color = t.ac.copy(alpha = 0.3f)), modifier = Modifier.padding(8.dp))
                        }
                        Text(" ${curPage + 1} / $totalPages ", style = DW.LabelSmall.copy(color = t.osv))
                        if (curPage < totalPages - 1) {
                            Bouncy(onClick = { curPage++ }) {
                                Text("${stringResource(R.string.float_next_page)} ▶", style = DW.LabelMedium.copy(color = t.p), modifier = Modifier.padding(8.dp))
                            }
                        } else {
                            Text("${stringResource(R.string.float_next_page)} ▶", style = DW.LabelMedium.copy(color = t.ac.copy(alpha = 0.3f)), modifier = Modifier.padding(8.dp))
                        }
                    }
                }

                // ── 多轮追问记录 ──
                if (followUpTurns.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    followUpTurns.forEach { turn ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    t.mix(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.05f))
                                )
                                .border(
                                    0.5.dp,
                                    t.p.copy(alpha = t.mix(0.18f, 0.22f)),
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(10.dp)
                        ) {
                            Column {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(t.p.copy(alpha = t.mix(0.10f, 0.16f)))
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "追问：${turn.question}",
                                            style = DW.LabelSmall.copy(
                                                color = t.p,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    CopyBtn(t, onCopy = { onCopyAnswer(turn.answer) })
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = turn.answer,
                                    style = DW.BodySmall.copy(color = t.ob)
                                )
                            }
                        }
                    }
                }

                // ── 追问加载提示 ──
                if (isFollowUpLoading) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(t.p.copy(alpha = t.mix(0.06f, 0.10f)))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.5.dp,
                            color = t.p
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "追问思考中…",
                            style = DW.LabelSmall.copy(color = t.osv)
                        )
                    }
                }

                // ── 追问错误提示 ──
                if (!followUpError.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(t.err.copy(alpha = t.mix(0.08f, 0.14f)))
                            .border(0.5.dp, t.err.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = followUpError,
                            style = DW.LabelSmall.copy(color = t.err)
                        )
                    }
                }

            }

            // ── 追问触发按钮 / 改用主模型重答 / 内联输入框 ──
            Box(Modifier.fillMaxWidth().padding(horizontal = FWDims.cardPaddingH).padding(bottom = 8.dp)) {
                if ((onSubmitFollowUp != null || onRetryWithMainModel != null || isRetryingWithMainModel || !retryError.isNullOrBlank()) && !isProcessing) {
                    Spacer(Modifier.height(8.dp))
                    if (!retryError.isNullOrBlank() && !isRetryingWithMainModel) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(t.err.copy(alpha = t.mix(0.08f, 0.14f)))
                                .border(0.5.dp, t.err.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.bank_overlay_retry_failed, retryError),
                                style = DW.LabelSmall.copy(color = t.err)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    if (isRetryingWithMainModel) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.ac.copy(alpha = t.mix(0.08f, 0.14f)))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = t.ac
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.bank_overlay_retrying_main_model),
                                style = DW.LabelMedium.copy(
                                    color = t.ac,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    } else if (!isFollowUpInputVisible) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            if (onRetryWithMainModel != null) {
                                Bouncy(onClick = onRetryWithMainModel) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(t.ac.copy(alpha = t.mix(0.12f, 0.18f)))
                                            .border(0.5.dp, t.ac.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                                            .padding(horizontal = 12.dp, vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = stringResource(R.string.bank_overlay_retry_main_model),
                                            style = DW.LabelMedium.copy(
                                                color = t.ac,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        )
                                    }
                                }
                            }
                            if (onSubmitFollowUp != null) {
                                Bouncy(onClick = {
                                    if (!hadAudioTranscriptFocus) finishAudioTranscriptEditing()
                                    onToggleFollowUpInput?.invoke(true)
                                }) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(t.p.copy(alpha = t.mix(0.12f, 0.18f)))
                                            .border(0.5.dp, t.p.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                                            .padding(horizontal = 14.dp, vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "继续追问",
                                            style = DW.LabelMedium.copy(
                                                color = t.p,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    } else if (onSubmitFollowUp != null) {
                        val submitDraft: () -> Unit = {
                            val trimmed = draftQuestion.trim()
                            if (trimmed.isNotBlank() && !isFollowUpLoading) {
                                draftQuestion = ""
                                isFollowUpEditing = false
                                if (hadFocus) focusManager.clearFocus(force = true)
                                currentOnFollowUpInputFocusChanged?.invoke(false)
                                onSubmitFollowUp(trimmed)
                            }
                        }
                        val canSend = draftQuestion.isNotBlank() && !isFollowUpLoading
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    t.mix(Color.White.copy(alpha = 0.88f), Color.White.copy(alpha = 0.08f))
                                )
                                .border(
                                    1.dp,
                                    t.p.copy(alpha = t.mix(0.28f, 0.35f)),
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clickable(enabled = !isFollowUpEditing && !isFollowUpLoading) {
                                        if (!hadAudioTranscriptFocus) finishAudioTranscriptEditing()
                                        isFollowUpEditing = true
                                    }
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (draftQuestion.isEmpty()) {
                                    Text(
                                        text = "输入追问内容…",
                                        style = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.65f))
                                    )
                                }
                                BasicTextField(
                                    value = draftQuestion,
                                    onValueChange = { draftQuestion = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                        .onFocusChanged { state ->
                                            if (state.isFocused) {
                                                hadFocus = true
                                                currentOnFollowUpInputFocusChanged?.invoke(true)
                                            } else if (hadFocus) {
                                                hadFocus = false
                                                isFollowUpEditing = false
                                                currentOnFollowUpInputFocusChanged?.invoke(false)
                                            }
                                        },
                                    enabled = isFollowUpEditing && !isFollowUpLoading,
                                    singleLine = true,
                                    textStyle = DW.BodySmall.copy(color = t.ob),
                                    cursorBrush = SolidColor(t.p),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { submitDraft() })
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (canSend) t.p
                                        else t.ob.copy(alpha = t.mix(0.08f, 0.12f))
                                    )
                                    .clickable(enabled = canSend) { submitDraft() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "发送",
                                    style = DW.LabelSmall.copy(
                                        color = if (canSend) t.p.contrastOnColor() else t.osv.copy(alpha = 0.45f),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(t.ob.copy(alpha = t.mix(0.06f, 0.09f)))
                                    .clickable {
                                        isFollowUpEditing = false
                                        if (hadFocus) focusManager.clearFocus(force = true)
                                        currentOnFollowUpInputFocusChanged?.invoke(false)
                                        onToggleFollowUpInput?.invoke(false)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "✕",
                                    style = DW.LabelSmall.copy(
                                        color = t.osv,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

// =============================================================================
// Preview — 录制结果卡片
// =============================================================================
@Preview(showBackground = true, widthDp = 360, heightDp = 560)
@Composable
private fun RecordingResultCardPreview() {
    Themed(LH) { t ->
        Box(Modifier.fillMaxWidth().background(t.bg1).padding(12.dp)) {
            RecordingResultCard(
                t = t,
                answers = listOf(1 to "【题目】这是示例题目\n【答案】B. 任天堂\n【解析】这是预览用的示例解析。"),
                onClose = {},
                onCopyAnswer = {},
                isProcessing = false,
                processedCount = 1,
                totalCount = 1
            )
        }
    }
}
