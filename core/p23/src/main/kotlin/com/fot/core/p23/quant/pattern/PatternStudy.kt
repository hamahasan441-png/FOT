package com.fot.core.p23.quant.pattern

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.p23.agent.knowledge.MarketContextFingerprints
import com.fot.core.p23.quant.factor.ScoreResult
import com.fot.core.p23.quant.factor.TimingStudy
import java.util.Random
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/** How two shapes are compared. */
enum class Likeness { /** Bar by bar. */ SHAPE, /** One of them may run a little faster or slower: dynamic time warping. */ WARPED }

/** A shape that came back often. It was chosen on the earlier part and did not change afterwards. */
class RepeatingShape(
    /** The shape in standard deviations, oldest bar first. */
    val shape: DoubleArray,
    /** Last bar of the window that the shape was taken from. */
    val seenAt: Int,
    val firstCount: Int,
    /** Mean later move after the shape minus the mean of all bars, in average ranges. */
    val firstEdge: Double,
    val laterCount: Int,
    val laterEdge: Double,
    /** Share of shifted copies with an edge at least as large in the direction of the earlier part. */
    val shiftedP: Double,
    /** The bars at which it was complete, oldest first. No two of them share a later move. */
    val places: List<Int>,
) {
    fun holds(checked: Int): Boolean = laterCount >= PatternStudy.MIN_LATER && firstEdge * laterEdge > 0 && shiftedP * checked < 0.05
}

/** Shapes that look alike. The groups were made from the shapes of the earlier part, without a look at any later move. */
class ShapeGroup(
    /** The mean shape in few points, oldest first. */
    val center: DoubleArray,
    val firstCount: Int,
    /** Mean later move of the group minus the mean of all samples, in average ranges. */
    val firstEdge: Double,
    val laterCount: Int,
    val laterEdge: Double,
)

/**
 * Whether the group of a window told the next move. [score] is null when there were too few samples. [now] is the state of
 * the last bar, and [expected] is what the earlier part saw after the last group in that state, in average ranges.
 */
class GroupTest(val score: ScoreResult?, val now: String, val expected: Double?)

class GroupResult(
    val size: Int,
    val groups: List<ShapeGroup>,
    val plain: GroupTest,
    /** The same when a group may mean something else in each market state. */
    val byState: GroupTest,
    /** The same for calm, usual and strong moves. */
    val byStrength: GroupTest,
    /** Number of the group of the last window. */
    val now: Int?,
    val tried: List<String>,
) {
    val tests: List<GroupTest> get() = listOf(plain, byState, byStrength)
    fun holds(test: GroupTest): Boolean = test.score?.holds(tests.size) == true
}

/** Shapes that were chosen because of what came after them in the earlier part. [compared] shapes ran for that choice. */
class TellingResult(val size: Int, val shapes: List<RepeatingShape>, val compared: Int, val tried: List<String>)

/** An earlier time that looked like now, and what came after it. */
class SimilarTime(val at: Int, val likeness: Double, /** In average ranges; it was known before now. */ val laterMove: Double)

class PatternResult(
    val size: Int,
    val likeness: Likeness,
    /** Whether the moves after similar times told the next move; null when there were too few. */
    val similar: ScoreResult?,
    val shapes: List<RepeatingShape>,
    val now: List<SimilarTime>,
    /** Share of the last windows that had a closer earlier window than the last one has. Near 1 the shape is unlike all before. */
    val strangeness: Double?,
    val shifts: List<VolatilityShift>,
    /** Everything that was compared with later moves. */
    val tried: List<String>,
)

/**
 * Looks for patterns that nobody named: earlier times that look like the present, shapes that come back, shapes unlike
 * all before, and changes of the size of the moves. Every test uses at bar t only what bar t could know: a similar
 * time counts when its later move had already ended, and a shape counts at the bar that completed it. The later part of
 * the bars tests what the earlier part found.
 */
class PatternStudy private constructor(private val series: MarketSeries, private val timing: TimingStudy) {
    private val candles = series.candles
    private val closes = DoubleArray(candles.size) { candles[it].close }
    private val range: DoubleArray = timing.ranges
    private fun move(t: Int): Double = if (t + 1 + HORIZON >= candles.size || !(range[t] > 0)) Double.NaN else (candles[t + 1 + HORIZON].open - candles[t + 1].open) / range[t]
    private val moves = DoubleArray(candles.size, ::move)

