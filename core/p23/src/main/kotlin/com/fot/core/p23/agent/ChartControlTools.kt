package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.template.ChartLayers
import com.fot.core.model.Timeframe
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

/** The one chart of the owner, as Master AI can change it. A call that fails leaves the chart as it was. */
interface ChartControl {
    /** Reads files, so never on the main thread. */
    fun markets(): List<ChartMarket>
    /** Shows [market], or the one on the chart, with [timeframe] bars. [asOfMs] is the time of a replay, 0 for the newest bars, null for no change. */
    fun open(market: ChartMarket?, timeframe: Timeframe?, asOfMs: Long?): AgentChart
    /** Those of [VIEWS] that can be opened here. */
    val views: List<String>
    fun templates(): List<String>
    /** Returns what is in view now. */
    fun show(look: ChartLook): Map<String, String>

    companion object {
        /** Layers that the chart draws. Market events have no source yet, so their layer is not among them. */
        val LAYERS = ChartLayers.all.map { it.id } - ChartLayers.MARKET_EVENTS
        /** Screens for one kind of data that a model may open. The first one is the plain chart. */
        val VIEWS = listOf("ADVANCED_CHART", "FOOTPRINT", "ORDER_FLOW", "VOLUME_PROFILE", "DUAL_HVN", "BIG_TRADE", "LIQUIDITY")
    }
}

/** The typed calls with which a model opens a chart and chooses what is in view. */
internal class ChartControlTools(private val control: ChartControl, /** The text of a stored formula or indicator. */ private val stored: (String) -> String? = { null }) {
    fun open(input: Map<String, String>): Map<String, String> {
        if (listOf("market", "barSize", "asOf").none { it in input }) error("OpenChart needs market, barSize or asOf.")
        val timeframe = input["barSize"]?.let { label -> Timeframe.entries.first { it.label == label } }
        val asOf = input["asOf"]?.let { if (it.trim().equals("latest", true)) 0L else chartTime(it) }
        val chart = control.open(input["market"]?.let(::market), timeframe, asOf)
        val s = chart.series
        val step = s.timeframe.minutes * 60_000L
        return mapOf("status" to "OPEN", SYMBOL to s.symbol, TIMEFRAME to s.timeframe.label, "source" to s.feedLabel, FEED to s.feedId, DATASET to s.datasetId.orEmpty(), SYNTHETIC to s.isSynthetic.toString(), AS_OF to chart.asOfMs.toString(),
            "bars" to "${s.candles.size}, from ${s.candles.first().openTimeEpochMs} to ${s.candles.last().openTimeEpochMs + step}",
            "note" to "All later calls read this chart. Results from before belong to the chart that they name." + if (chart.asOfMs == 0L) "" else " Later bars are hidden. What you read of them before is no forecast, and a judgement here is no test.")
    }

    /** A name can fit several markets, for example one live market and datasets of it. Then the model has to choose. */
    private fun market(name: String): ChartMarket {
        val asked = name.trim()
        val all = control.markets()
        all.firstOrNull { it.key.equals(asked, true) }?.let { return it }
        val fits = all.filter { it.name.equals(asked, true) }.ifEmpty { if (asked.length < 3) emptyList() else all.filter { asked.lowercase() in it.name.lowercase() } }
        return when (fits.size) {
            1 -> fits.single()
            0 -> error("The chart has no market '$asked'. Built in are ${all.filter { it.listed }.joinToString { it.key }}. The owner adds live markets and datasets.")
            else -> error("'$asked' fits ${fits.size} markets. Use one of these names: ${fits.take(MAX_NAMED).joinToString("; ") { line(it) }}.")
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
        return mapOf("status" to "SHOWN") + control.show(ChartLook(from, to, show, hide, input["view"], input["template"], add, remove)) +
            (if (input["view"].let { it == null || it == ChartControl.VIEWS.first() }) emptyMap() else mapOf("note" to "Where no single trades are known, this view is built from bars, and the screen says so."))
    }

    companion object {
        const val SYMBOL = "symbol"
        const val TIMEFRAME = "timeframe"
        const val FEED = "feedId"
        const val DATASET = "datasetId"
        const val SYNTHETIC = "synthetic"
        const val AS_OF = "asOfMs"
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
