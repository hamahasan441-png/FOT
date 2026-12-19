package com.fot.core.autonomous.observer

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Feed status labels required by P2.2. Synthetic data can never become LIVE in this build. */
@Serializable
enum class FeedStatus { LIVE, DELAYED, HISTORICAL, SYNTHETIC, DISCONNECTED, UNKNOWN }

@Serializable
enum class ObservationCategory {
    STRUCTURE, BOS_CHOCH_MSS, REGIME, LIQUIDITY, FVG, ORDER_BLOCK, DISPLACEMENT, INDUCEMENT,
    PREMIUM_DISCOUNT, MTF_ALIGNMENT, VOLATILITY, VOLUME, ORDER_FLOW, SPREAD_DATA_QUALITY, SESSION, CROSS_ASSET,
}

@Serializable
enum class ObservationPolarity { BULLISH, BEARISH, NEUTRAL, WARNING, INFO }

@Serializable
enum class Objectivity { OBJECTIVE_CALCULATION, SUBJECTIVE_INTERPRETATION }

object ConfirmationState {
    const val CONFIRMED = "CONFIRMED"
    const val UNCONFIRMED = "UNCONFIRMED"
    const val PENDING = "PENDING"
    const val INVALIDATED = "INVALIDATED"
    const val NOT_AVAILABLE = "NOT_AVAILABLE"
}

@Serializable
data class MarketObservation(
    val id: String,
    val symbol: String,
    val timeframeLabel: String,
    val timestampMs: Long,
    val barIndex: Int,
    val dataSource: String,
    val feedStatus: FeedStatus,
    val category: ObservationCategory,
    val ruleId: String,
    val ruleDescription: String,
    val polarity: ObservationPolarity,
    val objectivity: Objectivity,
    val evidence: List<String>,
    val confidence: Double,
    val confirmationState: String,
    val confirmationDetail: String,
    val invalidationCondition: String,
    val missingDataWarnings: List<String> = emptyList(),
    val interpretiveNote: String = "",
)

@Serializable
data class GapInfo(val fromTimeMs: Long, val toTimeMs: Long, val missingBarsEstimate: Int)

@Serializable
data class DataQualityReport(
    val status: String,
    val candleCount: Int,
    val firstTimeMs: Long?,
    val lastTimeMs: Long?,
    val duplicateCount: Int,
    val nonMonotonicCount: Int,
    val gapCount: Int,
    val gaps: List<GapInfo>,
    val nonPositivePriceCount: Int,
    val zeroVolumeCount: Int,
    val staleAtObservedTime: Boolean,
    val volumeReliability: String,
    val warnings: List<String>,
)

@Serializable
data class FeedCapabilities(
    val feedId: String = "synthetic-demo-fixture",
    val feedLabel: String = "Synthetic demo feed",
    val genuineVolume: Boolean = false,
    val bidAsk: Boolean = false,
    val tickData: Boolean = false,
    val orderBook: Boolean = false,
    val providerNote: String = "Synthetic OHLCV fixture. No live, broker, tick or order-book provider is configured.",
)

@Serializable
data class OrderFlowCapabilities(
    val providerId: String = "NOT_CONFIGURED",
    val bidAskSupported: Boolean = false,
    val orderBookSupported: Boolean = false,
    val tickSupported: Boolean = false,
    val note: String = "No order-flow provider configured. OTC Forex has no centralized order book, so exchange order-flow claims are not made.",
)

@Serializable
data class HigherTimeframeSeries(val label: String, val timeframe: Timeframe, val candles: List<Candle>)

@Serializable
data class CrossAssetSeries(val symbol: String, val candles: List<Candle>, val feedLabel: String = "Synthetic demo feed")

data class ObserverRequest(
    val symbol: String,
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val feedCapabilities: FeedCapabilities = FeedCapabilities(),
    val feedStatus: FeedStatus = FeedStatus.SYNTHETIC,
    val higherTimeframes: List<HigherTimeframeSeries> = emptyList(),
    val crossAssets: List<CrossAssetSeries> = emptyList(),
    val orderFlowCapabilities: OrderFlowCapabilities = OrderFlowCapabilities(),
    val spreadTicks: Double? = null,
    val normalSpreadTicks: Double = 2.0,
    val tickSize: Double = 0.0001,
    val nowEpochMs: Long? = null,
    val lookbackBars: Int = 120,
)

@Serializable
data class MarketObserverReport(
    val symbol: String,
    val timeframeLabel: String,
    val observedAtMs: Long,
    val barIndex: Int,
    val feedId: String,
    val feedLabel: String,
    val feedStatus: FeedStatus,
    val dataIsSynthetic: Boolean,
    val observations: List<MarketObservation>,
    val dataQuality: DataQualityReport,
    val missingDataWarnings: List<String>,
    val capabilityNotes: List<String>,
    val subjectiveCount: Int,
    val objectiveCount: Int,
    val interpretiveDisclaimer: String = "ICT/SMC observations are rule-based subjective interpretations, not indisputable market facts. Objective calculations are deterministic from visible data only.",
    val generatedBy: String = "fot-deterministic-market-observer-2.2.0",
    val externalAiUsed: Boolean = false,
    val lookAheadGuard: Boolean = true,
)

/**
 * Deterministic, point-in-time market observer. It runs on the visible candle prefix only and
 * labels every output as objective calculation or subjective interpretation, with evidence,
 * confidence, confirmation state, invalidation and missing-data warnings.
 */
class MarketObserver(private val historyLimit: Int = 64) {
    private val history = ArrayDeque<MarketObserverReport>()
    val latest: MarketObserverReport? get() = history.lastOrNull()
    val historySnapshot: List<MarketObserverReport> get() = history.toList()

