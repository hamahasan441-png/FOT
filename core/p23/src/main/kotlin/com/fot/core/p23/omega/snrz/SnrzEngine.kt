package com.fot.core.p23.omega.snrz

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.asOneBar
import com.fot.core.p23.omega.engine.priceText
import com.fot.core.p23.quant.QuantMath
import java.util.EnumMap
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min

/** The finished bars of one market in several sizes, as they were known at [asOfMs]. */
class SnrzInput(val symbol: String, val feedId: String, val synthetic: Boolean, val bars: Map<SnrzFrame, List<Candle>>, val asOfMs: Long) {
    companion object {
        /**
         * Takes every size that is there and builds the missing larger ones from the largest smaller one. A week begins on Monday
         * at 00:00 UTC. A bar that is not over at [asOfMs] is left out, also a built one. Of each size the newest [most] bars are read.
         */
        fun of(symbol: String, feedId: String, synthetic: Boolean, series: Collection<MarketSeries>, asOfMs: Long, most: Int = Int.MAX_VALUE): SnrzInput {
            val bars = EnumMap<SnrzFrame, List<Candle>>(SnrzFrame::class.java)
            for (s in series) {
                val frame = SnrzFrame.of(s.timeframe) ?: continue
                val until = asOfMs - frame.ms - s.publicationLagMs
                val over = s.candles.binarySearch { if (it.openTimeEpochMs <= until) -1 else 1 }.let { -it - 1 }
                val known = s.candles.subList(maxOf(0, over - most), over)
                if (known.isNotEmpty()) bars[frame] = known
            }
            for (frame in SnrzFrame.entries) if (frame !in bars) {
                val from = bars.keys.lastOrNull { it.minutes < frame.minutes } ?: continue
                build(bars.getValue(from), from, frame).takeLast(most).takeIf { it.isNotEmpty() }?.let { bars[frame] = it }
            }
            return SnrzInput(symbol, feedId, synthetic, bars, asOfMs)
        }

        private const val DAY = 86_400_000L
        /** The first Monday of the clock was 5 January 1970. */
        private fun startOf(ms: Long, frame: SnrzFrame): Long = (if (frame == SnrzFrame.W1) 4 * DAY else 0L).let { Math.floorDiv(ms - it, frame.ms) * frame.ms + it }

        fun build(source: List<Candle>, from: SnrzFrame, to: SnrzFrame): List<Candle> {
            if (source.isEmpty()) return emptyList()
            val end = source.last().openTimeEpochMs + from.ms
            val out = ArrayList<Candle>()
            var at = 0
            while (at < source.size) {
                val start = startOf(source[at].openTimeEpochMs, to)
                var next = at
                while (next < source.size && source[next].openTimeEpochMs < start + to.ms) next++
                // The first one may have begun before the bars that are there, and the last one may still run.
                if ((at > 0 || source[at].openTimeEpochMs == start) && end >= start + to.ms) out += source.subList(at, next).asOneBar(start)
                at = next
            }
            return out
        }
    }
}

enum class SnrzState(val label: String) {
    SIGNAL("Signal runs"), IN_ZONE("In a zone, waiting for the confirmation"), WAITING("Waiting for a zone"), TOO_SHORT("Too few bars");
}

class SnrzFrameView(val frame: SnrzFrame, val bars: Int, val trend: Direction, val price: Double?, val atr: Double, val closedMs: Long, val zones: List<SnrzZone>)

/** What one pair of bar sizes says after its last finished bar. */
class SnrzRouteView(
    val route: SnrzRoute, val state: SnrzState,
    /** The signal that runs, or null. */
    val running: SnrzSignal?,
    /** Every signal on the bars that are there, oldest first, with the running one. */
    val signals: List<SnrzSignal>,
    /** The zone of the analysis that the price is in, or null. */
    val zone: SnrzZone?,
    /** The nearest tradable zones of the analysis. */
    val buy: SnrzZone?, val sell: SnrzZone?,
    val words: String,
)

/** What SNRZ says about one market after its last finished bars. The same bars always give the same report. */
class SnrzReport(val symbol: String, val feedId: String, val synthetic: Boolean, val asOfMs: Long, val frames: Map<SnrzFrame, SnrzFrameView>, val routes: Map<SnrzRoute, SnrzRouteView>) {
    val signals: List<SnrzSignal> get() = routes.values.flatMap { it.signals }.sortedBy { it.closedMs }
}

/**
 * SNRZ on several bar sizes at once. A zone of the analysis is only a place to wait. A signal needs a return of the price to
 * that zone and then, on the bars of the confirmation, a zone of the same side that was made or broken after the return began
 * and that holds when the price comes back to it. Everything is decided at the close of a bar, with what was known then.
 */
