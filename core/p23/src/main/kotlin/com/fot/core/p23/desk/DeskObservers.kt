package com.fot.core.p23.desk

import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Timeframe
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.model.StrategyDefinition

/** Simple well-known rules on the markets of the desk. A contender that is no better than these has found nothing. */
object DeskObservers {
    val MARKETS = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT", "PAXGUSDT")

    class Observer(val rule: StrategyDefinition, val symbol: String, val timeframe: Timeframe)

    private val trend = ResearchStrategyFactory.baseTrend()
    private val breakout = StrategyCatalog.byId("breakout.donchian_breakout")!!
    private val reversion = StrategyCatalog.byId("meanrev.bollinger_reversion")!!

    /**
     * In the order in which free slots are filled: the trend rule on every market, then a second rule for each. On
     * bars of 15 minutes a target must be far enough to pay the fee, so the calm markets get the longer bars.
     */
    val ALL: List<Observer> = MARKETS.map { Observer(trend, it, Timeframe.H1) } + listOf(
        Observer(breakout, "BTCUSDT", Timeframe.H4), Observer(reversion, "ETHUSDT", Timeframe.M15), Observer(reversion, "SOLUSDT", Timeframe.M15),
        Observer(reversion, "XRPUSDT", Timeframe.M15), Observer(breakout, "PAXGUSDT", Timeframe.H4),
    )

    /** The observer that makes room for a contender on [symbol]: the trend rule stays longest, because every rule is compared with it, and that of the same market goes last. */
    fun leaves(slots: List<DeskSlot>, symbol: String): DeskSlot? =
        slots.filter { it.kind == SlotKind.OBSERVER }.minByOrNull { if (it.strategy.id != trend.id) 0 else if (it.series.instrument.symbol != symbol) 1 else 2 }

    /** The observers that are not on the desk yet. */
    fun missing(slots: List<DeskSlot>): List<Observer> =
        ALL.filter { o -> slots.none { it.series.instrument.symbol == o.symbol && it.series.timeframe == o.timeframe && it.strategy.id == o.rule.id } }
}
