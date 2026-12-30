package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.p23.omega.dna.DnaScore
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.qx.QxRecipeFamily
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class HypothesisStatus(val label: String) { OPEN("Open"), SUPPORTED("Holds until now"), REFUTED("Refuted"), UNDECIDED("Undecided"), CONFIRMED("Confirmed on untouched bars") }

/** One claim of a mission and everything that is needed to judge it. */
@Serializable
data class Hypothesis(
    val id: String,
    /** The claims that this one came from. The first claim of a mission has none. */
    val parents: List<String>,
    val claim: String,
    val rationale: String,
    /** The result that makes the claim false. It is fixed before the test. */
    val falsification: String,
    /** What the data must give. */
    val prerequisites: List<String>,
    /** What the claim reads. */
    val features: List<String>,
    /** The bars that decide about it. */
    val split: String,
    val status: HypothesisStatus,
    val evidence: List<String> = emptyList(),
    val uncertainty: String = "",
    val failures: List<String> = emptyList(),
)

/**
 * The claims of a mission and how they came from each other. It is made from what the mission has stored, so it is always
 * equal to it: a claim cannot be changed here, and a refuted one stays.
 */
object HypothesisGraph {
    const val ROOT = "goal"
    private const val FALSE_WHEN = "Its entries are not better than random ones, or it is not better than the simple trend rule and no trade after costs, or it fails with higher costs, other parameters or in other periods."

    fun of(m: ResearchMission, searches: List<SavedSearch> = emptyList()): List<Hypothesis> {
        m.levelRun?.let { study ->
            val p = study.plan
            val v = study.validation
            val before = p.schedule.development.dates
            val evidence = study.receipts.map { "${it.index + 1} · ${it.sha256}" }
            val prerequisites = listOf("${p.request.prices.label} · UTC M5", "${p.feed} · ${p.fingerprint}")
            val features = listOf("ATR14", "Completed M15 and H1", "Prior UTC session", "Asia 00–08 UTC", "Confirmed H1 pivot")
            val root = Hypothesis(ROOT, emptyList(), p.originalGoal, p.policy, "Fail any preregistered screen.",
                prerequisites, features, before, when {
                    m.holdout?.outcome == HoldoutOutcome.CONFIRMED -> HypothesisStatus.CONFIRMED
                    m.holdout?.outcome == HoldoutOutcome.NOT_CONFIRMED -> HypothesisStatus.REFUTED
                    v == null && !m.over -> HypothesisStatus.OPEN
                    else -> HypothesisStatus.UNDECIDED
                }, evidence, "Paired UTC days. No causal inference.", v?.failures.orEmpty())
            return listOf(root) + com.fot.core.p23.qx.mission.levels.LevelRule.roster.map { rule ->
                val result = v?.comparisons?.firstOrNull { it.strategy == rule.name }
                val rejected = if (rule !in p.rules) listOf("Budget exclusion") else emptyList()
                Hypothesis(rule.id, listOf(ROOT), rule.title, rule.mechanism, rule.hypothesis, prerequisites, features, before,
                    when {
                        result == null && !m.over && rule in p.rules -> HypothesisStatus.OPEN
                        result?.pairedVsBaseline?.positive == true && !p.synthetic && !p.request.exploratory -> HypothesisStatus.SUPPORTED
                        result?.pairedVsBaseline?.upper?.let { it <= 0.0 } == true -> HypothesisStatus.REFUTED
                        else -> HypothesisStatus.UNDECIDED
                    }, if (result != null) evidence else emptyList(), result?.pairedVsBaseline?.reason.orEmpty(), rejected)
            }
        }
        val d = m.data
        val development = d?.let { "Development bars of ${it.instrument} ${it.timeframe.label}" } ?: "No data yet"
        val nodes = ArrayList<Hypothesis>()
        val accepted = m.accepted
        nodes += Hypothesis(ROOT, emptyList(), m.goal.text, m.question?.why ?: "The owner asked for it.",
            "No rule passes every test on the development bars, or the best one fails on the untouched bars.", listOf("${MissionRunner.MIN_DEVELOPMENT_BARS} development bars", "${MissionRunner.MIN_HOLDOUT_BARS} untouched bars"),
            m.goal.topics.map { it.label }, if (d == null) development else "$development, then the untouched bars once", when {
                m.holdout?.outcome == HoldoutOutcome.CONFIRMED -> HypothesisStatus.CONFIRMED
                m.holdout?.outcome == HoldoutOutcome.NOT_CONFIRMED -> HypothesisStatus.REFUTED
                accepted.isNotEmpty() -> HypothesisStatus.SUPPORTED
                !m.state.finished -> HypothesisStatus.OPEN
                m.ending == MissionEnding.COMPLETE -> HypothesisStatus.REFUTED
                else -> HypothesisStatus.UNDECIDED
            }, listOfNotNull(m.holdout?.takeIf { it.outcome != HoldoutOutcome.OPENED }?.let { "Untouched bars: ${it.outcome.label.lowercase()}. ${it.reason}" }), "One instrument and one period.")
        for ((i, e) in m.evidence.withIndex()) nodes += Hypothesis("finding-${i + 1}", listOf(ROOT), e.title, "A study of the development bars.", "The effect is not there in both parts of the development bars, or a simpler cause explains it.",
            emptyList(), listOfNotNull(e.formula.ifEmpty { null }), development, if (e.formula.isNotEmpty()) HypothesisStatus.SUPPORTED else HypothesisStatus.OPEN, listOf(e.text), "Measured on the bars that suggested it.")

        val idea = m.suggestion
        if (idea != null) {
            val child = m.candidates.firstOrNull { it.origin == idea.origin }
            nodes += Hypothesis("owner-idea", listOf(ROOT), idea.title, "Added during discovery without changing the baseline.",
                FALSE_WHEN, emptyList(), emptyList(), development, when (child?.verdict) {
                    "ACCEPTED" -> HypothesisStatus.SUPPORTED
                    "REJECTED" -> HypothesisStatus.REFUTED
                    else -> if (m.done(MissionStep.TEST)) HypothesisStatus.UNDECIDED else HypothesisStatus.OPEN
                }, listOfNotNull(child?.let { "Rule ${it.number}" } ?: if (m.done(MissionStep.TEST)) "No separate rule was added." else null))
        }
        val finalists = searches.flatMap { s -> s.trials.filter { it.later != null }.map { s to it } }
        val byKey = finalists.associate { (s, t) -> t.dna.key() to trialId(s, t) }
        val tested = finalists.mapTo(HashSet()) { (a, b) -> a.round to b.number }
        for ((s, t) in finalists) nodes += trial(s, t, tested, development)

        for (c in m.candidates) {
            val r = c.draft.recipe
            val from = listOfNotNull(if (idea?.origin == c.origin) "owner-idea" else null, c.refines?.let { "rule-$it" }, r.dna?.let { byKey[it.key()] }).ifEmpty { listOf(m.evidence.indexOfFirst { it.formula.isNotEmpty() && it.formula == r.formula }.takeIf { it >= 0 }?.let { "finding-${it + 1}" } ?: ROOT) }
            val used = m.holdout?.takeIf { it.candidate == c.number }
            nodes += Hypothesis("rule-${c.number}", from, r.summary(), r.hypothesis, FALSE_WHEN, listOf("${StatPolicy.DEFAULT.minTrades} trades in the test windows") + r.reads.mapNotNull { it.need },
                r.dna?.genes?.map { it.text() } ?: listOf(if (r.family == QxRecipeFamily.FACTOR_SCORE || r.family == QxRecipeFamily.LEVEL_BOUNCE) r.formula else r.family.name.lowercase().replace('_', ' ')).filter { it.isNotEmpty() },
                "$development, walk-forward windows with a gap" + if (used == null) "" else ", then the untouched bars", when {
                    used?.outcome == HoldoutOutcome.CONFIRMED -> HypothesisStatus.CONFIRMED
                    used?.outcome == HoldoutOutcome.NOT_CONFIRMED || c.verdict == "REJECTED" -> HypothesisStatus.REFUTED
                    c.verdict == "ACCEPTED" -> HypothesisStatus.SUPPORTED
                    c.verdict == "INCONCLUSIVE" -> HypothesisStatus.UNDECIDED
                    else -> HypothesisStatus.OPEN
                }, c.checks.filter { it.outcome == "PASS" || it.outcome == "RESEARCH_SUPPORTED" }.map { "${it.name}: ${it.reason}" }, "Other explanation: ${r.alternative}", listOfNotNull(c.critique?.text()).ifEmpty { c.why })
        }
        return nodes
    }

