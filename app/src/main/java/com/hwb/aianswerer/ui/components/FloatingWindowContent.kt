package com.hwb.aianswerer.ui.components

import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.ui.icons.LocalIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import com.hwb.aianswerer.overlay.PillGestureStateMachine
import kotlinx.coroutines.Job
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.theme.*
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

// =============================================================================
// Window A — Pill button (always visible, draggable)
// =============================================================================

/**
 * Window A content: the primary always-visible pill button.
 * Drag gestures are handled internally and reported via [onMove]/[onDragEnd] so
 * the service can reposition the underlying WindowManager window.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WindowAContent(
    buttonSize: Int,
    buttonAlpha: Float,
    floatingStatus: FloatingStatus,
    isRecording: Boolean,
    isImageCollecting: Boolean,
    isLeftSide: Boolean,
    isDragging: Boolean,
    onCaptureClick: () -> Unit,
    onLongPress: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onDragEnd: (Boolean) -> Unit,
    onMeasuredSize: (Float, Float) -> Unit,
    onDragStart: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    longPressDurationMs: Long = AppConfig.getLongPressDuration().toLong(),
    isAudioMode: Boolean = false,
    isAudioListening: Boolean = false
) {
    val t = sandboxTheme()
    val density = LocalDensity.current
    val hostView = LocalView.current
    val scope = rememberCoroutineScope()

    var dragging by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    val longPressProgressAnim = remember { Animatable(0f) }
    var longPressJob by remember { mutableStateOf<Job?>(null) }

    val currentOnCaptureClick by rememberUpdatedState(onCaptureClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val currentOnMeasuredSize by rememberUpdatedState(onMeasuredSize)
    val currentIsLeftSide by rememberUpdatedState(isLeftSide)
    val currentLongPressDurationMs by rememberUpdatedState(longPressDurationMs)

    // 6dp screen-space drag slop: responsive drag start without conflicting with taps/long-presses
    val dragSlopPx = with(density) { 6.dp.toPx() }
    val gesture = remember(dragSlopPx) { PillGestureStateMachine(dragSlopPx = dragSlopPx) }

    val effectiveDragging = isDragging || dragging

    // Flush-docked to the left/right screen edge while idle; centered while dragging
    val targetHorizontalBias = when {
        effectiveDragging -> 0f
        isLeftSide -> -1f
        else -> 1f
    }
    val horizontalBias by animateFloatAsState(
        targetValue = targetHorizontalBias,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 900f),
        label = "pillDockBias"
    )

    val touchMod = Modifier.pointerInteropFilter { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture.onDown(event.rawX, event.rawY)
                isPressed = true
                longPressJob?.cancel()
                val durationMs = currentLongPressDurationMs.coerceAtLeast(150L)
                val ringDelayMs = PillGestureStateMachine.computeLongPressRingDelayMs(durationMs)
                val fillMs = (durationMs - ringDelayMs).toInt().coerceAtLeast(1)
                longPressJob = scope.launch {
                    longPressProgressAnim.snapTo(0f)
                    // 视觉进度环单独做动画；长按判定用独立计时器，避免系统关闭动画后提前触发。
                    val fillJob = launch {
                        delay(ringDelayMs)
                        longPressProgressAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = fillMs, easing = LinearEasing)
                        )
                    }
                    delay(durationMs)
                    fillJob.cancel()
                    if (gesture.onLongPressTimeout() == PillGestureStateMachine.Action.LongPressed) {
                        isPressed = false
                        hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        currentOnLongPress()
                        longPressProgressAnim.animateTo(0f, tween(FWAnim.progressDrainMs))
                    }
                }
                true
            }
            MotionEvent.ACTION_MOVE -> {
                when (val action = gesture.onMove(event.rawX, event.rawY)) {
                    is PillGestureStateMachine.Action.DragStarted -> {
                        longPressJob?.cancel()
                        longPressJob = null
                        isPressed = false
                        dragging = true
                        scope.launch { longPressProgressAnim.snapTo(0f) }
                        currentOnDragStart()
                        currentOnMove(action.initialDeltaX, action.initialDeltaY)
                    }
                    is PillGestureStateMachine.Action.DragMoved -> {
                        currentOnMove(action.deltaX, action.deltaY)
                    }
                    else -> Unit
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                longPressJob?.cancel()
                longPressJob = null
                isPressed = false
                scope.launch { longPressProgressAnim.snapTo(0f) }
                when (gesture.onUp()) {
                    PillGestureStateMachine.Action.Clicked -> currentOnCaptureClick()
                    PillGestureStateMachine.Action.DragEnded -> {
                        dragging = false
                        currentOnDragEnd(currentIsLeftSide)
                    }
                    PillGestureStateMachine.Action.ResetOnly -> {
                        dragging = false
                    }
                    else -> Unit
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressJob?.cancel()
                longPressJob = null
                isPressed = false
                scope.launch { longPressProgressAnim.snapTo(0f) }
                val action = gesture.onCancel()
                dragging = false
                if (action == PillGestureStateMachine.Action.DragCancelled) {
                    currentOnDragCancel()
                }
                true
            }
            else -> false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(touchMod),
        contentAlignment = BiasAlignment(horizontalBias, 0f)
    ) {
        Box(
            Modifier
                .wrapContentSize()
                .onGloballyPositioned { coords ->
                    currentOnMeasuredSize(coords.size.width.toFloat(), coords.size.height.toFloat())
                }
        ) {
            PillButton(
                t = t,
                status = floatingStatus,
                expandQuickButtons = false, // Window B managed separately
                isRecording = isRecording,
                isImageCollecting = isImageCollecting,
                isAudioMode = isAudioMode,
                isAudioListening = isAudioListening,
                buttonAlpha = buttonAlpha,
                isLeftSide = isLeftSide,
                isDragging = effectiveDragging,
                dragMod = Modifier,
                onCaptureClick = onCaptureClick,
                onLongPress = onLongPress,
                onQuickToggle = {}, // Window B toggled by service
                longPressDurationMs = longPressDurationMs,
                externalPressFeedback = true,
                isPressed = isPressed,
                longPressProgress = longPressProgressAnim.value
            )
        }
    }
}

// =============================================================================
// Window B — Quick-toggle panel
// =============================================================================

/**
 * Window B content: the quick-toggle action panel.
 * Positioned adjacent to Window A by the service; reports its measured size
 * so the service can update the WindowManager layout.
 */
