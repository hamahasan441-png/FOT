package com.fot.core.p23.omega.exam

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.FalseDiscovery
import com.fot.core.model.Candle
import com.fot.core.p23.agent.hasTradedVolume
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineRegistry
import com.fot.core.p23.qx.StudyBars
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File

/** Which engines may speak for a side. The owner chooses. */
@Serializable
enum class Voters(val label: String, val about: String) {
    ALL("All engines", "Every engine speaks, except one that an exam found to point the wrong way on this market."),
    PROVEN("Only proven engines", "Only engines that an exam found useful on this market speak. Where none has a proof, the answer stays Wait."),
}

/** What the exams say about one market, and which engines may not speak there. */
class Judgement(val report: ExamReport?, val voters: Voters, val muted: Set<EngineId>)

@Serializable data class ExamBook(val reports: List<ExamReport> = emptyList(), val voters: Voters = Voters.ALL)

/**
 * Runs exams and keeps the newest one of each market. Who runs many exams finds something by luck, so a finding counts
 * only as long as it is clear after the correction for all exams that are kept here.
 */
class ExamDesk(file: File?) {
    private val store = file?.let { P23JsonStore(it, ExamBook.serializer()) }
    // Read at the first use, which is never on the main thread.
    private var known: ExamBook? = null
    private var judged: List<ExamReport>? = null
    @Volatile var problem: String? = null; private set

    private fun book(): ExamBook = known ?: ((store?.load() as? StoreLoadResult.Loaded)?.value ?: ExamBook()).also { known = it }

    private fun save(next: ExamBook): Boolean {
        if (store != null && !store.save(next)) { problem = store.lastSaveWarning ?: "The exam could not be saved."; return false }
        problem = null
        known = next
        judged = null
        return true
    }

    /** The kept exams with today's rules, the newest first, as they stand after the correction for all of them. */
    @Synchronized fun all(): List<ExamReport> = judged ?: together(book().reports.filter { it.rules == EngineExam.VERSION }).asReversed().also { judged = it }

    @Synchronized fun voters(): Voters = book().voters

    @Synchronized fun choose(voters: Voters): Boolean = save(book().copy(voters = voters))

    @Synchronized fun of(market: ReadMarket): ExamReport? = all().firstOrNull { it.market == market }

    @Synchronized fun judge(market: ReadMarket): Judgement = of(market).let { r -> Judgement(r, voters(), muted(r, voters())) }

    @Synchronized fun keep(r: ExamReport): Boolean = save(book().let { b -> b.copy(reports = (b.reports.filter { it.market != r.market && it.rules == EngineExam.VERSION } + r).takeLast(MAX)) })

    /**
     * Examines the engines on the last [most] finished bars up to the end of [series]. A stored dataset is read from [catalog]
     * without its reserved part; for a live market [history] gives older bars.
     */
    fun run(series: MarketSeries, costs: ExecutionCosts, most: Int, nowMs: Long, catalog: FileDatasetCatalog?, developmentLimit: (String) -> Long?, history: (MarketSeries, Int) -> List<Candle>,
            progress: (done: Int, all: Int) -> Unit, cancelled: () -> Boolean): ExamOutcome {
        val step = series.timeframe.minutes * 60_000L
        val shown = if (series.isSynthetic) series.candles else series.candles.dropLastWhile { it.openTimeEpochMs + step > nowMs }
        val end = shown.lastOrNull()?.openTimeEpochMs ?: return ExamOutcome.Unavailable("The chart has no finished bar.")
        val id = series.datasetId
        var traded = series.hasTradedVolume
        val whole = if (id == null) series.copy(candles = history(series.copy(candles = shown), most).takeWhile { it.openTimeEpochMs <= end }.takeLast(most), regimeByIndex = null)
        else when (val got = StudyBars.load(catalog ?: return ExamOutcome.Unavailable("The datasets are not available."), id, most, developmentLimit = developmentLimit)) {
            is StudyBars.Unavailable -> return ExamOutcome.Unavailable(got.reason)
            // A replay does not see later bars, and a chart with larger bars than the dataset keeps its own.
            is StudyBars.Ready -> if (got.series.timeframe != series.timeframe) series else {
                traded = got.tradedVolume
                got.series.copy(candles = got.series.candles.takeWhile { it.openTimeEpochMs <= end })
            }
        }
        if (cancelled()) return ExamOutcome.Stopped
        val price = whole.candles.lastOrNull()?.close ?: return ExamOutcome.Unavailable("There is no finished bar.")
        return EngineExam.run(whole, traded, roundTripPct(costs, price), EngineRegistry.all, progress, cancelled)
    }

    companion object {
        /** One exam of each market is kept, and of more markets than this the newest. */
        const val MAX = 60

        /** What it costs to go in and out, in percent of the value. */
        fun roundTripPct(c: ExecutionCosts, price: Double): Double = 2 * (c.commissionPct + c.slippagePct) + 100 * c.spreadTicks * c.tickSize / price

        fun muted(r: ExamReport?, voters: Voters): Set<EngineId> {
            fun with(v: ExamVerdict) = r?.lines.orEmpty().filter { it.question == ExamQuestion.SIDE && it.verdict == v }.mapNotNullTo(HashSet()) { it.engine }
            return if (voters == Voters.ALL) with(ExamVerdict.WRONG_WAY) else EngineId.entries.toSet() - with(ExamVerdict.HELPS)
        }

        /** Corrects the findings of [all] for each other. An exam can only lose a finding here, never win one. */
        internal fun together(all: List<ExamReport>): List<ExamReport> {
            val real = all.filter { !it.synthetic }
            if (real.size < 2) return all
            fun <K : Any> corrected(of: List<Pair<K, Double?>>): Map<K, Double> = of.filter { it.second != null }.let { l -> l.map { it.first }.zip(FalseDiscovery.adjusted(l.map { it.second!! })).toMap() }
            val lines = corrected(real.flatMapIndexed { i, r -> r.lines.mapIndexed { j, l -> (i to j) to l.chance } })
            val votes = corrected(real.mapIndexed { i, r -> i to r.together?.chance })
            val signals = corrected(real.mapIndexed { i, r -> i to r.signals.chance })
            fun weigh(l: ExamLine, c: Double?): ExamLine {
                if (c == null || l.corrected == null) return l
                val worse = maxOf(c, l.corrected)
                return if (worse < FalseDiscovery.LIMIT || l.verdict == ExamVerdict.NO_PROOF) l.copy(corrected = worse)
                else l.copy(corrected = worse, verdict = ExamVerdict.NO_PROOF, why = "It was clear in this exam alone, but among ${real.size} exams luck gives as much.")
            }
            return all.map { r ->
                val i = real.indexOfFirst { it === r }
                if (i < 0) r else r.copy(together = r.together?.let { weigh(it, votes[i]) }, lines = r.lines.mapIndexed { j, l -> weigh(l, lines[i to j]) },
                    signals = r.signals.copy(corrected = signals[i]))
            }
        }
    }
}
