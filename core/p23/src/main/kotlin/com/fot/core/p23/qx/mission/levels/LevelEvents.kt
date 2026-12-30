package com.fot.core.p23.qx.mission.levels

import com.fot.core.model.Candle
import com.fot.core.model.asOneBar
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.DAY
import com.fot.core.p23.marketdata.ExpectedClosureRule
import kotlinx.serialization.Serializable
import kotlin.math.abs

enum class LevelSource { PREVIOUS_SESSION, ASIA, H1_PIVOT }

@Serializable
enum class LevelOutcome { NO_TOUCH, BOUNCE, BREAK, UNRESOLVED }

internal data class Level(
    val source: LevelSource, val support: Boolean, val price: Double, val formed: Long, val active: Long,
) {
    val sign get() = if (support) 1 else -1
    val id get() = "${source.name}/$formed/$active/$sign"
    fun distance(value: Double) = sign * (value - price)
    fun edge(bar: Candle) = distance(if (support) bar.low else bar.high)
}

/** Only information available when the approach bar closed. Target labels live in a separate record. */
internal data class Approach(
    val index: Int, val at: Long, val level: Level, val atr: Double, val distance: Double,
    val m15: Double, val h1: Double, val body: Double, val gap: Int,
) {
    val id get() = "${level.id}/$at"
    val regime get() = when { h1 > 0.5 -> "with trend"; h1 < -0.5 -> "against trend"; else -> "range" }
    fun inputs() = doubleArrayOf(distance, body, m15, h1, gap.toDouble(), if (level.source == LevelSource.H1_PIVOT) 1.0 else 0.0)
}

internal data class Observed(val approach: Approach, val touch: Int?, val end: Int, val outcome: LevelOutcome?, val censored: String = "")

internal data class LevelSample(
    val bars: List<Candle>, val events: List<Observed>, val overlaps: Int, val invalidated: Int,
    val gaps: Int, val days: List<Long>, val trend: List<Decision>,
) {
    private fun lowerBound(at: Long): Int =
        bars.binarySearchBy(at) { it.openTimeEpochMs }.let { if (it >= 0) it else -it - 1 }

    /** Require enough *observed* closed bars even across weekends or sparse sessions.
     * Times in these calculations are metadata, never prices, targets or trade outcomes. */
    fun after(boundary: Long): Long {
        val i = lowerBound(boundary) + LevelEvents.PURGE_BARS - 1
        val last = bars.getOrNull(i) ?: return Long.MAX_VALUE
        return maxOf(boundary + LevelEvents.PURGE, last.openTimeEpochMs + BAR)
    }

    fun before(boundary: Long): Long {
        val i = lowerBound(boundary) - LevelEvents.PURGE_BARS
        val first = bars.getOrNull(i) ?: return Long.MIN_VALUE
        return minOf(boundary - LevelEvents.PURGE, first.openTimeEpochMs)
    }
}

internal object LevelEvents {
    private const val HOUR = 12 * BAR
    private const val ASIA = 8 * HOUR
    private const val ATR = 14
    private const val EPS = 1e-10
    private const val MAX_AGE = 3 * DAY
    // Up to 6 bars to touch, 11 more to confirm, 6 for a retest, 12 holding,
    // a delayed entry, a delayed exit and one additional complete bar at the boundary.
    const val PURGE_BARS = 6 + 11 + 6 + 12 + 1 + 1 + 1
    const val PURGE = PURGE_BARS * BAR

    /** Complete UTC buckets only. A hole cannot turn an old partial candle into current context. */
    fun completed(c: List<Candle>, i: Int, count: Int): Candle? {
        val first = i - count + 1
        if (first < 0 || (c[i].openTimeEpochMs + BAR) % (count * BAR) != 0L ||
            c[i].openTimeEpochMs - c[first].openTimeEpochMs != (count - 1) * BAR) return null
        return c.subList(first, i + 1).asOneBar()
    }

