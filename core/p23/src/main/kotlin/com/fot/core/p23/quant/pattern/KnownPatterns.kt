package com.fot.core.p23.quant.pattern

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcKind
import com.fot.core.strategy.smc.SmcSwing
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PatternFamily(val label: String) { CHART("Chart patterns"), HARMONIC("Harmonic patterns"), STRUCTURE("Market structure"), CANDLES("Candle patterns") }

/** Patterns that traders have names for. [rule] says when one is there and what it claims; the opposite direction is the mirror image. */
enum class KnownPattern(val label: String, val family: PatternFamily, val rule: String) {
    DOUBLE("Double top or bottom", PatternFamily.CHART, "Two highs at nearly the same price after a rise. A close below the low between them says that the price falls."),
    HEAD_SHOULDERS("Head and shoulders", PatternFamily.CHART, "Three highs, the middle one the highest. A close below the line through the two lows says that the price falls."),
    TRIANGLE("Triangle", PatternFamily.CHART, "Two highs and two lows that come closer. The price goes on in the direction in which it closes outside."),
    WEDGE("Wedge", PatternFamily.CHART, "Rising highs and rising lows that come closer. A close below the lower line says that the price falls."),
    RECTANGLE("Rectangle", PatternFamily.CHART, "Two highs at one price and two lows at another. The price goes on in the direction in which it closes outside."),
    BROADENING("Broadening range", PatternFamily.CHART, "Highs and lows that move apart. The price goes on in the direction in which it closes outside."),
    FLAG("Flag", PatternFamily.CHART, "A strong rise and a pause that gives back less than half of it. A close above the rise says that it goes on."),
    GARTLEY("Gartley", PatternFamily.HARMONIC, "XABCD with B near 0.618 of XA. The price turns at 0.786 of XA."),
    BAT("Bat", PatternFamily.HARMONIC, "XABCD with B at 0.382 to 0.5 of XA. The price turns at 0.886 of XA."),
    BUTTERFLY("Butterfly", PatternFamily.HARMONIC, "XABCD with B near 0.786 of XA. The price turns at 1.27 of XA."),
    CRAB("Crab", PatternFamily.HARMONIC, "XABCD with B at 0.382 to 0.618 of XA. The price turns at 1.618 of XA."),
    EQUAL_LEGS("AB = CD", PatternFamily.HARMONIC, "Two legs of the same size. The price turns where the second one is as long as the first."),
    STRUCTURE_BREAK("Break of structure (BOS)", PatternFamily.STRUCTURE, "A close beyond a swing in the direction of the last break. The price goes on."),
    CHARACTER_CHANGE("Change of character (CHOCH)", PatternFamily.STRUCTURE, "A close beyond a swing against the direction of the last break. The price goes on in the new direction."),
    SWEEP("Liquidity sweep", PatternFamily.STRUCTURE, "A bar goes beyond a swing and closes back inside. The price turns."),
    GAP_RETURN("Return to a fair value gap", PatternFamily.STRUCTURE, "The price comes back to a gap of three bars for the first time. It turns there and goes on in the direction of the gap."),
    BLOCK_RETURN("Return to an order block", PatternFamily.STRUCTURE, "The price comes back to the last opposite bar before a strong one for the first time. It turns there."),
    ENGULFING("Engulfing bar", PatternFamily.CANDLES, "At the lowest price of 10 bars, a rising bar has a larger body than the falling one before and closes above its open. The price rises."),
    PIN_BAR("Hammer or shooting star", PatternFamily.CANDLES, "At the lowest price of 10 bars, a bar with a long lower wick closes in its upper third. The price rises."),
    STAR("Morning or evening star", PatternFamily.CANDLES, "At the lowest price of 10 bars, a large falling bar, a small one, and a rising one that closes above the middle of the first. The price rises."),
    THREE_BARS("Three soldiers or crows", PatternFamily.CANDLES, "Three rising bars in a row with large bodies. The price goes on."),
    INSIDE_BREAK("Break of an inside bar", PatternFamily.CANDLES, "A bar stays inside the one before, and the next closes outside. The price goes on in that direction."),
    ;
    /** True when the pattern is made of swings, so the asked size changes it. */
    val sized: Boolean get() = family == PatternFamily.CHART || family == PatternFamily.HARMONIC
}

