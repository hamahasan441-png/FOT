package com.fot.core.p23.v4

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.common.noted
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.DataQualityState
import kotlin.math.abs

/** Multi-dimensional market regime categories; a market may carry a primary and secondary traits. */
enum class RegimeCategoryV4 {
    TRENDING_UP, TRENDING_DOWN, RANGE, HIGH_VOLATILITY, LOW_VOLATILITY, BREAKOUT, BREAKDOWN, TRANSITION, UNKNOWN,
}

data class RegimeFeatureV4(
    val name: String,
    val value: Double?,
    val source: String,
    val qualityState: DataQualityState,
    val semantics: String,
)

data class RegimeAssessmentV4(
    val primary: RegimeCategoryV4,
    val secondary: List<RegimeCategoryV4>,
    val features: List<RegimeFeatureV4>,
    val transitionFlags: List<String>,
    val closedBarConfirmed: Boolean,
    val asOfMs: Long,
    val dataQuality: DataQualityState,
    val confidence: Double?,
    val confidenceSemantics: String = "Uncalibrated regime-fit heuristic; not probability of profit.",
    val secondaryTimeframeContext: String?,
    val trend: String,
    val volatility: String,
    val note: String,
    /** V5 R05: the model tag (`id@version`) that produced [primary]. */
    val regimeModel: String = RegimeIntelligenceV4.MODEL_TAG,
) {
    val category: String get() = primary.name
}

/**
 * Extends the existing causal RegimeClassifier with explicit volatility, breakout/breakdown and
 * transition traits using only closed candles up to the requested bar. No future data is used.
 */
object RegimeIntelligenceV4 {
    const val ENGINE_VERSION = "FOT-V4-regime-intelligence/1"

    /** V5 R05 model identity behind the `RegimeModel` interface ([RegimeIntelligenceV4Model]). */
    const val MODEL_ID = "fot-v4-regime-intelligence"
    const val MODEL_VERSION = 1
    const val MODEL_TAG = "$MODEL_ID@$MODEL_VERSION"