    fun run(size: Int, likeness: Likeness, stop: () -> Boolean = { false }): PatternResult {
        require(size in MIN_SIZE..MAX_SIZE) { "A shape has $MIN_SIZE to $MAX_SIZE bars." }
        val shapes = Shapes(closes, size)
        // The move after an earlier time ends before the window of now is complete, and the windows do not share bars.
        val lag = maxOf(size, HORIZON + 1)
        val score = DoubleArray(timing.samples) { Double.NaN }
        val sampleAt = HashMap<Int, Int>().apply { for (s in 0 until timing.samples) put(timing.bar(s), s) }
        val nearest = DoubleArray(closes.size) { Double.NaN }
        var now = emptyList<SimilarTime>()
        shapes.sweep(size - 1, lag) { t, like, last ->
            if (t % 200 == 0 && stop()) throw InterruptedException("Stopped.")
            var top = Double.NaN
            for (e in size - 1..last) if (!(like[e] <= top)) { if (!like[e].isNaN()) top = like[e] }
            nearest[t] = top
            val s = sampleAt[t]
            if ((s != null || t == closes.size - 1) && last - size + 1 >= MIN_HISTORY && shapes.has(t)) {
                val found = neighbours(shapes, t, like, last, likeness)
                if (found.size == NEIGHBOURS) {
                    if (s != null) score[s] = found.sumOf { moves[it] } / NEIGHBOURS
                    if (t == closes.size - 1) now = found.map { SimilarTime(it, like[it], moves[it]) }
                }
            }
        }
        val recent = (closes.size - 1 - RECENT until closes.size - 1).filter { it >= 0 && !nearest[it].isNaN() }
        val strange = nearest.last().takeIf { !it.isNaN() && recent.size >= RECENT / 2 }?.let { v -> recent.count { nearest[it] > v } / recent.size.toDouble() }
        val repeating = repeating(shapes, stop)
        val minPart = maxOf(VolatilityShifts.MIN_PART, minOf(288, 1_440 / series.timeframe.minutes))
        return PatternResult(size, likeness, timing.examine(score), repeating, now, strange, VolatilityShifts.find(closes.copyOfRange(maxOf(0, closes.size - SHIFT_BARS), closes.size), minPart)
            .map { VolatilityShift(it.at + maxOf(0, closes.size - SHIFT_BARS), it.knownAt + maxOf(0, closes.size - SHIFT_BARS), it.ratio) },
            listOf("similar:$size:$likeness:$NEIGHBOURS:$HORIZON") + repeating.map { named(it.shape, LIKE) })
    }

    /**
     * Puts every window into one of [ShapeGroups.COUNT] groups of shapes, so none is left without a comparison. The mean move
     * after a group, and after a group in one market state, comes from the other half of the earlier part for the
     * samples of that part, and from the whole earlier part for the later one.
     */
    fun groups(size: Int, stop: () -> Boolean = { false }): GroupResult {
        require(size in MIN_SIZE..MAX_SIZE) { "A shape has $MIN_SIZE to $MAX_SIZE bars." }
        val shapes = Shapes(closes, size)
        val cut = timing.firstEnd
        val learn = (size - 1 until timing.bar(cut) step maxOf(1, size / 4)).filter(shapes::has).map { ShapeGroups.coarse(shapes.shape(it)) }
        val made = ShapeGroups.of(learn, SEED, stop)
        val regimes = RegimeClassifier.classifySeries(candles)
        val group = IntArray(timing.samples) { s -> timing.bar(s).let { if (shapes.has(it)) made.nearest(ShapeGroups.coarse(shapes.shape(it))) else -1 } }
        val last = closes.size - 1
        val now = if (shapes.has(last)) made.nearest(ShapeGroups.coarse(shapes.shape(last))) else null
        fun test(state: (Int) -> String): GroupTest {
            val states = List(timing.samples) { state(timing.bar(it)) }
            val fits = listOf(Fit(cut / 2, cut, group, states), Fit(0, cut / 2, group, states), Fit(0, cut, group, states))
            val score = DoubleArray(timing.samples) { s -> if (group[s] < 0) Double.NaN else fits[if (s >= cut) 2 else if (s < cut / 2) 0 else 1].mean(group[s], states[s]) }
            return GroupTest(timing.examine(score), state(last), now?.let { fits[2].mean(it, state(last)) })
        }
        fun edge(g: Int, from: Int, to: Int): Pair<Int, Double> {
            val all = (from until to).filter { group[it] >= 0 }
            val own = all.filter { group[it] == g }
            return own.size to if (own.isEmpty()) 0.0 else own.sumOf { moves[timing.bar(it)] } / own.size - all.sumOf { moves[timing.bar(it)] } / all.size
        }
        return GroupResult(size, made.centers.mapIndexed { g, c -> val a = edge(g, 0, cut); val b = edge(g, cut, timing.samples); ShapeGroup(c, a.first, a.second, b.first, b.second) },
            test { ANY }, test { regimes[it] }, test(::strength), now, listOf("groups", "groups by state", "groups by strength").map { "$it:$size:${ShapeGroups.COUNT}:$HORIZON" })
    }

