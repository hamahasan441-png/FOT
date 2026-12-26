package com.fot.core.p23.quant.moves

import com.fot.core.autonomous.stats.MultipleTesting
import com.fot.core.autonomous.stats.RankTest
import com.fot.core.autonomous.stats.RankTests
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A measurement at the close of one bar. Every value reads that bar and earlier ones only. Distances are counted in long
 * ranges: the average true range of the last [MoveStudy.LONG] bars.
 */
enum class MoveFeature(val label: String, val meaning: String, val needsVolume: Boolean = false) {
    COMPRESSION("Short range against long range", "average true range of the last 14 bars divided by that of the last 100"),
    NARROW("Range of the last 5 bars", "highest high minus lowest low of the last 5 bars"),
    EFFICIENCY("Straightness of the last 20 bars", "net move divided by the sum of all moves of the last 20 bars, from 0 to 1"),
    MOMENTUM("Move of the last 10 bars", "close minus the close 10 bars before"),
    EXTENSION("Distance from the 50-bar average", "close minus the average close of the last 50 bars"),
    TO_HIGH("Room below the 50-bar high", "highest high of the last 50 bars minus the close"),
    TO_LOW("Room above the 50-bar low", "close minus the lowest low of the last 50 bars"),
    INSIDE("Inside bars in a row", "bars in a row whose high and low lie within the bar before, at most 10"),
    BODY("Body of the last bar", "close minus open of the last bar"),
    VOLUME("Volume of the last 5 bars against the last 50", "average volume of the last 5 bars divided by that of the last 50", needsVolume = true),
}

/** What is compared. [SIZE]: bars before a large move against bars before none. [SIDE]: large moves up against large moves down. */
enum class MoveFamily(val label: String) { SIZE("Before a large move"), SIDE("Before an up move rather than a down move") }

enum class MoveVerdict(val label: String) {
    HELD("Held in both parts"),
    PRELIMINARY("Found in the earlier part; the later part points the same way, too weakly to confirm it"),
    NOT_REPLICATED("Found in the earlier part; the later part did not confirm it"),
    NOT_FOUND("No difference beyond chance in the earlier part"),
    TOO_FEW("Too few cases to test"),
}

/**
 * [horizon] bars after the close count as the move. A large move is one of the largest [eventShare] of moves in the earlier
 * part of the data. [falseDiscovery] is the share of false findings that the correction allows among those that pass.
 */
data class MoveSettings(
    val horizon: Int = 12,
    val eventShare: Double = 0.10,
    val controlsPerEvent: Int = 3,
    val falseDiscovery: Double = 0.05,
    val seed: Long = 20_261_226L,
) {
    fun problem(): String? = when {
        horizon !in 1..MoveStudy.MAX_HORIZON -> "The move is measured over 1 to ${MoveStudy.MAX_HORIZON} bars."
        eventShare !in 0.005..0.25 -> "Large moves are between 0.5 % and 25 % of all moves."
        controlsPerEvent !in 1..10 -> "Each case gets 1 to 10 bars to compare with."
        falseDiscovery !in 0.001..0.2 -> "The allowed share of false findings is between 0.1 % and 20 %."
        else -> null
    }

    companion object {
        /** One hour of M5 bars, three days of hourly bars, a week of daily ones. */
        fun forTimeframe(timeframe: Timeframe): MoveSettings = MoveSettings(horizon = if (timeframe.minutes >= 1_440) 5 else 12)
    }
}

/** One side of a comparison in one part of the data. */
data class MovePart(val test: RankTest?, val adjustedP: Double?, val cases: Int, val others: Int, val medianCases: Double, val medianOthers: Double)

/**
 * What a held condition means as a rate on bars whose futures do not overlap. [rate] is the share of such bars after the
 * condition that saw a large move (for [MoveFamily.SIDE]: the share of large moves that went up); [baseRate] is the same
 * share on all of them. [inTrend] and [inRange] split the condition by the straightness of the last 20 bars.
 */
data class MoveLaw(
    val high: Boolean, val cut: Double, val bars: Int, val hits: Int, val rate: Double, val baseBars: Int, val baseRate: Double,
    val low: Double, val upper: Double, val inTrend: Double?, val inRange: Double?,
) {
    val lift: Double get() = if (baseRate > 0) rate / baseRate else Double.NaN
}

data class MoveCondition(val feature: MoveFeature, val family: MoveFamily, val earlier: MovePart, val later: MovePart, val verdict: MoveVerdict, val law: MoveLaw?) {
    /** Higher values come with the cases. */
    val higher: Boolean get() = (earlier.test?.effect ?: 0.0) > 0
}

