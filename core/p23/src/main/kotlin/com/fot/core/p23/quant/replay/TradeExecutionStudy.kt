package com.fot.core.p23.quant.replay

import com.fot.core.autonomous.event.Assumptions
import com.fot.core.autonomous.event.EventEngine
import com.fot.core.autonomous.event.EventRunResult
import com.fot.core.autonomous.event.Fidelity
import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.MarketEvent
import com.fot.core.autonomous.event.RiskLimits
import com.fot.core.autonomous.event.RoundTrip
import com.fot.core.autonomous.event.SignalStrategy
import com.fot.core.autonomous.event.asBarTicks
import com.fot.core.autonomous.event.asFundingTicks
import com.fot.core.autonomous.event.merged
import com.fot.core.autonomous.event.roundTrips
import com.fot.core.autonomous.execution.DslSignalModel
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Direction
import com.fot.core.strategy.model.StrategyDefinition

/**
 * The same signals filled twice: by the candle engine with its assumed costs, and by the event engine. With real
 * trades the difference shows what the candle backtest assumed wrongly. It says nothing about future results.
 */
class TradeExecutionStudy(
    val candle: List<SimulatedTrade>,
    val event: List<RoundTrip>,
    val run: EventRunResult,
    /** Entries that both engines filled for the same signal: how much worse the event engine bought or sold, in percent of the price. */
    val entryGapPct: List<Double>,
    /** The same for the exits of trades that ended for the same reason. */
    val exitGapPct: List<Double>,
    val otherExits: Int,
) {
    val candleNet: Double get() = candle.sumOf { it.netPnl }
    val eventNet: Double get() = event.sumOf { it.result }

    companion object {
        const val EQUITY = 100_000.0

        /**
         * [trades] holds the trades or the quotes that decide the fills, and is null for a run on bars only. The strategy
         * decides from bar [from] on; [trades] must start before that bar ends. Costs that they show themselves must not
         * be assumed again in [assumptions].
         */
        fun run(strategy: StrategyDefinition, series: MarketSeries, spec: InstrumentSpec, assumptions: Assumptions, costs: ExecutionCosts, trades: Iterator<MarketEvent>? = null,
                from: Int = 50, signals: List<StrategySignal> = DslSignalModel(strategy).signals(series.candles),
                management: PositionManagement = PositionManagement(), cancelled: () -> Boolean = { false }): TradeExecutionStudy {
            require((trades == null) == (assumptions.fidelity == Fidelity.BARS)) { "Trades and the chosen fidelity do not fit." }
            val bars = series.candles
            val old = SharedExecutionEngine(strategy, bars, series.symbol, series.timeframe.label, ExecutionConfig(initialEquity = EQUITY, costs = costs, positionManagement = management, startIndex = from, warmUpBars = from,
                forceCloseAtEnd = false, strategyId = strategy.id, strategyVersion = strategy.version), series.timeframe, signals).run()
            check(old.status == ExecutionStatus.OK) { old.errors.joinToString("; ") }
            val atr = HashMap<Int, List<Double?>>()
            fun atr(period: Int) = atr.getOrPut(period) { IndicatorRegistry.compute("atr", IndicatorInput(candles = bars, params = mapOf("period" to period.toDouble())))?.output("atr") ?: List(bars.size) { null } }
            val barTicks = bars.asBarTicks(series.timeframe, spec).iterator()
            val funding = bars.asFundingTicks(series.timeframe, spec).iterator()
            val lots = Long.MAX_VALUE / 4
            val new = EventEngine(spec, assumptions, RiskLimits(lots, lots)).run(if (trades == null) merged(barTicks, funding) else merged(trades, barTicks, funding),
                SignalStrategy(strategy, signals, ::atr, EQUITY, strategy.riskRequirements.maxRiskPerTradePercent, from = from, management = management, candles = bars), cancelled)
            new.problem?.let { error(it) }
            val trips = roundTrips(new.fills, spec, new.funding)
            // An entry belongs to the bar in which it was filled.
            val step = series.timeframe.minutes * 60_000L
            val byBar = trips.associateBy { Math.floorDiv(it.entryUs / 1000, step) * step to (it.side.sign > 0) }
            val entries = ArrayList<Double>()
            val exits = ArrayList<Double>()
            var other = 0
            for (t in old.trades) {
                val long = t.direction == Direction.LONG
                val x = byBar[t.entryTimeMs to long] ?: continue
                val sign = if (long) 1 else -1
                fun price(ticks: Double) = ticks * spec.tickSize.toDouble()
                entries += sign * (price(x.entryTicks) / t.entryPrice - 1) * 100
                if (REASONS[t.exitReason] ?: t.exitReason == x.why) exits += -sign * (price(x.exitTicks) / t.exitPrice - 1) * 100 else other++
            }
            return TradeExecutionStudy(old.trades, trips, new, entries, exits, other)
        }

        private val REASONS = mapOf("STOP_LOSS" to "STOP", "TAKE_PROFIT" to "TARGET")
    }
}
