package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Instrument
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.marketdata.events.ConnectionStatus
import com.fot.core.p23.marketdata.events.DepthSnapshot
import com.fot.core.p23.marketdata.events.DepthUpdate
import com.fot.core.p23.marketdata.events.FeedFlag
import com.fot.core.p23.marketdata.events.FeedGate
import com.fot.core.p23.marketdata.events.Trade
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.TradeEvent
import java.io.Closeable
import java.math.BigDecimal

/**
 * Reads the [stream] of one market for a [TradeTape]: trades without a hole, and the book from a snapshot and its
 * changes. Whenever it cannot prove that nothing is missing it says so, and the tape asks the exchange as before.
 * Not thread-safe.
 */
internal class StreamReader(private val instrument: Instrument, private val provider: BinanceSpotProvider, private val stream: BinanceStream, tick: BigDecimal, private val nowMs: () -> Long) : Closeable {
    private val gate = FeedGate(holdMs = 0L)
    private val trades = ArrayList<TradeEvent>()
    /** Without the lot size of the market the changes cannot be added up exactly. */
    private val book = instrument.lot?.let { LiveBook(instrument.symbol, BinanceSpotProvider.VENUE, BinanceSpotProvider.FEED_ID, tick, BigDecimal.valueOf(it.step)) }
    private var hole = false
    /** The exchange was asked for the trades after this connection was open. */
    private var bridged = false

    /** The exchange had sent everything up to this time of its own clock. */
    var knownUntilMs = 0L; private set
    val bookHoles: Int get() = book?.holes ?: 0

    val connected: Boolean get() = stream.state == ProviderConnectionState.CONNECTED
    private val healthy: Boolean get() = connected && nowMs() - stream.lastEventMs in -SILENT_MS..SILENT_MS

    /** Takes everything that came since the last call. */
    fun listen() {
        for (e in stream.drain()) when (e) {
            is ConnectionStatus -> { gate.restart(); book?.lost(); trades.clear(); hole = false; bridged = false }
            is Trade -> for (t in gate.offer(e, nowMs())) {
                if (FeedFlag.GAP_BEFORE in t.head.flags || !t.head.usable) hole = true
                if (t.head.usable) trades += provider.trade(t as Trade)
                knownUntilMs = maxOf(knownUntilMs, t.head.eventMs)
            }
            is DepthUpdate -> if (e.head.usable) { book?.update(e); knownUntilMs = maxOf(knownUntilMs, e.head.eventMs) }
            else -> Unit
        }
    }

    /** Every trade after the number [last], or null when one can be missing. */
    fun after(last: Long): List<TradeEvent>? {
        val fresh = trades.filter { it.sequence!! > last }
        val broken = hole
        trades.clear()
        hole = false
        if (!healthy) return null
        if (broken || !bridged) return null
        return fresh.takeIf { f -> f.withIndex().all { (i, t) -> t.sequence == last + 1 + i } }
    }

    /** The exchange gave every trade until now, so the stream goes on from there. */
    fun asked() { bridged = true }

    /** The book of now, or null when it is not certain. */
    fun book(): BookSnapshot? {
        val b = book ?: return null
        if (!healthy) return null
        if (b.needsSnapshot) (provider.book(instrument, SNAPSHOT_LEVELS) as? ProviderResult.Success)?.value?.let { s ->
            b.snapshot(DepthSnapshot(BinanceMessages.head(instrument, s.timestampMs, nowMs(), s.sequence), s.bids, s.asks))
        }
        return b.read(BinanceSpotProvider.BOOK_LEVELS, provider.bookSource())
    }

    override fun close() = stream.close()

    private companion object {
        /** The exchange sends changes of the book ten times in a second, so a silence means a dead line. */
        const val SILENT_MS = 10_000L
        /** Deeper than what is shown, because levels outside of the snapshot are not known until they change. */
        const val SNAPSHOT_LEVELS = 1_000
    }
}
