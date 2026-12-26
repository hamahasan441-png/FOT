package com.fot.core.p23.quant.moves

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/** Made markets only: their prices are fixtures for the engine, not evidence about any market. */
class MoveStudyTest {
    private val start = 1_736_121_600_000L // 2025-01-06 00:00 UTC
    private val step = 5 * 60_000L

    private class Maker(seed: Int, private val start: Long, private val step: Long) {
        val r = Random(seed)
        val bars = ArrayList<Candle>()
        var price = 10_000.0
        fun gauss(): Double = sqrt(-2 * ln(1 - r.nextDouble())) * cos(2 * Math.PI * r.nextDouble())
        fun bar(sigma: Double, drift: Double = 0.0) {
            val o = price
            val c = o + drift + sigma * gauss()
            bars += Candle(start + bars.size * step, o, max(o, c) + abs(0.5 * sigma * gauss()), min(o, c) - abs(0.5 * sigma * gauss()), c, 1_000.0 + 100 * r.nextDouble())
            price = c
        }
    }

    /** Quiet bars that drift towards the coming burst, then the burst: a precursor built in on purpose. */
    private fun planted(seed: Int, cycles: Int = 300): List<Candle> = Maker(seed, start, step).run {
        repeat(cycles) {
            val dir = if (r.nextBoolean()) 1.0 else -1.0
            repeat(40 + r.nextInt(30)) { bar(1.0) }
            repeat(30) { bar(0.25, 0.06 * dir) }
            repeat(6) { bar(3.0, 2.5 * dir) }
        }
        bars
    }

    private fun walk(seed: Int, n: Int): List<Candle> = Maker(seed, start, step).run { repeat(n) { bar(1.0) }; bars }

    @Test
    fun `a built-in precursor is found and confirmed`() {
        val report = MoveStudy.run(planted(3), Timeframe.M5, tradedVolume = false)!!
        val compression = report.conditions.single { it.feature == MoveFeature.COMPRESSION && it.family == MoveFamily.SIZE }
        assertEquals(MoveVerdict.HELD, compression.verdict)
        assertFalse("quiet bars come before the bursts", compression.higher)
        val law = compression.law!!
        assertTrue("lift ${law.lift}", law.lift > 1.5)
        assertTrue(law.rate in law.low..law.upper)
        val side = report.conditions.single { it.feature == MoveFeature.MOMENTUM && it.family == MoveFamily.SIDE }
        assertEquals(MoveVerdict.HELD, side.verdict)
        assertTrue("the drift points the way of the burst", side.higher)
        assertTrue(side.law!!.rate > side.law!!.baseRate)
    }

    @Test
    fun `a random walk gives no condition that held`() {
        for (seed in 1..3) {
            val report = MoveStudy.run(walk(seed, 30_000), Timeframe.M5, tradedVolume = true)!!
            assertTrue("seed $seed: ${report.held.map { it.feature to it.family }}", report.held.isEmpty())
            assertTrue(report.tests >= 10)
        }
    }

    @Test
    fun `a feature reads only its own bar and earlier ones`() {
        val bars = planted(5, cycles = 20)
        val full = MoveStudy.features(bars, tradedVolume = true)
        for (i in listOf(100, 101, 377, 999, bars.size - 1)) {
            val prefix = MoveStudy.features(bars.subList(0, i + 1), tradedVolume = true)
            for ((f, values) in full) assertEquals("$f at $i", values[i], prefix.getValue(f)[i], 0.0)
        }
        assertTrue(full.values.all { it[MoveStudy.LONG - 1].isNaN() })
    }

    @Test
    fun `the groups share no future and the earlier part reads no later bar`() {
        val bars = planted(7)
        val report = MoveStudy.run(bars, Timeframe.M5, tradedVolume = false)!!
        val h = report.settings.horizon
        val earlier = report.events(later = false)
        assertTrue(earlier.isNotEmpty() && report.events(later = true).isNotEmpty())
        assertTrue("purged", earlier.all { it.index < report.boundaryIndex - h })
        assertTrue(report.events(later = true).all { it.index >= report.boundaryIndex && it.index < bars.size - h })
        // Samples lie on one grid per part, so no two share a future.
        report.events.zipWithNext().forEach { (a, b) -> assertTrue(b.index - a.index >= h) }
        report.events(later = false).forEach { assertEquals(0, (it.index - MoveStudy.LONG) % h) }
        report.events(later = true).forEach { assertEquals(0, (it.index - report.boundaryIndex) % h) }
        assertTrue(report.matchedByHour)
        assertTrue(report.controlsEarlier in 1..earlier.size * report.settings.controlsPerEvent)
    }

    @Test
    fun `the same data gives the same report`() {
        val bars = planted(9)
        assertEquals(MoveStudy.run(bars, Timeframe.M5, false), MoveStudy.run(bars, Timeframe.M5, false))
    }

    @Test
    fun `too little data or wrong settings give no report`() {
        assertNull(MoveStudy.run(walk(1, MoveStudy.MIN_BARS - 1), Timeframe.M5, false))
        assertNull(MoveStudy.run(walk(1, 6_000), Timeframe.M5, false, MoveSettings(horizon = 0)))
        assertNotNull(MoveSettings(eventShare = 0.5).problem())
        assertEquals(5, MoveSettings.forTimeframe(Timeframe.D1).horizon)
    }

    @Test
    fun `a stop ends the study`() {
        var asked = 0
        val thrown = runCatching { MoveStudy.run(walk(2, 6_000), Timeframe.M5, false) { ++asked > 1 } }.exceptionOrNull()
        assertTrue(thrown is InterruptedException)
    }

    @Test
    fun `the Wilson interval matches the textbook value`() {
        val (lo, hi) = MoveStudy.wilson(10, 100)
        assertEquals(0.05523, lo, 1e-5)
        assertEquals(0.17437, hi, 1e-5)
    }
}
