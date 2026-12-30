package com.hwb.aianswerer.ui.components

import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.floatingPanelBorder
import com.hwb.aianswerer.ui.theme.floatingPanelBrush
import kotlinx.coroutines.launch

// =============================================================================
// iOS-style Bottom Sheet (从底部上滑、跟手下拉关闭)
// =============================================================================

/** 上滑入场：带一点回弹的 spring，接近 iOS 抽屉的手感。 */
private val SheetOpenSpec = spring<Float>(dampingRatio = 0.86f, stiffness = 240f)

/** 松手回弹复位。 */
private val SheetReturnSpec = spring<Float>(dampingRatio = 0.82f, stiffness = 300f)

/** 退场曲线：缓起缓落，关闭时不显得仓促。 */
private val SheetCloseEasing = CubicBezierEasing(0.42f, 0f, 0.18f, 1f)

/** 点 ✕ / 遮罩 / 返回键时的退场时长。 */
private const val SheetCloseMillis = 520

/** 跟手拖过该比例后松手即关闭。 */
private const val SheetDismissFraction = 0.26f

private val SheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
private val SheetScrimBase = Color.Black.copy(alpha = 0.42f)

@Composable
internal fun IosBottomSheet(
    title: String,
    t: Th,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // 0 = 完全收起，1 = 完全展开
    val progress = remember { Animatable(0f) }
    // 跟手拖动产生的额外位移（px），向下为正
    val dragOffset = remember { Animatable(0f) }
    val screenHeightPx = with(density) {
        LocalConfiguration.current.screenHeightDp.dp.roundToPx()
    }
    var sheetHeightPx by remember { mutableIntStateOf(screenHeightPx.coerceAtLeast(1)) }
    var closing by remember { mutableStateOf(false) }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val minDragPx = with(density) { (-28).dp.toPx() }

    fun requestClose() {
        if (closing) return
        closing = true
        scope.launch {
            // 拖动位移和收起进度用同一条曲线一起归零，避免关闭时先“跳”一下
            launch {
                dragOffset.animateTo(0f, tween(SheetCloseMillis, easing = SheetCloseEasing))
            }
            progress.animateTo(0f, tween(SheetCloseMillis, easing = SheetCloseEasing))
            onDismiss()
        }
    }

    fun settleAfterDrag() {
        if (closing) return
        if (dragOffset.value > sheetHeightPx * SheetDismissFraction) {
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
        // 关掉系统 Dialog 窗口自带的变暗与默认窗口动画：否则窗口出现/消失的瞬间
        // 系统遮罩会直接跳到全黑或直接消失，看起来像闪屏。明暗完全交给下面的自绘遮罩，
        // 与抽屉动画同一条曲线、同一时长慢慢恢复。
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.setBackgroundDrawable(ColorDrawable(0))
            dialogWindow?.setDimAmount(0f)
            dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            dialogWindow?.setWindowAnimations(0)
        }
        Box(Modifier.fillMaxSize().imePadding()) {
            val scrimFraction = (dragOffset.value / sheetHeightPx).coerceIn(0f, 0.9f)
            val scrimAlpha = (progress.value * (1f - scrimFraction)).coerceIn(0f, 1f)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(SheetScrimBase.copy(alpha = SheetScrimBase.alpha * scrimAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { requestClose() }
                    )
            )
            Surface(
                shape = SheetShape,
                color = Color.Transparent,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { sheetHeightPx = it.height.coerceAtLeast(1) }
                    .graphicsLayer {
                        translationY = (1f - progress.value) * sheetHeightPx + dragOffset.value
                    }
                    .clip(SheetShape)
                    .background(t.floatingPanelBrush())
                    .border(1.dp, t.floatingPanelBorder(), SheetShape)
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = navBottom)) {
                    // ── 拖拽区：顶部横条 + 标题行 ──
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onVerticalDrag = { change, dragAmount ->
                                        if (closing) return@detectVerticalDragGestures
                                        change.consume()
                                        // 往上拉时加阻尼，往下拉跟手
                                        val delta = if (dragAmount < 0f) dragAmount * 0.22f else dragAmount
                                        val next = (dragOffset.value + delta).coerceAtLeast(minDragPx)
                                        scope.launch { dragOffset.snapTo(next) }
                                    },
                                    onDragEnd = { settleAfterDrag() },
                                    onDragCancel = { settleAfterDrag() }
                                )
                            }
                            .padding(horizontal = 18.dp)
                    ) {
                        Box(
                            Modifier
                                .padding(top = 8.dp, bottom = 8.dp)
                                .align(Alignment.CenterHorizontally)
                                .width(38.dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(t.ob.copy(alpha = 0.18f))
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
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
                            Box(
                                Modifier
                                    .padding(start = 10.dp)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(t.subtleSurface())
                                    .clickable(onClick = { requestClose() }),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("✕", style = DW.LabelSmall.copy(color = t.osv))
                            }
                        }
                    }
                    // ── 表单内容 ──
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 440.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
