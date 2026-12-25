package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.model.AssetClass
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.v4.protocol.ResearchProtocol
import kotlin.math.ln

/** One finished test of a written rule. [timed] is true when its entries were better than random ones. */
class TestedRule(val planId: String, val draft: QxAiDraft, val assetClass: AssetClass, val atMs: Long, val verdict: String, val timed: Boolean) {
    val kind: RuleKind get() = RuleKind(draft.recipe.family, draft.recipe.formula.isNotEmpty(), draft.symbol.uppercase())
}

/** What rules have in common. A level rule with a filter is another kind than one without. */
data class RuleKind(val family: QxRecipeFamily, val formula: Boolean, val instrument: String)

/** [loss] is the mean log loss of the predictions that the record made, [lossAverage] that of the plain average of the tests before. */
class RecordCheck(val tests: Int, val loss: Double, val lossAverage: Double)

/**
 * The share of rules whose entries beat random ones, for each kind of rule. A kind with few tests stays
 * close to the wider group it belongs to. Every prediction of [check] uses only the tests before it.
 */
class ResearchRecord(tests: List<TestedRule>) {
    private val all = tests.map { it.kind to it.timed }

    fun chance(kind: RuleKind): Double = chance(all, kind)

    val check: RecordCheck? = if (all.size < SKIP + MIN_TESTS) null else {
        var own = 0.0
        var average = 0.0
        for (i in SKIP until all.size) {
            val before = all.subList(0, i)
            val (kind, timed) = all[i]
            own += loss(chance(before, kind), timed)
            average += loss(share(before.map { it.second }, 0.5), timed)
        }
        (all.size - SKIP).let { n -> RecordCheck(n, own / n, average / n) }
    }

    /** The record is used only when it predicted better than the plain average. */
    val useful: Boolean get() = check?.let { it.loss < it.lossAverage } == true

    private fun loss(p: Double, timed: Boolean) = -ln(if (timed) p else 1 - p)
    /** The share in [results], pulled to [prior] with the weight of four tests. */
    private fun share(results: List<Boolean>, prior: Double) = (results.count { it } + WEIGHT * prior) / (results.size + WEIGHT)

    private fun chance(tests: List<Pair<RuleKind, Boolean>>, kind: RuleKind): Double {
        val family = tests.filter { it.first.family == kind.family }
        val same = family.filter { it.first.formula == kind.formula }
        return share(same.filter { it.first.instrument == kind.instrument }.map { it.second }, share(same.map { it.second }, share(family.map { it.second }, share(tests.map { it.second }, 0.5))))
    }

    private companion object {
        const val WEIGHT = 4.0
        const val SKIP = 5
        const val MIN_TESTS = 20
    }
}

/** Reads the finished tests of this phone, so new research starts from them. */
class EarlierResearch(private val plans: QxFrozenPlanStore, private val experiments: ImmutableExperimentStore, private val missions: MissionStore) {
    /** Every finished test of a written rule in time order, or null when a file cannot be read. */
    fun tests(): List<TestedRule>? = plans.all()?.mapNotNull { p ->
        val draft = p.request.aiDraft?.takeIf { it.recipe.errors().isEmpty() && p.request.design >= 2 } ?: return@mapNotNull null
        val e = ResearchProtocol.experiment(experiments, p.specHash) ?: return@mapNotNull null
        TestedRule(p.specHash, draft, p.request.assetClass, p.request.frozenAtMs, e.verdict, e.acceptanceChecks.any { it.passed && it.criterion.startsWith(RandomEntryTest.METHOD) })
    }?.sortedWith(compareBy({ it.atMs }, { it.planId }))

    /** The rules of [tests] that passed every test. One that failed on untouched bars later is left out. None when the missions cannot be read. */
    fun passed(tests: List<TestedRule>): List<TestedRule> {
        val refuted = missions.all()?.flatMap { m -> m.holdout?.takeIf { it.outcome == HoldoutOutcome.NOT_CONFIRMED }?.let { h -> m.candidates.filter { it.number == h.candidate } }.orEmpty() }
            ?.mapNotNullTo(HashSet()) { it.planId } ?: return emptyList()
        return tests.filter { it.verdict == "ACCEPTED" && it.planId !in refuted }
    }

    /** Rules that passed every test on another market with the same bars, newest first. */
    fun transfers(tests: List<TestedRule>, instrument: String, like: TestedRule.() -> Boolean): List<TestedRule> =
        passed(tests).filter { !it.draft.symbol.equals(instrument, true) && it.like() }.reversed().distinctBy { it.draft.recipe.configurationKey() }
}
