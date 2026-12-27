package com.fot.feature.autonomous

import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.LiveSearch
import com.fot.core.autonomous.live.LiveWindow
import com.fot.core.autonomous.live.WindowPhase
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.dna.DnaScore
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.HypothesisGraph
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionEnding
import com.fot.core.p23.qx.mission.MissionLogEntry
import com.fot.core.p23.qx.mission.MissionPhase
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabViewTest {
    @Test fun indexIncludesActivePositionsAndExcludesFutureEntriesEvenWithTies() {
        val times = ReplayTimes(longArrayOf(1, 3, 3, 12, 31), longArrayOf(10, 4, 6, 20, 32))
        assertEquals(-1, times.latest(0))
        assertEquals(2, times.latest(3))
        assertTrue(times.candidates(0, 0).isEmpty())
        assertEquals(0..2, times.candidates(8, 10))
        assertEquals(0..2, times.candidates(10, 10))
        assertEquals(3..3, times.candidates(11, 30))
        assertTrue(times.candidates(33, 40).isEmpty())
        assertTrue(ReplayTimes(longArrayOf(), longArrayOf()).candidates(0, 100).isEmpty())
    }

    @Test fun replayCapitalNeverShowsAFutureResult() {
        val points = List(12_000) { it.toDouble() }
        for (now in listOf(0, 7, 180, 191, 8_741, points.lastIndex)) {
            val slice = equitySlice(points, now)
            assertEquals(now.toDouble(), slice.last(), 0.0)
            assertTrue(slice.size <= 181 && slice.all { it <= now.toDouble() })
        }
        assertTrue(equitySlice(points, -1).isEmpty())
    }

    @Test fun replayUsesOnlyTheVisibleClosedPrefix() {
        assertEquals(0..0, replayIndices(0))
        assertEquals(0..12, replayIndices(12))
        assertEquals(45..100, replayIndices(100))
        assertEquals(89..100, replayIndices(100, 12))
        assertEquals(0..100, replayIndices(100, 160))
        for (now in 0..300) {
            val indices = replayIndices(now)
            assertTrue(indices.first >= 0 && indices.last == now && indices.count() <= 56)
        }
    }

    private val goal = ResearchGoal.parse("Gold M5: find a trend rule", listOf("XAUUSD"))
    private fun mission(done: Int, candidates: List<MissionCandidate> = emptyList(), state: MissionState = MissionState.RUNNING) =
        ResearchMission("m", 0L, goal, MissionBudget(maxCandidates = 4, searchTrials = 80), state = state, candidates = candidates, log = MissionStep.entries.take(done).map { MissionLogEntry(it, "did ${it.name}", atMs = 1L) })

    private val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 20, 50, 14, 50, 1.5, 2.0, "A price that starts to rise faster than its longer average keeps rising for a while.", "The average reacts late, and the move is over when the rule buys.")
    private fun rule(number: Int, state: CandidateState, verdict: String = "", trades: Int = 0) = MissionCandidate(number, "Known rule", QxAiDraft("d", "XAUUSD", Timeframe.M5, "local", "test", recipe), state = state, verdict = verdict, trades = trades, note = "a note")

    private fun score(mean: Double, t: Double = 1.0) = DnaScore(40, mean, t, mean, listOf(mean), 1.0, 1.2, 0.1, 5.0, 1L)
    private fun trial(n: Int, parents: List<Int> = emptyList(), mean: Double = 0.1, later: Double? = null, kind: GeneKind = GeneKind.AVERAGE_CROSS) =
        DnaTrial(n, StrategyDna(Sides.BOTH, Gene(kind)), if (parents.isEmpty()) SearchMethod.DISCOVER else SearchMethod.CHANGE, parents, score = score(mean, mean * 10), later = later?.let { score(it) })

    @Test fun theLabDistinguishesUnfinishedTestsAndTracksTheActualPlan() {
        val rules = listOf(rule(1, CandidateState.WAITING), rule(2, CandidateState.TESTED, "INCONCLUSIVE"),
            rule(3, CandidateState.WAITING).copy(planId = "active"), rule(4, CandidateState.NOT_VALID),
            rule(5, CandidateState.TESTED, "ACCEPTED"), rule(6, CandidateState.TESTED, "REJECTED"))
        val m = mission(MissionStep.TEST.ordinal, rules)
        assertEquals(LabView.Tally(3, 1, 1, 1, 3), LabView.tally(m))
        assertEquals("Rule 3", LabView.queue(m, true, null).single { it.inside && it.state == LabTaskState.NOW }.name)
    }

    @Test fun theQueueSaysOnlyWhatIsKnown() {
        val at = MissionStep.entries.indexOf(MissionStep.SEARCH)
        val scene = LiveScene("m", stage = "Search for strategies", search = LiveSearch(1, 20, 80, 5, 1.0, "x"))
        val queue = LabView.queue(mission(at), running = true, scene)
        assertEquals(MissionStep.entries.size, queue.size)
        assertEquals("did GOAL", queue.first().detail)
        val now = queue.single { it.state == LabTaskState.NOW }
        assertEquals(MissionStep.SEARCH.label to 0.25f, now.name to now.part)
        assertEquals("20 of at most 80 strategies tried, 5 kept", now.detail)
        assertTrue("nobody knows how far a step is that has not begun", queue.dropWhile { it.state != LabTaskState.NOW }.drop(1).all { it.state == LabTaskState.WAITS && it.part == null })
        assertNull("another run is not this mission", LabView.queue(mission(at), true, scene.copy(runId = "other")).single { it.state == LabTaskState.NOW }.part)
        assertTrue("a mission that stands has no work of now", LabView.queue(mission(at, state = MissionState.PAUSED), false, scene).none { it.state == LabTaskState.NOW })
        assertTrue(LabView.queue(mission(at, state = MissionState.CANCELLED), false, null).drop(at).all { it.state == LabTaskState.LEFT_OUT })
    }

    @Test fun theRulesStandUnderTheirTestWithTheWindowThatRuns() {
        val rules = listOf(rule(1, CandidateState.TESTED, "REJECTED", 31), rule(2, CandidateState.WAITING), rule(3, CandidateState.WAITING))
        val at = MissionStep.entries.indexOf(MissionStep.TEST)
        val window = LiveWindow(3, 8, 0, 1, 2, 3, WindowPhase.TRAINING)
        val inside = LabView.queue(mission(at, rules), true, LiveScene("m", window = window)).filter { it.inside }
        assertEquals(listOf(LabTaskState.DONE, LabTaskState.NOW, LabTaskState.WAITS), inside.map { it.state })
        assertEquals("Rejected, 31 trades", inside[0].detail)
        assertEquals("Window 3 of 8, training" to 0.25f, inside[1].detail to inside[1].part)
        assertEquals(1 / 3f, LabView.queue(mission(at, rules), true, null).single { it.name == MissionStep.TEST.label }.part!!, 1e-6f)
    }

    @Test fun aPhaseIsFullOnlyWhenEveryStepOfItIsDone() {
        val phases = LabView.phases(mission(2)).toMap()
        assertEquals(MissionPhase.entries.toSet(), phases.keys)
        assertEquals(1f, phases.getValue(MissionPhase.CREATED))
        assertEquals("one of three", 1 / 3f, phases.getValue(MissionPhase.DATA_VALIDATION), 1e-6f)
        assertEquals(0f, phases.getValue(MissionPhase.FINAL_REPORT))
        assertTrue(LabView.phases(mission(MissionStep.entries.size)).all { it.second == 1f })
    }

    @Test fun everythingThatFailedStaysWithItsReason() {
        val m = mission(12, listOf(rule(1, CandidateState.TESTED, "REJECTED"), rule(2, CandidateState.TESTED, "ACCEPTED"), rule(3, CandidateState.NOT_VALID), rule(4, CandidateState.WAITING)))
        val search = SavedSearch("m", 1, "v", listOf(trial(1), trial(2, later = -0.2), trial(3, later = 0.3)))
        val list = LabView.rejected(m, listOf(search))
        assertEquals(listOf("rule-1", "rule-3", "search-1-2"), list.map { it.id })
        assertTrue("${list.last()}", list.last().why.contains("+0.100 R") && list.last().why.contains("-0.200 R"))
        assertTrue(list.all { it.why.isNotEmpty() })
    }

    @Test fun aStrategyLeadsBackToEverythingItWasMadeFrom() {
        val trials = listOf(trial(1), trial(2), trial(3, listOf(1)), trial(4, listOf(3, 2)), trial(5, listOf(1), mean = 0.5, kind = GeneKind.CHANNEL_BREAK))
        assertEquals(setOf(4, 3, 2, 1), LabView.ancestors(trials, 4))
        assertEquals(setOf(1), LabView.ancestors(trials, 1))
        assertEquals("a number that is not there", emptySet<Int>(), LabView.ancestors(trials, 9))
        assertEquals("one for each kind, the best first", listOf(5), LabView.kinds(trials).map { it.number }.take(1))
        assertEquals(trials.map { it.place }.distinct().size, LabView.kinds(trials).size)
    }

    @Test fun everyClaimIsShownOnceUnderItsOrigin() {
        val search = SavedSearch("m", 1, "v", listOf(trial(1, later = 0.1), trial(2, listOf(1), later = -0.1), trial(3, listOf(1, 2), later = 0.2)))
        val graph = HypothesisGraph.of(mission(12, listOf(rule(1, CandidateState.TESTED, "REJECTED"))), listOf(search))
        val shown = LabView.claims(graph)
        assertEquals("none is lost and none comes twice", graph.map { it.id }.sorted(), shown.map { it.claim.id }.sorted())
        assertEquals(0, shown.first { it.claim.id == HypothesisGraph.ROOT }.depth)
        assertEquals(2, shown.first { it.claim.id == "search-1-2" }.depth)
    }

    @Test fun aCounterNamesItsLimitAndOnlyWhatWasMeasured() {
        val m = mission(3).copy(usedMs = 15 * 60_000L, storedAtStart = 1_000_000L, aiRequests = 1, budget = MissionBudget(maxCandidates = 4, maxMinutes = 60, aiProposals = 2, searchTrials = 80, maxStorageMb = 10))
        val all = LabView.counters(m, 100, 6_242_880L, PhoneState(freeBytes = null), 50, 200, 0).associateBy { it.name }
        assertEquals(0.25f, all.getValue("Working time at the last save").part)
        assertEquals("80 and 20 after the tests" to 1f, all.getValue("Strategies tried").let { it.text to it.part })
        assertEquals(0.5f, all.getValue("AI requests").part)
        assertEquals(0.5f, all.getValue("Storage since the start").part!!, 1e-6f)
        assertTrue("the phone says no battery, so there is no counter for it", "Battery" !in all && "Free storage of the phone" !in all && "Steps of tests left out of the view" !in all)
        assertTrue("an old mission did not measure its start", LabView.counters(m.copy(storedAtStart = -1), 0, 5, null, 1, 2, 3).none { it.name == "Storage since the start" })
    }

    @Test fun theBadgeSaysHowAMissionEnded() {
        assertEquals("Interrupted", mission(3).badge(running = false).first)
        assertEquals(MissionState.RUNNING.label, mission(3).badge(running = true).first)
        assertEquals(MissionEnding.INCONCLUSIVE.label, mission(16, listOf(rule(1, CandidateState.TESTED, "INCONCLUSIVE")), MissionState.COMPLETE).badge(false).first)
        assertEquals(MissionEnding.BLOCKED.label, mission(3, state = MissionState.FAILED).copy(blocked = true).badge(false).first)
    }
}
