package com.fot.core.p23.omega.research

import com.fot.core.p23.omega.dna.MethodRecord
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchMission
import kotlin.math.ln
import kotlin.math.min

/**
 * Says which experiment comes next. It looks at what a test may teach and at how often something like it was tried. All rules
 * of a mission read the same bars, so they cost the same; between questions of the researcher the work decides, see `QuestionBook`.
 * It never looks at how much a rule earned, because the best of many tries earns by luck.
 */
object ResearchDirector {
    /**
     * From 0 to 1. [chance] is the share of such rules whose entries beat random ones, 0.5 when nobody knows. [alike] tests of the
     * same kind were made already.
     *
     * The first part is the entropy of the answer: a test whose answer is known before teaches nothing. The second part is the
     * chance itself, because an entry that is better than chance can be used.
     */
    fun value(chance: Double, alike: Int): Double {
        require(chance in 0.0..1.0 && alike >= 0) { "A chance from 0 to 1 and a count are needed." }
        return (entropy(chance) + chance) * ln(2.0) / ln(3.0) / (1 + alike)
    }

    /** In bits: 1 for an even chance, 0 when the answer is certain. */
    private fun entropy(p: Double): Double = if (p <= 0.0 || p >= 1.0) 0.0 else -(p * ln(p) + (1 - p) * ln(1 - p)) / ln(2.0)

    /** What two rules have in common, so that a mission does not test one idea again and again. */
    fun kind(c: MissionCandidate): String = c.draft.recipe.let { r -> r.dna?.let { "${it.trigger.kind.family}/${it.sides}" } ?: (r.family.name + if (r.formula.isEmpty()) "" else "/formula") }

    /** Methods that gave something new in the searches of [missions], as a start for the next search. A few uses of each are enough: this market can be different. */
    fun methods(missions: List<ResearchMission>): List<MethodRecord> {
        val all = missions.filter { it.state == MissionState.COMPLETE }.flatMap { it.searches }.flatMap { it.methods }.filter { it.used > 0 }.groupBy { it.method }
        return SearchMethod.entries.mapNotNull { m ->
            val own = all[m] ?: return@mapNotNull null
            val used = own.sumOf { it.used }
            val weight = min(used, REMEMBERED)
            MethodRecord(m, weight, own.sumOf { it.gain } / used * weight)
        }
    }

    /** As many uses of a method as the earlier searches together count. */
    private const val REMEMBERED = 4
}
