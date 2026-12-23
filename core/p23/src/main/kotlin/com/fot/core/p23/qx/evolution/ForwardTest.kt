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
    val outcome: ForwardOutcome,
    val reason: String,
    val paper: PaperRun,
    override val atMs: Long,
    /** The new bars against the bars that the rule was tested on. */
    val market: List<MarketChange> = emptyList(),
) : Sealed<ForwardTest> {
    val trades: Int get() = rMultiples.size
    override val order: Long get() = toMs
    override fun withId(id: String) = copy(id = id)
}

/** The forward tests of this phone. */
typealias ForwardTestStore = SealedRecords<ForwardTest>

fun forwardTests(directory: File) = ForwardTestStore(directory, ForwardTest.serializer())

/**
 * The verdict of a forward test. The same bars are looked at again when more are there, so every look may be
 * wrong less often: look k of n uses the share 1/(k(k+1)) of [ERROR], and all looks together stay below it.
 */
internal object ForwardVerdict {
    const val WINDOWS = 40
    const val ERROR = 0.05
    private const val RUNS = 10_000

    class Judged(val outcome: ForwardOutcome, val mean: Double, val own: Pair<Double, Double>, val difference: Double, val differenceRange: Pair<Double, Double>, val reason: String)

    fun tail(look: Int) = ERROR / (look * (look + 1.0))

    /** Null when there are too few windows. */
    fun judge(own: DoubleArray, opponent: DoubleArray, look: Int, seed: Long, opponentName: String, runs: Int = RUNS): Judged? {
        val range = BlockBootstrap.meanRange(own, tail(look), runs, seed, StatPolicy.DEFAULT) ?: return null
        val difference = BlockBootstrap.meanRange(DoubleArray(own.size) { own[it] - opponent[it] }, tail(look), runs, seed, StatPolicy.DEFAULT) ?: return null
        val outcome = when {
            range.first > 0 && difference.first > 0 -> ForwardOutcome.BETTER
            range.second < 0 || difference.second < 0 -> ForwardOutcome.WORSE
            else -> ForwardOutcome.UNDECIDED
        }
        fun f(x: Double) = String.format(Locale.ROOT, "%.3f", x)
        return Judged(outcome, own.average(), range, own.average() - opponent.average(), difference, "Mean net return of a window: ${f(own.average())} %, $opponentName ${f(opponent.average())} %. " +
            "${String.format(Locale.ROOT, "%.1f", (1 - 2 * tail(look)) * 100)} % range: ${f(range.first)}..${f(range.second)}, difference ${f(difference.first)}..${f(difference.second)}.")
    }
}
