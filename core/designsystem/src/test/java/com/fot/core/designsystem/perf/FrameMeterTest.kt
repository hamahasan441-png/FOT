package com.fot.core.designsystem.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMeterTest {
    private val ms = 1_000_000L

    @Test
    fun theSharesAreCountedAndRoundedUp() {
        val m = FrameMeter()
        assertNull(m.times(FrameWork.OTHER))
        // 1 to 100 ms, once each, in any order.
        (1..100).shuffled(java.util.Random(3)).forEach { m.add(startNanos = 0, tookNanos = it * ms - 1, overNanos = null, jank = it > 33) }
        val t = m.times(FrameWork.OTHER)!!
        assertEquals(100, t.frames)
        assertEquals(50.0, t.p50Ms, 0.0)
        assertEquals(95.0, t.p95Ms, 0.0)
        assertEquals(99.0, t.p99Ms, 0.0)
        assertEquals(100.0, t.worstMs, 1e-5)
        assertEquals("longer than 16.67 ms", 84, t.late)
        assertEquals(67, t.jank)
        m.clear()
        assertNull(m.times(FrameWork.OTHER))
    }

    @Test
    fun aFasterScreenHasLessTimeAndAndroidKnowsBetter() {
        val m = FrameMeter()
        m.screenHz = 120f
        m.add(0, 9 * ms, null, false)
        assertEquals(1, m.times(FrameWork.OTHER)!!.late)
        m.add(0, 9 * ms, overNanos = -1, jank = false)
        assertEquals("Android says it was in time", 1, m.times(FrameWork.OTHER)!!.late)
        m.add(0, 2 * ms, overNanos = 1, jank = false)
        assertEquals(2, m.times(FrameWork.OTHER)!!.late)
    }

    @Test
    fun aFrozenAppIsNotHidden() {
        val m = FrameMeter()
        repeat(9) { m.add(0, 5 * ms, null, false) }
        m.add(0, 2_345 * ms, null, true)
        val t = m.times(FrameWork.OTHER)!!
        assertEquals(5.0, t.p50Ms, 0.0)
        assertEquals(2_345.0, t.p99Ms, 0.0)
        assertEquals("no share is above the slowest frame", 2_345.0, t.worstMs, 0.0)
    }

    @Test
    fun framesOfAMovingChartAreCountedApart() {
        val m = FrameMeter()
        fun frame(atMs: Long) = m.add(atMs * ms, 4 * ms, null, false)
        frame(1_000)
        for (at in 2_000L..2_160L step 16) { m.chartMoves((at + 2) * ms); frame(at) }
        // After the last move the chart rests.
        frame(2_300)
        m.chartMoves(5_000 * ms)
        frame(4_000)
        frame(4_998)
        assertEquals(12, m.times(FrameWork.CHART)!!.frames)
        assertEquals(3, m.times(FrameWork.OTHER)!!.frames)
        assertTrue(m.times(FrameWork.CHART)!!.p99Ms <= 4.0)
    }
}
