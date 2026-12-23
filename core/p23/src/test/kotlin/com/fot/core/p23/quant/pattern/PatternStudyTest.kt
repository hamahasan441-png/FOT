package com.fot.core.p23.quant.pattern

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import java.util.Random
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternStudyTest {
    private val hour = 3_600_000L

    private fun walk(n: Int, seed: Long, size: (Int) -> Double = { 0.004 }): DoubleArray {
        val r = Random(seed)
        var p = 100.0
        return DoubleArray(n) { i -> p *= exp(size(i) * r.nextGaussian()); p }
    }

    private fun series(closes: DoubleArray, seed: Long = 1): MarketSeries {
        val r = Random(seed + 99)
        return MarketSeries("TEST", Timeframe.H1, closes.indices.map { i ->
            val open = if (i == 0) closes[0] else closes[i - 1]
            Candle(1_600_000_000_000L / hour * hour + i * hour, open, maxOf(open, closes[i]) * (1 + 0.001 * r.nextDouble()), minOf(open, closes[i]) * (1 - 0.001 * r.nextDouble()), closes[i], 1.0)
        })
    }

    private fun correlation(x: DoubleArray, a: Int, b: Int, m: Int): Double {
        val p = DoubleArray(m) { ln(x[a - m + 1 + it]) }
        val q = DoubleArray(m) { ln(x[b - m + 1 + it]) }
        val pm = p.average(); val qm = q.average()
        var pq = 0.0; var pp = 0.0; var qq = 0.0
        for (i in 0 until m) { pq += (p[i] - pm) * (q[i] - qm); pp += (p[i] - pm) * (p[i] - pm); qq += (q[i] - qm) * (q[i] - qm) }
        return pq / sqrt(pp * qq)
    }

    @Test fun theFastSweepGivesTheCorrelationsOfTheDefinition() {
        val x = walk(1_500, 3).also { v -> for (i in 700..760) v[i] = v[700] } // a flat piece has no shape
        for (m in listOf(8, 33)) {
            val shapes = Shapes(x, m)
            var rows = 0
            shapes.sweep(m - 1, m) { t, like, last ->
                assertEquals(t - m, last)
                if (t % 37 == 0) for (e in m - 1..last step 11) {
                    rows++
                    val flat = (t in 700 + m - 1..760) || (e in 700 + m - 1..760)
                    if (flat) assertTrue(like[e].isNaN()) else assertEquals("$t $e", correlation(x, t, e, m), like[e], 1e-7)
                }
            }
            assertTrue(rows > 1_000)
            assertEquals(1.0, shapes.like(shapes.shape(100), 100), 1e-12)
        }
    }

    @Test fun warpingIsTheBestPathInsideItsBand() {
        val r = Random(5)
        repeat(50) {
            val n = 6
            val a = DoubleArray(n) { r.nextGaussian() }
            val b = DoubleArray(n) { r.nextGaussian() }
            val band = r.nextInt(n)
            fun path(i: Int, j: Int): Double = if (i < 0 || j < 0 || Math.abs(i - j) > band) Double.POSITIVE_INFINITY else (a[i] - b[j]) * (a[i] - b[j]) + if (i == 0 && j == 0) 0.0 else minOf(path(i - 1, j), path(i, j - 1), path(i - 1, j - 1))
            assertEquals(path(n - 1, n - 1), Shapes.warped(a, b, band), 1e-12)
            assertEquals(a.indices.sumOf { (a[it] - b[it]) * (a[it] - b[it]) }, Shapes.warped(a, b, 0), 1e-12)
        }
        // The same shape one bar later is close when it may move.
        val s = DoubleArray(40) { Math.sin(it / 4.0) }
        val late = DoubleArray(40) { Math.sin((it - 1) / 4.0) }
        assertTrue(Shapes.warped(s, late, 2) < Shapes.warped(s, late, 0) / 5)
        assertEquals(Double.POSITIVE_INFINITY, Shapes.warped(s, late, 0, limit = 1e-6), 0.0)
    }

    @Test fun laterBarsChangeNothingThatWasKnownBefore() {
        val x = walk(9_000, 11)
        val cutAt = 7_000
        // The nearest earlier window of every bar is the same without the later bars.
        fun nearest(v: DoubleArray): List<Int> = ArrayList<Int>().also { out -> Shapes(v, 24).sweep(23, 24) { t, like, last -> if (t < cutAt) out += Shapes.best(like, 23, last, 1, 12).firstOrNull() ?: -1 } }
        assertEquals(nearest(x.copyOf(cutAt)), nearest(x))
        // Prices after the end of the earlier part cannot choose the repeating shapes.
        val a = PatternStudy.of(series(x), false)!!.run(24, Likeness.SHAPE)
        val other = x.copyOf().also { v -> val w = walk(9_000, 12); for (i in 5_700 until v.size) v[i] = v[5_699] * w[i] / w[5_699] }
        val b = PatternStudy.of(series(other), false)!!.run(24, Likeness.SHAPE)
        assertTrue(a.shapes.isNotEmpty())
        assertEquals(a.shapes.map { it.seenAt to it.firstEdge }, b.shapes.map { it.seenAt to it.firstEdge })
        // Every similar time of now had ended its later move before the window of now was complete.
        assertEquals(PatternStudy.NEIGHBOURS, a.now.size)
        assertTrue(a.now.all { it.at + PatternStudy.HORIZON + 1 <= x.size - 1 })
    }

    /** A sharp shape that comes back about every 60 bars and ends where it began, so its own drift says nothing. After it the price goes up when [works]. */
    private fun planted(seed: Long, works: Boolean, inside: BooleanArray = BooleanArray(9_000)): DoubleArray {
        val r = Random(seed)
        val shape = DoubleArray(24) { i -> if (i < 12) 0.006 * (if (i % 4 < 2) 1 else -1) else 0.006 * (if (i % 6 < 3) -1 else 1) }
        val out = DoubleArray(9_000)
        var p = 100.0
        var i = 0
        while (i < out.size) {
            repeat(20 + r.nextInt(30)) { if (i < out.size) { p *= exp(0.003 * r.nextGaussian()); out[i++] = p } }
            for ((k, s) in shape.withIndex()) if (i < out.size) { inside[i] = k < shape.size - 1; p *= exp(s + 0.0005 * r.nextGaussian()); out[i++] = p }
            repeat(14) { if (i < out.size) { p *= exp((if (works) 0.0015 else 0.0) + 0.003 * r.nextGaussian()); out[i++] = p } }
        }
        return out
    }

    @Test fun aPlantedShapeIsFoundAndItsEffectOnlyWhenThereIsOne() {
        val real = PatternStudy.of(series(planted(1, true)), false)!!.run(24, Likeness.SHAPE)
        val best = real.shapes.filter { it.holds(real.shapes.size) }
        assertTrue(real.shapes.joinToString { "${it.firstCount} ${it.firstEdge} ${it.laterCount} ${it.laterEdge} ${it.shiftedP}" }, best.isNotEmpty() && best.all { it.firstEdge > 0 && it.laterEdge > 0 })
        assertTrue("similar times help too", real.similar!!.later.mean > 0.1)
        // Without an effect the shape still comes back. Only a window that ends inside of it may tell the next move: the rest of the shape.
        val inside = BooleanArray(9_000)
        val without = PatternStudy.of(series(planted(1, false, inside)), false)!!.run(24, Likeness.SHAPE)
        assertTrue("the shape is still found", without.shapes.any { it.firstCount > 60 })
        assertTrue(without.shapes.joinToString { "${it.seenAt} ${inside[it.seenAt]} ${it.firstEdge} ${it.laterEdge} ${it.shiftedP}" }, without.shapes.filter { it.holds(without.shapes.size) }.all { inside[it.seenAt] })
    }

    @Test fun randomPricesGiveNoPattern() {
        var shapes = 0
        var similar = 0
        val runs = 24
        java.util.stream.IntStream.range(0, runs).parallel().mapToObj { i -> PatternStudy.of(series(walk(9_000, 100L + i), i.toLong()), false)!!.run(16 + 8 * (i % 3), if (i % 2 == 0) Likeness.SHAPE else Likeness.WARPED) }.toList().forEach { r ->
            if (r.shapes.any { it.holds(r.shapes.size) }) shapes++
            if (r.similar?.holds(1) == true) similar++
        }
        // Each test may fail once in twenty.
        assertTrue("$shapes of $runs runs found a shape by chance", shapes <= 4)
        assertTrue("$similar of $runs runs found similar times by chance", similar <= 4)
    }

    @Test fun aChangeOfTheMovesIsNamedWithTheBarThatShowedIt() {
        var late = 0
        for (seed in 1L..20L) {
            val x = walk(1_600, seed) { if (it < 800) 0.003 else 0.008 }
            val found = VolatilityShifts.find(x)
            val s = found.minByOrNull { Math.abs(it.at - 800) } ?: throw AssertionError("seed $seed: nothing")
            assertTrue("seed $seed: ${s.at}", s.at in 770..830)
            assertTrue("${s.ratio}", s.ratio in 1.8..4.0)
            assertTrue("known at ${s.knownAt}", s.knownAt >= s.at + VolatilityShifts.MIN_PART / 2)
            // One bar earlier the history does not show it: the claim about the time is checked, not assumed.
            val before = VolatilityShifts.find(x.copyOf(s.knownAt))
            assertTrue("seed $seed: already known", before.none { Math.abs(it.at - s.at) <= 12 })
            assertTrue("seed $seed: still unknown", VolatilityShifts.find(x.copyOf(s.knownAt + 1)).any { Math.abs(it.at - s.at) <= 12 })
            late = maxOf(late, s.knownAt - s.at)
        }
        assertTrue("$late bars until it was known", late in 12..200)
        // Fat tails alone are no change.
        val r = Random(8)
        val alarms = (1..60).count { var p = 100.0; VolatilityShifts.find(DoubleArray(1_600) { p *= exp(0.003 * r.nextGaussian() / sqrt((1..4).sumOf { r.nextGaussian().let { g -> g * g } } / 4)); p }).isNotEmpty() }
        assertTrue("$alarms of 60 false alarms", alarms <= 3)
    }

    @Test fun shortHistoriesAreRefused() {
        assertEquals(null, PatternStudy.of(series(walk(3_000, 1)), false))
        assertTrue(VolatilityShifts.find(walk(50, 1)).isEmpty())
        assertTrue(VolatilityShifts.find(DoubleArray(500) { 100.0 }).isEmpty())
    }
}