@Composable
fun WindowBContent(
    t: Th,
    actions: List<QuickAction>,
    scale: Float,
    isLeftSide: Boolean,
    transformOrigin: TransformOrigin,
    onMeasuredSize: (Float, Float) -> Unit
) {
    Box(
        Modifier
            .wrapContentSize()
            .onGloballyPositioned { coords ->
                onMeasuredSize(coords.size.width.toFloat(), coords.size.height.toFloat())
            }
    ) {
        QuickToggles(
            t = t,
            actions = actions,
            scale = scale,
            isLeftSide = isLeftSide,
            transformOrigin = transformOrigin
        )
    }
}

// =============================================================================
// Window C — Answer/Status card (compact)
// =============================================================================

/**
 * Window C content: compact answer/status card.
 *
 * Shows a status message when [statusMessage] is set, or a minimal "Answer
 * ready" header when [hasAnswer] is true. The full answer detail is rendered
 * in Window D, which the service creates when [onToggleExpanded] is called
 * with `true`.
 */
@Composable
fun WindowCContent(
    showAnswer: Boolean,
    hasAnswer: Boolean,
    statusMessage: String?,
    floatingStatus: FloatingStatus,
    cardAlpha: Float,
    recordingCaptureCount: Int,
    isRecording: Boolean,
    isProcessingRecording: Boolean,
    onCloseAnswer: () -> Unit,
    onCloseStatus: () -> Unit,
    onMeasuredHeight: (Float) -> Unit,
    onDismissRequest: () -> Unit,
    isExpanded: Boolean,
    onToggleExpanded: (Boolean) -> Unit,
    // 折叠功能：收起态标题文本 = "答案:" + 第 1 题纯答案摘要（≤7 字符，超长省略号截断）
    summaryText: String? = null,
    /** C 窗摘要卡的真实复制回调；为 null 时隐藏复制按钮，避免空回调假装复制成功。 */
    onCopyAnswer: (() -> Unit)? = null,
    /** 本地题库来源徽标（如 "题库精确"），null 时不展示。 */
    sourceBadge: String? = null,
    isAudioListening: Boolean = false,
    audioTranscript: String = "",
    cardWidthDp: Dp = FWDims.cardWidthDp,
    maxHeightDp: Dp = FWDims.cardCompactMaxHeight
) {
    val t = sandboxTheme()
    val hasLiveCaption = isAudioListening && audioTranscript.isNotBlank()
    val showCard = showAnswer || statusMessage != null || hasLiveCaption
    Box(
        Modifier
            .width(cardWidthDp)
            .heightIn(max = maxHeightDp)
            .graphicsLayer { alpha = cardAlpha }
            .onGloballyPositioned { coords ->
                onMeasuredHeight(coords.size.height.toFloat())
            }
    ) {
        if (showCard) {
            when {
                // Status message with recording progress
                recordingCaptureCount > 0 && !showAnswer && statusMessage != null &&
                    (isRecording || isProcessingRecording) -> {
                    Card(
                        t = t,
                        answerText = null,
                        hasAnswer = false,
                        statusMessage = statusMessage,
                        status = floatingStatus,
                        onCopy = {},
                        onCloseAnswer = onCloseAnswer,
                        onCloseStatus = onCloseStatus
                    )
                }
                // Answer-ready notification：仅一行"答案:摘要"标题，不显示正文
                hasAnswer && showAnswer -> {
                    Card(
                        t = t,
                        answerText = null,
                        titleText = summaryText,
                        sourceBadge = sourceBadge,
                        hasAnswer = true,
                        statusMessage = null,
                        status = floatingStatus,
                        onCopy = onCopyAnswer ?: {},
                        showCopyBtn = onCopyAnswer != null,
                        onCloseAnswer = onCloseAnswer,
                        onCloseStatus = onCloseStatus,
                        // 折叠功能：C 窗显示展开按钮（→ D 窗完整答案）
                        showExpandBtn = true,
                        onExpand = { onToggleExpanded(!isExpanded) }
                    )
                }
                // Live speech transcript preview while audio listening is active
                hasLiveCaption -> {
                    LiveTranscriptStatusCard(
                        t = t,
                        headerMessage = statusMessage ?: androidx.compose.ui.res.stringResource(com.hwb.aianswerer.R.string.audio_live_transcript_label),
                        transcript = audioTranscript,
                        status = floatingStatus,
                        onClose = onCloseStatus
                    )
                }
                // Status message
                statusMessage != null -> {
                    Card(
                        t = t,
                        answerText = null,
                        hasAnswer = false,
                        statusMessage = statusMessage,
                        status = floatingStatus,
                        onCopy = {},
                        onCloseAnswer = onCloseAnswer,
                        onCloseStatus = onCloseStatus
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTranscriptStatusCard(
    t: Th,
    headerMessage: String,
    transcript: String,
    status: FloatingStatus,
    onClose: () -> Unit
) {
    val shape = RoundedCornerShape(FWDims.cardCornerRadius)
    val isBusy = status in listOf(
        FloatingStatus.Capturing,
        FloatingStatus.Recognizing,
        FloatingStatus.Searching,
        FloatingStatus.GettingAnswer
    )
    Box(
        Modifier
            .fillMaxWidth()
            .shadow(12.dp, shape, spotColor = Color.Black.copy(alpha = t.mix(0.14f, 0.30f)))
            .clip(shape)
            .background(t.floatingPanelBrush())
            .border(1.dp, t.floatingPanelBorder(), shape)
            .padding(horizontal = FWDims.cardPaddingH, vertical = 10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(t.ok)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = headerMessage,
                        style = DW.LabelMedium.copy(color = t.osv),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                CloseBtn(t, onClose, isBusy = isBusy)
            }
            Text(
                text = transcript.takeLast(140),
                style = DW.BodySmall.copy(color = t.ob),
                maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

// =============================================================================
// Window D — Answer detail (expanded content)
// =============================================================================

/**
 * Window D content: full answer detail for paginated/recording answers.
 *
 * Rendered as a [RecordingResultCard] that fills the window width.
 * The service manages this window's position below Window C.
 */
@Composable
fun WindowDContent(
    hasAnswer: Boolean,
    paginatedAnswers: List<Pair<Int, String>>,
    recordingAnswers: List<Pair<Int, String>>,
    isRecording: Boolean,
    isProcessingRecording: Boolean,
    recordingProcessedCount: Int,
    recordingCaptureCount: Int,
    imageCaptureCount: Int = 0,
    /** P0-5: 多图结果展示中 — header 总数用进站截图数；普通单图模式用答案数，避免"共 0 题" */
    isImageResult: Boolean = false,
    onCopyRecordingAnswer: (String) -> Unit,
    onCloseAnswer: () -> Unit,
    onMeasuredHeight: (Float) -> Unit,
    cardAlpha: Float = 1.0f,
    // 折叠功能：收起回到紧凑 C 窗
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
    answerSourceBadges: Map<Int, String> = emptyMap(),
    savedQuestionNums: Set<Int> = emptySet(),
    onSaveToLocalBank: ((Int) -> Unit)? = null,
    onRetryWithMainModel: (() -> Unit)? = null,
    isRetryingWithMainModel: Boolean = false,
    retryError: String? = null,
    cardWidthDp: Dp = FWDims.cardWidthDp,
    maxHeightDp: Dp = FWDims.cardMaxHeight
) {
    val t = sandboxTheme()
    // M11: 处理中（partial 展示）也允许显示答案卡，配合状态消息 x/N 显示进度
    val displayAnswers = when {
        paginatedAnswers.isNotEmpty() -> paginatedAnswers
        recordingAnswers.isNotEmpty() && !isRecording -> recordingAnswers
        else -> emptyList()
    }

    Box(
        Modifier
            .width(cardWidthDp)
            .heightIn(max = maxHeightDp)
            .graphicsLayer { alpha = cardAlpha }
            .onGloballyPositioned { coords ->
                onMeasuredHeight(coords.size.height.toFloat())
            }
    ) {
        if (displayAnswers.isNotEmpty()) {
            RecordingResultCard(
                t = t,
                answers = displayAnswers,
                onClose = onCloseAnswer,
                onCopyAnswer = onCopyRecordingAnswer,
                // M11: 处理中（partial 展示）时 header 显示"处理中 (x/N)"，全部完成后才显示"全部完成"
                isProcessing = isProcessingRecording,
                processedCount = recordingProcessedCount,
                // P0-5: 总数来源与展示内容一致 — 多图结果用进站截图数；
                //       录制结果（recordingAnswers 非空，stop 后 isRecording=false）用 recordingCaptureCount；
                //       普通单图答案用答案数，避免 header 显示"共 0 题"或残留计数
                totalCount = when {
                    isImageResult -> imageCaptureCount
                    isRecording -> recordingCaptureCount
                    recordingAnswers.isNotEmpty() -> recordingCaptureCount
                    else -> paginatedAnswers.size
                },
                onCollapse = onCollapse,
                followUpTurns = followUpTurns,
                isFollowUpLoading = isFollowUpLoading,
                followUpError = followUpError,
                isFollowUpInputVisible = isFollowUpInputVisible,
                onToggleFollowUpInput = onToggleFollowUpInput,
                onFollowUpInputFocusChanged = onFollowUpInputFocusChanged,
                onSubmitFollowUp = onSubmitFollowUp,
                audioTranscriptEditor = audioTranscriptEditor,
                isAudioQuestion = isAudioQuestion,
                isAudioSubmitting = isAudioSubmitting,
                audioSubmitError = audioSubmitError,
                onAudioTranscriptChange = onAudioTranscriptChange,
                onAudioTranscriptFocusChanged = onAudioTranscriptFocusChanged,
                onSubmitAudioTranscript = onSubmitAudioTranscript,
                answerSourceBadges = answerSourceBadges,
                savedQuestionNums = savedQuestionNums,
                onSaveToLocalBank = onSaveToLocalBank,
                onRetryWithMainModel = onRetryWithMainModel,
                isRetryingWithMainModel = isRetryingWithMainModel,
                retryError = retryError,
                maxHeightDp = maxHeightDp
            )
        }
    }
}

// =============================================================================
// Previews — 假数据，不触碰 WindowManager / Service / MediaProjection
// =============================================================================
@Preview(name = "Window A · 悬浮球", showBackground = true, widthDp = 160, heightDp = 120)
@Composable
private fun WindowAPreview() {
    Themed(LH) {
        Box(Modifier.background(LH.bg1).padding(16.dp)) {
            WindowAContent(
                buttonSize = 40,
                buttonAlpha = 1f,
                floatingStatus = FloatingStatus.Idle,
                isRecording = false,
                isImageCollecting = false,
                isAudioListening = false,
                isLeftSide = true,
                isDragging = false,
                onCaptureClick = {},
                onLongPress = {},
                onMove = { _, _ -> },
                onDragEnd = {},
                onMeasuredSize = { _, _ -> },
                longPressDurationMs = 500L
            )
        }
    }
}

@Preview(name = "Window B · 快捷面板", showBackground = true, widthDp = 300, heightDp = 90)
@Composable
private fun WindowBPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(8.dp)) {
            WindowBContent(
                t = t,
                actions = previewQuickActions(),
                scale = 1f,
                isLeftSide = true,
                transformOrigin = TransformOrigin(0f, 0.5f),
                onMeasuredSize = { _, _ -> }
            )
        }
    }
}

@Preview(name = "Window C · 收起态答案摘要", showBackground = true, widthDp = 380)
@Composable
private fun WindowCPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(8.dp)) {
            WindowCContent(
                showAnswer = true,
                hasAnswer = true,
                statusMessage = null,
                floatingStatus = FloatingStatus.Success,
                cardAlpha = 1f,
                recordingCaptureCount = 0,
                isRecording = false,
                isProcessingRecording = false,
                onCloseAnswer = {},
                onCloseStatus = {},
                onMeasuredHeight = {},
                onDismissRequest = {},
                isExpanded = false,
                onToggleExpanded = {},
                summaryText = "答案: B. 任天堂"
            )
        }
    }
}

@Preview(name = "Window D · 展开答案", showBackground = true, widthDp = 380, heightDp = 520)
@Composable
private fun WindowDPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(8.dp)) {
            WindowDContent(
                hasAnswer = true,
                paginatedAnswers = listOf(1 to "示例题目\n【答案】B. 任天堂\n【解析】这是预览用的示例解析。"),
                recordingAnswers = emptyList(),
                isRecording = false,
                isProcessingRecording = false,
                recordingProcessedCount = 0,
                recordingCaptureCount = 0,
                onCopyRecordingAnswer = {},
                onCloseAnswer = {},
                onMeasuredHeight = {},
                cardAlpha = 1f
            )
        }
    }
}