class SnrzEngine private constructor(private val input: SnrzInput, routes: Collection<SnrzRoute>) {
    private val trackers = EnumMap<SnrzFrame, SnrzTracker>(SnrzFrame::class.java)
    private val runs = routes.filter { it.analysis in input.bars && it.confirm in input.bars }.map { Run(it) }

    init { for ((frame, _) in input.bars) trackers[frame] = SnrzTracker(frame) }

    private fun run(stop: () -> Boolean): Boolean {
        val frames = input.bars.keys.sortedDescending()
        val at = IntArray(frames.size)
        val lists = frames.map { input.bars.getValue(it) }
        var steps = 0
        while (true) {
            var now = Long.MAX_VALUE
            for (k in frames.indices) lists[k].getOrNull(at[k])?.let { now = min(now, it.openTimeEpochMs + frames[k].ms) }
            if (now == Long.MAX_VALUE) return true
            if (++steps % 512 == 0 && stop()) return false
            // A large bar that ends at the same time as a small one is known when the small one is judged.
            var closed = 0
            for (k in frames.indices) lists[k].getOrNull(at[k])?.let { if (it.openTimeEpochMs + frames[k].ms == now) { trackers.getValue(frames[k]).push(it); at[k]++; closed = closed or (1 shl frames[k].ordinal) } }
            for (r in runs) if (closed and (1 shl r.route.confirm.ordinal) != 0) r.bar(now)
        }
    }

    private fun report(): SnrzReport {
        val views = trackers.mapValues { (frame, t) -> SnrzFrameView(frame, t.size, t.trend, t.last?.close, t.atr, t.last?.let { it.openTimeEpochMs + frame.ms } ?: 0L, t.zones.map { it.view() }) }
        val byRoute = runs.associate { it.route to it.view() }
        return SnrzReport(input.symbol, input.feedId, input.synthetic, input.asOfMs, views, byRoute)
    }

    /** The zone of the analysis as the bars of the confirmation see it. */
    private class Watch(val since: Int) {
        var left = false
        var visits = 0
        /** The end of the bar with which the running visit began, or null. */
        var fromMs: Long? = null
        var swept = false
        var used = false
    }