/** [size] is the largest excursion within the horizon as a log return. [later] is true in the part that confirms. */
data class MoveEvent(val index: Int, val timeMs: Long, val up: Boolean, val size: Double, val later: Boolean)

data class MoveReport(
    val settings: MoveSettings,
    val bars: Int,
    /** The first bar of the later part. The last [MoveSettings.horizon] bars before it are used by neither part. */
    val boundaryIndex: Int,
    /** A move is large from this log return on: the largest [MoveSettings.eventShare] of the earlier part. */
    val threshold: Double,
    /** [threshold] divided by the median move of the earlier part. */
    val thresholdTimesUsual: Double,
    val events: List<MoveEvent>,
    val controlsEarlier: Int,
    val controlsLater: Int,
    val conditions: List<MoveCondition>,
    val matchedByHour: Boolean,
) {
    val tests: Int get() = conditions.count { it.earlier.test != null }
    val held: List<MoveCondition> get() = conditions.filter { it.verdict == MoveVerdict.HELD }
    fun events(later: Boolean): List<MoveEvent> = events.filter { it.later == later }
}

/**
 * What came before large moves, compared with what came before ordinary ones.
 *
 * - The study samples one bar in every horizon. A sample whose next horizon holds one of the largest moves is a case; the others
 *   can be controls. Nothing but its own future decides what a sample is, so the study looks at what nobody chose in advance.
 * - Controls come from the same hour of the day as their case, so the time of day cannot fake a difference.
 * - The earlier half finds; the later half confirms. All tests of the earlier half are corrected together (Benjamini–Hochberg);
 *   the few that pass are corrected again on the later half (Holm). The last horizon of the earlier half is dropped, so no
 *   label of the earlier half reads a bar of the later one.
 * - A held condition is an association measured before the moves. It does not show a cause.
 */
object MoveStudy {
    const val LONG = 100
    const val MIN_BARS = 2_000
    const val MIN_CASES = 20
    const val MAX_HORIZON = 100
    const val EXAMPLES = 8
    private const val SHORT = 14

    /** Every feature at every bar; NaN where it cannot be measured yet. Value i reads bars 0 to i only. */
    fun features(candles: List<Candle>, tradedVolume: Boolean): Map<MoveFeature, DoubleArray> {
        val n = candles.size
        val tr = DoubleArray(n)
        for (i in 1 until n) {
            val c = candles[i]
            val prev = candles[i - 1].close
            tr[i] = maxOf(c.high - c.low, abs(c.high - prev), abs(c.low - prev))
        }
        val sumTr = DoubleArray(n + 1).also { for (i in 0 until n) it[i + 1] = it[i] + tr[i] }
        val sumClose = DoubleArray(n + 1).also { for (i in 0 until n) it[i + 1] = it[i] + candles[i].close }
        val sumVolume = DoubleArray(n + 1).also { for (i in 0 until n) it[i + 1] = it[i] + candles[i].volume }
        fun mean(sum: DoubleArray, i: Int, k: Int) = (sum[i + 1] - sum[i + 1 - k]) / k
        val out = LinkedHashMap<MoveFeature, DoubleArray>()
        for (f in MoveFeature.entries) if (!f.needsVolume || tradedVolume) out[f] = DoubleArray(n) { Double.NaN }
        for (i in LONG until n) {
            val long = mean(sumTr, i, LONG)
            if (!(long > 0)) continue
            val c = candles[i]
            out[MoveFeature.COMPRESSION]!![i] = mean(sumTr, i, SHORT) / long
            out[MoveFeature.NARROW]!![i] = ((i - 4..i).maxOf { candles[it].high } - (i - 4..i).minOf { candles[it].low }) / long
            val path = (i - 19..i).sumOf { abs(candles[it].close - candles[it - 1].close) }
            out[MoveFeature.EFFICIENCY]!![i] = if (path > 0) abs(c.close - candles[i - 20].close) / path else Double.NaN
            out[MoveFeature.MOMENTUM]!![i] = (c.close - candles[i - 10].close) / long
            out[MoveFeature.EXTENSION]!![i] = (c.close - mean(sumClose, i, 50)) / long
            out[MoveFeature.TO_HIGH]!![i] = ((i - 49..i).maxOf { candles[it].high } - c.close) / long
            out[MoveFeature.TO_LOW]!![i] = (c.close - (i - 49..i).minOf { candles[it].low }) / long
            var inside = 0
            while (inside < 10 && candles[i - inside].high <= candles[i - inside - 1].high && candles[i - inside].low >= candles[i - inside - 1].low) inside++
            out[MoveFeature.INSIDE]!![i] = inside.toDouble()
            out[MoveFeature.BODY]!![i] = (c.close - c.open) / long
            out[MoveFeature.VOLUME]?.let { v -> val base = mean(sumVolume, i, 50); v[i] = if (base > 0) mean(sumVolume, i, 5) / base else Double.NaN }
        }
        return out
    }

