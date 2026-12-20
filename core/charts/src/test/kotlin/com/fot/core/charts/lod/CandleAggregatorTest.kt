package com.fot.core.charts.lod

import com.fot.core.charts.engine.ChartInteraction
import com.fot.core.charts.ChartViewport
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** V5 C03: level-of-detail pyramid. */
class CandleAggregatorTest {
    private fun series(n: Int, seed: Long): List<Candle> {
        val rnd = Random(seed)
        var price = 100.0
        return List(n) { i ->
            val open = price
            val close = (price + rnd.nextDouble(-1.0, 1.0)).coerceAtLeast(1.0)
            val high = maxOf(open, close) + rnd.nextDouble(0.0, 2.0) * (if (rnd.nextInt(50) == 0) 10 else 1)
            val low = (minOf(open, close) - rnd.nextDouble(0.0, 2.0)).coerceAtLeast(0.5)
            price = close
            Candle(1_600_000_000_000L + i * 900_000L, open, high, low, close, rnd.nextDouble(0.0, 100.0))
        }
    }

    private fun ok(result: LodBuildResult): LodPyramid = (result as LodBuildResult.Ok).pyramid

    @Test
    fun everyLevelKeepsExactHighsLowsFirstAndLast_property() {
        // Property test over random lengths (including shorter than one step and non-multiples of 4).
        val rnd = Random(7)
        repeat(60) { trial ->
            val n = if (trial < 6) trial + 1 else rnd.nextInt(1, 5_000)
            val raw = series(n, seed = trial.toLong())
            val pyramid = ok(CandleAggregator.build(raw, "fp2:test-$trial"))
            assertEquals(n, pyramid.baseSize)
            for (level in pyramid.levels) {
                assertEquals((n + level.step - 1) / level.step, level.size)
                for (b in 0 until level.size) {
                    val from = b * level.step
                    val to = minOf(from + level.step, n)
                    val slice = raw.subList(from, to)
                    assertEquals(slice.maxOf { it.high }, level.high[b], 0.0)
                    assertEquals(slice.minOf { it.low }, level.low[b], 0.0)
                    assertEquals(slice.first().open, level.open[b], 0.0)
                    assertEquals(slice.last().close, level.close[b], 0.0)
                    assertEquals(slice.first().openTimeEpochMs, level.openTimeMs[b])
                    assertEquals(slice.sumOf { it.volume }, level.volume[b], 1e-6)
                }
            }
            // The global extremes survive to the top level.
            val top = pyramid.levels.last()
            assertEquals(1, top.size)
            assertEquals(raw.maxOf { it.high }, top.high[0], 0.0)
            assertEquals(raw.minOf { it.low }, top.low[0], 0.0)
        }
    }

    @Test
    fun windowAtLevelZeroReturnsExactBarsAndAggregatedWindowsCoverTheRange() {
        val raw = series(10_000, 3)
        val pyramid = ok(CandleAggregator.build(raw, "fp2:w"))
        val exact = pyramid.window(raw, level = 0, firstIndex = 1234, count = 300)
        assertEquals(raw.subList(1234, 1534), exact.bars)
        assertTrue(!exact.isAggregated)

        val level = pyramid.levelFor(visibleBars = 10_000, pixelWidth = 800)
        assertEquals(2, level) // 10,000 / 16 = 625 drawn bars <= 800 px; 10,000 / 4 = 2,500 does not fit
        val agg = pyramid.window(raw, level, 0, 10_000)
        assertEquals(16, agg.step)
        assertEquals(625, agg.bars.size)
        assertEquals(raw.maxOf { it.high }, agg.bars.maxOf { it.high }, 0.0)
        assertEquals(raw.minOf { it.low }, agg.bars.minOf { it.low }, 0.0)
        // Zooming back in returns the exact bars again.
        assertEquals(0, pyramid.levelFor(visibleBars = 500, pixelWidth = 800))
    }

    @Test
    fun invalidDataFailsInsteadOfApproximating() {
        val raw = series(100, 1).toMutableList()
        raw[40] = raw[40].copy(high = Double.NaN)
        val failed = CandleAggregator.build(raw, "fp2:bad")
        assertTrue(failed is LodBuildResult.Failed)
        assertTrue((failed as LodBuildResult.Failed).notice.contains("exact-bar cap"))
        assertTrue(CandleAggregator.build(series(10, 1), "") is LodBuildResult.Failed)
        // Empty dataset builds an empty pyramid.
        assertEquals(0, ok(CandleAggregator.build(emptyList(), "fp2:empty")).levels.size)
    }

    @Test
    fun cacheIsKeyedByFingerprintAndZoomDoesNotRebuild() {
        val raw = series(5_000, 9)
        val cache = LodCache(maxEntries = 2)
        val first = ok(cache.getOrBuild("fp2:a") { raw })
        repeat(20) { zoom -> ok(cache.getOrBuild("fp2:a") { error("must not rebuild on zoom $zoom") }).levelFor(100 + zoom * 200, 400) }
        assertSame(first, ok(cache.getOrBuild("fp2:a") { raw }))
        assertEquals(1, cache.buildCount)
        cache.getOrBuild("fp2:b") { raw }
        assertEquals(2, cache.buildCount)
    }

    @Test
    fun zoomBeyondTheExactBarCapOnlyWithALodPyramid() {
        val total = 200_000
        val start = ChartViewport(total - 600, 600)
        val capped = ChartInteraction.zoom(start, total, factor = 8.0)
        assertEquals(ChartInteraction.MAX_VISIBLE_BARS, capped.visibleCount)
        val lod = ChartInteraction.zoom(start, total, factor = 8.0, maxVisibleBars = ChartInteraction.MAX_LOD_VISIBLE_BARS)
        assertEquals(4_800, lod.visibleCount)
        val full = ChartInteraction.zoom(lod, total, factor = 1_000.0, maxVisibleBars = ChartInteraction.MAX_LOD_VISIBLE_BARS)
        assertEquals(total, full.visibleCount)
    }

    /**
     * §11 budget, JVM figures: 1,000,000 bars build in <= 2 s and the pyramid holds <= 2x the raw bar
     * array (raw = time + OHLCV primitive columns, RAW_BYTES_PER_BAR each). Five-year M15 is ~175,000
     * bars, so 1M bars covers it with room. Printed for the evidence report.
     */
    @Test
    fun benchmarkOneMillionBarsJvm() {
        val n = 1_000_000
        val raw = series(n, 42)
        CandleAggregator.build(raw.subList(0, 50_000), "fp2:warm") // JIT warm-up
        val t0 = System.nanoTime()
        val pyramid = ok(CandleAggregator.build(raw, "fp2:bench"))
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        val rawBytes = n * LodPyramid.RAW_BYTES_PER_BAR
        val ratio = pyramid.byteSize.toDouble() / rawBytes
        println("C03 LOD benchmark (JVM): bars=$n levels=${pyramid.levels.size} buildMs=${"%.1f".format(ms)} pyramidBytes=${pyramid.byteSize} rawBytes=$rawBytes ratio=${"%.3f".format(ratio)}")
        assertTrue("build took $ms ms", ms <= 2_000.0)
        assertTrue("pyramid/raw = $ratio", ratio <= 2.0)
        assertEquals(raw.maxOf { it.high }, pyramid.levels.last().high[0], 0.0)
    }
}
