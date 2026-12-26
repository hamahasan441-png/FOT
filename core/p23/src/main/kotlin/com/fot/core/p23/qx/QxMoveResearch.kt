package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.moves.MoveCondition
import com.fot.core.p23.quant.moves.MoveFamily
import com.fot.core.p23.quant.moves.MoveReport
import com.fot.core.p23.quant.moves.MoveSettings
import com.fot.core.p23.quant.moves.MoveStudy
import com.fot.core.p23.quant.moves.MoveVerdict
import java.util.Locale

/**
 * Runs [MoveStudy] on one imported dataset, before its reserved bars, and stores the answer, also when nothing held. Whoever
 * reads it can choose any strategy because of it, so its trials count for every family.
 */
class QxMoveResearch(
    private val catalog: FileDatasetCatalog,
    private val trials: TrialRegistry?,
    /** The first time that the study may read, or null for the oldest bar. */
    private val fromMs: Long?,
    private val developmentLimit: (String) -> Long?,
) {
    sealed interface Result {
        data class Unavailable(val reason: String) : Result
        /** [trials] are those of the chosen dataset; null when nothing is stored, as in a session without persistence. */
        class Done(val datasetId: String, val series: MarketSeries, val report: MoveReport, val trials: TrialCount?) : Result
    }

    fun run(datasetId: String, settings: MoveSettings? = null, stop: () -> Boolean = { false }): Result {
        val bars = when (val b = StudyBars.load(catalog, datasetId, MAX_BARS, fromMs, developmentLimit)) {
            is StudyBars.Unavailable -> return Result.Unavailable(b.reason)
            is StudyBars.Ready -> b
        }
        val candles = bars.series.candles
        val chosen = settings ?: MoveSettings.forTimeframe(bars.series.timeframe)
        chosen.problem()?.let { return Result.Unavailable(it) }
        if (candles.size < MoveStudy.MIN_BARS) return Result.Unavailable("The study needs ${MoveStudy.MIN_BARS} closed bars before the reserved part, and ${candles.size} may be read.")
        val report = MoveStudy.run(candles, bars.series.timeframe, bars.tradedVolume, chosen, stop)
            ?: return Result.Unavailable("Too few bars remain after the warm-up of ${MoveStudy.LONG} bars.")
        val count = if (report.tests == 0 || trials == null) null else trials.recordAll(TrialRegistry.ANY, HYPOTHESIS, hashes(report), QxResearchBridge.market(bars.series))
        return Result.Done(datasetId, bars.series, report, count)
    }

    /** Stores the answer, also when it is negative. The same study again stores nothing. Returns the number of new claims. */
    fun remember(done: Result.Done, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val r = done.report
        val manifest = catalog.get(done.datasetId) ?: return 0
        if (r.tests == 0) return 0
        val c = done.series.candles
        val end = c.last().openTimeEpochMs + done.series.timeframe.minutes * 60_000L
        val runId = "move-study:" + Hashing.sha256(listOf(done.datasetId, c.first().openTimeEpochMs, end, r.settings).joinToString("|")).take(24)
        if (memory.all().any { it.runId == runId }) return 0
        val claims = StudyClaims(ledger, runId, "move-study", listOf(done.datasetId), manifest.instrument,
            ClaimEvidenceContext(manifest.instrument, manifest.assetClass, done.series.timeframe.label, sampleUnit = "samples", dataToMs = end),
            r.tests, LIMITS)
        var stored = claims.add(answer(r), if (r.held.isEmpty()) ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT,
            if (r.held.isEmpty()) KnowledgeSubject.NEGATIVE else KnowledgeSubject.MARKET_BEHAVIOR, "moves:all")
        for (x in r.held) stored += claims.add(line(x), ResearchMemoryCategory.UNTESTED_ASSUMPTION, KnowledgeSubject.MARKET_BEHAVIOR, about(x))
        for (x in r.conditions.filter { it.verdict == MoveVerdict.NOT_REPLICATED }) stored += claims.add(line(x), ResearchMemoryCategory.REJECTED_HYPOTHESIS, KnowledgeSubject.NEGATIVE, about(x))
        return stored
    }

    companion object {
        const val MAX_BARS = 60_000
        internal const val HYPOTHESIS = "moves"
        val LIMITS = listOf(
            "A held condition is an association measured before the moves. It does not show a cause.",
            "A large move is one of the largest moves of the earlier part; another size or horizon can give another answer.",
            "The reserved bars of the dataset were not read.",
        )

        internal fun hashes(r: MoveReport): List<String> = r.conditions.filter { it.earlier.test != null }.map { Hashing.sha256("${about(it)}|${r.settings.horizon}|${r.settings.eventShare}") }
        private fun about(x: MoveCondition) = "moves:${x.family.name.lowercase()}:${x.feature.name.lowercase()}"

        private fun number(x: Double) = String.format(Locale.ROOT, "%.2f", x)
        private fun percent(x: Double) = String.format(Locale.ROOT, "%.0f %%", x * 100)
        private fun p(x: Double?) = if (x == null) "-" else if (x < 0.0001) "< 0.0001" else String.format(Locale.ROOT, "%.4f", x)

        fun answer(r: MoveReport): String {
            val early = r.events(later = false)
            val late = r.events(later = true)
            val head = "Large moves within ${r.settings.horizon} bars: ${early.size} in the earlier part and ${late.size} in the later part " +
                "(the largest ${percent(r.settings.eventShare)}, at least ${number(r.thresholdTimesUsual)} times the usual move), each compared with up to ${r.settings.controlsPerEvent} ordinary ones" +
                (if (r.matchedByHour) " of the same hour" else "") + ". ${r.tests} conditions were tested."
            val held = r.held
            return head + " " + when {
                r.tests == 0 -> "There were too few large moves for a test."
                held.isEmpty() -> "No condition held in both parts after the correction for ${r.tests} tests."
                else -> "${held.size} held in both parts: ${held.joinToString { "${it.feature.label.lowercase()} (${it.family.label.lowercase()})" }}. These are associations, not causes."
            }
        }

        /** One condition in words, with its numbers and, when it held, its rate on the later part. */
        fun line(x: MoveCondition): String {
            val side = if (x.higher) "higher" else "lower"
            val compared = if (x.family == MoveFamily.SIZE) "before large moves than before ordinary ones" else "before large moves up than before large moves down"
            val parts = "earlier part: medians ${number(x.earlier.medianCases)} and ${number(x.earlier.medianOthers)}, corrected p ${p(x.earlier.adjustedP)}; " +
                "later part: medians ${number(x.later.medianCases)} and ${number(x.later.medianOthers)}, corrected p ${p(x.later.adjustedP)}"
            val law = x.law?.let { l ->
                val where = if (l.high) "at or above ${number(l.cut)}" else "at or below ${number(l.cut)}"
                val what = if (x.family == MoveFamily.SIZE) "a large move followed" else "the large move went up"
                val split = listOfNotNull(l.inTrend?.let { "${percent(it)} after straight bars" }, l.inRange?.let { "${percent(it)} after choppy bars" }).joinToString(", ")
                " On the later part, $what ${percent(l.rate)} of ${l.bars} times when the value was $where (95 % from ${percent(l.low)} to ${percent(l.upper)}), against ${percent(l.baseRate)} of ${l.baseBars} times in general" +
                    (if (split.isEmpty()) "." else "; $split.")
            }.orEmpty()
            return "${x.feature.label} (${x.feature.meaning}) was $side $compared. ${x.verdict.label}: $parts.$law"
        }

        /** Vertical lines at the largest moves of the later part; green when the move went up. A line is known only after its move. */
        fun drawings(done: Result.Done, nowMs: Long): List<DrawingObject> {
            val s = done.series
            val step = s.timeframe.minutes * 60_000L
            return done.report.events(later = true).sortedByDescending { it.size }.take(MoveStudy.EXAMPLES).sortedBy { it.index }.map { e ->
                val anchor = DrawingAnchor(e.timeMs, s.candles[e.index].close)
                DrawingObject(id = "move_" + Hashing.sha256("${s.symbol}|${s.timeframe}|${e.timeMs}").take(12), tool = DrawingTool.VERTICAL_LINE, anchors = listOf(anchor),
                    style = DrawingStyle(colorToken = if (e.up) "bull" else "bear"), label = "Large move ${if (e.up) "up" else "down"} within ${done.report.settings.horizon} bars",
                    createdAtEpochMs = nowMs, updatedAtEpochMs = nowMs, symbol = s.symbol, seenUntilMs = e.timeMs + (done.report.settings.horizon + 1) * step)
            }
        }
    }
}
