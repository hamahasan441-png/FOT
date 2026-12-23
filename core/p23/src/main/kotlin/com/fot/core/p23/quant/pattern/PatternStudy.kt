package com.fot.core.p23.quant.pattern

import com.fot.core.autonomous.execution.MarketSeries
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
    /** Last bar where the shape was seen. */
    val lastAt: Int?,
) {
    fun holds(checked: Int): Boolean = laterCount >= PatternStudy.MIN_LATER && firstEdge * laterEdge > 0 && shiftedP * checked < 0.05
}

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
            listOf("similar:$size:$likeness:$NEIGHBOURS:$HORIZON") + repeating.map { r -> "shape:$size:$LIKE:$HORIZON:" + r.shape.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it * sqrt(size.toDouble())) } })
    }

    private fun neighbours(shapes: Shapes, t: Int, like: DoubleArray, last: Int, likeness: Likeness): List<Int> {
        val from = shapes.size - 1
        val apart = maxOf(shapes.size / 2, HORIZON)
        if (likeness == Likeness.SHAPE) return Shapes.best(like, from, last, NEIGHBOURS, apart)
        // Warping is measured for the best candidates only. A shape that is far away bar by bar stays out.
        val own = shapes.shape(t)
        return Shapes.best(like, from, last, NEIGHBOURS * 4, apart).map { it to Shapes.warped(own, shapes.shape(it), maxOf(1, shapes.size / 10)) }.sortedBy { it.second }.take(NEIGHBOURS).map { it.first }
    }

    /** Bars at which [shape] was complete, found in the order of time. After a hit the next one must not share its later move. */
    private fun seen(shapes: Shapes, shape: DoubleArray, from: Int, to: Int): List<Int> {
        val out = ArrayList<Int>()
        var t = from
        while (t < to) {
            if (shapes.like(shape, t) >= LIKE) { out += t; t += maxOf(shapes.size / 2, HORIZON + 1) } else t++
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
        val firstMean = (start until firstTo).map { moves[it] }.filter { !it.isNaN() }.average()
        val later = (cut until closes.size - HORIZON - 1).filter { !moves[it].isNaN() }
        val laterMean = later.map { moves[it] }.average()
        return chosen.map { (at, shape, hits) ->
            val firstEdge = hits.sumOf { moves[it] } / hits.size - firstMean
            val all = seen(shapes, shape, cut, closes.size)
            val use = all.filter { !moves[it].isNaN() }
            val edge = if (use.isEmpty()) 0.0 else use.sumOf { moves[it] } / use.size - laterMean
            RepeatingShape(shape, at, hits.size, firstEdge, use.size, edge, shifted(use, cut, closes.size - HORIZON - 1, laterMean, edge * sign(firstEdge), sign(firstEdge)), all.lastOrNull() ?: hits.lastOrNull())
        }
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
        const val NEIGHBOURS = 10
        const val MAX_SHAPES = 5
        const val MIN_FIRST = 30
        const val MIN_LATER = 20
        /** Earlier windows that a comparison needs. */
        const val MIN_HISTORY = 500
        const val MAX_BARS = 12_000
        private const val RECENT = 1_000
        private const val SHIFT_BARS = 3_000
        private const val MAX_SEEDS = 1_200
        private const val SHIFTS = 999
        private const val SEED = 20_261_223L

        /** Null when the history is too short. */
        fun of(series: MarketSeries, tradedVolume: Boolean): PatternStudy? = TimingStudy.of(series, tradedVolume)?.let { PatternStudy(series, it) }
    }
}
