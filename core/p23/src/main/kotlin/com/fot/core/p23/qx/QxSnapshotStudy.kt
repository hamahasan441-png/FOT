package com.fot.core.p23.qx

import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.model.Candle
import kotlin.math.sign

/** Android implementations of the Vibe-Trading qlib158 K-bar formulas at ec6b67a.
 * Division follows the upstream signed epsilon and undefined-denominator policy.
 * See the bundled qx/zoo notices. Values describe a bar and carry no execution authority.
 */
enum class QxBarFactor {
    KMID, KLEN, KMID2, KUP, KUP2, KLOW, KLOW2, KSFT, KSFT2;

    val catalogId: String get() = "qlib158_" + name.lowercase()

    fun value(bar: Candle): Double? {
        val span = bar.high - bar.low
        val body = bar.close - bar.open
        val upper = bar.high - maxOf(bar.open, bar.close)
        val lower = minOf(bar.open, bar.close) - bar.low
        val shift = 2.0 * bar.close - bar.high - bar.low
        val (numerator, denominator) = when (this) {
            KMID -> body to bar.open
            KLEN -> span to bar.open
            KMID2 -> body to span
            KUP -> upper to bar.open
            KUP2 -> upper to span
            KLOW -> lower to bar.open
            KLOW2 -> lower to span
            KSFT -> shift to bar.open
            KSFT2 -> shift to span
        }
        if (denominator == 0.0 || !denominator.isFinite()) return null
        return (numerator / (denominator + denominator.sign * 1e-12)).takeIf { it.isFinite() }
    }
}

data class QxSweepEvent(val barIndex: Int, val poolPrice: Double)
data class QxForwardMean(val bars: Int, val samples: Int, val percent: Double?)
data class QxSweepStudy(val events: List<QxSweepEvent>, val outcomes: List<QxForwardMean>)

/** One master review and exactly its closed candle prefix. No external provider or reserved future data. */
class QxSnapshotStudy private constructor(val review: QxMasterReview, val bars: List<Candle>, val hasExchangeVolume: Boolean) {
    companion object {
        val factorIds = QxPriceFactors.ids + QxVolumeFactors.ids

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

    fun factorBlockReason(id: String): String? = when {
        id !in factorIds -> "Catalog entry. Android evaluation unavailable for this factor."
        bars.isEmpty() -> "A reviewed closed-bar snapshot is required."
        id in QxVolumeFactors.ids && !hasExchangeVolume -> "Requires a historical catalog dataset declared to have exchange-reported volume."
        else -> null
    }

    fun factorValue(id: String, endIndex: Int = bars.lastIndex): Double? {
        if (endIndex !in bars.indices || factorBlockReason(id) != null) return null
        val prefix = bars.subList(0, endIndex + 1)
        return if (id in QxVolumeFactors.ids) QxVolumeFactors.value(id, prefix) else QxPriceFactors.value(id, prefix)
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
