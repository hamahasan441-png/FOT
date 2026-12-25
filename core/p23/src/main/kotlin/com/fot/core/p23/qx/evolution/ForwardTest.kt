package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.p23.quant.MarketChange
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale

@Serializable
enum class ForwardOutcome(val label: String) { BETTER("Better"), WORSE("Worse"), UNDECIDED("Undecided") }

/** The same bars in the paper engine, with its risk limits. */
@Serializable
data class PaperRun(val trades: Int, val returnPct: Double, val maxDrawdownPct: Double, val refused: Int, val passed: Boolean, val reason: String)

/** One rule against another one on bars that no research had read. It is written once and never changed. */
@Serializable
data class ForwardTest(
    override val id: String = "",
    val strategyId: String,
    val versionId: String,
    /** The approved version of that time, or empty for the simple trend rule. */
    val opponentId: String,
    /** Counts the tests of this version. A later test has a stricter limit. */
    val look: Int,
    val datasetId: String,
    val fingerprint: String,
    /** Open times of the first and the last bar. */
    val fromMs: Long,
    val toMs: Long,
    val bars: Int,
    val rMultiples: List<Double>,
    val regimes: Map<String, Int>,
    val returnPct: Double,
    val opponentPct: Double,
    val holdPct: Double,
    /** Mean net return of a window in percent, and its range. */
    val mean: Double,
    val low: Double,
    val high: Double,
    /** The same for the difference to the opponent. */
    val difference: Double,
    val differenceLow: Double,
    val differenceHigh: Double,
    override val outcome: ForwardOutcome,
    val reason: String,
    val paper: PaperRun,
    override val atMs: Long,
    /** The new bars against the bars that the rule was tested on. */
    val market: List<MarketChange> = emptyList(),
    override val level: Double? = null,
    /** How likely chance alone gives such a result, for the rule itself and against its opponent, the larger of both. */
    val chance: Double? = null,
) : Sealed<ForwardTest>, NewBarsTest {
    override val subject: String get() = versionId
    val trades: Int get() = rMultiples.size
    override val order: Long get() = toMs
    override fun withId(id: String) = copy(id = id)
    /** How far luck explains the result, or null for a test from before there was a budget. */
    val luck: String? get() = if (chance == null || level == null) null else ForwardVerdict.luck(chance, ForwardVerdict.tail(look, level))
}

/** The forward tests of this phone. */
typealias ForwardTestStore = SealedRecords<ForwardTest>

fun forwardTests(directory: File) = ForwardTestStore(directory, ForwardTest.serializer())

/**
 * The verdict of a forward test. "Worse" costs a rule and nothing more, so each version has its own limit for it. "Better"
 * is a claim, and with many rules some look better by luck, so it is paid from the [com.fot.core.autonomous.stats.ErrorBudget]
 * of all tests together. The same bars are looked at again when more are there: look k uses the share 1/(k(k+1)) of
 * either limit, and all looks together stay below it.
 */
internal object ForwardVerdict {
    const val WINDOWS = 40
    const val ERROR = 0.05
    private const val RUNS = 10_000

    class Judged(val outcome: ForwardOutcome, val mean: Double, val own: Pair<Double, Double>, val difference: Double, val differenceRange: Pair<Double, Double>, val chance: Double, val reason: String)

    fun tail(look: Int, error: Double = ERROR) = error / (look * (look + 1.0))

    /** [level] is what the budget gives to all looks of this test. Null when there are too few windows. */
    fun judge(own: DoubleArray, opponent: DoubleArray, look: Int, seed: Long, opponentName: String, level: Double, runs: Int = RUNS): Judged? {
        val range = BlockBootstrap.meanTest(own, tail(look), runs, seed, StatPolicy.DEFAULT) ?: return null
        val difference = BlockBootstrap.meanTest(DoubleArray(own.size) { own[it] - opponent[it] }, tail(look), runs, seed, StatPolicy.DEFAULT) ?: return null
        val chance = maxOf(range.chance, difference.chance)
        val outcome = when {
            chance <= tail(look, level) -> ForwardOutcome.BETTER
            range.high < 0 || difference.high < 0 -> ForwardOutcome.WORSE
            else -> ForwardOutcome.UNDECIDED
        }
        fun f(x: Double) = String.format(Locale.ROOT, "%.3f", x)
        return Judged(outcome, own.average(), range.low to range.high, own.average() - opponent.average(), difference.low to difference.high, chance,
            "Mean net return of a window: ${f(own.average())} %, $opponentName ${f(opponent.average())} %. ${String.format(Locale.ROOT, "%.1f", (1 - 2 * tail(look)) * 100)} % range: ${f(range.low)}..${f(range.high)}, " +
                "difference ${f(difference.low)}..${f(difference.high)}. ${luck(chance, tail(look, level))}")
    }

    /** The chance of the result next to the one that this look allows. */
    fun luck(chance: Double, allowed: Double) = "Luck alone does this well in ${share(chance)} of cases; ${share(allowed)} is the most that counts as better."

    fun share(x: Double): String = when {
        x < 0.000_001 -> "less than 0.0001 %"
        x < 0.001 -> String.format(Locale.ROOT, "%.4f %%", x * 100)
        else -> String.format(Locale.ROOT, "%.2f %%", x * 100)
    }
}
