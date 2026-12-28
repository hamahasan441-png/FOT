package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.p23.agent.formulaFields
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.DnaResult
import com.fot.core.p23.omega.dna.DnaScore
import com.fot.core.p23.omega.dna.DnaStart
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.researcher.SchoolLibrary
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Fixed school rules on one development series. Only the overall table can nominate rules. */
object StrategyTournament {
    const val VERSION = "school-tournament-1"
    const val LIMIT = 200
    const val OVERALL = "Overall"
    const val POLICY = "Development only. At least 30 trades and positive mean R after costs in each part. " +
        "Rank by the weaker t-statistic after removing each part's best time block. Only positive scores qualify."

    internal fun roster(series: MarketSeries): List<DnaStart> {
        val fields = series.formulaFields
        return SchoolLibrary.studies.flatMap { study ->
            study.eligible(fields).values.map { DnaStart(it.recipe.dna!!, study.group) }
        }.distinctBy { it.dna.key() }
    }

    internal fun fingerprint(starts: List<DnaStart>) = VERSION + "-" +
        Hashing.sha256(starts.joinToString("\n") { it.origin + "|" + it.dna.key() })

    fun label(t: DnaTrial): String {
        val title = SchoolLibrary.byGroup[t.origin]?.title ?: t.origin
        val filter = t.dna.states.singleOrNull()?.kind?.label ?: "no filter"
        return "$title · ${t.dna.sides.label} · $filter"
    }

    class Row(val trial: DnaTrial, val first: DnaScore?, val later: DnaScore?) {
        val strength = minOf(first?.robust ?: 0.0, later?.robust ?: 0.0)
        val drawdown = maxOf(first?.drawdownR ?: 0.0, later?.drawdownR ?: 0.0)
        val sufficient = first != null && later != null && first.trades >= DnaTrial.MIN_TRADES &&
            later.trades >= DnaTrial.MIN_TRADES && listOf(first.meanR, later.meanR, first.robust, later.robust,
                first.drawdownR, later.drawdownR, first.t, later.t).all { it.isFinite() }
        val reason = when {
            first == null || later == null -> "Missing result"
            first.trades < DnaTrial.MIN_TRADES || later.trades < DnaTrial.MIN_TRADES -> "Too few trades"
            !sufficient -> "Invalid result"
            first.meanR <= 0 || later.meanR <= 0 -> "Nonpositive mean"
            strength <= 0 -> "Unstable across blocks"
            else -> null
        }
        fun summary() = String.format(Locale.ROOT, "%s · score %.3f · %d/%d trades · mean %+.3f/%+.3f R · max split drawdown %.2f R",
            label(trial), strength, first!!.trades, later!!.trades, first.meanR, later.meanR, drawdown)
    }

    class Table(val ranked: List<Row>, val excluded: List<Pair<Row, String>>, val adjusted: Map<Int, Double> = emptyMap()) {
        fun summary(row: Row): String {
            val p = adjusted[row.trial.number] ?: return row.summary()
            return row.summary() + String.format(Locale.ROOT, " · Holm p ≈ %.3g", p) + if (p > 0.05) " (exploratory)" else ""
        }
    }

    internal fun row(t: DnaTrial, context: String) = if (context == OVERALL) Row(t, t.score, t.later)
        else Row(t, t.firstContexts[context], t.laterContexts[context])

    /** Identical entries in both parts get one place. Keep the simpler rule when performance ties. */
    fun table(trials: List<DnaTrial>, context: String = OVERALL, review: Boolean = false): Table {
        val rows = trials.map { row(it, context) }
        val adjusted = if (review && context == OVERALL) TournamentReview.adjust(rows) else emptyMap()
        val ordered = rows.filter { it.reason == null }.sortedWith(compareBy<Row> { adjusted[it.trial.number] ?: 1.0 }
            .thenByDescending { it.strength }
            .thenBy { it.drawdown }.thenBy { it.trial.dna.complexity }.thenBy { it.trial.number })
        val seen = hashSetOf<Pair<Long, Long>>()
        val (ranked, copies) = ordered.partition { seen.add(it.first!!.behaviour to it.later!!.behaviour) }
        return Table(ranked, copies.map { it to "Same entries" } + rows.mapNotNull { r -> r.reason?.let { r to it } }, adjusted)
    }

    fun contexts(trials: List<DnaTrial>) = trials.flatMap { it.firstContexts.keys + it.laterContexts.keys }.distinct()

    internal fun run(bench: DnaBench, starts: List<DnaStart>, known: List<DnaTrial>, slots: Int,
                     stop: () -> SearchEnd?, review: Boolean = false, memory: TournamentMemory? = null, made: (DnaTrial) -> Unit): DnaResult {
        require(known.size <= starts.size && known.withIndex().all { (i, t) ->
            t.number == i + 1 && t.origin == starts[i].origin && t.dna == starts[i].dna
        }) { "Saved trials do not match the frozen tournament." }
        val results = known.toMutableList()
        val slices = Slices(bench.series)
        for (i in known.size until starts.size) {
            stop()?.let { return DnaResult(results, it, emptyList(), emptyList()) }
            val start = starts[i]
            val a = slices.evaluate(bench, start.dna, DnaBench.WARM_UP, bench.searchTo)
            val b = slices.evaluate(bench, start.dna, bench.laterFrom, bench.series.candles.lastIndex)
            val t = DnaTrial(i + 1, start.dna, SearchMethod.DISCOVER, origin = start.origin,
                score = a.first, later = b.first, firstContexts = a.second, laterContexts = b.second)
            results += t
            made(t)
        }
        val table = table(results, review = review)
        val chosen = if (review) TournamentReview.select(table, slots, memory).chosen else table.ranked.take(slots).map { it.trial }
        return DnaResult(results, SearchEnd.BUDGET, chosen, emptyList())
    }

    /** Overlapping local entry hours and the previous closed bar's regime describe existing trades.
     * Filtering here cannot change fills, create new trials or change who advances. */
    private class Slices(val series: MarketSeries) {
        private val regimes by lazy { SeriesWorkspace(series).regimes }
        private val london = ZoneId.of("Europe/London")
        private val york = ZoneId.of("America/New_York")
        private val tokyo = ZoneId.of("Asia/Tokyo")
        private val cache = hashMapOf<Int, List<String>>()
        private fun groups(i: Int) = cache.getOrPut(i) {
            buildList {
                when (regimes.getOrNull(i - 1)) {
                    "TRENDING_UP", "TRENDING_DOWN" -> add("Trend")
                    "RANGE" -> add("Range")
                }
                if (series.timeframe.minutes <= 60) {
                    val time = Instant.ofEpochMilli(series.candles[i].openTimeEpochMs)
                    if (time.atZone(london).hour in 8..16) add("London 08–17")
                    if (time.atZone(york).hour in 8..16) add("New York 08–17")
                    if (time.atZone(tokyo).hour in 9..16) add("Tokyo 09–17")
                }
            }
        }

        fun evaluate(bench: DnaBench, dna: StrategyDna, from: Int, to: Int): Pair<DnaScore?, Map<String, DnaScore>> {
            val trades = bench.trades(dna, from, to) ?: return null to emptyMap()
            val buckets = linkedMapOf<String, MutableList<SimulatedTrade>>()
            for (trade in trades) for (group in groups(trade.entryIndex))
                buckets.getOrPut(group) { arrayListOf() }.add(trade)
            return DnaBench.score(trades, from, to) to buckets.mapValues { DnaBench.score(it.value, from, to)!! }
        }
    }
}