    fun observe(input: ObserverRequest): MarketObserverReport {
        val request = sanitizeFeedStatus(input)
        val feedHonestyWarning = if (input.feedStatus == FeedStatus.LIVE && request.feedStatus != FeedStatus.LIVE) {
            listOf("Feed status LIVE was requested for a synthetic/unconfigured feed; reported as ${request.feedStatus.name}. Synthetic data is never labelled LIVE.")
        } else emptyList()
        val candles = request.candles
        val tf = request.timeframe
        val tfMs = tf.minutes * 60_000L
        val dataQuality = DataQualityAnalyzer.analyze(candles, tf, request.nowEpochMs, request.feedCapabilities, request.feedStatus)
        if (candles.isEmpty()) {
            val missing = (listOf("No candles supplied; all observations unavailable.") + feedHonestyWarning + dataQuality.warnings).distinct()
            val obs = listOf(
                observation(
                    request, 0, 0L, -1, ObservationCategory.SPREAD_DATA_QUALITY, "NO_DATA", "No candles supplied",
                    ObservationPolarity.WARNING, Objectivity.OBJECTIVE_CALCULATION, listOf("Candle count = 0"), 0.0,
                    ConfirmationState.NOT_AVAILABLE, "No data", "N/A", missing, "",
                ),
            )
            return finish(request, obs, dataQuality, missing, 0L, -1)
        }
        val lastIndex = candles.lastIndex
        val last = candles[lastIndex]
        val closeTimeMs = last.openTimeEpochMs + tfMs
        val observations = ArrayList<MarketObservation>()
        val missingWarnings = ArrayList<String>(feedHonestyWarning)
        fun obsM(
            category: ObservationCategory,
            ruleId: String,
            description: String,
            polarity: ObservationPolarity,
            objectivity: Objectivity,
            evidence: List<String>,
            confidence: Double,
            confirmation: String,
            confirmationDetail: String,
            invalidation: String,
            missing: List<String> = emptyList(),
            note: String = if (objectivity == Objectivity.SUBJECTIVE_INTERPRETATION) SUBJECTIVE_NOTE else "",
        ): MarketObservation {
            val o = observation(
                request, lastIndex, closeTimeMs, lastIndex, category, ruleId, description, polarity, objectivity,
                evidence, confidence.coerceIn(0.0, 1.0), confirmation, confirmationDetail, invalidation, missing, note,
            )
            observations.add(o)
            missingWarnings.addAll(missing)
            return o
        }

        // 1. Regime (causal ADX/EMA classification shared with Backtest Lab).
        val regimes = com.fot.core.autonomous.execution.RegimeClassifier.classifySeries(candles)
        val regime = regimes.getOrElse(lastIndex) { "UNKNOWN" }
        val adxSeries = indicator(candles, "adx", mapOf("period" to 14.0), "adx")
        val atrSeries = indicator(candles, "atr", mapOf("period" to 14.0), "atr")
        val ema20 = indicator(candles, "ema", mapOf("period" to 20.0), "ema")
        val ema50 = indicator(candles, "ema", mapOf("period" to 50.0), "ema")
        val atr = atrSeries.getOrNull(lastIndex)?.takeIf { it.isFinite() && it > 0.0 }
        val regimeMissing = if (atr == null || adxSeries.getOrNull(lastIndex) == null) listOf("Insufficient bars for ADX/EMA regime classification.") else emptyList()
        obsM(
            ObservationCategory.REGIME, "REGIME_ADX_EMA", "Causal regime: ADX(14), EMA20 vs EMA50 and close location.",
            when (regime) {
                "TRENDING_UP" -> ObservationPolarity.BULLISH
                "TRENDING_DOWN" -> ObservationPolarity.BEARISH
                else -> ObservationPolarity.NEUTRAL
            },
            Objectivity.OBJECTIVE_CALCULATION,
            listOf(
                "regime=$regime",
                "regimeModel=${com.fot.core.autonomous.regime.AdxEmaRegimeModel.tag}",
                "ADX14=${fmt(adxSeries.getOrNull(lastIndex))}",
                "EMA20=${fmt(ema20.getOrNull(lastIndex))}",
                "EMA50=${fmt(ema50.getOrNull(lastIndex))}",
                "close=${fmt(last.close)}",
            ),
            if (atr == null) 0.3 else 0.72, if (regime == "UNKNOWN") ConfirmationState.NOT_AVAILABLE else ConfirmationState.CONFIRMED,
            "Classified at bar $lastIndex close from visible bars only.",
            "Regime changes when a later bar-close ADX/EMA classification differs.", regimeMissing,
            note = "Regime labels are deterministic rule outputs; the thresholds are model assumptions, not objective market facts.",
        )

        // 2. Market structure, swings, BOS/CHoCH/MSS.
        val structure = StructureAnalyzer.analyze(candles, lookback = request.lookbackBars)
        val lastSwingHigh = structure.swings.lastOrNull { it.isHigh }
        val lastSwingLow = structure.swings.lastOrNull { !it.isHigh }
        if (lastSwingHigh != null && lastSwingLow != null) {
            val recentSwings = structure.swings.takeLast(6)
            obsM(
                ObservationCategory.STRUCTURE, "SWING_STRUCTURE", "Confirmed fractal swings (left/right strength 2) and HH/HL/LH/LL sequence.",
                when (structure.bias) {
                    "BULLISH" -> ObservationPolarity.BULLISH
                    "BEARISH" -> ObservationPolarity.BEARISH
                    else -> ObservationPolarity.NEUTRAL
                },
                Objectivity.OBJECTIVE_CALCULATION,
                listOf(
                    "structureBias=${structure.bias}",
                    "lastConfirmedSwingHigh=${fmt(lastSwingHigh.price)} @ bar ${lastSwingHigh.index}",
                    "lastConfirmedSwingLow=${fmt(lastSwingLow.price)} @ bar ${lastSwingLow.index}",
                    "recentSwings=" + recentSwings.joinToString(" | ") { "${if (it.isHigh) "H" else "L"}@${it.index}:${fmt(it.price)}" },
                ),
                0.75, ConfirmationState.CONFIRMED,
                "Swings require 2 bars on each side; only swings confirmed by or before bar $lastIndex are used.",
                "A close beyond the last confirmed swing high/low that changes the HH/HL or LH/LL sequence invalidates this bias.",
            )
        } else {
            obsM(
                ObservationCategory.STRUCTURE, "SWING_STRUCTURE", "Confirmed fractal swings and HH/HL/LH/LL sequence.",
                ObservationPolarity.WARNING, Objectivity.OBJECTIVE_CALCULATION,
                listOf("Confirmed swings found: ${structure.swings.size}"), 0.2, ConfirmationState.NOT_AVAILABLE,
                "Not enough confirmed swings.", "N/A", listOf("Need at least two confirmed swing highs and lows for structure analysis."),
            )
        }
        val recentEvents = structure.events.filter { it.index >= lastIndex - 25 && it.index <= lastIndex }.takeLast(4)
        for (ev in recentEvents) {
            obsM(
                ObservationCategory.BOS_CHOCH_MSS, ev.type,
                when (ev.type) {
                    "BOS" -> "Break of Structure: bar close beyond a previously confirmed swing in the trend direction."
                    "CHOCH" -> "Change of Character: bar close beyond a confirmed swing against the prior structure trend."
                    "MSS" -> "Market Structure Shift: CHOCH break with displacement (body > 1.25 ATR and range > 1.2 ATR)."
                    else -> ev.type
                },
                if (ev.direction == Direction.LONG) ObservationPolarity.BULLISH else ObservationPolarity.BEARISH,
                Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("bar=${ev.index}", "close=${fmt(ev.close)}", "brokenLevel=${fmt(ev.level)}", ev.detail),
                0.68, ConfirmationState.CONFIRMED, "Event detected at bar ${ev.index} close using only prior confirmed swings.",
                "A close back through the broken level ${fmt(ev.level)} invalidates the break.", note = SUBJECTIVE_NOTE,
            )
        }

        // 3. Liquidity pools, equal highs/lows, sweeps, inducement.
        val tolerance = max((atr ?: (last.close * 0.001)) * 0.15, last.close * 0.0001)
        val swingHighs = structure.swings.filter { it.isHigh }
        val swingLows = structure.swings.filter { !it.isHigh }
        val equalHighs = findEqualPool(swingHighs, tolerance)
        val equalLows = findEqualPool(swingLows, tolerance)
        if (equalHighs != null) {
            obsM(
                ObservationCategory.LIQUIDITY, "EQUAL_HIGHS", "Equal highs within tolerance form a rest-liquidity pool.",
                ObservationPolarity.NEUTRAL, Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("level=${fmt(equalHighs)}", "tolerance=${fmt(tolerance)}", "swingCount=${swingHighs.size}"),
                0.62, ConfirmationState.CONFIRMED, "Two confirmed swing highs are within tolerance.", "A close above ${fmt(equalHighs)} consumes the pool.", note = SUBJECTIVE_NOTE,
            )
        }
        if (equalLows != null) {
            obsM(
                ObservationCategory.LIQUIDITY, "EQUAL_LOWS", "Equal lows within tolerance form a rest-liquidity pool.",
                ObservationPolarity.NEUTRAL, Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("level=${fmt(equalLows)}", "tolerance=${fmt(tolerance)}", "swingCount=${swingLows.size}"),
                0.62, ConfirmationState.CONFIRMED, "Two confirmed swing lows are within tolerance.", "A close below ${fmt(equalLows)} consumes the pool.", note = SUBJECTIVE_NOTE,
            )
        }
        val sweepHigh = findLiquiditySweep(candles, swingHighs, highSide = true, lookback = 8)
        if (sweepHigh != null) {
            obsM(
                ObservationCategory.LIQUIDITY, "LIQUIDITY_SWEEP_HIGHS", "Bar traded above a prior confirmed swing high and closed back below it.",
                ObservationPolarity.BEARISH, Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("sweepBar=${sweepHigh.index}", "high=${fmt(sweepHigh.extreme)}", "close=${fmt(sweepHigh.close)}", "poolLevel=${fmt(sweepHigh.level)}", "poolSwingBar=${sweepHigh.poolIndex}"),
                0.64, ConfirmationState.CONFIRMED, "Rejection close below the pool level occurred at bar ${sweepHigh.index}.",
                "A close above ${fmt(sweepHigh.extreme)} invalidates the rejection reading; this is an interpretation, not proof of stop hunting.", note = SUBJECTIVE_NOTE,
            )
        }
        val sweepLow = findLiquiditySweep(candles, swingLows, highSide = false, lookback = 8)
        if (sweepLow != null) {
            obsM(
                ObservationCategory.LIQUIDITY, "LIQUIDITY_SWEEP_LOWS", "Bar traded below a prior confirmed swing low and closed back above it.",
                ObservationPolarity.BULLISH, Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("sweepBar=${sweepLow.index}", "low=${fmt(sweepLow.extreme)}", "close=${fmt(sweepLow.close)}", "poolLevel=${fmt(sweepLow.level)}", "poolSwingBar=${sweepLow.poolIndex}"),
                0.64, ConfirmationState.CONFIRMED, "Reclaim close above the pool level occurred at bar ${sweepLow.index}.",
                "A close below ${fmt(sweepLow.extreme)} invalidates the reclaim reading; this is an interpretation, not proof of stop hunting.", note = SUBJECTIVE_NOTE,
            )
        }
        val inducementHigh = detectInducement(candles, swingHighs, equalHighs, highSide = true, lookback = 5)
        if (inducementHigh != null) {
            obsM(
                ObservationCategory.INDUCEMENT, "INDUCEMENT_HIGH", "Minor swing high swept and rejected while a higher equal-high pool remains above.",
                ObservationPolarity.BEARISH, Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("minorLevel=${fmt(inducementHigh.minorLevel)}", "sweptAtBar=${inducementHigh.barIndex}", "majorPool=${fmt(inducementHigh.majorLevel)}", "close=${fmt(inducementHigh.close)}"),
                0.55, ConfirmationState.CONFIRMED, "Rejection at bar ${inducementHigh.barIndex}.",
                "A close above the major pool ${fmt(inducementHigh.majorLevel)} invalidates this inducement interpretation.", note = SUBJECTIVE_NOTE,
            )
        }
        val inducementLow = detectInducement(candles, swingLows, equalLows, highSide = false, lookback = 5)
        if (inducementLow != null) {
            obsM(
                ObservationCategory.INDUCEMENT, "INDUCEMENT_LOW", "Minor swing low swept and reclaimed while a lower equal-low pool remains below.",
                ObservationPolarity.BULLISH, Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("minorLevel=${fmt(inducementLow.minorLevel)}", "sweptAtBar=${inducementLow.barIndex}", "majorPool=${fmt(inducementLow.majorLevel)}", "close=${fmt(inducementLow.close)}"),
                0.55, ConfirmationState.CONFIRMED, "Reclaim at bar ${inducementLow.barIndex}.",
                "A close below the major pool ${fmt(inducementLow.majorLevel)} invalidates this inducement interpretation.", note = SUBJECTIVE_NOTE,
            )
        }

        // 4. FVG / inverse FVG.
        val fvgResult = FvgAnalyzer.analyze(candles, lookback = 60)
        val recentFvg = fvgResult.zones.lastOrNull { it.index >= lastIndex - 40 }
        if (recentFvg != null) {
            val status = recentFvg.status
            val confState = when (status) {
                "CONFIRMED" -> ConfirmationState.CONFIRMED
                "MITIGATED" -> ConfirmationState.PENDING
                "INVALIDATED" -> ConfirmationState.INVALIDATED
                else -> ConfirmationState.UNCONFIRMED
            }
            obsM(
                ObservationCategory.FVG, if (recentFvg.bearish) "BEARISH_FVG" else "BULLISH_FVG",
                "Three-candle fair value gap (${if (recentFvg.bearish) "bearish" else "bullish"}) with mitigation tracking.",
                if (recentFvg.bearish) ObservationPolarity.BEARISH else ObservationPolarity.BULLISH,
                Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("createdAtBar=${recentFvg.index}", "zoneLow=${fmt(recentFvg.zoneLow)}", "zoneHigh=${fmt(recentFvg.zoneHigh)}", "gapSize=${fmt(recentFvg.zoneHigh - recentFvg.zoneLow)}", "status=$status"),
                if (status == "CONFIRMED") 0.7 else if (status == "INVALIDATED") 0.35 else 0.58, confState,
                "Status '$status' from bars after creation up to bar $lastIndex.",
                if (recentFvg.bearish) "A close above ${fmt(recentFvg.zoneHigh)} invalidates the bearish gap." else "A close below ${fmt(recentFvg.zoneLow)} invalidates the bullish gap.",
                note = SUBJECTIVE_NOTE,
            )
        } else {
            missingWarnings.add("No recent three-candle FVG inside the ${request.lookbackBars}-bar lookback.")
        }
        val inverse = fvgResult.inverseZones.lastOrNull { it.invalidatedAtIndex >= lastIndex - 20 }
        if (inverse != null) {
            val becameBullish = !inverse.originalBearish
            obsM(
                ObservationCategory.FVG, "INVERSE_FVG",
                "A fully traded-through FVG is reclassified as an inverse FVG (${if (becameBullish) "bullish support" else "bearish resistance"}).",
                if (becameBullish) ObservationPolarity.BULLISH else ObservationPolarity.BEARISH,
                Objectivity.SUBJECTIVE_INTERPRETATION,
                listOf("originalCreatedAtBar=${inverse.index}", "originalBearish=${inverse.originalBearish}", "zoneLow=${fmt(inverse.zoneLow)}", "zoneHigh=${fmt(inverse.zoneHigh)}", "tradedThroughAtBar=${inverse.invalidatedAtIndex}"),
                0.55, ConfirmationState.PENDING, "Fully traded through at bar ${inverse.invalidatedAtIndex}; retest not required by this rule.",
                if (becameBullish) "A close below ${fmt(inverse.zoneLow)} invalidates the inverse bullish gap." else "A close above ${fmt(inverse.zoneHigh)} invalidates the inverse bearish gap.",
                note = SUBJECTIVE_NOTE,
            )
        }

        // 5. Order blocks, mitigation blocks, breakers, displacement.
        val obCandidates = OrderBlockAnalyzer.analyze(candles, atrSeries, lookback = 60)
        for (candidate in obCandidates.takeLast(2)) {
            obsM(
                ObservationCategory.ORDER_BLOCK, candidate.ruleId, candidate.description,
                candidate.polarity, Objectivity.SUBJECTIVE_INTERPRETATION,
                candidate.evidence, candidate.confidence, candidate.confirmationState, candidate.confirmationDetail, candidate.invalidation, note = SUBJECTIVE_NOTE,
            )
        }
        if (obCandidates.isEmpty()) missingWarnings.add("No qualifying order block / breaker candidate inside the 60-bar lookback.")
        val lastBody = abs(last.close - last.open)
        if (atr != null && lastBody > 1.5 * atr && (last.high - last.low) > 1.2 * atr) {
            val bull = last.close > last.open
            obsM(
                ObservationCategory.DISPLACEMENT, if (bull) "BULLISH_DISPLACEMENT" else "BEARISH_DISPLACEMENT",
                "Expansion candle: body > 1.5 ATR(14) and range > 1.2 ATR(14).",
                if (bull) ObservationPolarity.BULLISH else ObservationPolarity.BEARISH,
                Objectivity.OBJECTIVE_CALCULATION,
                listOf("bar=$lastIndex", "body=${fmt(lastBody)}", "atr14=${fmt(atr)}", "bodyAtrRatio=${fmt(lastBody / atr)}", "range=${fmt(last.high - last.low)}"),
                0.8, ConfirmationState.CONFIRMED, "Measured on closed bar $lastIndex.",
                "Displacement is a single-bar measurement; it has no directional invalidation and does not predict continuation.",
            )
        }

        // 6. Premium / discount dealing range.
        if (lastSwingHigh != null && lastSwingLow != null) {
            val high = lastSwingHigh.price
            val low = lastSwingLow.price
            if (high > low) {
                val pos = ((last.close - low) / (high - low)).coerceIn(0.0, 1.0)
                val zone = if (pos > 0.5) "PREMIUM" else "DISCOUNT"
                obsM(
                    ObservationCategory.PREMIUM_DISCOUNT, "DEALING_RANGE_${zone}",
                    "Position of close within the confirmed swing range (${fmt(low)} – ${fmt(high)}).",
                    if (pos > 0.75) ObservationPolarity.WARNING else ObservationPolarity.NEUTRAL,
                    Objectivity.OBJECTIVE_CALCULATION,
                    listOf("rangeHigh=${fmt(high)}", "rangeLow=${fmt(low)}", "equilibrium=${fmt((high + low) / 2.0)}", "positionPct=${"%.1f".format(pos * 100)}", "zone=$zone"),
                    0.65, ConfirmationState.CONFIRMED, "Computed from the last two confirmed swing extremes.",
                    "A new confirmed swing outside the range invalidates this dealing range.",
                    note = "Position inside the range is arithmetic; naming it premium/discount is an ICT convention.",
                )
            }
        }

        // 7. Volatility expansion / contraction.
        if (atr != null) {
            val prior = (lastIndex - 20 downTo lastIndex - 1).mapNotNull { atrSeries.getOrNull(it) }.filter { it.isFinite() && it > 0.0 }
            if (prior.size >= 10) {
                val avg = prior.average()
                val ratio = atr / avg
                val state = when {
                    ratio > 1.25 -> "EXPANSION"
                    ratio < 0.8 -> "CONTRACTION"
                    else -> "NORMAL"
                }
                obsM(
                    ObservationCategory.VOLATILITY, "VOLATILITY_$state",
                    "ATR(14) compared with its average over the prior 20 bars.",
                    if (state == "EXPANSION") ObservationPolarity.WARNING else ObservationPolarity.NEUTRAL,
                    Objectivity.OBJECTIVE_CALCULATION,
                    listOf("atr14=${fmt(atr)}", "prior20AvgAtr=${fmt(avg)}", "ratio=${fmt(ratio)}", "state=$state"),
                    0.75, ConfirmationState.CONFIRMED, "Measured at bar $lastIndex close.",
                    "State changes when a later bar's ATR ratio crosses 1.25 or 0.8.",
                )
            } else {
                missingWarnings.add("Not enough ATR history for volatility-expansion comparison.")
            }
        }

        // 8. MTF alignment / divergence.
        if (request.higherTimeframes.isEmpty()) {
            obsM(
                ObservationCategory.MTF_ALIGNMENT, "MTF_NOT_CONFIGURED", "Higher-timeframe alignment check.",
                ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("No higher-timeframe series supplied to the observer."), 0.0, ConfirmationState.NOT_AVAILABLE,
                "NOT AVAILABLE", "N/A", listOf("Higher-timeframe series not supplied; MTF alignment NOT CONFIGURED for this observation run."),
            )
        } else {
            for (htf in request.higherTimeframes) {
                val htfMs = htf.timeframe.minutes * 60_000L
                val closed = htf.candles.filter { it.openTimeEpochMs + htfMs <= closeTimeMs }
                val htfLast = closed.lastOrNull()
                if (htfLast == null || closed.size < 55) {
                    val msg = "HTF ${htf.label} (${htf.timeframe.label}) has no closed candle at $closeTimeMs or fewer than 55 closed bars; alignment unavailable."
                    obsM(
                        ObservationCategory.MTF_ALIGNMENT, "MTF_NOT_AVAILABLE_${htf.label.uppercase()}", "Higher-timeframe alignment check for ${htf.timeframe.label}.",
                        ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                        listOf("clubClosedBars=${closed.size}", "asOfCloseTimeMs=$closeTimeMs"), 0.0, ConfirmationState.NOT_AVAILABLE,
                        "Alignment unknown.", "N/A", listOf(msg),
                    )
                    continue
                }
                val e20 = indicator(closed, "ema", mapOf("period" to 20.0), "ema").getOrNull(closed.lastIndex)
                val e50 = indicator(closed, "ema", mapOf("period" to 50.0), "ema").getOrNull(closed.lastIndex)
                val htfTrend = when {
                    e20 == null || e50 == null -> "UNKNOWN"
                    htfLast.close > e20 && e20 > e50 -> "BULLISH"
                    htfLast.close < e20 && e20 < e50 -> "BEARISH"
                    else -> "RANGE"
                }
                val currentTrend = when (regime) {
                    "TRENDING_UP" -> "BULLISH"
                    "TRENDING_DOWN" -> "BEARISH"
                    else -> "RANGE"
                }
                val aligned = (currentTrend == "BULLISH" && htfTrend == "BULLISH") || (currentTrend == "BEARISH" && htfTrend == "BEARISH")
                val divergent = (currentTrend == "BULLISH" && htfTrend == "BEARISH") || (currentTrend == "BEARISH" && htfTrend == "BULLISH")
                val ruleId = if (divergent) "MTF_DIVERGENCE_${htf.label.uppercase()}" else if (aligned) "MTF_ALIGNED_${htf.label.uppercase()}" else "MTF_MIXED_${htf.label.uppercase()}"
                obsM(
                    ObservationCategory.MTF_ALIGNMENT, ruleId,
                    "Compare current-timeframe regime with closed ${htf.timeframe.label} EMA trend.",
                    when {
                        aligned && currentTrend == "BULLISH" -> ObservationPolarity.BULLISH
                        aligned && currentTrend == "BEARISH" -> ObservationPolarity.BEARISH
                        divergent -> ObservationPolarity.WARNING
                        else -> ObservationPolarity.NEUTRAL
                    },
                    Objectivity.OBJECTIVE_CALCULATION,
                    listOf(
                        "currentRegime=$regime",
                        "htfCloseTime=${htfLast.openTimeEpochMs + htfMs}",
                        "htfTrend=$htfTrend",
                        "htfClose=${fmt(htfLast.close)}",
                        "htfEma20=${fmt(e20)}",
                        "htfEma50=${fmt(e50)}",
                        "relationship=${if (aligned) "ALIGNED" else if (divergent) "DIVERGENCE" else "MIXED"}",
                    ),
                    0.7, ConfirmationState.CONFIRMED,
                    "Only closed HTF candles with close time <= current close time are read.",
                    "Relationship changes when current or higher-timeframe closed-candle trend changes.",
                )
            }
        }

        // 9. Volume & order flow honesty.
        val volSma = indicator(candles, "sma", mapOf("period" to 20.0), "sma")
        if (request.feedCapabilities.genuineVolume && last.volume.isFinite() && last.volume > 0.0) {
            val avgVol = (lastIndex - 20 downTo lastIndex - 1).mapNotNull { candles.getOrNull(it)?.volume }.filter { it > 0.0 }
            if (avgVol.size >= 10) {
                val mean = avgVol.average()
                val ratio = last.volume / mean
                obsM(
                    ObservationCategory.VOLUME, if (ratio > 1.5) "VOLUME_SPIKE" else "VOLUME_NORMAL",
                    "Current volume compared with prior 20-bar average from a provider that supplies genuine volume.",
                    if (ratio > 1.5) ObservationPolarity.WARNING else ObservationPolarity.INFO,
                    Objectivity.OBJECTIVE_CALCULATION,
                    listOf("volume=${fmt(last.volume)}", "prior20AvgVolume=${fmt(mean)}", "ratio=${fmt(ratio)}"),
                    0.75, ConfirmationState.CONFIRMED, "Feed declares genuine volume.", "State changes on later bars.",
                )
            } else {
                obsM(
                    ObservationCategory.VOLUME, "VOLUME_INSUFFICIENT_HISTORY", "Volume comparison requires 10 prior bars.",
                    ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION, listOf("volume=${fmt(last.volume)}"), 0.2,
                    ConfirmationState.NOT_AVAILABLE, "Not enough volume history.", "N/A", listOf("Volume history insufficient; value ${fmt(volSma.getOrNull(lastIndex))} not used."),
                )
            }
        } else {
            obsM(
                ObservationCategory.VOLUME, "VOLUME_NOT_CONFIGURED", "Volume analysis capability check.",
                ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("genuineVolume=${request.feedCapabilities.genuineVolume}", "feed=${request.feedCapabilities.feedId}", "volumeSemantics=Synthetic fixture volume (not market volume)"),
                0.0, ConfirmationState.NOT_AVAILABLE, "Genuine volume NOT CONFIGURED for this feed.",
                "N/A", listOf("No genuine market volume provider is configured; synthetic candle volume is not interpreted as market volume."),
            )
        }
        val flow = request.orderFlowCapabilities
        if (flow.bidAskSupported || flow.orderBookSupported || flow.tickSupported) {
            // Capabilities declared but no actual tick/order-book dataset is supplied in this build.
            obsM(
                ObservationCategory.ORDER_FLOW, "ORDER_FLOW_DATA_REQUIRED", "Order-flow capability declared without synchronized tick/order-book input.",
                ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("provider=${flow.providerId}", "bidAsk=${flow.bidAskSupported}", "orderBook=${flow.orderBookSupported}", "tick=${flow.tickSupported}"),
                0.25, ConfirmationState.NOT_AVAILABLE, "No tick/order-book rows supplied to this observation run.",
                "N/A", listOf("Order-flow provider metadata exists but no genuine tick/order-book dataset was supplied; no order-flow inference is made."),
            )
        } else {
            obsM(
                ObservationCategory.ORDER_FLOW, "ORDER_FLOW_NOT_CONFIGURED", "Order-flow capability check.",
                ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("provider=${flow.providerId}", "bidAsk=${flow.bidAskSupported}", "orderBook=${flow.orderBookSupported}", "tick=${flow.tickSupported}"),
                0.0, ConfirmationState.NOT_AVAILABLE, "Order-flow analysis NOT CONFIGURED.", "N/A",
                listOf(flow.note),
            )
        }

        // 10. Spread & data quality.
        val dqMissing = ArrayList<String>()
        if (request.spreadTicks == null) {
            obsM(
                ObservationCategory.SPREAD_DATA_QUALITY, "SPREAD_NOT_AVAILABLE", "Spread analysis.",
                ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("spreadTicks not supplied by feed"), 0.0, ConfirmationState.NOT_AVAILABLE,
                "No genuine bid/ask quote supplied.", "N/A", listOf("Spread not available from this feed; assume broker spread only as an explicit Backtest/Paper cost input."),
            )
        } else {
            val spreadPrice = request.spreadTicks * request.tickSize
            val wide = request.spreadTicks > max(1.0, request.normalSpreadTicks) * 2.0
            obsM(
                ObservationCategory.SPREAD_DATA_QUALITY, if (wide) "SPREAD_WIDE" else "SPREAD_NORMAL",
                "Quoted spread vs configured normal spread.",
                if (wide) ObservationPolarity.WARNING else ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("spreadTicks=${fmt(request.spreadTicks)}", "tickSize=${request.tickSize}", "spreadPrice=${"%.6f".format(spreadPrice)}", "normalSpreadTicks=${fmt(request.normalSpreadTicks)}"),
                0.8, ConfirmationState.CONFIRMED, "Spread supplied by feed.", "Spread state changes with the next quote.",
            )
        }
        obsM(
            ObservationCategory.SPREAD_DATA_QUALITY, "DATA_QUALITY_${dataQuality.status}",
            "Data integrity scan: ordering, duplicates, gaps, price sanity, staleness and volume reliability.",
            if (dataQuality.status == "GOOD") ObservationPolarity.INFO else ObservationPolarity.WARNING,
            Objectivity.OBJECTIVE_CALCULATION,
            listOf(
                "candles=${dataQuality.candleCount}",
                "duplicates=${dataQuality.duplicateCount}",
                "nonMonotonic=${dataQuality.nonMonotonicCount}",
                "gaps=${dataQuality.gapCount}",
                "nonPositivePrices=${dataQuality.nonPositivePriceCount}",
                "zeroVolume=${dataQuality.zeroVolumeCount}",
                "stale=${dataQuality.staleAtObservedTime}",
                "feedStatus=${request.feedStatus.name}",
            ),
            if (dataQuality.status == "GOOD") 0.85 else 0.45,
            if (dataQuality.status == "GOOD") ConfirmationState.CONFIRMED else ConfirmationState.PENDING,
            "Data quality status ${dataQuality.status}.",
            "Status changes when later data quality checks change.", dataQuality.warnings,
        )
        dqMissing.addAll(dataQuality.warnings)

        // 11. Session.
        val hour = Instant.ofEpochMilli(closeTimeMs).atZone(ZoneOffset.UTC).hour
        val session = when (hour) {
            in 0..6 -> "ASIA"
            in 7..11 -> "LONDON"
            in 12..15 -> "LONDON_NEW_YORK_OVERLAP"
            in 16..20 -> "NEW_YORK"
            else -> "SYDNEY_CLOSE"
        }
        obsM(
            ObservationCategory.SESSION, "UTC_SESSION_$session", "Market session from UTC hour of current bar close.",
            ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
            listOf("utcHour=$hour", "session=$session", "barCloseTimeMs=$closeTimeMs", "feedStatus=${request.feedStatus.name}"),
            0.85, ConfirmationState.CONFIRMED, "Session window is a fixed UTC heuristic; daylight saving and broker sessions are not modelled.",
            "Session changes with the next bar close.",
            note = "Fixed UTC windows are an approximation of broker sessions; no exchange calendar provider is configured.",
        )

        // 12. Cross-asset correlation when valid data exists.
        if (request.crossAssets.isEmpty()) {
            obsM(
                ObservationCategory.CROSS_ASSET, "CROSS_ASSET_NOT_CONFIGURED", "Cross-asset correlation check.",
                ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                listOf("No cross-asset series supplied."), 0.0, ConfirmationState.NOT_AVAILABLE,
                "Cross-asset context NOT CONFIGURED.", "N/A", listOf("Cross-asset / macro data provider is NOT CONFIGURED; no correlation is invented."),
            )
        } else {
            for (asset in request.crossAssets) {
                val byTime = asset.candles.associateBy { it.openTimeEpochMs }
                val aligned = candles.takeLast(61).mapNotNull { c -> byTime[c.openTimeEpochMs]?.let { c.close to it.close } }
                if (aligned.size < 30) {
                    obsM(
                        ObservationCategory.CROSS_ASSET, "CROSS_ASSET_INSUFFICIENT_${asset.symbol.uppercase()}", "Cross-asset return correlation with ${asset.symbol}.",
                        ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                        listOf("alignedBars=${aligned.size}", "required=30", "crossAssetFeed=${asset.feedLabel}"), 0.0,
                        ConfirmationState.NOT_AVAILABLE, "Insufficient time-aligned bars.", "N/A",
                        listOf("Cross-asset ${asset.symbol}: only ${aligned.size} exact-timestamp aligned bars; correlation not computed."),
                    )
                    continue
                }
                val r1 = aligned.zipWithNext { a, b -> if (a.first > 0.0) (b.first - a.first) / a.first else 0.0 }
                val r2 = aligned.zipWithNext { a, b -> if (a.second > 0.0) (b.second - a.second) / a.second else 0.0 }
                val corr = pearson(r1, r2)
                val label = when {
                    corr == null -> "UNKNOWN"
                    corr >= 0.5 -> "STRONG_POSITIVE"
                    corr >= 0.2 -> "POSITIVE"
                    corr <= -0.5 -> "STRONG_NEGATIVE"
                    corr <= -0.2 -> "NEGATIVE"
                    else -> "WEAK"
                }
                obsM(
                    ObservationCategory.CROSS_ASSET, "CROSS_ASSET_CORRELATION_${asset.symbol.uppercase()}",
                    "Pearson correlation of aligned bar returns with ${asset.symbol} over the last ${aligned.size - 1} returns.",
                    ObservationPolarity.INFO, Objectivity.OBJECTIVE_CALCULATION,
                    listOf("crossAsset=${asset.symbol}", "correlation=${corr?.let { fmt(it) } ?: "n/a"}", "label=$label", "alignedBars=${aligned.size}", "crossAssetFeed=${asset.feedLabel}"),
                    if (asset.feedLabel.contains("synthetic", true)) 0.5 else 0.72, ConfirmationState.CONFIRMED,
                    "Exact-timestamp alignment; no interpolation.",
                    "Correlation is unstable and non-causal as a predictive claim; recalculated on each observation.",
                    missing = if (asset.feedLabel.contains("synthetic", true)) listOf("Cross-asset series ${asset.symbol} is synthetic fixture data, not a live macro feed.") else emptyList(),
                )
            }
        }

        val missing = (missingWarnings + dqMissing).distinct()
        return finish(request, observations, dataQuality, missing, closeTimeMs, lastIndex)
    }

