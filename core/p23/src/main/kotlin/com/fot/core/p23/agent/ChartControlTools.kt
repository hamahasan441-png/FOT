package com.fot.core.p23.agent

import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.template.ChartLayers
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.factory.NamedFormulas
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** What the chart shows: its bars and, in a replay, the time after which everything is hidden, else 0. */
class AgentChart(val series: MarketSeries, val asOfMs: Long = 0L)

/** A market that the chart can open. A dataset has its ID as [key]. A [listed] market is no choice of the owner, so a model may see its name unasked. */
class ChartMarket(val key: String, val name: String, val source: String, val datasetId: String? = null, val listed: Boolean = false)

/** What a call changes of the look of the chart. Null and empty leave it. [remove] holds IDs of indicators. */
class ChartLook(val fromMs: Long?, val toMs: Long?, val show: List<String>, val hide: List<String>, val view: String?, val template: String?, val add: List<IndicatorDisplayConfig> = emptyList(), val remove: List<String> = emptyList())

/** A change of the chart that was taken back: what it was, what the chart shows now, and how many earlier ones can follow. */
class UndoneLook(val what: String, val chart: AgentChart, val left: Int)

/** The one chart of the owner, as Master AI can change it. A call that fails leaves the chart as it was. */
interface ChartControl {
    /** Reads files, so never on the main thread. */
    fun markets(): List<ChartMarket>
    /** Shows [market], or the one on the chart, with [timeframe] bars. [asOfMs] is the time of a replay, 0 for the newest bars, null for no change. */
    fun open(market: ChartMarket?, timeframe: Timeframe?, asOfMs: Long?): AgentChart
    /** The newest [count] bars of [market] or more, without touching the chart. With [asOfMs] above 0 none ended later. Throws with the reason when there are none. Waits for files and the exchange. */
    fun bars(market: ChartMarket, timeframe: Timeframe, count: Int, asOfMs: Long): MarketSeries
    /** Those of [VIEWS] that can be opened here. */
    val views: List<String>
    fun templates(): List<String>
    /** Returns what is in view now. */
    fun show(look: ChartLook): Map<String, String>
    /** Takes back the last [open] or [show]. Throws when there is none, and when the owner changed the chart since then. */
    fun undo(): UndoneLook = error("The changes of the chart are not kept here.")

    companion object {
        /** Layers that the chart draws. */
        val LAYERS = ChartLayers.shown.map { it.id }
        /** Screens for one kind of data that a model may open. The first one is the plain chart. */
        val VIEWS = listOf("ADVANCED_CHART", "FOOTPRINT", "ORDER_FLOW", "VOLUME_PROFILE", "DUAL_HVN", "BIG_TRADE", "LIQUIDITY")
    }
}

/** The typed calls with which a model opens a chart and chooses what is in view. */
internal class ChartControlTools(private val control: ChartControl, /** The text of a stored formula or indicator. */ private val stored: (String) -> String? = { null }) {
    fun open(input: Map<String, String>): Map<String, String> {
        if (listOf("market", "barSize", "asOf").none { it in input }) error("OpenChart needs market, barSize or asOf.")
        val timeframe = input["barSize"]?.let(::barSize)
        val asOf = input["asOf"]?.let { if (it.trim().equals("latest", true)) 0L else chartTime(it) }
        val chart = control.open(input["market"]?.let { market(it, input[OWN_NAMES].toBoolean()) }, timeframe, asOf)
        val s = chart.series
        ResearchProbe.market(s.live) { ResearchProbe.current()?.emit(ResearchEventKind.CHART_OPENED, toMs = s.candles.last().openTimeEpochMs, text = "${s.symbol} ${s.timeframe.label}") }
        return shown("OPEN", chart)
    }

    /** Takes back the last change of the view, never a drawing and never a change of the owner. */
    fun undo(): Map<String, String> {
        val back = control.undo()
        return shown("UNDONE", back.chart) + mapOf("tookBack" to back.what, "earlierChanges" to back.left.toString())
    }

    /** The chart that every later call reads. */
    private fun shown(status: String, chart: AgentChart): Map<String, String> {
        val s = chart.series
        val step = s.timeframe.minutes * 60_000L
        return mapOf("status" to status, SYMBOL to s.symbol, TIMEFRAME to s.timeframe.label, "source" to s.feedLabel, FEED to s.feedId, DATASET to s.datasetId.orEmpty(), SYNTHETIC to s.isSynthetic.toString(), AS_OF to chart.asOfMs.toString(),
            "bars" to "${s.candles.size}, from ${s.candles.first().openTimeEpochMs} to ${s.candles.last().openTimeEpochMs + step}",
            "note" to "All later calls read this chart. Results from before belong to the chart that they name." + if (chart.asOfMs == 0L) "" else " Later bars are hidden. What you read of them before is no forecast, and a judgement here is no test.")
    }

    private fun barSize(label: String) = Timeframe.entries.first { it.label == label }

