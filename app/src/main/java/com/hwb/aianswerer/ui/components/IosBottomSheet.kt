package com.hwb.aianswerer.ui.components

import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.floatingPanelBorder
import com.hwb.aianswerer.ui.theme.floatingPanelBottom
import com.hwb.aianswerer.ui.theme.floatingPanelBrush
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// =============================================================================
// iOS-style Bottom Sheet (从底部上滑、跟手下拉关闭、支持轻扫关闭与内容内平滑退场)
// =============================================================================

/** 上滑入场：带一点回弹的 spring，接近 iOS 抽屉的手感。 */
private val SheetOpenSpec = spring<Float>(dampingRatio = 0.86f, stiffness = 240f)

/** 松手回弹复位。 */
private val SheetReturnSpec = spring<Float>(dampingRatio = 0.82f, stiffness = 300f)

/** 退场曲线：缓起缓落，关闭时不显得仓促。 */
private val SheetCloseEasing = CubicBezierEasing(0.42f, 0f, 0.18f, 1f)

/** 点 ✕ / 遮罩 / 返回键时的满行程退场时长。 */
internal const val SHEET_CLOSE_MILLIS = 520

/** 拖至接近底部时按剩余距离缩短后的最小收尾时长。 */
internal const val SHEET_MIN_CLOSE_MILLIS = 150

/** 跟手拖过该比例后松手即关闭。 */
private const val SheetDismissFraction = 0.26f

/** 向下轻扫触发关闭的最小速度（dp/s）。 */
private val SheetFlingDismissVelocity = 800.dp

/** 上拉最大阻尼位移（向上为负）。 */
private val SheetMaxOverdragUp = 28.dp

/** 底部延伸衬底高度（覆盖最大上拉阻尼 + 开场 spring 过冲，避免底边露黑缝）。 */
private val SheetBottomSkirt = 36.dp

private val SheetCornerRadius = 26.dp
private val SheetShape = RoundedCornerShape(topStart = SheetCornerRadius, topEnd = SheetCornerRadius)
private val SheetScrimBase = Color.Black.copy(alpha = 0.42f)

/**
 * 基于抽屉当前实际总位移计算遮罩透明度系数 [0, 1]。
 * 保证下拉任意距离松手退场时遮罩严格单调淡出，不会先回黑再变浅。
 */
internal fun iosBottomSheetScrimAlpha(
    progress: Float,
    dragOffsetPx: Float,
    sheetHeightPx: Float
): Float {
    val h = sheetHeightPx.coerceAtLeast(1f)
    val totalOffset = (1f - progress) * h + dragOffsetPx
    return (1f - totalOffset / h).coerceIn(0f, 1f)
}

/**
 * 按当前剩余退场距离比例计算关闭时长；若已完全移出视口则返回 0（立即收尾）。
 */
internal fun iosBottomSheetCloseDurationMs(
    currentOffsetPx: Float,
    sheetHeightPx: Float
): Int {
    val h = sheetHeightPx.coerceAtLeast(1f)
    if (currentOffsetPx >= h) return 0
    val remainingFraction = (1f - currentOffsetPx / h).coerceIn(0f, 1f)
    return (SHEET_CLOSE_MILLIS * remainingFraction).roundToInt()
        .coerceIn(SHEET_MIN_CLOSE_MILLIS, SHEET_CLOSE_MILLIS)
}

/**
 * 暴露给 [IosBottomSheet] 内部表单/选项列表的平滑关闭作用域。
 * 调用 [requestDismiss] 会走与点 ✕ / 遮罩 / 下拉相同的退场动画，避免内部操作直接销毁弹窗。
 */
@Stable
internal interface IosBottomSheetScope : ColumnScope {
    fun requestDismiss(onClosed: (() -> Unit)? = null)
}

