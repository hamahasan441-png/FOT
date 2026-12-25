package com.fot.core.p23.qx.researcher

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionCheck
import com.fot.core.p23.qx.mission.MissionData
import com.fot.core.p23.qx.mission.MissionLogEntry
import com.fot.core.p23.qx.mission.MissionQuestion
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.TestedRule
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Random
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun at(text: String): Long = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()

/** A mission of FOT with [timed] of [tested] rules whose entry beat random ones. */
internal fun asked(q: MissionQuestion, atMs: Long, tested: Int, timed: Int, state: MissionState = MissionState.COMPLETE): ResearchMission {
    val recipe = Idea(listOf(IdeaBank.causes.first())).recipe()
    val rules = List(tested) { i -> MissionCandidate(i + 1, "test", QxAiDraft("d", q.symbol, q.timeframe, "m", "a", recipe), state = CandidateState.TESTED, planId = "${q.key}-$atMs-$i", verdict = "REJECTED",
        checks = listOf(MissionCheck(RandomEntryTest.METHOD, if (i < timed) "PASS" else "FAIL", 0.5, ""))) }
    return ResearchMission(UUID.nameUUIDFromBytes("${q.key}$atMs".toByteArray()).toString(), atMs, ResearchGoal(q.text), MissionBudget(), candidates = rules, state = state, question = q,
        data = MissionData("d", "f", q.symbol, AssetClass.CRYPTO, q.timeframe, ExecutionCosts(), 1L, atMs), log = listOf(MissionLogEntry(MissionStep.GOAL, "", atMs = atMs)))
}

class QuestionBookTest {
    private val day = 86_400_000L
    private val now = at("2026-12-25T23:00:00")
    private fun book(missions: List<ResearchMission> = emptyList(), passed: List<TestedRule> = emptyList(), tests: List<TestedRule> = passed, at: Long = now) = QuestionBook(missions, passed, tests, at)

    @Test fun everyIdeaIsARuleWithItsOwnReason() {
        val ideas = IdeaBank.causes.flatMap(IdeaBank::around) + IdeaBank.pairs.flatMap { (a, b) -> IdeaBank.around(a, b) }
        assertEquals(10 * 5 + 45 * 5, ideas.size)
        for (i in ideas) {
            val r = i.recipe()
            assertEquals(i.id, emptyList<String>(), r.errors())
            QxRecipeCompiler.compile(QxAiDraft("d", "BTCUSDT", Timeframe.H4, "m", "a", r), AssetClass.CRYPTO, 1L)
            assertTrue("the reason says what the rule does: ${i.id}", (i.causes.map { it.because } + listOfNotNull(i.condition?.because)).all { it in r.hypothesis })
            assertFalse(r.expression().crossSectional)
        }
        assertEquals("no two ideas are the same rule", ideas.size, ideas.map { it.recipe().configurationKey() }.toSet().size)
        assertEquals(ideas.size, ideas.map { it.recipe().hypothesis }.toSet().size)
    }

    @Test fun aNewPhoneAsksSimpleQuestionsWithAReasonFirst() {
        val open = book().open
        assertTrue(open.all { it.why.isNotBlank() && it.text.endsWith("?") })
        assertEquals("every question once", open.size, open.map { it.key }.toSet().size)
        assertTrue("pairs need a first hint, and a search without a reason waits", open.none { it.kind == QuestionKind.PAIR || it.kind == QuestionKind.FACTORS || it.kind == QuestionKind.ELSEWHERE })
        assertEquals(10 * (10 + 2), open.size)
        assertTrue(open.first().why, "was tested yet" in open.first().why)
        assertEquals("the same missions give the same list", open, book().open)
    }