    /** Synthetic/unconfigured feed identities can never be reported as LIVE. */
    private fun sanitizeFeedStatus(request: ObserverRequest): ObserverRequest {
        if (request.feedStatus != FeedStatus.LIVE) return request
        val cap = request.feedCapabilities
        val syntheticIdentity = cap.feedId.contains("synthetic", ignoreCase = true) ||
            cap.feedLabel.contains("synthetic", ignoreCase = true) ||
            cap.providerNote.contains("synthetic", ignoreCase = true)
        return if (syntheticIdentity) request.copy(feedStatus = FeedStatus.SYNTHETIC) else request
    }

    private fun finish(
        request: ObserverRequest,
        observations: List<MarketObservation>,
        dataQuality: DataQualityReport,
        missing: List<String>,
        observedAtMs: Long,
        barIndex: Int,
    ): MarketObserverReport {
        val cap = request.feedCapabilities
        val report = MarketObserverReport(
            symbol = request.symbol,
            timeframeLabel = request.timeframe.label,
            observedAtMs = observedAtMs,
            barIndex = barIndex,
            feedId = cap.feedId,
            feedLabel = cap.feedLabel,
            feedStatus = request.feedStatus,
            dataIsSynthetic = request.feedStatus == FeedStatus.SYNTHETIC,
            observations = observations,
            dataQuality = dataQuality,
            missingDataWarnings = missing,
            capabilityNotes = listOf(
                "Feed: ${cap.feedLabel} [${request.feedStatus.name}] — ${cap.providerNote}",
                "Genuine volume: ${cap.genuineVolume}; bid/ask: ${cap.bidAsk}; tick: ${cap.tickData}; order book: ${cap.orderBook}",
                "External AI provider: NOT CONFIGURED. This observer is deterministic rule code, not an external AI model.",
            ),
            subjectiveCount = observations.count { it.objectivity == Objectivity.SUBJECTIVE_INTERPRETATION },
            objectiveCount = observations.count { it.objectivity == Objectivity.OBJECTIVE_CALCULATION },
        )
        history.addLast(report)
        while (history.size > historyLimit) history.removeFirst()
        return report
    }

