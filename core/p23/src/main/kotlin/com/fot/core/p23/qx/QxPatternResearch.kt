package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.marketdata.MarketDataService
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.pattern.KnownPatternReport
import com.fot.core.p23.quant.pattern.KnownPatternResult
import com.fot.core.p23.quant.pattern.KnownPatternStudy
import com.fot.core.p23.quant.pattern.PatternEvent
import com.fot.core.p23.quant.pattern.PatternMarket
import com.fot.core.p23.quant.pattern.PatternPart
import com.fot.core.p23.quant.pattern.PatternStudy
import java.util.Locale

/**
 * Runs [KnownPatternStudy] on imported datasets and stores the answer. Whoever reads it can choose any strategy because
 * of it, so its trials count for every family.
 */
class QxPatternResearch(
    private val catalog: FileDatasetCatalog,
    private val trials: TrialRegistry?,
    /** The first time that the study may read, or null for the oldest bar. */
    private val fromMs: Long?,
    private val developmentLimit: (String) -> Long?,
) {
    constructor(catalog: FileDatasetCatalog, trials: TrialRegistry?, developmentLimit: (String) -> Long?) : this(catalog, trials, null, developmentLimit)

    sealed interface Result {
        data class Unavailable(val reason: String) : Result
        /** [trials] are those of the chosen dataset; null when nothing is stored, as in a session without persistence. */
        class Done(val study: KnownPatternReport, val trials: TrialCount?) : Result
    }

    /** How many datasets a study of all markets would read: the chosen one and one for every other instrument of its kind and timeframe. */
    fun markets(datasetId: String): Int = catalog.get(datasetId)?.let { minOf(1 + FactorMarket.peers(catalog, it).size, MAX_MARKETS) } ?: 0

    /** [all] adds the other markets of the same kind and timeframe. */
    fun run(datasetId: String, size: Int, all: Boolean = false, stop: () -> Boolean = { false }): Result {
        val chosen = catalog.get(datasetId) ?: return Result.Unavailable("The selected dataset is not in the catalog.")
        val manifests = listOf(chosen) + if (all) FactorMarket.peers(catalog, chosen).take(MAX_MARKETS - 1) else emptyList()
        // Markets move together, so the reserved part of one is reserved in all.
        val limit = manifests.minOf { developmentLimit(it.datasetId) ?: return Result.Unavailable("Cannot verify frozen research history.") }
        val markets = manifests.mapNotNull { m ->
            if (stop()) throw InterruptedException("Stopped.")
            when (val b = StudyBars.load(catalog, m.datasetId, if (all) MAX_BARS / 2 else MAX_BARS, fromMs) { limit }) {
                is StudyBars.Unavailable -> if (m === chosen) return Result.Unavailable(b.reason) else null
                is StudyBars.Ready -> if (m === chosen && b.series.candles.size < KnownPatternStudy.MIN_BARS) return Result.Unavailable(tooShort(b.series.candles.size)) else PatternMarket(b.series, ChartDatasets.assumedCosts(m))
            }
        }
        val study = KnownPatternStudy.run(markets, size, stop) ?: return Result.Unavailable(tooShort(0))
        // Every market was looked at, so every market has these trials.
        val counts = if (study.tried.isEmpty() || trials == null) emptyList() else study.markets.map { trials.recordAll(TrialRegistry.ANY, HYPOTHESIS, hashes(study), QxResearchBridge.market(it)) }
        return Result.Done(study, counts.firstOrNull { !it.verified } ?: counts.firstOrNull())
    }

    /** Stores the answer, also when it is negative. The same study again stores nothing. Returns the number of new claims. */
    fun remember(done: Result.Done, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val study = done.study
        val datasetIds = study.markets.map { it.datasetId ?: return 0 }
        val manifest = catalog.get(datasetIds.first()) ?: return 0
        if (study.tested.isEmpty()) return 0
        val timeframe = study.markets.first().timeframe
        val end = study.markets.maxOf { it.candles.last().openTimeEpochMs } + timeframe.minutes * 60_000L
        val runId = "pattern-study:" + Hashing.sha256((datasetIds.sorted() + study.markets.minOf { it.candles.first().openTimeEpochMs } + end + study.tried).joinToString("|")).take(24)
        if (memory.all().any { it.runId == runId }) return 0
        val instrument = if (datasetIds.size == 1) manifest.instrument else ""
        val claims = StudyClaims(ledger, runId, "pattern-study", datasetIds, instrument,
            ClaimEvidenceContext(instrument, manifest.assetClass, timeframe.label, sampleUnit = "patterns", dataToMs = end),
            study.tried.size, listOf("A case is right when the price goes ${number(KnownPatternStudy.TARGET)} average ranges in the direction of the pattern before it goes as far against it.", "Other definitions of the same patterns can give other results."))
        val held = study.held
        var stored = claims.add(answer(study), if (held.isEmpty()) ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT,
            if (held.isEmpty()) KnowledgeSubject.NEGATIVE else KnowledgeSubject.MARKET_BEHAVIOR, "pattern:named")
        for (r in held) stored += claims.add(line(r) + (if (instrument.isEmpty()) " Markets: ${study.markets.joinToString { it.symbol }}." else ""), ResearchMemoryCategory.UNTESTED_ASSUMPTION, KnowledgeSubject.MARKET_BEHAVIOR, "pattern:${r.kind.name.lowercase()}")
        return stored
    }

    companion object {
        const val MAX_BARS = 50_000
        const val MAX_MARKETS = 12
        internal const val HYPOTHESIS = "patterns"
        internal fun hashes(study: KnownPatternReport): List<String> = study.tried.map { Hashing.sha256(it) }

        fun tooShort(bars: Int): String = "The study needs ${KnownPatternStudy.MIN_BARS} closed bars, and $bars may be read."
        private fun number(x: Double) = String.format(Locale.ROOT, "%.1f", x)
        private fun points(share: Double) = String.format(Locale.ROOT, "%+.1f", share * 100)
        private fun percent(share: Double) = QxLevelResearch.percent(share)

        fun answer(study: KnownPatternReport): String {
            val n = study.tested.size
            val held = study.held
            val where = if (study.markets.size == 1) "" else " in ${study.markets.size} markets together"
            return when {
                n == 0 -> "No pattern came often enough to test it: ${PatternStudy.MIN_FIRST} cases in the earlier part and ${PatternStudy.MIN_LATER} in the later part are needed."
                held.isEmpty() -> "$n patterns were tested$where. After none of them did the price go one way more often than usual in both parts of the data, beyond what chance allows."
                else -> "$n patterns were tested$where. After ${held.size} of them the price went one way more often than usual in both parts of the data, beyond what chance allows: ${held.joinToString { it.kind.label }}."
            }
        }

        fun part(p: PatternPart): String = if (p.cases == 0) "never" else "${percent(p.right)} right in ${p.cases} cases, usual ${percent(p.usual)}"

        /** What a held pattern is worth: whether it follows its claim, whether the last moves tell the same, and whether it pays. */
        fun meaning(r: KnownPatternResult): String = listOfNotNull(
            if (r.against) "The price did the opposite of what the pattern claims." else null,
            if (r.explained) "Bars after the same last moves did as well without the pattern." else null,
            if (!r.pays) "It does not pay for the costs, which need ${percent(r.needed)}." else null,
        ).joinToString(" ")

        fun line(r: KnownPatternResult): String = "${r.kind.label}: earlier part ${part(r.first)}; later part ${part(r.later)}. ${meaning(r)}".trim()

        /** Everything that the study measured about one pattern, as name and value. */
        fun details(r: KnownPatternResult): List<Pair<String, String>> = listOfNotNull(
            "Earlier part" to part(r.first),
            "Later part" to part(r.later),
            r.range?.let { "Range of the difference" to "${points(it.first)} to ${points(it.second)} points" },
            "Shifted copies as strong" to percent(r.shiftedP),
            "Difference to bars after the same moves" to "${points(r.sameMoves)} of ${points(r.later.edge)} points",
            if (r.markets.size > 1) "Same direction in" to "${r.markets.count { it * r.later.edge > 0 }} of ${r.markets.size} markets" else null,
            "Costs need" to "${percent(r.needed)} right",
            r.moves.takeIf { it.size == 3 }?.let { m -> "Move after ${TimingStudy.HORIZON} bars" to "10 % of cases below ${signed(m[0])}, half below ${signed(m[1])}, 90 % below ${signed(m[2])} average ranges" },
            "Comes" to "${number(r.frequency)} times in 1,000 bars",
            "Known" to if (r.delay == 0) "with its last corner" else "${r.delay} bars after its last corner",
        )

        private fun signed(x: Double) = String.format(Locale.ROOT, "%+.1f", x)

        /** The corners of a pattern as one drawing. The label says since when the pattern was known. */
        fun drawing(series: MarketSeries, event: PatternEvent, nowMs: Long): DrawingObject {
            fun time(bar: Int) = series.candles[bar].openTimeEpochMs
            val knownMs = time(event.knownAt) + series.timeframe.minutes * 60_000L
            val corners = event.points.map { DrawingAnchor(time(it.bar), it.price) }
            // One corner alone gets a line to the close that completed the pattern.
            val anchors = if (corners.size > 1) corners else corners + DrawingAnchor(time(event.knownAt), series.candles[event.knownAt].close)
            return DrawingObject(id = "pattern_" + Hashing.sha256("${series.symbol}|${event.kind}|${event.up}|" + anchors.joinToString("|") { "${it.timeMs}:${it.price}" }).take(12), tool = DrawingTool.PATH, anchors = anchors,
                style = DrawingStyle(colorToken = "info", lineWidth = 1.5f), label = "${event.kind.label}, known ${MarketDataService.formatUtc(knownMs)}, claims that the price ${if (event.up) "rises" else "falls"}",
                createdAtEpochMs = nowMs, updatedAtEpochMs = nowMs, symbol = series.symbol, seenUntilMs = knownMs)
        }
    }
}