    @Test fun aRuleThatPassedIsTestedOnTheOtherMarketsBeforeAnythingElse() {
        val recipe = Idea(listOf(IdeaBank.cause("cheap")!!)).recipe()
        fun rule(symbol: String, verdict: String, plan: String) = TestedRule(plan, QxAiDraft("d", symbol, Timeframe.H4, "m", "a", recipe), AssetClass.CRYPTO, now - day, verdict, true)
        val winner = rule("BTCUSDT", "ACCEPTED", "p1")
        val open = book(passed = listOf(winner)).open
        assertEquals(setOf("ETHUSDT", "SOLUSDT", "XRPUSDT", "PAXGUSDT"), open.take(4).map { it.symbol }.toSet())
        assertTrue(open.take(4).all { it.kind == QuestionKind.ELSEWHERE && it.timeframe == Timeframe.H4 && it.rules.single().let { r -> r.recipe == recipe && r.fromPlan == "p1" } })
        assertTrue(open.drop(4).none { it.kind == QuestionKind.ELSEWHERE })
        // A market where this rule was tested already is not asked again.
        val later = book(passed = listOf(winner), tests = listOf(winner, rule("ETHUSDT", "REJECTED", "p2"))).open
        assertEquals(setOf("SOLUSDT", "XRPUSDT", "PAXGUSDT"), later.filter { it.kind == QuestionKind.ELSEWHERE }.map { it.symbol }.toSet())
        // A rule of long bars is not taken to short ones.
        assertTrue(open.filter { it.kind == QuestionKind.ELSEWHERE }.none { it.timeframe == Timeframe.H1 })
    }

    @Test fun anAnsweredQuestionComesBackOnlyWithNewPrices() {
        val q = book().open.first()
        fun has(m: ResearchMission, at: Long) = book(listOf(m), at = at).open.any { it.key == q.key }
        val done = asked(q, now, 3, 0)
        assertFalse(has(done, now + day))
        assertFalse(has(done, now + 150 * day))
        assertTrue(has(done, now + 190 * day))
        assertFalse("a mission that works is not asked twice", has(asked(q, now, 0, 0, MissionState.PAUSED), now + 400 * day))
        assertFalse(has(asked(q, now, 0, 0, MissionState.FAILED), now + day))
        assertTrue("after a problem it waits for a week", has(asked(q, now, 0, 0, MissionState.FAILED), now + 8 * day))
    }

    /** [NIGHTS] questions after each other: the entry of [good] beats chance in 40 % of its rules, that of all others in 5 %. */
    private fun nights(seed: Long, good: String?): List<ResearchMission> {
        val random = Random(seed)
        val missions = ArrayList<ResearchMission>()
        repeat(NIGHTS) { i ->
            val time = now + i * day / 24
            val q = QuestionBook(missions, emptyList(), emptyList(), time).open.firstOrNull() ?: return missions
            missions += asked(q, time, 3, List(3) { random.nextDouble() < if (good != null && good in q.group.split('+')) 0.4 else 0.05 }.count { it })
        }
        return missions
    }

    @Test fun theEffortGoesWhereSomethingIsFoundAndElsewhereItIsSpreadEvenly() {
        var share = 0.0
        for (seed in 1L..10L) share += nights(seed, "absorption").count { "absorption" in it.question!!.group.split('+') } / NIGHTS.toDouble() / 10
        // An even spread over twelve kinds would be 8 %.
        assertTrue("share $share", share > 0.2)
        val all = (1L..10L).flatMap { seed -> nights(seed, null) }.groupingBy { it.question!!.group.split('+').first() }.eachCount()
        // The search without a reason opens only where every reason was asked, so it is rare.
        assertTrue("$all", (all["factors"] ?: 0) <= 12)
        val blind = all - "factors"
        assertEquals("every kind is asked: $blind", 12, blind.keys.size)
        assertTrue("$blind", blind.values.max() < 4 * blind.values.min())
    }

    @Test fun whenNothingIsFoundNewPairsOpen() {
        val missions = ArrayList<ResearchMission>()
        repeat(6) { i -> missions += asked(book(missions).open.first(), now + i, 3, 0) }
        assertFalse(book(missions).stuck)
        assertTrue(book(missions).open.none { it.kind == QuestionKind.PAIR })
        missions += asked(book(missions).open.first(), now + 7, 3, 0)
        val stuck = book(missions)
        assertTrue(stuck.stuck)
        assertTrue(stuck.open.any { it.kind == QuestionKind.PAIR })
        assertTrue(stuck.open.first().why, "looked least" in stuck.open.first().why)
        assertEquals(0, stuck.tally(stuck.open.first().group).tested)
        // One hint ends the search in the dark, and the kind that gave it can be combined.
        val hint = missions + asked(book(missions).open.first { it.group == "cheap" }, now + 8, 3, 1)
        assertFalse(book(hint).stuck)
        assertTrue(book(hint).open.filter { it.kind == QuestionKind.PAIR }.let { p -> p.isNotEmpty() && p.all { "cheap" in it.group.split('+') } })
    }