    private fun observation(
        request: ObserverRequest,
        barIndex: Int,
        timestampMs: Long,
        barIndexParam: Int,
        category: ObservationCategory,
        ruleId: String,
        description: String,
        polarity: ObservationPolarity,
        objectivity: Objectivity,
        evidence: List<String>,
        confidence: Double,
        confirmationState: String,
        confirmationDetail: String,
        invalidationCondition: String,
        missingDataWarnings: List<String>,
        interpretiveNote: String,
    ): MarketObservation = MarketObservation(
        id = "obs_${request.symbol}_${request.timeframe.label}_${category.name}_${ruleId}_$barIndexParam",
        symbol = request.symbol,
        timeframeLabel = request.timeframe.label,
        timestampMs = timestampMs,
        barIndex = barIndexParam,
        dataSource = request.feedCapabilities.feedId,
        feedStatus = request.feedStatus,
        category = category,
        ruleId = ruleId,
        ruleDescription = description,
        polarity = polarity,
        objectivity = objectivity,
        evidence = evidence,
        confidence = confidence.coerceIn(0.0, 1.0),
        confirmationState = confirmationState,
        confirmationDetail = confirmationDetail,
        invalidationCondition = invalidationCondition,
        missingDataWarnings = missingDataWarnings,
        interpretiveNote = interpretiveNote,
    )

