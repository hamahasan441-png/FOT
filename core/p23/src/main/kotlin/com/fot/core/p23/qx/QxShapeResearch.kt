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
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.pattern.GroupResult
import com.fot.core.p23.quant.pattern.Likeness
import com.fot.core.p23.quant.pattern.PatternResult
import com.fot.core.p23.quant.pattern.PatternStudy
import com.fot.core.p23.quant.pattern.RepeatingShape
import com.fot.core.p23.quant.pattern.TellingResult
import com.fot.core.p23.qx.mission.MissionEvidence
import java.util.Locale

/**
 * Looks for patterns without a name in one imported dataset and stores the answer: times that look like the last one,
 * shapes that come back, kinds of shapes, and shapes that were chosen by what came after them. Whoever reads it can choose
 * any strategy because of it, so its trials count for every family.
 */
class QxShapeResearch(
    private val catalog: FileDatasetCatalog,
    private val trials: TrialRegistry?,
    /** The first time that the study may read, or null for the oldest bar. */
    private val fromMs: Long?,
    private val developmentLimit: (String) -> Long?,
) {
    constructor(catalog: FileDatasetCatalog, trials: TrialRegistry?, developmentLimit: (String) -> Long?) : this(catalog, trials, null, developmentLimit)

    sealed interface Result {
        data class Unavailable(val reason: String) : Result
        /** [trials] is null when nothing is stored, as in a session without persistence. */
        class Done(val series: MarketSeries, val plain: PatternResult, val groups: GroupResult, val telling: TellingResult, val trials: TrialCount?) : Result {
            val size: Int get() = plain.size
            internal val tried: List<String> get() = plain.tried + groups.tried + telling.tried
            /** Everything that was tested on the later part. The more it is, the clearer one of them must be. */
            val tests: Int = 1 + plain.shapes.size + groups.tests.size + telling.shapes.size
            val similarHolds: Boolean = plain.similar?.holds(tests) == true
            val groupsHold: Boolean = groups.tests.any { it.score?.holds(tests) == true }
            /** The shapes that came back most often, and then those that were chosen by what came after them and held. */
            val shapes: List<RepeatingShape> = plain.shapes + telling.shapes.filter(::holds)
            fun holds(shape: RepeatingShape): Boolean = shape.holds(tests)
            val held: Boolean get() = similarHolds || groupsHold || shapes.any(::holds)
        }
    }

    fun run(datasetId: String, size: Int, stop: () -> Boolean = { false }): Result {
        val bars = when (val b = StudyBars.load(catalog, datasetId, PatternStudy.MAX_BARS, fromMs, developmentLimit)) {
            is StudyBars.Unavailable -> return Result.Unavailable(b.reason)
            is StudyBars.Ready -> b
        }
        val study = PatternStudy.of(bars.series, bars.tradedVolume)
            ?: return Result.Unavailable("The study needs ${TimingStudy.MIN_BARS} closed bars, and ${bars.series.candles.size} may be read.")
        val plain = study.run(size, Likeness.SHAPE, stop)
        val groups = study.groups(size, stop)
        val telling = study.telling(size, COMPARED, stop)
        val count = trials?.recordAll(TrialRegistry.ANY, QxPatternResearch.HYPOTHESIS, (plain.tried + groups.tried + telling.tried).map { Hashing.sha256(it) }, QxResearchBridge.market(bars.series))
        return Result.Done(bars.series, plain, groups, telling, count)
    }

    /** Stores the answer, also when it is negative. The same study again stores nothing. Returns the number of new claims. */
    fun remember(done: Result.Done, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val datasetId = done.series.datasetId ?: return 0
        val manifest = catalog.get(datasetId) ?: return 0
        val bars = done.series.candles
        val end = bars.last().openTimeEpochMs + done.series.timeframe.minutes * 60_000L
        val runId = "shape-study:" + Hashing.sha256((listOf(datasetId, bars.first().openTimeEpochMs, end) + done.tried).joinToString("|")).take(24)
        if (memory.all().any { it.runId == runId }) return 0
        val claims = StudyClaims(ledger, runId, "shape-study", listOf(datasetId), manifest.instrument,
            ClaimEvidenceContext(manifest.instrument, manifest.assetClass, done.series.timeframe.label, sampleUnit = "shapes", dataToMs = end),
            done.tried.size, listOf("No costs are deducted.", "Shapes of another length can give another result."))
        var stored = claims.add(answer(done), if (done.held) ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT else ResearchMemoryCategory.REJECTED_HYPOTHESIS,
            if (done.held) KnowledgeSubject.MARKET_BEHAVIOR else KnowledgeSubject.NEGATIVE, "pattern:unnamed")
        done.shapes.forEachIndexed { i, s -> if (done.holds(s)) stored += claims.add("${name(done, i)}. ${line(s, true)}", ResearchMemoryCategory.UNTESTED_ASSUMPTION, KnowledgeSubject.MARKET_BEHAVIOR, "pattern:shape${i + 1}") }
        return stored
    }

    companion object {
        /** Shapes that are compared by what came after them. */
        const val COMPARED = 100
        /** Places of one shape that a chart shows. */
        private const val SHOWN = 3

        fun similarLine(held: Boolean) = if (held) "What came after similar earlier times told something about the next move in both parts of the history." else "What came after similar earlier times told nothing reliable about the next move."

        fun shapesLine(size: Int, shapes: Int, held: Int) = if (shapes == 0) "No shape of $size bars came back often enough."
            else "$shapes shapes came back often. After ${if (held == 0) "none" else "$held"} of them the price moved otherwise than usual in both parts and more than chance allows."

        fun groupsLine(held: Boolean) = if (held) "The kind of shape told something about the next move in both parts of the history."
            else "The kind of shape told nothing reliable about the next move, also not together with the market state or the strength of the moves."

        fun tellingLine(compared: Int, best: Int, held: Int) = "$compared shapes were compared by what came after them in the earlier part. ${if (held == 0) "None" else "$held"} of the $best best ones held in the later part."

        fun answer(done: Result.Done): String = listOf(shapesLine(done.size, done.plain.shapes.size, done.plain.shapes.count(done::holds)), similarLine(done.similarHolds), groupsLine(done.groupsHold),
            tellingLine(done.telling.compared, done.telling.shapes.size, done.telling.shapes.count(done::holds))).joinToString(" ")

        fun line(shape: RepeatingShape, held: Boolean): String = "It came back ${shape.firstCount} times in the earlier part and ${shape.laterCount} times in the later part. The next ${PatternStudy.HORIZON} bars moved " +
            "${number(shape.firstEdge)} and ${number(shape.laterEdge)} average ranges against the usual move. " + if (held) "That is more than chance allows." else "Chance alone gives as much."

        private fun number(x: Double) = String.format(Locale.ROOT, "%+.2f", x)

        fun name(done: Result.Done, index: Int) = "Shape ${index + 1} of ${done.size} bars"

        /** The shape at [index] as a finding with its form and its last places. */
        fun evidence(done: Result.Done, index: Int, nowMs: Long): MissionEvidence {
            val shape = done.shapes[index]
            val held = done.holds(shape)
            return MissionEvidence(name(done, index), line(shape, held), drawings(done.series, name(done, index), shape, held, nowMs), shape = shape.shape.toList())
        }

        /** The last places of a shape as boxes around their bars. The label says what came after it, so nobody takes a box for a signal. */
        fun drawings(series: MarketSeries, name: String, shape: RepeatingShape, held: Boolean, nowMs: Long): List<DrawingObject> {
            val size = shape.shape.size
            val after = if (!held) "nothing reliable came after it" else if (shape.laterEdge > 0) "after it the price rose more than usual" else "after it the price fell more than usual"
            return shape.places.takeLast(SHOWN).map { at ->
                val bars = series.candles.subList(at - size + 1, at + 1)
                val anchors = listOf(DrawingAnchor(bars.first().openTimeEpochMs, bars.maxOf { it.high }), DrawingAnchor(bars.last().openTimeEpochMs, bars.minOf { it.low }))
                DrawingObject(id = "shape_" + Hashing.sha256("${series.symbol}|${series.timeframe}|${shape.shape.joinToString()}|${anchors.first().timeMs}").take(12), tool = DrawingTool.RECTANGLE, anchors = anchors,
                    style = DrawingStyle(colorToken = "info", lineWidth = 1.5f), label = "$name, came back ${shape.places.size} times, $after", createdAtEpochMs = nowMs, updatedAtEpochMs = nowMs,
                    symbol = series.symbol, seenUntilMs = bars.last().openTimeEpochMs + series.timeframe.minutes * 60_000L)
            }
        }
    }
}
