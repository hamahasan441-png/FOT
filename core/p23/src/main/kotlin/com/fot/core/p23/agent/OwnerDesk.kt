package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.research.ExperimentRunOutcome
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.template.AiTemplateDraft
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.v4.protocol.ShownTrials

/** The simulated session of the owner. Both calls say what happened and throw the reason when nothing can be done. */
interface PaperOrders {
    fun exit(positionId: String, reason: String): String
    fun cancel(orderId: String, reason: String): String
}

/** The stored hypotheses. Their criteria were fixed before any result. */
class StoredHypotheses(private val orchestrator: AutonomousOrchestrator, private val costs: () -> ExecutionCosts, private val nowMs: () -> Long) {
    fun all(): List<Hypothesis> = orchestrator.hypothesisQueue().ifEmpty { orchestrator.seedHypothesisQueue(nowMs()) }

    /** The sentence of [ShownTrials], or null when the run is counted. */
    fun count(trials: com.fot.core.autonomous.stats.TrialRegistry?, hypothesis: Hypothesis, series: MarketSeries): String? =
        orchestrator.tried(hypothesis) { strategies, hypotheses -> ShownTrials.count(trials, series, strategies, hypotheses) }

    fun run(hypothesis: Hypothesis, series: MarketSeries): ExperimentRunOutcome = orchestrator.runHypothesis(hypothesis, series, costs = costs(), nowMs = nowMs())
}

/** Where drafts of chart templates wait. Only the owner can turn one into a template. */
interface TemplateDrafts {
    /** A template by its ID, or without one the template of the visible chart. */
    fun base(id: String?): ChartTemplate?
    fun open(): List<AiTemplateDraft>
    fun store(draft: AiTemplateDraft): TemplateOutcome<AiTemplateDraft>
}

/** Turns a typed call into one draft of a chart template. */
internal object TemplateDraftTool {
    private const val MAX_LINES = 8
    /** The owner has to look through them. */
    const val MAX_OPEN = 20
    private val LINE = Regex("([a-z0-9_.]+)\\s*(?:\\(([^()]*)\\))?")

    fun draft(input: Map<String, String>, desk: TemplateDrafts, stored: (String) -> FactorExpression?, nowMs: Long): Map<String, String> {
        val base = desk.base(input["baseTemplateId"]) ?: error("No template has the ID '${input["baseTemplateId"]}'. Leave it out to start from the template of the chart.")
        val lines = lines(input.getValue("indicators"), stored)
        val type = input["chartType"]?.let(ChartType::valueOf) ?: base.chart.chartType
        val name = input.getValue("name").trim().ifEmpty { error("A draft needs a name.") }
        val shown = lines.joinToString { it.label }.ifEmpty { "no indicators" }
        val id = "ai.draft." + Hashing.sha256("$name\n${base.id}\n$type\n$lines").take(12)
        val result = mapOf("id" to id, "base" to base.id, "chart" to type.label, "indicators" to shown,
            "note" to "A draft only. The chart and the templates did not change. The owner can apply or discard it in Template Studio.")
        val open = desk.open()
        if (open.any { it.id == id }) return mapOf("status" to "KNOWN") + result
        if (open.count { it.status != "APPLIED" } >= MAX_OPEN) error("$MAX_OPEN drafts wait for the owner already.")
        val template = base.copy(id = id, name = "AI Draft: $name", description = "${type.label}, $shown".take(400), isBuiltIn = false, createdAtEpochMs = nowMs, updatedAtEpochMs = nowMs,
            chart = base.chart.copy(chartType = type), indicators = lines)
        val draft = AiTemplateDraft(id, template.name, template.description, base.id, template, input.getValue("rationale").trim(), createdAtEpochMs = nowMs, generatedBy = "Master AI")
        return when (val r = desk.store(draft)) {
            is TemplateOutcome.Ok -> mapOf("status" to "DRAFT") + result
            is TemplateOutcome.Error -> error(r.message)
        }
    }

    /** Reads "ema(50), rsi, my.trend". Numbers go to the settings of an indicator in their order. */
    private fun lines(text: String, stored: (String) -> FactorExpression?): List<IndicatorDisplayConfig> {
        if (text.trim().equals("none", true)) return emptyList()
        val parts = text.split(Regex(",(?![^()]*\\))")).map { it.trim() }
        if (parts.size > MAX_LINES) error("A template takes $MAX_LINES indicators at most.")
        val lines = parts.map { part ->
            val (id, numbers) = (LINE.matchEntire(part.lowercase()) ?: error("'$part' is no indicator. Write names like ema(50), rsi(14).")).destructured
            val formula = stored(id)
            val meta = if (formula != null) FormulaIndicator.of(formula.text).metadata
            else (IndicatorRegistry.get(id) ?: error("There is no indicator '$id'. GetAvailableIndicators lists them.")).metadata
            val values = numbers.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val takes = meta.params.joinToString { "${it.key} ${number(it.min)} to ${number(it.max)}" }.ifEmpty { "no numbers" }
            if (values.size > meta.params.size) error("$id takes $takes.")
            val params = meta.params.mapIndexed { i, p ->
                val v = values.getOrNull(i) ?: return@mapIndexed p.key to p.defaultValue
                p.key to (v.toDoubleOrNull()?.takeIf { it in p.min..p.max && (!p.integerOnly || it % 1.0 == 0.0) } ?: error("$id takes $takes."))
            }.toMap()
            if (formula != null) IndicatorDisplayConfig(meta.id, id, params, displayOptions = mapOf(FormulaIndicator.OPTION to meta.name))
            else IndicatorDisplayConfig(id, if (values.isEmpty()) meta.name else "${meta.name} (${values.joinToString()})", params)
        }
        if (lines.map { it.indicatorId to it.params }.toSet().size < lines.size) error("The same indicator stands twice in the list.")
        return lines
    }

    private fun number(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
}
