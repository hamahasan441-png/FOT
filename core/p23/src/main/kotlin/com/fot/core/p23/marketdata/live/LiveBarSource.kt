package com.fot.core.p23.marketdata.live

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.marketdata.FeedIdentity
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.MarketDataProvider
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.risk.MarketContract

/** The answer to one candle request: finished bars, the bar that is still running, and the newest offer when the source has one. */
data class LiveBars(val closed: List<Candle>, val open: Candle?, val bid: Double? = null, val ask: Double? = null, /** When the source had this offer, by its own clock. */ val offerMs: Long? = null)

/** The best prices of one market. [ageMs] is how old they are by the clock of their source. */
class LiveOffer(val bid: Double, val ask: Double, val ageMs: Long)

/** Where [LiveMarketFeed] gets its bars. One call makes one request; the caller keeps the request rate and the pauses. */
interface LiveBarSource : MarketDataProvider {
    /** Clock of the source minus phone clock, or null before [syncClock] succeeded. */
    val clockOffsetMs: Long?

    /** How long the feed waits between two looks at a running bar. */
    val everyMs: Long get() = LiveMarketFeed.HEARTBEAT_MS

    fun exchangeNowMs(): Long

    fun syncClock(): ProviderResult<Long>

    /** Checks that the source offers [symbol] and reads its price step. */
    fun lookup(symbol: String): ProviderResult<Instrument>

    /** One candle request. Without `sinceEpochMs` the newest bars are returned. */
    fun bars(request: HistoryRequest): ProviderResult<LiveBars>

    /** The best prices now. One request. */
    fun offer(instrument: Instrument): ProviderResult<LiveOffer> = ProviderResult.Failure("NO_OFFER", "This source gives no bid and ask.")

    /** True when the market of [instrument] is closed at this time by rule, so that no bar is missing. */
    fun closedAt(instrument: Instrument, timeMs: Long): Boolean = false

    /** Every finished bar from [sinceMs] on, oldest first, or a failure when there are more than [maxBars]. */
    fun barsSince(instrument: Instrument, timeframe: Timeframe, sinceMs: Long, maxBars: Int): ProviderResult<List<Candle>> {
        if (clockOffsetMs == null) (syncClock() as? ProviderResult.Failure)?.let { return it }
        val out = ArrayList<Candle>()
        var from = sinceMs
        while (true) {
            val page = when (val got = bars(HistoryRequest(instrument, timeframe, limit = LiveSources.MAX_LIMIT, sinceEpochMs = from))) {
                is ProviderResult.Failure -> return got
                is ProviderResult.Success -> got.value
            }
            out += page.closed
            if (out.size > maxBars) return ProviderResult.Failure(LiveSources.TOO_MANY_BARS, "More than $maxBars candles are missing.")
            // The running bar, or nothing at all, is the end of what there is.
            if (page.open != null || page.closed.isEmpty()) return ProviderResult.Success(out)
            from = page.closed.last().openTimeEpochMs + timeframe.minutes * 60_000L
        }
    }

    /** The finished bars of one minute inside of [bar], a finished bar of [timeframe], oldest first. */
    fun inside(instrument: Instrument, timeframe: Timeframe, bar: Candle): ProviderResult<List<Candle>> {
        val end = bar.openTimeEpochMs + timeframe.minutes * 60_000L
        val out = ArrayList<Candle>()
        var from = bar.openTimeEpochMs
        while (from < end) {
            val page = when (val got = bars(HistoryRequest(instrument, Timeframe.M1, limit = LiveSources.MAX_LIMIT, sinceEpochMs = from, asOfEpochMs = end))) {
                is ProviderResult.Failure -> return got
                is ProviderResult.Success -> got.value.closed
            }
            if (page.isEmpty()) break
            out += page
            from = page.last().openTimeEpochMs + 60_000L
        }
        return ProviderResult.Success(out)
    }

    /** The last [count] finished bars at [asOfMs], or now, oldest first. */
    fun lastBars(instrument: Instrument, timeframe: Timeframe, count: Int, asOfMs: Long? = null): ProviderResult<List<Candle>> {
        if (clockOffsetMs == null) (syncClock() as? ProviderResult.Failure)?.let { return it }
        // One more, because the newest one can still be running.
        return when (val got = bars(HistoryRequest(instrument, timeframe, limit = (count + 1).coerceAtMost(LiveSources.MAX_LIMIT), asOfEpochMs = asOfMs))) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> ProviderResult.Success(got.value.closed.takeLast(count))
        }
    }
}

/** What the app may say about a live instrument. The source follows from the ID, so nothing else has to be stored. */
object LiveSources {
    /** Both sources give at most this many bars for one request. */
    const val MAX_LIMIT = 1_000
    const val TOO_MANY_BARS = "TOO_MANY_BARS"

    fun isJForex(instrument: Instrument): Boolean = instrument.id.value.startsWith(JForexBridgeSource.PREFIX)

    fun identity(instrument: Instrument): FeedIdentity = if (isJForex(instrument)) JForexBridgeSource.IDENTITY else BinanceSpotProvider.IDENTITY

    /** What a trade is assumed to cost. Not observed fills. */
    fun assumedCosts(instrument: Instrument): ExecutionCosts =
        if (isJForex(instrument)) JForexBridgeSource.assumedCosts(instrument) else BinanceSpotProvider.assumedCosts(instrument)

    fun contract(instrument: Instrument): MarketContract =
        if (isJForex(instrument)) JForexBridgeSource.contract(instrument) else BinanceSpotProvider.contract(instrument)

    /** The assumed fee of a feed in percent of the traded value, or zero for a feed without a known one. */
    fun assumedFeePct(feedId: String?): Double = when (feedId) {
        BinanceSpotProvider.FEED_ID -> BinanceSpotProvider.ASSUMED_FEE_PCT
        JForexBridgeSource.FEED_ID -> JForexBridgeSource.ASSUMED_FEE_PCT
        else -> 0.0
    }
}