    /** Nds three-candle geometry. It becomes knowable at the third close, never at the middle candle. */
    fun imbalance(c: List<Candle>, i: Int): Int = when {
        i < 2 || c[i].openTimeEpochMs - c[i - 2].openTimeEpochMs != 2 * BAR -> 0
        c[i].low > c[i - 2].high -> 1
        c[i].high < c[i - 2].low -> -1
        else -> 0
    }

    private class Active(val level: Level, var closest: Double = Double.POSITIVE_INFINITY, var used: Long = -1)
    private class Session(val start: Long) {
        var count = 0
        var high: Candle? = null
        var low: Candle? = null
        fun add(b: Candle) {
            count++
            if (high == null || b.high > high!!.high) high = b
            if (low == null || b.low < low!!.low) low = b
        }
        fun activate(active: MutableList<Active>, source: LevelSource, at: Long, offset: Double) {
            high?.let { active += Active(Level(source, false, it.high + offset, it.openTimeEpochMs, at)) }
            low?.let { active += Active(Level(source, true, it.low - offset, it.openTimeEpochMs, at)) }
        }
    }

    /** One forward pass over M5. A second, isolated pass labels the immutable feature rows. */
    fun sample(c: List<Candle>, calendar: ExpectedClosureRule? = null, placebo: Boolean = false, onProgress: (Int) -> Unit = {}): LevelSample {
        require(c.isNotEmpty())
        val active = mutableListOf<Active>()
        val hours = ArrayDeque<Candle>()
        val approaches = ArrayList<Approach>()
        val trend = ArrayList<Decision>()
        val days = mutableListOf<Long>()
        var session = Session(-1L)
        var asia = session
        var fifteen: Candle? = null
        var atr = 0.0
        var overlaps = 0
        var invalidated = 0
        var gaps = 0
        for (i in c.indices) {
            if (i % 1024 == 0) onProgress(i)
            val b = c[i]
            val t = b.openTimeEpochMs
            val end = t + BAR
            val before = c.getOrNull(i - 1)
            require(t % BAR == 0L && (before == null || before.openTimeEpochMs < t)) { "M5 bars are duplicated, out of order or off the UTC grid." }
            require(b.high.isFinite() && b.low > 0 && b.open in b.low..b.high && b.close in b.low..b.high) { "Invalid M5 prices." }
            val day = t - t % DAY
            if (day != session.start) {
                active.removeAll { it.level.source != LevelSource.H1_PIVOT || t - it.level.active >= MAX_AGE }
                val expected = if (session.count == 0) 0L else DAY / BAR - (calendar?.closedBars(session.start, BAR, DAY / BAR) ?: 0L)
                if (session.count > 0 && day - session.start <= 4 * DAY && session.count.toLong() == expected)
                    session.activate(active, LevelSource.PREVIOUS_SESSION, session.start + DAY, if (placebo) atr else 0.0)
                session = Session(day)
                asia = Session(day)
                days += day
            }
            if (before != null && t != before.openTimeEpochMs + BAR) {
                gaps++
                val missing = (t - before.openTimeEpochMs) / BAR - 1
                val closed = calendar?.closedBars(before.openTimeEpochMs + BAR, BAR, missing) ?: 0L
                if (closed != missing) {
                    // Unknown prices may have touched an active level. Do not retain it across the hole.
                    invalidated += active.size
                    active.clear()
                }
                hours.clear()
                fifteen = null
            }
            session.add(b)
            if (t - day < ASIA) asia.add(b)
            val previous = before?.close ?: b.close
            val tr = maxOf(b.high - b.low, abs(b.high - previous), abs(b.low - previous))
            atr = if (i < ATR) atr + tr / ATR else (atr * (ATR - 1) + tr) / ATR
            if (end % (3 * BAR) == 0L) fifteen = completed(c, i, 3)
            if (end % HOUR == 0L) {
                val complete = completed(c, i, 12)
                if (complete != null) {
                    hours.addLast(complete)
                    if (hours.size > 5) hours.removeFirst()
                } else hours.clear()
            }

            val m15 = fifteen
            val h1 = hours.lastOrNull()
            var best: Approach? = null
            val iterator = active.iterator()
            while (iterator.hasNext()) {
                val zone = iterator.next()
                val level = zone.level
                zone.closest = minOf(zone.closest, level.edge(b))
                if (zone.closest <= EPS || t >= level.active + MAX_AGE) {
                    iterator.remove()
                    invalidated++
                    continue
                }
                if (zone.used == day || i < ATR - 1 || atr <= EPS || m15 == null || h1 == null) continue
                val distance = level.distance(b.close) / atr
                // Recheck the whole path since activation against today's frozen zone.
                if (distance <= 0.10 + EPS || distance > 0.50 + EPS || zone.closest / atr <= 0.10 + EPS) continue
                val sign = level.sign
                fun body(x: Candle) = (sign * (x.close - x.open) / atr).coerceIn(-20.0, 20.0)
                val row = Approach(i, end, level, atr, distance, body(m15), body(h1), body(b), sign * imbalance(c, i))
                zone.used = day
                // A simultaneous approach gets one prediction, nearest first, ties by stable identity.
                if (best != null) overlaps++
                if (best == null || distance < best.distance || distance == best.distance && row.id < best.id) best = row
            }
            best?.let(approaches::add)
            // Benchmarks have their own clock and never see a level or a target.
            if (end % HOUR == 0L && i >= ATR && atr > EPS && h1 != null && abs(h1.close - h1.open) >= atr) {
                trend += Decision("trend/$end", end, if (h1.close > h1.open) 1 else -1, atr)
            }
            if (end == day + ASIA && asia.count == (ASIA / BAR).toInt())
                asia.activate(active, LevelSource.ASIA, end, if (placebo) atr else 0.0)
            // The centre is confirmed by two complete later H1 bars. Add it after processing the closing M5.
            if (end % HOUR == 0L && hours.size == 5) {
                val pivot = hours[2]
                for (support in listOf(true, false)) {
                    val price = if (support) pivot.low else pivot.high
                    val level = Level(LevelSource.H1_PIVOT, support, price, pivot.openTimeEpochMs, end)
                    if (hours.indices.all { it == 2 || level.edge(hours[it]) > EPS })
                        active += Active(if (placebo) level.copy(price = price - level.sign * atr) else level)
                }
            }
        }
        onProgress(c.lastIndex)
        return LevelSample(c, approaches.map { label(c, it) }, overlaps, invalidated, gaps, days, trend)
    }

    fun label(c: List<Candle>, a: Approach): Observed {
        val z = a.level
        var touch: Int? = null
        var broken = 0
        for (i in a.index + 1..a.index + 17) {
            val b = c.getOrNull(i) ?: return Observed(a, touch, i - 1, null, "truncated")
            if (b.openTimeEpochMs != c[i - 1].openTimeEpochMs + BAR) return Observed(a, touch, i - 1, null, "missing bar")
            if (touch == null) {
                if (z.edge(b) <= 0.10 * a.atr + EPS && z.distance(if (z.support) b.high else b.low) >= -0.10 * a.atr - EPS) {
                    touch = i
                } else if (i == a.index + 6) return Observed(a, null, i, LevelOutcome.NO_TOUCH)
                else continue
            }
            val close = z.distance(b.close) / a.atr
            if (close >= 0.75 - EPS) return Observed(a, touch, i, LevelOutcome.BOUNCE)
            broken = if (close < -0.10 - EPS) broken + 1 else 0
            if (broken == 2) return Observed(a, touch, i, LevelOutcome.BREAK)
            if (i - touch == 11) return Observed(a, touch, i, LevelOutcome.UNRESOLVED)
        }
        error("Outcome horizon exceeded")
    }
}
