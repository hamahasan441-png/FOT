package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.quant.scenario.ScenarioWords
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.ChartControlTools
import com.fot.core.p23.agent.ResearchTools
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.factory.Artifact
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.agent.factory.ArtifactStep
import com.fot.core.p23.agent.hasTradedVolume
import com.fot.core.strategy.catalog.StrategyCatalog
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One thing that is known about the market or the app now, with where it comes from and what it does not say. */
class WorldFact(val name: String, val value: String, val source: String, val limit: String = "", /** The time that it holds for, or 0 for now. */ val atMs: Long = 0) {
    fun line(): String = "$name: $value [$source${if (atMs == 0L) "" else ", ${FotAgentTools.date(atMs)}"}]" + if (limit.isBlank()) "" else " Limit: ${limit.trim()}"
}

/** What a tool returned. [ok] is false when the tool refused or failed. [market] is the chart that the call read, or the one that it opened. */
class ToolRun(val ok: Boolean, val output: String, val specialist: String, val auditId: String, val market: AgentMarket? = null, val failure: TaskFailure? = null)

/** The tools of FOT that a model may call. */
interface AgentTools {
    fun market(): AgentMarket?
    fun world(): List<WorldFact>
    fun specs(): List<AgentToolSpec>
    fun run(tool: String, args: Map<String, String>, cancellation: ToolCancellation): ToolRun
    fun runForTask(taskId: String, tool: String, args: Map<String, String>, cancellation: ToolCancellation): ToolRun =
        run(tool, args, cancellation)
    /** What the owner sees now, as a text that brings it back. Empty when nothing can be kept. */
    fun view(): String = ""
    /** Lists of steps that are stored on this phone. */
    fun workflows(): List<Artifact> = emptyList()
    /** Stores calls that really ran as a list of steps. Null when nothing is stored here. */
    fun keep(name: String, purpose: String, steps: List<ArtifactStep>, model: String, taskId: String): ArtifactResult? = null
}

/**
 * The typed tools of FOT behind the permissions of one specialist each. A model chooses a tool and its values;
 * it chooses no permission, no cost, no market and no account. Not offered are tools that ask for a simulated
 * order, tools that show the account or notes of the owner unless [privateAllowed], and research that no trial count sees.
 */
