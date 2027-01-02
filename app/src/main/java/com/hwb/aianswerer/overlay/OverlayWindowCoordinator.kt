package com.hwb.aianswerer.overlay

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowManager
import com.hwb.aianswerer.FloatingWindowViewModel
import com.hwb.aianswerer.R
import com.hwb.aianswerer.SettingsService
import com.hwb.aianswerer.buildCollapsedAnswerSummary
import com.hwb.aianswerer.buildCollapsedCopyText
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.ui.components.WindowAContent
import com.hwb.aianswerer.ui.components.WindowBContent
import com.hwb.aianswerer.ui.components.WindowCContent
import com.hwb.aianswerer.ui.components.WindowDContent
import com.hwb.aianswerer.ui.theme.AIAnswererTheme
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ClipboardUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

internal enum class WindowDEditTarget { NONE, FOLLOW_UP, AUDIO_TRANSCRIPT }

internal class WindowDEditFocusState {
    var activeTarget: WindowDEditTarget = WindowDEditTarget.NONE
        private set

    fun activate(target: WindowDEditTarget) {
        activeTarget = target
    }

    fun releaseIfCurrent(target: WindowDEditTarget): Boolean {
        if (activeTarget != target) return false
        activeTarget = WindowDEditTarget.NONE
        return true
    }

    fun clear() {
        activeTarget = WindowDEditTarget.NONE
    }
}

/**
 * 悬浮窗 A / B / C / D ComposeView 生命周期与展开/收起过渡协调器。
 * 几何位置与拖拽交给 [OverlayWindowPositioner]，快捷动作由 [QuickActionFactory] 构建，
 * 底部拖入关闭热区由 [OverlayDismissZoneController] 独立管理。
 */
