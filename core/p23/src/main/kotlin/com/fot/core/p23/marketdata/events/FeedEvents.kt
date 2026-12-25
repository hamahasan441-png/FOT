package com.fot.core.p23.marketdata.events

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.TradeClassificationMethod
import java.math.BigDecimal

/** What is known to be special about one event. No flag means that nothing was found. */
enum class FeedFlag(val label: String) {
    SYNTHETIC("Made data, not a market"),
    ESTIMATED_SIDE("The side that took the price is estimated"),
    /** Its time is before the time of an event that came earlier. */
    OUT_OF_ORDER("Came out of order"),
    GAP_BEFORE("Events before this one are missing"),
    CLOCK_SKEW("Its time is ahead of the clock"),
    INVALID("Its values are impossible"),
}

/** Where an event comes from and when it could be known. Times are milliseconds since 1970, UTC. */
data class EventHead(
    val source: String,
    val venue: String,
    val instrumentId: String,
    /** When it happened at the source. */
    val eventMs: Long,
    /** When this phone had it. No decision may use the event before this time. */
    val receivedMs: Long,
    /** The number that the source gives, or null when it gives none. */
    val sequence: Long? = null,
    val provenance: DataProvenance,
    val flags: Set<FeedFlag> = emptySet(),
) {
    val usable: Boolean get() = FeedFlag.INVALID !in flags
}

/** The ten kinds of events that every source is turned into. A value that the source does not state is null. */
sealed interface FeedEvent {
    val head: EventHead
    fun with(head: EventHead): FeedEvent
}

data class Quote(override val head: EventHead, val bid: BigDecimal, val ask: BigDecimal, val bidSize: BigDecimal? = null, val askSize: BigDecimal? = null) : FeedEvent {
    val spread: BigDecimal get() = ask - bid
    override fun with(head: EventHead) = copy(head = head)
}

data class Trade(override val head: EventHead, val id: String, val price: BigDecimal, val size: BigDecimal, val taker: AggressorSide, val method: TradeClassificationMethod) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

/** The best levels of both sides, best first. [EventHead.sequence] is the last update that it holds. */
data class DepthSnapshot(override val head: EventHead, val bids: List<BookLevel>, val asks: List<BookLevel>) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

/** New totals for some prices; size 0 takes a price out. It holds the updates from [firstSequence] to [EventHead.sequence]. */
data class DepthUpdate(override val head: EventHead, val firstSequence: Long, val bids: List<BookLevel>, val asks: List<BookLevel>) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

/** [EventHead.eventMs] is the end of a [closed] bar. An open bar can still change and is for the display only. */
data class CandleEvent(override val head: EventHead, val timeframe: Timeframe, val candle: Candle, val closed: Boolean) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

/** How the clients of one broker or site stand. [publishedMs] is when the source had made the numbers public. */
data class SentimentSnapshot(
    override val head: EventHead,
    val publishedMs: Long,
    val longPct: Double,
    val shortPct: Double,
    val longLots: Double? = null,
    val shortLots: Double? = null,
    val positions: Long? = null,
) : FeedEvent {
    /** From when on a decision may use it. */
    val knownMs: Long get() = maxOf(publishedMs, head.receivedMs)
    override fun with(head: EventHead) = copy(head = head)
}

data class InstrumentMetadata(override val head: EventHead, val contract: ContractSpec) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

data class ConnectionStatus(override val head: EventHead, val state: ProviderConnectionState, val reason: String) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

/** The state of one account. [demo] is null when the broker does not say it, and then nothing may trade on it. */
data class AccountSnapshot(
    override val head: EventHead,
    val accountId: String,
    val demo: Boolean?,
    val currency: String,
    val balance: BigDecimal?,
    val equity: BigDecimal?,
    val usedMargin: BigDecimal? = null,
) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

enum class BrokerOrderState(val final: Boolean = false) {
    /** Sent, and no answer yet. It may or may not be at the broker. */
    UNCERTAIN, ACCEPTED, PARTLY_FILLED, FILLED(true), CANCELLED(true), REJECTED(true)
}

data class OrderUpdate(
    override val head: EventHead,
    /** The number that this app gave the order before it was sent. */
    val clientOrderId: String,
    val brokerOrderId: String?,
    val state: BrokerOrderState,
    val filled: BigDecimal,
    val averagePrice: BigDecimal?,
    val reason: String = "",
) : FeedEvent {
    override fun with(head: EventHead) = copy(head = head)
}

/** Finds values that cannot be. An event is never repaired; it only gets the flag. */
object FeedChecks {
    fun check(e: FeedEvent, skewMs: Long = 5_000L): FeedEvent {
        val bad = when (e) {
            is Quote -> e.bid.signum() <= 0 || e.ask < e.bid || (e.bidSize?.signum() ?: 0) < 0 || (e.askSize?.signum() ?: 0) < 0
            is Trade -> e.price.signum() <= 0 || e.size.signum() <= 0
            is DepthSnapshot -> e.bids.isEmpty() && e.asks.isEmpty() || !falls(e.bids) || !falls(e.asks.asReversed()) ||
                e.bids.isNotEmpty() && e.asks.isNotEmpty() && e.bids.first().price >= e.asks.first().price
            is DepthUpdate -> e.head.sequence == null || e.firstSequence > e.head.sequence!!
            is CandleEvent -> with(e.candle) { listOf(open, high, low, close, volume).any { !it.isFinite() } || low <= 0.0 || high < maxOf(open, close) || low > minOf(open, close) || volume < 0.0 }
            is SentimentSnapshot -> !e.longPct.isFinite() || !e.shortPct.isFinite() || e.longPct < 0.0 || e.shortPct < 0.0 || kotlin.math.abs(e.longPct + e.shortPct - 100.0) > 1.5
            is InstrumentMetadata -> e.contract.problems().isNotEmpty()
            is ConnectionStatus -> false
            is AccountSnapshot -> e.accountId.isBlank() || e.currency.isBlank()
            is OrderUpdate -> e.clientOrderId.isBlank() || e.filled.signum() < 0
        } || e.head.eventMs <= 0L || e.head.instrumentId.isBlank() && e !is ConnectionStatus && e !is AccountSnapshot
        val flags = buildSet {
            addAll(e.head.flags)
            if (bad) add(FeedFlag.INVALID)
            if (e.head.eventMs - e.head.receivedMs > skewMs) add(FeedFlag.CLOCK_SKEW)
        }
        return if (flags == e.head.flags) e else e.with(e.head.copy(flags = flags))
    }

    private fun falls(levels: List<BookLevel>) = levels.zipWithNext().all { (a, b) -> a.price > b.price }
}