    companion object {
        const val SUBJECTIVE_NOTE = "Rule-based ICT/SMC interpretation. It is not an indisputable market fact and should be treated as a hypothesis input."
        private fun fmt(v: Double?): String = v?.let { "%.5f".format(it) } ?: "n/a"
        private fun indicator(candles: List<Candle>, id: String, params: Map<String, Double>, key: String): List<Double?> =
            IndicatorRegistry.compute(id, IndicatorInput(candles = candles, params = params))?.output(key) ?: List(candles.size) { null }

        private fun pearson(a: List<Double>, b: List<Double>): Double? {
            if (a.size != b.size || a.size < 2) return null
            val ma = a.average()
            val mb = b.average()
            var num = 0.0
            var da = 0.0
            var db = 0.0
            for (i in a.indices) {
                val xa = a[i] - ma
                val xb = b[i] - mb
                num += xa * xb
                da += xa * xa
                db += xb * xb
            }
            if (da <= 1e-18 || db <= 1e-18) return null
            return (num / sqrt(da * db)).coerceIn(-1.0, 1.0)
        }

        private fun findEqualPool(swings: List<SwingPoint>, tolerance: Double): Double? {
            if (swings.size < 2) return null
            val last = swings.last()
            val partner = swings.dropLast(1).lastOrNull { abs(it.price - last.price) <= tolerance } ?: return null
            return (last.price + partner.price) / 2.0
        }

        private data class Sweep(val index: Int, val extreme: Double, val close: Double, val level: Double, val poolIndex: Int)

        private fun findLiquiditySweep(candles: List<Candle>, swings: List<SwingPoint>, highSide: Boolean, lookback: Int): Sweep? {
            if (candles.isEmpty() || swings.isEmpty()) return null
            val lastIndex = candles.lastIndex
            var best: Sweep? = null
            for (j in max(0, lastIndex - lookback)..lastIndex) {
                val bar = candles[j]
                val pool = swings.filter { it.confirmedAtIndex <= j - 1 && it.index < j }.lastOrNull() ?: continue
                if (highSide && bar.high > pool.price && bar.close < pool.price) {
                    best = Sweep(j, bar.high, bar.close, pool.price, pool.index)
                } else if (!highSide && bar.low < pool.price && bar.close > pool.price) {
                    best = Sweep(j, bar.low, bar.close, pool.price, pool.index)
                }
            }
            return best
        }

        private data class Inducement(val barIndex: Int, val minorLevel: Double, val majorLevel: Double, val close: Double)

        private fun detectInducement(candles: List<Candle>, swings: List<SwingPoint>, majorPool: Double?, highSide: Boolean, lookback: Int): Inducement? {
            if (candles.isEmpty() || majorPool == null || swings.isEmpty()) return null
            val lastIndex = candles.lastIndex
            val minor = swings.filter { it.confirmedAtIndex <= lastIndex }.lastOrNull() ?: return null
            val higherPool = if (highSide) majorPool > minor.price else majorPool < minor.price
            if (!higherPool) return null
            for (j in max(0, lastIndex - lookback)..lastIndex) {
                val bar = candles[j]
                if (minor.confirmedAtIndex <= j - 1) {
                    if (highSide && bar.high > minor.price && bar.close < minor.price) {
                        return Inducement(j, minor.price, majorPool, bar.close)
                    }
                    if (!highSide && bar.low < minor.price && bar.close > minor.price) {
                        return Inducement(j, minor.price, majorPool, bar.close)
                    }
                }
            }
            return null
        }
    }
}

