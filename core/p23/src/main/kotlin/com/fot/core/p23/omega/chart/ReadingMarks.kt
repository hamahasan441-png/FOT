package com.fot.core.p23.omega.chart

import com.fot.core.charts.template.ReadingMode
import com.fot.core.model.Direction
import com.fot.core.p23.omega.engine.AbsorptionEngine
import com.fot.core.p23.omega.engine.BigTradeWatch
import com.fot.core.p23.omega.engine.Certainty
import com.fot.core.p23.omega.engine.DeltaEngine
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.FanPoint
import com.fot.core.p23.omega.engine.LevelEngine
import com.fot.core.p23.omega.engine.LevelZone
import com.fot.core.p23.omega.engine.ProfileEngine
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.p23.omega.engine.SignalEnd
import com.fot.core.p23.omega.engine.SweepEngine
import kotlin.math.abs

/** What a mark stands for. The chart gives it its colour. */
enum class MarkRole(val label: String) {
    ENTRY("Entry"), STOP("Stop"), TARGET("Target"), SUPPORT("Support"), RESISTANCE("Resistance"),
    POC("POC"), VALUE_EDGE("Value area"), HVN("HVN"), LVN("LVN"), BIG_TRADE("Big trade"), ABSORPTION("Absorption"), SWEEP("Sweep"), SIGNAL("Signal"), EVIDENCE("Evidence"),
}

/** Something that a mode draws over the bars, in time and price. */
sealed interface ReadingMark {
    /** Short words beside it. */
    val words: String
    /** The evidence or the saved signal behind it, or null when there is none to open. */
    val source: String?
    val certainty: Certainty

    /** A price from [fromMs] on, or over the whole chart. [untilMs] is null when it still counts. */
    data class Line(val role: MarkRole, val price: Double, val fromMs: Long?, val untilMs: Long?, override val words: String, override val source: String?, override val certainty: Certainty = Certainty.CONFIRMED) : ReadingMark
    data class Zone(val role: MarkRole, val low: Double, val high: Double, val fromMs: Long, override val words: String, override val source: String?, override val certainty: Certainty = Certainty.CONFIRMED,
        /** What stands beside it on the chart. */
        val label: String = role.label) : ReadingMark
    /** One place. [weight] from 0 to 1 is how large it is among the ones of its kind. */
    data class Spot(val role: MarkRole, val atMs: Long, val price: Double, val side: Direction, val weight: Double, override val words: String, override val source: String?, override val certainty: Certainty = Certainty.CONFIRMED) : ReadingMark
    /** Bought minus sold for each bar, by its open time. */
    data class Strip(val values: List<Pair<Long, Double>>, override val words: String) : ReadingMark { override val source: String? get() = null; override val certainty get() = Certainty.CONFIRMED }
    /** Where the price could be after the last bar. It starts at [price] when that bar ended. */
    data class Fan(val fromMs: Long, val barMs: Long, val price: Double, val points: List<FanPoint>, override val words: String) : ReadingMark { override val source: String? get() = null; override val certainty get() = Certainty.TENTATIVE }
}

/**
 * Smart, Pro and X choose from the same reading. The numbers of marks are small on purpose: the bars stay the largest thing
 * on the screen, and everything else is one tap away.
 */
object ReadingMarks {
    private const val SIGNALS = 20
    private const val BIG = 40
    private const val EVENTS = 5
    private const val NODES = 3

    fun of(mode: ReadingMode, r: ChartReading, barMs: Long): List<ReadingMark> = when (mode) {
        ReadingMode.OFF -> emptyList()
        ReadingMode.SMART -> zones(r, 1) + plan(r) + signals(r)
        ReadingMode.PRO -> zones(r, 2) + profile(r) + flow(r) + events(r) + plan(r) + signals(r)
        ReadingMode.X -> fan(r, barMs) + plan(r) + signals(r) + voices(r)
    }

