package com.hwb.aianswerer.config

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import java.util.concurrent.atomic.AtomicInteger

/**
 * 可观察的全局配置修订号。
 *
 * [AppConfig] / 存储层写入方法成功落盘后调用 [bump]；常驻页面只在自身活动时读取 [current]，
 * 切回页面或外部写入配置时刷新本地状态快照，失活页面则不会被屏外写入反复重组。
 */
internal object ConfigRevision {
    private val counter = AtomicInteger(0)
    private val writeLock = Any()
    private var revision by mutableIntStateOf(0)

    /** 当前修订号；在组合中读取会订阅后续写入。 */
    val current: Int get() = revision

    /**
     * 由配置或存储写入成功后调用；写入抛异常时不会触发。
     * 线程安全：可在 `Dispatchers.IO` 等后台线程调用，通过 [Snapshot.withMutableSnapshot]
     * 原子提交并立即派发快照通知，避免并发丢增量或延迟唤醒 `snapshotFlow`。
     */
    internal fun bump() {
        synchronized(writeLock) {
            val next = counter.incrementAndGet()
            Snapshot.withMutableSnapshot {
                revision = next
            }
        }
    }
}
