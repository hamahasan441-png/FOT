package com.fot.core.p23.qx

import com.fot.core.autonomous.observer.ConfirmationState
import com.fot.core.autonomous.observer.FeedCapabilities
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.autonomous.observer.MarketObserver
import com.fot.core.autonomous.observer.ObservationPolarity
import com.fot.core.autonomous.observer.ObserverRequest
import com.fot.core.autonomous.observer.StructureAnalysis
import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.model.Candle
import com.fot.core.model.Direction

/** Reuse the confirmed swing, liquidity observation and regime engines; no extra AI call. */
internal object QxMarketEvidence {
    val roleIds = listOf("B03", "B05", "B07", "B09")

    fun analyze(request: QxAnalysisRequest, closed: List<Candle>, structure: StructureAnalysis,
                fingerprint: String?): List<QxRoleResult> {
        fun result(id: String, status: QxRoleStatus, method: String, evidence: List<String>,
                   direction: Direction = Direction.NEUTRAL, limits: List<String>): QxRoleResult =
            QxRoleResult(id, status, method, request.asOfMs, fingerprint, evidence, direction, limits)
        val last = closed.last()
        val known = structure.swings.filter { it.confirmedAtIndex <= closed.lastIndex }
        val support = known.filter { !it.isHigh && it.price <= last.close }.maxByOrNull { it.price }
        val resistance = known.filter { it.isHigh && it.price >= last.close }.minByOrNull { it.price }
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
        return listOf(snr, sweep, regimeResult, temporal)
    }
}
