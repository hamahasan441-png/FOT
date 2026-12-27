package com.fot.core.p23.omega.snrz

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The supports and resistances of one bar size, read from the closes as on a line chart. It is fed bar by bar and never looks
 * ahead, so the past, a replay and the live chart give the same zones.
 */
internal class SnrzTracker(val frame: SnrzFrame) {
    /** A turn of the line of closes. It is known only after the price moved [TURN] average ranges away from it. */
    class Swing(val index: Int, val price: Double, val high: Boolean)

    private val bars = ArrayList<Candle>()
    private val swings = ArrayList<Swing>()
    val zones = ArrayList<Zone>()
    /** The average true range of 14 bars, or 0 while there are too few. */
    var atr = 0.0; private set
    /** The side of the last close beyond the last turn. */
    var trend = Direction.NEUTRAL; private set
    val size: Int get() = bars.size
    val last: Candle? get() = bars.lastOrNull()

    private var rising: Boolean? = null
    private var top = 0
    private var bottom = 0
    private var lastHigh: Double? = null
    private var lastLow: Double? = null

    fun endMs(index: Int) = bars[index].openTimeEpochMs + frame.ms

    fun push(b: Candle) {
        val before = bars.lastOrNull()
        bars += b
        val i = bars.lastIndex
        val range = if (before == null) b.high - b.low else max(b.high, before.close) - min(b.low, before.close)
        atr = when { i < WARM - 1 -> { ranges += range; 0.0 }; i == WARM - 1 -> (ranges + range) / WARM; else -> (atr * (WARM - 1) + range) / WARM }
        if (atr <= 0.0) { top = i; bottom = i; return }
        for (z in zones) z.follow(b, i)
        zones.removeAll { it.dead || i - it.born > MAX_AGE }
        lastHigh?.let { if (b.close > it) trend = Direction.LONG }
        lastLow?.let { if (b.close < it) trend = Direction.SHORT }
        turn(i)
    }
    private var ranges = 0.0

    private fun close(i: Int) = bars[i].close

    private fun turn(i: Int) {
        val c = close(i)
        val far = TURN * atr
        if (rising != false && c >= close(top)) top = i
        if (rising != true && c <= close(bottom)) bottom = i
        if (rising != false && close(top) - c >= far) swing(Swing(top, close(top), true), i)
        else if (rising != true && c - close(bottom) >= far) swing(Swing(bottom, close(bottom), false), i)
    }

    private fun swing(s: Swing, i: Int) {
        rising = !s.high
        if (s.high) { lastHigh = s.price; bottom = (s.index + 1..i).minBy(::close) } else { lastLow = s.price; top = (s.index + 1..i).maxBy(::close) }
        for (z in zones) z.moved(s)
        val support = !s.high
        val (edges, area) = area(s, i)
        // The other turns that a movement away from here has to take. In a fall each earlier high stands above the later one.
        val ahead = ArrayList<Double>()
        for (o in swings.asReversed()) if (o.high == support && (if (support) o.price > (ahead.lastOrNull() ?: s.price) else o.price < (ahead.lastOrNull() ?: s.price))) { ahead += o.price; if (ahead.size == AHEAD) break }
        zones += Zone(support, edges.first, edges.second, area, s.index, i, s.price, ahead)
        // The turn before the last movement was taken, and the pullback did not come back to it: the space between is a gap.
        val old = swings.getOrNull(swings.size - 3)
        if (old != null && old.high == support) {
            val space = if (support) s.price - old.price else old.price - s.price
            if (space in GAP_MIN * atr..GAP_MAX * atr) zones += Zone(support, min(s.price, old.price), max(s.price, old.price), SnrzArea.GAP, s.index, i, s.price, emptyList())
        }
        swings += s
        if (zones.size > MAX_ZONES) zones.subList(0, zones.size - MAX_ZONES).clear()
    }

    /** The two edges of a zone by the five ways of the course. A candle is used only where no second support or resistance is near. */
    private fun area(s: Swing, known: Int): Pair<Pair<Double, Double>, SnrzArea> {
        val p = s.price
        val support = !s.high
        val near = 0.1 * atr..0.8 * atr
        fun turns(j: Int) = j in 1 until known && (if (support) close(j) < close(j - 1) && close(j) <= close(j + 1) else close(j) > close(j - 1) && close(j) >= close(j + 1))
        for (d in 2..NEAR_BARS) for (j in intArrayOf(s.index - d, s.index + d)) {
            val inside = if (support) close(j.coerceIn(0, known)) - p else p - close(j.coerceIn(0, known))
            if (turns(j) && inside in near) return edges(p, close(j)) to SnrzArea.SAME_SIDE
        }
        swings.asReversed().take(4).firstOrNull { it.high == support && abs(it.price - p) in near }?.let { return edges(p, it.price) to SnrzArea.FLIPPED }
        // The candle that the movement left from and the first one of the movement: the shorter one is the zone.
        val at = bars[s.index]
        val next = bars[min(s.index + 1, known)]
        val c = if (next.high - next.low < at.high - at.low) next else at
        var low = min(c.low, p)
        var high = max(c.high, p)
        if (high - low > WIDEST * atr) if (support) { low = max(low, p - WIDEST / 2 * atr); high = min(high, low + WIDEST * atr) } else { high = min(high, p + WIDEST / 2 * atr); low = max(low, high - WIDEST * atr) }
        return thick(low, high, support) to SnrzArea.CANDLE
    }