    /** Null when there are fewer than [MIN_BARS] bars or the settings are not valid. [stop] ends the study with an [InterruptedException]. */
    fun run(candles: List<Candle>, timeframe: Timeframe, tradedVolume: Boolean, settings: MoveSettings = MoveSettings.forTimeframe(timeframe), stop: () -> Boolean = { false }): MoveReport? {
        if (settings.problem() != null || candles.size < MIN_BARS) return null
        val n = candles.size
        val h = settings.horizon
        val values = features(candles, tradedVolume)
        if (stop()) throw InterruptedException("Stopped.")
        // How far the price went within the horizon, as a log return from the close. No measured past divides it, so no feature
        // shares a denominator with it.
        val size = DoubleArray(n) { Double.NaN }
        val up = BooleanArray(n)
        for (i in LONG until n - h) {
            var high = Double.NEGATIVE_INFINITY
            var low = Double.POSITIVE_INFINITY
            for (k in i + 1..i + h) { high = maxOf(high, candles[k].high); low = minOf(low, candles[k].low) }
            val close = candles[i].close
            if (!(close > 0 && low > 0)) continue
            val rise = ln(high / close)
            val fall = ln(close / low)
            size[i] = maxOf(rise, fall)
            up[i] = rise >= fall
        }
        val boundary = LONG + (n - h - LONG) / 2
        val earlierEnd = boundary - h
        // A fixed grid, one bar in every horizon: no two samples share a future, and no sample is chosen by its neighbours.
        // Choosing the first bar of each large move would make that bar's own candle tell the direction of the move.
        val earlier = (LONG until earlierEnd).step(h)
        val later = (boundary until n - h).step(h)
        val earlierSizes = earlier.map { size[it] }.filter { it.isFinite() }.sorted()
        if (earlierSizes.size < MIN_CASES * 4) return null
        val threshold = earlierSizes[((1 - settings.eventShare) * (earlierSizes.size - 1)).toInt()]
        val usual = earlierSizes[earlierSizes.size / 2]
        val large = BooleanArray(n) { size[it].isFinite() && size[it] >= threshold }
        if (stop()) throw InterruptedException("Stopped.")

        val intraday = timeframe.minutes < 1_440
        fun bucket(i: Int) = if (intraday) ((candles[i].openTimeEpochMs / 3_600_000L) % 24).toInt() else 0
        fun controls(part: IntProgression, cases: List<Int>, salt: Long): List<Int> {
            val pool = part.filter { !large[it] && size[it].isFinite() }.groupByTo(HashMap()) { bucket(it) }.mapValues { it.value.toMutableList() }
            val random = Random(settings.seed xor salt)
            val chosen = ArrayList<Int>()
            for (c in cases) {
                val from = pool[bucket(c)] ?: continue
                repeat(settings.controlsPerEvent) { if (from.isNotEmpty()) chosen += from.removeAt(random.nextInt(from.size)) }
            }
            return chosen.sorted()
        }
        val casesEarlier = earlier.filter { large[it] }
        val casesLater = later.filter { large[it] }
        val controlsEarlier = controls(earlier, casesEarlier, 1L)
        val controlsLater = controls(later, casesLater, 2L)
        if (stop()) throw InterruptedException("Stopped.")

        data class Draft(val feature: MoveFeature, val family: MoveFamily, val earlier: MovePart, val later: MovePart)
        fun part(series: DoubleArray, a: List<Int>, b: List<Int>): MovePart {
            val x = a.map { series[it] }.filter { it.isFinite() }.toDoubleArray()
            val y = b.map { series[it] }.filter { it.isFinite() }.toDoubleArray()
            val test = if (x.size >= MIN_CASES && y.size >= MIN_CASES) RankTests.mannWhitney(x, y) else null
            return MovePart(test, null, x.size, y.size, median(x), median(y))
        }
        val drafts = ArrayList<Draft>()
        for ((f, series) in values) {
            drafts += Draft(f, MoveFamily.SIZE, part(series, casesEarlier, controlsEarlier), part(series, casesLater, controlsLater))
            drafts += Draft(f, MoveFamily.SIDE, part(series, casesEarlier.filter { up[it] }, casesEarlier.filter { !up[it] }), part(series, casesLater.filter { up[it] }, casesLater.filter { !up[it] }))
        }
        val tested = drafts.filter { it.earlier.test != null }
        val adjusted = MultipleTesting.benjaminiHochberg(tested.map { it.earlier.test!!.pTwoSided }.toDoubleArray())
        val earlierAdjusted = tested.indices.associate { tested[it] to adjusted[it] }
        val found = tested.filter { earlierAdjusted.getValue(it) <= settings.falseDiscovery }
        val confirmable = found.filter { it.later.test != null }
        val confirm = MultipleTesting.holm(confirmable.map { it.later.test!!.pTwoSided }.toDoubleArray())
        val laterAdjusted = confirmable.indices.associate { confirmable[it] to confirm[it] }

        val efficiency = values.getValue(MoveFeature.EFFICIENCY)
        val straight = median((LONG until earlierEnd).map { efficiency[it] }.filter { it.isFinite() }.toDoubleArray())
        val conditions = drafts.map { d ->
            val e = d.earlier.copy(adjustedP = earlierAdjusted[d])
            val l = d.later.copy(adjustedP = laterAdjusted[d])
            val verdict = when {
                d.earlier.test == null -> MoveVerdict.TOO_FEW
                e.adjustedP!! > settings.falseDiscovery -> MoveVerdict.NOT_FOUND
                d.later.test == null -> MoveVerdict.TOO_FEW
                d.later.test.effect * d.earlier.test.effect <= 0 -> MoveVerdict.NOT_REPLICATED
                l.adjustedP!! <= settings.falseDiscovery -> MoveVerdict.HELD
                else -> MoveVerdict.PRELIMINARY
            }
            val law = if (verdict == MoveVerdict.HELD) law(d.family, values.getValue(d.feature), d.earlier.test!!.effect > 0, LONG until earlierEnd, later, casesEarlier, casesLater, large, up, efficiency, straight) else null
            MoveCondition(d.feature, d.family, e, l, verdict, law)
        }
        val events = (casesEarlier.map { false to it } + casesLater.map { true to it }).map { (isLater, i) -> MoveEvent(i, candles[i].openTimeEpochMs, up[i], size[i], isLater) }
        return MoveReport(settings, n, boundary, threshold, threshold / usual, events, controlsEarlier.size, controlsLater.size, conditions, intraday)
    }

