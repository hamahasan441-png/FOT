package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
    /** Hash of everything else. */
    val id: String = "",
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
    val atMs: Long,
) {
    val trades: Int get() = rMultiples.size

    internal fun signed() = copy(id = hash())
    internal fun hash() = Hashing.sha256(Json.encodeToString(serializer(), copy(id = "")))
}

/** One file for each test. */
class ForwardTestStore(private val directory: File) {
    private val idPattern = Regex("^[a-f0-9]{64}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), ForwardTest.serializer())

    /** All tests in the order they were made, or null when one is missing, damaged or changed. */
    @Synchronized fun all(): List<ForwardTest>? {
        if (!directory.exists()) return emptyList()
        if (File(directory, "quarantine").listFiles().orEmpty().isNotEmpty()) return null
        val ids = (directory.listFiles() ?: return null).filter { it.isFile }.map { it.name.substringBefore(".json") }.filter(idPattern::matches).distinct()
        return ids.map { id ->
            val loaded = store(id).load() as? StoreLoadResult.Loaded ?: return null
            loaded.value.takeIf { it.id == id && it.hash() == id } ?: return null
        }.sortedWith(compareBy<ForwardTest> { it.atMs }.thenBy { it.look }.thenBy { it.id })
    }

    @Synchronized internal fun add(test: ForwardTest): Boolean {
        check(test.id == test.hash())
        return !store(test.id).file.exists() && store(test.id).save(test)
    }
}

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
