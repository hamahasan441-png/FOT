@file:OptIn(com.fot.core.autonomous.evolution.ConfirmationDialogOnly::class)

package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.stats.ErrorBudget
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.TestPhone
import com.fot.core.strategy.model.OwnerApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

class StrategyEvolutionTest {
    @get:Rule val tmp = TemporaryFolder()

    private inner class Lab(val phone: TestPhone) {
        val versions = StrategyVersionStore(File(phone.dir, "versions.json")) { TestPhone.NOW }
        val tests = forwardTests(File(phone.dir, "forward"))
        val evolution = StrategyEvolution(versions, phone.plans, phone.bridge, phone.experiments, phone.missions, phone.memory, phone.catalog, tests) { TestPhone.NOW }

        fun admit(planId: String) = evolution.admit(planId).let { it as? StrategyEvolution.Result.Done ?: throw AssertionError("$it") }.version
        fun test(versionId: String) = evolution.forwardTest(versionId).let { it as? StrategyEvolution.Result.Done ?: throw AssertionError("$it") }
        fun refused(r: StrategyEvolution.Result) = (r as? StrategyEvolution.Result.Refused ?: throw AssertionError("$r")).reason
    }

    /** The same mission is the start of two histories: the effect goes on, or the prices fall after the last bar of the mission. */
    @Test fun aRuleIsApprovedOnlyAfterNewBarsAndIsRejectedWhenItLosesThere() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(BARS, pull = 0.01, seed = 1)
        val mission = phone.run(phone.create(LEVELS).id)
        assertEquals(HoldoutOutcome.CONFIRMED, mission.holdout!!.outcome)
        val planId = mission.candidates.first().planId!!
        val lab = Lab(phone)
        val v = lab.admit(planId)
        assertEquals("rule.xauusd.5m@${planId.take(12)}", v.versionId)
        assertEquals(PromotionState.OUT_OF_SAMPLE_VALIDATED, v.state)
        assertEquals(phone.experiments.all().single().metrics.getValue("oos.trades").toInt(), v.oosBaseline!!.tradeCount)
        assertTrue("no bar of the mission counts as new", v.parametersNew.getValue(StrategyEvolution.KNOWN_TO).toLong() > mission.holdout!!.toMs)
        assertEquals("admitting again changes nothing", v, lab.admit(planId))
        assertTrue(lab.refused(lab.evolution.forwardTest(v.versionId)).startsWith("There are no new bars"))
        assertEquals(emptyList<ForwardTest>(), lab.tests.all())

