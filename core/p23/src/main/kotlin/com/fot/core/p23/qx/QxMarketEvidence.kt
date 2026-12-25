package com.fot.core.p23.qx

import com.fot.core.autonomous.observer.ConfirmationState
import com.fot.core.autonomous.observer.FeedCapabilities
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.autonomous.observer.HigherTimeframeSeries
import com.fot.core.autonomous.observer.ObservationCategory
import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.charts.htf.HigherTimeframe
import com.fot.core.model.Timeframe
import com.fot.core.autonomous.observer.MarketObserver
import com.fot.core.autonomous.observer.ObservationPolarity
import com.fot.core.autonomous.observer.ObserverRequest
import com.fot.core.autonomous.observer.StructureAnalysis
import com.fot.core.autonomous.observer.SwingPoint
import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.model.Candle
import com.fot.core.model.Direction

/** Reuse the confirmed swing, liquidity observation and regime engines; no extra AI call. */
internal object QxMarketEvidence {
    val roleIds = listOf("B03", "B04", "B05", "B06", "B07", "B08", "B09", "B23", "B29")

    /** The caller has verified the base cadence. Trim the partial first bucket as well as the open tail. */
    internal fun higher(base: Timeframe, closed: List<Candle>): List<HigherTimeframeSeries> {
        val minutes = HigherTimeframe.defaultFor(base.minutes) ?: return emptyList()
        val target = Timeframe.entries.singleOrNull { it.minutes == minutes } ?: return emptyList()
        if (minutes % base.minutes != 0) return emptyList()
        val period = minutes * 60_000L
        val step = base.minutes * 60_000L
        val aligned = closed.dropWhile { it.openTimeEpochMs % period != 0L }
        if (aligned.isEmpty() || aligned.last().openTimeEpochMs > Long.MAX_VALUE - period ||
            aligned.zipWithNext().any { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs != step }) return emptyList()
        val bars = TimeframeAggregator.aggregate(aligned, base, target)
        return listOf(HigherTimeframeSeries(target.label, target, bars))
    }

    /** The nearest confirmed swing low at or below [close] and the nearest swing high at or above it. */
    internal fun nearest(known: List<SwingPoint>, close: Double): Pair<SwingPoint?, SwingPoint?> =
        known.filter { !it.isHigh && it.price <= close }.maxByOrNull { it.price } to known.filter { it.isHigh && it.price >= close }.minByOrNull { it.price }