// ---------------------------------------------------------------------------
// Causal analysis helpers
// ---------------------------------------------------------------------------

data class SwingPoint(val index: Int, val price: Double, val isHigh: Boolean, val confirmedAtIndex: Int)

data class StructureEvent(
    val index: Int,
    val type: String,
    val direction: Direction,
    val level: Double,
    val close: Double,
    val detail: String,
)

data class StructureAnalysis(
    val swings: List<SwingPoint>,
    val events: List<StructureEvent>,
    val bias: String,
)

object StructureAnalyzer {
    fun detectSwings(candles: List<Candle>, left: Int = 2, right: Int = 2): List<SwingPoint> {
        val n = candles.size
        if (n < left + right + 1) return emptyList()
        val result = ArrayList<SwingPoint>()
        for (i in left until n - right) {
            val h = candles[i].high
            val l = candles[i].low
            var isHigh = true
            var isLow = true
            for (j in i - left..i - 1) {
                if (candles[j].high >= h) isHigh = false
                if (candles[j].low <= l) isLow = false
            }
            for (j in i + 1..i + right) {
                if (candles[j].high > h) isHigh = false
                if (candles[j].low < l) isLow = false
            }
            if (isHigh) result.add(SwingPoint(i, h, true, i + right))
            if (isLow) result.add(SwingPoint(i, l, false, i + right))
        }
        return result
    }