@Composable
internal fun IosBottomSheet(
    title: String,
    t: Th,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    content: @Composable IosBottomSheetScope.() -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnDismiss = rememberUpdatedState(onDismiss)
    // 0 = 完全收起，1 = 完全展开
    val progress = remember { Animatable(0f) }
    // 跟手拖动产生的额外位移（px），向下为正
    val dragOffset = remember { Animatable(0f) }
    val screenHeightPx = with(density) {
        LocalConfiguration.current.screenHeightDp.dp.roundToPx()
    }
    // 使用非 State 数组保存最新高度，仅在布局/绘制/手势回调中读取，避免高度测量触发 Dialog 重组
    val sheetHeightRef = remember { intArrayOf(screenHeightPx.coerceAtLeast(1)) }
    var closing by remember { mutableStateOf(false) }
    val minDragPx = with(density) { (-SheetMaxOverdragUp).toPx() }
    val flingVelocityPx = with(density) { SheetFlingDismissVelocity.toPx() }

    fun requestClose(onClosed: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        scope.launch {
            // 先停止可能正在运行的入场/回弹动画，确保读取当前总位移与清零在同一帧完成
            progress.stop()
            dragOffset.stop()
            val h = sheetHeightRef[0].toFloat().coerceAtLeast(1f)
            val currentOffset = (1f - progress.value) * h + dragOffset.value
            val durationMs = iosBottomSheetCloseDurationMs(currentOffset, h)
            if (durationMs <= 0) {
                progress.snapTo(0f)
                dragOffset.snapTo(0f)
                onClosed?.invoke()
                currentOnDismiss.value()
                return@launch
            }
            // 将拖动偏移折算进单一 progress 再整体退场，保证总位移与遮罩严格单调收起、不反缩不回黑
            val effectiveProgress = 1f - currentOffset / h
            progress.snapTo(effectiveProgress)
            dragOffset.snapTo(0f)
            progress.animateTo(0f, tween(durationMs, easing = SheetCloseEasing))
            onClosed?.invoke()
            currentOnDismiss.value()
        }
    }

    fun settleAfterDrag(velocityY: Float) {
        if (closing) return
        val h = sheetHeightRef[0].toFloat().coerceAtLeast(1f)
        val shouldDismiss = (velocityY > flingVelocityPx && dragOffset.value > 0f) ||
            (dragOffset.value > h * SheetDismissFraction && velocityY >= -flingVelocityPx)
        if (shouldDismiss) {
            requestClose()
        } else {
            scope.launch { dragOffset.animateTo(0f, SheetReturnSpec) }
        }
    }

    LaunchedEffect(Unit) {
        progress.animateTo(1f, SheetOpenSpec)
    }

    Dialog(
        onDismissRequest = { requestClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        // 组合提交阶段一次性关闭系统 Dialog 默认暗遮罩与窗口动画：
        // 既避免首帧系统暗遮罩闪屏，又避免在 SideEffect 中每帧反复触发 WindowManager IPC。
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow) {
            dialogWindow?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(0))
                window.setDimAmount(0f)
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setWindowAnimations(0)
            }
            onDispose {}
        }

        Box(Modifier.fillMaxSize()) {
            // 全屏遮罩独立于 imePadding()，软键盘升降或悬浮键盘场景下也不会出现遮罩缺口；
            // 动画与拖拽进度推迟到 drawBehind 绘制阶段读取，零逐帧重组。
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val scrimAlpha = iosBottomSheetScrimAlpha(
                            progress = progress.value,
                            dragOffsetPx = dragOffset.value,
                            sheetHeightPx = sheetHeightRef[0].toFloat()
                        )
                        if (scrimAlpha > 0.001f) {
                            drawRect(SheetScrimBase.copy(alpha = SheetScrimBase.alpha * scrimAlpha))
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { requestClose() }
                    )
            )

            // 抽屉外层容器响应状态栏与软键盘避让，并裁切底边延伸衬底避免从悬浮键盘下方溢出
            Box(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .imePadding()
                    .clipToBounds(),
                contentAlignment = Alignment.BottomCenter
            ) {
                val skirtBottomColor = t.floatingPanelBottom()
                val panelBorderColor = t.floatingPanelBorder()
                val panelBrush = t.floatingPanelBrush()

                Box(
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { sheetHeightRef[0] = it.height.coerceAtLeast(1) }
                        .graphicsLayer {
                            val h = sheetHeightRef[0].toFloat().coerceAtLeast(1f)
                            translationY = (1f - progress.value) * h + dragOffset.value
                        }
                        // 退场期间拦截抽屉内所有触摸，避免重复点击按钮或重复提交
                        .then(
                            if (closing) {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                ) {
                    // 底部延伸衬底：紧贴主体底边向下无缝延续 36dp，覆盖上拉阻尼与开场过冲，不占用 IME 高度预算
                    Box(
                        Modifier
                            .matchParentSize()
                            .drawBehind {
                                val skirtPx = SheetBottomSkirt.toPx()
                                drawRect(
                                    color = skirtBottomColor,
                                    topLeft = Offset(0f, size.height - 1f),
                                    size = Size(size.width, skirtPx + 1f)
                                )
                                val stroke = 1.dp.toPx()
                                drawLine(
                                    color = panelBorderColor,
                                    start = Offset(stroke / 2f, size.height - 1f),
                                    end = Offset(stroke / 2f, size.height + skirtPx),
                                    strokeWidth = stroke
                                )
                                drawLine(
                                    color = panelBorderColor,
                                    start = Offset(size.width - stroke / 2f, size.height - 1f),
                                    end = Offset(size.width - stroke / 2f, size.height + skirtPx),
                                    strokeWidth = stroke
                                )
                            }
                    )

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(SheetShape)
                            .background(panelBrush)
                            // 仅描顶圆角与左右 1dp 高光边框（不画底边），上拉露出底部衬底时无横线接缝
                            .drawWithCache {
                                val stroke = 1.dp.toPx()
                                val half = stroke / 2f
                                val r = SheetCornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
                                val borderPath = Path().apply {
                                    moveTo(half, size.height)
                                    lineTo(half, r)
                                    arcTo(
                                        rect = Rect(half, half, r * 2f - half, r * 2f - half),
                                        startAngleDegrees = 180f,
                                        sweepAngleDegrees = 90f,
                                        forceMoveTo = false
                                    )
                                    lineTo(size.width - r, half)
                                    arcTo(
                                        rect = Rect(size.width - r * 2f + half, half, size.width - half, r * 2f - half),
                                        startAngleDegrees = 270f,
                                        sweepAngleDegrees = 90f,
                                        forceMoveTo = false
                                    )
                                    lineTo(size.width - half, size.height)
                                }
                                onDrawWithContent {
                                    drawContent()
                                    drawPath(borderPath, color = panelBorderColor, style = Stroke(width = stroke))
                                }
                            }
                            // 阻止抽屉空白区点按穿透到底层遮罩，同时不影响子控件手势
                            .pointerInput(Unit) {}
                            // 位于 imePadding() 内部，自动抵消 IME 与底部导航栏重叠高度，不双重叠加留白
                            .navigationBarsPadding()
                    ) {
                        // ── 拖拽区：顶部横条 + 标题行（小屏弹 IME 时始终常驻可见） ──
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .pointerInput(Unit) {
                                    val velocityTracker = VelocityTracker()
                                    var trackedDragY = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            velocityTracker.resetTracking()
                                            trackedDragY = 0f
                                        },
                                        onVerticalDrag = { change, dragAmount ->
                                            if (closing) return@detectVerticalDragGestures
                                            change.consume()
                                            // 使用累加位移追踪屏幕空间速度，避免因容器自身 translationY 导致局部位移归零
                                            trackedDragY += dragAmount
                                            velocityTracker.addPosition(change.uptimeMillis, Offset(0f, trackedDragY))
                                            // 往上拉时加阻尼，往下拉跟手；在协程内基于最新值累加避免同帧丢失增量
                                            val delta = if (dragAmount < 0f) dragAmount * 0.22f else dragAmount
                                            scope.launch {
                                                if (!closing) {
                                                    dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(minDragPx))
                                                }
                                            }
                                        },
                                        onDragEnd = {
                                            val velocityY = velocityTracker.calculateVelocity().y
                                            settleAfterDrag(velocityY)
                                        },
                                        onDragCancel = { settleAfterDrag(0f) }
                                    )
                                }
                                .padding(start = 18.dp, end = 10.dp)
                        ) {
                            Box(
                                Modifier
                                    .padding(top = 8.dp, bottom = 6.dp, end = 8.dp)
                                    .align(Alignment.CenterHorizontally)
                                    .width(38.dp)
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(t.ob.copy(alpha = 0.18f))
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(end = 6.dp)) {
                                    Text(
                                        text = title,
                                        style = DW.TitleMedium.copy(
                                            color = t.ob,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    if (!subtitle.isNullOrBlank()) {
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = subtitle,
                                            style = DW.BodySmall.copy(color = t.osv, fontSize = 11.5.sp)
                                        )
                                    }
                                }
                                // 44dp 触控热区 + 无障碍角色与描述，视觉保持 28dp 圆形按钮
                                Box(
                                    Modifier
                                        .size(44.dp)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            role = Role.Button,
                                            onClick = { requestClose() }
                                        )
                                        .semantics { contentDescription = "关闭" },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(t.subtleSurface()),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("✕", style = DW.LabelSmall.copy(color = t.osv))
                                    }
                                }
                            }
                        }
                        // ── 表单内容：小屏弹键盘时自动在剩余高度内滚动，绝不把标题栏顶出屏幕 ──
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = 440.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            val sheetScope = remember(this) {
                                object : IosBottomSheetScope, ColumnScope by this {
                                    override fun requestDismiss(onClosed: (() -> Unit)?) {
                                        requestClose(onClosed)
                                    }
                                }
                            }
                            sheetScope.content()
                        }
                    }
                }
            }
        }
    }
}