    /** The size of the last moves against the bars before them, as it was known at the close of [bar]. */
    private fun strength(bar: Int): String {
        val percentile = MarketContextFingerprints.volatilityPercentile(candles, bar) ?: return "UNKNOWN"
        return if (percentile >= 200 / 3.0) "STRONG_MOVES" else if (percentile <= 100 / 3.0) "CALM" else "USUAL_MOVES"
    }

    /** Mean moves of the samples [from] until [to]. Few samples pull a mean to the one of the larger group. */
    private inner class Fit(from: Int, to: Int, group: IntArray, states: List<String>) {
        private val use = (from until to).filter { group[it] >= 0 }
        private fun move(s: Int) = moves[timing.bar(s)]
        private val mean = if (use.isEmpty()) 0.0 else use.sumOf(::move) / use.size
        private val groups = use.groupBy { group[it] }.mapValues { (_, own) -> own.sumOf { move(it) - mean } / (own.size + PULL) }
        private val cells = use.groupBy { group[it] to states[it] }.mapValues { (key, own) -> (own.sumOf { move(it) - mean } + PULL * groups.getValue(key.first)) / (own.size + PULL) }
        fun mean(g: Int, state: String): Double = cells[g to state]?.takeIf { state != ANY } ?: groups[g] ?: 0.0
    }

    /**
     * Compares up to [compared] shapes of the earlier part by what came after them there, and tests the few best that differ on the
     * later part. The weaker half of the earlier part decides, so one good period is not enough.
     */
    fun telling(size: Int, compared: Int, stop: () -> Boolean = { false }): TellingResult {
        require(size in MIN_SIZE..MAX_SIZE && compared in 1..MAX_COMPARED)
        val shapes = Shapes(closes, size)
        val cut = timing.bar(timing.firstEnd)
        val start = size - 1
        val to = cut - HORIZON - 1
        val half = (start + to) / 2
        class Tried(val at: Int, val shape: DoubleArray, val hits: List<Int>, val side: Double, val fitness: Double)
        val ends = List(compared) { start + ((to - 1 - start).toLong() * it / compared).toInt() }.distinct().filter(shapes::has)
        fun part(from: Int, until: Int) = (from until until).map { moves[it] }.filter { !it.isNaN() }.let { m -> val mean = m.average(); mean to sqrt(m.sumOf { (it - mean) * (it - mean) } / m.size) }
        val (a, b) = part(start, half) to part(half, to)
        fun clear(hits: List<Int>, all: Pair<Double, Double>) = if (hits.isEmpty()) 0.0 else (hits.sumOf { moves[it] } / hits.size - all.first) / all.second * sqrt(hits.size.toDouble())
        val found = ends.mapNotNull { at ->
            if (stop()) throw InterruptedException("Stopped.")
            val shape = shapes.shape(at)
            val hits = seen(shapes, shape, start, to, LOOSE).filter { !moves[it].isNaN() }
            val (early, late) = hits.partition { it < half }
            if (hits.size < MIN_FIRST) return@mapNotNull null
            val x = clear(early, a)
            val y = clear(late, b)
            val side = if (x + y < 0) -1.0 else 1.0
            Tried(at, shape, hits, side, minOf(side * x, side * y))
        }.filter { it.fitness > 0 }.sortedByDescending { it.fitness }
        val best = ArrayList<Tried>()
        for (t in found) if (best.size < MAX_SHAPES && best.none { dot(it.shape, t.shape) >= LOOSE }) best += t
        return TellingResult(size, best.map { tested(shapes, it.shape, it.at, it.hits, LOOSE) }, ends.size, ends.map { named(shapes.shape(it), LOOSE) })
    }

