package com.fot.core.p23.omega.dna

import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.AssetClass
import com.fot.core.model.Direction
import com.fot.core.p23.agent.formulaFields
import com.fot.core.strategy.dsl.RuleBits
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import java.util.BitSet
import kotlin.math.sqrt

/**
 * How a strategy did on one part of the bars, after costs. All results are multiples of the risk of a trade, so the size of
 * the account does not matter.
 */
@Serializable
data class DnaScore(
    val trades: Int,
    /** Mean result of a trade in multiples of its risk. */
    val meanR: Double,
    /** The mean divided by its standard error. */
    val t: Double,
    /** The same without the best of [DnaBench.BLOCKS] equal parts of the time. One lucky period does not count. */
    val robust: Double,
    /** Sum of the results in every part of the time. */
    val blocks: List<Double>,
    val drawdownR: Double,
    /** Profit of the winners divided by the loss of the losers, or null without a loser. */
    val profitFactor: Double?,
    /** Share of the bars with an open position. */
    val exposure: Double,
    val meanBars: Double,
    /** Equal for strategies that opened the same trades. */
    val behaviour: Long,
)

/**
 * Tests strategies on the development bars of one market, with the engine and the costs of every other backtest. The search
 * reads only the first part. The later part is for the few strategies that the search ends with, and a gap as long as the
 * longest trade separates both.
 */
class DnaBench(val series: MarketSeries, private val costs: ExecutionCosts, asset: AssetClass) {
    private val candles = series.candles
    private val base: StrategyDefinition = ResearchStrategyFactory.baseTrend().copy(supportedAssetClasses = setOf(asset), supportedTimeframes = setOf(series.timeframe))
    private val bits = RuleBits(candles)
    private val ranges = HashMap<Int, List<Double?>>()

    /** Last bar that the search reads. */
    val searchTo: Int = (candles.size * SEARCH_SHARE).toInt()
    val laterFrom: Int = searchTo + 1 + StrategyDna.HOLD.max.toInt()
    /** What the bars give besides prices. */
    val fields: Set<FactorField> = series.formulaFields

    init { require(candles.size >= MIN_BARS) { "A search needs at least $MIN_BARS bars." } }

    @Synchronized private fun atr(period: Int): List<Double?> = ranges.getOrPut(period) {
        IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to period.toDouble())))?.output("atr") ?: List(candles.size) { null }
    }

    fun search(dna: StrategyDna): DnaScore? = score(trades(dna, WARM_UP, searchTo), WARM_UP, searchTo)
    fun later(dna: StrategyDna): DnaScore? = score(trades(dna, laterFrom, candles.lastIndex), laterFrom, candles.lastIndex)

    /** Null when the engine refuses the strategy. The bars before [from] are read by the indicators only. */
    fun trades(dna: StrategyDna, from: Int, to: Int): List<SimulatedTrade>? {
        val rules = dna.rules(base)
        val none = BitSet()
        val signals = Signals(candles.size, { candles[it].openTimeEpochMs }, bits.of(rules.entryRules), rules.shortEntryRules?.let(bits::of) ?: none, bits.of(rules.exitRules), rules.shortExitRules?.let(bits::of) ?: none)
        val run = SharedExecutionEngine(rules, candles, series.symbol, series.timeframe.label, ExecutionConfig(costs = costs, startIndex = from, endIndex = to, warmUpBars = WARM_UP,
            positionManagement = PositionManagement(maxBarsInTrade = dna.maxBars), strategyId = rules.id), series.timeframe, signals, atrOf = ::atr).run()
        return run.trades.takeIf { run.status == ExecutionStatus.OK }
    }

    private class Signals(override val size: Int, private val time: (Int) -> Long, private val long: BitSet, private val short: BitSet, private val exitLong: BitSet, private val exitShort: BitSet) : AbstractList<StrategySignal>() {
        override fun get(index: Int) = StrategySignal(index, time(index), longEntry = long.get(index), shortEntry = short.get(index), exitLong = exitLong.get(index), exitShort = exitShort.get(index), invalidationLong = false, invalidationShort = false)
    }

    companion object {
        const val SEARCH_SHARE = 0.7
        const val BLOCKS = 5
        const val MIN_BARS = 1_500
        /** The bars that the slowest usual indicator needs. */
        const val WARM_UP = 200

        internal fun score(trades: List<SimulatedTrade>?, from: Int, to: Int): DnaScore? {
            if (trades == null) return null
            val r = DoubleArray(trades.size) { trades[it].rMultiple }
            val block = IntArray(trades.size) { ((trades[it].entryIndex - from).toLong() * BLOCKS / (to - from + 1)).toInt().coerceIn(0, BLOCKS - 1) }
            val sums = DoubleArray(BLOCKS)
            for (i in r.indices) sums[block[i]] += r[i]
            val best = sums.indices.maxBy { sums[it] }
            var total = 0.0; var peak = 0.0; var fall = 0.0; var won = 0.0; var lost = 0.0; var mark = 1_469_598_103_934_665_603L
            for ((i, x) in r.withIndex()) {
                total += x
                peak = maxOf(peak, total)
                fall = maxOf(fall, peak - total)
                if (x > 0) won += x else lost -= x
                mark = (mark xor (trades[i].entryIndex * 2L + if (trades[i].direction == Direction.LONG) 1 else 0)) * 1_099_511_628_211L
            }
            return DnaScore(r.size, if (r.isEmpty()) 0.0 else r.average(), tOf(r) { true }, tOf(r) { block[it] != best }, sums.toList(), fall, if (lost > 0) won / lost else null,
                trades.sumOf { it.durationBars }.toDouble() / (to - from + 1), if (trades.isEmpty()) 0.0 else trades.sumOf { it.durationBars }.toDouble() / trades.size, mark)
        }

        private inline fun tOf(r: DoubleArray, use: (Int) -> Boolean): Double {
            var n = 0; var mean = 0.0; var square = 0.0
            for (i in r.indices) if (use(i)) { n++; val d = r[i] - mean; mean += d / n; square += d * (r[i] - mean) }
            if (n < 2 || square <= 0.0) return 0.0
            return mean / sqrt(square / (n - 1) / n)
        }
    }
}
