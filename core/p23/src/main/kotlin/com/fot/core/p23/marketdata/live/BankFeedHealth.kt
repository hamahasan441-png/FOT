package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.HistoryRequest
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.DataFreshness
import com.fot.core.p23.marketdata.MarketSessions

/** Timing of the most recent *price* request. Older history pages cannot refresh a quote. */
data class BankFeedHealth(
    val tickMs: Long?,
    val receivedMs: Long,
    val requestMs: Long,
    val pendingBars: Int,
    val repairedBars: Int,
    val noBarSlots: Int,
    val retryAtMs: Long?,
    private val observedNs: Long = System.nanoTime(),
) {
    fun ageMs(elapsedMs: Long = elapsed()): Long? = tickMs?.takeIf { it > 0 }?.let { receivedMs - it + elapsedMs }

    private fun elapsed() = ((System.nanoTime() - observedNs) / 1_000_000L).coerceAtLeast(0)

    fun issue(hasOffer: Boolean, elapsedMs: Long = elapsed()): String? {
        val age = ageMs(elapsedMs)
        return when {
            !hasOffer || age == null -> "No timestamped bid and ask from Dukascopy."
            age - elapsedMs < -MAX_FUTURE_MS -> "Tick time is ahead of the bank clock."
            age > MAX_AGE_MS -> "No fresh Dukascopy tick for 30 seconds. The market may be closed."
            pendingBars > 0 -> "Checking missing candles with Dukascopy."
            else -> null
        }
    }

    companion object {
        const val MAX_AGE_MS = 30_000L
        const val MAX_FUTURE_MS = 5_000L
    }
}

/** Downgrade the chart and its consumers together. Keep the last closed candles for display and replay. */
fun LiveSeriesState.checkedBankState(): LiveSeriesState {
    val health = bankHealth ?: return this
    if (problem != null) return this
    val issue = health.issue(bid != null && ask != null)
    val report = snapshot.quality ?: return this
    if (issue == null && report.liveLabelAllowed && snapshot.isLive) return this
    val message = issue ?: "Live analysis paused. Check the latest finished candles and connection."
    val fresh = if (health.pendingBars > 0) DataFreshness.INCOMPLETE else DataFreshness.STALE
    val badge = snapshot.feedIdentity.badgeFor(fresh, snapshot.connectionState)
    val quality = report.copy(freshness = fresh, freshnessLabel = fresh.label, liveLabelAllowed = false,
        issues = report.issues + message)
    return copy(snapshot = snapshot.copy(quality = quality, sourceLabel = badge, liveStatusLabel = badge),
        problem = message, lastPrice = null, forming = null, bid = null, ask = null)
}

/** A missing interval can be a holiday. Verify it once against the same account, never interpolate prices. */
internal class BankGapCheck(private val id: LiveSeriesId) {
    private val step = id.timeframe.minutes * 60_000L
    private val fxHours = id.instrument.assetClass == AssetClass.FX || id.instrument.assetClass == AssetClass.METAL
    private val checked = mutableListOf<LongRange>()
    var repaired = 0
        private set
    var noBarSlots = 0
        private set
    var pending: HistoryRequest? = null
        private set

    fun inspect(candles: List<Candle>) {
        pending = null
        if (candles.size < 2) return
        val first = maxOf(0, candles.size - 500)
        checked.removeAll { it.last < candles[first].openTimeEpochMs }
        for (i in candles.lastIndex downTo first + 1) {
            val end = candles[i].openTimeEpochMs
            var start = candles[i - 1].openTimeEpochMs + step
            if (start >= end) continue
            // Skip previously checked pages, including pages that contained only closed sessions.
            while (start < end) {
                val known = checked.firstOrNull { start in it }
                if (known != null) { start = known.last + 1; continue }
                if (fxHours && MarketSessions.isFxWeekendClosure(start)) { start += step; continue }
                val limit = minOf((end - start) / step, LiveSources.MAX_LIMIT.toLong()).toInt()
                if (limit > 0) {
                    pending = HistoryRequest(id.instrument, id.timeframe, limit, asOfEpochMs = start + limit * step, sinceEpochMs = start)
                    return
                }
                break
            }
        }
    }

    fun confirmed(request: HistoryRequest, accepted: Int) {
        checked += request.sinceEpochMs!! until request.asOfEpochMs!!
        repaired += accepted
        noBarSlots += request.limit - accepted
    }
}
