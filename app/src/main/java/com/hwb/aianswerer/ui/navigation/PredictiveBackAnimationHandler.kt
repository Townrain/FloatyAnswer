package com.hwb.aianswerer.ui.navigation

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/**
 * 把系统预测性返回手势（Android 14+ 全面屏手势返回）接到二级页转场。
 *
 * 通过 [androidx.activity.OnBackPressedDispatcher] 注册一个 [OnBackPressedCallback]：
 * - API 34+ 且系统播放返回动画时，会依次收到 started / progressed / cancelled / pressed；
 * - 其余情况（三键导航、API 29–33、系统关闭返回动画）只收到 pressed，按普通返回处理。
 *
 * [onStart] 返回 true 表示本次手势由动画接管，后续进度才会转发给 [onProgress]；
 * 返回 false 时保持普通返回语义（松手后 [onInvoke]）。该回调在组合中的声明位置必须早于
 * 二级页内部弹窗的 BackHandler，这样弹窗打开时仍由弹窗优先消费返回。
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
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnInvoke by rememberUpdatedState(onInvoke)

    if (enabled) {
        DisposableEffect(dispatcher) {
            val callback = object : OnBackPressedCallback(true) {
                private var accepted = false

                override fun handleOnBackStarted(backEvent: BackEventCompat) {
                    accepted = currentOnStart()
                }

                override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                    if (accepted) currentOnProgress(backEvent.progress)
                }

                override fun handleOnBackCancelled() {
                    if (accepted) {
                        accepted = false
                        currentOnCancel()
                    }
                }

                override fun handleOnBackPressed() {
                    accepted = false
                    currentOnInvoke()
                }
            }
            dispatcher.addCallback(callback)
            onDispose { callback.remove() }
        }
    }
}
