package com.fot.core.autonomous.event

import com.fot.core.autonomous.execution.BarRules
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

/** Candles as events. The sequence is the index of the candle, and a bar is known when it ends. */
fun List<Candle>.asBarTicks(timeframe: Timeframe, spec: InstrumentSpec): Sequence<BarTick> = asSequence().mapIndexed { i, c ->
    BarTick(c.openTimeEpochMs * 1000, (c.openTimeEpochMs + timeframe.minutes * 60_000L) * 1000, i.toLong(),
        spec.ticks(c.open), spec.ticks(c.high), spec.ticks(c.low), spec.ticks(c.close), spec.lots(c.volume))
}

/**
 * The funding that the bars of a perpetual state, for whoever holds a position when a bar ends. What was paid inside a
 * bar is taken there too, because the bar does not say whether a position that ended in it had paid before.
 */
fun List<Candle>.asFundingTicks(timeframe: Timeframe, spec: InstrumentSpec): Sequence<FundingTick> = asSequence().withIndex().filter { (_, c) -> c.futures?.funded == true }.map { (i, c) ->
    val rate = (c.futures?.fundingInside ?: 0.0) + (c.futures?.fundingAtClose ?: 0.0)
    FundingTick((c.openTimeEpochMs + timeframe.minutes * 60_000L) * 1000, i.toLong(), rate * 100, spec.ticks(c.close))
}

/** Several time-ordered sources as one. At the same time the source that is named first comes first. */
fun merged(vararg sources: Iterator<MarketEvent>): Iterator<MarketEvent> = iterator {
    val heads = Array(sources.size) { i -> if (sources[i].hasNext()) sources[i].next() else null }
    while (true) {
        var first = -1
        for (i in heads.indices) heads[i]?.let { if (first < 0 || it.eventUs < heads[first]!!.eventUs) first = i }
        if (first < 0) return@iterator
        yield(heads[first]!!)
        heads[first] = if (sources[first].hasNext()) sources[first].next() else null
    }
}

/**
 * Trades the signals of an existing strategy with real order steps. It decides when a bar ends, as the candle
 * engine does. One thing differs: a real order needs its amount before the fill price is known, so the amount
 * comes from the last close, while the candle engine takes it from the fill price. For ATR stops both are equal.
 */