    /** Entry, stop and target of the saved signal that runs. Without one those of the reading, and at last those that the running bar would give. */
    private fun plan(r: ChartReading): List<ReadingMark> {
        fun lines(side: Direction, entry: Double, stop: Double, target: Double?, from: Long, source: String?, certainty: Certainty) = listOfNotNull(
            ReadingMark.Line(MarkRole.ENTRY, entry, from, null, if (side == Direction.LONG) "Buy" else "Sell", source, certainty),
            ReadingMark.Line(MarkRole.STOP, stop, from, null, "Stop", source, certainty),
            target?.let { ReadingMark.Line(MarkRole.TARGET, it, from, null, "Target", source, certainty) },
        )
        r.running?.let { return lines(it.side, it.price, it.stop, it.target, it.closedMs, it.id, Certainty.CONFIRMED) }
        r.world.idea?.let { return lines(it.side, it.entry, it.stop, it.target, r.world.closedMs, null, Certainty.CONFIRMED) }
        return r.tentative?.idea?.let { lines(it.side, it.entry, it.stop, it.target, r.world.closedMs, null, Certainty.TENTATIVE) }.orEmpty()
    }

    private fun signals(r: ChartReading): List<ReadingMark> = r.signals.takeLast(SIGNALS).map { s ->
        val end = when (s.end) { null -> "runs"; SignalEnd.TARGET -> "target"; SignalEnd.STOP -> "stop"; SignalEnd.TIME -> "time"; SignalEnd.LOST -> "no end known" }
        ReadingMark.Spot(MarkRole.SIGNAL, s.closedMs, s.price, s.side, 1.0, "${if (s.side == Direction.LONG) "Buy" else "Sell"}, $end", s.id)
    }

    private fun zones(r: ChartReading, each: Int): List<ReadingMark> {
        val levels = r.readings.of(LevelEngine) ?: return emptyList()
        fun mark(z: LevelZone) = ReadingMark.Zone(if (z.support) MarkRole.SUPPORT else MarkRole.RESISTANCE, z.low, z.high, z.sinceMs, "${if (z.support) "Support" else "Resistance"}, ${z.touches} visits",
            r.evidence.values.firstOrNull { it.engine == LevelEngine.id && it.price != null && it.price in z.low..z.high }?.id)
        return levels.supports.take(each).map(::mark) + levels.resistances.take(each).map(::mark)
    }

    private fun profile(r: ChartReading): List<ReadingMark> {
        val p = r.readings.of(ProfileEngine) ?: return emptyList()
        val source = r.evidence.values.firstOrNull { it.engine == ProfileEngine.id }?.id
        val day = listOfNotNull(p.developing?.let { it to Certainty.TENTATIVE }, p.previous?.let { it to Certainty.CONFIRMED }).flatMap { (v, sure) ->
            // The value of the running day still moves; the one of the last day does not.
            val until = if (sure == Certainty.CONFIRMED) v.toMs else null
            val which = if (sure == Certainty.CONFIRMED) "last day" else "today"
            listOf(ReadingMark.Line(MarkRole.POC, v.poc, v.fromMs, until, "POC $which", source, sure), ReadingMark.Line(MarkRole.VALUE_EDGE, v.high, v.fromMs, until, "VAH $which", source, sure),
                ReadingMark.Line(MarkRole.VALUE_EDGE, v.low, v.fromMs, until, "VAL $which", source, sure))
        }
        val close = r.closePrice ?: return day
        val all = p.composite ?: return day
        fun near(prices: List<Double>, role: MarkRole) = prices.sortedBy { abs(it - close) }.take(NODES).map { ReadingMark.Line(role, it, null, null, role.label, source) }
        return near(all.hvn, MarkRole.HVN) + near(all.lvn, MarkRole.LVN) + day
    }

    private fun flow(r: ChartReading): List<ReadingMark> {
        val big = r.readings.of(BigTradeWatch)
        val source = r.evidence.values.firstOrNull { it.engine == BigTradeWatch.id }?.id
        val most = big?.trades?.maxOfOrNull { it.size } ?: 1.0
        return listOfNotNull(r.readings.of(DeltaEngine)?.let { ReadingMark.Strip(it.bars, "Delta") }) +
            big?.trades.orEmpty().takeLast(BIG).map { ReadingMark.Spot(MarkRole.BIG_TRADE, it.atMs, it.price, it.side, it.size / most, "Big trade", source) }
    }

