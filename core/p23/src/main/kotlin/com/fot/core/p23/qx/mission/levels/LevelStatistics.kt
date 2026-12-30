package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.DAY
import kotlinx.serialization.Serializable
import java.time.YearMonth
import kotlin.math.max
import kotlin.random.Random

@Serializable
data class MeanInterval(
    val days: Int, val activeDays: Int, val blocks: Int, val mean: Double?, val lower: Double?, val upper: Double?,
    val comparisons: Int, val reason: String = "",
) {
    val positive get() = lower != null && lower > 0
}

@Serializable
data class LevelMetrics(
    val days: Int, val trades: Int, val totalR: Double, val perTradeR: Double?, val perDayR: Double?,
    val profitFactor: Double?, val hitRate: Double?, val drawdownR: Double, val drawdownDays: Int,
    val losingStreak: Int, val monthlyR: Map<String, Double>, val exposure: Double?, val tradesPerDay: Double?,
    val bestDayShareOfGains: Double?, val ambiguousBars: Int, val spreadR: Double, val slippageR: Double,
    val feesR: Double, val equity: List<Double>, val underwater: List<Double>,
)

@Serializable
data class LevelComparison(
    val strategy: String, val metrics: LevelMetrics, val pairedVsBaseline: MeanInterval,
    val missedWinners: Int, val avoidedLosses: Int, val rejected: Map<String, Int>,
)

/** The analysis unit is a UTC day with at least one bar in the scoring interval.
 * Zero-trade days are part of the denominator. Drawdown size is trade based, duration counts eligible days.
 * Exposure is time in a position divided by eligible wall-clock days (intrabar exits use the bar close).
 */
internal object LevelStatistics {
    private const val BLOCK = 5
    private const val RUNS = 4_000

    fun daily(days: List<Long>, trades: List<LevelTrade>): DoubleArray {
        require(days.zipWithNext().all { it.first < it.second })
        val returns = DoubleArray(days.size)
        val ids = HashSet<String>()
        var lastExit = Long.MIN_VALUE
        for (t in trades) {
            require(t.entryMs >= lastExit && ids.add(t.event)) { "Overlapping or duplicated trade." }
            lastExit = t.exitMs
            val i = days.binarySearch(t.day)
            require(i >= 0) { "A fill is outside the scoring days." }
            returns[i] += t.r
        }
        return returns
    }

    /** Stationary bootstrap of *paired differences* with a predeclared mean block of five days.
     * The block count is a coverage check, not an assertion that adjacent blocks are independent. */
    fun interval(values: DoubleArray, seed: Long, family: Int = 1, guard: () -> Unit = {}): MeanInterval {
        require(family in 1..16 && values.all { it.isFinite() })
        val active = values.count { it != 0.0 }
        val blocks = values.size / BLOCK
        val reason = when {
            blocks < 30 -> "Fewer than 30 five-day blocks."
            active < 30 -> "Fewer than 30 non-zero days."
            values.min() == values.max() -> "No variation to estimate uncertainty."
            else -> ""
        }
        val estimate = values.takeIf { it.isNotEmpty() }?.average()
        if (reason.isNotEmpty()) return MeanInterval(values.size, active, blocks, estimate, null, null, family, reason)
        val random = Random(seed)
        val means = DoubleArray(RUNS) {
            if (it % 256 == 0) guard()
            BlockBootstrap.resample(values, BLOCK.toDouble(), random).average()
        }.sortedArray()
        // Family-wise 95% simultaneous intervals via Bonferroni. No correction for the one primary procedure.
        val tail = (0.025 * means.size / family).toInt()
        return MeanInterval(values.size, active, blocks, estimate, means[tail], means[means.lastIndex - tail], family)
    }

    fun summary(days: List<Long>, trades: List<LevelTrade>): LevelMetrics {
        val daily = daily(days, trades)
        val monthly = linkedMapOf<String, Double>()
        val positions = trades.groupBy { it.day }
        var high = 0.0
        var wealth = 0.0
        var losses = 0.0
        var wins = 0.0
        var winning = 0
        var streak = 0
        var longest = 0
        var drawdown = 0.0
        var duration = 0
        var recovery = 0
        val equity = ArrayList<Double>(days.size)
        val underwater = ArrayList<Double>(days.size)
        for ((i, day) in days.withIndex()) {
            val month = YearMonth.from(UtcRange.day(day)).toString()
            monthly[month] = (monthly[month] ?: 0.0) + daily[i]
            for (t in positions[day].orEmpty()) {
                if (t.r < 0) { losses -= t.r; streak++ } else {
                    if (t.r > 0) { wins += t.r; winning++ }
                    streak = 0
                }
                longest = max(longest, streak)
                wealth += t.r
                high = max(high, wealth)
                drawdown = max(drawdown, high - wealth)
            }
            recovery = if (wealth < high) recovery + 1 else 0
            duration = max(duration, recovery)
            equity += wealth
            underwater += wealth - high
        }
        val gains = daily.sumOf { max(0.0, it) }
        val n = trades.size.toDouble().takeIf { it > 0 }
        val count = days.size.toDouble().takeIf { it > 0 }
        return LevelMetrics(
            days.size, trades.size, wealth, n?.let { wealth / it }, count?.let { wealth / it },
            if (losses > 0) wins / losses else null, n?.let { winning / it }, drawdown, duration, longest, monthly,
            count?.let { trades.sumOf { t -> t.exitMs - t.entryMs } / (it * DAY) }, count?.let { trades.size / it },
            if (gains > 0) daily.max() / gains else null, trades.count { it.ambiguous },
            trades.sumOf { it.spread / it.risk }, trades.sumOf { it.slippage / it.risk }, trades.sumOf { it.fees / it.risk },
            equity, underwater,
        )
    }

    fun compare(
        name: String, days: List<Long>, base: List<LevelTrade>, trades: List<LevelTrade>,
        rejected: Map<String, Int>, seed: Long, family: Int, guard: () -> Unit,
    ): LevelComparison {
        val primary = daily(days, trades)
        val reference = daily(days, base)
        val decisions = trades.map { it.event to it.direction }.toSet()
        val missed = base.filterNot { it.event to it.direction in decisions }
        return LevelComparison(name, summary(days, trades),
            interval(DoubleArray(days.size) { primary[it] - reference[it] }, seed, family, guard),
            missed.count { it.r > 0 }, missed.count { it.r < 0 }, rejected)
    }
}
