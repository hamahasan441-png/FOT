package com.fot.core.p23.omega.found

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Direction
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.factor.eligibleOpen
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StrategyDefinition

/** One time an engine took a side, and what the price did after it. */
class FoundCase(val bar: Int, val side: Direction, /** The move of the next bars in percent. */ val movePct: Double) {
    /** The move to its side, without what the market does on average anyway. */
    fun gain(driftPct: Double): Double = (movePct - driftPct) * if (side == Direction.LONG) 1 else -1
}

/** The cases of a stretch of bars and the mean move of the market in the same stretch. */
class FoundCases(val cases: List<FoundCase>, val driftPct: Double) {
    val gains: List<Double> get() = cases.map { it.gain(driftPct) }
}

/**
 * How a rule takes a side: where its entry is true, for [HORIZON] bars or until its exit. The exam of the built-in engines
 * asks about the same bars, so both can be compared.
 */
object FoundSides {
    const val HORIZON = TimingStudy.HORIZON
    /** Bars before the first word. */
    const val WARM_UP = 200

    /** Why [rule] cannot speak on these bars, or null. */
    fun problem(rule: StrategyDefinition, series: MarketSeries): String? {
        if (series.candles.size <= WARM_UP) return "It needs $WARM_UP finished bars and ${series.candles.size} are here."
        val given = FactorPanel.fields(series.candles, tradedVolume = series.volumeAvailable)
        return MarketDataNeed.fields(rule.requiredMarketData).firstOrNull { it !in given }?.let { "It reads ${it.need}, and these bars do not have it." }
    }

    /** The side at every bar, from that bar and the ones before it only, and the bar where it was taken. */
    class Said(val sides: Array<Direction>, val since: IntArray)

    fun say(rule: StrategyDefinition, series: MarketSeries): Said {
        val signals = SharedStrategyEvaluator.evaluateSeries(rule, series.candles)
        val sides = Array(signals.size) { Direction.NEUTRAL }
        val since = IntArray(signals.size) { -1 }
        var side = Direction.NEUTRAL
        var from = -1
        for (i in signals.indices) {
            val s = signals[i]
            if (side != Direction.NEUTRAL && (i - from >= HORIZON || s.hasExit(side))) { side = Direction.NEUTRAL; from = -1 }
            // An entry to both sides says nothing.
            if (i >= WARM_UP && s.longEntry != s.shortEntry) { side = if (s.longEntry) Direction.LONG else Direction.SHORT; from = i }
            sides[i] = side
            since[i] = from
        }
        return Said(sides, since)
    }

    /**
     * Every time the rule took a side at a bar from [first] on, one after the other: the next case begins only when the move
     * of the last one is over, so no price counts twice. A case whose move is not over yet is left out.
     */
    fun cases(rule: StrategyDefinition, series: MarketSeries, first: Int): FoundCases {
        val c = series.candles
        val said = say(rule, series)
        fun move(t: Int): Pair<Int, Double>? {
            val entry = series.eligibleOpen(t)
            return if (entry + HORIZON >= c.size || c[entry].open <= 0) null else entry to (c[entry + HORIZON].open / c[entry].open - 1) * 100
        }
        val from = maxOf(first, WARM_UP)
        val cases = ArrayList<FoundCase>()
        var free = 0
        for (t in from until c.size) {
            if (said.since[t] != t) continue
            val (entry, move) = move(t) ?: break
            if (entry < free) continue
            cases += FoundCase(t, said.sides[t], move)
            free = entry + HORIZON
        }
        val moves = (from until c.size step HORIZON).mapNotNull { move(it)?.second }
        return FoundCases(cases, if (moves.isEmpty()) 0.0 else moves.average())
    }
}
