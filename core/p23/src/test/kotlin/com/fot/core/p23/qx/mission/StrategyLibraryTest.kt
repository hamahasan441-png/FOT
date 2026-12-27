package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class StrategyLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun report(n: Int, symbol: String = "XAUUSD", interval: Timeframe = Timeframe.M5,
        outcome: HoldoutOutcome? = null, verdict: String = "ACCEPTED", fast: Int = 20): ResearchMission {
        val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, fast, 50, 14, 50, 1.5, 2.0,
            "The fast average crossing the slow one suggests a persistent trend.", "The crossing signal may arrive too late.")
        val draft = QxAiDraft("dataset-$n", symbol, interval, "local", "test", recipe)
        val rule = MissionCandidate(1, "Local", draft, state = CandidateState.TESTED, planId = "plan-$n", verdict = verdict,
            critique = if (verdict == "ACCEPTED") null else MissionCritique(FailureCause.COSTS, "private note", listOf(FailureCause.LATE, FailureCause.COSTS)))
        return ResearchMission(UUID.randomUUID().toString(), n.toLong(), ResearchGoal("Private mission $n"), MissionBudget(),
            state = MissionState.COMPLETE, candidates = listOf(rule),
            data = MissionData(draft.datasetId, "fingerprint", symbol, AssetClass.METAL, interval, ExecutionCosts(),
                1L, 100L, 75L, 75, 76L, 25),
            holdout = outcome?.let { HoldoutUse(1, symbol, 76L, 100L, it, 70, 99.0, reason = "private holdout details") })
    }

    @Test fun groupsByMarketIntervalAndParametersAndKeepsConflictingEvidence() {
        val first = report(1, outcome = HoldoutOutcome.CONFIRMED)
        val second = report(2, outcome = HoldoutOutcome.NOT_CONFIRMED)
        val duplicate = first.copy(id = "copy", createdAtMs = 3, holdout = null)
        val records = listOf(first, second, duplicate, report(4, "XAGUSD"), report(5, interval = Timeframe.H1), report(6, fast = 10))
        val library = StrategyLibrary.collect(records.shuffled())
        assertEquals(4, library.size)
        val mixed = library.single { it.status == LibraryStatus.MIXED }
        assertEquals(listOf(second.id, first.id), mixed.tests.map { it.missionId })
        assertEquals(1, mixed.confirmations)
        assertEquals(1, mixed.refutations)
        assertEquals(2, mixed.accepted)
        assertEquals(3, library.count { it.status == LibraryStatus.DEVELOPMENT })
        assertEquals(LibraryStatus.CONFIRMED, StrategyLibrary.collect(listOf(first, first)).single().status)
        assertEquals(LibraryStatus.REFUTED, StrategyLibrary.collect(listOf(second)).single().status)
    }

    @Test fun aMismatchedOrIncompleteReportCannotConfirmARule() {
        val m = report(1, outcome = HoldoutOutcome.CONFIRMED)
        val h = m.holdout!!
        for (invalid in listOf(h.copy(instrument = "XAGUSD"), h.copy(candidate = 2), h.copy(fromMs = 75),
            h.copy(toMs = 99), h.copy(outcome = HoldoutOutcome.UNCERTAIN), h.copy(outcome = HoldoutOutcome.OPENED))) {
            assertEquals(LibraryStatus.DEVELOPMENT, StrategyLibrary.collect(listOf(m.copy(holdout = invalid))).single().status)
        }
        val c = m.candidates.single()
        for (invalid in listOf(c.copy(planId = null), c.copy(state = CandidateState.WAITING),
            c.copy(draft = c.draft.copy(datasetId = "other")), c.copy(draft = c.draft.copy(timeframe = Timeframe.H1)))) {
            assertTrue(StrategyLibrary.collect(listOf(m.copy(candidates = listOf(invalid)))).isEmpty())
        }
        assertTrue(StrategyLibrary.collect(listOf(m.copy(state = MissionState.PAUSED))).isEmpty())
        assertEquals(LibraryStatus.REJECTED, StrategyLibrary.collect(listOf(report(2, verdict = "REJECTED"))).single().status)
        assertEquals(LibraryStatus.UNDECIDED, StrategyLibrary.collect(listOf(report(3, verdict = "INCONCLUSIVE"))).single().status)
    }

    @Test fun earlierChecksUseOnlyDistinctMatchingDevelopmentPlansAndControlledLabels() {
        val target = report(20)
        val old = report(1, verdict = "REJECTED")
        val unrelated = listOf(report(2, "XAGUSD", verdict = "REJECTED"), report(3, interval = Timeframe.H1, verdict = "REJECTED"),
            report(30, verdict = "REJECTED"), old.copy(state = MissionState.RUNNING),
            old.copy(log = listOf(MissionLogEntry(MissionStep.REPORT, "late", atMs = 21))),
            old.copy(data = old.data!!.copy(developmentToMs = 80, holdoutFromMs = 81)), target)
        assertEquals("", DevelopmentLessons.summary(target, unrelated))
        val summary = DevelopmentLessons.summary(target, unrelated + old + old + report(4, verdict = "INCONCLUSIVE"))
        assertTrue(summary.endsWith("EMA_CROSS COSTS ×2, EMA_CROSS LATE ×2."))
        assertFalse(summary.contains("private", ignoreCase = true))
        assertEquals(summary, DevelopmentLessons.summary(target, listOf(old.copy(holdout = report(1, outcome = HoldoutOutcome.CONFIRMED).holdout),
            report(4, verdict = "INCONCLUSIVE"))))
        assertEquals("", DevelopmentLessons.summary(target.copy(goal = target.goal.copy(topics = listOf(MissionTopic.LEVELS))), listOf(old)))
        assertNull(DevelopmentLessons.usedBy(target))
    }

    @Test fun anAuthorizedProposalGetsEarlierChecksWithoutAnotherRequest() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(9_000, pull = 0.0, seed = 3)
        phone.missions.save(report(1, verdict = "REJECTED"))
        val mission = phone.create("Gold M5 find a trend rule", MissionBudget(maxCandidates = 1, aiProposals = 1), "vendor/model")
        val done = phone.run(mission.id)
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        assertEquals(1, done.aiRequests)
        val goal = phone.asked.single()
        assertTrue(goal.contains("EMA_CROSS COSTS ×1"))
        assertFalse(goal.contains("private note"))
        assertTrue(goal.length <= 1_000)
        val used = DevelopmentLessons.usedBy(phone.open().missions.load(done.id)!!)
        assertTrue(used != null && used in goal)
    }
}