class SignalStrategy(
    private val strategy: StrategyDefinition,
    private val signals: List<StrategySignal>,
    /** ATR by period over the same candles. */
    private val atr: (Int) -> List<Double?>,
    private val startEquity: Double,
    private val riskPct: Double,
    private val from: Int = 0,
    private val until: Int = signals.lastIndex,
    private val management: PositionManagement = PositionManagement(),
    /** The candles of the signals, which a stop behind the structure reads. */
    private val candles: List<Candle> = emptyList(),
) : EventStrategy {
    private var entry: Order? = null
    private var exit: Order? = null
    private var number = 0
    private var bars = 0
    private var breakeven = false

    init {
        require(startEquity.isFinite() && startEquity > 0.0 && riskPct.isFinite() && riskPct > 0.0 && riskPct <= 100.0) { "Equity and risk must be positive." }
        require(management.partialExitAtR == null) { "Planned partial exits exist in the candle engine only." }
    }

    override fun onMarket(e: MarketEvent, desk: Desk) {
        if (e !is BarTick) return
        val i = e.sequence.toInt()
        if (i !in from..until) return
        val signal = signals.getOrNull(i) ?: return
        val position = desk.position.lots
        if (position == 0L) {
            bars = 0; breakeven = false
            if (entry?.status?.finished != false && i < until) enter(signal, i, e, desk)
            return
        }
        bars++
        protect(e, i, desk)
        val long = position > 0
        if (exit?.status?.finished == false || i >= until) return
        val why = when {
            if (long) signal.invalidationLong else signal.invalidationShort -> "INVALIDATION"
            if (long) signal.exitLong else signal.exitShort -> "EXIT_SIGNAL"
            management.maxBarsInTrade?.let { bars >= it } == true -> "TIME_EXIT"
            else -> return
        }
        exit = desk.submit(OrderRequest("x${++number}", if (long) Side.SELL else Side.BUY, OrderType.MARKET, Math.abs(position), reduceOnly = true, tag = why))
    }

    private fun enter(s: StrategySignal, i: Int, e: BarTick, desk: Desk) {
        if (s.longEntry == s.shortEntry) return
        val side = if (s.longEntry) Side.BUY else Side.SELL
        val tick = desk.spec.price(1)
        fun distance(multiple: Double, period: Int) = atr(period).getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 }?.let { it * multiple }
        val stopRule = strategy.stopRule
        val stop = when (stopRule) {
            is StopRule.AtrMultiple -> distance(stopRule.multiplier, stopRule.atrPeriod)
            is StopRule.Percent -> desk.spec.price(e.close) * stopRule.percent / 100.0
            is StopRule.Structure -> distance(1.0, stopRule.atrPeriod)?.let { range ->
                BarRules.structure(stopRule, if (side == Side.BUY) Direction.LONG else Direction.SHORT, i, candles, range)?.let { Math.abs(candles[i].close - it) }
            }
        } ?: return
        val targetRule = strategy.targetRule
        val targetTicks = if (targetRule is TargetRule.AtrMultiple) (distance(targetRule.multiplier, targetRule.atrPeriod) ?: return) / tick else null
        val equity = startEquity + desk.result
        val lots = if (equity > 0.0) desk.spec.wholeLots(equity * riskPct / 100.0 / stop) else 0L
        if (lots <= 0 || stop >= desk.spec.price(e.close)) return
        entry = desk.submit(OrderRequest("e${++number}", side, OrderType.MARKET, lots, tag = "ENTRY", bracket = Bracket(
            stopTicks = if (stopRule is StopRule.AtrMultiple) stop / tick else null,
            stopPct = (stopRule as? StopRule.Percent)?.percent,
            targetTicks = targetTicks,
            targetPct = (targetRule as? TargetRule.Percent)?.percent,
            targetR = (targetRule as? TargetRule.RiskReward)?.multiple,
            stopAt = if (stopRule is StopRule.Structure) Math.round(e.close - side.sign * stop / tick) else null,
            leastTicks = if (stopRule is StopRule.Structure) (distance(stopRule.nearest, stopRule.atrPeriod) ?: return) / tick else null,
        )))
    }

    /** Moves the stop after the bar, so a new stop works from the next bar on. */
    private fun protect(e: BarTick, i: Int, desk: Desk) {
        if (management.breakevenAtR == null && management.trailingStopAtrMultiple == null) return
        val id = (entry ?: return).id
        val stop = desk.order(id + Exchange.STOP)?.takeUnless { it.status.finished } ?: return
        val sign = entry!!.side.sign
        val average = desk.position.averageTicks
        var price = stop.trigger!!.toDouble()
        val risk = Math.abs(average - stop.request.trigger!!)
        if (management.breakevenAtR != null && !breakeven && sign * ((if (sign > 0) e.high else e.low) - average) >= management.breakevenAtR * risk) {
            breakeven = true
            if (sign * (average - price) > 0) price = average
        }
        management.trailingStopAtrMultiple?.let { m ->
            val a = atr(management.trailingStopAtrPeriod).getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 } ?: return@let
            val wanted = e.close - sign * m * a / desk.spec.price(1)
            if (sign * (wanted - price) > 0) price = wanted
        }
        val ticks = Math.round(price)
        if (ticks != stop.trigger) desk.change(stop.id, trigger = ticks)
    }
}

/** From flat to flat: what one position did, after [fees] and [funding]. */
class RoundTrip(val side: Side, val lots: Long, val entryUs: Long, val entryTicks: Double, val exitUs: Long, val exitTicks: Double, val why: String, val fees: Double, val funding: Double, val result: Double)

/** Funding is booked only while a position is open, so every payment until an exit belongs to the position that ends there. */
fun roundTrips(fills: List<EventFill>, spec: InstrumentSpec, funding: List<FundingPaid> = emptyList()): List<RoundTrip> {
    val payments = ArrayDeque(funding)
    val trips = ArrayList<RoundTrip>()
    var book = PositionBook(spec)
    var side = Side.BUY
    var start = 0L
    var inLots = 0L; var inValue = 0.0; var outValue = 0.0
    for (x in fills) {
        val f = x.fill
        if (book.lots == 0L) { side = x.side; start = f.atUs; inLots = 0; inValue = 0.0; outValue = 0.0 }
        // A fill that turns the position closes one trip and opens the next.
        val closing = if (x.side == side) 0L else minOf(f.lots, Math.abs(book.lots))
        val opening = f.lots - closing
        if (closing > 0) {
            book.fill(x.side, f.ticks, closing, f.fee * closing / f.lots)
            outValue += f.ticks.toDouble() * closing
            if (book.lots == 0L) {
                while (payments.firstOrNull()?.let { it.atUs <= f.atUs } == true) book.paid(payments.removeFirst().amount)
                trips += RoundTrip(side, inLots, start, inValue / inLots, f.atUs, outValue / inLots, x.tag, book.fees, book.funding, book.result(0))
                book = PositionBook(spec)
                side = x.side; start = f.atUs; inLots = 0; inValue = 0.0; outValue = 0.0
            }
        }
        if (opening > 0) {
            book.fill(x.side, f.ticks, opening, f.fee * opening / f.lots)
            inLots += opening; inValue += f.ticks.toDouble() * opening
        }
    }
    return trips
}
