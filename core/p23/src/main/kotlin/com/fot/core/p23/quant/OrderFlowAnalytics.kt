package com.fot.core.p23.quant

import java.math.BigDecimal
import java.util.Locale

enum class CvdResetMode { NONE, SESSION_UTC, ROLLING }

data class CvdConfig(
    val resetMode: CvdResetMode = CvdResetMode.SESSION_UTC,
    val rollingWindowBars: Int = 20,
    val slopeWindowBars: Int = 8,
    val swingLookback: Int = 3,
) {
    init {
        require(rollingWindowBars >= 2)
        require(slopeWindowBars >= 2)
        require(swingLookback >= 1)
    }
}

enum class SideClassificationLabel { PROVIDER_VERIFIED, ESTIMATED, UNAVAILABLE }

data class CvdPoint(
    val barStartMs: Long,
    val barEndMs: Long,
    val price: BigDecimal?,
    val delta: BigDecimal,
    val cumulativeDelta: BigDecimal,
    val rollingDelta: BigDecimal,
    val volume: BigDecimal,
    val unknownVolume: BigDecimal,
    val resetOccurred: Boolean,
)

enum class DivergenceKind(val label: String) {
    NONE("None"),
    BULLISH_CVD_DIVERGENCE("Bullish CVD divergence: price lower low, CVD higher low (hypothesis)"),
    BEARISH_CVD_DIVERGENCE("Bearish CVD divergence: price higher high, CVD lower high (hypothesis)"),
}

data class CvdAnalysis(
    val config: CvdConfig,
    val classification: SideClassificationLabel,
    val classificationNote: String,
    val points: List<CvdPoint>,
    val cumulativeDelta: BigDecimal,
    val rollingDelta: BigDecimal,
    val sessionDelta: BigDecimal,
    val slope: Double,
    val slopeNote: String,
    val divergence: DivergenceKind,
    val divergenceBarStartMs: Long?,
    val priceCvdDisagreement: Boolean,
    val warnings: List<String>,
)

data class AggressionSummary(
    val buyVolume: BigDecimal,
    val sellVolume: BigDecimal,
    val unknownVolume: BigDecimal,
    val buyShare: Double?,
    val sellShare: Double?,
    val netDelta: BigDecimal,
    val dominantSide: AggressorSide,
    val classification: SideClassificationLabel,
    val note: String,
)

/**
 * State of an order-flow pattern hypothesis (sweep, wall, exhaustion). Not the research
 * hypothesis lifecycle: that is core:autonomous `HypothesisStatus` (renamed in V5 R01 to remove the name collision).
 */
enum class FlowHypothesisStatus(val label: String) {
    HYPOTHESIS("Hypothesis - unconfirmed"),
    CONFIRMED("Confirmed by independent evidence"),
    UNKNOWN("Unknown / insufficient data"),
}

data class AbsorptionIndependentEvidence(
    val independentBookEvidence: Boolean = false,
    val reference: String = "",
    val description: String = "",
)

data class AbsorptionEvent(
    val barStartMs: Long,
    val barEndMs: Long,
    val kind: AggressorSide,
    val status: FlowHypothesisStatus,
    val activityVolume: BigDecimal,
    val activityPercentile: Double,
    val priceProgressBps: Double,
    val progressThresholdBps: Double,
    val observationCount: Int,
    val confidence: Double,
    val evidence: List<String>,
    val counterEvidence: List<String>,
    val independentEvidenceRef: String?,
    val note: String,
)

data class OrderFlowConfig(
    val cvd: CvdConfig = CvdConfig(),
    val minObservations: Int = 10,
    val activityPercentile: Double = 90.0,
    val activityZThreshold: Double = 1.5,
    val absorptionProgressBps: Double = 1.0,
    val displacementAtrMultiple: Double = 1.5,
    val sweepLookback: Int = 5,
    val volumeAccelerationRatio: Double = 2.0,
    val clusterWindowBars: Int = 3,
)

data class FlowHypothesis(
    val barStartMs: Long,
    val barEndMs: Long,
    val kind: String,
    val status: FlowHypothesisStatus,
    val confidence: Double,
    val evidence: List<String>,
    val counterEvidence: List<String>,
    val note: String,
)

