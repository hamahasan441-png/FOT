package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.WalkForwardPlanner
import com.fot.core.p23.omega.director.MissionDirector
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxResearchPreparation
import com.fot.core.p23.qx.WalkForwardTiming
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomTimingTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun plannedLengthsAreExactAndTestBarsDoNotOverlap() {
        for (train in listOf(80, 207, 333, 1000, 2113)) {
            val timing = WalkForwardTiming(train, 301, 127)
            val available = timing.minimumBars.toInt() + 43
            assertNull(timing.problem(available))
            val config = timing.config(42L)
            val windows = WalkForwardPlanner.plan(available, config, config.trainValidationRatios.single())
            assertEquals(3, windows.size)
            assertEquals(windows.size, timing.windows(available))
            for ((i, w) in windows.withIndex()) {
                assertEquals(i * 127, w.trainStart)
                assertEquals(train, w.trainEnd - w.trainStart + 1)
                assertEquals(301, w.validationEnd - w.validationStart + 1)
                assertEquals(127, w.testEnd - w.testStart + 1)
                if (i > 0) assertEquals(windows[i - 1].testEnd + 1, w.testStart)
            }
        }
    }

    @Test fun invalidSettingsFailBeforeSpendingAnAiRequest() {
        val timing = WalkForwardTiming(1000, 400, 200)
        for (invalid in listOf(timing.copy(training = 79), timing.copy(validation = 139), timing.copy(test = 1),
            timing.copy(training = Int.MAX_VALUE), timing.copy(test = Int.MAX_VALUE))) {
            assertNotNull(MissionBudget(timing = invalid).problem())
        }
        assertNotNull(timing.problem(1999))
        assertNull(timing.problem(2000))
        assertNotNull(timing.problem(120000))
        val phone = TestPhone(temp.newFolder())
        phone.import(6000, 0.0, 9)
        val mission = phone.create("Gold M5 find a trend rule", MissionBudget(timing = timing.copy(training = 8000), aiProposals = 1), "vendor/model")
        val end = phone.run(mission.id)
        assertTrue(end.message, end.message.contains("development bars"))
        assertTrue(phone.asked.isEmpty())
        assertEquals(0, phone.plansRun)
    }

    @Test fun queueWaitsAcrossRestartThenRunsAndLearnsWithTheSavedPlan() {
        var clock = TestPhone.NOW
        val phone = TestPhone(temp.newFolder(), now = { clock })
        val dataset = phone.import(9000, 0.0, 3)
        val timing = WalkForwardTiming(1000, 400, 320)
        val form = MissionForm(dataset, TestPhone.start + 10 * TestPhone.step, TestPhone.start + 8990 * TestPhone.step,
            "Gold M5 find a trend rule", MissionBudget(maxCandidates = 1, searchTrials = 0, timing = timing))
        val due = clock + 60_000
        assertTrue(phone.runner.create(form, notBeforeMs = clock) is MissionRunner.Created.Refused)
        assertTrue(phone.runner.create(form, proposedBy = "model", notBeforeMs = due) is MissionRunner.Created.Refused)
        val scheduled = (phone.runner.create(form, notBeforeMs = due) as MissionRunner.Created.Saved).mission
        val reopened = phone.open()
        assertTrue(scheduled.queued)
        assertNull(MissionDirector.next(reopened.missions.all()!!, clock))
        assertEquals(scheduled, reopened.run(scheduled.id))
        assertEquals(0, reopened.plansRun)
        clock = due
        val next = MissionDirector.next(reopened.missions.all()!!, clock)!!
        assertEquals(scheduled.id, next.id)
        val end = reopened.run(next.id)
        assertEquals(end.message, MissionState.COMPLETE, end.state)
        assertTrue(end.done(MissionStep.LEARN))
        assertNull(end.notBeforeMs)
        assertTrue(end.report.contains(timing.description))
        assertEquals(form.fromMs, end.data!!.fromMs)
        assertTrue(end.data!!.lastMs <= form.toMs)
        val plan = reopened.plans.all()!!.first { it.specHash == end.candidates.first { it.planId != null }.planId }
        assertEquals(timing, plan.request.timing)
        val restored = (phone.open().plans.restore(plan.specHash) as QxPlanResult.Ready).prepared
        assertEquals(timing.config(plan.request.seed), restored.spec.splitPlan)
        val other = reopened.bridge.prepare(plan.request.copy(timing = timing.copy(test = 321))) as QxResearchPreparation.Ready
        assertNotEquals(restored.spec.hash(), other.spec.hash())
        assertTrue(reopened.bridge.prepare(plan.request.copy(timing = timing.copy(test = 0))) is QxResearchPreparation.Blocked)
    }

    @Test fun futureMissionDoesNotBlockOtherWorkAndRemovalClearsItsTimer() {
        val phone = TestPhone(temp.newFolder())
        val future = (phone.runner.create("Gold M5 find a trend rule", MissionBudget(), notBeforeMs = TestPhone.NOW + 1000) as MissionRunner.Created.Saved).mission
        val now = phone.create("Gold M5 find support levels")
        phone.runner.queue(now.id, MissionTurn.NORMAL)
        phone.runner.queue(future.id, MissionTurn.FIRST)
        assertEquals(now.id, MissionDirector.next(phone.missions.all()!!, TestPhone.NOW)!!.id)
        assertNull(phone.runner.queue(future.id, null)!!.notBeforeMs)
        assertFalse(phone.missions.load(future.id)!!.queued)
        assertEquals(now.id, MissionDirector.next(phone.missions.all()!!, TestPhone.NOW + 5000)!!.id)
    }
}
