package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.p23.omega.dna.DnaStart
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.omega.dna.SearchEnd
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.pow

/** Frozen with a search. Numbers refer to this run's roster, never a previous run's ordering. */
@Serializable
data class TournamentMemory(
    val sources: List<String> = emptyList(),
    val incumbent: Int? = null,
    val views: Map<String, Map<Int, Evidence>> = emptyMap(),
    val reused: String? = null,
) {
    @Serializable
    data class Evidence(
        val qualified: Int = 0, val weak: Int = 0, val sparse: Int = 0,
        val balance: Double = 0.0, val rejections: Int = 0, val undecided: Int = 0,
        val cause: FailureCause? = null, val rejectionWeight: Double = 0.0,
    ) {
        fun text(): String = String.format(Locale.ROOT,
            "%d qualified · %d weak · %d insufficient · age-weighted balance %+.2f",
            qualified, weak, sparse, balance) +
            (if (rejections + undecided == 0) "" else " · full checks $rejections rejected, $undecided undecided") +
            (cause?.let { ". ${it.label}. Retest when ${it.retestWhen}." } ?: "")
    }

    fun overview() = "Market memory · ${sources.size} earlier non-overlapping development windows. " +
        "Evidence weight halves every 180 days." + (reused?.let { " Reused identical trials from ${it.take(8)}." } ?: "")

    /** Both contestants are evaluated on the current window. There is no comparison of raw scores across dates. */
    fun comparison(table: StrategyTournament.Table): String? {
        val n = incumbent ?: return null
        val old = table.ranked.firstOrNull { it.trial.number == n }
        val other = table.ranked.firstOrNull { it.trial.number != n }
        fun describe(row: StrategyTournament.Row?) = row?.let {
            String.format(Locale.ROOT, "#%d %s (%.3f)", it.trial.number, StrategyTournament.label(it.trial), it.strength)
        }
        val result = when {
            old == null -> "Previous leader did not qualify."
            other == null -> "No qualifying challenger."
            table.ranked.first() == old -> "Previous leader ranks first."
            else -> "Challenger ranks first."
        }
        return "Fresh development bars · previous leader ${describe(old) ?: "#$n"} · challenger ${describe(other) ?: "none"}. $result"
    }

    internal class Snapshot(val memory: TournamentMemory, val replay: List<DnaTrial>)

    companion object {
        private const val WINDOWS = 8
        private const val HALF_LIFE_MS = 180.0 * 86_400_000

        /** Only completed, compatible history available before creation can contribute. A repeated interval
         * can provide cached fills but can never count as a second observation. Never read a final verdict. */
        internal fun collect(current: ResearchMission, starts: List<DnaStart>, history: List<ResearchMission>,
                             load: (String) -> SavedSearch?, stop: () -> Boolean): Snapshot {
            val target = current.data!!
            val frozen = current.baseline!!
            val index = starts.mapIndexed { i, s -> s.dna.key() to i + 1 }.toMap()
            val sources = mutableListOf<String>()
            val views = linkedMapOf<String, MutableMap<Int, Evidence>>()
            var incumbent: Int? = null
            var replay: SavedSearch? = null
            var before = target.fromMs
            val past = history.filter { it.tournament && it.state == MissionState.COMPLETE && it.id != current.id &&
                it.createdAtMs < current.createdAtMs && (it.log.lastOrNull()?.atMs ?: Long.MAX_VALUE) < current.createdAtMs &&
                it.data != null && it.baseline != null }
                .sortedWith(compareByDescending<ResearchMission> { it.data!!.developmentToMs }.thenByDescending { it.createdAtMs }.thenBy { it.id })
            for (old in past) {
                if (sources.size >= WINDOWS || stop()) break
                val d = old.data!!
                val base = old.baseline!!
                if (d.assetClass != target.assetClass || !d.instrument.equals(target.instrument, true) ||
                    d.timeframe != target.timeframe || d.costs != target.costs || d.other != target.other ||
                    d.developmentToMs !in d.fromMs until d.holdoutFromMs || d.developmentBars <= 0) continue
                val exact = d.datasetId == target.datasetId && d.fingerprint == target.fingerprint &&
                    d.fromMs == target.fromMs && d.developmentToMs == target.developmentToMs &&
                    d.developmentBars == target.developmentBars && base.code == frozen.code && replay == null
                if (!exact && d.developmentToMs >= before) continue
                if (!base.intact || base.fingerprint != d.fingerprint || base.datasetId != d.datasetId ||
                    base.fromMs != d.fromMs || base.toMs != d.developmentToMs || base.costs != d.costs ||
                    base.bars != d.developmentBars || !base.code.containsAll(MissionBaseline.CODE)) continue
                val saved = load(old.id) ?: continue
                if (saved.missionId != old.id || saved.round != 1 || saved.end != SearchEnd.BUDGET ||
                    saved.trials.isEmpty() || saved.trials.size != old.searches.singleOrNull()?.trials ||
                    saved.trials.withIndex().any { (i, t) -> t.number != i + 1 } ||
                    StrategyTournament.fingerprint(saved.trials.map { DnaStart(it.dna, it.origin) }) !in base.code) continue
                if (exact) {
                    replay = saved
                    continue
                }
                val matching = saved.trials.mapNotNull { t -> index[t.dna.key()]?.let { it to t } }
                if (matching.isEmpty()) continue
                val weight = 0.5.pow((target.fromMs.toDouble() - d.developmentToMs) / HALF_LIFE_MS)
                val tested = old.candidates.filter { StrategyLibrary.matches(it, d) && it.draft.recipe.dna != null }
                    .associateBy { it.draft.recipe.dna!!.key() }
                if (sources.isEmpty()) {
                    val leader = StrategyTournament.table(saved.trials, review = TournamentReview.VERSION in base.code).ranked.firstOrNull()
                    incumbent = leader?.let { index[it.trial.dna.key()] }
                }
                sources += old.id
                before = d.fromMs
                for (context in listOf(StrategyTournament.OVERALL) + StrategyTournament.contexts(saved.trials)) {
                    val records = views.getOrPut(context) { linkedMapOf() }
                    for ((n, t) in matching) {
                        val overall = context == StrategyTournament.OVERALL
                        val row = StrategyTournament.row(t, context)
                        val e = records[n] ?: Evidence()
                        val checked = if (overall) tested[t.dna.key()] else null
                        val rejected = checked?.verdict == "REJECTED" && checked.trades >= StatPolicy.DEFAULT.minTrades
                        val weightChange = when {
                            old.budget.timing != current.budget.timing -> 0.0
                            rejected -> weight
                            checked?.verdict == "ACCEPTED" -> -weight
                            else -> 0.0
                        }
                        val weak = row.sufficient && row.reason != null
                        val delta = when { row.reason == null -> 1; weak -> -1; else -> 0 }
                        records[n] = Evidence(e.qualified + if (delta > 0) 1 else 0,
                            e.weak + if (weak) 1 else 0, e.sparse + if (delta == 0) 1 else 0,
                            e.balance + delta * weight, e.rejections + if (rejected) 1 else 0,
                            e.undecided + if (checked != null && !rejected && checked.verdict != "ACCEPTED") 1 else 0,
                            e.cause ?: checked?.takeIf { rejected }?.critique?.cause, e.rejectionWeight + weightChange)
                    }
                }
            }
            return Snapshot(TournamentMemory(sources, incumbent, views, replay?.missionId), replay?.trials.orEmpty())
        }
    }
}
