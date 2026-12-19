package com.fot.core.p23

import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeModels
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.v4.RegimeCategoryV4
import com.fot.core.p23.v4.RegimeIntelligenceV4
import com.fot.core.p23.v4.RegimeIntelligenceV4Model
import com.fot.core.p23.v4.toCategoryV4
import com.fot.core.p23.v4.toLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** V5 R05: the V4 regime intelligence behind the RegimeModel interface. */
class V4RegimeModelTest {
    private fun synthetic(count: Int): List<Candle> = SyntheticFixtures.candles(SyntheticFixtures.eurusd, Timeframe.H1, count)

    /** Warm-up bars (trend UNKNOWN) with a quiet stretch, a volatility spike and a range breakout. */
    private fun structured(): List<Candle> {
        val out = ArrayList<Candle>()
        var p = 1.1000
        for (i in 0 until 160) {
            val range = when (i) {
                in 0..9 -> 0.0010
                in 10..24 -> 0.0004 // contraction
                in 25..29 -> 0.0040 // expansion
                else -> 0.0010
            }
            val drift = when (i) {
                26 -> 0.0050 // break above the prior 19-bar high on an expanded bar
                38 -> -0.0080 // break below
                else -> if (i % 2 == 0) 0.0002 else -0.0002
            }
            val open = p
            val close = p + drift
            out.add(Candle(1_797_292_800_000L + i * 3_600_000L, open, maxOf(open, close) + range / 2, minOf(open, close) - range / 2, close, 1_000.0))
            p = close
        }
        return out
    }

    @Test fun category_and_label_names_are_one_to_one() {
        assertEquals(RegimeCategoryV4.entries.map { it.name }, RegimeLabel.entries.map { it.name })
        RegimeCategoryV4.entries.forEach { assertEquals(it, it.toLabel().toCategoryV4()) }
    }

    @Test fun model_identity_is_recorded_and_registered() {
        assertEquals("fot-v4-regime-intelligence@1", RegimeIntelligenceV4Model.tag)
        assertEquals(RegimeIntelligenceV4.MODEL_TAG, RegimeIntelligenceV4Model.tag)
        assertEquals(RegimeIntelligenceV4Model, RegimeModels.byTag(RegimeIntelligenceV4Model.tag))
        val a = RegimeIntelligenceV4.assessCandles(synthetic(120), "1H", true, 0L, DataQualityState.SYNTHETIC)
        assertEquals(RegimeIntelligenceV4.MODEL_TAG, a.regimeModel)
    }

    @Test fun batch_classify_all_equals_assess_candles_on_every_prefix() {
        for (candles in listOf(synthetic(260), structured())) {
            val batch = RegimeIntelligenceV4Model.classifyAll(candles)
            assertEquals(candles.size, batch.size)
            for (i in candles.indices) {
                val expected = RegimeIntelligenceV4.assessCandles(candles.subList(0, i + 1), "1H", false, 0L, DataQualityState.VALID).primary.toLabel()
                assertEquals("bar $i", expected, batch[i])
                assertEquals("bar $i", expected, RegimeIntelligenceV4Model.classify(candles, i))
            }
        }
    }

    @Test fun constructed_series_exercises_the_non_trend_labels() {
        val labels = RegimeIntelligenceV4Model.classifyAll(structured()).toSet()
        assertTrue("labels: $labels", RegimeLabel.BREAKOUT in labels)
        assertTrue("labels: $labels", RegimeLabel.BREAKDOWN in labels)
        assertTrue("labels: $labels", labels.any { it == RegimeLabel.HIGH_VOLATILITY || it == RegimeLabel.LOW_VOLATILITY })
    }

    @Test fun batch_is_causal_future_bars_never_change_past_labels() {
        val candles = synthetic(300)
        val full = RegimeIntelligenceV4Model.classifyAll(candles)
        val cut = 180
        val perturbed = candles.take(cut + 1) + candles.drop(cut + 1).map { it.copy(open = it.open * 0.8, high = it.high * 0.8, low = it.low * 0.8, close = it.close * 0.8) }
        assertEquals(full.take(cut + 1), RegimeIntelligenceV4Model.classifyAll(perturbed).take(cut + 1))
        for (i in listOf(0, 1, 19, 20, 99, 100, 101, 250)) assertEquals(full[i], RegimeIntelligenceV4Model.classifyAll(candles.subList(0, i + 1)).last())
    }

    @Test fun empty_and_out_of_range_are_unknown() {
        assertEquals(emptyList<RegimeLabel>(), RegimeIntelligenceV4Model.classifyAll(emptyList()))
        assertEquals(RegimeLabel.UNKNOWN, RegimeIntelligenceV4Model.classify(synthetic(5), 9))
        assertEquals(RegimeLabel.UNKNOWN, RegimeIntelligenceV4Model.classifyAll(synthetic(1)).single())
    }

    /** Opt-in: 1M bars through the batch path. Budget ≤ 3 s on a CI runner (JVM evidence only). */
    @Test fun benchmark_one_million_bars() {
        assumeTrue("set FOT_BENCHMARK=1", System.getenv("FOT_BENCHMARK") == "1")
        val candles = synthetic(1_000_000)
        RegimeIntelligenceV4Model.classifyAll(candles.subList(0, 50_000)) // warm-up
        val t0 = System.nanoTime()
        val labels = RegimeIntelligenceV4Model.classifyAll(candles)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("R05 benchmark: RegimeIntelligenceV4Model.classifyAll 1,000,000 bars in $ms ms (JVM; not device evidence)")
        assertEquals(1_000_000, labels.size)
        assertTrue("1M bars took $ms ms (budget 3000 ms)", ms <= 3_000)
    }
}
