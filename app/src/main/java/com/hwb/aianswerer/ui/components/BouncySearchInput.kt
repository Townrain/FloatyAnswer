package com.hwb.aianswerer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.excludeTabSwipe
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.contrastOnColor
import kotlin.math.PI
import kotlin.math.sin

/** 空关键词提交时的统一提示文案。 */
internal const val SEARCH_EMPTY_ERROR = "请输入关键词后再检索。"

private const val SEARCH_SHAKE_DURATION_MS = 460
private val SEARCH_SHAKE_AMPLITUDE = 9.dp

/**
 * 校验失败晃动曲线：输入归一化进度 [0,1]，输出位移系数。
 * 衰减正弦——迅速起振（首个峰值接近 1），随后左右交替、幅度按 (1 - p)^2 衰减，
 * 首尾都精确归零，保证晃动结束时不残留偏移。
 */
internal fun searchShakeFactor(progress: Float): Float {
    if (progress <= 0f || progress >= 1f) return 0f
    val decay = 1f - progress
    return (sin(progress * 7.0 * PI) * decay * decay).toFloat()
}

/**
 * 「点击搜索框以外的区域取消等待输入 / 空值错误状态」。
 *
 * 把返回的 Modifier 挂在搜索框所在页面的根容器（或弹窗面板）上，[onDismiss] 里负责清焦点并复位错误状态。
 * 只有落在空白处、未被任何子控件消费的点按才会触发：搜索框自身范围（含内边距与错误提示行）内的点按
 * 由 [BouncySearchInput] 内部吞掉，按钮、列表项等可点击子控件也会先消费自己的点击，不会误取消。
 */
@Composable
internal fun Modifier.dismissSearchOutside(onDismiss: () -> Unit): Modifier {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    return pointerInput(Unit) {
        detectTapGestures(onTap = { currentOnDismiss() })
    }
}

/**
 * 带弹性动效的搜索框（参照 BouncySearchInput 动效示例移植到 Compose）：
 * - 聚焦 / 轻压：输入框先压扁再带过冲弹回（bouncy press）；
 * - 空关键词提交：输入框左右衰减晃动 + 触感反馈，描边转红并在下方弹出一行错误提示；
 *   重新输入非空内容即清除错误状态，重复空提交会重新起振；
 * - 有效提交：轻压回弹作为「已检索」确认，并收起键盘 / 焦点；
 * - 清除按钮：内容非空时带 spring 弹出，点击清空并复位校验状态。
 *
 * 输入内容与 [invalid] 状态仍由调用方持有，本组件只负责交互与动效；
 * 键盘搜索键与右侧「搜索」按钮走同一条提交流程。
 * 点击搜索框以外的区域收起等待输入 / 错误状态：在页面根容器上配合使用 [dismissSearchOutside]。
 */
