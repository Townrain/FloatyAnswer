package com.hwb.aianswerer.ui.navigation

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 把系统预测性返回手势（Android 14+ 全面屏手势返回）接到二级页转场。
 *
 * 通过 [androidx.activity.OnBackPressedDispatcher] 稳定挂载一个 [OnBackPressedCallback]，
 * 仅在 [SideEffect] 中同步 [OnBackPressedCallback.isEnabled]，绝不在 [enabled] 切换时反复增删回调：
 * 这样即使在二级页退场动画未结束前再次打开二级页，回调在 LIFO 栈中的位置依然固定早于页内弹窗
 * （如 `ModelPickerDialog` / `ManualAddModelDialog`）的 `BackHandler`，不会破坏弹窗优先权。
 *
 * - API 34+ 且系统播放返回动画时，依次收到 started / progressed / cancelled / pressed；
 * - 其余情况（三键导航、系统关闭返回动画等）只收到 pressed，按普通返回处理。
 * - 若手势进行中被禁用或组件释放，仅在当前确实接管了活动手势时触发一次 [onCancel] 以便安全清理状态。
 */
@Composable
internal fun PredictiveBackAnimationHandler(
    enabled: Boolean,
    onStart: () -> Boolean,
    onProgress: (systemProgress: Float) -> Unit,
    onCancel: () -> Unit,
    onInvoke: () -> Unit
) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnInvoke by rememberUpdatedState(onInvoke)

    val callback = remember {
        object : OnBackPressedCallback(enabled) {
            private var accepted = false

            fun consumeActiveGesture(): Boolean {
                val wasAccepted = accepted
                accepted = false
                return wasAccepted
            }

            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                accepted = currentOnStart()
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (accepted) currentOnProgress(backEvent.progress)
            }

            override fun handleOnBackCancelled() {
                if (consumeActiveGesture()) {
                    currentOnCancel()
                }
            }

            override fun handleOnBackPressed() {
                accepted = false
                currentOnInvoke()
            }
        }
    }

    SideEffect {
        callback.isEnabled = enabled
        if (!enabled && callback.consumeActiveGesture()) {
            currentOnCancel()
        }
    }

    DisposableEffect(lifecycleOwner, dispatcher) {
        dispatcher.addCallback(lifecycleOwner, callback)
        onDispose {
            if (callback.consumeActiveGesture()) {
                currentOnCancel()
            }
            callback.remove()
        }
    }
}