class FotAgentTools(
    private val facade: P23Facade,
    private val nowMs: () -> Long,
    private val privateAllowed: () -> Boolean = { false },
    private val moreFacts: () -> List<WorldFact> = { emptyList() },
    /** The visible chart, read in one piece. Every call gets the one that was read for it, so a change of the chart cannot mix two markets. */
    private val chart: () -> AgentChart? = { facade.toolBackend.currentSeries()?.let { AgentChart(it) } },
    private val view: () -> String = { "" },
    /** The owner allows the model to read the names of the owner's markets and datasets. */
    private val namesAllowed: () -> Boolean = { false },
) : AgentTools {
    override fun market(): AgentMarket? = chart()?.takeIf { it.series.candles.isNotEmpty() }?.let(AgentMarket::of)
    override fun view(): String = view.invoke()

    override fun world(): List<WorldFact> {
        val series = chart()?.series ?: return moreFacts()
        val step = series.timeframe.minutes * 60_000L
        val now = nowMs()
        val closed = if (series.isSynthetic) series.candles else series.candles.dropLastWhile { it.openTimeEpochMs + step > now }
        val source = "bars of the chart"
        return buildList {
            add(WorldFact("Market", "${series.symbol}, ${series.timeframe.label} bars", series.feedLabel, if (series.isSynthetic) "Demo prices. They say nothing about a real market." else ""))
            add(WorldFact("Closed bars", closed.size.toString(), source))
            closed.lastOrNull()?.let { add(WorldFact("Last closed bar", "close ${it.close}, ended ${date(it.openTimeEpochMs + step)}", source, if (!series.isSynthetic && now - it.openTimeEpochMs - step > 3 * step) "Not current: it is ${date(now)} now." else "")) }
            add(WorldFact("Volume", if (series.hasTradedVolume) "traded at one exchange" else if (series.volumeAvailable) "not proven to be traded volume" else "none", source, if (series.hasTradedVolume) "Not the volume of the whole market." else "No conclusion about buying or selling."))
            addAll(MarketState.of(series, closed))
            add(WorldFact("Order book", if (facade.toolBackend.orderBook == null) "not connected" else "GetOrderBook reads it now if the market is live", "FOT", "There is no history of the book."))
            add(WorldFact("Footprint, absorption and big trades", if (facade.toolBackend.tradeFlow == null) "not connected" else "InspectOrderFlow reads them now if the market is live", "FOT", "They need single trades. Bars do not have them."))
            facade.toolBackend.chart?.let { control ->
                val all = control.markets()
                val named = all.filter { it.listed || namesAllowed() }
                add(WorldFact("Markets for OpenChart", named.take(MAX_MARKETS).joinToString("; ", transform = ChartControlTools::line), "FOT",
                    if (named.size < all.size) "The owner has more. FOT does not name them here; they open by their name." else if (named.size > MAX_MARKETS) "${named.size - MAX_MARKETS} more open by their name." else ""))
            }
            facade.scenarios.ledger.tracks().filter { it.settled > it.unclear }.let { tracks ->
                if (tracks.isNotEmpty()) add(WorldFact("Record of filed forecasts", tracks.joinToString("; ") { ScenarioWords.track(it) }, "later bars, in ${ScenarioWords.SCORE}", "Forecasts of all markets together."))
            }
            addAll(moreFacts())
        }
    }

    /** The permission ceiling includes tools of other charts. Current data availability is checked for each request. */
    fun permitted(): List<String> = facade.toolRegistry.tools().filter {
        it.name !in WITHHELD && it.requiredPermission != ToolPermission.PAPER_REQUEST &&
            (it.name !in PRIVATE || privateAllowed()) && specialist(it.name) != null
    }.map { it.name }.sorted()

    override fun specs(): List<AgentToolSpec> {
        val ready = facade.toolCapabilities().filter { it.state == ToolCapabilityState.AVAILABLE || it.state == ToolCapabilityState.CONFIGURED }.associate { it.name to it.state }
        val allowed = permitted().toSet()
        return facade.toolRegistry.tools().filter { it.name in ready && it.name in allowed }
            .map { d ->
                val fields = d.inputFields.filter { it.name !in AgentToolCatalog.FILLED }.mapNotNull(::known)
                AgentToolSpec(d.name, d.description + (if (fields.any { it.name == "formula" || it.name == "condition" }) " $FORMULA" else "") + if (d.inputFields.any { it.name == "slippagePct" }) " FOT uses the costs of this market." else "",
                    fields, state = ready.getValue(d.name),
                    quality = when { !d.auditRequired -> 0; d.sideEffect != "NONE" -> 1; else -> 2 },
                    cost = when { d.timeoutMs >= 10_000 -> 3; d.timeoutMs >= 2_000 -> 2; else -> 1 },
                    readOnly = d.idempotent && d.sideEffect == "NONE")
            }
    }

    private fun specialist(tool: String) = AgentSkills.all.firstOrNull { tool in it.toolNames }

    /** Names that the app knows are given to the model, so it need not guess them. Null leaves out a field that nothing here can fill. */
    private fun known(field: ToolInputField): ToolInputField? = when (field.name) {
        "strategyId" -> {
            val frame = Timeframe.entries.firstOrNull { it.label == market()?.timeframe }
            field.copy(allowedValues = (listOf(ResearchStrategyFactory.baseTrend()) + StrategyCatalog.examples()).filter { frame == null || frame in it.supportedTimeframes }.map { it.id }.distinct())
        }
        "view" -> facade.toolBackend.chart?.views?.takeIf { it.isNotEmpty() }?.let { field.copy(allowedValues = it) }
        "template" -> facade.toolBackend.chart?.templates()?.takeIf { it.isNotEmpty() }?.let { field.copy(allowedValues = it) }
        else -> field
    }

    override fun run(tool: String, args: Map<String, String>, cancellation: ToolCancellation): ToolRun =
        runForTask("", tool, args, cancellation)

    override fun runForTask(taskId: String, tool: String, args: Map<String, String>, cancellation: ToolCancellation): ToolRun {
        val descriptor = facade.toolRegistry.tools().firstOrNull { it.name == tool }
        val skill = specialist(tool)
        if (descriptor == null || skill == null || specs().none { it.name == tool }) return ToolRun(false, "FOT does not offer $tool.", "", "", failure = TaskFailure.POLICY)
        val chart = chart()
        val series = chart?.series
        val names = descriptor.inputFields.map { it.name }.toSet()
        val costs = series?.let { facade.toolBackend.contract(it.symbol, it)?.costs }
        // These values are never the choice of a model. A study with costs that somebody picked proves nothing.
        val filled = buildMap {
            putAll(args.filterKeys { it !in AgentToolCatalog.FILLED })
            series?.let { put("symbol", it.symbol); put("timeframe", it.timeframe.label) }
            put("slippagePct", maxOf(costs?.slippagePct ?: 0.0, MIN_SLIPPAGE).toString())
            costs?.commissionPct?.takeIf { it > 0.0 }?.let { put("commissionPct", it.toString()) }
            put(ChartControlTools.OWN_NAMES, namesAllowed().toString())
            // A scan reads other markets, and they must not know more than the replay on the chart.
            chart?.asOfMs?.takeIf { it > 0L }?.let { put(ChartControlTools.AS_OF, it.toString()) }
        }.filterKeys { it in names }
        val result = facade.invokeTool(AgentToolCall(tool, skill.id, filled, requestedAtMs = nowMs(), requestedBy = "Master AI", taskId = taskId), ToolExecutionContext(skill.permissions - ToolPermission.PAPER_REQUEST, nowMs = nowMs(), cancellation = cancellation, series = series))
        return when (result) {
            is ToolResult.Success -> ToolRun(true, text(tool, result.output), skill.id, result.auditId, if (tool in OPENS) opened(result.output) else chart?.let(AgentMarket::of))
            is ToolResult.Failure -> ToolRun(false, "${result.code}: ${tidy(result.message)}", skill.id, result.auditId, failure = TaskFailure.from(result.category))
        }
    }

    private fun opened(o: Map<String, String>) = AgentMarket(o.getValue(ChartControlTools.SYMBOL), o.getValue(ChartControlTools.TIMEFRAME), o.getValue(ChartControlTools.FEED), o.getValue(ChartControlTools.DATASET),
        o.getValue(ChartControlTools.SYNTHETIC).toBoolean(), o.getValue(ChartControlTools.AS_OF).toLong())

    override fun workflows(): List<Artifact> = facade.artifacts.workflows()
    override fun keep(name: String, purpose: String, steps: List<ArtifactStep>, model: String, taskId: String): ArtifactResult =
        facade.artifacts.saveWorkflow(name, steps, purpose, model, taskId)

    private fun text(tool: String, output: Map<String, String>): String {
        // Imported knowledge and notes of the owner stay on the phone. The search says which of its results may leave.
        val shown = if (tool != "SearchKnowledge" || privateAllowed()) output - "shareable" else output - "shareable" + ("results" to output["shareable"].orEmpty().ifBlank { "Nothing that may leave the phone." })
        return tidy(shown.entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }

    companion object {
        /** They show the account or the notes of the owner. */
        val PRIVATE = setOf("InspectPaperPosition", "InspectPortfolio", "InspectLearningHistory", ResearchTools.READ, ResearchTools.COMPARE)
        const val OPEN = "OpenChart"
        const val UNDO = "UndoChart"
        /** They change which chart the others read. */
        val OPENS = setOf(OPEN, UNDO)
        /** The one tool that reads other markets than the one on the chart. */
        const val SCAN = "ScanMarkets"
        /** They change what the owner sees, so the view from before is kept. */
        val VIEW = OPENS + "ShowOnChart"
        /** Their results belong to no chart. */
        val AWAY = setOf(SCAN, ResearchTools.LIST, ResearchTools.READ, ResearchTools.COMPARE, ResearchTools.DOWNLOAD)
        private const val MAX_MARKETS = 12
        /** It needs a computer. */
        val WITHHELD = setOf("RunVectorBTResearch")
        const val MIN_SLIPPAGE = 0.01
        const val FORMULA = "Formula language: fields open high low close volume vwap bought, for a perpetual also funding open_interest long_short top_long_short, for two markets side by side also other_high other_low other_close; + - * / < <=, abs sign log max min pow if(c,x,y); over n bars: delay delta mean sum decay slope rsqr std skew ts_max ts_min ts_argmax ts_argmin ts_rank (x,n), corr cov (x,y,n). At most 120 bars back."
        /** The digits behind the point of a price are no time. */
        private val TIME = Regex("(?<![\\w.])1[0-9]{12}(?!\\w|\\.\\d)")
        private val LONG_DECIMAL = Regex("(?<![\\w.])\\d+\\.\\d{7,}(?:E-?\\d+)?")
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC)

        fun date(ms: Long): String = DATE.format(Instant.ofEpochMilli(ms))

        /** Times become dates and long decimals get six digits, because a model that converts them makes mistakes. */
        fun tidy(text: String): String = LONG_DECIMAL.replace(TIME.replace(text) { date(it.value.toLong()) }) { BigDecimal(it.value).round(MathContext(6)).stripTrailingZeros().toPlainString() }
    }
}