@Composable
internal fun BouncySearchInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    t: Th,
    modifier: Modifier = Modifier,
    invalid: Boolean = false,
    onInvalidChange: (Boolean) -> Unit = {},
    onSubmit: (String) -> Unit = {},
    errorText: String = SEARCH_EMPTY_ERROR,
    submitLabel: String? = "搜索",
    showLeadingIcon: Boolean = true,
    textStyle: TextStyle = DW.BodySmall.copy(color = t.ob, fontSize = 12.5.sp),
    placeholderStyle: TextStyle = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.65f), fontSize = 12.5.sp),
    containerColor: Color = t.gt,
    idleBorderColor: Color = t.hairlineBorder(),
    shape: Shape = RoundedCornerShape(13.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    leadingIconSize: Dp = 16.dp,
    enabled: Boolean = true
) {
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val haptic = LocalHapticFeedback.current
    val amplitudePx = with(LocalDensity.current) { SEARCH_SHAKE_AMPLITUDE.toPx() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val pressScale = remember { Animatable(1f) }
    val shakeProgress = remember { Animatable(0f) }
    var shakeTrigger by remember { mutableIntStateOf(0) }
    var popTrigger by remember { mutableIntStateOf(0) }
    // 有效提交同时清焦与触发确认回弹：跳过随之而来的失焦动画一次，避免取消过冲回弹
    val skipNextBlurScale = remember { booleanArrayOf(false) }

    // 聚焦 / 失焦：先压扁再带过冲弹回，松手柔和回位。
    LaunchedEffect(focused) {
        if (focused) {
            skipNextBlurScale[0] = false
            pressScale.snapTo(0.955f)
            pressScale.animateTo(1f, spring(dampingRatio = 0.34f, stiffness = 420f))
        } else if (skipNextBlurScale[0]) {
            skipNextBlurScale[0] = false
        } else if (pressScale.value != 1f) {
            pressScale.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 320f))
        }
    }

    // 校验失败：左右衰减晃动；重复提交会重新起振。
    LaunchedEffect(shakeTrigger) {
        if (shakeTrigger == 0) return@LaunchedEffect
        shakeProgress.snapTo(0f)
        shakeProgress.animateTo(1f, tween(SEARCH_SHAKE_DURATION_MS, easing = LinearEasing))
        shakeProgress.snapTo(0f)
    }

    // 校验通过：轻压一下再弹回，作为「已检索」的确认回弹。
    LaunchedEffect(popTrigger) {
        if (popTrigger == 0) return@LaunchedEffect
        pressScale.snapTo(0.955f)
        pressScale.animateTo(1f, spring(dampingRatio = 0.36f, stiffness = 460f))
    }

    fun submit() {
        if (!enabled) return
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            onInvalidChange(true)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            shakeTrigger++
        } else {
            onInvalidChange(false)
            onSubmit(trimmed)
            if (focused) skipNextBlurScale[0] = true
            focusManager.clearFocus()
            popTrigger++
        }
    }

    // 状态进度使用无过冲 float 过渡并实时按当前主题色 lerp，避免主题渐变滞后以及提交按钮底色/字色不同步闪烁
    val invalidMix by animateFloatAsState(
        targetValue = if (invalid) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "searchInvalidMix"
    )
    val focusedMix by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "searchFocusedMix"
    )
    val clampedInvalid = invalidMix.coerceIn(0f, 1f)
    val clampedFocused = focusedMix.coerceIn(0f, 1f)
    val borderColor = lerp(
        lerp(idleBorderColor, t.p.copy(alpha = 0.55f), clampedFocused),
        t.err,
        clampedInvalid
    )
    val submitBg = lerp(t.p, t.err.copy(alpha = 0.14f), clampedInvalid)
    val submitFg = lerp(t.p.contrastOnColor(), t.err, clampedInvalid)

    Column(modifier.excludeTabSwipe()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val shake = searchShakeFactor(shakeProgress.value)
                    translationX = shake * amplitudePx
                    rotationZ = shake * 1.1f
                    val s = pressScale.value
                    scaleX = s
                    scaleY = s
                }
                .clip(shape)
                .background(containerColor)
                .background(t.err.copy(alpha = 0.08f * clampedInvalid))
                .border(1.dp, borderColor, shape)
                // 整个搜索框（含图标与内边距）点按即可聚焦输入框，且自然消费点击不穿透给 dismissSearchOutside，
                // 同时不拦截父级 LazyColumn 纵向滑动
                .clickable(
                    enabled = enabled,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { focusRequester.requestFocus() }
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showLeadingIcon) {
                Icon(
                    LocalIcons.Search,
                    contentDescription = null,
                    tint = t.osv,
                    modifier = Modifier.size(leadingIconSize)
                )
                Spacer(Modifier.width(8.dp))
            }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        style = placeholderStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = { next ->
                        onValueChange(next)
                        if (invalid && next.isNotBlank()) onInvalidChange(false)
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = textStyle,
                    cursorBrush = SolidColor(if (invalid) t.err else t.p),
                    interactionSource = interaction,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
            AnimatedVisibility(
                visible = value.isNotEmpty() && enabled,
                enter = fadeIn(tween(120)) +
                    scaleIn(spring(dampingRatio = 0.4f, stiffness = 520f), initialScale = 0.4f),
                exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.6f)
            ) {
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(t.subtleSurface())
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button
                        ) {
                            onValueChange("")
                            onInvalidChange(false)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        LocalIcons.Close,
                        contentDescription = "清除搜索内容",
                        tint = t.osv,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
            if (submitLabel != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .height(28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(submitBg)
                        .clickable(
                            enabled = enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button
                        ) { submit() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        submitLabel,
                        style = DW.LabelSmall.copy(
                            color = submitFg,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = invalid,
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.6f, stiffness = 420f),
                expandFrom = Alignment.Top
            ) + fadeIn(tween(150)) +
                slideInVertically(spring(dampingRatio = 0.5f, stiffness = 420f)) { -it / 3 },
            exit = shrinkVertically(tween(140)) + fadeOut(tween(110))
        ) {
            Row(
                Modifier
                    .pointerInput(enabled) {
                        detectTapGestures(onTap = { if (enabled) focusRequester.requestFocus() })
                    }
                    .padding(start = 4.dp, top = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    Modifier
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(t.err.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "!",
                        style = DW.LabelSmall.copy(
                            color = t.err,
                            fontSize = 9.sp,
                            lineHeight = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Text(
                    text = errorText,
                    style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
                )
            }
        }
    }
}
