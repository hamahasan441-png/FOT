package com.fot.core.p23.omega.snrz

import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** A bar size of SNRZ. A week is no bar size of the chart, so it is built from days and has no [timeframe]. */
@Serializable
enum class SnrzFrame(val label: String, val minutes: Int, val timeframe: Timeframe?) {
    M5("5m", 5, Timeframe.M5), M15("15m", 15, Timeframe.M15), M30("30m", 30, Timeframe.M30), H1("1H", 60, Timeframe.H1),
    H4("4H", 240, Timeframe.H4), D1("1D", 1440, Timeframe.D1), W1("1W", 10_080, null);

    val ms: Long get() = minutes * 60_000L

    companion object { fun of(timeframe: Timeframe): SnrzFrame? = entries.firstOrNull { it.timeframe == timeframe } }
}

/**
 * Where a zone is looked for and where its confirmation is waited for. The frame between them is skipped, as the course
 * teaches. The first five are its table; 1H with 5m is the pair of its worked example.
 */
@Serializable
enum class SnrzRoute(val analysis: SnrzFrame, val confirm: SnrzFrame) {
    W1_H4(SnrzFrame.W1, SnrzFrame.H4), D1_H1(SnrzFrame.D1, SnrzFrame.H1), H4_M30(SnrzFrame.H4, SnrzFrame.M30),
    H1_M15(SnrzFrame.H1, SnrzFrame.M15), M15_M5(SnrzFrame.M15, SnrzFrame.M5), H1_M5(SnrzFrame.H1, SnrzFrame.M5);

    val label: String get() = "${analysis.label} → ${confirm.label}"

    companion object {
        /** The pair that belongs to a chart: the one that is confirmed there, or the nearest smaller one. */
        fun forChart(timeframe: Timeframe): SnrzRoute = when (timeframe) {
            Timeframe.M1, Timeframe.M5 -> H1_M5
            Timeframe.M15 -> H1_M15
            Timeframe.M30 -> H4_M30
            Timeframe.H1 -> D1_H1
            Timeframe.H4, Timeframe.D1 -> W1_H4
        }
        /** Every bar size that has to be loaded for [routes]. */
        fun wanted(routes: Collection<SnrzRoute> = entries): Set<Timeframe> = routes.flatMapTo(LinkedHashSet()) { listOf(it.confirm.timeframe!!, it.analysis.timeframe ?: Timeframe.D1) }
    }
}

/**
 * What makes a zone tradable. [rank] is its place in the order of strength of the course, or null where the course names none.
 * The course puts the trend first. [points] follow that order; they are no probability.
 */
@Serializable
enum class SnrzTopic(val rank: Int?, val points: Int, private val buy: String, private val sell: String, private val buyLong: String, private val sellLong: String) {
    PO2(2, 30, "PO2", "PO2", "second touch of an inverted zone", "second touch of an inverted zone"),
    PO2_INVERSION(3, 27, "PO2 inversion", "PO2 inversion", "a second-touch zone that was broken back up", "a second-touch zone that was broken back down"),
    INVERSION(4, 24, "I.VR", "I.VS", "a valid resistance that was broken up", "a valid support that was broken down"),
    GAP(5, 21, "GAP", "GAP", "the space between an old resistance and the higher low above it", "the space between an old support and the lower high below it"),
    VALID(6, 18, "VS", "VR", "a support with a first and a second movement", "a resistance with a first and a second movement"),
    FALSE_BREAKOUT(null, 18, "False breakout", "False breakout", "a support that was lost and taken back", "a resistance that was taken and lost again"),
    FLIP(7, 15, "RBS", "SBR", "a resistance that was broken and became support", "a support that was broken and became resistance"),
    TWO_BREAKS(null, 15, "SRR", "RSS", "a support whose rise broke two resistances", "a resistance whose fall broke two supports");

    fun short(side: Direction) = if (side == Direction.LONG) buy else sell
    fun about(side: Direction) = if (side == Direction.LONG) buyLong else sellLong
}

/** How the two edges of a zone were found. */
@Serializable
enum class SnrzArea(private val buy: String, private val sell: String) {
    SAME_SIDE("S+S", "R+R"), FLIPPED("S+R", "R+S"), CANDLE("bullish candle", "bearish candle"), GAP("gap", "gap");
    fun label(support: Boolean) = if (support) buy else sell
}

