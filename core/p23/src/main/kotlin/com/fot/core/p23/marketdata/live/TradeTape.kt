package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.BigTradeEngine
import com.fot.core.p23.quant.BigTradeRequest
import com.fot.core.p23.quant.BigTradeResult
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.DomAnalytics
import com.fot.core.p23.quant.DomAnalyticsEngine
import com.fot.core.p23.quant.DomConfig
import com.fot.core.p23.quant.FootprintEngine
import com.fot.core.p23.quant.FootprintResult
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.HeatmapConfig
import com.fot.core.p23.quant.LiquidityHeatmapEngine
import com.fot.core.p23.quant.LiquidityHeatmapResult
import com.fot.core.p23.quant.OrderFlowAnalytics
import com.fot.core.p23.quant.OrderFlowReport
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.ProfileWindowSpec
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.TimeSalesFeed
import com.fot.core.p23.quant.TimeSalesResult
import com.fot.core.p23.quant.TradeEvent
import com.fot.core.p23.quant.VolumeProfile
import com.fot.core.p23.quant.VolumeProfileEngine
import com.fot.core.p23.quant.WindowKind
import com.fot.core.p23.quant.quantTimeframeFor
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.ceil

/** What the single trades and the order book of one live market showed at [asOfMs]. */
class TradeFlow internal constructor(
    val instrument: Instrument,
    /** The timeframe of the bars in [footprint]. It is shorter than the one of the chart when a bar of the chart holds too many trades. */
    val timeframe: Timeframe,
    /** Every trade from here on is counted. */
    val sinceMs: Long,
    val asOfMs: Long,
    val trades: Int,
    /** Finished bars only, and only bars whose trades are all known. */
    val footprint: FootprintResult,
    val orderFlow: OrderFlowReport,
    /** How much was traded at every price since [sinceMs]. */
    val profile: VolumeProfile,
    val bigTrade: BigTradeResult,
    val timeSales: TimeSalesResult,
    val dom: DomAnalytics,
    val heatmap: LiquidityHeatmapResult,
) {
    companion object {
        /** `PHASE04_TRADES_AND_BOOK.md` has the numbers. */
        const val PREDICTION_TEST = "On real trades from 2023 and 2024 the price followed stacked imbalances, strong delta, big trades and absorption no more often than chance."
    }
}

private fun tickOf(instrument: Instrument): BigDecimal = BigDecimal.valueOf(instrument.tickSize).stripTrailingZeros()

private fun readBook(book: BookSnapshot?, instrument: Instrument, now: Long): DomAnalytics =
    DomAnalyticsEngine.analyze(book, DomConfig(tickSize = tickOf(instrument), maxStalenessMs = TradeTape.BOOK_FRESH_MS), now)

/** The spread and the depth of [instrument] now, with one request. */
fun BinanceSpotProvider.depth(instrument: Instrument): ProviderResult<DomAnalytics> = when (val got = book(instrument)) {
    is ProviderResult.Failure -> got
    is ProviderResult.Success -> ProviderResult.Success(readBook(got.value, instrument, exchangeNowMs()))
}

/**
 * Keeps the newest trades and order books of one live market (Phase 04) and lets the order-flow engines read
 * them. The first [step] loads whole bars back in time, later ones only what is new. After a long pause it starts
 * again, so the trades never have a hole. The number of trades, books and requests is bounded.
 *
 * Not thread-safe, and every [step] waits for the exchange.
 */
class TradeTape(private val provider: BinanceSpotProvider, val instrument: Instrument, val wanted: Timeframe) {
    private val trades = ArrayDeque<TradeEvent>()
    private val books = ArrayDeque<BookSnapshot>()
    private var sinceMs = 0L
    private val tick = tickOf(instrument)
    private var rowTicks: Int? = null
    var timeframe: Timeframe = wanted
        private set

    fun step(): ProviderResult<TradeFlow> {
        if (provider.clockOffsetMs == null) (provider.syncClock() as? ProviderResult.Failure)?.let { return it }
        val known = trades.lastOrNull()
        val failure = if (known == null) start() else follow(known.sequence!!)
        if (failure != null) return failure
        when (val got = provider.book(instrument)) {
            is ProviderResult.Failure -> return got
            is ProviderResult.Success -> {
                books.addLast(got.value)
                while (books.size > MAX_BOOKS) books.removeFirst()
            }
        }
        return ProviderResult.Success(read(provider.exchangeNowMs()))
    }

    private fun start(): ProviderResult.Failure? {
        trades.clear(); books.clear(); rowTicks = null
        val newest = when (val got = provider.trades(instrument)) {
            is ProviderResult.Failure -> return got
            is ProviderResult.Success -> got.value
        }
        if (newest.isEmpty()) return ProviderResult.Failure("NO_TRADES", "The exchange has no trades of ${instrument.symbol}.")
        val now = provider.exchangeNowMs()
        val perMinute = newest.size * 60_000.0 / (now - newest.first().timestampMs).coerceAtLeast(1_000L)
        // The longest timeframe, up to the one of the chart, that gives a few whole bars.
        val fitting = Timeframe.entries.filter { it.minutes <= wanted.minutes }.sortedByDescending { it.minutes }
        timeframe = fitting.firstOrNull { it.minutes * perMinute * MIN_BARS <= START_TRADES } ?: fitting.last()
        val barMs = timeframe.minutes * 60_000L
        val bars = (START_TRADES / (timeframe.minutes * perMinute)).toInt().coerceIn(0, MAX_BARS)
        val from = if (bars == 0) now - (START_TRADES / perMinute * 60_000).toLong() else Math.floorDiv(now, barMs) * barMs - bars * barMs
        sinceMs = from
        if (newest.first().timestampMs < from) {
            trades += newest.filter { it.timestampMs >= from }
            return null
        }
        val first = when (val got = provider.trades(instrument, sinceMs = from)) {
            is ProviderResult.Failure -> return got
            is ProviderResult.Success -> got.value
        }
        trades += first
        return if (first.size < BinanceSpotProvider.MAX_LIMIT) null else load(first.last().sequence!!, START_PAGES)
    }

