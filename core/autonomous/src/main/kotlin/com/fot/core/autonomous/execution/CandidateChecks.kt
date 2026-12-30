package com.fot.core.autonomous.execution

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatOutcome
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.autonomous.stats.StatVerdict
import com.fot.core.model.Direction
import java.util.Locale
import kotlin.random.Random
import kotlin.math.sqrt

/**
 * A fixed candidate against a baseline and against doing nothing, on the same consecutive windows.
 * The unit is the net return of one window in percent.
 */
class MatchedReturns(val candidate: DoubleArray, val baseline: DoubleArray) {
    init { require(candidate.size == baseline.size) }

    fun verdict(policy: StatPolicy, seed: Long): StatVerdict {
        val n = candidate.size
        val difference = DoubleArray(n) { candidate[it] - baseline[it] }
        val own = BlockBootstrap.run(candidate, RUNS, seed, policy)
        val better = BlockBootstrap.run(difference, RUNS, seed, policy)
        val low = own.p05Total
        val lowDifference = better.p05Total
        if (low == null || lowDifference == null) return StatVerdict.inconclusive(METHOD, policy, n, "$n test windows; ${policy.minTrades} are needed.")
        val mean = difference.average()
        fun f(x: Double) = String.format(Locale.ROOT, "%.3f", x)
        val numbers = "Mean net return of a window: candidate ${f(candidate.average())} %, baseline ${f(baseline.average())} %. " +
            "90 % range of the mean: candidate ${f(low / n)}..${f(own.p95Total!! / n)}, difference ${f(lowDifference / n)}..${f(better.p95Total!! / n)}."
        val outcome = when {
            low > 0 && lowDifference > 0 -> StatOutcome.PASS
            own.p95Total < 0 || better.p95Total < 0 -> StatOutcome.FAIL
            else -> StatOutcome.INCONCLUSIVE
        }
        return StatVerdict(METHOD, outcome, mean, policy.version, n, numbers)
    }

    companion object {
        const val METHOD = "CANDIDATE_BASELINE_COMPARISON"
        private const val RUNS = 2_000

        /** Net return of each window in percent, and the trades of the whole run. */
        class Windows(val returns: DoubleArray, val trades: List<SimulatedTrade>, val netReturnPct: Double)

        /** The strategy runs once from [from] to [to] (inclusive bars); the equity is cut into [windows] equal parts. */
        fun returns(request: BacktestLabRequest, from: Int, to: Int, windows: Int): Windows? {
            if (windows < 1) return null
            val report = BacktestLabEngine.run(request.copy(startIndex = from, endIndex = to))
            val equity = report.equityCurve
            if (report.status != "OK" || equity.size < windows) return null
            val list = DoubleArray(windows) { w ->
                val start = if (w == 0) request.initialEquity else equity[(equity.size.toLong() * w / windows).toInt() - 1]
                (equity[(equity.size.toLong() * (w + 1) / windows).toInt() - 1] / start - 1) * 100
            }
            return if (list.all { it.isFinite() }) Windows(list, report.trades, (equity.last() / request.initialEquity - 1) * 100) else null
        }

        fun measure(candidate: BacktestLabRequest, baseline: BacktestLabRequest, from: Int, to: Int, windows: Int): MatchedReturns? {
            val own = returns(candidate, from, to, windows) ?: return null
            val other = returns(baseline, from, to, windows) ?: return null
            return MatchedReturns(own.returns, other.returns)
        }
    }
}

/**
 * Does the entry rule matter? The same strategy runs with as many entries at random bars. Stops, targets,
 * exits and costs stay, so a rising market or a good exit helps the random runs as much as the candidate.
 */
object RandomEntryTest {
    const val METHOD = "RANDOM_ENTRY"
    const val RUNS = 199
    private const val MAX_P = 0.05

    /**
     * [advantageR] is how much more a trade earned than with random entries, and [spreadR] is how much the mean of a random run
     * differs from one run to the next. Both are null when nothing was compared.
     */
    class Compared(val verdict: StatVerdict, val advantageR: Double? = null, val spreadR: Double? = null)

    /** Returns null when [interrupted] became true. */
    fun run(request: BacktestLabRequest, report: BacktestLabReport, seed: Long, policy: StatPolicy, interrupted: () -> Boolean = { false }): StatVerdict? =
        compare(request, report, seed, policy, interrupted)?.verdict

