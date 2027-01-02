package com.hwb.aianswerer.ui.components

import com.hwb.aianswerer.models.FloatingStatus
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.theme.AudioModeTeal
import com.hwb.aianswerer.ui.theme.AudioModeTealDark
import com.hwb.aianswerer.ui.theme.AudioModeTealLight
import com.hwb.aianswerer.ui.theme.ErrorRedLight
import com.hwb.aianswerer.ui.theme.ImageCollectingPurple
import com.hwb.aianswerer.ui.theme.ImageCollectingPurpleDark
import com.hwb.aianswerer.ui.theme.ImageCollectingPurpleLight
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.RecordingRed
import com.hwb.aianswerer.ui.theme.RecordingRedDark
import com.hwb.aianswerer.ui.theme.SuccessGreen
import com.hwb.aianswerer.ui.theme.SuccessGreenLight
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.ui.icons.LocalIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ===== extracted from FloatingWindowContent.kt =====

// ===== 点击逻辑解析（纯函数，可测试）=====

internal enum class PillClickAction {
    CaptureOnly,
    QuickToggleOnly,
    QuickToggleAndCapture
}

internal fun resolvePillClickAction(
    expandQuickButtons: Boolean,
    isRecording: Boolean
) = when {
    expandQuickButtons && isRecording -> PillClickAction.QuickToggleAndCapture
    expandQuickButtons -> PillClickAction.QuickToggleOnly
    else -> PillClickAction.CaptureOnly
}

/** 按钮缩放合成: success弹跳 × 拖拽反馈 × 录制脉冲 */
internal fun computeButtonScale(successScale: Float, dragScale: Float, recordingPulse: Float): Float {
    return successScale * dragScale * recordingPulse
}

internal enum class BouncyState { Idle, Pressed, LongPressed, Released }

@Composable
internal fun Bouncy(
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    longPressDurationMs: Long = FWAnim.longPressDurationMs,
    suppressPress: Boolean = false,
    modifier: Modifier = Modifier,
    progressContent: (@Composable BoxScope.(Float) -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val scaleAnim = remember { Animatable(1f) }
    val progressAnim = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentLongPressDurationMs by rememberUpdatedState(longPressDurationMs)
    // M15: 拖动时抑制按压反馈——拖动已开始时按下不缩放，避免"想拖先被按"的干扰
    val currentSuppressPress by rememberUpdatedState(suppressPress)

    Box(
        modifier
            .wrapContentSize()
            .scale(scaleAnim.value)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        if (!currentSuppressPress) {
                            scaleAnim.snapTo(FWAnim.bouncyScale)
                        }
                        val progressJob = scope.launch {
                            delay(150)
                            progressAnim.animateTo(1f, tween((currentLongPressDurationMs - 150).toInt().coerceAtLeast(1)))
                        }
                        val released = tryAwaitRelease()
                        progressJob.cancel()
                        scope.launch {
                            scaleAnim.animateTo(1f, FWAnim.bouncyScaleSpring)
                        }
                        if (released) {
                            if (progressAnim.value >= 0.99f) {
                                currentOnLongPress?.invoke()
                                progressAnim.animateTo(0f, tween(FWAnim.progressDrainMs))
                            } else {
                                progressAnim.snapTo(0f)
                                currentOnClick()
                            }
                        } else {
                            progressAnim.snapTo(0f)
                        }
                    }
                )
            }
    ) {
        content()
        progressContent?.invoke(this, progressAnim.value)
    }
}

// PillVisual — 渐变背景 + 边框 + 图标色 (synced from sandbox)
// =============================================================================

internal data class PillVisual(
    val gradient: Brush,
    val border: Color,
    val iconTint: Color,
)