    private inner class Run(val route: SnrzRoute) {
        private val a get() = trackers.getValue(route.analysis)
        private val c get() = trackers.getValue(route.confirm)
        private val watched = IdentityHashMap<SnrzTracker.Zone, Watch>()
        private val done = ArrayList<SnrzSignal>()
        private var running: SnrzSignal? = null

        fun bar(now: Long) {
            val b = c.last!!
            running?.let { s -> SnrzWalk.step(s, b, route.confirm.ms).let { if (it.end != null) { done += it; running = null } else running = it } }
            if (a.atr <= 0.0 || c.atr <= 0.0) return
            visits(b, now)
            if (running == null && a.size >= MIN_BARS && c.size >= MIN_BARS) running = confirm(b, now)
        }

        private fun visits(b: Candle, now: Long) {
            if (watched.size > 2 * a.zones.size + 16) { val live = IdentityHashMap<SnrzTracker.Zone, Unit>().apply { a.zones.forEach { put(it, Unit) } }; watched.keys.retainAll { live.containsKey(it) } }
            for (z in a.zones) {
                if (z.topic == null) continue
                val w = watched[z]?.takeIf { it.since == z.since } ?: Watch(z.since).also { it.left = z.left; watched[z] = it }
                val from = w.fromMs
                if (from != null) {
                    if (if (z.up) b.low < z.low && b.close >= z.low else b.high > z.high && b.close <= z.high) w.swept = true
                    if (z.behind(b.close) > BEHIND * a.atr) { w.fromMs = null; w.left = false }
                    else if (z.gone(b.close) > GONE * a.atr) { w.fromMs = null; w.left = true }
                    else if (now - from > PATIENCE * route.analysis.ms) { w.fromMs = null; w.left = false }
                } else if (w.left && z.reached(b) && z.behind(b.close) <= BEHIND * a.atr) {
                    w.fromMs = now; w.visits++; w.left = false; w.used = false
                    w.swept = if (z.up) b.low < z.low && b.close >= z.low else b.high > z.high && b.close <= z.high
                }
                if (w.fromMs == null && z.gone(b.close) >= SnrzTracker.LEFT * a.atr) w.left = true
            }
        }

        private fun open(z: SnrzTracker.Zone): Watch? = watched[z]?.takeIf { it.since == z.since && it.fromMs != null && it.visits <= SnrzTracker.MAX_TOUCHES && !z.spent }

        private fun confirm(b: Candle, now: Long): SnrzSignal? {
            val i = c.size - 1
            var best: SnrzSignal? = null
            var from: Watch? = null
            for (z in a.zones) {
                val w = open(z)?.takeUnless { it.used } ?: continue
                for (n in c.zones) {
                    if (n.up != z.up || n.topic == null || n.touches !in 1..SnrzTracker.MAX_TOUCHES || i - n.touchedAt > HELD_WITHIN) continue
                    // It was made or broken after the price came to the large zone, so it is an answer to it.
                    if (c.endMs(n.since) < w.fromMs!!) continue
                    if (n.low < z.low - (if (z.up) 0.5 else 1.0) * a.atr || n.high > z.high + (if (z.up) 1.0 else 0.5) * a.atr) continue
                    val middle = (n.low + n.high) / 2
                    if (if (n.up) b.close < middle || b.close <= b.open else b.close > middle || b.close >= b.open) continue
                    val s = plan(b, now, z, w, n) ?: continue
                    if (best == null || s.strength > best.strength) { best = s; from = w }
                }
            }
            from?.used = true
            return best
        }

        private fun plan(b: Candle, now: Long, z: SnrzTracker.Zone, w: Watch, n: SnrzTracker.Zone): SnrzSignal? {
            val up = z.up
            val side = if (up) Direction.LONG else Direction.SHORT
            val entry = b.close
            val stop = if (up) min(n.low, n.wick) - 0.1 * c.atr else max(n.high, n.wick) + 0.1 * c.atr
            val risk = if (up) entry - stop else stop - entry
            if (risk < RISK_MIN * c.atr || risk > RISK_MAX * c.atr) return null
            fun far(x: SnrzTracker.Zone) = if (up) x.low - entry else entry - x.high
            // Any support or resistance on the other side can turn the price, also a plain one.
            val opposite = a.zones.filter { it.up != up && far(it) > 0 }.minByOrNull(::far)
            val room = opposite?.let(::far) ?: (NO_ZONE * risk)
            if (room < ROOM_MIN * risk) return null
            val near = c.zones.filter { it.up != up && far(it) >= risk && far(it) < room }.minByOrNull(::far)
            val first = near?.let(::far) ?: risk
            fun at(distance: Double) = if (up) entry + distance else entry - distance

            val big = trackers.entries.filter { it.key > route.analysis && it.value.atr > 0 }.map { it.value }
            val agree = big.count { it.trend == side }
            val inside = big.firstOrNull { t -> t.zones.any { it.up == up && it.topic != null && !it.spent && it.low <= z.high && it.high >= z.low } }
            val za = z.view()
            val zc = n.view()
            val withTrend = a.trend == side
            val fresh = w.visits == 1 || z.topic == SnrzTopic.PO2
            val strength = (if (withTrend) 20 else 0) + (if (big.isEmpty()) 0 else 10 * agree / big.size) + z.topic!!.points + n.topic!!.points / 2 +
                (if (fresh) 5 else 0) + (if (w.swept) 5 else 0) + (if (z.big) 5 else 0) + (if (inside != null) 10 else 0)
            val reasons = buildList {
                add("The price came back to the ${za.name} zone ${priceText(z.low)} to ${priceText(z.high)}: ${z.topic!!.about(side)}.")
                add("On ${route.confirm.label} a ${n.topic!!.short(side)} zone held at ${priceText(n.low)} to ${priceText(n.high)}: ${n.topic!!.about(side)}.")
                add(if (withTrend) "The trend of ${route.analysis.label} points ${if (up) "up" else "down"} too." else "It is against the trend of ${route.analysis.label}.")
                if (big.isNotEmpty()) add("$agree of ${big.size} larger bar sizes agree.")
                if (inside != null) add("A ${inside.frame.label} zone of the same side covers it.")
                if (w.swept) add("Wicks went behind the zone and closed back inside: the stops there were taken.")
                if (!fresh) add("It is the second return to this zone.")
                if (opposite == null) add("No opposite zone is known on ${route.analysis.label}, so the second target is ${NO_ZONE.toInt()} times the risk.")
            }
            return SnrzSignal(QuantMath.stableId("snrz", input.feedId, input.symbol, route.name, now, side, RULES), input.symbol, input.feedId, input.synthetic, route, side, now, entry, stop, at(first), at(room), opposite != null, za, zc,
                strength.coerceAtMost(100), withTrend, reasons)
        }

        fun view(): SnrzRouteView {
            val price = c.last?.close
            val zones = a.zones.filter { it.topic != null && !it.spent }
            val visiting = zones.filter { open(it) != null }.maxByOrNull { it.topic!!.points }
            fun near(up: Boolean) = if (price == null) null else zones.filter { it.up == up && it.behind(price) <= 0 }.minByOrNull { it.gone(price) }?.view()
            val s = running
            val state = when { a.size < MIN_BARS || c.size < MIN_BARS -> SnrzState.TOO_SHORT; s != null -> SnrzState.SIGNAL; visiting != null -> SnrzState.IN_ZONE; else -> SnrzState.WAITING }
            val buy = near(true)
            val sell = near(false)
            val words = when (state) {
                SnrzState.TOO_SHORT -> "Needs $MIN_BARS bars of ${route.analysis.label} and of ${route.confirm.label}. There are ${a.size} and ${c.size}."
                SnrzState.SIGNAL -> if (s!!.firstMs != null) "The first target was reached. The stop is now the entry, and the rest waits for ${priceText(s.second)}." else "${if (s.long) "Buy" else "Sell"} from ${priceText(s.entry)} runs."
                SnrzState.IN_ZONE -> visiting!!.view().let { "The price is at the ${it.name} zone ${priceText(it.low)} to ${priceText(it.high)}. A ${if (it.side == Direction.LONG) "buy" else "sell"} needs a confirmation on ${route.confirm.label}." }
                SnrzState.WAITING -> listOfNotNull(buy?.let { "Next buy zone ${priceText(it.low)} to ${priceText(it.high)} (${it.name})." }, sell?.let { "Next sell zone ${priceText(it.low)} to ${priceText(it.high)} (${it.name})." }).joinToString(" ").ifEmpty { "There is no tradable zone on ${route.analysis.label} now." }
            }
            return SnrzRouteView(route, state, s, done + listOfNotNull(s), visiting?.view(), buy, sell, words)
        }
    }