    fun assess(
        series: MarketSeries,
        asOfIndex: Int? = null,
        dataQuality: DataQualityState = if (series.isSynthetic) DataQualityState.SYNTHETIC else DataQualityState.VALID,
        previousRegime: RegimeCategoryV4? = null,
        secondaryTimeframeContext: String? = null,
    ): RegimeAssessmentV4 {
        val idx = (asOfIndex ?: series.candles.lastIndex).coerceIn(0, series.candles.lastIndex.coerceAtLeast(0))
        val prefix = if (series.candles.isEmpty()) emptyList() else series.candles.take(idx + 1)
        return assessCandles(
            candles = prefix,
            timeframeLabel = series.timeframe.label,
            isSynthetic = series.isSynthetic,
            asOfMs = prefix.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L } ?: 0L,
            dataQuality = dataQuality,
            previousRegime = previousRegime,
            secondaryTimeframeContext = secondaryTimeframeContext,
        )
    }

    fun assessCandles(
        candles: List<Candle>,
        timeframeLabel: String,
        isSynthetic: Boolean,
        asOfMs: Long,
        dataQuality: DataQualityState,
        previousRegime: RegimeCategoryV4? = null,
        secondaryTimeframeContext: String? = null,
    ): RegimeAssessmentV4 {
        if (candles.isEmpty()) {
            return RegimeAssessmentV4(
                primary = RegimeCategoryV4.UNKNOWN,
                secondary = emptyList(),
                features = emptyList(),
                transitionFlags = emptyList(),
                closedBarConfirmed = false,
                asOfMs = asOfMs,
                dataQuality = DataQualityState.INVALID,
                confidence = null,
                secondaryTimeframeContext = secondaryTimeframeContext,
                trend = RegimeClassifier.UNKNOWN,
                volatility = "UNKNOWN",
                note = "No candles available; regime UNKNOWN. No category is forced.",
            )
        }
        val quality = if (dataQuality == DataQualityState.SYNTHETIC || isSynthetic) DataQualityState.SYNTHETIC else dataQuality
        val trend = runCatching { RegimeClassifier.classifySeries(candles).lastOrNull() ?: RegimeClassifier.UNKNOWN }.noted("State of the market").getOrDefault(RegimeClassifier.UNKNOWN)
        val atrSeries = runCatching {
            IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to 14.0)))?.output("atr")
        }.noted("ATR for the state of the market").getOrNull()
        val adxSeries = runCatching {
            IndicatorRegistry.compute("adx", IndicatorInput(candles, mapOf("period" to 14.0)))?.output("adx")
        }.noted("ADX for the state of the market").getOrNull()
        val atr = atrSeries?.lastOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val adx = adxSeries?.lastOrNull()?.takeIf { it.isFinite() }
        val close = candles.last().close
        val recentAtrs = atrSeries?.takeLast(100)?.filterNotNull()?.filter { it.isFinite() && it > 0.0 }.orEmpty()
        val medianAtr = if (recentAtrs.isEmpty()) null else recentAtrs.sorted()[recentAtrs.size / 2]
        val atrRatio = if (atr != null && medianAtr != null && medianAtr > 0.0) atr / medianAtr else null

        val lookback = candles.takeLast(minOf(20, candles.size))
        val priorWindow = if (lookback.size > 1) lookback.dropLast(1) else emptyList()
        val priorHigh = priorWindow.maxOfOrNull { it.high }
        val priorLow = priorWindow.minOfOrNull { it.low }
        val rangeExpansion = priorWindow.isNotEmpty() && (candles.last().high - candles.last().low) > (priorWindow.sumOf { it.high - it.low } / priorWindow.size) * 1.35
        val breakout = priorHigh != null && close > priorHigh && rangeExpansion
        val breakdown = priorLow != null && close < priorLow && rangeExpansion

        val volatility = when {
            atrRatio == null -> "UNKNOWN"
            atrRatio >= 1.5 -> "HIGH"
            atrRatio <= 0.6 -> "LOW"
            else -> "NORMAL"
        }
        val secondary = ArrayList<RegimeCategoryV4>()
        if (volatility == "HIGH") secondary.add(RegimeCategoryV4.HIGH_VOLATILITY)
        if (volatility == "LOW") secondary.add(RegimeCategoryV4.LOW_VOLATILITY)
        if (breakout) secondary.add(RegimeCategoryV4.BREAKOUT)
        if (breakdown) secondary.add(RegimeCategoryV4.BREAKDOWN)

        val primary = when {
            trend == RegimeClassifier.TRENDING_UP -> RegimeCategoryV4.TRENDING_UP
            trend == RegimeClassifier.TRENDING_DOWN -> RegimeCategoryV4.TRENDING_DOWN
            trend == RegimeClassifier.RANGE -> RegimeCategoryV4.RANGE
            trend == RegimeClassifier.TRANSITION -> RegimeCategoryV4.TRANSITION
            breakout -> RegimeCategoryV4.BREAKOUT
            breakdown -> RegimeCategoryV4.BREAKDOWN
            volatility == "HIGH" -> RegimeCategoryV4.HIGH_VOLATILITY
            volatility == "LOW" -> RegimeCategoryV4.LOW_VOLATILITY
            else -> RegimeCategoryV4.UNKNOWN
        }
        val transitions = ArrayList<String>()
        if (previousRegime != null && previousRegime != primary) {
            transitions.add("REGIME_SHIFT:${previousRegime.name}->${primary.name}")
            if (previousRegime in setOf(RegimeCategoryV4.TRENDING_UP, RegimeCategoryV4.TRENDING_DOWN) && primary == RegimeCategoryV4.RANGE) {
                transitions.add("TREND_TO_RANGE")
            }
            if (previousRegime == RegimeCategoryV4.RANGE && breakout) transitions.add("RANGE_TO_BREAKOUT")
            if (previousRegime == RegimeCategoryV4.RANGE && breakdown) transitions.add("RANGE_TO_BREAKDOWN")
        }
        if (atrRatio != null && atrRatio >= 1.5) transitions.add("VOLATILITY_EXPANSION")
        if (atrRatio != null && atrRatio <= 0.6) transitions.add("VOLATILITY_CONTRACTION")
        if (rangeExpansion) transitions.add("RANGE_EXPANSION")
        val structuralFlip = candles.size >= 2 && ((candles[candles.size - 2].close < candles[candles.size - 2].open && close > candles.last().open) ||
            (candles[candles.size - 2].close > candles[candles.size - 2].open && close < candles.last().open))
        if (structuralFlip) transitions.add("BAR_DIRECTION_FLIP")

        val features = listOf(
            RegimeFeatureV4("atr14", atr, "IndicatorRegistry:atr", quality, "Average true range (price units), closed bars only."),
            RegimeFeatureV4("atr_vs_100bar_median", atrRatio, "RegimeIntelligenceV4", quality, "Relative volatility; >=1.5 high, <=0.6 low."),
            RegimeFeatureV4("adx14", adx, "IndicatorRegistry:adx", quality, "Trend strength, not directional forecast."),
            RegimeFeatureV4("close", close, "closed candle", quality, "Last closed price."),
            RegimeFeatureV4("prior_20bar_high", priorHigh, "closed candles", quality, "Prior swing reference before last bar."),
            RegimeFeatureV4("prior_20bar_low", priorLow, "closed candles", quality, "Prior swing reference before last bar."),
        )
        val confidence = when {
            quality in setOf(DataQualityState.INVALID, DataQualityState.NOT_CONFIGURED) || primary == RegimeCategoryV4.UNKNOWN -> null
            adx == null || atrRatio == null -> null
            quality == DataQualityState.SYNTHETIC -> 0.5
            else -> (0.35 + (adx / 100.0).coerceIn(0.0, 0.4) + if (rangeExpansion) 0.1 else 0.0).coerceIn(0.0, 0.9)
        }
        val note = buildString {
            append("Closed-bar regime assessment via existing RegimeClassifier plus explicit ATR/ADX/structure features; ")
            append("timeframe=$timeframeLabel; synthetic=$isSynthetic; primary=${primary.name}; secondary=${secondary.joinToString { it.name }.ifBlank { "none" }}; ")
            append("regime may carry multiple traits; no single forced category and no probability claim.")
            if (secondaryTimeframeContext != null) append(" Higher timeframe context: $secondaryTimeframeContext.")
        }
        return RegimeAssessmentV4(
            primary = primary,
            secondary = secondary.distinct(),
            features = features,
            transitionFlags = transitions.distinct(),
            closedBarConfirmed = true,
            asOfMs = asOfMs,
            dataQuality = quality,
            confidence = confidence,
            secondaryTimeframeContext = secondaryTimeframeContext,
            trend = trend,
            volatility = volatility,
            note = note,
        )
    }

    fun transitionDistance(a: RegimeCategoryV4, b: RegimeCategoryV4): String = if (a == b) "SAME" else "SHIFT"
}