internal class OverlayWindowCoordinator(
    private val context: Context,
    private val overlayHost: ComposeOverlayHost,
    private val windowMgr: FloatingWindowManager,
    private val settings: SettingsService,
    private val viewModel: FloatingWindowViewModel,
    private val state: OverlayWindowState,
    private val positioner: OverlayWindowPositioner,
    private val dismissZone: OverlayDismissZoneController,
    private val quickActionFactory: QuickActionFactory,
    private val scope: CoroutineScope,
    private val onCaptureClick: () -> Unit,
    private val onCloseAnswer: () -> Unit,
    private val onCloseStatus: () -> Unit,
    private val onUpdateNotification: (isStealth: Boolean) -> Unit,
    private val onWindowDEditFinished: () -> Unit = {}
) {
    private var windowAView: ComposeView? = null
    private var windowBView: ComposeView? = null
    private var windowCView: ComposeView? = null
    private var windowDView: ComposeView? = null

    private var isArcExpanded: Boolean = false
    private val isDetailExpanded = mutableStateOf(false)
    private var pendingExpandAnim: Boolean = false
    private var pendingCFadeIn: Boolean = false
    private val windowDEditFocusState = WindowDEditFocusState()
    private val windowDFocusHandler = Handler(Looper.getMainLooper())
    private var pendingWindowDFocusRelease: Runnable? = null

    val isWindowDEditing: Boolean
        get() = windowDEditFocusState.activeTarget != WindowDEditTarget.NONE

    fun showFloatingWindow() {
        val bounds = positioner.currentBounds()
        val aSize = positioner.getAWindowSize().toFloat()
        val buttonSizePx = settings.floatButtonSizeDp.value * bounds.density
        val isStealth = settings.stealthMode.value

        viewModel.floatOffsetX.floatValue = bounds.clampCenterX(bounds.safeRight - aSize / 2f, aSize)
        viewModel.floatOffsetY.floatValue = bounds.clampTopY(bounds.safeTop + bounds.safeHeight * 0.30f, aSize)

        val aComposeView = overlayHost.createComposeView(context, isStealth) {
            AIAnswererTheme {
                WindowAContent(
                    buttonSize = settings.floatButtonSizeDp.value,
                    buttonAlpha = settings.floatButtonAlpha.value,
                    floatingStatus = viewModel.floatingStatus.value,
                    isRecording = viewModel.isRecording.value,
                    isImageCollecting = viewModel.isImageCollecting.value,
                    isAudioMode = viewModel.isAudioMode.value,
                    isAudioListening = viewModel.isAudioListening.value,
                    isLeftSide = viewModel.floatOffsetX.floatValue < positioner.currentBounds().centerX,
                    isDragging = state.isDraggingA.value,
                    onCaptureClick = onCaptureClick,
                    onLongPress = {
                        AppLog.d("FWS", "onLongPress triggered, isArcExpanded=$isArcExpanded")
                        isArcExpanded = !isArcExpanded
                        if (isArcExpanded) {
                            try {
                                ensureWindowB()
                            } catch (e: Exception) {
                                isArcExpanded = false
                                AppLog.e("FWS", "ensureWindowB failed", e)
                            }
                        } else {
                            // removeView 移出 Compose 回调，避免 snapshot 系统重入死锁
                            Handler(Looper.getMainLooper()).post { removeWindowB() }
                        }
                    },
                    onDragStart = {
                        state.isDraggingA.value = true
                        dismissZone.show(positioner.currentBounds())
                    },
                    onMove = { deltaX, deltaY -> positioner.dragWindowBy(deltaX, deltaY) },
                    onDragEnd = { _ ->
                        state.isDraggingA.value = false
                        positioner.handleDragEnd()
                    },
                    onDragCancel = {
                        state.isDraggingA.value = false
                        dismissZone.hide()
                    },
                    onMeasuredSize = { w, h ->
                        val prev = state.measuredSizeA
                        state.measuredSizeA = w to h
                        if (prev == null || abs(prev.first - w) > 1f || abs(prev.second - h) > 1f) {
                            positioner.syncB()
                            positioner.syncC()
                            positioner.positionWindowD()
                        }
                    },
                    longPressDurationMs = settings.longPressDuration.value.toLong()
                )

                // Window C/D lifecycle observer
                LaunchedEffect(Unit) {
                    var prevShow = false
                    snapshotFlow {
                        val hasLiveCaption = (viewModel.isAudioListening.value || viewModel.isAudioFinalizing.value) &&
                            viewModel.audioTranscript.value.isNotBlank()
                        Triple(
                            viewModel.showAnswer.value,
                            viewModel.statusMessage.value,
                            isDetailExpanded.value to hasLiveCaption
                        )
                    }.collect { (show, msg, flags) ->
                        val (expanded, hasLiveCaption) = flags
                        if (show && !prevShow && !expanded && settings.autoExpandAnswer.value) {
                            AppLog.d("FWS", "snapshotFlow: answer arrived, auto-expanding")
                            isDetailExpanded.value = true
                            prevShow = true
                            return@collect
                        }
                        prevShow = show
                        if (state.windowTransitionJob?.isActive == true) {
                            AppLog.d("FWS", "snapshotFlow: transition anim active, skip window ops")
                            return@collect
                        }
                        try {
                            syncWindows(show, msg, expanded, hasLiveCaption)
                        } catch (e: Exception) {
                            AppLog.e("FWS", "snapshotFlow collect failed", e)
                        }
                    }
                }

                // Stealth mode toggle observer
                LaunchedEffect(Unit) {
                    snapshotFlow { settings.stealthMode.value }
                        .distinctUntilChanged()
                        .collect { stealth ->
                            windowMgr.setAllStealthProtection(stealth)
                            windowMgr.setAllAlpha(if (stealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
                            listOfNotNull(
                                windowAView, windowBView, windowCView, windowDView, dismissZone.currentView()
                            ).forEach { view ->
                                view.importantForAccessibility = if (stealth) {
                                    View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                } else {
                                    View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                }
                            }
                            onUpdateNotification(stealth)
                        }
                }
            }
        }

        val aParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.A,
            buttonSizePx = buttonSizePx.toInt(),
            isStealth = isStealth
        )

        try {
            windowMgr.attachA(aComposeView, aParams, applySkipScreenshot = isStealth)
        } catch (e: Exception) {
            AppLog.e("FWS", "attachA failed — floating window unavailable", e)
            windowMgr.detachA()
            return
        }
        windowAView = aComposeView
        positioner.updateWindowAPosition()
    }

    fun syncWindows(
        show: Boolean = viewModel.showAnswer.value,
        msg: String? = viewModel.statusMessage.value,
        expanded: Boolean = isDetailExpanded.value,
        hasLiveCaption: Boolean = (viewModel.isAudioListening.value || viewModel.isAudioFinalizing.value) &&
            viewModel.audioTranscript.value.isNotBlank()
    ) {
        val hasContent = show || msg != null || hasLiveCaption
        AppLog.d("FWS", "syncWindows: showAnswer=$show statusMessage=$msg expanded=$expanded hasLiveCaption=$hasLiveCaption hasContent=$hasContent cView=${windowMgr.cView != null} dView=${windowMgr.dView != null}")
        if (show) {
            if (expanded) {
                if (windowMgr.cView != null) removeWindowC()
                if (windowMgr.dView == null) ensureWindowD()
            } else {
                if (windowMgr.dView != null) removeWindowD()
                if (windowMgr.cView == null) ensureWindowC()
            }
        } else if (msg != null || hasLiveCaption) {
            if (windowMgr.dView != null) removeWindowD()
            if (windowMgr.cView == null) ensureWindowC()
        } else {
            AppLog.d("FWS", "syncWindows: cleaning up windows")
            removeWindowD()
            removeWindowC()
        }
    }

    fun setWindowDFocusable(focusable: Boolean) {
        if (state.destroyed) return
        val wasEditing = isWindowDEditing
        if (!focusable) {
            cancelPendingWindowDFocusRelease()
            windowDEditFocusState.clear()
        }
        windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, focusable)
        if (!focusable && wasEditing) onWindowDEditFinished()
    }

    private fun updateWindowDEditTarget(target: WindowDEditTarget, focused: Boolean) {
        if (state.destroyed) return
        if (focused) {
            cancelPendingWindowDFocusRelease()
            if (windowDEditFocusState.activeTarget != WindowDEditTarget.NONE ||
                windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, true)
            ) {
                windowDEditFocusState.activate(target)
            }
        } else if (windowDEditFocusState.activeTarget == target) {
            // Compose can report the old field's blur just before reporting the new
            // field's focus. Let that handoff finish before restoring NOT_FOCUSABLE.
            cancelPendingWindowDFocusRelease()
            lateinit var release: Runnable
            release = Runnable {
                if (pendingWindowDFocusRelease === release &&
                    windowDEditFocusState.releaseIfCurrent(target)
                ) {
                    pendingWindowDFocusRelease = null
                    windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, false)
                    onWindowDEditFinished()
                }
            }
            pendingWindowDFocusRelease = release
            windowDFocusHandler.postDelayed(release, 120L)
        }
    }

    private fun cancelPendingWindowDFocusRelease() {
        pendingWindowDFocusRelease?.let(windowDFocusHandler::removeCallbacks)
        pendingWindowDFocusRelease = null
    }

    fun destroyAll() {
        state.windowTransitionJob?.cancel()
        state.windowTransitionJob = null
        cancelPendingWindowDFocusRelease()
        windowDEditFocusState.clear()
        windowMgr.setWindowFocusable(FloatingWindowManager.WindowId.D, false)
        dismissZone.destroy()
        windowMgr.detachD()
        windowMgr.detachC()
        windowMgr.detachB()
        windowMgr.detachA()

        overlayHost.disposeView(windowDView)
        overlayHost.disposeView(windowCView)
        overlayHost.disposeView(windowBView)
        overlayHost.disposeView(windowAView)

        windowDView = null
        windowCView = null
        windowBView = null
        windowAView = null
    }

    // ── Window B ───────────────────────────────────────────────────────

    private fun ensureWindowB() {
        AppLog.d("FWS", "ensureWindowB: start")
        if (windowMgr.bView != null) {
            AppLog.d("FWS", "ensureWindowB: already exists, return")
            return
        }

        val bounds = positioner.currentBounds()
        val buttonSizePx = settings.floatButtonSizeDp.value * bounds.density
        val isStealth = settings.stealthMode.value

        val bComposeView = overlayHost.createComposeView(context, isStealth) {
            AIAnswererTheme {
                val isLeftNow = viewModel.floatOffsetX.floatValue < positioner.currentBounds().centerX
                WindowBContent(
                    t = sandboxTheme(),
                    actions = quickActionFactory.buildQuickActions(),
                    scale = 1f,
                    isLeftSide = isLeftNow,
                    transformOrigin = if (isLeftNow) TransformOrigin(0f, 0.5f) else TransformOrigin(1f, 0.5f),
                    onMeasuredSize = { w, h ->
                        AppLog.d("FWS", "WindowB onMeasuredSize: $w x $h")
                        if (w > 0f && h > 0f) {
                            val prev = state.measuredSizeB
                            state.measuredSizeB = w to h
                            if (prev == null || abs(prev.first - w) > 1f || abs(prev.second - h) > 1f) {
                                positioner.syncB()
                                positioner.syncC()
                                positioner.positionWindowD()
                            }
                        }
                    }
                )
            }
        }

        val bParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.B,
            buttonSizePx = buttonSizePx.toInt(),
            isStealth = isStealth
        )

        var attachBOk = false
        try {
            windowMgr.attachB(bComposeView, bParams, applySkipScreenshot = isStealth)
            attachBOk = windowMgr.bView != null
        } catch (e: Exception) {
            AppLog.e("FWS", "attachB failed", e)
        }

        if (!attachBOk) {
            AppLog.e("FWS", "ensureWindowB: attachB failed, window not created")
            overlayHost.disposeView(bComposeView)
            isArcExpanded = false
            return
        }
        windowBView = bComposeView
        state.measuredSizeB = null
        positioner.syncB()
        positioner.syncC()
        positioner.positionWindowD()
    }

    private fun removeWindowB() {
        windowMgr.detachB()
        overlayHost.disposeView(windowBView)
        windowBView = null
        state.measuredSizeB = null
        positioner.syncC()
        positioner.positionWindowD()
    }

    // ── Window C ───────────────────────────────────────────────────────

    private fun ensureWindowC() {
        AppLog.d("FWS", "ensureWindowC: start")
        if (windowMgr.cView != null) {
            AppLog.d("FWS", "ensureWindowC: already exists, return")
            return
        }

        val density = context.resources.displayMetrics.density
        val buttonSizePx = settings.floatButtonSizeDp.value * density
        val isStealth = settings.stealthMode.value
        val answerMode = viewModel.showAnswer.value
        if (answerMode) {
            if (state.measuredWindowCHeight == null) {
                state.measuredWindowCHeight = (FWDims.cardCompactInitHeight.value * density)
            }
        } else {
            state.measuredWindowCHeight = (FWDims.cardStatusInitHeight.value * density)
        }

        val cComposeView = overlayHost.createComposeView(context, isStealth) {
            AIAnswererTheme {
                WindowCContent(
                    showAnswer = viewModel.showAnswer.value,
                    hasAnswer = hasCardContent(),
                    statusMessage = viewModel.statusMessage.value,
                    floatingStatus = viewModel.floatingStatus.value,
                    cardAlpha = settings.floatCardAlpha.value,
                    recordingCaptureCount = viewModel.recordingCaptureCount.value,
                    isRecording = viewModel.isRecording.value,
                    isProcessingRecording = viewModel.isProcessingRecording.value,
                    isAudioListening = viewModel.isAudioListening.value || viewModel.isAudioFinalizing.value,
                    audioTranscript = viewModel.audioTranscript.value,
                    onCloseAnswer = onCloseAnswer,
                    onCloseStatus = onCloseStatus,
                    onMeasuredHeight = { h ->
                        AppLog.d("FWS", "WindowC measuredHeight=$h (was=${state.measuredWindowCHeight})")
                        val upper = FWDims.cardCompactMaxHeight.value * density
                        if (h < upper - 1f) {
                            state.measuredWindowCHeight = h
                        }
                        positioner.syncC()
                        if (pendingCFadeIn) {
                            pendingCFadeIn = false
                            val target = if (settings.stealthMode.value) {
                                Constants.STEALTH_ALPHA
                            } else {
                                Constants.VISIBLE_ALPHA
                            }
                            windowMgr.setAlpha(windowMgr.cView, 0f)
                            windowMgr.animateWindowAlpha(
                                scope = scope,
                                view = windowMgr.cView,
                                from = 0f,
                                to = target,
                                durationMs = 90L
                            )
                        }
                    },
                    onDismissRequest = { removeWindowC() },
                    isExpanded = isDetailExpanded.value,
                    onToggleExpanded = { expanded -> isDetailExpanded.value = expanded },
                    summaryText = buildCollapsedAnswerSummary(
                        copyTexts = viewModel.paginatedCopyTexts.value.ifEmpty {
                            viewModel.recordingCopyTexts.value
                        },
                        fallbackAnswer = viewModel.answerText.value,
                        prefix = context.getString(R.string.float_answer_title) + ":"
                    ),
                    onCopyAnswer = {
                        val text = buildCollapsedCopyText(
                            copyTexts = viewModel.paginatedCopyTexts.value.ifEmpty {
                                viewModel.recordingCopyTexts.value
                            },
                            fallbackAnswer = viewModel.answerText.value
                        )
                        if (text.isNotBlank()) {
                            ClipboardUtil.copyToClipboard(context, text)
                        }
                    },
                    sourceBadge = viewModel.answerSourceBadges.value[1],
                    cardWidthDp = state.windowCardWidthDp.floatValue.dp,
                    maxHeightDp = state.windowCMaxHeightDp.floatValue.dp
                )
            }
        }

        val cParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.C,
            buttonSizePx = buttonSizePx.toInt(),
            isStealth = isStealth
        )

        var attachCOk = false
        try {
            windowMgr.attachC(cComposeView, cParams, applySkipScreenshot = settings.stealthMode.value)
            attachCOk = windowMgr.cView != null
        } catch (e: Exception) {
            AppLog.e("FWS", "attachC failed", e)
        }

        if (!attachCOk) {
            AppLog.e("FWS", "ensureWindowC: attachC failed, window not created")
            overlayHost.disposeView(cComposeView)
            return
        }
        windowCView = cComposeView
        positioner.syncC()
    }

    private fun removeWindowC() {
        AppLog.d("FWS", "removeWindowC called! cView=${windowMgr.cView != null}")
        windowMgr.detachC()
        overlayHost.disposeView(windowCView)
        windowCView = null
        pendingCFadeIn = false
    }

    // ── Window D ───────────────────────────────────────────────────────

    private fun ensureWindowD() {
        if (windowMgr.dView != null) return
        AppLog.d("FWS", "ensureWindowD: start")

        val density = context.resources.displayMetrics.density

        val dComposeView = overlayHost.createComposeView(context, settings.stealthMode.value) {
            AIAnswererTheme {
                WindowDContent(
                    hasAnswer = hasCardContent(),
                    paginatedAnswers = viewModel.paginatedAnswers.value,
                    recordingAnswers = viewModel.recordingAnswers.value,
                    isRecording = viewModel.isRecording.value,
                    isProcessingRecording = viewModel.isProcessingRecording.value,
                    recordingProcessedCount = viewModel.recordingProcessedCount.value,
                    recordingCaptureCount = viewModel.recordingCaptureCount.value,
                    imageCaptureCount = viewModel.imageCaptureCount.value,
                    isImageResult = viewModel.isImageResultActive.value,
                    onCopyRecordingAnswer = { text -> ClipboardUtil.copyToClipboard(context, text) },
                    onCloseAnswer = onCloseAnswer,
                    onMeasuredHeight = { h ->
                        AppLog.d("FWS", "WindowD measuredHeight=$h")
                        state.measuredWindowDHeight = h
                        if (state.windowTransitionJob?.isActive != true) {
                            positionOrExpandWindowD()
                        }
                    },
                    cardAlpha = settings.floatCardAlpha.value,
                    onCollapse = { collapseWindowD() },
                    followUpTurns = viewModel.followUpTurns.value,
                    isFollowUpLoading = viewModel.isFollowUpLoading.value,
                    followUpError = viewModel.followUpError.value,
                    isFollowUpInputVisible = viewModel.isFollowUpInputVisible.value,
                    onToggleFollowUpInput = { visible ->
                        viewModel.isFollowUpInputVisible.value = visible
                        if (!visible) updateWindowDEditTarget(WindowDEditTarget.FOLLOW_UP, false)
                    },
                    onFollowUpInputFocusChanged = { focused ->
                        updateWindowDEditTarget(WindowDEditTarget.FOLLOW_UP, focused)
                    },
                    onSubmitFollowUp = if (BankConfig.isOfflineOnly()) null else { question -> viewModel.submitFollowUp(question) },
                    audioTranscriptEditor = viewModel.audioTranscriptEditor.value,
                    isAudioQuestion = viewModel.isAudioQuestion.value,
                    isAudioSubmitting = viewModel.isAudioSubmitting.value,
                    audioSubmitError = viewModel.audioSubmitError.value,
                    onAudioTranscriptChange = { viewModel.audioTranscriptEditor.value = it },
                    onAudioTranscriptFocusChanged = { focused ->
                        updateWindowDEditTarget(WindowDEditTarget.AUDIO_TRANSCRIPT, focused)
                    },
                    onSubmitAudioTranscript = { viewModel.submitEditedAudioTranscript(viewModel.answerFetcher) },
                    answerSourceBadges = viewModel.answerSourceBadges.value,
                    savedQuestionNums = viewModel.savedBankQuestionNums.value,
                    onSaveToLocalBank = { slotNum -> viewModel.saveQuestionToLocalBank(slotNum) },
                    onRetryWithMainModel = if (viewModel.canRetryWithMainModel.value) {
                        { viewModel.retryWithMainModel() }
                    } else null,
                    isRetryingWithMainModel = viewModel.isRetryingWithMainModel.value,
                    retryError = viewModel.retryError.value,
                    cardWidthDp = state.windowCardWidthDp.floatValue.dp,
                    maxHeightDp = state.windowDMaxHeightDp.floatValue.dp
                )
            }
        }

        val dParams = windowMgr.createLayoutParams(
            windowId = FloatingWindowManager.WindowId.D,
            buttonSizePx = (settings.floatButtonSizeDp.value * density).toInt(),
            isStealth = settings.stealthMode.value
        )
        try {
            windowMgr.attachD(dComposeView, dParams, applySkipScreenshot = settings.stealthMode.value)
        } catch (e: Exception) {
            AppLog.e("FWS", "attachD failed", e)
            overlayHost.disposeView(dComposeView)
            windowDView = null
            state.measuredWindowDHeight = null
            return
        }
        windowDView = dComposeView
        state.measuredWindowDHeight = null
        pendingExpandAnim = true
        positioner.positionWindowD()
    }

    private fun positionOrExpandWindowD() {
        if (pendingExpandAnim && state.measuredWindowDHeight != null) {
            pendingExpandAnim = false
            val layout = positioner.computeWindowDLayout() ?: return
            val startH = (state.measuredWindowCHeight ?: (FWDims.cardCompactInitHeight.value * layout.density))
                .toInt().coerceIn(1, layout.height)
            val keepTop = layout.placedBelow
            val anchorY = if (keepTop) layout.y else layout.y + layout.height
            windowMgr.updateLayoutD(
                windowX = layout.x,
                windowY = if (keepTop) anchorY else (anchorY - startH).coerceAtLeast(layout.safeTop),
                width = layout.width,
                height = startH,
                alpha = 0f,
                screenW = layout.screenW,
                screenH = layout.screenH
            )
            state.windowTransitionJob?.cancel()
            state.windowTransitionJob = windowMgr.animateWindowHeight(
                scope = scope,
                view = windowMgr.dView,
                fromH = startH,
                toH = layout.height,
                keepTop = keepTop,
                anchorY = anchorY,
                fromAlpha = 0f,
                toAlpha = if (settings.stealthMode.value) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA,
                durationMs = 160L
            ) {
                if (state.destroyed) return@animateWindowHeight
                state.windowTransitionJob = null
                syncWindows()
            }
            return
        }
        positioner.positionWindowD()
    }

    private fun removeWindowD() {
        setWindowDFocusable(false)
        viewModel.isFollowUpInputVisible.value = false
        windowMgr.detachD()
        overlayHost.disposeView(windowDView)
        windowDView = null
        state.measuredWindowDHeight = null
        pendingExpandAnim = false
        isDetailExpanded.value = false
    }

    private fun collapseWindowD() {
        setWindowDFocusable(false)
        viewModel.isFollowUpInputVisible.value = false
        if (windowMgr.dView == null) {
            isDetailExpanded.value = false
            return
        }
        isDetailExpanded.value = false
        val dView = windowMgr.dView ?: return
        val dParams = windowMgr.dParams ?: return
        val fromH = dParams.height
        val fromY = dParams.y
        val density = context.resources.displayMetrics.density
        val toH = (state.measuredWindowCHeight ?: (FWDims.cardCompactInitHeight.value * density))
            .toInt().coerceAtLeast(1)
        val keepTop = windowMgr.aParams?.let { fromY > it.y } ?: true
        val anchorY = if (keepTop) fromY else fromY + fromH
        state.windowTransitionJob?.cancel()
        state.windowTransitionJob = windowMgr.animateWindowHeight(
            scope = scope,
            view = dView,
            fromH = fromH,
            toH = toH,
            keepTop = keepTop,
            anchorY = anchorY,
            fromAlpha = dParams.alpha,
            toAlpha = 0f,
            durationMs = 160L
        ) {
            if (state.destroyed) return@animateWindowHeight
            state.windowTransitionJob = null
            if (viewModel.showAnswer.value || viewModel.statusMessage.value != null) {
                pendingCFadeIn = true
                removeWindowD()
                if (windowMgr.cView == null) ensureWindowC()
                windowMgr.setAlpha(windowMgr.cView, 0f)
            } else {
                syncWindows()
            }
        }
    }

    private fun hasCardContent(): Boolean =
        viewModel.showAnswer.value && (
            viewModel.answerText.value != null ||
                viewModel.paginatedAnswers.value.isNotEmpty() ||
                viewModel.recordingAnswers.value.isNotEmpty()
            )
}