    /** Reads several markets with one condition. The chart stays as it is. */
    fun scan(input: Map<String, String>, formulas: NamedFormulas, nowMs: Long): Map<String, String> {
        val condition = formulas.read(input.getValue("condition"))
        MarketScan.fault(condition)?.let { error(it) }
        val named = input[OWN_NAMES].toBoolean()
        val asked = input["markets"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val all = control.markets()
        // Markets with real prices come first. The built-in ones follow while there is room.
        val open = asked?.map { market(it, named) }?.distinctBy { it.key } ?: all.filter { it.listed || named }.sortedBy { it.listed }
        val read = open.take(MarketScan.MAX_MARKETS)
        val left = listOfNotNull(
            if (asked == null && open.size < all.size) "${all.size - open.size} markets of the owner, because the owner did not allow their names. Give a name that you know to read one." else null,
            if (read.size < open.size) "${open.size - read.size} more. A scan reads ${MarketScan.MAX_MARKETS} markets at most. Name the ones to read." else null)
        val asOf = input[AS_OF]?.toLong() ?: 0L
        val frame = barSize(input["barSize"] ?: input.getValue(TIMEFRAME))
        ResearchProbe.current()?.emit(ResearchEventKind.SCAN_STARTED, text = "${read.size} markets: ${condition.text}")
        val rows = MarketScan(control, frame, asOf, nowMs).run(condition, read) { ToolExecutionScope.current()?.requireActive() }
        return MarketScan.report(rows, condition, frame, asOf, left.joinToString(" "))
    }

    /** A name can fit several markets, for example one live market and datasets of it. Then the model has to choose. With [named] it may read the names of the owner's markets. */
    private fun market(name: String, named: Boolean): ChartMarket {
        val asked = name.trim()
        val all = control.markets()
        all.firstOrNull { it.key.equals(asked, true) }?.let { return it }
        val fits = all.filter { it.name.equals(asked, true) }.ifEmpty { if (asked.length < 3) emptyList() else all.filter { asked.lowercase() in it.name.lowercase() } }
        return when (fits.size) {
            1 -> fits.single()
            0 -> error("The chart has no market '$asked'. Built in are ${all.filter { it.listed }.joinToString { it.key }}. The owner adds live markets and datasets.")
            else -> {
                val shown = fits.filter { it.listed || named }
                error("'$asked' fits ${fits.size} markets. " + (if (shown.isEmpty()) "" else "Use one of these names: ${shown.take(MAX_NAMED).joinToString("; ") { line(it) }}. ") +
                    if (shown.size < fits.size) "The owner did not allow FOT to name markets of the owner here. Ask the owner which one is meant." else "")
            }
        }
    }

    fun show(input: Map<String, String>): Map<String, String> {
        if (listOf("from", "show", "hide", "view", "template", "add", "remove").none { it in input }) error("ShowOnChart needs from, show, hide, add, remove, view or template.")
        val from = input["from"]?.let(::chartTime)
        val to = input["to"]?.let(::chartTime)
        if (to != null && (from == null || to <= from)) error("'to' needs an earlier 'from'.")
        fun layers(name: String) = input[name]?.split(',').orEmpty().map { it.trim() }.onEach { if (it !in ChartControl.LAYERS) error("There is no layer '$it'. There are: ${ChartControl.LAYERS.joinToString()}.") }
        val show = layers("show")
        val hide = layers("hide")
        show.firstOrNull { it in hide }?.let { error("The layer $it cannot be shown and hidden.") }
        input["view"]?.let { if (it !in control.views) error("There is no view $it. There are: ${control.views.joinToString().ifEmpty { "none" }}.") }
        fun indicators(name: String) = input[name]?.let { TemplateDraftTool.lines(it, stored) }.orEmpty()
        val add = indicators("add")
        // Which one goes is decided by its name. Its numbers do not matter.
        val remove = indicators("remove").map { it.indicatorId }
        add.firstOrNull { it.indicatorId in remove }?.let { error("${it.label} cannot be added and removed. Adding it again changes its numbers.") }
        val shown = control.show(ChartLook(from, to, show, hide, input["view"], input["template"], add, remove))
        add.forEach { i -> ResearchProbe.current()?.emit(ResearchEventKind.INDICATOR_ADDED, i.indicatorId, from, to, text = i.label.ifEmpty { i.indicatorId }) }
        return mapOf("status" to "SHOWN") + shown +
            (if (input["view"].let { it == null || it == ChartControl.VIEWS.first() }) emptyMap() else mapOf("note" to "Where no single trades are known, this view is built from bars, and the screen says so."))
    }

    companion object {
        const val SYMBOL = "symbol"
        const val TIMEFRAME = "timeframe"
        const val FEED = "feedId"
        const val DATASET = "datasetId"
        const val SYNTHETIC = "synthetic"
        const val AS_OF = "asOfMs"
        /** Whether the model may read the names of the owner's markets. FOT fills it. */
        const val OWN_NAMES = "ownNames"
        private const val MAX_NAMED = 10

        fun line(m: ChartMarket) = "${m.key} (${if (m.name == m.key) "" else "${m.name}, "}${m.source})"
    }
}

private val CHART_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** Reads a time as a model writes it: 2026-01-31 14:00 with or without UTC, a date alone, or milliseconds. */
internal fun chartTime(text: String): Long = text.trim().toLongOrNull()?.takeIf { it > 100_000_000_000L } ?: try {
    val clean = text.trim().removeSuffix("UTC").trim().removeSuffix("Z").replace('T', ' ')
    LocalDateTime.parse(if (clean.length == 10) "$clean 00:00" else clean.take(16), CHART_TIME).toInstant(ZoneOffset.UTC).toEpochMilli()
} catch (e: DateTimeParseException) { error("'${text.trim()}' is no time like 2026-01-31 14:00 UTC.") }
