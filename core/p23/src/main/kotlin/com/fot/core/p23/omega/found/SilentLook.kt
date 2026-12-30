package com.fot.core.p23.omega.found

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.evolution.ForwardVerdict
import com.fot.core.p23.qx.evolution.NewBarsTest
import com.fot.core.p23.qx.evolution.Sealed
import com.fot.core.p23.qx.evolution.SealedRecords
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale

/** One look at a found engine on prices that did not exist when it was made. It is written once and never changed. */
@Serializable
data class SilentLook(
    override val id: String = "",
    val engineId: String,
    /** Counts the looks since new prices spoke for it last. A later look has a stricter limit. */
    val look: Int,
    val datasetId: String,
    val fingerprint: String,
    /** Open times of the first and the last bar. */
    val fromMs: Long,
    val toMs: Long,
    /** The move to its side in percent for every case, without the drift. */
    val gains: List<Double>,
    val driftPct: Double,
    val costPct: Double,
    val low: Double,
    val high: Double,
    override val outcome: ForwardOutcome,
    val reason: String,
    override val atMs: Long,
    override val level: Double,
    /** How often luck alone gives as much. */
    val chance: Double,
) : Sealed<SilentLook>, NewBarsTest {
    override val subject: String get() = "engine:$engineId"
    override val order: Long get() = toMs
    override fun withId(id: String) = copy(id = id)
    val mean: Double get() = gains.average()
    /** The most that this look could have counted as more than luck. */
    val allowed: Double get() = ForwardVerdict.tail(look, level)
}

typealias SilentLooks = SealedRecords<SilentLook>

fun silentLooks(directory: File): SilentLooks = SilentLooks(directory, SilentLook.serializer())

/** Judges the cases of a silent watch as the forward test judges a rule: the limit comes from the one budget of all tests on new bars. */
internal object SilentVerdict {
    /** Fresh cases before the next look. */
    val CASES: Int = StatPolicy.DEFAULT.minTrades
    private const val RUNS = 10_000

    class Judged(val outcome: ForwardOutcome, val low: Double, val high: Double, val chance: Double, val reason: String)

    fun judge(gains: List<Double>, costPct: Double, look: Int, level: Double, seed: Long): Judged? {
        val r = BlockBootstrap.meanTest(gains.toDoubleArray(), ForwardVerdict.tail(look), RUNS, seed, StatPolicy.DEFAULT) ?: return null
        val allowed = ForwardVerdict.tail(look, level)
        val outcome = when {
            r.chance <= allowed -> ForwardOutcome.BETTER
            r.high < 0 -> ForwardOutcome.WORSE
            else -> ForwardOutcome.UNDECIDED
        }
        fun f(x: Double) = String.format(Locale.ROOT, "%+.3f", x)
        return Judged(outcome, r.low, r.high, r.chance, "In ${gains.size} new cases the price went ${f(gains.average())} % to its side in ${FoundSides.HORIZON} bars on average, without the drift of the market. " +
            "Range ${f(r.low)} to ${f(r.high)}. To go in and out costs ${String.format(Locale.ROOT, "%.3f", costPct)} %. ${ForwardVerdict.luck(r.chance, allowed)}")
    }
}
