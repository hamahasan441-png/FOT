package com.fot.core.p23.qx.researcher

import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.model.Timeframe
import com.fot.core.indicators.factor.FactorField
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.desk.DeskObservers
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionQuestion
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.QuestionRule
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.TestedRule
import com.fot.core.p23.qx.mission.ofResearcher
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/** A market and the length of its bars. */
@Serializable
data class ResearchSeries(val symbol: String, val timeframe: Timeframe) {
    val label: String get() = "$symbol ${timeframe.label}"

    companion object {
        /** The markets of the paper desk. On shorter bars the costs take too much of every trade, and longer ones give too few trades. */
        val ALL: List<ResearchSeries> = listOf(Timeframe.H4, Timeframe.H1).flatMap { t -> DeskObservers.MARKETS.map { ResearchSeries(it, t) } }
    }
}

/** What became of the rules of one kind: how many were looked at, and how many of them entered better than chance. */
data class Tally(val tested: Int, val timed: Int) {
    operator fun plus(o: Tally) = Tally(tested + o.tested, timed + o.timed)

    /** The largest share of good entries that still fits to the results (upper end of the range of Wilson, 1927). Without a test everything is possible. */
    val ceiling: Double get() {
        if (tested == 0) return 1.0
        val n = tested.toDouble()
        val p = timed / n
        return (p + Z * Z / (2 * n) + Z * sqrt(p * (1 - p) / n + Z * Z / (4 * n * n))) / (1 + Z * Z / n)
    }

    companion object {
        /** One in ten results is above its range. */
        private const val Z = 1.28
        fun of(missions: List<ResearchMission>) = missions.flatMap(::looks).let { all -> Tally(all.size, all.count { it }) }

        /** For every rule that a mission looked at: did it enter better than chance? When the first look refuted a reason, or a study found nothing that holds, no rule came to the long test, and that counts as well. */
        fun looks(m: ResearchMission): List<Boolean> = m.candidates.filter { it.state == CandidateState.TESTED }.map { it.passed(RandomEntryTest.METHOD) }.ifEmpty {
            if (m.state == MissionState.COMPLETE && m.candidates.isEmpty()) List(m.question?.rules.orEmpty().size.coerceIn(1, MissionRunner.MAX_FROM_STUDY)) { false } else emptyList()
        }
    }
}

/**
 * All questions that FOT can ask now, the next one first, each with the reason for its place.
 *
 * A rule that passed is tested on the other markets before anything else. For the rest the effort goes where the results
 * so far leave the most room: a kind of question without a test comes first, and one that found nothing again and again
 * comes later. When nothing at all is found for a while, the least tried kind comes first and new pairs of reasons open.
 *
 * Between questions that are equal in all that, the one with less work comes first: a year of short bars takes longer to test.
 *
 * A search over hundreds of formulas raises the bar for every later test on that market, so it waits until the questions
 * with a reason are answered there. Nothing here is random and nothing is kept: the same missions give the same list.
 */
