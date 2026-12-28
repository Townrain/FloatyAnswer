package com.hwb.aianswerer.config

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 可观察的全局配置修订号。
 *
 * [AppConfig] 的写入方法成功落盘后调用 [bump]；常驻页面只在自身活动时读取 [current]，
 * 切回页面或外部写入配置时刷新本地状态快照，失活页面则不会被屏外写入反复重组。
 */
internal object ConfigRevision {
    private var revision by mutableIntStateOf(0)

    /** 当前修订号；在组合中读取会订阅后续写入。 */
    val current: Int get() = revision

    /** 由 AppConfig 写入成功后调用；写入抛异常时不会触发。 */
    internal fun bump() {
        revision++
    }
}