    fun compare(request: BacktestLabRequest, report: BacktestLabReport, seed: Long, policy: StatPolicy, interrupted: () -> Boolean = { false }): Compared? {
        val work = request.workspace ?: SeriesWorkspace(request.series)
        val series = request.series
        val result = report.trades
        fun meanR(trades: List<SimulatedTrade>) = trades.sumOf { it.rMultiple } / trades.size
        if (report.status != "OK" || result.size < policy.minTrades) return Compared(StatVerdict.inconclusive(METHOD, policy, result.size, "${result.size} trades; ${policy.minTrades} are needed."))
        val first = maxOf(request.startIndex, request.warmUpBars)
        val last = minOf(request.endIndex ?: series.candles.lastIndex, series.candles.lastIndex) - 1
        val signals = work.signals(request).first
        // The number of trades is matched, not the number of signals: signals during an open trade do nothing.
        val long = result.count { it.direction == Direction.LONG }
        val short = result.size - long
        val quiet = signals.map { if (it.hasEntry) it.copy(longEntry = false, shortEntry = false) else it }
        if (last - first + 1 < 4 * result.size) return Compared(StatVerdict.inconclusive(METHOD, policy, result.size, "The entries cover too much of the series for a comparison."))
        val own = meanR(result)
        val random = Random(seed)
        val config = request.kernel()
        var asGood = 0
        var sum = 0.0
        var squares = 0.0
        repeat(RUNS) {
            if (interrupted()) return null
            val entries = ArrayList(quiet)
            val used = HashSet<Int>()
            fun place(count: Int, isLong: Boolean) {
                var left = count
                while (left > 0) {
                    val i = random.nextInt(first, last + 1)
                    if (!used.add(i)) continue
                    entries[i] = entries[i].let { if (isLong) it.copy(longEntry = true) else it.copy(shortEntry = true) }
                    left--
                }
            }
            place(long, true)
            place(short, false)
            val trades = SharedExecutionEngine(request.strategy, series.candles, series.symbol, series.timeframe.label, config, series.timeframe,
                signals = entries, atrOf = work::atr, conditions = request.conditions).run().trades
            val r = if (trades.isEmpty()) 0.0 else meanR(trades)
            sum += r
            squares += r * r
            if (r >= own) asGood++
        }
        val p = (1.0 + asGood) / (RUNS + 1)
        val mean = sum / RUNS
        return Compared(StatVerdict(METHOD, if (p <= MAX_P) StatOutcome.PASS else StatOutcome.FAIL, p, policy.version, result.size,
            String.format(Locale.ROOT, "Mean result of a trade: %.3f R, with random entries %.3f R. %d of %d random runs were as good.", own, mean, asGood, RUNS)),
            own - mean, sqrt((squares / RUNS - mean * mean).coerceAtLeast(0.0)))
    }
}

/**
 * Does the market state at the signal matter for a rule? It names the state whose trades did worst against all others.
 * The same choice is made on shifted copies: the results keep their order and move against the states. So neither the
 * number of states nor a run of similar results makes a state look important.
 */
object StateTest {
    private const val SHIFTS = 999

    /** [compared] holds every state that could have been named. The means are net results of a trade in R. */
    class Result(val state: String, val trades: Int, val meanR: Double, val otherTrades: Int, val otherMeanR: Double, val compared: List<String>, val p: Double) {
        val matters: Boolean get() = p <= 0.05
        fun text(): String {
            fun f(x: Double, digits: Int) = String.format(Locale.ROOT, "%.${digits}f", x)
            return "Trades in the state ${state.lowercase().replace('_', ' ')} did worst: ${f(meanR, 2)} R on average in $trades trades, ${f(otherMeanR, 2)} R in the other $otherTrades. " +
                "Chance alone shows such a difference in ${f(p * 100, if (p < 0.01) 1 else 0)} % of cases" + if (matters) "." else ", so it says nothing about the rule."
        }
    }

    /** Null when no state has enough trades inside and outside of it. */
    fun run(trades: List<SimulatedTrade>, policy: StatPolicy = StatPolicy.DEFAULT): Result? {
        val n = trades.size
        val compared = trades.groupingBy { it.entryRegime }.eachCount().filter { (state, own) -> state != RegimeClassifier.UNKNOWN && own >= policy.minTrades && n - own >= policy.minTrades }.keys.sorted()
        if (compared.isEmpty()) return null
        val group = IntArray(n) { compared.indexOf(trades[it].entryRegime) }
        val r = DoubleArray(n) { trades[it].rMultiple }
        val total = r.sum()
        val squares = r.sumOf { it * it }
        val count = IntArray(compared.size) { g -> group.count { it == g } }
        val sum = DoubleArray(compared.size)
        val square = DoubleArray(compared.size)
        /** How much better the trades outside of a state were, in standard errors. */
        fun against(g: Int): Double {
            val own = count[g]
            val rest = n - own
            val mean = sum[g] / own
            val other = (total - sum[g]) / rest
            val error = (square[g] / own - mean * mean) / own + ((squares - square[g]) / rest - other * other) / rest
            return if (error > 0) (other - mean) / sqrt(error) else 0.0
        }
        fun worst(shift: Int): Pair<Int, Double> {
            sum.fill(0.0)
            square.fill(0.0)
            for (i in 0 until n) { val g = group[i]; if (g >= 0) { val x = r[(i + shift) % n]; sum[g] += x; square[g] += x * x } }
            return compared.indices.map { it to against(it) }.maxByOrNull { it.second }!!
        }
        val (g, value) = worst(0)
        val mean = sum[g] / count[g]
        val other = (total - sum[g]) / (n - count[g])
        val shifts = (1 until n).let { all -> if (n - 1 <= SHIFTS) all.toList() else List(SHIFTS) { 1 + (it.toLong() * (n - 1) / SHIFTS).toInt() } }
        val asGood = shifts.count { worst(it).second >= value }
        return Result(compared[g], count[g], mean, n - count[g], other, compared, (1.0 + asGood) / (1 + shifts.size))
    }
}
