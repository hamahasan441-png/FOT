package com.fot.core.autonomous.execution

import com.fot.core.autonomous.stats.StatOutcome
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.autonomous.stats.StatVerdict
import com.fot.core.model.Candle
import java.util.Locale
import kotlin.random.Random

/** What stays of a fixed rule when the world is a little worse than its data. Nothing is chosen with it. */
object MarketStress {
    const val LATENCY = "LATENCY_STRESS"
    const val MISSING = "MISSING_DATA"
    const val SHIFT = "MARKET_SHIFT"

    val DELAYS = listOf(1, 2, 3)
    const val COPIES = 10
    /** Share of the bars that a copy loses, in pieces of 1 to [LONGEST] bars. */
    const val LOST = 0.02
    private const val LONGEST = 5
    /** So many copies must still earn. */
    const val NEEDED = 8

    private fun f(x: Double) = String.format(Locale.ROOT, "%.3f", x)

    /** Every order comes later than planned. With one bar of delay the rule must still earn. Null when [interrupted] became true. */
    fun latency(request: BacktestLabRequest, report: BacktestLabReport, policy: StatPolicy, interrupted: () -> Boolean = { false }): StatVerdict? {
        val n = report.trades.size
        if (report.status != "OK" || n < policy.minTrades) return StatVerdict.inconclusive(LATENCY, policy, n, "$n trades; ${policy.minTrades} are needed.")
        val late = DELAYS.map { extra ->
            if (interrupted()) return null
            val run = BacktestLabEngine.run(request.copy(costs = request.costs.copy(latencyBars = request.costs.latencyBars + extra)))
            if (run.status != "OK") return StatVerdict.inconclusive(LATENCY, policy, n, "The run with $extra bar(s) of delay has no result.")
            meanR(run.trades)
        }
        // The delay up to which every shorter one earned as well.
        val holds = late.takeWhile { it > 0 }.size
        return StatVerdict(LATENCY, if (holds >= 1) StatOutcome.PASS else StatOutcome.FAIL, holds.toDouble(), policy.version, n,
            "Mean result of a trade: ${f(meanR(report.trades))} R. With orders 1, 2 and 3 bars later: ${late.joinToString { f(it) }} R.")
    }

    /** The same rule on copies of the bars from which some are missing, as after a lost connection. Null when [interrupted] became true. */
    fun missing(request: BacktestLabRequest, report: BacktestLabReport, seed: Long, policy: StatPolicy, interrupted: () -> Boolean = { false }): StatVerdict? {
        val n = report.trades.size
        if (report.status != "OK" || n < policy.minTrades) return StatVerdict.inconclusive(MISSING, policy, n, "$n trades; ${policy.minTrades} are needed.")
        val series = request.series
        val all = series.candles
        val means = List(COPIES) { copy ->
            if (interrupted()) return null
            val keep = thinned(all.size, seed + copy)
            val bars: List<Candle> = keep.map { all[it] }
            val model = request.signalModel ?: DslSignalModel(request.strategy)
            val config = request.kernel().copy(startIndex = keep.count { it < request.startIndex }, endIndex = request.endIndex?.let { end -> keep.count { it <= end } - 1 })
            val run = SharedExecutionEngine(request.strategy, bars, series.symbol, series.timeframe.label, config, series.timeframe, signals = model.signals(bars), conditions = request.conditions).run()
            if (run.status != ExecutionStatus.OK) return StatVerdict.inconclusive(MISSING, policy, n, "A copy with missing bars has no result.")
            meanR(run.trades)
        }
        val good = means.count { it > 0 }
        return StatVerdict(MISSING, if (good >= NEEDED) StatOutcome.PASS else StatOutcome.FAIL, good.toDouble(), policy.version, n,
            "$good of $COPIES copies without ${(LOST * 100).toInt()} % of the bars still earn. Mean result of a trade: ${f(means.min())} to ${f(means.max())} R, with all bars ${f(meanR(report.trades))} R.")
    }

    /**
     * What is left when the market state that the rule earned most in does not come back. [trades] name the state at their
     * signal. A rule may be made for one state, so this says what it depends on and is no reason to reject it.
     */
    fun shift(trades: List<SimulatedTrade>, policy: StatPolicy): StatVerdict {
        val n = trades.size
        val best = trades.groupBy { it.entryRegime }.maxByOrNull { (_, own) -> own.sumOf { it.rMultiple } }
            ?: return StatVerdict.inconclusive(SHIFT, policy, 0, "There are no trades.")
        val rest = trades.filter { it.entryRegime != best.key }
        val state = best.key.lowercase().replace('_', ' ')
        if (rest.size < policy.minTrades) return StatVerdict.inconclusive(SHIFT, policy, n, "${best.value.size} of $n trades began in the state $state. Too few began in another one to say what the rule does there.")
        val mean = meanR(rest)
        return StatVerdict(SHIFT, if (mean > 0) StatOutcome.PASS else StatOutcome.FAIL, mean, policy.version, n,
            "The rule earned most in the state $state. Without those trades the other ${rest.size} ${if (mean > 0) "still earn" else "do not earn"}: ${f(mean)} R on average.")
    }

    private fun meanR(trades: List<SimulatedTrade>) = if (trades.isEmpty()) 0.0 else trades.sumOf { it.rMultiple } / trades.size

    /** The numbers of the bars that are left. The first bar always stays. */
    internal fun thinned(size: Int, seed: Long): List<Int> {
        val random = Random(seed)
        val lost = BooleanArray(size)
        var left = (size * LOST).toInt()
        while (left > 0) {
            var i = 1 + random.nextInt(size - 1)
            repeat(minOf(left, 1 + random.nextInt(LONGEST))) { if (i < size && !lost[i]) { lost[i] = true; left-- }; i++ }
        }
        return (0 until size).filter { !lost[it] }
    }
}
