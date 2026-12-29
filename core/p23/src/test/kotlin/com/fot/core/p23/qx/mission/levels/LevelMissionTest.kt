package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchEvents
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.p23.qx.mission.*
import com.fot.core.p23.v4.OptimizationCancellation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LevelMissionTest {
    @get:Rule val temp = TemporaryFolder()

    private fun form(phone: TestPhone, n: Int = 12_000, cost: Double = 0.02, seed: Long = 1337L): MissionForm {
        val id = phone.import(n, 0.002, seed, synthetic = true)
        val levels = LevelRequest(calendar = null, prices = LevelPrices.BID, latencyMs = 0,
            costs = LevelRequest().costs.copy(spreadTicks = 20.0, commissionPerUnit = cost), exploratory = true)
        return MissionForm(id, TestPhone.start, TestPhone.start + n * TestPhone.step - 1,
            "Study XAUUSD M5 bounce or break", MissionBudget(maxCandidates = 7), levels = levels, requestId = "turn-1")
    }

    private fun TestPhone.mission(f: MissionForm, by: String = "") = when (val result = runner.create(f, by)) {
        is MissionRunner.Created.Saved -> result.mission
        is MissionRunner.Created.Refused -> error(result.reason)
    }

    @Test fun oneOwnerStartAndOneLocalStudyAfterRestart() {
        val phone = TestPhone(temp.newFolder())
        val f = form(phone)
        val proposed = phone.mission(f, "Master AI")
        assertTrue(proposed.waitsForOwner)
        assertNull(proposed.data)
        assertNull(proposed.levelRun)
        assertTrue(proposed.log.isEmpty())
        assertEquals(proposed, phone.open().mission(f, "Master AI"))
        assertTrue(phone.runner.create(f.copy(idea = "Changed goal"), "Master AI") is MissionRunner.Created.Refused)
        val events = ResearchEvents()
        val done = ResearchProbe.within(events, proposed.id) { phone.run(proposed.id) }
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        assertTrue(done.baseline!!.intact)
        val run = done.levelRun!!
        assertEquals(4, run.receipts.size)
        assertEquals(4, run.choices.size)
        assertTrue(run.choices.all { it.intact && it.trials.size == 7 })
        assertEquals(28, run.validation!!.trials)
        assertEquals(0, done.aiRequests)
        assertTrue(phone.asked.isEmpty())
        assertTrue(phone.memory.all().isEmpty())
        assertTrue(done.evidence.isNotEmpty())
        assertNull(done.holdout)
        assertNull(done.confirmedRule)
        assertTrue(run.plan.synthetic)
        val reopened = phone.open()
        assertEquals(done, reopened.run(done.id))
        val records = reopened.missions.levelRecords(done.id)
        assertEquals(1, reopened.missions.all()!!.size)
        assertTrue(records.flatMap { it.predictions }.isNotEmpty())
        assertTrue(records.all { it.mission == proposed.id && it.synthetic && it.receipt() in run.receipts })
        val shown = events.since(0)
        assertEquals(4, shown.count { it.kind == ResearchEventKind.WALK_FORWARD_WINDOW_FROZEN })
        assertTrue(shown.filter { it.market != null }.all { it.market!!.synthetic })
        assertTrue(shown.none { (it.toMs ?: 0) >= run.plan.schedule.reserve.from })
        assertTrue(shown.any { it.kind == ResearchEventKind.PATTERN_DETECTED })
        assertTrue(shown.any { it.kind == ResearchEventKind.BARS_TESTED })
    }

    @Test fun highFeesForceAbstentionAndDamagedEvidenceStopsReading() {
        val phone = TestPhone(temp.newFolder())
        val done = phone.run(phone.mission(form(phone, cost = 200.0)).id)
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        val v = done.levelRun!!.validation!!
        assertFalse(v.passed)
        assertTrue(v.comparisons.first { it.strategy == "RECLAIM" }.metrics.totalR < 0)
        assertEquals(0, v.selected.metrics.trades)
        assertNull(v.selected.metrics.perTradeR)
        assertNull(v.selected.metrics.profitFactor)
        assertNull(done.holdout)
        assertEquals(MissionEnding.INCONCLUSIVE, done.ending)
        val file = File(phone.dir, "missions/levels/${done.id}/fold-0.json")
        file.writeText("{}")
        assertThrows(IllegalStateException::class.java) { phone.open().missions.levelRecords(done.id) }
        assertFalse(file.exists())
    }

    @Test fun pauseBetweenSelectionAndEvaluationResumesOnlyTheFrozenDecision() {
        val phone = TestPhone(temp.newFolder())
        val f = form(phone)
        val mission = phone.mission(f)
        val token = OptimizationCancellation()
        val stopped = phone.run(mission.id, token) { if (it.levelRun?.choices?.size == 2) token.cancel() }
        assertEquals(stopped.message, MissionState.PAUSED, stopped.state)
        val before = stopped.levelRun!!
        assertEquals(1, before.receipts.size)
        val resumed = phone.open().run(mission.id)
        assertEquals(resumed.message, MissionState.COMPLETE, resumed.state)
        assertEquals(before.choices, resumed.levelRun!!.choices.take(2))
        val second = TestPhone(temp.newFolder())
        second.import(12_000, 0.002, 1337L, synthetic = true)
        second.missions.save(mission)
        val uninterrupted = second.run(mission.id)
        assertEquals(uninterrupted.levelRun, resumed.levelRun)
        assertEquals(uninterrupted.reportHash, resumed.reportHash)
        assertEquals(uninterrupted.evidence, resumed.evidence)
    }

    @Test fun concurrentCreatesAndWorkersCannotDuplicateAnyFold() {
        val phone = TestPhone(temp.newFolder())
        val f = form(phone, n = 6_000)
        val workers = Executors.newFixedThreadPool(2)
        val release = CountDownLatch(1)
        try {
            val ids = List(2) { workers.submit<String> { phone.open().mission(f).id } }.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, ids.distinct().size)
            val id = ids.first()
            val entered = CountDownLatch(1)
            val first = workers.submit<ResearchMission> {
                phone.run(id) { if (it.levelRun?.choices?.size == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) } }
            }
            assertTrue(entered.await(20, TimeUnit.SECONDS))
            val second = phone.open().run(id) { fail("A competing callback saved an update") }
            assertEquals(MissionState.RUNNING, second.state)
            release.countDown()
            val done = first.get(20, TimeUnit.SECONDS)
            assertEquals(done.message, MissionState.COMPLETE, done.state)
            assertEquals(4, done.levelRun!!.receipts.size)
        } finally { release.countDown(); workers.shutdownNow() }
    }

    @Test fun missingTicksShortHistoryAndUnapprovedChangesAreBlocked() {
        val phone = TestPhone(temp.newFolder())
        val short = form(phone, n = 1500)
        val m = phone.mission(short)
        val blocked = phone.run(m.id)
        assertEquals(blocked.message, MissionEnding.BLOCKED, blocked.ending)
        assertTrue("2,000" in blocked.message)
        assertNull(blocked.holdout)
        val noTicks = short.copy(levels = LevelRequest(calendar = null, exploratory = true), requestId = "turn-2")
        val missing = phone.run(phone.mission(noTicks).id)
        assertEquals(missing.message, MissionEnding.BLOCKED, missing.ending)
        assertTrue("bid/ask" in missing.message)
        assertTrue(phone.runner.create(short.copy(levels = short.levels!!.copy(exploratory = false))) is MissionRunner.Created.Refused)
        val stopped = phone.runner.cancel(m.id)!!
        assertEquals(MissionEnding.CANCELLED, phone.open().run(stopped.id).ending)
    }
}
