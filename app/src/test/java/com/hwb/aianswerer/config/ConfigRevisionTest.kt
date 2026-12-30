package com.hwb.aianswerer.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ConfigRevisionTest {

    @Test
    fun `bump 单线程调用严格递增`() {
        val before = ConfigRevision.current
        ConfigRevision.bump()
        val afterFirst = ConfigRevision.current
        ConfigRevision.bump()
        val afterSecond = ConfigRevision.current

        assertEquals(before + 1, afterFirst)
        assertEquals(before + 2, afterSecond)
    }

    @Test
    fun `bump 多线程并发调用不丢增量且无快照冲突`() {
        val threadCount = 8
        val bumpsPerThread = 250
        val start = ConfigRevision.current

        val ready = CountDownLatch(threadCount)
        val go = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()

        val workers = List(threadCount) { idx ->
            Thread({
                ready.countDown()
                go.await(5, TimeUnit.SECONDS)
                try {
                    repeat(bumpsPerThread) {
                        ConfigRevision.bump()
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            }, "config-rev-worker-$idx").apply {
                isDaemon = true
                start()
            }
        }

        assertTrue("工作线程未就绪", ready.await(5, TimeUnit.SECONDS))
        go.countDown()
        workers.forEach { it.join(10_000) }

        assertNull("并发 bump 抛出异常: ${failure.get()}", failure.get())
        assertEquals(start + threadCount * bumpsPerThread, ConfigRevision.current)
    }
}