class QuestionBook(
    private val missions: List<ResearchMission>,
    /** Finished tests of written rules, whoever started them. Only what passed and was not refuted later. */
    private val passed: List<TestedRule>,
    private val tests: List<TestedRule>,
    private val nowMs: Long,
    /** The markets that can be asked about now. */
    private val series: List<ResearchSeries> = ResearchSeries.ALL,
    private val school: String = "",
    private val fields: Map<ResearchSeries, Set<FactorField>> = emptyMap(),
) {
    private val own = missions.filter { it.ofResearcher }
    private val latest: Map<String, ResearchMission> = own.groupBy { it.question!!.key }.mapValues { (_, all) -> all.maxBy { it.createdAtMs } }
    private val groups: Map<String, Tally> = own.filter { it.question!!.kind != QuestionKind.ELSEWHERE }.groupBy { it.question!!.group }.mapValues { (_, all) -> Tally.of(all) }
    private val places: Map<ResearchSeries, Tally> = own.groupBy { ResearchSeries(it.question!!.symbol, it.question.timeframe) }.mapValues { (_, all) -> Tally.of(all) }

    /** True when the last [STUCK] rules that FOT tested by itself entered no better than chance. */
    val stuck: Boolean = own.sortedBy { it.createdAtMs }.flatMap(Tally::looks).takeLast(STUCK).let { last -> last.size == STUCK && last.none { it } }

    /** What was found out about the kinds of questions, the most tested first. */
    val results: List<Pair<String, Tally>> = groups.entries.map { it.key to it.value }.sortedWith(compareByDescending<Pair<String, Tally>> { it.second.tested }.thenBy { it.first })

    fun tally(group: String): Tally = groups[group] ?: Tally(0, 0)
    private fun tally(s: ResearchSeries) = places[s] ?: Tally(0, 0)

    /** A question is asked again after half a year of new prices. One that ended without an answer waits for a week. */
    private fun answered(key: String): Boolean {
        val m = latest[key] ?: return false
        if (m.state == MissionState.FAILED || m.state == MissionState.CANCELLED) return nowMs - m.createdAtMs < AFTER_PROBLEM_MS
        if (!m.state.finished) return true
        fun month(ms: Long) = YearMonth.from(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC))
        return ChronoUnit.MONTHS.between(month(m.createdAtMs), month(nowMs)) < AGAIN_MONTHS
    }

    private class Ranked(val question: MissionQuestion, val value: Double, val tested: Int, val place: Tally) {
        val mixed = Hashing.sha256(question.key)
        /** Bars of a day for every rule that has to be tested. */
        val work = 1_440 / question.timeframe.minutes * maxOf(1, question.rules.size)
    }

    val open: List<MissionQuestion> = run {
        val transfers = elsewhere()
        val regular = rest()
        if (school.isEmpty()) transfers + regular else {
            // A transfer can already be the very same rule. Never queue it a second time.
            val reserved = transfers.map { Triple(it.symbol, it.timeframe, it.rules.single().recipe.configurationKey()) }.toHashSet()
            tests.forEach { reserved.add(Triple(it.draft.symbol.uppercase(), it.draft.timeframe, it.draft.recipe.configurationKey())) }
            val studies = if (school == SchoolLibrary.ALL) SchoolLibrary.studies else SchoolLibrary.schools[school].orEmpty()
            val choices = series.flatMap { s ->
                val available = fields[s] ?: return@flatMap emptyList()
                studies.mapNotNull { study ->
                    val rules = study.eligible(available).filterKeys { key ->
                        Triple(s.symbol, s.timeframe, key) !in reserved
                    }.values.toList()
                    if (rules.isEmpty()) return@mapNotNull null
                    ranked(QuestionKind.SCHOOL, study.group, s, "${study.title} on ${s.label} — which direction holds after costs?", tally(study.group)) { rules }
                }
            }.filterNot { answered(it.question.key) }
            val ranked = ordered(choices)
            transfers + if (school == SchoolLibrary.ALL) {
                // Keep both research paths open. Never displace a transfer.
                if (own.maxByOrNull { it.createdAtMs }?.question?.kind == QuestionKind.SCHOOL) regular + ranked else ranked + regular
            } else ranked + regular
        }
    }

    // ---- What passed somewhere

    private fun elsewhere(): List<MissionQuestion> {
        val known = tests.mapTo(HashSet()) { Triple(it.draft.symbol.uppercase(), it.draft.timeframe, it.draft.recipe.configurationKey()) }
        return passed.sortedByDescending { it.atMs }.distinctBy { it.draft.timeframe to it.draft.recipe.configurationKey() }.flatMap { t ->
            val key = t.draft.recipe.configurationKey()
            val home = ResearchSeries(t.draft.symbol.uppercase(), t.draft.timeframe)
            series.filter { target ->
                target.timeframe == home.timeframe && target.symbol != home.symbol &&
                    Triple(target.symbol, target.timeframe, key) !in known &&
                    fields[target]?.containsAll(t.draft.recipe.reads) != false
            }.map { s ->
                MissionQuestion(QuestionKind.ELSEWHERE, key.take(12), s.symbol, s.timeframe, "Does the rule from ${home.label} also work on ${s.label}?",
                    "It passed every test on ${home.label}. If it only fits that market, another one shows it.", listOf(QuestionRule("Passed on ${home.label}", t.draft.recipe, t.planId)))
            }
        }.filterNot { answered(it.key) }
    }

    // ---- Everything else

    private fun rest(): List<MissionQuestion> {
        val all = series.flatMap { s ->
            val known = groups["known"] ?: Tally(0, 0)
            buildList {
                for (c in IdeaBank.causes) add(ranked(QuestionKind.CAUSE, c.id, s, "Does ${s.label} rise after ${c.label}?", tally(c.id)) { rules(c.id) { IdeaBank.around(c) } })
                for ((a, b) in IdeaBank.pairs) if (stuck || tally(a.id).timed + tally(b.id).timed > 0) {
                    val group = "${a.id}+${b.id}"
                    add(ranked(QuestionKind.PAIR, group, s, "Does ${s.label} rise after ${a.label} together with ${b.label}?", tally(group) + tally(a.id) + tally(b.id)) { rules(group) { IdeaBank.around(a, b) } })
                }
                add(ranked(QuestionKind.LEVELS, "levels", s, "Do supports of ${s.label} hold, and can a rule use it?", tally("levels")))
                add(ranked(QuestionKind.KNOWN, "known", s, "Do the simple known rules work on ${s.label}?", known))
                if (series.filter { it.symbol == s.symbol }.all { x -> IdeaBank.causes.all { answered("${QuestionKind.CAUSE.name}|${it.id}|${x.symbol}|${x.timeframe.name}") } })
                    add(ranked(QuestionKind.FACTORS, "factors", s, "Is there a formula that goes with the next move of ${s.label}?", tally("factors")))
            }
        }.filterNot { answered(it.question.key) }
        return ordered(all)
    }

    private fun ordered(all: List<Ranked>): List<MissionQuestion> {
        val order = if (stuck) compareBy<Ranked> { it.tested }.thenByDescending { it.value } else compareByDescending<Ranked> { it.value }.thenBy { it.tested }
        // Between equal ones the market with the most room decides, then the one that was asked least, then the work, then a fixed mixture.
        return all.sortedWith(order.thenByDescending { it.place.ceiling }.thenBy { it.place.tested }.thenBy { it.work }.thenBy { it.mixed }).map { it.question }
    }

    private fun ranked(kind: QuestionKind, group: String, s: ResearchSeries, text: String, sofar: Tally, rules: () -> List<QuestionRule> = { emptyList() }): Ranked {
        val place = tally(s)
        val own = tally(group)
        val what = if (kind == QuestionKind.CAUSE || kind == QuestionKind.PAIR) "with this reason" else "of this kind"
        val why = when {
            stuck -> "The last $STUCK rules did no better than chance, so FOT looks where it has looked least."
            sofar.tested == 0 -> "No rule $what was tested yet."
            kind == QuestionKind.PAIR && own.tested == 0 -> "${sofar.timed} of ${sofar.tested} rules with one of these two reasons did better than chance. Both together were never tested."
            else -> "${sofar.timed} of ${sofar.tested} rules $what did better than chance so far. That leaves as much room as any other question, or more."
        } + (if (place.tested == 0) " ${s.label} was not asked yet." else " On ${s.label}, ${place.timed} of ${place.tested} rules did better than chance.")
        return Ranked(MissionQuestion(kind, group, s.symbol, s.timeframe, text, why, rules()), sofar.ceiling, own.tested, place)
    }

    companion object {
        const val STUCK = 20
        const val AGAIN_MONTHS = 6
        private const val AFTER_PROBLEM_MS = 7 * 86_400_000L
        /** The rules of a reason never change while the app runs, and to write them all takes a moment. */
        private val written = ConcurrentHashMap<String, List<QuestionRule>>()
        /** What a kind of question is about, for the owner. */
        fun name(group: String): String = when (group) {
            "levels" -> "supports that hold"
            "known" -> "simple known rules"
            "factors" -> "formulas without a reason"
            else -> SchoolLibrary.byGroup[group]?.title ?: group.split('+').joinToString(" with ") { IdeaBank.cause(it)?.label ?: it }
        }
        private fun rules(group: String, ideas: () -> List<Idea>) = written.getOrPut(group) { ideas().map { QuestionRule(it.label, it.recipe()) } }
    }
}