/** One corner of a pattern. */
class PatternPoint(val bar: Int, val price: Double)

/**
 * A pattern that was known at the close of bar [knownAt] and not earlier, although its corners are older.
 * [up] is what the pattern claims about the price after that.
 */
class PatternEvent(val kind: KnownPattern, val up: Boolean, val knownAt: Int, /** Oldest first. */ val points: List<PatternPoint>) {
    val delay: Int get() = knownAt - points.last().bar
}

/**
 * Finds patterns with a name in the order of time. A swing counts from the bar that confirmed it, and what later bars
 * do never adds, moves or removes a pattern of the past. The chart patterns follow the corners of Lo, Mamaysky and
 * Wang (2000), but what is "the same price" depends on the height of the pattern, and a close outside must confirm it. The
 * ratios of the harmonic patterns are the usual ones with a tolerance of [RATIO]. Prices are read with a sign, so every
 * rule is written once and its mirror image follows.
 */
object KnownPatterns {
    const val MIN_SIZE = 8
    const val MAX_SIZE = 120
    /** Part of the height of a pattern within which two prices are the same. */
    private const val SAME = 0.15
    /** The height of a pattern in average ranges. Smaller ones are noise. */
    private const val MIN_HEIGHT = 2.0
    private const val POLE = 4.0
    private const val RATIO = 0.05

    private class Harmonic(val kind: KnownPattern, val b: ClosedFloatingPointRange<Double>, val d: Double, val cd: ClosedFloatingPointRange<Double>)
    private val harmonics = listOf(
        Harmonic(KnownPattern.GARTLEY, 0.618..0.618, 0.786, 1.13..1.618),
        Harmonic(KnownPattern.BAT, 0.382..0.5, 0.886, 1.618..2.618),
        Harmonic(KnownPattern.BUTTERFLY, 0.786..0.786, 1.27, 1.618..2.24),
        Harmonic(KnownPattern.CRAB, 0.382..0.618, 1.618, 2.24..3.618),
    )

    /**
     * A pattern whose corners are there. It becomes an event when the price closes beyond [line], and ends without one when it
     * closes beyond [stop] first. With a [corner] the price only has to touch the line, and must not close beyond that last corner before.
     */
    private class Waiting(val kind: KnownPattern, val up: Boolean, val points: List<PatternPoint>, val until: Int, val stop: Double, val corner: Double? = null, val line: (Int) -> Double)

    fun swingBars(size: Int): Int = max(2, size / 8)

