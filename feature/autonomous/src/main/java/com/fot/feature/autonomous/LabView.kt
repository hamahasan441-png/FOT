package com.fot.feature.autonomous

import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.LiveSearch
import com.fot.core.autonomous.live.RunState
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.Hypothesis
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionPhase
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.ResearchMission
import java.util.Locale

internal enum class LabTaskState(val label: String) { DONE("Done"), NOW("Now"), WAITS("Waits"), LEFT_OUT("Not done") }

/** One piece of work. [part] is what is done of it, or null when nobody can know. */
internal data class LabTask(val name: String, val state: LabTaskState, val detail: String = "", val part: Float? = null, val inside: Boolean = false)

/** Something that did not hold, why, and when it is worth another look. */
internal data class LabRejection(val id: String, val claim: String, val why: String, val again: String = "")

/** What was used of a limit. A counter without a limit has no [part]. */
internal data class LabCounter(val name: String, val text: String, val part: Float? = null)

/** A claim with its depth under the first one. */
internal data class LabClaim(val claim: Hypothesis, val depth: Int)

/**
 * Turns what a mission has stored and what its engines report into the lists of the Lab. Nothing here is estimated: work
 * whose end nobody knows has no share, and a number that was not measured is left out.
 */
internal object LabView {
    /** The events of the run that shows this mission, or null when the live view shows something else. */
    fun sceneOf(m: ResearchMission, scene: LiveScene?): LiveScene? = scene?.takeIf { it.runId == m.id }

    /** Null when no search is under way. */
    fun searching(m: ResearchMission, scene: LiveScene?, running: Boolean): LiveSearch? =
        sceneOf(m, scene)?.takeIf { running && it.state != RunState.DONE && (m.nextStep == MissionStep.SEARCH || m.nextStep == MissionStep.REFINE) }?.search?.takeIf { s -> m.searches.none { it.round == s.round } }

    fun queue(m: ResearchMission, running: Boolean, scene: LiveScene?): List<LabTask> {
        val now = sceneOf(m, scene)
        val next = m.nextStep
        val out = ArrayList<LabTask>()
        for (step in MissionStep.entries) {
            val entry = m.log.firstOrNull { it.step == step }
            val state = when {
                entry != null -> LabTaskState.DONE
                m.state.finished -> LabTaskState.LEFT_OUT
                step == next && running -> LabTaskState.NOW
                else -> LabTaskState.WAITS
            }
            val search = searching(m, scene, running).takeIf { step == next }
            val rules = m.candidates.takeIf { step == MissionStep.TEST && it.isNotEmpty() }.orEmpty()
            val tested = rules.count { it.state != CandidateState.WAITING }
            val detail = when {
                entry != null -> entry.summary
                search != null -> "${search.tried} of at most ${search.planned} strategies tried, ${search.kept} kept"
                state == LabTaskState.NOW && rules.isNotEmpty() -> "$tested of ${rules.size} rules tested"
                state == LabTaskState.NOW -> now?.stage.orEmpty()
                else -> ""
            }
            val part = when {
                entry != null -> 1f
                search != null && search.planned > 0 -> search.tried / search.planned.toFloat()
                state == LabTaskState.NOW && rules.isNotEmpty() -> tested / rules.size.toFloat()
                else -> null
            }
            out += LabTask(step.label, state, detail, part)
            val pending = rules.filter { it.state == CandidateState.WAITING }
            val active = pending.firstOrNull { it.planId != null } ?: pending.firstOrNull()
            for (c in rules) out += rule(c, state == LabTaskState.NOW && c.number == active?.number, now)
        }
        return out
    }

    private fun rule(c: MissionCandidate, turn: Boolean, now: LiveScene?): LabTask {
        val w = now?.window
        return when {
            c.state == CandidateState.WAITING && turn -> LabTask("Rule ${c.number}", LabTaskState.NOW, if (w == null) c.draft.recipe.summary() else "Window ${w.number} of ${w.count}, ${w.phase.label.lowercase()}", w?.let { (it.number - 1) / it.count.toFloat() }, inside = true)
            c.state == CandidateState.WAITING -> LabTask("Rule ${c.number}", LabTaskState.WAITS, c.draft.recipe.summary(), inside = true)
            c.state == CandidateState.NOT_TESTED -> LabTask("Rule ${c.number}", LabTaskState.LEFT_OUT, c.note, inside = true)
            else -> LabTask("Rule ${c.number}", LabTaskState.DONE, c.verdict.ifEmpty { "Not valid" }.lowercase().replaceFirstChar(Char::uppercase) + if (c.trades > 0) ", ${c.trades} trades" else "", 1f, inside = true)
        }
    }

    /** Holdout results never contribute to these development counters. */
    data class Tally(val tested: Int, val passed: Int, val rejected: Int, val undecided: Int, val left: Int)
    fun tally(m: ResearchMission): Tally {
        val tested = m.candidates.filter { it.state == CandidateState.TESTED }
        val passed = tested.count { it.verdict == "ACCEPTED" }
        val rejected = tested.count { it.verdict == "REJECTED" }
        return Tally(tested.size, passed, rejected, tested.size - passed - rejected, m.candidates.size - tested.size)
    }