    fun analyze(candles: List<Candle>, lookback: Int = 120): StructureAnalysis {
        val n = candles.size
        if (n < 6) return StructureAnalysis(emptyList(), emptyList(), "UNCERTAIN")
        val startIndex = max(0, n - 1 - lookback)
        val swings = detectSwings(candles).filter { it.index >= startIndex || it.confirmedAtIndex > startIndex }
        val atr = IndicatorRegistry.compute("atr", IndicatorInput(candles = candles, params = mapOf("period" to 14.0)))?.output("atr")
            ?: List(n) { null }
        val confirmedHighs = ArrayList<SwingPoint>()
        val confirmedLows = ArrayList<SwingPoint>()
        val brokenHighs = HashSet<Int>()
        val brokenLows = HashSet<Int>()
        val events = ArrayList<StructureEvent>()
        var trend = "UNCERTAIN"
        for (i in 0 until n) {
            val newlyConfirmed = swings.filter { it.confirmedAtIndex == i }
            for (s in newlyConfirmed) {
                if (s.isHigh) confirmedHighs.add(s) else confirmedLows.add(s)
            }
            // Recompute structural bias from the last three swings of each type (known at bar i).
            if (confirmedHighs.size >= 2 && confirmedLows.size >= 2) {
                val h1 = confirmedHighs[confirmedHighs.size - 2].price
                val h2 = confirmedHighs.last().price
                val l1 = confirmedLows[confirmedLows.size - 2].price
                val l2 = confirmedLows.last().price
                trend = when {
                    h2 > h1 && l2 > l1 -> "BULLISH"
                    h2 < h1 && l2 < l1 -> "BEARISH"
                    else -> "MIXED"
                }
            }
            // Confirm swings known before this close, then test close breaks.
            val priorTrend = trend
            val close = candles[i].close
            val a = atr.getOrNull(i)
            val body = abs(candles[i].close - candles[i].open)
            val range = candles[i].high - candles[i].low
            val displacement = a != null && a > 0.0 && body > 1.25 * a && range > 1.2 * a
            val sh = confirmedHighs.lastOrNull { it.index < i && it.confirmedAtIndex <= i }
            if (sh != null && sh.index !in brokenHighs && close > sh.price) {
                brokenHighs.add(sh.index)
                val type = when {
                    priorTrend == "BEARISH" && displacement -> "MSS"
                    priorTrend == "BEARISH" -> "CHOCH"
                    else -> "BOS"
                }
                events.add(
                    StructureEvent(
                        index = i, type = type, direction = Direction.LONG, level = sh.price, close = close,
                        detail = "Close ${"%.5f".format(close)} broke confirmed swing high ${"%.5f".format(sh.price)} (swing bar ${sh.index}); prior trend $priorTrend; displacement=$displacement.",
                    ),
                )
                trend = "BULLISH"
            }
            val sl = confirmedLows.lastOrNull { it.index < i && it.confirmedAtIndex <= i }
            if (sl != null && sl.index !in brokenLows && close < sl.price) {
                brokenLows.add(sl.index)
                val type = when {
                    priorTrend == "BULLISH" && displacement -> "MSS"
                    priorTrend == "BULLISH" -> "CHOCH"
                    else -> "BOS"
                }
                events.add(
                    StructureEvent(
                        index = i, type = type, direction = Direction.SHORT, level = sl.price, close = close,
                        detail = "Close ${"%.5f".format(close)} broke confirmed swing low ${"%.5f".format(sl.price)} (swing bar ${sl.index}); prior trend $priorTrend; displacement=$displacement.",
                    ),
                )
                trend = "BEARISH"
            }
        }
        return StructureAnalysis(swings, events, trend)
    }
}

data class FvgZone(
    val index: Int,
    val bearish: Boolean,
    val zoneLow: Double,
    val zoneHigh: Double,
    val status: String,
    val touchedAtIndex: Int? = null,
    val invalidatedAtIndex: Int? = null,
)

data class InverseFvgZone(
    val index: Int,
    val originalBearish: Boolean,
    val zoneLow: Double,
    val zoneHigh: Double,
    val invalidatedAtIndex: Int,
)

data class FvgAnalysis(val zones: List<FvgZone>, val inverseZones: List<InverseFvgZone>)

object FvgAnalyzer {
    fun analyze(candles: List<Candle>, lookback: Int = 60): FvgAnalysis {
        val n = candles.size
        if (n < 3) return FvgAnalysis(emptyList(), emptyList())
        val zones = ArrayList<FvgZone>()
        val inverse = ArrayList<InverseFvgZone>()
        val start = max(2, n - lookback)
        for (i in start until n) {
            val a = candles[i - 2]
            val c = candles[i]
            if (c.low > a.high) {
                val low = a.high
                val high = c.low
                var status = "ACTIVE"
                var touchedAt: Int? = null
                var invalidAt: Int? = null
                for (j in i + 1..n - 1) {
                    val b = candles[j]
                    if (touchedAt == null && b.low <= high && b.low >= low) {
                        touchedAt = j
                        status = "MITIGATED"
                    }
                    if (b.close < low) {
                        status = "INVALIDATED"
                        invalidAt = j
                        break
                    }
                    if (touchedAt != null && b.close > high) {
                        status = "CONFIRMED"
                    }
                }
                zones.add(FvgZone(i, false, low, high, status, touchedAt, invalidAt))
                if (invalidAt != null) inverse.add(InverseFvgZone(i, originalBearish = false, zoneLow = low, zoneHigh = high, invalidatedAtIndex = invalidAt))
            } else if (c.high < a.low) {
                val low = c.high
                val high = a.low
                var status = "ACTIVE"
                var touchedAt: Int? = null
                var invalidAt: Int? = null
                for (j in i + 1..n - 1) {
                    val b = candles[j]
                    if (touchedAt == null && b.high >= low && b.high <= high) {
                        touchedAt = j
                        status = "MITIGATED"
                    }
                    if (b.close > high) {
                        status = "INVALIDATED"
                        invalidAt = j
                        break
                    }
                    if (touchedAt != null && b.close < low) {
                        status = "CONFIRMED"
                    }
                }
                zones.add(FvgZone(i, true, low, high, status, touchedAt, invalidAt))
                if (invalidAt != null) inverse.add(InverseFvgZone(i, originalBearish = true, zoneLow = low, zoneHigh = high, invalidatedAtIndex = invalidAt))
            }
        }
        return FvgAnalysis(zones, inverse)
    }
}

data class OrderBlockCandidate(
    val ruleId: String,
    val description: String,
    val polarity: ObservationPolarity,
    val evidence: List<String>,
    val confidence: Double,
    val confirmationState: String,
    val confirmationDetail: String,
    val invalidation: String,
    val impulseIndex: Int,
)

