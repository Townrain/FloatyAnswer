package com.hwb.aianswerer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 搜索框校验失败晃动曲线的纯逻辑回归：起止归零、左右交替、逐次衰减。 */
class BouncySearchTest {

    @Test
    fun `shake factor rests at both ends`() {
        assertEquals(0f, searchShakeFactor(0f), 0f)
        assertEquals(0f, searchShakeFactor(1f), 0f)
    }

    @Test
    fun `shake factor is zero outside the progress range`() {
        assertEquals(0f, searchShakeFactor(-0.4f), 0f)
        assertEquals(0f, searchShakeFactor(1.6f), 0f)
    }

    @Test
    fun `shake swings both ways and decays`() {
        val samples = (0..200).map { searchShakeFactor(it / 200f) }
        val max = samples.maxOf { it }
        val min = samples.minOf { it }
        assertTrue("expected positive swing, was $max", max > 0.6f)
        assertTrue("expected negative swing, was $min", min < -0.45f)

        // 首个峰值在正向，紧接着的反向摆幅应明显小于它
        val firstPeakIdx = samples.indexOf(max)
        val followingTrough = samples.drop(firstPeakIdx).minOrNull() ?: 0f
        assertTrue("swing should decay, trough was $followingTrough", abs(followingTrough) < max)

        // 尾部（最后 15%）几乎静止
        val tail = (170..199).maxOf { abs(searchShakeFactor(it / 200f)) }
        assertTrue("tail should settle, was $tail", tail < 0.05f)
    }
}