    @Test fun betweenEqualQuestionsTheOneWithLessWorkComesFirst() {
        val open = book().open
        // Four times as many bars take four times as long.
        assertEquals(Timeframe.H4, open.first().timeframe)
        val simple = open.filter { it.rules.size <= 1 }.map { it.timeframe }
        assertTrue(simple.takeWhile { it == Timeframe.H4 }.size >= simple.count { it == Timeframe.H4 })
    }

    @Test fun aReasonThatTheFirstLookRefutedCountsAsTried() {
        val q = book().open.first { it.kind == QuestionKind.CAUSE }
        val refuted = book(listOf(asked(q, now, 0, 0)))
        assertEquals(Tally(3, 0), refuted.tally(q.group))
        assertTrue("the same reason on another market comes later", refuted.open.take(20).none { it.group == q.group })
        val levels = book().open.first { it.kind == QuestionKind.LEVELS }
        assertEquals("a study without a finding is an answer", Tally(1, 0), book(listOf(asked(levels, now, 0, 0))).tally("levels"))
        assertEquals("nothing was looked at in a mission that ended early", Tally(0, 0), book(listOf(asked(q, now, 0, 0, MissionState.CANCELLED))).tally(q.group))
    }

    @Test fun aBlindSearchWaitsUntilTheReasonsAreAsked() {
        val asked = ResearchSeries.ALL.filter { it.symbol == "BTCUSDT" }.flatMap { s -> IdeaBank.causes.map { c -> asked(MissionQuestion(QuestionKind.CAUSE, c.id, s.symbol, s.timeframe, "?", ""), now, 1, 0) } }
        assertTrue(book(asked.dropLast(1)).open.none { it.kind == QuestionKind.FACTORS })
        assertEquals(setOf("BTCUSDT"), book(asked).open.filter { it.kind == QuestionKind.FACTORS }.map { it.symbol }.toSet())
    }

    @Test fun theLimitsAreCountedFromTheMissions() {
        val zone = ZoneId.of("Asia/Baghdad")
        val q = book().open.first()
        assertTrue(ResearcherLimits.isNight(at("2026-12-25T19:00:00"), zone))
        assertFalse(ResearcherLimits.isNight(at("2026-12-25T18:59:00"), zone))
        assertFalse(ResearcherLimits.isNight(at("2026-12-26T05:00:00"), zone))
        val evening = asked(q, at("2026-12-25T20:00:00"), 3, 0)
        assertEquals("a mission after midnight belongs to the same night", ResearcherUse(1, 3), ResearcherLimits.use(listOf(evening), at("2026-12-26T04:00:00"), zone))
        assertEquals("a new night, the same month", ResearcherUse(0, 3), ResearcherLimits.use(listOf(evening), at("2026-12-26T20:00:00"), zone))
        assertEquals("a new month", ResearcherUse(0, 0), ResearcherLimits.use(listOf(evening), at("2027-01-02T20:00:00"), zone))
        val open = evening.copy(state = MissionState.RUNNING, budget = MissionBudget(maxCandidates = 6))
        assertEquals("what an open mission may still use is taken already", 6, ResearcherLimits.use(listOf(open), at("2026-12-26T04:00:00"), zone).rulesThisMonth)
        // The owner's own research counts for the month, not for the night.
        assertEquals(ResearcherUse(0, 3), ResearcherLimits.use(listOf(evening.copy(question = null)), at("2026-12-26T04:00:00"), zone))
        assertEquals(4, ResearcherUse(1, 96).budget!!.maxCandidates)
        assertNull(ResearcherUse(1, 100).budget)
        assertNull(ResearcherUse(2, 0).budget)
    }

    private companion object { const val NIGHTS = 120 }
}