object OrderBlockAnalyzer {
    fun analyze(candles: List<Candle>, atrSeries: List<Double?>, lookback: Int = 60): List<OrderBlockCandidate> {
        val n = candles.size
        if (n < 10) return emptyList()
        val candidates = ArrayList<OrderBlockCandidate>()
        val start = max(3, n - lookback)
        for (i in start until n) {
            val atr = atrSeries.getOrNull(i) ?: continue
            if (atr <= 0.0) continue
            val bar = candles[i]
            val body = abs(bar.close - bar.open)
            val range = bar.high - bar.low
            if (body <= 0.9 * atr || range <= 1.1 * atr) continue
            val bullishImpulse = bar.close > bar.open
            val originIndex = (i - 1 downTo max(0, i - 5)).firstOrNull { k ->
                val o = candles[k]
                if (bullishImpulse) o.close < o.open else o.close > o.open
            } ?: continue
            val origin = candles[originIndex]
            val zLow = origin.low
            val zHigh = origin.high
            var mitigatedAt: Int? = null
            var invalidatedAt: Int? = null
            var confirmedAt: Int? = null
            for (j in i + 1 until n) {
                val b = candles[j]
                if (bullishImpulse) {
                    if (b.low <= zHigh && b.low >= zLow && mitigatedAt == null) mitigatedAt = j
                    if (b.close < zLow) {
                        invalidatedAt = j
                        break
                    }
                    if (mitigatedAt != null && b.close > zHigh) confirmedAt = j
                } else {
                    if (b.high >= zLow && b.high <= zHigh && mitigatedAt == null) mitigatedAt = j
                    if (b.close > zHigh) {
                        invalidatedAt = j
                        break
                    }
                    if (mitigatedAt != null && b.close < zLow) confirmedAt = j
                }
            }
            val age = n - 1 - i
            if (age > 50) continue
            val zoneText = "zoneLow=${"%.5f".format(zLow)} zoneHigh=${"%.5f".format(zHigh)} originBar=$originIndex impulseBar=$i impulseBodyAtr=${"%.2f".format(body / atr)}"
            if (bullishImpulse) {
                when {
                    invalidatedAt != null -> candidates.add(
                        OrderBlockCandidate(
                            "BEARISH_BREAKER_BLOCK", "Failed bullish order block traded through by a close below the zone (bearish breaker candidate).",
                            ObservationPolarity.BEARISH,
                            listOf(zoneText, "tradedThroughAtBar=$invalidatedAt", "closeBelowZone=${"%.5f".format(candles[invalidatedAt].close)}"),
                            0.58, ConfirmationState.CONFIRMED, "Close below zone at bar $invalidatedAt.", "A close above ${"%.5f".format(zHigh)} invalidates the bearish breaker reading.", i,
                        ),
                    )
                    mitigatedAt != null -> candidates.add(
                        OrderBlockCandidate(
                            "BULLISH_MITIGATION_BLOCK", "Bullish order block mitigated by a return into the zone and holding.",
                            ObservationPolarity.BULLISH,
                            listOf(zoneText, "firstMitigationBar=$mitigatedAt", "confirmationBar=${confirmedAt ?: "pending"}"),
                            if (confirmedAt != null) 0.7 else 0.5,
                            if (confirmedAt != null) ConfirmationState.CONFIRMED else ConfirmationState.PENDING,
                            if (confirmedAt != null) "Close back above zone high at bar $confirmedAt." else "Mitigation began at bar $mitigatedAt; confirmation close above $zHigh still needed.",
                            "A close below ${"%.5f".format(zLow)} invalidates the bullish zone.", i,
                        ),
                    )
                    else -> candidates.add(
                        OrderBlockCandidate(
                            "BULLISH_ORDER_BLOCK", "Last bearish candle before a bullish displacement impulse (bullish order block candidate).",
                            ObservationPolarity.BULLISH,
                            listOf(zoneText, "mitigation=not yet tested"),
                            0.5, ConfirmationState.UNCONFIRMED, "Zone not yet mitigated by a later bar.",
                            "A close below ${"%.5f".format(zLow)} invalidates the bullish zone.", i,
                        ),
                    )
                }
            } else {
                when {
                    invalidatedAt != null -> candidates.add(
                        OrderBlockCandidate(
                            "BULLISH_BREAKER_BLOCK", "Failed bearish order block traded through by a close above the zone (bullish breaker candidate).",
                            ObservationPolarity.BULLISH,
                            listOf(zoneText, "tradedThroughAtBar=$invalidatedAt", "closeAboveZone=${"%.5f".format(candles[invalidatedAt].close)}"),
                            0.58, ConfirmationState.CONFIRMED, "Close above zone at bar $invalidatedAt.", "A close below ${"%.5f".format(zLow)} invalidates the bullish breaker reading.", i,
                        ),
                    )
                    mitigatedAt != null -> candidates.add(
                        OrderBlockCandidate(
                            "BEARISH_MITIGATION_BLOCK", "Bearish order block mitigated by a return into the zone and holding.",
                            ObservationPolarity.BEARISH,
                            listOf(zoneText, "firstMitigationBar=$mitigatedAt", "confirmationBar=${confirmedAt ?: "pending"}"),
                            if (confirmedAt != null) 0.7 else 0.5,
                            if (confirmedAt != null) ConfirmationState.CONFIRMED else ConfirmationState.PENDING,
                            if (confirmedAt != null) "Close back below zone low at bar $confirmedAt." else "Mitigation began at bar $mitigatedAt; confirmation close below $zLow still needed.",
                            "A close above ${"%.5f".format(zHigh)} invalidates the bearish zone.", i,
                        ),
                    )
                    else -> candidates.add(
                        OrderBlockCandidate(
                            "BEARISH_ORDER_BLOCK", "Last bullish candle before a bearish displacement impulse (bearish order block candidate).",
                            ObservationPolarity.BEARISH,
                            listOf(zoneText, "mitigation=not yet tested"),
                            0.5, ConfirmationState.UNCONFIRMED, "Zone not yet mitigated by a later bar.",
                            "A close above ${"%.5f".format(zHigh)} invalidates the bearish zone.", i,
                        ),
                    )
                }
            }
        }
        return candidates.distinctBy { it.ruleId }.sortedBy { it.impulseIndex }
    }
}

object DataQualityAnalyzer {
    fun analyze(
        candles: List<Candle>,
        timeframe: Timeframe,
        nowEpochMs: Long?,
        capabilities: FeedCapabilities,
        feedStatus: FeedStatus,
    ): DataQualityReport {
        if (candles.isEmpty()) {
            return DataQualityReport(
                status = "POOR", candleCount = 0, firstTimeMs = null, lastTimeMs = null, duplicateCount = 0,
                nonMonotonicCount = 0, gapCount = 0, gaps = emptyList(), nonPositivePriceCount = 0, zeroVolumeCount = 0,
                staleAtObservedTime = false, volumeReliability = if (capabilities.genuineVolume) "PROVIDER_VOLUME" else "NOT_CONFIGURED",
                warnings = listOf("No candles supplied."),
            )
        }
        val expected = timeframe.minutes * 60_000L
        var duplicates = 0
        var nonMono = 0
        var gaps = 0
        val gapList = ArrayList<GapInfo>()
        var badPrices = 0
        var zeroVol = 0
        for (i in candles.indices) {
            val c = candles[i]
            if (!c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite() || c.open <= 0.0 || c.high <= 0.0 || c.low <= 0.0 || c.close <= 0.0 || c.high < c.low) badPrices++
            if (!c.volume.isFinite() || c.volume <= 0.0) zeroVol++
            if (i > 0) {
                val prev = candles[i - 1]
                val diff = c.openTimeEpochMs - prev.openTimeEpochMs
                when {
                    diff == 0L -> duplicates++
                    diff < 0L -> nonMono++
                    diff > expected * 1.5 -> {
                        gaps++
                        gapList.add(GapInfo(prev.openTimeEpochMs + expected, c.openTimeEpochMs, ((diff / expected) - 1).toInt().coerceAtLeast(1)))
                    }
                }
            }
        }
        val lastCloseTime = candles.last().openTimeEpochMs + expected
        val stale = nowEpochMs != null && nowEpochMs - lastCloseTime > expected * 5
        val warnings = ArrayList<String>()
        if (duplicates > 0) warnings.add("$duplicates duplicate candle timestamp(s) detected.")
        if (nonMono > 0) warnings.add("$nonMono non-monotonic candle timestamp step(s) detected.")
        if (gaps > 0) warnings.add("$gaps gap(s) larger than 1.5x the ${timeframe.label} interval detected.")
        if (badPrices > 0) warnings.add("$badPrices candle(s) contain non-positive or inconsistent OHLC values.")
        if (zeroVol > 0) warnings.add("$zeroVol candle(s) have zero/non-finite volume; volume analysis unavailable or unreliable.")
        if (stale) warnings.add("Last candle is older than 5x the timeframe at observation time; feed may be stale/disconnected.")
        if (feedStatus != FeedStatus.LIVE) warnings.add("Feed status is ${feedStatus.name}; values are not live market data.")
        if (!capabilities.genuineVolume) warnings.add("Volume source is not genuine market volume (${capabilities.feedId}).")
        val status = when {
            badPrices > 0 || nonMono > 0 || duplicates > 0 -> "POOR"
            gaps > 0 || stale || feedStatus == FeedStatus.DISCONNECTED || feedStatus == FeedStatus.UNKNOWN -> "WARNING"
            else -> "GOOD"
        }
        return DataQualityReport(
            status = status,
            candleCount = candles.size,
            firstTimeMs = candles.first().openTimeEpochMs,
            lastTimeMs = candles.last().openTimeEpochMs,
            duplicateCount = duplicates,
            nonMonotonicCount = nonMono,
            gapCount = gaps,
            gaps = gapList.take(20),
            nonPositivePriceCount = badPrices,
            zeroVolumeCount = zeroVol,
            staleAtObservedTime = stale,
            volumeReliability = if (capabilities.genuineVolume) "PROVIDER_VOLUME" else "NOT_CONFIGURED",
            warnings = warnings,
        )
    }
}

/** Aggregates lower-timeframe synthetic candles into completed higher-timeframe buckets only. */
object TimeframeAggregator {
    fun aggregate(source: List<Candle>, sourceTimeframe: Timeframe, targetTimeframe: Timeframe): List<Candle> {
        if (targetTimeframe.minutes <= sourceTimeframe.minutes || source.isEmpty()) return emptyList()
        val srcMs = sourceTimeframe.minutes * 60_000L
        val tgtMs = targetTimeframe.minutes * 60_000L
        val lastCompleteClose = source.last().openTimeEpochMs + srcMs
        val buckets = LinkedHashMap<Long, MutableList<Candle>>()
        for (c in source) {
            val bucket = Math.floorDiv(c.openTimeEpochMs, tgtMs) * tgtMs
            buckets.getOrPut(bucket) { ArrayList() }.add(c)
        }
        val out = ArrayList<Candle>()
        for ((bucket, list) in buckets) {
            if (bucket + tgtMs > lastCompleteClose) continue // drop incomplete bucket
            val first = list.first()
            val last = list.last()
            out.add(
                Candle(
                    openTimeEpochMs = bucket,
                    open = first.open,
                    high = list.maxOf { it.high },
                    low = list.minOf { it.low },
                    close = last.close,
                    volume = list.sumOf { it.volume },
                ),
            )
        }
        return out
    }
}