    /**
     * The cut is the fifth of the feature in the earlier part on the side that the cases prefer; the rate is measured on the
     * later part only, on the grid of the study, so that no two bars share their future.
     */
    private fun law(
        family: MoveFamily, series: DoubleArray, high: Boolean, earlier: IntRange, later: IntProgression, casesEarlier: List<Int>, casesLater: List<Int>,
        large: BooleanArray, up: BooleanArray, efficiency: DoubleArray, straight: Double,
    ): MoveLaw? {
        val base = if (family == MoveFamily.SIZE) later.filter { series[it].isFinite() } else casesLater.filter { series[it].isFinite() }
        val reference = (if (family == MoveFamily.SIZE) earlier.toList() else casesEarlier).map { series[it] }.filter { it.isFinite() }.sorted()
        if (base.isEmpty() || reference.size < MIN_CASES) return null
        val cut = reference[((if (high) 0.8 else 0.2) * (reference.size - 1)).toInt()]
        val inside = base.filter { if (high) series[it] >= cut else series[it] <= cut }
        if (inside.isEmpty()) return null
        val hit: (Int) -> Boolean = if (family == MoveFamily.SIZE) { i -> large[i] } else { i -> up[i] }
        val hits = inside.count(hit)
        val rate = hits.toDouble() / inside.size
        val (lo, hi) = wilson(hits, inside.size)
        fun split(trend: Boolean): Double? = if (family != MoveFamily.SIZE || !straight.isFinite()) null
            else inside.filter { efficiency[it].isFinite() && (efficiency[it] > straight) == trend }.takeIf { it.size >= MIN_CASES }?.let { s -> s.count(hit).toDouble() / s.size }
        return MoveLaw(high, cut, inside.size, hits, rate, base.size, base.count(hit).toDouble() / base.size, lo, hi, split(true), split(false))
    }

    /** The 95 % Wilson interval of a share. */
    fun wilson(hits: Int, n: Int): Pair<Double, Double> {
        if (n == 0) return 0.0 to 1.0
        val z = 1.959963984540054
        val p = hits.toDouble() / n
        val d = 1 + z * z / n
        val centre = (p + z * z / (2 * n)) / d
        val half = z * sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / d
        return (centre - half).coerceAtLeast(0.0) to (centre + half).coerceAtMost(1.0)
    }

    private fun median(x: DoubleArray): Double {
        if (x.isEmpty()) return Double.NaN
        val s = x.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
