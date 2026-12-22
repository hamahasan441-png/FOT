package com.fot.core.p23.qx

import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.model.Candle
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorNeed
import com.fot.core.indicators.factor.FactorPanel

data class QxSweepEvent(val barIndex: Int, val poolPrice: Double)
data class QxForwardMean(val bars: Int, val samples: Int, val percent: Double?)
data class QxSweepStudy(val events: List<QxSweepEvent>, val outcomes: List<QxForwardMean>)

/** One master review and exactly its closed candle prefix. No external provider or reserved future data. */
class QxSnapshotStudy private constructor(val review: QxMasterReview, val bars: List<Candle>, val hasExchangeVolume: Boolean) {
    companion object {
        val factorIds: Set<String> get() = FactorLibrary.ids
        private const val KEPT_SERIES = 8

        fun inspect(request: QxAnalysisRequest): QxSnapshotStudy = inspect(request, false)

        fun inspect(input: QxDatasetInput.Ready): QxSnapshotStudy = inspect(input.request, input.hasExchangeVolume)

        private fun inspect(request: QxAnalysisRequest, exchange: Boolean): QxSnapshotStudy {
            val review = QxMasterCoordinator.analyze(request)
            val bars = if (review.state == QxMasterAuditState.CONSISTENT) {
                val lastOpen = request.asOfMs - request.timeframe.minutes * 60_000L
                request.candles.filter { it.openTimeEpochMs <= lastOpen }
            } else emptyList()
            return QxSnapshotStudy(review, bars, exchange && bars.isNotEmpty() && request.source.volumeAvailable &&
                request.source.kind == QxSourceKind.DECLARED_HISTORICAL)
        }
    }

    private val panel by lazy { FactorPanel.of(review.report.symbol, bars, hasExchangeVolume) }
    private val series = object : LinkedHashMap<String, DoubleArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, DoubleArray>) = size > KEPT_SERIES
    }

    fun factorBlockReason(id: String): String? {
        val factor = FactorLibrary.find(id) ?: return "Catalog entry. Android evaluation unavailable for this factor."
        return when {
            bars.isEmpty() -> "A reviewed closed-bar snapshot is required."
            FactorNeed.PANEL in factor.needs -> "Compares several instruments. Use the comparison across imported datasets below."
            FactorNeed.VWAP in factor.needs -> "Requires the traded value of every bar. Use the comparison across imported datasets below."
            FactorNeed.TRADED_VOLUME in factor.needs && !hasExchangeVolume ->
                "Requires a historical catalog dataset declared to have exchange-reported volume."
            else -> null
        }
    }

    /** The factor at one closed bar. The whole series is computed once; every value reads only its own past. */
    fun factorValue(id: String, endIndex: Int = bars.lastIndex): Double? {
        if (endIndex !in bars.indices || factorBlockReason(id) != null) return null
        val values = synchronized(series) {
            series.getOrPut(id) { FactorEngine.evaluate(FactorLibrary.find(id)!!.expression, panel).single() }
        }
        return values[endIndex].takeIf { it.isFinite() }
    }

    /** Latest confirmed 2-left/2-right swing low before each event bar, within the observer's
     * 120-bar structure lookback. Forward returns use later closed bars only as outcomes.
     */
    fun supportSweeps(): QxSweepStudy? {
        if (bars.isEmpty()) return null
        val lows = StructureAnalyzer.detectSwings(bars).filterNot { it.isHigh }
        val events = mutableListOf<QxSweepEvent>()
        var next = 0
        for ((i, bar) in bars.withIndex()) {
            while (next < lows.size && lows[next].confirmedAtIndex < i) next++
            val pool = lows.getOrNull(next - 1) ?: continue
            if (pool.index < i - 120 && pool.confirmedAtIndex <= i - 120) continue
            if (bar.low < pool.price && bar.close > pool.price)
                events += QxSweepEvent(i, pool.price)
        }
        val outcomes = listOf(1, 3, 6).map { horizon ->
            val returns = events.mapNotNull { event ->
                val from = bars[event.barIndex].close
                val to = bars.getOrNull(event.barIndex + horizon)?.close
                if (to == null || from <= 0.0) null
                else ((to / from - 1) * 100).takeIf { it.isFinite() }
            }
            QxForwardMean(horizon, returns.size, returns.average().takeIf { it.isFinite() })
        }
        return QxSweepStudy(events, outcomes)
    }
}