        val copy = tmp.newFolder()
        phone.dir.copyRecursively(copy, overwrite = true)
        endOfTheEffect(Lab(TestPhone(copy)), v.versionId)
        effectGoesOn(lab, v.versionId, planId)
    }

    private fun effectGoesOn(lab: Lab, versionId: String, planId: String) {
        lab.phone.import(BARS + 100, pull = 0.01, seed = 1)
        val early = lab.refused(lab.evolution.forwardTest(versionId))
        assertTrue(early, early.contains("A test needs 30"))
        assertEquals("a look without a result is not a test", 0, lab.tests.all()!!.size)

        lab.phone.import(BARS + 25_000, pull = 0.01, seed = 1)
        val done = lab.test(versionId)
        val t = done.test!!
        assertEquals("${done.text}\n${t.reason}", ForwardOutcome.BETTER, t.outcome)
        assertEquals(done.text, listOf("PAPER_FORWARD", "RISK_VALIDATION", "CRITIC_REVIEW"), done.version.evidence.map { it.kind }.takeLast(3))
        assertEquals(PromotionState.PAPER_FORWARD_TESTED, done.version.state)
        assertNull("only the owner approves", lab.versions.activeVersionId(done.version.strategyId))
        assertTrue(t.paper.trades > 0 && t.trades > 30 && t.opponentId.isEmpty())
        assertEquals(TestPhone.start + BARS * TestPhone.step, t.fromMs)
        assertTrue(lab.phone.memory.all().any { it.runId == "forward:${t.id}" && it.evidenceContext!!.dataToMs == t.toMs + TestPhone.step })

        // The bars of a passed test do not count again.
        assertTrue(lab.refused(lab.evolution.forwardTest(versionId)).startsWith("There are no new bars"))

        val approval = OwnerApproval(approverId = "owner", approvedAtEpochMs = TestPhone.NOW, reference = "test")
        assertTrue(lab.versions.submitForHumanApproval(versionId, approval) is VersionStoreResult.Ok)
        val token = HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, versionId, "owner", HumanConfirmation.PROMOTE_PHRASE, 1, TestPhone.NOW)!!
        assertTrue(lab.versions.promoteApprovedVersion(versionId, token) is VersionStoreResult.Ok)

        // The approved version is still measured, and never changed by it.
        lab.phone.import(BARS + 25_000 + 12_000, pull = 0.01, seed = 1, calmFrom = BARS + 25_000)
        val after = lab.test(versionId)
        assertTrue(after.text, after.test!!.outcome != ForwardOutcome.BETTER)
        assertEquals(TestPhone.start + (BARS + 25_000) * TestPhone.step, after.test!!.fromMs)
        assertEquals(PromotionState.PROMOTED, after.version.state)
        assertEquals(versionId, lab.versions.activeVersionId(after.version.strategyId))

        // Everything is still there after a restart.
        val again = Lab(lab.phone.open())
        assertEquals(2, again.tests.all()!!.size)
        val node = again.evolution.genealogy()!!.single()
        assertEquals(planId, node.planId)
        assertEquals(versionId, node.version!!.versionId)
        assertEquals(HoldoutOutcome.CONFIRMED, node.holdout)
    }

    private fun endOfTheEffect(lab: Lab, versionId: String) {
        lab.phone.import(BARS + 25_000, pull = 0.01, seed = 1, calmFrom = BARS, falls = true)
        val done = lab.test(versionId)
        val t = done.test!!
        assertEquals(t.reason, ForwardOutcome.WORSE, t.outcome)
        assertEquals(PromotionState.REJECTED, done.version.state)
        assertTrue(lab.phone.memory.all().any { it.runId == "forward:${t.id}" && it.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS })
        assertTrue(lab.refused(lab.evolution.admit(done.version.parametersNew.getValue(StrategyEvolution.PLAN))).startsWith("This version was rejected"))
    }

    @Test fun aRuleThatDidNotPassStaysAResearchResult() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(6_000, pull = 0.0, seed = 3)
        val mission = phone.run(phone.create("Gold M5: find any rule that works", MissionBudget(maxCandidates = 3)).id)
        val lab = Lab(phone)
        val tested = mission.candidates.mapNotNull { it.planId }
        assertTrue(tested.isNotEmpty())
        tested.forEach { assertTrue(lab.refused(lab.evolution.admit(it)).contains("did not pass every test")) }
        assertTrue(lab.versions.all().isEmpty())
        assertTrue(lab.refused(lab.evolution.admit("0".repeat(64))).contains("not on this phone"))
        val nodes = lab.evolution.genealogy()!!
        assertEquals(tested.toSet(), nodes.map { it.planId }.toSet())
        mission.candidates.filter { it.refines != null && it.planId != null }.forEach { c ->
            assertEquals(mission.candidates.first { it.number == c.refines }.planId, nodes.first { it.planId == c.planId }.parentPlanId)
        }
    }

    @Test fun repeatedLooksAtNoiseRarelyFindAnything() {
        assertTrue((1..1_000).sumOf { ForwardVerdict.tail(it) } < ForwardVerdict.ERROR)
        val random = Random(7)
        val none = DoubleArray(ForwardVerdict.WINDOWS)
        fun judge(x: DoubleArray, look: Int, seed: Long, level: Double) = ForwardVerdict.judge(x, none, look, seed, "nothing", level, runs = 1_000)!!
        val wrong = (1..150).count { run -> (1..4).any { look -> judge(DoubleArray(ForwardVerdict.WINDOWS) { random.nextGaussian() }, look, run.toLong(), 0.05).outcome == ForwardOutcome.BETTER } }
        // 5 % of 150 are 7.5, with some room for a small sample.
        assertTrue("$wrong of 150", wrong <= 16)
        val strong = DoubleArray(ForwardVerdict.WINDOWS) { 1 + random.nextGaussian() }
        assertEquals(ForwardOutcome.BETTER, judge(strong, 1, 1, 0.01).outcome)
        val spent = judge(strong, 1, 1, 1e-12)
        assertEquals("nothing is left in the budget", ForwardOutcome.UNDECIDED, spent.outcome)
        assertTrue(spent.reason, spent.own.first > 0 && spent.reason.endsWith("less than 0.0001 % is the most that counts as better."))
        assertNull(ForwardVerdict.judge(DoubleArray(10) { 1.0 }, DoubleArray(10), 1, 1, "nothing", 0.05))
    }

    private class Tested(override val subject: String, override val outcome: ForwardOutcome, override val level: Double?, override val atMs: Long) : NewBarsTest

    @Test fun allRulesShareOneBudget() {
        val done = ArrayList<NewBarsTest>()
        val models = ArrayList<NewBarsTest>()
        val ledger = ErrorLedger({ done }, { models })
        val first = ledger.level("a")!!
        assertEquals(ErrorBudget.level(1), first, 0.0)
        done += Tested("a", ForwardOutcome.UNDECIDED, first, 1)
        assertEquals("a second look keeps the limit of the first", first, ledger.level("a")!!, 0.0)
        assertEquals("another rule gets less", ErrorBudget.level(2), ledger.level("b")!!, 0.0)
        models += Tested("m", ForwardOutcome.WORSE, ledger.level("m")!!, 2)
        assertEquals("level models pay from the same budget", ErrorBudget.level(3), ledger.level("b")!!, 0.0)
        done += Tested("a", ForwardOutcome.BETTER, first, 3)
        assertEquals("a success earns, counted from when it was known", ErrorBudget.level(3, listOf(2)), ledger.level("b")!!, 0.0)
        assertEquals("and the next test of the same rule is a new one", ErrorBudget.level(3, listOf(2)), ledger.level("a")!!, 0.0)
        assertEquals(listOf(2, 1), ledger.state()!!.let { listOf(it.tests, it.found) })
        // Tests from before the budget were many tries as well, but what they found was not paid for.
        done.add(0, Tested("old", ForwardOutcome.BETTER, null, 0))
        assertEquals(ErrorBudget.level(4, listOf(3)), ledger.level("b")!!, 0.0)
        assertNull("nothing is tested when a record cannot be read", ErrorLedger({ done }, { null }).level("b"))
    }

    @Test fun aSavedTestCannotBeChangedOrLostUnnoticed() {
        val dir = tmp.newFolder()
        val store = forwardTests(dir)
        val t = ForwardTest(strategyId = "s", versionId = "s@1", opponentId = "", look = 1, datasetId = "d", fingerprint = "f", fromMs = 1, toMs = 2, bars = 2, rMultiples = listOf(1.0), regimes = emptyMap(),
            returnPct = 1.0, opponentPct = 0.0, holdPct = 0.0, mean = 0.5, low = 0.0, high = 1.0, difference = 0.5, differenceLow = 0.0, differenceHigh = 1.0, outcome = ForwardOutcome.UNDECIDED, reason = "", paper = PaperRun(1, 1.0, 0.0, 0, true, ""), atMs = 1).let(store::add)!!
        assertNull("written once", store.add(t))
        assertEquals(listOf(t), forwardTests(dir).all())
        val file = File(dir, "${t.id}.json")
        file.writeText(file.readText().replace("UNDECIDED", "BETTER"))
        assertNull(forwardTests(dir).all())
    }

    private companion object {
        const val BARS = 75_000
        const val LEVELS = "Research Gold M5 and discover why support levels break or reverse."
    }
}