    private fun events(r: ChartReading): List<ReadingMark> {
        fun source(engine: EngineId, at: Long) = r.evidence.values.firstOrNull { it.engine == engine && it.eventMs == at }?.id
        val sweeps = r.readings.of(SweepEngine)?.events.orEmpty().sortedBy { it.knownMs }.takeLast(EVENTS).map { ReadingMark.Spot(MarkRole.SWEEP, it.atMs, it.extreme, it.side, 0.5, it.kind.label, source(SweepEngine.id, it.atMs)) }
        val held = r.readings.of(AbsorptionEngine)?.candidates.orEmpty().filter { it.price != null }.takeLast(EVENTS).map { ReadingMark.Spot(MarkRole.ABSORPTION, it.fromMs, it.price!!, it.side, 0.5, "${it.kind.label}?", source(AbsorptionEngine.id, it.fromMs)) }
        // A neutral confirmation ring belongs to the first knowable time. Never backdate it to the pivot.
        val reviews = if (!r.replayOrDemo) emptyList() else r.readings.of(SweepEngine)?.reviews.orEmpty()
            .filter { it.eligibleMs != null && it.eligibleMs!! <= r.asOfMs }
            .distinctBy { it.eligibleMs to it.confirmPrice }.sortedBy { it.eligibleMs }.takeLast(EVENTS)
            .map { ReadingMark.Spot(MarkRole.EVIDENCE, it.eligibleMs!!, it.confirmPrice!!, Direction.NEUTRAL, 0.5,
                "Sweep confirmation study", source(SweepEngine.id, it.key.eventMs)) }
        return sweeps + held + reviews
    }

    /** The clearest evidence of each family that has a price. */
    private fun voices(r: ChartReading): List<ReadingMark> = r.world.voices.mapNotNull { v ->
        val e = (if (v.side == Direction.SHORT) v.short else v.long ?: v.short) ?: return@mapNotNull null
        val price = e.price ?: return@mapNotNull null
        ReadingMark.Spot(MarkRole.EVIDENCE, e.eventMs, price, e.side, e.clarity, v.family.label, e.id, e.certainty)
    }

    private fun fan(r: ChartReading, barMs: Long): List<ReadingMark> {
        val f = r.readings.of(ScenarioEngine) ?: return emptyList()
        val last = r.closePrice ?: return emptyList()
        return listOf(ReadingMark.Fan(r.world.closedMs, barMs, last, f.points, "Scenarios for ${f.points.size} bars"))
    }

    /** Prices that the scale should hold, because the owner needs to see them: the plan and the scenarios. */
    fun reach(marks: List<ReadingMark>): List<Double> = marks.flatMap { m ->
        when (m) {
            is ReadingMark.Line -> if (m.role == MarkRole.STOP || m.role == MarkRole.TARGET) listOf(m.price) else emptyList()
            is ReadingMark.Fan -> m.points.flatMap { listOf(it.low, it.high) }
            else -> emptyList()
        }
    }

    /** The marks in words, for a screen reader. */
    fun spoken(marks: List<ReadingMark>, price: (Double) -> String): String {
        val lines = marks.filterIsInstance<ReadingMark.Line>().filter { it.role in setOf(MarkRole.ENTRY, MarkRole.STOP, MarkRole.TARGET, MarkRole.POC) }.map { "${it.words} ${price(it.price)}${if (it.certainty == Certainty.TENTATIVE) ", may change" else ""}" }
        val zones = marks.filterIsInstance<ReadingMark.Zone>().map { "${it.words}, ${price(it.low)} to ${price(it.high)}" }
        val spots = marks.filterIsInstance<ReadingMark.Spot>().groupBy { it.role }.map { (role, all) -> "${all.size} ${role.label.lowercase()}${if (all.size == 1) "" else " marks"}" }
        val fan = marks.filterIsInstance<ReadingMark.Fan>().map { f -> f.points.last().let { "In ${it.bars} bars 90 % of the paths end between ${price(it.low)} and ${price(it.high)}" } }
        return (lines + zones + spots + fan).joinToString(". ")
    }
}