    private fun named(shape: DoubleArray, like: Double) = "shape:${shape.size}:$like:$HORIZON:" + shape.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it * sqrt(shape.size.toDouble())) }

    private fun neighbours(shapes: Shapes, t: Int, like: DoubleArray, last: Int, likeness: Likeness): List<Int> {
        val from = shapes.size - 1
        val apart = maxOf(shapes.size / 2, HORIZON)
        if (likeness == Likeness.SHAPE) return Shapes.best(like, from, last, NEIGHBOURS, apart)
        // Warping is measured for the best candidates only. A shape that is far away bar by bar stays out.
        val own = shapes.shape(t)
        return Shapes.best(like, from, last, NEIGHBOURS * 4, apart).map { it to Shapes.warped(own, shapes.shape(it), maxOf(1, shapes.size / 10)) }.sortedBy { it.second }.take(NEIGHBOURS).map { it.first }
    }

    /** Bars at which [shape] was complete, found in the order of time. After a hit the next one must not share its later move. */
    private fun seen(shapes: Shapes, shape: DoubleArray, from: Int, to: Int, like: Double = LIKE): List<Int> {
        val out = ArrayList<Int>()
        var t = from
        while (t < to) {
            if (shapes.like(shape, t) >= like) { out += t; t += maxOf(shapes.size / 2, HORIZON + 1) } else t++
        }
        return out
    }

    private fun repeating(shapes: Shapes, stop: () -> Boolean): List<RepeatingShape> {
        // The later move of the earlier part ends before the later part starts.
        val cut = timing.bar(timing.firstEnd)
        val start = shapes.size - 1
        val firstTo = cut - HORIZON - 1
        val step = maxOf(shapes.size / 2, (firstTo - start) / MAX_SEEDS)
        val seeds = (start until firstTo step step).filter(shapes::has).mapNotNull { at ->
            if (stop()) throw InterruptedException("Stopped.")
            val shape = shapes.shape(at)
            seen(shapes, shape, start, firstTo).filter { !moves[it].isNaN() }.takeIf { it.size >= MIN_FIRST }?.let { Triple(at, shape, it) }
        }
        val covered = BooleanArray(closes.size)
        val chosen = ArrayList<Triple<Int, DoubleArray, List<Int>>>()
        while (chosen.size < MAX_SHAPES) {
            val next = seeds.filter { (_, shape, _) -> chosen.none { c -> dot(c.second, shape) >= LIKE } }.maxByOrNull { (_, _, hits) -> hits.count { !covered[it] } } ?: break
            if (next.third.count { !covered[it] } < MIN_FIRST) break
            chosen += next
            next.third.forEach { h -> for (i in maxOf(0, h - shapes.size / 2)..minOf(closes.size - 1, h + shapes.size / 2)) covered[i] = true }
        }
        return chosen.map { (at, shape, hits) -> tested(shapes, shape, at, hits, LIKE) }
    }

    /** Tests a [shape] with its [hits] of the earlier part on the later part. */
    private fun tested(shapes: Shapes, shape: DoubleArray, at: Int, hits: List<Int>, like: Double): RepeatingShape {
        val cut = timing.bar(timing.firstEnd)
        val end = closes.size - HORIZON - 1
        fun mean(from: Int, to: Int) = (from until to).map { moves[it] }.filter { !it.isNaN() }.average()
        val firstEdge = hits.sumOf { moves[it] } / hits.size - mean(shapes.size - 1, cut - HORIZON - 1)
        val laterMean = mean(cut, end)
        val all = seen(shapes, shape, cut, closes.size, like)
        val use = all.filter { !moves[it].isNaN() }
        val edge = if (use.isEmpty()) 0.0 else use.sumOf { moves[it] } / use.size - laterMean
        return RepeatingShape(shape, at, hits.size, firstEdge, use.size, edge, shifted(use, cut, end, laterMean, edge * sign(firstEdge), sign(firstEdge)), hits + all)
    }

    /** Moves all hits together by a random number of bars around the end of the later part. That keeps their spacing. */
    private fun shifted(hits: List<Int>, from: Int, to: Int, mean: Double, found: Double, direction: Double): Double {
        if (hits.size < 2) return 1.0
        val n = to - from
        val random = Random(SEED)
        var stronger = 0
        repeat(SHIFTS) {
            val by = 1 + random.nextInt(n - 1)
            var sum = 0.0
            var count = 0
            for (h in hits) { val m = moves[from + (h - from + by) % n]; if (!m.isNaN()) { sum += m; count++ } }
            if (count == 0 || (sum / count - mean) * direction >= found) stronger++
        }
        return (stronger + 1.0) / (SHIFTS + 1)
    }

    private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    companion object {
        const val HORIZON = TimingStudy.HORIZON
        const val MIN_SIZE = 8
        const val MAX_SIZE = 120
        /** Correlation from which on two shapes count as the same. */
        const val LIKE = 0.9
        /** The same for shapes that are chosen by what came after them. A looser match gives more cases. */
        const val LOOSE = 0.8
        const val MAX_COMPARED = 200
        const val NEIGHBOURS = 10
        const val MAX_SHAPES = 5
        const val MIN_FIRST = 30
        const val MIN_LATER = 20
        /** Earlier windows that a comparison needs. */
        const val MIN_HISTORY = 500
        const val MAX_BARS = 12_000
        /** Samples that the mean of the larger group is worth. */
        private const val PULL = 30
        /** The state of every bar when states make no difference. */
        private const val ANY = ""
        private const val RECENT = 1_000
        private const val SHIFT_BARS = 3_000
        private const val MAX_SEEDS = 1_200
        private const val SHIFTS = 999
        private const val SEED = 20_261_223L

        /** Null when the history is too short. */
        fun of(series: MarketSeries, tradedVolume: Boolean): PatternStudy? = TimingStudy.of(series, tradedVolume)?.let { PatternStudy(series, it) }
    }
}