    private fun follow(last: Long): ProviderResult.Failure? {
        val failure = load(last, FOLLOW_PAGES) ?: return null
        return if (failure.code == BEHIND) start() else failure
    }

    /** Every trade after the number [last]. */
    private fun load(last: Long, pages: Int): ProviderResult.Failure? {
        var from = last + 1
        repeat(pages) {
            val page = when (val got = provider.trades(instrument, fromId = from)) {
                is ProviderResult.Failure -> return got
                is ProviderResult.Success -> got.value
            }
            trades += page
            trim()
            if (page.size < BinanceSpotProvider.MAX_LIMIT) return null
            from = page.last().sequence!! + 1
        }
        trades.clear()
        return ProviderResult.Failure(BEHIND, "${instrument.symbol} trades faster than this phone can load. Try again later.", isTransient = true)
    }

    /** Forgets the oldest bars as a whole, so every bar that stays has all its trades. */
    private fun trim() {
        val barMs = timeframe.minutes * 60_000L
        while (trades.isNotEmpty() && (trades.size > MAX_TRADES || trades.last().timestampMs - sinceMs > (MAX_BARS + 1) * barMs)) {
            sinceMs = (Math.floorDiv(sinceMs, barMs) + 1) * barMs
            while (trades.isNotEmpty() && trades.first().timestampMs < sinceMs) trades.removeFirst()
        }
    }

    internal fun held(): List<TradeEvent> = trades.toList()

    internal fun read(now: Long): TradeFlow {
        val barMs = timeframe.minutes * 60_000L
        val all = trades.toList()
        // The first bar counts only when its start is known, and the running bar can still change.
        val firstWhole = Math.floorDiv(sinceMs + barMs - 1, barMs) * barMs
        val end = Math.floorDiv(now - BinanceSpotProvider.SETTLE_MS, barMs) * barMs
        val whole = all.filter { it.timestampMs in firstWhole until end }
        val rows = rowTicks ?: rowTicks(whole.ifEmpty { all }, barMs).also { if (whole.isNotEmpty()) rowTicks = it }
        val quant = quantTimeframeFor(timeframe)
        val base = FootprintSettingsLibrary.forMarket(QuantMarketType.CRYPTO, tick, VENUE_NOTE)
        val footprint = FootprintEngine.compute(whole, base.copy(rowTicks = rows), quant, asOfMs = maxOf(end - 1, 0L))
        val big = BigTradeEngine.compute(BigTradeRequest(instrument.symbol, VENUE_NOTE, QuantMarketType.CRYPTO, "24 hours", quant, trades = all, clusterGapMs = CLUSTER_GAP_MS, asOfMs = now))
        val feed = TimeSalesFeed(maxRows = SHOWN_TRADES)
        feed.setBigTradeIds(big.events.mapTo(HashSet()) { "${it.providerId}|${it.venue}|${it.tradeId}" })
        return TradeFlow(
            instrument, timeframe, if (whole.isEmpty()) sinceMs else firstWhole, now, all.size, footprint,
            OrderFlowAnalytics.analyze(footprint, trades = whole),
            VolumeProfileEngine.referenceProfileForWindow(emptyList(), all, ProfileWindowSpec("trades-$sinceMs", "Single trades", WindowKind.FIXED_RANGE, sinceMs, now + 1), instrument.symbol,
                ProfileConfig(bucketTicks = rows), now + 1, priceIncrement = tick),
            big, feed.ingest(all.takeLast(SHOWN_TRADES), now),
            readBook(books.lastOrNull(), instrument, now),
            LiquidityHeatmapEngine.build(books.toList(), all, HeatmapConfig(tickSize = tick)),
        )
    }

    /** Price steps for about [ROWS] rows in a usual bar: 1, 2 or 5 times a power of ten. */
    private fun rowTicks(from: List<TradeEvent>, barMs: Long): Int {
        val ranges = from.groupBy { Math.floorDiv(it.timestampMs, barMs) }.values.map { bar -> bar.maxOf { it.price }.subtract(bar.minOf { it.price }) }.sorted()
        val usual = ranges.getOrNull(ranges.size / 2) ?: return 1
        val needed = ceil(usual.divide(tick, 6, RoundingMode.HALF_UP).toDouble() / ROWS)
        var step = 1L
        while (true) {
            for (m in longArrayOf(1, 2, 5)) if (step * m >= needed) return (step * m).toInt()
            step *= 10
        }
    }

    companion object {
        const val START_TRADES = 20_000
        const val MAX_TRADES = 40_000
        const val MAX_BARS = 60
        const val MIN_BARS = 6
        const val MAX_BOOKS = 60
        const val SHOWN_TRADES = 300
        /** A book older than this is not shown as the current one. */
        const val BOOK_FRESH_MS = 15_000L
        /** Big trades of one side that follow each other this closely count as one group. */
        private const val CLUSTER_GAP_MS = 5_000L
        private const val START_PAGES = 60
        private const val FOLLOW_PAGES = 10
        private const val ROWS = 24
        private const val BEHIND = "BEHIND"
        private const val VENUE_NOTE = "Binance spot"
    }
}
