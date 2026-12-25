package com.fot.core.p23.v4

import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeModel
import com.fot.core.autonomous.regime.RegimeModels
import com.fot.core.common.noted
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.DataQualityState

/** V5 R05: the V4 categories are the canonical vocabulary, value for value. */
fun RegimeCategoryV4.toLabel(): RegimeLabel = RegimeLabel.valueOf(name)

fun RegimeLabel.toCategoryV4(): RegimeCategoryV4 = RegimeCategoryV4.valueOf(name)

/**
 * V5 R05: `RegimeIntelligenceV4`'s primary category behind the [RegimeModel] interface.
 * [classify] delegates to [RegimeIntelligenceV4.assessCandles] on the prefix unchanged.
 * [classifyAll] computes the same primary category in one causal pass (indicators once, a sliding
 * 100-bar ATR median and a 20-bar structure window) so a long series is not re-assessed per bar;
 * its output equals [classify] at every bar (parity test).
 */
object RegimeIntelligenceV4Model : RegimeModel {
    override val id: String = RegimeIntelligenceV4.MODEL_ID
    override val version: Int = RegimeIntelligenceV4.MODEL_VERSION
    override val vocabulary: List<RegimeLabel> = RegimeLabel.entries.toList()

    // core:autonomous cannot see core:p23, so the model registers itself on first use.
    init {
        RegimeModels.register(this)
    }

    override fun classify(candles: List<Candle>, index: Int): RegimeLabel {
        if (index !in candles.indices) return RegimeLabel.UNKNOWN
        return RegimeIntelligenceV4.assessCandles(
            candles = candles.subList(0, index + 1),
            timeframeLabel = "",
            isSynthetic = false,
            asOfMs = 0L,
            dataQuality = DataQualityState.VALID,
        ).primary.toLabel()
    }

    override fun classifyAll(candles: List<Candle>): List<RegimeLabel> {
        val n = candles.size
        if (n == 0) return emptyList()
        val trend = runCatching { RegimeClassifier.classifySeries(candles) }.noted("Market state").getOrNull()
        val atrSeries = runCatching { IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to 14.0)))?.output("atr") }.noted("Average range").getOrNull()
        val window = SortedWindow()
        val out = ArrayList<RegimeLabel>(n)
        for (i in 0 until n) {
            // Volatility: ATR vs the median of the last 100 valid ATR values (same window as assessCandles).
            var ratio: Double? = null
            if (atrSeries != null) {
                val added = atrSeries.getOrNull(i)
                if (added != null && added.isFinite() && added > 0.0) window.add(added)
                val leaving = i - 100
                if (leaving >= 0) {
                    val removed = atrSeries.getOrNull(leaving)
                    if (removed != null && removed.isFinite() && removed > 0.0) window.remove(removed)
                }
                val atr = added?.takeIf { it.isFinite() && it > 0.0 }
                val median = window.median()
                ratio = if (atr != null && median != null && median > 0.0) atr / median else null
            }
            // Structure: prior 19 bars of the 20-bar lookback.
            val start = maxOf(0, i - 19)
            var breakout = false
            var breakdown = false
            if (i - start >= 1) {
                var priorHigh = Double.NEGATIVE_INFINITY
                var priorLow = Double.POSITIVE_INFINITY
                var rangeSum = 0.0
                for (j in start until i) {
                    val c = candles[j]
                    if (c.high > priorHigh) priorHigh = c.high
                    if (c.low < priorLow) priorLow = c.low
                    rangeSum += c.high - c.low
                }
                val last = candles[i]
                val rangeExpansion = (last.high - last.low) > (rangeSum / (i - start)) * 1.35
                breakout = last.close > priorHigh && rangeExpansion
                breakdown = last.close < priorLow && rangeExpansion
            }
            val volatility = when {
                ratio == null -> "UNKNOWN"
                ratio >= 1.5 -> "HIGH"
                ratio <= 0.6 -> "LOW"
                else -> "NORMAL"
            }
            val t = trend?.getOrNull(i) ?: RegimeClassifier.UNKNOWN
            out.add(
                when {
                    t == RegimeClassifier.TRENDING_UP -> RegimeLabel.TRENDING_UP
                    t == RegimeClassifier.TRENDING_DOWN -> RegimeLabel.TRENDING_DOWN
                    t == RegimeClassifier.RANGE -> RegimeLabel.RANGE
                    t == RegimeClassifier.TRANSITION -> RegimeLabel.TRANSITION
                    breakout -> RegimeLabel.BREAKOUT
                    breakdown -> RegimeLabel.BREAKDOWN
                    volatility == "HIGH" -> RegimeLabel.HIGH_VOLATILITY
                    volatility == "LOW" -> RegimeLabel.LOW_VOLATILITY
                    else -> RegimeLabel.UNKNOWN
                },
            )
        }
        return out
    }

    /** Sorted multiset of doubles with O(log n) search and O(n) shift; n ≤ 100 here. */
    private class SortedWindow {
        private val values = ArrayList<Double>(128)

        fun add(v: Double) {
            var idx = values.binarySearch(v)
            if (idx < 0) idx = -idx - 1
            values.add(idx, v)
        }

        fun remove(v: Double) {
            val idx = values.binarySearch(v)
            if (idx >= 0) values.removeAt(idx)
        }

        /** `sorted()[size / 2]`, as assessCandles computes it; null when empty. */
        fun median(): Double? = if (values.isEmpty()) null else values[values.size / 2]
    }
}