    private fun edges(a: Double, b: Double) = thick(min(a, b), max(a, b), a < b)
    private fun thick(low: Double, high: Double, support: Boolean) = max(0.0, NARROWEST * atr - (high - low)).let { if (support) low to high + it else low - it to high }

    /** One zone and what happened to it. */
    inner class Zone(val support: Boolean, val low: Double, val high: Double, val area: SnrzArea, val born: Int, val known: Int, private val level: Double, private val ahead: List<Double>) {
        var up = support; private set
        var dead = false; private set
        private var breaks = 0
        private var valid = false
        private var two = false
        private var inverted = false
        private var po2 = false
        private var po2Before = false
        var big = false; private set
        var touches = 0; private set
        /** The last bar that reached it on a return, or -1. */
        var touchedAt = -1; private set
        /** The price left it far enough that the next bar in it is a new return. */
        var left = false; private set
        var since = known; private set
        /** The furthest price against the zone since the return began. */
        var wick = if (support) low else high; private set
        private var firstEnd: Double? = null
        private var pullback: Double? = null
        /** The furthest close in the direction of the zone since it was broken, and the one from which the first return came. */
        private var reach = level
        private var from: Double? = null

        private val near get() = if (up) high else low
        val topic: SnrzTopic? get() = when {
            area == SnrzArea.GAP -> SnrzTopic.GAP
            breaks == 0 -> if (valid) SnrzTopic.VALID else if (two) SnrzTopic.TWO_BREAKS else null
            breaks == 1 -> if (po2) SnrzTopic.PO2 else if (inverted) SnrzTopic.INVERSION else SnrzTopic.FLIP
            else -> if (po2Before) SnrzTopic.PO2_INVERSION else SnrzTopic.FALSE_BREAKOUT
        }
        val spent get() = touches > MAX_TOUCHES || touches == MAX_TOUCHES && left

        /** [a] lies further in the direction of the zone than [b]. */
        private fun beyond(a: Double, b: Double) = if (up) a > b else a < b
        fun reached(b: Candle) = if (up) b.low <= high else b.high >= low
        /** The space between [price] and the nearer edge, in the direction of the zone. Negative inside and behind it. */
        fun gone(price: Double) = if (up) price - high else low - price
        fun behind(price: Double) = if (up) low - price else price - high

        fun follow(b: Candle, i: Int) {
            if (behind(b.close) > 0) {
                if (area == SnrzArea.GAP || breaks == 2) { dead = true; return }
                breaks++
                if (breaks == 1) inverted = valid else po2Before = po2
                up = !up; po2 = false; from = null; reach = b.close
                wick = if (up) b.low else b.high
                again(i)
                left = false
                return
            }
            if (left && reached(b)) { touches++; left = false; wick = if (up) b.low else b.high; if (touches == 1) from = reach }
            if (!left && reached(b)) { if (touches > 0) touchedAt = i; wick = if (up) min(wick, b.low) else max(wick, b.high) }
            if (gone(b.close) >= LEFT * atr) left = true
            if (beyond(b.close, reach)) reach = b.close
            if (breaks == 0 && area != SnrzArea.GAP) {
                val f = firstEnd
                val p = pullback
                if (!valid && f != null && p != null && beyond(b.close, f)) { valid = true; big = abs(f - level) >= BIG * atr || abs(b.close - p) >= BIG * atr; again(i) }
                if (!two && ahead.count { beyond(b.close, it) } >= 2) { two = true; if (!valid) again(i) }
            }
            // The first return failed against the zone and then broke the turn that it came from: the second return is the strong one.
            if (breaks == 1 && inverted && !po2 && touches == 1 && from?.let { beyond(b.close, it) } == true) { po2 = true; since = i }
        }

        private fun again(i: Int) { since = i; touches = 0; touchedAt = -1 }

        /** A turn after the zone. The first one away from it ends the first movement; the next one is the small pullback, when it stays outside. */
        fun moved(s: Swing) {
            if (valid || breaks > 0 || s.index <= born) return
            if (s.high == support) { if (firstEnd == null) { firstEnd = s.price; pullback = null } }
            else if (firstEnd != null) { if (gone(s.price) > 0) { if (pullback == null) pullback = s.price } else firstEnd = null }
        }

        fun view() = SnrzZone("${frame.name}-${bars[born].openTimeEpochMs}-${if (area == SnrzArea.GAP) "G" else if (support) "S" else "R"}", frame, if (up) Direction.LONG else Direction.SHORT, low, high, topic, area, support, big, touches, spent,
            bars[born].openTimeEpochMs, endMs(known), endMs(since))
    }

    companion object {
        const val WARM = 14
        /** All of these were fixed before anything was measured. They are in average ranges of 14 bars. */
        const val TURN = 1.0
        const val LEFT = 0.5
        const val BIG = 3.0
        const val NARROWEST = 0.15
        const val WIDEST = 1.0
        const val GAP_MIN = 0.3
        const val GAP_MAX = 3.0
        private const val NEAR_BARS = 6
        private const val AHEAD = 4
        const val MAX_TOUCHES = 2
        const val MAX_AGE = 400
        private const val MAX_ZONES = 120
    }
}