/** A zone as it is known after the last finished bar. */
@Serializable
data class SnrzZone(
    val id: String, val frame: SnrzFrame,
    /** LONG for a zone to buy from now. It changes when a close breaks the zone. */
    val side: Direction,
    val low: Double, val high: Double,
    /** Null for a plain support or resistance. It can be a target, but nothing starts from it. */
    val topic: SnrzTopic?,
    val area: SnrzArea, val support: Boolean,
    /** One of the two movements away from it was large. */
    val big: Boolean,
    /** Returns since it became what it is. */
    val touches: Int,
    /** It was visited too often, so it counts only as a target. */
    val spent: Boolean,
    /** The open of the bar that made it, when it was known, and since when it is what it is. */
    val bornMs: Long, val knownMs: Long, val sinceMs: Long,
) {
    val middle: Double get() = (low + high) / 2
    /** The edge that the price meets first when it comes back. */
    val near: Double get() = if (side == Direction.LONG) high else low
    val name: String get() = "${frame.label} ${topic?.short(side) ?: if (side == Direction.LONG) "support" else "resistance"}"
    fun away(price: Double): Double = if (price in low..high) 0.0 else minOf(abs(price - low), abs(price - high))
}

@Serializable
enum class SnrzEnd(val label: String) {
    SECOND("Second target reached"), EVEN("First target reached, then back to the entry"), STOP("Stop reached first"), TIME("Neither in time"), LOST("The bars after it are missing");
}

@Serializable
enum class SnrzGrade(val label: String) {
    STRONG("Strong"), FAIR("Fair"), WEAK("Weak");
    companion object { fun of(strength: Int) = if (strength >= 70) STRONG else if (strength >= 50) FAIR else WEAK }
}

/**
 * One confirmed signal. Everything but the way it went is written once. At [first] half is taken and the stop moves to the
 * entry; the rest waits for [second].
 */
@Serializable
data class SnrzSignal(
    val id: String, val symbol: String, val feedId: String, val synthetic: Boolean, val route: SnrzRoute, val side: Direction,
    /** The close of the bar that confirmed it. */
    val closedMs: Long,
    val entry: Double, val stop: Double, val first: Double, val second: Double,
    /** False when no opposite zone was known. Then [second] is three times the risk. */
    val secondIsZone: Boolean,
    val zone: SnrzZone, val confirmation: SnrzZone,
    /** From 0 to 100, by the order of strength of the course. No probability. */
    val strength: Int,
    /** The large bars pointed the same way. */
    val withTrend: Boolean,
    val reasons: List<String>,
    /** When the first target was reached, or null. From then on the stop is the entry. */
    val firstMs: Long? = null,
    val end: SnrzEnd? = null, val endedMs: Long? = null,
    /** In units of the risk, before costs. */
    val result: Double? = null,
    /** When this phone found it in time and told it, or null for one that was found afterwards. */
    val alertedMs: Long? = null,
) {
    val long: Boolean get() = side == Direction.LONG
    val risk: Double get() = abs(entry - stop)
    val grade: SnrzGrade get() = SnrzGrade.of(strength)
    val stopNow: Double get() = if (firstMs != null) entry else stop
    fun times(price: Double): Double = (if (long) price - entry else entry - price) / risk

    /** What was known of it at [ms], for a replay. */
    fun asOf(ms: Long): SnrzSignal = copy(firstMs = firstMs?.takeIf { it <= ms }, end = end.takeIf { (endedMs ?: Long.MAX_VALUE) <= ms }, endedMs = endedMs?.takeIf { it <= ms }, result = result.takeIf { (endedMs ?: Long.MAX_VALUE) <= ms })
}

/** How finished signals went. Costs are part of the numbers only when they were given. */
class SnrzTrack(val finished: Int, val open: Int, val first: Int, val second: Int, val mean: Double?, val t: Double?, val afterCosts: Boolean) {
    val words: String get() {
        if (finished < MIN) return "$finished finished. At least $MIN are needed to say anything."
        val m = "%+.2f".format(java.util.Locale.ROOT, mean)
        val how = when { t!! > 1.96 -> "That is more than luck usually gives."; t < -1.96 -> "They lost more than luck usually takes."; else -> "That can be luck." }
        return "$finished finished: $first reached the first target, $second the second. Mean $m times the risk ${if (afterCosts) "after" else "before"} costs. $how"
    }

    companion object {
        const val MIN = 30

        /** [costPct] is what a trade costs in and out, in percent of the price. */
        fun of(all: List<SnrzSignal>, costPct: Double? = null): SnrzTrack {
            val done = all.filter { it.result != null && it.end != SnrzEnd.LOST }
            val r = done.map { it.result!! - (costPct ?: 0.0) / 100 * it.entry / it.risk }
            val m = if (r.isEmpty()) null else r.average()
            val sd = if (r.size < 2) 0.0 else kotlin.math.sqrt(r.sumOf { (it - m!!) * (it - m) } / (r.size - 1))
            return SnrzTrack(r.size, all.count { it.end == null }, done.count { it.firstMs != null }, done.count { it.end == SnrzEnd.SECOND }, m, if (r.size < MIN) null else if (sd > 0) m!! / (sd / kotlin.math.sqrt(r.size.toDouble())) else 0.0, costPct != null)
        }
    }
}
