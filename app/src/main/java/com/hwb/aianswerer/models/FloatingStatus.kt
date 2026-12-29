package com.hwb.aianswerer.models

/**
 * 悬浮窗答题链路核心运行状态机（供服务层、采集层、ViewModel 与 UI 共享）。
 */
sealed class FloatingStatus {
    data object Idle : FloatingStatus()
    data object Capturing : FloatingStatus()
    data object Recognizing : FloatingStatus()
    data object Searching : FloatingStatus()
    data object GettingAnswer : FloatingStatus()
    data object Success : FloatingStatus()
    data object Error : FloatingStatus()
}
