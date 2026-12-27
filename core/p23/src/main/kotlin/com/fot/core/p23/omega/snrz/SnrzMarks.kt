package com.fot.core.p23.omega.snrz

import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.MarkRole
import com.fot.core.p23.omega.chart.ReadingMark
import java.util.Locale
import kotlin.math.abs

/**
 * What SNRZ draws over the bars of one chart: the zones around the price, the plan of the signal that runs, and the signals.
 * The large zones stand on every chart of the market. Those of the small bars stand only on their own chart.
 */
object SnrzMarks {
    private const val EACH = 2
    private const val SIGNALS = 20

    /** [saved] are the signals of this phone; they come before what the bars give again. [frame] is the bar size of the chart, null for one that SNRZ does not read. */
    fun of(report: SnrzReport, saved: List<SnrzSignal>, route: SnrzRoute, frame: SnrzFrame?): List<ReadingMark> {
        val view = report.routes[route] ?: return emptyList()
        val all = signals(view, saved)
        val run = all.lastOrNull { it.end == null }
        val large = zones(report, route.analysis, EACH, listOfNotNull(view.zone?.id, run?.zone?.id))
        val small = if (frame == route.confirm) zones(report, route.confirm, 1, listOfNotNull(run?.confirmation?.id)) else emptyList()
        return large + small + run?.let(::plan).orEmpty() + all.takeLast(SIGNALS).map(::spot)
    }

    /** Every signal of a pair, oldest first. What was saved stands as it was written; the bars only add what lies before it. */
    fun signals(view: SnrzRouteView, saved: List<SnrzSignal>): List<SnrzSignal> {
        val mine = saved.filter { it.route == view.route }.sortedBy { it.closedMs }
        val first = mine.firstOrNull()?.closedMs ?: return view.signals
        return view.signals.filter { it.closedMs < first } + mine
    }

    /** Prices that the scale should hold: the stop and the next target. The second target can be far away and comes into view with the price. */
    fun reach(marks: List<ReadingMark>): List<Double> {
        val lines = marks.filterIsInstance<ReadingMark.Line>()
        return listOfNotNull(lines.firstOrNull { it.role == MarkRole.STOP }?.price, lines.firstOrNull { it.role == MarkRole.TARGET }?.price)
    }

    private fun zones(report: SnrzReport, frame: SnrzFrame, each: Int, always: List<String>): List<ReadingMark> {
        val f = report.frames[frame] ?: return emptyList()
        val price = f.price ?: return emptyList()
        val open = f.zones.filter { it.topic != null && !it.spent }
        val near = open.groupBy { it.side }.values.flatMap { side -> side.sortedBy { it.away(price) }.take(each) }
        return (f.zones.filter { it.id in always } + near).distinctBy { it.id }.map { z ->
            val up = z.side == Direction.LONG
            ReadingMark.Zone(if (up) MarkRole.SUPPORT else MarkRole.RESISTANCE, z.low, z.high, z.bornMs, "${z.name} zone to ${if (up) "buy" else "sell"} from", ZONE + z.id, label = z.name)
        }
    }

    private fun plan(s: SnrzSignal): List<ReadingMark> = listOfNotNull(
        ReadingMark.Line(MarkRole.ENTRY, s.entry, s.closedMs, null, if (s.long) "Buy" else "Sell", s.id).takeIf { s.firstMs == null },
        ReadingMark.Line(MarkRole.STOP, s.stopNow, s.firstMs ?: s.closedMs, null, if (s.firstMs == null) "Stop" else "Stop at the entry", s.id),
        ReadingMark.Line(MarkRole.TARGET, s.first, s.closedMs, s.firstMs, "Target 1", s.id).takeIf { s.firstMs == null },
        ReadingMark.Line(MarkRole.TARGET, s.second, s.closedMs, null, "Target 2", s.id),
    )

    private fun spot(s: SnrzSignal): ReadingMark {
        val end = when (s.end) { null -> "runs"; SnrzEnd.SECOND -> "second target"; SnrzEnd.EVEN -> "first target"; SnrzEnd.STOP -> "stop"; SnrzEnd.TIME -> "time"; SnrzEnd.LOST -> "no end known" }
        return ReadingMark.Spot(MarkRole.SIGNAL, s.closedMs, s.entry, s.side, 1.0, "SNRZ ${if (s.long) "buy" else "sell"}, $end", s.id)
    }

    /** Before the ID of a zone in the source of its mark. */
    const val ZONE = "zone:"
}

/** What SNRZ says about itself in words. The numbers are those of docs/SNRZ.md section 3. */
object SnrzWords {
    const val STANDING = "Not proven. On 6,464 past signals of gold, silver, EUR/USDT, BTC, ETH and SOL the mean was +0.02 times the risk before costs, which can be luck, and a loss after costs."
    const val STRENGTH = "The strength is the order of the course in numbers and no chance. In the past, strong signals did no better than weak ones."
    const val LARGER = "Costs are a smaller part of the risk on the larger pairs. In the past only 4H with 30m and 1D with 1H stayed above zero with the lowest costs. That is a lead and no proof."
    const val PLAN = "At the first target half is taken and the stop moves to the entry. The rest waits for the second target."

    /** The costs of a trade, in and out, as a part of its risk. [costPct] is in percent of the price. */
    fun costs(s: SnrzSignal, costPct: Double): String? {
        val part = part(s, costPct) ?: return null
        return String.format(Locale.ROOT, "%.2f %% of the price, %.2f times the risk", costPct, part)
    }

    /** Null while the costs take less than [limitPct] percent of the risk. */
    fun expensive(s: SnrzSignal, costPct: Double, limitPct: Double): String? {
        val part = 100 * (part(s, costPct) ?: return null)
        return if (part <= limitPct) null else String.format(Locale.ROOT, "Too expensive: the costs take %.0f %% of the risk and you allow %.0f %%.", part, limitPct)
    }

    private fun part(s: SnrzSignal, costPct: Double): Double? = (costPct / 100 * s.entry / abs(s.risk)).takeIf { it.isFinite() && it > 0 }

    /** Short words for the chart: the running signal first, then where the price is. */
    fun line(view: SnrzRouteView, running: SnrzSignal?, price: (Double) -> String): String = when {
        running != null -> "stop ${price(running.stopNow)}, ${if (running.firstMs == null) "targets ${price(running.first)} and ${price(running.second)}" else "target ${price(running.second)}"}"
        view.state == SnrzState.IN_ZONE -> "at ${view.zone?.name ?: "a zone"}, waits for ${view.route.confirm.label}"
        view.state != SnrzState.TOO_SHORT -> listOfNotNull(view.buy?.let { "buy zone ${price(it.high)}" }, view.sell?.let { "sell zone ${price(it.low)}" }).joinToString(", ").ifEmpty { "no zone near" }
        else -> view.state.label.replaceFirstChar(Char::lowercase)
    }

    /** The whole sentence while no signal runs. */
    fun words(view: SnrzRouteView): String = if (view.state == SnrzState.SIGNAL) "No signal runs. A new one needs a new visit to a zone." else view.words

    /** One word for the state, as it is read first. */
    fun answer(view: SnrzRouteView, running: SnrzSignal?): String = when {
        running != null -> if (running.long) "BUY" else "SELL"
        view.state == SnrzState.IN_ZONE -> if (view.zone?.side == Direction.SHORT) "SELL ZONE" else "BUY ZONE"
        view.state == SnrzState.TOO_SHORT -> "NO BARS"
        else -> "WAIT"
    }
}