internal fun pillVisual(
    status: FloatingStatus,
    isRecording: Boolean,
    isImageCollecting: Boolean,
    t: Th,
    isAudioListening: Boolean = false,
    isAudioMode: Boolean = false
): PillVisual {
    return when {
        isImageCollecting -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(ImageCollectingPurple, ImageCollectingPurpleDark),
                Offset.Zero, Offset.Infinite
            ),
            border = ImageCollectingPurpleLight.copy(alpha = 0.45f),
            iconTint = Color.White.copy(alpha = 0.95f),
        )
        isRecording -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(RecordingRed, RecordingRedDark),
                Offset.Zero, Offset.Infinite
            ),
            border = ErrorRedLight.copy(alpha = 0.45f),
            iconTint = Color.White.copy(alpha = 0.95f),
        )
        status in listOf(
            FloatingStatus.Capturing, FloatingStatus.Recognizing,
            FloatingStatus.Searching, FloatingStatus.GettingAnswer
        ) -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(t.pd, t.p),
                Offset.Zero, Offset.Infinite
            ),
            border = t.w.copy(alpha = 0.12f),
            iconTint = t.w.copy(alpha = 0.95f),
        )
        status == FloatingStatus.Success -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(t.ok, SuccessGreenLight),
                Offset.Zero, Offset.Infinite
            ),
            border = t.ok.copy(alpha = 0.3f),
            iconTint = t.w.copy(alpha = 0.95f),
        )
        status == FloatingStatus.Error -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(t.err, ErrorRedLight),
                Offset.Zero, Offset.Infinite
            ),
            border = t.err.copy(alpha = 0.3f),
            iconTint = t.w.copy(alpha = 0.95f),
        )
        isAudioListening -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(t.ok, t.ok.copy(alpha = 0.78f)),
                Offset.Zero, Offset.Infinite
            ),
            border = t.ok.copy(alpha = 0.5f),
            iconTint = t.ok.contrastOnColor().copy(alpha = 0.95f),
        )
        isAudioMode -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(AudioModeTeal, AudioModeTealDark),
                Offset.Zero, Offset.Infinite
            ),
            border = AudioModeTealLight.copy(alpha = 0.45f),
            iconTint = Color.White.copy(alpha = 0.95f),
        )
        else -> PillVisual(
            gradient = Brush.linearGradient(
                listOf(t.p, t.pe),
                Offset.Zero, Offset.Infinite
            ),
            border = t.p.contrastOnColor().copy(alpha = 0.25f),
            iconTint = t.p.contrastOnColor().copy(alpha = 0.95f),
        )
    }
}


// =============================================================================
// rememberShimmerBrush (synced from sandbox)
// =============================================================================

@Composable
private fun rememberShimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val offset by transition.animateFloat(
        initialValue = -1f, targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(FWAnim.shimmerDurationMs, easing = LinearEasing), RepeatMode.Restart),
        label = "so"
    )
    return Brush.linearGradient(
        listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
        start = Offset(offset * 300f, 0f),
        end = Offset(offset * 300f + 150f, 0f)
    )
}

// ── pillShape constant ──
private val pillShape = RoundedCornerShape(FWDims.pillCornerRadius)


// =============================================================================
// 子组件 (synced from sandbox)
// =============================================================================