    /** Average range of 14 bars; 0 where it is not known yet. */
    internal fun ranges(candles: List<Candle>): DoubleArray =
        IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to 14.0)))!!.output("atr")!!.let { r -> DoubleArray(r.size) { r[it] ?: 0.0 } }

    /** [size] is about how many bars a chart pattern has. */
    fun find(candles: List<Candle>, size: Int, stop: () -> Boolean = { false }): List<PatternEvent> {
        require(size in MIN_SIZE..MAX_SIZE) { "A pattern has $MIN_SIZE to $MAX_SIZE bars." }
        if (candles.size < 20) return emptyList()
        val range = ranges(candles)
        val found = ArrayList<PatternEvent>()
        swings(candles, range, size, stop, found)
        for (up in listOf(true, false)) {
            val side = Side(candles, range, if (up) 1.0 else -1.0)
            side.flags(size, found)
            side.bars(found)
        }
        structure(candles, found)
        return found.distinctBy { Triple(it.kind, it.up, it.knownAt) }.sortedWith(compareBy({ it.knownAt }, { it.kind.ordinal }, { it.up }))
    }

    private fun structure(candles: List<Candle>, found: MutableList<PatternEvent>) {
        for (e in SmcDetector.detectStructure(candles) + SmcDetector.detectLiquidity(candles)) {
            val kind = when (e.kind) {
                SmcKind.BOS -> KnownPattern.STRUCTURE_BREAK
                SmcKind.CHOCH -> KnownPattern.CHARACTER_CHANGE
                SmcKind.LIQUIDITY_SWEEP -> KnownPattern.SWEEP
                else -> continue
            }
            found += PatternEvent(kind, e.direction == Direction.LONG, e.toIndex, listOf(PatternPoint(e.fromIndex, e.priceLevels.first())))
        }
        for (z in SmcDetector.findZoneReturns(candles)) found += PatternEvent(if (z.kind == SmcKind.ORDER_BLOCK) KnownPattern.BLOCK_RETURN else KnownPattern.GAP_RETURN, z.bullish, z.touchIndex,
            listOf(PatternPoint(z.fromIndex, z.zone.low), PatternPoint(z.madeIndex, z.zone.high)))
    }

    private fun swings(candles: List<Candle>, range: DoubleArray, size: Int, stop: () -> Boolean, found: MutableList<PatternEvent>) {
        val k = swingBars(size)
        // A bar that is both a swing high and a swing low has no order of its two prices.
        val confirmed = SmcDetector.findSwings(candles, k).groupBy { it.index + k }.mapValues { (_, s) -> s.singleOrNull() }
        val corners = ArrayList<SmcSwing>()
        val waiting = ArrayList<Waiting>()
        for (t in candles.indices) {
            if (t % 500 == 0 && stop()) throw InterruptedException("Stopped.")
            val close = candles[t].close
            confirmed[t]?.let { s ->
                val last = corners.lastOrNull()
                if (last == null || last.isHigh != s.isHigh) corners += s
                else if (if (s.isHigh) s.price > last.price else s.price < last.price) corners[corners.lastIndex] = s
                if (corners.last() === s && range[t] > 0) {
                    Side(candles, range, 1.0).ranges(corners, t, size, waiting)
                    for (up in listOf(true, false)) Side(candles, range, if (up) 1.0 else -1.0).run { tops(corners, t, size, waiting); legs(corners, t, size, waiting) }
                }
            }
            waiting.removeAll { w ->
                val sign = if (w.up) 1.0 else -1.0
                val line = w.line(t)
                val over = t > w.until || sign * close < sign * w.stop || w.corner != null && sign * close > sign * w.corner
                val there = !over && if (w.corner != null) sign * (if (w.up) candles[t].low else candles[t].high) <= sign * line else sign * close > sign * line
                if (there) found += PatternEvent(w.kind, w.up, t, if (w.corner != null) w.points + PatternPoint(t, line) else w.points)
                over || there
            }
        }
    }

    /** The market as it is, or upside down when [sign] is -1. All rules below speak of the market as this class shows it. */
    private class Side(private val candles: List<Candle>, private val range: DoubleArray, private val sign: Double) {
        private val up = sign > 0
        private fun high(i: Int) = if (up) candles[i].high else -candles[i].low
        private fun low(i: Int) = if (up) candles[i].low else -candles[i].high
        private fun open(i: Int) = sign * candles[i].open
        private fun close(i: Int) = sign * candles[i].close
        private fun point(bar: Int, value: Double) = PatternPoint(bar, sign * value)
        private fun value(s: SmcSwing) = sign * s.price
        private fun top(s: SmcSwing) = s.isHigh == up

        /** Tops that end a rise: they claim that the price falls. */
        fun tops(corners: List<SmcSwing>, t: Int, size: Int, waiting: MutableList<Waiting>) {
            fun c(back: Int) = corners.getOrNull(corners.lastIndex - back)
            if (!top(c(0)!!)) return
            val (h2, l1, h1, before) = List(4) { c(it) ?: return }
            fun add(kind: KnownPattern, points: List<SmcSwing>, highest: Double, line: (Int) -> Double) {
                waiting += Waiting(kind, !up, points.map { PatternPoint(it.index, it.price) }, t + size, sign * highest) { sign * line(it) }
            }
            val height = (value(h1) + value(h2)) / 2 - value(l1)
            if (height >= MIN_HEIGHT * range[t] && abs(value(h1) - value(h2)) <= SAME * height && value(h1) - value(before) >= 1.5 * height)
                add(KnownPattern.DOUBLE, listOf(h1, l1, h2), max(value(h1), value(h2))) { value(l1) }
            // Now the last high is the right shoulder, and the one before it the head.
            val left = c(4) ?: return
            val first = c(5) ?: return
            val neck = line(before, l1)
            val tall = value(h1) - neck(h1.index)
            if (tall >= MIN_HEIGHT * range[t] && value(h1) - max(value(left), value(h2)) >= SAME * tall && abs(value(left) - value(h2)) <= 2 * SAME * tall &&
                abs(value(before) - value(l1)) <= 2 * SAME * tall && value(first) < min(value(before), value(l1)))
                add(KnownPattern.HEAD_SHOULDERS, listOf(left, before, h1, l1, h2), value(h2), neck)
        }

        private fun line(a: SmcSwing, b: SmcSwing): (Int) -> Double = { bar -> value(a) + (value(b) - value(a)) * (bar - a.index) / (b.index - a.index) }

        /** Two highs and two lows between which the price stays. Only for the market as it is. */
        fun ranges(corners: List<SmcSwing>, t: Int, size: Int, waiting: MutableList<Waiting>) {
            val last = corners.takeLast(4).takeIf { it.size == 4 } ?: return
            val highs = last.filter { it.isHigh }
            val lows = last.filterNot { it.isHigh }
            val upper = line(highs[0], highs[1])
            val lower = line(lows[0], lows[1])
            val (a, b) = last.first().index to last.last().index
            val before = upper(a) - lower(a)
            val after = upper(b) - lower(b)
            val height = max(before, after)
            if (min(before, after) <= 0 || height < MIN_HEIGHT * range[t]) return
            val rise = (upper(b) - upper(a)) / height
            val lift = (lower(b) - lower(a)) / height
            val points = last.map { PatternPoint(it.index, it.price) }
            val narrow = after <= 0.75 * before
            fun add(kind: KnownPattern, claimsUp: Boolean) {
                // Lines that come closer end where they meet.
                val meet = if (narrow) b + ((b - a) * after / (before - after)).toInt() else Int.MAX_VALUE
                waiting += Waiting(kind, claimsUp, points, min(t + size, meet), if (claimsUp) lows.minOf { it.price } else highs.maxOf { it.price }, line = if (claimsUp) upper else lower)
            }
            when {
                abs(rise) <= SAME && abs(lift) <= SAME -> { add(KnownPattern.RECTANGLE, true); add(KnownPattern.RECTANGLE, false) }
                narrow && rise <= SAME && lift >= -SAME -> { add(KnownPattern.TRIANGLE, true); add(KnownPattern.TRIANGLE, false) }
                narrow -> add(KnownPattern.WEDGE, rise < 0)
                before <= 0.75 * after && rise >= -SAME && lift <= SAME -> { add(KnownPattern.BROADENING, true); add(KnownPattern.BROADENING, false) }
            }
        }

        /** Falling last legs after which the price should rise: X low, A high, B low, C high, and D is still to come. */
        fun legs(corners: List<SmcSwing>, t: Int, size: Int, waiting: MutableList<Waiting>) {
            fun c(back: Int) = corners.getOrNull(corners.lastIndex - back)
            if (!top(c(0)!!)) return
            val (cc, b, a) = List(3) { c(it) ?: return }
            val ab = value(a) - value(b)
            val back = (value(cc) - value(b)) / ab
            if (back !in 0.382 - RATIO..0.886 + RATIO) return
            val lowest = (cc.index + 1 until t).minOfOrNull(::low) ?: Double.POSITIVE_INFINITY
            fun add(kind: KnownPattern, points: List<SmcSwing>, d: Double, stop: Double) {
                // When the price was there before the last corner was known, nobody could have acted on it.
                if (lowest > d) waiting += Waiting(kind, up, points.map { PatternPoint(it.index, it.price) }, t + 2 * size, sign * stop, cc.price) { sign * d }
            }
            if (ab >= MIN_HEIGHT * range[t]) (value(cc) - ab).let { d -> add(KnownPattern.EQUAL_LEGS, listOf(a, b, cc), d, d - SAME * ab) }
            val x = c(3) ?: return
            val xa = value(a) - value(x)
            if (xa < MIN_HEIGHT * range[t]) return
            for (h in harmonics) {
                val d = value(a) - h.d * xa
                val long = (value(cc) - d) / (value(cc) - value(b))
                if (ab / xa in h.b.start - RATIO..h.b.endInclusive + RATIO && d < value(b) && long in h.cd.start - RATIO..h.cd.endInclusive + RATIO)
                    add(h.kind, listOf(x, a, b, cc), d, value(a) - max(1.0, h.d + SAME) * xa)
            }
        }

        /** A strong rise, a pause below its end, and the first close above it. */
        fun flags(size: Int, found: MutableList<PatternEvent>) {
            val pause = max(3, size / 8)
            for (t in size + size / 2 + 14 until candles.size) {
                var top = t - size
                for (i in t - size + 1 until t) if (high(i) >= high(top)) top = i
                if (t - top < pause || close(t) <= high(top)) continue
                val start = (top - size / 2..top).minByOrNull(::low)!!
                val pole = high(top) - low(start)
                val lowest = (top + 1 until t).minByOrNull(::low)!!
                if (range[start] > 0 && pole >= POLE * range[start] && low(lowest) >= high(top) - pole / 2)
                    found += PatternEvent(KnownPattern.FLAG, up, t, listOf(point(start, low(start)), point(top, high(top)), point(lowest, low(lowest))))
            }
        }

        fun bars(found: MutableList<PatternEvent>) {
            fun body(i: Int) = abs(close(i) - open(i))
            fun rises(i: Int) = close(i) > open(i)
            fun falls(i: Int) = close(i) < open(i)
            for (t in 14 until candles.size) {
                val size = range[t]
                if (!(size > 0)) continue
                fun add(kind: KnownPattern, corner: Int = t) { found += PatternEvent(kind, up, t, listOf(point(corner, low(corner)))) }
                val lowest = (t - 9..t).minByOrNull(::low)!!
                if (lowest >= t - 1 && falls(t - 1) && body(t - 1) >= 0.2 * size && rises(t) && body(t) > body(t - 1) && close(t) > open(t - 1)) add(KnownPattern.ENGULFING, lowest)
                val whole = high(t) - low(t)
                if (lowest == t && whole >= size && min(open(t), close(t)) - low(t) >= 0.6 * whole && close(t) >= high(t) - whole / 3) add(KnownPattern.PIN_BAR)
                if (lowest >= t - 2 && falls(t - 2) && body(t - 2) >= 0.6 * size && body(t - 1) <= 0.3 * body(t - 2) && rises(t) && close(t) > (open(t - 2) + close(t - 2)) / 2) add(KnownPattern.STAR, lowest)
                if ((t - 2..t).all { rises(it) && body(it) >= 0.5 * size } && close(t) > close(t - 1) && close(t - 1) > close(t - 2)) add(KnownPattern.THREE_BARS, t - 2)
                if (high(t - 1) <= high(t - 2) && low(t - 1) >= low(t - 2) && close(t) > high(t - 2)) add(KnownPattern.INSIDE_BREAK, t - 1)
            }
        }
    }
}