    /** The phases with what is done of each. The steps count, not a guess about time. */
    fun phases(m: ResearchMission): List<Pair<MissionPhase, Float>> = MissionPhase.entries.map { p -> p to MissionStep.entries.filter { it.phase == p }.let { of -> of.count(m::done) / of.size.toFloat() } }

    fun rejected(m: ResearchMission, searches: List<SavedSearch>): List<LabRejection> {
        val rules = m.candidates.filter { it.state != CandidateState.WAITING && it.verdict != "ACCEPTED" }.map { c ->
            LabRejection("rule-${c.number}", "Rule ${c.number}: ${c.draft.recipe.summary()}", c.critique?.text() ?: c.why.firstOrNull() ?: c.note, c.critique?.cause?.retestWhen.orEmpty())
        }
        val early = searches.flatMap { s -> s.trials.filter { t -> t.later?.let { it.meanR <= 0.0 } == true }.map { t ->
            LabRejection("search-${s.round}-${t.number}", t.dna.summary(), String.format(Locale.ROOT, "It earned %+.3f R for each trade in the first part of the bars and %+.3f R in the later part.", t.score!!.meanR, t.later!!.meanR)) } }
        return rules + early
    }

    /** The claims in reading order: each one under the first of its parents. Only for the view; the graph itself keeps every parent. */
    fun claims(graph: List<Hypothesis>): List<LabClaim> {
        val under = graph.groupBy { it.parents.firstOrNull() }
        val known = graph.mapTo(HashSet()) { it.id }
        val out = ArrayList<LabClaim>(graph.size)
        val seen = HashSet<String>()
        fun walk(h: Hypothesis, depth: Int) {
            if (!seen.add(h.id)) return
            out += LabClaim(h, depth)
            under[h.id].orEmpty().forEach { walk(it, depth + 1) }
        }
        graph.filter { it.parents.isEmpty() || it.parents.first() !in known }.forEach { walk(it, 0) }
        return out
    }

    /** The strategies that [number] was made from, and itself. */
    fun ancestors(trials: List<DnaTrial>, number: Int): Set<Int> {
        val by = trials.associateBy { it.number }
        val seen = LinkedHashSet<Int>()
        val open = ArrayDeque(listOf(number))
        while (open.isNotEmpty()) { val n = open.removeFirst(); if (n in by && seen.add(n)) open += by.getValue(n).parents }
        return seen
    }

    /** The best kept strategy of each kind, the best first. */
    fun kinds(trials: List<DnaTrial>): List<DnaTrial> = trials.filter { it.score != null }.groupBy { it.place }.values.map { of -> of.maxBy { it.fitness } }.sortedByDescending { it.fitness }

    fun counters(m: ResearchMission, tried: Int, storedBytes: Long, phone: PhoneState?, usedMemory: Long, mostMemory: Long, left: Long): List<LabCounter> = buildList {
        fun part(used: Number, most: Number) = if (most.toDouble() > 0) (used.toDouble() / most.toDouble()).toFloat().coerceIn(0f, 1f) else null
        add(LabCounter("Working time at the last save", "${m.usedMs / 60_000} of ${m.budget.maxMinutes} min", part(m.usedMs, m.budget.maxMinutes * 60_000L)))
        if (m.budget.searchTrials > 0) add(LabCounter(if (m.levelRequest != null) "Selection and equation trials" else "Strategies tried", if (tried <= m.budget.searchTrials) "$tried of ${m.budget.searchTrials}" else "${m.budget.searchTrials} and ${tried - m.budget.searchTrials} after the tests", part(tried, m.budget.searchTrials)))
        val tested = m.levelRun?.testedRules ?: m.candidates.count { it.state == CandidateState.TESTED }
        add(LabCounter("Rules tested in full", "$tested of at most ${m.budget.maxCandidates}", part(tested, m.budget.maxCandidates)))
        add(LabCounter("AI requests", if (m.budget.aiProposals == 0) "None allowed" else "${m.aiRequests} of ${m.budget.aiProposals}", if (m.budget.aiProposals == 0) null else part(m.aiRequests, m.budget.aiProposals)))
        if (m.storedAtStart >= 0) (storedBytes - m.storedAtStart).coerceAtLeast(0L).let { add(LabCounter("Storage since the start", "${storageSize(it)} of ${m.budget.maxStorageMb} MB", part(it, m.budget.maxStorageMb * 1_048_576L))) }
        add(LabCounter("Memory of the app", "${storageSize(usedMemory)} of ${storageSize(mostMemory)}", part(usedMemory, mostMemory)))
        phone?.let { p ->
            p.batteryPercent?.let { add(LabCounter("Battery", "$it %" + if (p.charging) ", charging" else "", it / 100f)) }
            add(LabCounter("Heat", p.heat.label.replaceFirstChar(Char::uppercase)))
            p.freeBytes?.let { add(LabCounter("Free storage of the phone", storageSize(it))) }
        }
        if (left > 0) add(LabCounter("Steps of tests left out of the view", "$left. The results hold all of them."))
    }

    fun signed(x: Double, digits: Int = 2): String = String.format(Locale.ROOT, "%+.${digits}f", x)
}