    companion object {
        const val RULES = "snrz-1"
        /** Fewer bars than this hold too few turns. */
        const val MIN_BARS = 60
        /** How long a visit to a zone of the analysis waits for its confirmation, in bars of the analysis. */
        const val PATIENCE = 12
        private const val BEHIND = 0.25
        private const val GONE = 2.0
        private const val HELD_WITHIN = 2
        private const val RISK_MIN = 0.25
        private const val RISK_MAX = 3.0
        /** The way to the next opposite zone must be this many times the risk, else there is no trade. */
        const val ROOM_MIN = 1.5
        private const val NO_ZONE = 3.0

        /** Null when [stop] became true: nobody needs the answer any more. */
        fun read(input: SnrzInput, routes: Collection<SnrzRoute> = SnrzRoute.entries, stop: () -> Boolean = { false }): SnrzReport? {
            val e = SnrzEngine(input, routes)
            return if (e.run(stop)) e.report() else null
        }
    }
}

/** Follows a signal bar by bar. When one bar reached the stop and a target, the stop counts. */
object SnrzWalk {
    const val MAX_BARS = 300

    fun step(s: SnrzSignal, b: Candle, barMs: Long): SnrzSignal {
        if (s.end != null || b.openTimeEpochMs < s.closedMs) return s
        val end = b.openTimeEpochMs + barMs
        val stop = s.stopNow
        fun over(how: SnrzEnd, price: Double, at: SnrzSignal = s) = at.copy(end = how, endedMs = end, result = if (at.firstMs != null) (at.times(at.first) + at.times(price)) / 2 else at.times(price))
        val lost = if (s.firstMs != null) SnrzEnd.EVEN else SnrzEnd.STOP
        if (if (s.long) b.open <= stop else b.open >= stop) return over(lost, b.open)
        if (if (s.long) b.low <= stop else b.high >= stop) return over(lost, stop)
        fun reached(price: Double) = if (s.long) b.high >= price else b.low <= price
        // The new stop counts from the next bar on: inside one bar nobody knows what came first.
        val now = if (s.firstMs == null && reached(s.first)) s.copy(firstMs = end) else s
        if (now.firstMs != null && reached(s.second)) return over(SnrzEnd.SECOND, s.second, now)
        if ((end - s.closedMs) / barMs >= MAX_BARS) return over(SnrzEnd.TIME, b.close, now)
        return now
    }

    /** [closed] are finished bars, oldest first. When the first bars after the signal are missing, its end is not known. */
    fun follow(s: SnrzSignal, closed: List<Candle>, barMs: Long, nowMs: Long): SnrzSignal {
        if (s.end != null || closed.isEmpty()) return s
        val from = closed.binarySearchBy(s.closedMs) { it.openTimeEpochMs }.let { if (it < 0) -it - 1 else it }
        if (from == 0 && closed.first().openTimeEpochMs > s.closedMs) return s.copy(end = SnrzEnd.LOST, endedMs = nowMs)
        // From the beginning each time, so it does not matter which bars were seen before.
        var now = s.copy(firstMs = null)
        for (k in from until closed.size) { now = step(now, closed[k], barMs); if (now.end != null) break }
        return now
    }
}
