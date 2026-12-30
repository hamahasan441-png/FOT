package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.template.ReadingMode
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.chart.ReadingContext
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.CrossMarkets
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.FoundVoice
import com.fot.core.p23.omega.engine.SignalTrack
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.engine.priceText
import com.fot.core.p23.omega.exam.ExamWords
import com.fot.core.p23.omega.exam.Judgement
import com.fot.core.p23.omega.exam.Voters
import com.fot.core.p23.omega.risk.RiskPlan
import com.fot.core.p23.qx.researcher.SchoolReadings
import java.util.Locale

/** The answer of the 24 engines for a chart in words. It is the reading that the owner sees, and nothing of it is saved. */
internal object EngineReadTool {
    const val NAME = "ReadEngines"

    /** [asOfMs] is the time of a replay, or 0. Only finished bars are read. */
    fun read(series: MarketSeries, nowMs: Long, asOfMs: Long, context: ReadingContext, judge: (ReadMarket) -> Judgement?, found: (ReadMarket) -> FoundVoice? = { null }): Map<String, String> {
        val step = series.timeframe.minutes * 60_000L
        val last = series.candles.lastOrNull() ?: error("The visible series has no bar.")
        // Made prices do not follow the clock.
        val at = if (asOfMs > 0L) asOfMs else if (series.isSynthetic) last.openTimeEpochMs + step + series.publicationLagMs else nowMs
        val input = EngineInput.at(series, at, null, context.flow, context.positions, context.crowd, context.spreadPct, context.usualSpreadPct, context.quoteAtMs, context.news)
        if (input.bars.isEmpty()) error("The visible series has no closed bar.")
        val scope = ToolExecutionScope.current()
        val market = ReadMarket(series.symbol, series.timeframe.label, series.feedId)
        val judgement = judge(market)
        val (world, readings) = WorldModel.read(input, EngineRuntime(), judgement?.muted.orEmpty(), CrossMarkets.read(input, context.others), found(market)) { scope?.requireActive(); false }
        val r = ChartReading(market, at, world, readings, null, emptyList(), input.last?.close, SignalTrack(0, 0, 0, null, null), 0)
        fun facts(mode: ReadingMode) = ReadingWords.facts(mode, r, ::priceText) { it.toString() }
        return mapOf(
            "symbol" to series.symbol, "timeframe" to series.timeframe.label, "synthetic" to series.isSynthetic.toString(), "bars" to input.bars.size.toString(), "lastBarEnded" to world.closedMs.toString(),
            "answer" to world.verdict.label, "why" to world.reasons.joinToString(" "),
            "idea" to (world.idea?.let { i -> "${if (i.side == Direction.LONG) "buy" else "sell"} at ${priceText(i.entry)}, stop ${priceText(i.stop)}, target ${i.target?.let(::priceText) ?: "none"}. No order was made." } ?: "none"),
            "wrongWhen" to world.invalidation,
            "risk" to (RiskPlan.of(r, null)?.let { p -> ReadingWords.risk(p, ::priceText).joinToString(". ") { "${it.first}: ${it.second}" } + ". " + ReadingWords.riskSource(p.reach) } ?: "Not known: there is no idea, or there are too few bars for a forecast of the move."),
            "voices" to world.voices.joinToString("; ") { v -> "${v.family.label.lowercase()} ${ReadingWords.way(v.side)} ${String.format(Locale.ROOT, "%+.2f", v.lean)}" }.ifEmpty { "none" },
            "conflicts" to world.conflicts.joinToString(" ").ifEmpty { "none" },
            "facts" to (facts(ReadingMode.X) + facts(ReadingMode.PRO)).joinToString("\n") { "${it.name}: ${it.value}" },
            "engines" to ReadingWords.engines(r).joinToString("; ") { (id, text) -> "${id.label}: $text" },
            "schoolStudies" to SchoolReadings.snapshot(input) { scope?.requireActive() },
            "unknown" to world.unknown.joinToString(" ").ifEmpty { "nothing" },
            "exam" to (judgement?.report?.let(ExamWords::line) ?: "These engines were not tested on the past of this market. The owner can start the exam in Research."),
            "voters" to (judgement?.voters ?: Voters.ALL).about,
            "note" to "A reading by fixed rules, not a forecast and no advice. ${ExamWords.standing(judgement, world)?.text.orEmpty()} Your account was not read.")
    }
}