@Composable
internal fun PillButton(
    t: com.hwb.aianswerer.ui.theme.Th,
    status: FloatingStatus,
    expandQuickButtons: Boolean,
    isRecording: Boolean,
    isImageCollecting: Boolean,
    isAudioMode: Boolean = false,
    isAudioListening: Boolean = false,
    buttonAlpha: Float,
    isLeftSide: Boolean,
    isDragging: Boolean,
    dragMod: Modifier,
    onCaptureClick: () -> Unit,
    onLongPress: () -> Unit,
    onQuickToggle: () -> Unit,
    longPressDurationMs: Long = runCatching {
        com.hwb.aianswerer.config.AppConfig.getLongPressDuration().toLong()
    }.getOrDefault(FWAnim.longPressDurationMs),
    externalPressFeedback: Boolean = false,
    isPressed: Boolean = false,
    longPressProgress: Float = 0f
) {
    val density = LocalDensity.current
    val visual = remember(status, isRecording, isImageCollecting, isAudioMode, isAudioListening, t) {
        pillVisual(status, isRecording, isImageCollecting, t, isAudioListening, isAudioMode)
    }
    val isBusy = status in listOf(FloatingStatus.Capturing, FloatingStatus.Recognizing, FloatingStatus.Searching, FloatingStatus.GettingAnswer)

    val shimmerBrush = if (isBusy) rememberShimmerBrush() else null

    // Edge-docked silhouette: slightly tighter bezel-side corners when resting at the edge,
    // smoothly morphing back to a full pill while dragging.
    val edgeCornerRadius = 6.dp
    val startCorner by animateDpAsState(
        targetValue = if (!isDragging && isLeftSide) edgeCornerRadius else FWDims.pillCornerRadius,
        animationSpec = tween(160),
        label = "pillStartCorner"
    )
    val endCorner by animateDpAsState(
        targetValue = if (!isDragging && !isLeftSide) edgeCornerRadius else FWDims.pillCornerRadius,
        animationSpec = tween(160),
        label = "pillEndCorner"
    )
    val activePillShape = RoundedCornerShape(
        topStart = startCorner,
        bottomStart = startCorner,
        topEnd = endCorner,
        bottomEnd = endCorner
    )

    // Press scale driven inside graphicsLayer so touch coordinates never shift under the finger
    val externalPressScale by animateFloatAsState(
        targetValue = if (externalPressFeedback && isPressed && !isDragging) 0.92f else 1f,
        animationSpec = FWAnim.bouncyScaleSpring,
        label = "pillPressScale"
    )

    // Success bounce
    val successScaleAnim = remember { Animatable(1f) }
    val successScale = successScaleAnim.value
    LaunchedEffect(status) {
        if (status == FloatingStatus.Success) {
            successScaleAnim.snapTo(1.03f)
            delay(120)
            successScaleAnim.animateTo(1f, spring(1.0f, 800f))
        } else {
            successScaleAnim.snapTo(1f)
        }
    }

    // Drag visual feedback
    val dragScale by animateFloatAsState(if (isDragging) 1.05f else 1f, spring(0.8f, 400f), label = "ds")
    val dragShadow by animateFloatAsState(if (isDragging) 16f else 8f, tween(200), label = "dsh")

    // Recording / audio listening pulse
    val activePulse = isRecording || isAudioListening
    val recordingPulse = remember { Animatable(1f) }
    LaunchedEffect(activePulse) {
        if (activePulse) {
            while (true) {
                recordingPulse.animateTo(if (isRecording) 0.85f else 0.92f, tween(if (isRecording) 600 else 750))
                recordingPulse.animateTo(1f, tween(if (isRecording) 600 else 750))
            }
        } else {
            recordingPulse.snapTo(1f)
        }
    }

    // Recording / audio listening border pulse
    val recordingBorderAlpha = remember { Animatable(0f) }
    LaunchedEffect(activePulse) {
        if (activePulse) {
            while (true) {
                recordingBorderAlpha.animateTo(0.6f, tween(if (isRecording) 500 else 650))
                recordingBorderAlpha.animateTo(0.2f, tween(if (isRecording) 500 else 650))
            }
        } else {
            recordingBorderAlpha.snapTo(0f)
        }
    }

    // Glow border
    val glowTarget = when (status) {
        FloatingStatus.Success -> t.ok.copy(alpha = 0.5f)
        FloatingStatus.Error -> t.err.copy(alpha = 0.5f)
        else -> Color.Transparent
    }
    val glowColor by animateColorAsState(glowTarget, tween(350), label = "gc")

    // Success glow pulse
    val successGlow = remember { Animatable(0f) }
    LaunchedEffect(status) {
        if (status == FloatingStatus.Success) {
            successGlow.snapTo(0f)
            successGlow.animateTo(1f, tween(400))
            successGlow.animateTo(0f, tween(600))
        } else {
            successGlow.snapTo(0f)
        }
    }

    val buttonScale by remember {
        derivedStateOf {
            computeButtonScale(successScale, dragScale, recordingPulse.value) * externalPressScale
        }
    }

    val pillBody: @Composable BoxScope.() -> Unit = {
        Row(
            Modifier
                .widthIn(max = with(density) { 120.dp })
                .graphicsLayer {
                    alpha = buttonAlpha
                    scaleX = buttonScale
                    scaleY = buttonScale
                    transformOrigin = when {
                        isDragging -> TransformOrigin.Center
                        isLeftSide -> TransformOrigin(0f, 0.5f)
                        else -> TransformOrigin(1f, 0.5f)
                    }
                }
                .shadow(dragShadow.dp, activePillShape, spotColor = t.p.copy(alpha = if (isDragging) 0.35f else 0.15f))
                .then(
                    if (successGlow.value > 0f) Modifier.drawBehind {
                        val glowRadius = size.maxDimension * 0.6f
                        drawCircle(
                            color = t.ok.copy(alpha = successGlow.value * 0.3f),
                            radius = glowRadius,
                            center = center
                        )
                    } else Modifier
                )
                .clip(activePillShape)
                .background(visual.gradient)
                .then(if (shimmerBrush != null) Modifier.background(shimmerBrush) else Modifier)
                .border(
                    if (isRecording || isAudioListening) 1.5.dp else 0.5.dp,
                    if (isRecording) RecordingRed.copy(alpha = recordingBorderAlpha.value)
                    else if (isAudioListening) t.ok.copy(alpha = recordingBorderAlpha.value)
                    else if (glowColor != Color.Transparent) glowColor
                    else visual.border,
                    activePillShape
                )
                .padding(horizontal = FWDims.pillHPadding, vertical = FWDims.pillVPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val showListenIcon = (isAudioMode || isAudioListening) && !isRecording && !isImageCollecting
            Icon(
                if (showListenIcon) IcListen else LocalIcons.Search,
                if (showListenIcon) "audio" else "screenshot",
                tint = visual.iconTint,
                modifier = Modifier.size(FWDims.pillIconSize)
            )
        }
    }

    val progressRing: @Composable BoxScope.(Float) -> Unit = { progress ->
        if (progress > 0f) {
            Box(Modifier.matchParentSize().drawBehind {
                val stroke = FWDims.progressStroke.toPx()
                val pad = stroke / 2 + FWDims.progressInset.toPx()
                val arcSize = Size(
                    size.width - stroke - 2 * FWDims.progressInset.toPx(),
                    size.height - stroke - 2 * FWDims.progressInset.toPx()
                )
                drawArc(
                    brush = Brush.sweepGradient(listOf(t.w, t.pe, t.w)),
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
            })
        }
    }

    if (externalPressFeedback) {
        Box(dragMod.wrapContentSize()) {
            pillBody()
            progressRing(longPressProgress)
        }
    } else {
        // 保留 Bouncy 路径供非 WindowA 场景复用
        Bouncy(
            onClick = {
                when (resolvePillClickAction(expandQuickButtons, isRecording)) {
                    PillClickAction.CaptureOnly -> onCaptureClick()
                    PillClickAction.QuickToggleOnly -> onQuickToggle()
                    PillClickAction.QuickToggleAndCapture -> {
                        onQuickToggle()
                        onCaptureClick()
                    }
                }
            },
            onLongPress = onLongPress,
            longPressDurationMs = longPressDurationMs,
            suppressPress = isDragging,
            modifier = dragMod,
            progressContent = progressRing,
            content = pillBody
        )
    }
}



// =============================================================================
// StatusDot (synced from sandbox)
// =============================================================================


@Composable
internal fun StatusDot(status: FloatingStatus) {
    val t = sandboxTheme()
    Box(Modifier.size(6.dp).clip(CircleShape).background(
        when (status) {
            FloatingStatus.Success -> t.ok
            FloatingStatus.Error -> t.err
            else -> t.p
        }
    ))
}

// =============================================================================
// Previews — 悬浮球（按紧凑尺寸预览）
// =============================================================================
@Preview(showBackground = true, widthDp = 160, heightDp = 120)
@Composable
private fun PillButtonPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(16.dp)) {
            PillButton(
                t = t,
                status = FloatingStatus.Idle,
                expandQuickButtons = false,
                isRecording = false,
                isImageCollecting = false,
                isAudioListening = false,
                buttonAlpha = 1f,
                isLeftSide = true,
                isDragging = false,
                dragMod = Modifier,
                onCaptureClick = {},
                onLongPress = {},
                onQuickToggle = {},
                longPressDurationMs = 500L
            )
        }
    }
}