    private fun trialId(s: SavedSearch, t: DnaTrial) = "search-${s.round}-${t.number}"

    private fun trial(s: SavedSearch, t: DnaTrial, shown: Set<Pair<Int, Int>>, development: String): Hypothesis {
        // Parents that did not reach the end are named by the nearest ancestors that did.
        val byNumber = s.trials.associateBy { it.number }
        val parents = LinkedHashSet<String>()
        val open = ArrayDeque(t.parents)
        val seen = HashSet<Int>()
        while (open.isNotEmpty()) {
            val n = open.removeFirst()
            if (!seen.add(n)) continue
            val p = byNumber[n] ?: continue
            if ((s.round to n) in shown) parents += trialId(s, p) else open += p.parents
        }
        val first = t.score!!
        val later = t.later!!
        return Hypothesis(trialId(s, t), parents.toList().ifEmpty { listOf(ROOT) }, t.dna.summary(), if (t.origin.isEmpty()) t.method.label else t.origin, "It loses in the later part of the development bars.",
            listOf("${DnaTrial.MIN_TRADES} trades") + t.dna.reads.mapNotNull { it.need }, t.dna.genes.map { it.text() }, "$development: the first part to find it, the later part to check it",
            if (later.meanR > 0) HypothesisStatus.SUPPORTED else HypothesisStatus.REFUTED, listOf("First part: ${line(first)}", "Later part: ${line(later)}"), "It is one of ${s.trials.size} tried strategies.",
            if (later.meanR > 0) emptyList() else listOf("What it earned in the first part did not go on."))
    }

    private fun line(s: DnaScore) = String.format(Locale.ROOT, "%d trades, %+.3f R for each, t %.1f", s.trades, s.meanR, s.t)
}