data class OrderFlowReport(
    val classification: SideClassificationLabel,
    val classificationNote: String,
    val cvd: CvdAnalysis,
    val aggression: AggressionSummary,
    val absorptionEvents: List<AbsorptionEvent>,
    val exhaustionEvents: List<FlowHypothesis>,
    val failedAuctions: List<FlowHypothesis>,
    val liquiditySweeps: List<FlowHypothesis>,
    val displacementEvents: List<FlowHypothesis>,
    val tradeClusteringEvents: List<FlowHypothesis>,
    val volumeAccelerationEvents: List<FlowHypothesis>,
    val priceImpact: List<PriceImpactPoint>,
    val warnings: List<String>,
    val isProxy: Boolean,
)

data class PriceImpactPoint(
    val barStartMs: Long,
    val returnBps: Double,
    val volume: BigDecimal,
    val impactBpsPerUnitVolume: Double,
    val relativeToBaseline: Double?,
)

object OrderFlowAnalytics {
    fun analyze(
        footprint: FootprintResult,
        config: OrderFlowConfig = OrderFlowConfig(),
        independentAbsorptionEvidence: Map<Long, AbsorptionIndependentEvidence> = emptyMap(),
        trades: List<TradeEvent> = emptyList(),
    ): OrderFlowReport {
        val warnings = LinkedHashSet<String>()
        val bars = footprint.bars
        val classification: SideClassificationLabel
        val classificationNote: String
        if (bars.isEmpty()) {
            classification = SideClassificationLabel.UNAVAILABLE
            classificationNote = "No footprint bars supplied; delta/CVD are unavailable."
        } else if (footprint.barSidesStated) {
            classification = SideClassificationLabel.PROVIDER_VERIFIED
            classificationNote = "The exchange states how much of each bar's volume buyers took from the order book. The split over prices inside a bar is not known."
        } else if (footprint.approximationUsed) {
            classification = SideClassificationLabel.UNAVAILABLE
            classificationNote = "OHLCV approximation has no aggressor-side data; buy/sell delta, CVD and aggression are UNAVAILABLE."
        } else if (footprint.unknownSideCount == 0) {
            classification = SideClassificationLabel.PROVIDER_VERIFIED
            classificationNote = "All accepted trade events carried a side (provider flag or explicitly tagged method). Estimated-side events are labelled ESTIMATED by the provider field."
        } else {
            classification = SideClassificationLabel.ESTIMATED
            classificationNote = "${footprint.unknownSideCount} trade(s) have UNKNOWN aggressor side; unknown volume is kept separate, delta confidence is reduced, and side classification is not fully verified."
        }
        val sidesUnknown = footprint.approximationUsed && !footprint.barSidesStated
        if (sidesUnknown) {
            warnings.add("Footprint is an OHLCV approximation; order-flow delta/CVD are not computed and not shown as real.")
        }
        if (footprint.bars.any { b -> b.provenance.any { it.volumeSemantics == VolumeSemantics.BROKER_TICK_VOLUME } }) {
            warnings.add("Broker tick volume detected: Forex tick volume is not centralized exchange volume and cannot support true aggressor-side CVD.")
        }
        val estimatedSides = footprint.bars.any { b -> b.provenance.any { it.sourceKind == SourceKind.BROKER_TICK_STREAM } } || trades.any { it.estimatedSide }
        val finalClassification = if (estimatedSides && classification == SideClassificationLabel.PROVIDER_VERIFIED) SideClassificationLabel.ESTIMATED else classification
        val finalNote = if (estimatedSides) "$classificationNote Some sides are estimated; classification labelled ESTIMATED and confidence reduced." else classificationNote

        if (sidesUnknown || bars.isEmpty()) {
            val emptyCvd = CvdAnalysis(
                config.cvd, finalClassification, finalNote, emptyList(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                0.0, "No side-classified flow available; slope not computed.", DivergenceKind.NONE, null, false, warnings.toList(),
            )
            val emptyAgg = AggressionSummary(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, null, BigDecimal.ZERO, AggressorSide.UNKNOWN, finalClassification, finalNote)
            return OrderFlowReport(
                finalClassification, finalNote, emptyCvd, emptyAgg, emptyList(), emptyList(), emptyList(), emptyList(),
                emptyList(), emptyList(), emptyList(), emptyList(), warnings.toList(), footprint.approximationUsed,
            )
        }

        // ---------------------------------------------------------------- CVD
        val points = ArrayList<CvdPoint>()
        var cumulative = BigDecimal.ZERO
        var rollingSum = BigDecimal.ZERO
        val deltas = ArrayList<BigDecimal>()
        var currentUtcDay = Long.MIN_VALUE
        var sessionDelta = BigDecimal.ZERO
        var sessionResetCount = 0
        for ((idx, bar) in bars.withIndex()) {
            val day = Math.floorDiv(bar.startMs, 86_400_000L)
            var reset = false
            if (config.cvd.resetMode == CvdResetMode.SESSION_UTC && day != currentUtcDay) {
                if (currentUtcDay != Long.MIN_VALUE) { reset = true; sessionResetCount++; sessionDelta = BigDecimal.ZERO; cumulative = BigDecimal.ZERO }
                currentUtcDay = day
            }
            cumulative = cumulative.add(bar.delta)
            sessionDelta = sessionDelta.add(bar.delta)
            deltas.add(bar.delta)
            rollingSum = rollingSum.add(bar.delta)
            if (deltas.size > config.cvd.rollingWindowBars) rollingSum = rollingSum.subtract(deltas[deltas.size - 1 - config.cvd.rollingWindowBars])
            val rolling = if (config.cvd.resetMode == CvdResetMode.ROLLING) rollingSum else rollingSum
            points.add(CvdPoint(bar.startMs, bar.endMs, bar.lastTradePrice, bar.delta, if (config.cvd.resetMode == CvdResetMode.ROLLING) rolling else cumulative, rolling, bar.totalVolume, bar.unknownVolume, reset))
        }
        if (sessionResetCount > 0) warnings.add("CVD reset at $sessionResetCount UTC session boundary(ies).")
        val slope = linearSlope(points.takeLast(config.cvd.slopeWindowBars))
        val (divergence, divIdx) = detectDivergence(points, config.cvd.swingLookback)
        val priceCvdDisagreement = divergence != DivergenceKind.NONE

        val buyVol = bars.fold(BigDecimal.ZERO) { a, b -> a.add(b.askVolume) }
        val sellVol = bars.fold(BigDecimal.ZERO) { a, b -> a.add(b.bidVolume) }
        val unknownVol = bars.fold(BigDecimal.ZERO) { a, b -> a.add(b.unknownVolume) }
        val totalKnown = buyVol.add(sellVol)
        val buyShare = if (totalKnown > BigDecimal.ZERO) buyVol.divide(totalKnown, QuantMath.MC).toDouble() else null
        val sellShare = if (totalKnown > BigDecimal.ZERO) sellVol.divide(totalKnown, QuantMath.MC).toDouble() else null
        val netDelta = buyVol.subtract(sellVol)
        val aggression = AggressionSummary(
            buyVolume = buyVol, sellVolume = sellVol, unknownVolume = unknownVol, buyShare = buyShare, sellShare = sellShare,
            netDelta = netDelta, dominantSide = if (netDelta > BigDecimal.ZERO) AggressorSide.BUY else if (netDelta < BigDecimal.ZERO) AggressorSide.SELL else AggressorSide.UNKNOWN,
            classification = finalClassification,
            note = "Aggression from classified bid/ask trade volume; unknown volume ${unknownVol.toPlainString()} is not assigned to either side.",
        )
        val cvd = CvdAnalysis(
            config = config.cvd, classification = finalClassification, classificationNote = finalNote, points = points,
            cumulativeDelta = points.lastOrNull()?.cumulativeDelta ?: BigDecimal.ZERO, rollingDelta = rollingSum,
            sessionDelta = if (config.cvd.resetMode == CvdResetMode.SESSION_UTC) sessionDelta else points.lastOrNull()?.cumulativeDelta ?: BigDecimal.ZERO,
            slope = slope, slopeNote = "Least-squares slope of CVD over last ${config.cvd.slopeWindowBars} bars (delta units per bar).",
            divergence = divergence, divergenceBarStartMs = divIdx?.let { bars.getOrNull(it)?.startMs },
            priceCvdDisagreement = priceCvdDisagreement, warnings = warnings.toList(),
        )

        // ---------------------------------------------------------------- bar features
        val flowBars = bars.mapIndexed { i, b ->
            val open = if (i > 0) bars[i - 1].lastTradePrice ?: b.lastTradePrice ?: b.pocPrice else b.pocPrice
            val close = b.lastTradePrice ?: b.pocPrice
            val high = b.high ?: b.levels.maxOfOrNull { it.price } ?: close
            val low = b.low ?: b.levels.minOfOrNull { it.price } ?: close
            FlowBar(b.startMs, b.endMs, open, high, low, close, b.totalVolume, b.delta, b.bidVolume, b.askVolume)
        }
        val volumes = flowBars.map { it.volume }
        val volumeThreshold = QuantMath.percentile(volumes, config.activityPercentile)?.toDouble() ?: 0.0
        val volumeStats = meanStd(volumes.map { it.toDouble() })
        val atrs = atrSeries(flowBars, 14)

        val absorption = ArrayList<AbsorptionEvent>()
        if (flowBars.size < config.minObservations) {
            warnings.add("Insufficient observations (${flowBars.size} < ${config.minObservations}) for absorption hypotheses.")
        } else {
            for ((i, bar) in flowBars.withIndex()) {
                if (i == 0 || bar.open == null || bar.close == null || bar.volume <= BigDecimal.ZERO) continue
                val active = bar.volume.toDouble() >= volumeThreshold && (volumeStats.second > 0.0 && (bar.volume.toDouble() - volumeStats.first) / volumeStats.second >= config.activityZThreshold || bar.volume.toDouble() >= volumeThreshold)
                if (!active) continue
                val progressBps = bar.open.let { if (it > BigDecimal.ZERO) bar.close!!.subtract(it).abs().divide(it, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else 0.0 }
                if (progressBps > config.absorptionProgressBps) continue
                val kind = when {
                    bar.delta > BigDecimal.ZERO -> AggressorSide.BUY
                    bar.delta < BigDecimal.ZERO -> AggressorSide.SELL
                    else -> AggressorSide.UNKNOWN
                }
                if (kind == AggressorSide.UNKNOWN) continue
                val indep = independentAbsorptionEvidence[bar.startMs]
                val confirmed = indep?.independentBookEvidence == true && indep.reference.isNotBlank()
                val status = if (confirmed) FlowHypothesisStatus.CONFIRMED else FlowHypothesisStatus.HYPOTHESIS
                val evidence = ArrayList<String>()
                evidence.add("Activity volume ${bar.volume.toPlainString()} >= p${config.activityPercentile} threshold ${"%.4f".format(Locale.ROOT, volumeThreshold)} over ${flowBars.size} observations.")
                evidence.add("Price progress ${"%.3f".format(Locale.ROOT, progressBps)} bps <= threshold ${config.absorptionProgressBps} bps.")
                evidence.add(if (kind == AggressorSide.BUY) "Positive delta ${bar.delta.toPlainString()}: aggressive buying did not lift price proportionally (potential buy-side absorption)." else "Negative delta ${bar.delta.toPlainString()}: aggressive selling did not push price lower proportionally (potential sell-side absorption).")
                val counter = ArrayList<String>()
                if (!confirmed) counter.add("No independent book replenishment evidence supplied; absorption remains an unconfirmed hypothesis.")
                counter.add("High volume with low net price progress can also reflect a quiet balanced auction or data gaps.")
                if (confirmed) evidence.add("Independent evidence ref: ${indep?.reference} - ${indep?.description}")
                absorption.add(
                    AbsorptionEvent(
                        barStartMs = bar.startMs, barEndMs = bar.endMs, kind = kind, status = status,
                        activityVolume = bar.volume, activityPercentile = config.activityPercentile,
                        priceProgressBps = progressBps, progressThresholdBps = config.absorptionProgressBps,
                        observationCount = flowBars.size,
                        confidence = (if (confirmed) 0.8 else 0.45) * (if (finalClassification == SideClassificationLabel.ESTIMATED) 0.7 else 1.0),
                        evidence = evidence, counterEvidence = counter,
                        independentEvidenceRef = indep?.reference?.takeIf { confirmed },
                        note = if (confirmed) "Absorption confirmed with independent evidence; still descriptive, not an entry signal." else "Potential absorption hypothesis only; never presented as confirmed without independent evidence.",
                    ),
                )
            }
        }

        // Exhaustion: high-volume wide bar closing back against its extreme.
        val exhaustion = ArrayList<FlowHypothesis>()
        val failedAuctions = ArrayList<FlowHypothesis>()
        val sweeps = ArrayList<FlowHypothesis>()
        val displacements = ArrayList<FlowHypothesis>()
        val clusters = ArrayList<FlowHypothesis>()
        val acceleration = ArrayList<FlowHypothesis>()
        for ((i, bar) in flowBars.withIndex()) {
            if (i == 0) continue
            val highVol = bar.volume.toDouble() >= volumeThreshold
            if (highVol && bar.high != null && bar.low != null && bar.close != null && bar.open != null) {
                val range = bar.high.subtract(bar.low).toDouble()
                if (range > 0.0) {
                    val upperWick = bar.high.subtract(maxOf(bar.open, bar.close)).toDouble() / range
                    val lowerWick = minOf(bar.open, bar.close).subtract(bar.low).toDouble() / range
                    if (upperWick >= 0.5 || lowerWick >= 0.5) {
                        exhaustion.add(
                            FlowHypothesis(bar.startMs, bar.endMs, if (upperWick >= 0.5) "UPSIDE_EXHAUSTION" else "DOWNSIDE_EXHAUSTION", FlowHypothesisStatus.HYPOTHESIS, 0.4,
                                listOf("High-volume bar (>= p${config.activityPercentile}) with large rejection wick (>= 50% of range).", "Wick rejection can indicate exhaustion, but is a hypothesis without subsequent confirmation."),
                                listOf("Wick rejection frequently occurs in strong trends without exhaustion."), "Exhaustion hypothesis; unconfirmed."),
                        )
                    }
                }
            }
            // Failed auction / liquidity sweep of prior swing high/low.
            val lookback = config.sweepLookback
            if (i > lookback) {
                val priorHigh = flowBars.subList(i - lookback, i).mapNotNull { it.high }.maxOrNull()
                val priorLow = flowBars.subList(i - lookback, i).mapNotNull { it.low }.minOrNull()
                val close = bar.close
                if (priorHigh != null && bar.high != null && close != null && bar.high > priorHigh && close < priorHigh) {
                    val h = FlowHypothesis(bar.startMs, bar.endMs, "BUY_SIDE_LIQUIDITY_SWEEP", FlowHypothesisStatus.HYPOTHESIS, 0.5,
                        listOf("High ${bar.high} swept prior $lookback-bar high $priorHigh and closed back below at $close.", "Price returned inside the prior range; swing failure is descriptive, not proof of institutional intent."),
                        listOf("Sweeps can continue in the breakout direction; no follow-through confirmation is included."), "Liquidity sweep hypothesis; unconfirmed.")
                    sweeps.add(h)
                    failedAuctions.add(h.copy(kind = "FAILED_BREAKOUT_ABOVE", note = "Failed auction/breakout above prior high; hypothesis."))
                }
                if (priorLow != null && bar.low != null && close != null && bar.low < priorLow && close > priorLow) {
                    val h = FlowHypothesis(bar.startMs, bar.endMs, "SELL_SIDE_LIQUIDITY_SWEEP", FlowHypothesisStatus.HYPOTHESIS, 0.5,
                        listOf("Low ${bar.low} swept prior $lookback-bar low $priorLow and closed back above at $close.", "Price returned inside the prior range; swing failure is descriptive, not proof of institutional intent."),
                        listOf("Sweeps can continue in the breakout direction; no follow-through confirmation is included."), "Liquidity sweep hypothesis; unconfirmed.")
                    sweeps.add(h)
                    failedAuctions.add(h.copy(kind = "FAILED_BREAKOUT_BELOW", note = "Failed auction/breakout below prior low; hypothesis."))
                }
            }
            // Displacement: body >= multiple of prior ATR.
            val atr = atrs.getOrNull(i)
            if (bar.open != null && bar.close != null && atr != null && atr > 0.0) {
                val body = bar.close.subtract(bar.open).abs().toDouble()
                if (body >= config.displacementAtrMultiple * atr) {
                    displacements.add(
                        FlowHypothesis(bar.startMs, bar.endMs, if (bar.close > bar.open) "BULLISH_DISPLACEMENT" else "BEARISH_DISPLACEMENT", FlowHypothesisStatus.HYPOTHESIS, 0.6,
                            listOf("Bar body ${"%.5f".format(Locale.ROOT, body)} >= ${config.displacementAtrMultiple} x prior ATR(14) ${"%.5f".format(Locale.ROOT, atr)}.", "Deterministic candle-body proxy for displacement; not proof of institutional activity."),
                            listOf("News-driven gaps or thin liquidity can produce large bodies."), "Displacement observation (deterministic heuristic)."),
                    )
                }
            }
            // Volume acceleration: last config.clusterWindowBars volume vs prior same-length baseline.
            val w = config.clusterWindowBars
            if (i >= w * 2) {
                val recent = flowBars.subList(i - w + 1, i + 1).fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
                val baseline = flowBars.subList(i - 2 * w + 1, i - w + 1).fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
                if (baseline > BigDecimal.ZERO) {
                    val ratio = recent.divide(baseline, QuantMath.MC).toDouble()
                    if (ratio >= config.volumeAccelerationRatio) {
                        acceleration.add(
                            FlowHypothesis(flowBars[i - w + 1].startMs, bar.endMs, "VOLUME_ACCELERATION", FlowHypothesisStatus.HYPOTHESIS, 0.55,
                                listOf("Rolling ${w}-bar volume ${recent.toPlainString()} is ${"%.2f".format(Locale.ROOT, ratio)}x the prior ${w}-bar baseline ${baseline.toPlainString()}."),
                                listOf("Session opens, rollovers and news can cause volume acceleration without directional edge."), "Volume acceleration observation."),
                        )
                    }
                }
            }
        }
        // Trade clustering from trade events (if supplied).
        if (trades.isNotEmpty() && flowBars.size >= 4) {
            val tradeSizes = trades.map { it.quantity }
            val median = QuantMath.median(tradeSizes) ?: BigDecimal.ZERO
            val mad = QuantMath.mad(tradeSizes, median) ?: BigDecimal.ZERO
            val threshold = median.add(mad.multiply(BigDecimal("3.0")))
            val byBar = trades.groupBy { t -> bars.firstOrNull { t.timestampMs >= it.startMs && t.timestampMs < it.endMs }?.startMs }
            for ((startMs, list) in byBar) {
                if (startMs == null) continue
                val large = list.filter { it.quantity >= threshold && threshold > BigDecimal.ZERO }
                if (large.size >= 3) {
                    clusters.add(
                        FlowHypothesis(startMs, list.maxOf { it.timestampMs }, "LARGE_TRADE_CLUSTER", FlowHypothesisStatus.HYPOTHESIS, 0.5,
                            listOf("${large.size} trades >= rolling median + 3*MAD threshold ${threshold.toPlainString()} occurred in the same bar."),
                            listOf("Clustering alone does not establish directional intent or absorption."), "Trade clustering observation."),
                    )
                }
            }
        }
        // Price impact analysis: return bps per unit volume vs median baseline.
        val impacts = ArrayList<PriceImpactPoint>()
        for ((i, bar) in flowBars.withIndex()) {
            if (i == 0 || bar.open == null || bar.close == null || bar.open <= BigDecimal.ZERO) continue
            val ret = bar.close.subtract(bar.open).divide(bar.open, QuantMath.MC).multiply(BigDecimal(10000)).toDouble()
            val perVol = if (bar.volume > BigDecimal.ZERO) ret / bar.volume.toDouble() else 0.0
            impacts.add(PriceImpactPoint(bar.startMs, ret, bar.volume, perVol, null))
        }
        val baselineImpact = impacts.map { kotlin.math.abs(it.impactBpsPerUnitVolume) }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        val withBaseline = impacts.map { p -> p.copy(relativeToBaseline = baselineImpact?.let { b -> if (b > 0.0) kotlin.math.abs(p.impactBpsPerUnitVolume) / b else null }) }

        return OrderFlowReport(
            classification = finalClassification, classificationNote = finalNote, cvd = cvd, aggression = aggression,
            absorptionEvents = absorption, exhaustionEvents = exhaustion, failedAuctions = failedAuctions,
            liquiditySweeps = sweeps, displacementEvents = displacements, tradeClusteringEvents = clusters,
            volumeAccelerationEvents = acceleration, priceImpact = withBaseline, warnings = warnings.toList(),
            isProxy = finalClassification != SideClassificationLabel.PROVIDER_VERIFIED,
        )
    }

    private data class FlowBar(
        val startMs: Long, val endMs: Long, val open: BigDecimal?, val high: BigDecimal?,
        val low: BigDecimal?, val close: BigDecimal?, val volume: BigDecimal, val delta: BigDecimal,
        val bidVolume: BigDecimal, val askVolume: BigDecimal,
    )

    private fun linearSlope(points: List<CvdPoint>): Double {
        if (points.size < 2) return 0.0
        val n = points.size
        val meanX = (n - 1) / 2.0
        val meanY = points.map { it.cumulativeDelta.toDouble() }.average()
        var num = 0.0; var den = 0.0
        for ((i, p) in points.withIndex()) {
            val dx = i - meanX
            num += dx * (p.cumulativeDelta.toDouble() - meanY)
            den += dx * dx
        }
        return if (den == 0.0) 0.0 else num / den
    }

    private fun detectDivergence(points: List<CvdPoint>, lookback: Int): Pair<DivergenceKind, Int?> {
        if (points.size < lookback * 2 + 1) return DivergenceKind.NONE to null
        val prices = points.map { it.price }
        if (prices.any { it == null }) return DivergenceKind.NONE to null
        var lastKind = DivergenceKind.NONE
        var idx: Int? = null
        for (i in lookback until points.size - lookback) {
            val p = prices[i] as BigDecimal
            val isPriceHigh = (1..lookback).all { k -> p >= (prices[i - k] as BigDecimal) && p >= (prices[i + k] as BigDecimal) }
            val isPriceLow = (1..lookback).all { k -> p <= (prices[i - k] as BigDecimal) && p <= (prices[i + k] as BigDecimal) }
            val cvd = points[i].cumulativeDelta
            if (isPriceHigh) {
                val prior = (i - lookback until i).maxByOrNull { prices[it] as BigDecimal }
                if (prior != null && p > (prices[prior] as BigDecimal) && cvd < points[prior].cumulativeDelta) {
                    lastKind = DivergenceKind.BEARISH_CVD_DIVERGENCE; idx = i
                }
            }
            if (isPriceLow) {
                val prior = (i - lookback until i).minByOrNull { prices[it] as BigDecimal }
                if (prior != null && p < (prices[prior] as BigDecimal) && cvd > points[prior].cumulativeDelta) {
                    lastKind = DivergenceKind.BULLISH_CVD_DIVERGENCE; idx = i
                }
            }
        }
        return lastKind to idx
    }

    private fun meanStd(values: List<Double>): Pair<Double, Double> {
        if (values.isEmpty()) return 0.0 to 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return mean to kotlin.math.sqrt(variance)
    }

    private fun atrSeries(bars: List<FlowBar>, period: Int): List<Double?> {
        val out = ArrayList<Double?>(bars.size)
        val trs = ArrayList<Double>()
        for ((i, b) in bars.withIndex()) {
            val high = b.high; val low = b.low
            val prevClose = if (i > 0) bars[i - 1].close else null
            val tr = if (high != null && low != null) {
                val hl = high.subtract(low).toDouble()
                val hc = if (prevClose != null) high.subtract(prevClose).abs().toDouble() else 0.0
                val lc = if (prevClose != null) low.subtract(prevClose).abs().toDouble() else 0.0
                maxOf(hl, hc, lc)
            } else null
            if (tr != null) trs.add(tr)
            out.add(if (i >= period && trs.size >= period) trs.takeLast(period).average() else null)
        }
        return out
    }
}