    fun analyze(request: QxAnalysisRequest, closed: List<Candle>, structure: StructureAnalysis,
                fingerprint: String?): List<QxRoleResult> {
        fun result(id: String, status: QxRoleStatus, method: String, evidence: List<String>,
                   direction: Direction = Direction.NEUTRAL, limits: List<String>): QxRoleResult =
            QxRoleResult(id, status, method, request.asOfMs, fingerprint, evidence, direction, limits)
        val last = closed.last()
        val known = structure.swings.filter { it.confirmedAtIndex <= closed.lastIndex }
        val (support, resistance) = nearest(known, last.close)
        val step = request.timeframe.minutes * 60_000L
        val levels = listOfNotNull(
            support?.let { "support=${it.price}; confirmedAtMs=${closed[it.confirmedAtIndex].openTimeEpochMs + step}" },
            resistance?.let { "resistance=${it.price}; confirmedAtMs=${closed[it.confirmedAtIndex].openTimeEpochMs + step}" },
        )
        val snr = result("B03", if (levels.isEmpty()) QxRoleStatus.UNAVAILABLE else QxRoleStatus.AVAILABLE,
            "StructureAnalyzer/confirmed-levels-1", levels.ifEmpty { listOf("No eligible confirmed swing level.") },
            limits = listOf("Nearest confirmed swing levels only; not a forecast of reversal or breakout."))
        val observer = MarketObserver(historyLimit = 1).observe(
            ObserverRequest(symbol = request.symbol, timeframe = request.timeframe, candles = closed,
                higherTimeframes = higher(request.timeframe, closed),
                feedCapabilities = FeedCapabilities(feedId = request.source.sourceId,
                    feedLabel = request.source.venue, genuineVolume = false,
                    providerNote = "QX closed historical/demo candle observations; no trade-side or book data."),
                feedStatus = if (request.source.kind == QxSourceKind.SYNTHETIC_DEMO) FeedStatus.SYNTHETIC else FeedStatus.HISTORICAL,
                nowEpochMs = request.asOfMs),
        )
        val sweeps = observer.observations.filter {
            it.ruleId in setOf("LIQUIDITY_SWEEP_HIGHS", "LIQUIDITY_SWEEP_LOWS") &&
                it.confirmationState == ConfirmationState.CONFIRMED && it.timestampMs <= request.asOfMs
        }
        val polarities = sweeps.map { it.polarity }.toSet()
        val direction = when {
            polarities == setOf(ObservationPolarity.BULLISH) -> Direction.LONG
            polarities == setOf(ObservationPolarity.BEARISH) -> Direction.SHORT
            else -> Direction.NEUTRAL
        }
        val sweep = result("B05", if (sweeps.isEmpty()) QxRoleStatus.DEGRADED else QxRoleStatus.AVAILABLE,
            observer.generatedBy, sweeps.flatMap { listOf(it.ruleId, it.confirmationDetail, it.invalidationCondition) + it.evidence }
                .ifEmpty { listOf("No confirmed sweep observation in the observer lookback.") }, direction,
            listOf("OHLC-based sweep hypothesis, not proof of actual resting orders or stop hunting."))
        val regime = AdxEmaRegimeModel.classify(closed, closed.lastIndex)
        val previous = AdxEmaRegimeModel.classify(closed, closed.lastIndex - 1)
        val regimeDirection = when (regime) {
            RegimeLabel.TRENDING_UP -> Direction.LONG
            RegimeLabel.TRENDING_DOWN -> Direction.SHORT
            else -> Direction.NEUTRAL
        }
        val regimeResult = result("B07", if (regime == RegimeLabel.UNKNOWN) QxRoleStatus.UNAVAILABLE else QxRoleStatus.AVAILABLE,
            AdxEmaRegimeModel.tag, listOf("current=${regime.name}", "previous=${previous.name}"), regimeDirection,
            listOf("Rule-based regime classification, not a calibrated forecast."))
        val session = observer.observations.firstOrNull {
            it.ruleId.startsWith("UTC_SESSION_") && it.confirmationState == ConfirmationState.CONFIRMED &&
                it.timestampMs <= request.asOfMs
        }
        val temporal = result("B09", if (session == null) QxRoleStatus.UNAVAILABLE else QxRoleStatus.AVAILABLE,
            observer.generatedBy, session?.let { observation -> observation.evidence.ifEmpty { listOf(observation.ruleId) } }
                ?: listOf("No confirmed UTC session observation."),
            limits = listOf("Fixed UTC session heuristic; not a DST-aware exchange calendar or seasonal forecast."))
        val confirmed = observer.observations.filter {
            it.confirmationState == ConfirmationState.CONFIRMED && it.timestampMs == last.openTimeEpochMs + step
        }
        val blocks = confirmed.filter { it.category == ObservationCategory.ORDER_BLOCK &&
            it.ruleId.endsWith("_MITIGATION_BLOCK") }
        val zones = result("B04", if (blocks.isEmpty()) QxRoleStatus.UNAVAILABLE else QxRoleStatus.AVAILABLE,
            observer.generatedBy, blocks.flatMap { listOf(it.ruleId) + it.evidence + it.invalidationCondition }
                .ifEmpty { listOf("No confirmed, retested supply or demand zone.") },
            limits = listOf("Subjective mitigation zones from closed prices only. No resting orders observed."))
        val alignment = confirmed.singleOrNull { it.category == ObservationCategory.MTF_ALIGNMENT }
        val higher = result("B06", if (alignment == null) QxRoleStatus.UNAVAILABLE else QxRoleStatus.AVAILABLE,
            observer.generatedBy, alignment?.let { listOf(it.ruleId) + it.evidence }
                ?: listOf("Need 55 complete, aligned higher-timeframe bars."),
            direction = when (alignment?.polarity) {
                ObservationPolarity.BULLISH -> Direction.LONG
                ObservationPolarity.BEARISH -> Direction.SHORT
                else -> Direction.NEUTRAL
            }, limits = listOf("Closed UTC buckets derived from the same feed. No independent vote."))
        val volatility = confirmed.singleOrNull { it.category == ObservationCategory.VOLATILITY }
        val stats = QxReturnEvidence.measure(closed)
        fun metric(id: String, method: String, evidence: List<String>?, limit: String) =
            result(id, if (evidence == null) QxRoleStatus.UNAVAILABLE else QxRoleStatus.AVAILABLE,
                method, evidence ?: listOf("Need 65 positive closes with finite log returns."), limits = listOf(limit))
        val scale = metric("B08", "EWMA-0.94/1", stats?.let {
            listOf("One-bar log-return volatility estimate=" + it.sigma, "64 closed returns") +
                listOfNotNull(volatility?.ruleId)
        }, "Fixed decay, zero drift. Uncalibrated scale estimate, no direction.")
        val summary = metric("B23", "log-returns-batch-means/1", stats?.let {
            listOf("n=64", "mean=" + it.mean, "8-block standard error=" + it.blockError,
                "positive returns=" + it.upCount)
        }, "Descriptive non-overlapping blocks. Serial dependence can persist across blocks.")
        val change = metric("B29", "previous-63-MAD/1", stats?.let {
            listOf("Last return=" + it.latest, "Prior median=" + it.median, "Prior MAD=" + it.mad,
                "Robust deviation=" + (it.robustZ ?: "undefined for zero dispersion"))
        }, "One-bar anomaly diagnostic. A large deviation cannot establish a lasting regime change.")
        return listOf(snr, zones, sweep, higher, regimeResult, scale, temporal, summary, change)
    }
}
