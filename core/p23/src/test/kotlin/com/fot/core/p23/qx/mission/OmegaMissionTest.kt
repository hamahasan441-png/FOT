package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.live.ResearchEvents
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.engine.IdeaStatus
import com.fot.core.p23.omega.research.MarketResearch
import com.fot.core.p23.omega.research.ResearchDirector
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.strategy.model.MarketDataNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OmegaMissionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val step = TestPhone.step
    private fun phone() = TestPhone(tmp.newFolder())
    private fun describe(m: ResearchMission) = "${m.state} ${m.message}\n${m.report}"
    private fun at(bar: Int) = TestPhone.start + bar * step
    private fun TestPhone.form(id: String, from: Int, to: Int, idea: String = "", budget: MissionBudget = MissionBudget(maxCandidates = 2, searchTrials = 0)) =
        runner.create(MissionForm(id, at(from), at(to), idea, budget)).let { it as? MissionRunner.Created.Saved ?: throw AssertionError("$it") }.mission

    @Test fun aRequestedStudySeedsTheExistingSearchOnceAndStaysInsideItsBudget() {
        val phone = phone()
        val id = phone.import(12_000, pull = 0.01, seed = 1)
        val mission = phone.form(id, 0, 12_000, "Strategy search school1_path school1_path school1_tail", MissionBudget(maxCandidates = 1, searchTrials = 40))
        val m = phone.run(mission.id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertTrue("school.v1.path" in m.baseline!!.code)
        val trials = phone.runner.searched(m.id).first().trials
        assertTrue(trials.size <= 40)
        assertEquals("tick counts are not traded volume", 2, trials.count { it.origin == "school.v1.path" })
        assertEquals(4, trials.count { it.origin == "school.v1.tail" })
        assertEquals(trials.size, trials.distinctBy { it.dna.key() }.size)
    }

    @Test fun secondaryFailuresBlockRetriesOnTheSameBars() {
        val cost = MissionCritique(FailureCause.COSTS, "")
        assertTrue(cost.permitsRefinement)
        assertTrue(cost.copy(also = listOf(FailureCause.LATE)).permitsRefinement)
        for (cause in FailureCause.entries.filterNot { it.canChange }) {
            assertFalse(cost.copy(cause = cause).permitsRefinement)
            assertFalse(cost.copy(also = listOf(cause)).permitsRefinement)
        }
    }

    @Test fun theSecondSearchCannotExceedTheCombinedLimit() {
        for (limit in listOf(0, 40, 60, 80, 160, 400, 1000, 2000)) {
            val budget = MissionBudget(searchTrials = limit)
            for (spent in 0..limit) {
                val left = budget.refinementTrials(spent)
                assertTrue(left == 0 || left >= 40)
                assertTrue(spent + left <= limit)
            }
            assertEquals(0, budget.refinementTrials(limit + 1))
            assertTrue(budget.discoveryTrials <= limit)
        }
        assertEquals(120, MissionBudget(searchTrials = 160).discoveryTrials)
        assertEquals(160, MissionBudget(searchTrials = 160, maxCandidates = 1).discoveryTrials)
    }

    @Test fun theSearchOfAMissionFindsARealEffectAndEveryTrialCounts() {
        val phone = phone()
        val id = phone.import(24_000, pull = 0.01, seed = 1)
        val m = phone.run(phone.create(SEARCH, MissionBudget(maxCandidates = 4, searchTrials = 80)).id)
        println(m.report.take(6_000))
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertEquals(MissionStep.entries, m.log.map { it.step })
        assertEquals(listOf(MissionTopic.STRATEGIES), m.goal.topics)
        assertTrue(m.searches.sumOf { it.trials } <= m.budget.searchTrials)
        val s = m.searches.first()
        val tried = phone.runner.searched(m.id).first()
        assertEquals(s.trials, tried.trials.size)
        assertTrue(describe(m), s.trials in 40..80 && s.held > 0)
        val built = m.candidates.filter { it.origin == "Strategy search" }
        assertTrue(describe(m), built.isNotEmpty() && built.all { it.draft.recipe.family == QxRecipeFamily.DNA && it.draft.comparedSignals == s.trials && it.state == CandidateState.TESTED })
        assertTrue("the entries of a real effect beat chance: ${describe(m)}", built.any { it.passed("RANDOM_ENTRY") || it.verdict == "ACCEPTED" })
        val counted = phone.trials.count(QxRecipeCompiler.strategyId(QxRecipeFamily.DNA), QxResearchBridge.hypothesisId(id, QxRecipeFamily.DNA), TrialMarket("XAUUSD", "5M", m.data!!.fromMs, m.data!!.developmentToMs))
        assertTrue("${counted.trials} of ${s.trials}", counted.verified && counted.trials >= tried.trials.count { it.score != null })
        // The later part of the development bars was read for a few of them only.
        assertTrue(tried.trials.count { it.later != null } in 1..12)
        assertEquals("the same mission is the same research", m.candidates.map { listOf(it.draft.recipe, it.verdict, it.trades, it.expectancyR) },
            phone().let { p -> p.import(24_000, pull = 0.01, seed = 1); p.run(p.create(SEARCH, MissionBudget(maxCandidates = 4, searchTrials = 80)).id) }.candidates.map { listOf(it.draft.recipe, it.verdict, it.trades, it.expectancyR) })
    }

    /** Gold alone says little here. Only the market beside it shows when its price will come back. */
    @Test fun aMissionTestsRulesThatCompareTwoMarkets() {
        val phone = phone()
        val (gold, silver, both) = phone.importPair(24_000, pull = 0.004, seed = 3)
        val m = phone.run(phone.form(both, 0, 24_000, budget = MissionBudget(maxCandidates = 4, searchTrials = 80)).id)
        println(m.report.take(5_000))
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertEquals("XAGUSD", m.data!!.other)
        assertTrue(describe(m), m.log.any { "with XAGUSD beside it" in it.summary })
        val tried = phone.runner.searched(m.id).first().trials
        assertTrue(tried.any { t -> t.dna.trigger.kind == GeneKind.SMT_SPLIT })
        val comparing = m.candidates.filter { c -> c.draft.recipe.reads.any { it.ofOther } }
        assertTrue("a rule that compares both is chosen: ${describe(m)}", comparing.any { it.state == CandidateState.TESTED })
        assertTrue("and does better than entries by chance: ${describe(m)}", comparing.any { it.passed("RANDOM_ENTRY") || it.verdict == "ACCEPTED" })
        assertTrue(comparing.all { MarketDataNeed.OTHER_MARKET in QxRecipeCompiler.compile(it.draft, m.data.assetClass, 1L).requiredMarketData })

        // Every dataset with these bars keeps back what the mission kept back, and both markets count as read.
        assertEquals(1, listOf(both, gold, silver).map { phone.plans.developmentLimit(it) }.distinct().size)
        assertTrue(phone.plans.developmentLimit(silver)!! <= at(24_000))
        val seen = SeenData(phone.catalog, phone.memory, phone.plans, phone.missions)
        assertTrue(seen.until("XAUUSD")!! > m.data.developmentToMs)
        assertEquals(seen.until("XAUUSD"), seen.until("XAGUSD"))
        val alone = phone.run(phone.form(silver, 0, 24_000).id)
        assertTrue(alone.data!!.holdoutProblem, alone.data.holdoutProblem.contains("already used") || alone.data.developmentToMs < phone.plans.developmentLimit(both)!!)

        // A dataset that is not chosen by its ID is the plain one.
        val plain = phone().also { it.importPair(9_000, pull = 0.004, seed = 3) }
        assertEquals("", plain.run(plain.create("Research Gold M5 trends", MissionBudget(maxCandidates = 1, searchTrials = 0)).id).data!!.other)
    }

    @Test fun aSearchThatIsStoppedGoesOnWithItsTrials() {
        val budget = MissionBudget(maxCandidates = 1, searchTrials = 60)
        val whole = phone().let { p -> p.import(9_000, 0.004, 5); p.run(p.create(SEARCH, budget).id).also { x -> assertEquals(MissionState.COMPLETE, x.state) } to p }
        val phone = phone()
        phone.import(9_000, 0.004, 5)
        val id = phone.create(SEARCH, budget).id
        var stops = 0
        var inSearch = 0
        var m: ResearchMission
        do {
            // The search looks for a stop between two trials. Every trial is an event, and an event asks for the time. So the
            // stop comes after 1, 2, 4, 8 and more trials, and not after some milliseconds, in which a fast machine is done.
            val token = OptimizationCancellation()
            var left = 1 + (1 shl stops)
            var searching = false
            val events = ResearchEvents(nowMs = { if (searching && --left == 0) token.cancel(); 1L })
            m = ResearchProbe.within(events, id) { phone.open().run(id, token) { if (it.nextStep == MissionStep.SEARCH) searching = true } }
            if (m.state == MissionState.PAUSED && m.nextStep == MissionStep.SEARCH) inSearch++
            stops++
        } while (m.state == MissionState.PAUSED && stops < 30)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertTrue("stopped $inSearch times inside the search", inSearch >= 3)
        assertEquals(whole.second.runner.searched(whole.first.id).map { it.trials to it.end }, phone.runner.searched(id).map { it.trials to it.end })
        assertEquals(whole.first.candidates.map { listOf(it.draft.recipe, it.verdict, it.trades) }, m.candidates.map { listOf(it.draft.recipe, it.verdict, it.trades) })
    }

    @Test fun theChosenHoldoutSurvivesAProcessRestartAndPrecedesEveryStudy() {
        val phone = phone()
        val dataset = phone.import(12_000, 0.003, 7)
        val f = MissionForm(dataset, at(0), at(10_000), budget = MissionBudget(holdoutPercent = 30))
        val id = (phone.runner.create(f) as MissionRunner.Created.Saved).mission.id
        val stop = OptimizationCancellation()
        val m = phone.run(id, stop) { if (it.nextStep == MissionStep.BEHAVIOUR) stop.cancel() }
        assertEquals(MissionState.PAUSED, m.state)
        val next = phone.open().missions.load(id)!!
        assertEquals(30, next.budget.holdoutPercent)
        val d = next.data!!
        assertTrue(d.holdoutFromMs in at(6_998)..at(7_001))
        assertTrue(d.developmentToMs < d.holdoutFromMs)
        assertEquals(d.holdoutFromMs, phone.missions.developmentLimit(dataset))
        assertEquals(20, MissionBudget().holdoutPercent)
        assertNotNull(MissionBudget(holdoutPercent = 0).problem())
        assertNotNull(MissionBudget(holdoutPercent = 51).problem())
    }

    @Test fun onlyTheChosenDaysAreRead() {
        val phone = phone()
        val id = phone.import(20_000, 0.003, 7)
        val m = phone.run(phone.form(id, 4_000, 14_000, "Discover why support levels break or reverse and find formulas and patterns").id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        val d = m.data!!
        assertTrue(d.fromMs >= at(4_000) && d.lastMs <= at(14_000) && d.holdoutFromMs in at(11_900)..at(12_100))
        assertEquals(8_000.0, d.developmentBars.toDouble(), 2.0)
        assertTrue(describe(m), m.evidence.flatMap { it.drawings }.isNotEmpty())
        for (x in m.evidence.flatMap { it.drawings }) assertTrue(x.anchors.all { it.timeMs in at(4_000)..at(12_000) } && x.seenUntilMs <= d.holdoutFromMs)
        assertTrue(phone.plans.all()!!.all { it.request.selection.fromMs!! >= at(4_000) && it.request.selection.toMs!! < d.holdoutFromMs })
        // The bars after the chosen days are free again, and what was read is known.
        assertEquals(Long.MAX_VALUE, phone.missions.developmentLimit(id))
        val again = phone.run(phone.form(id, 4_000, 11_000).id)
        assertTrue(again.data!!.holdoutProblem, again.data!!.holdoutProblem.contains("already used"))
    }

    @Test fun whileItRunsTheEndOfTheChosenDaysIsReserved() {
        val phone = phone()
        val id = phone.import(12_000, 0.0, 7)
        val form = phone.form(id, 0, 8_000)
        val token = OptimizationCancellation()
        val m = phone.run(form.id, token) { if (it.nextStep == MissionStep.BEHAVIOUR) token.cancel() }
        assertEquals(MissionState.PAUSED, m.state)
        assertEquals(m.data!!.holdoutFromMs, phone.missions.developmentLimit(id))
        phone.runner.cancel(form.id)
        assertEquals(Long.MAX_VALUE, phone.missions.developmentLimit(id))
    }

    @Test fun theFormRefusesWhatCannotWork() {
        val phone = phone()
        val id = phone.import(6_000, 0.0, 1)
        fun refused(f: MissionForm) = (phone.runner.create(f) as MissionRunner.Created.Refused).reason
        assertTrue(refused(MissionForm("none", at(0), at(5_000))).contains("Choose the data"))
        assertTrue(refused(MissionForm(id, at(5_000), at(10))).contains("before the last"))
        assertTrue(refused(MissionForm(id, at(9_000), at(20_000))).contains("none of the chosen days"))
        assertTrue(refused(MissionForm(id, at(0), at(5_000), "Bitcoin support levels")).contains("holds XAUUSD"))
        assertTrue(refused(MissionForm(id, at(0), at(5_000), "Gold H1 support levels")).contains("1H"))
        assertTrue(refused(MissionForm(id, at(0), at(5_000), budget = MissionBudget(searchTrials = 5))).contains("strategies for the search"))
        assertTrue(refused(MissionForm(id, at(0), at(5_000), budget = MissionBudget(maxStorageMb = 1))).contains("storage"))
        assertTrue(refused(MissionForm(id, at(0), at(5_000), budget = MissionBudget(aiProposals = 1))).contains("model"))
        assertTrue(phone.missions.all()!!.isEmpty())
        // Days that the data does not have are a question and no silent cut.
        val m = phone.run((phone.runner.create(MissionForm(id, at(0), at(9_000), budget = MissionBudget(maxCandidates = 1, searchTrials = 0))) as MissionRunner.Created.Saved).mission.id)
        assertEquals(MissionState.NEEDS_ANSWER, m.state)
        assertTrue(m.message, m.message.contains("not all of the chosen days"))
        phone.runner.answer(m.id, acceptShorter = true)
        assertEquals(MissionState.COMPLETE, phone.run(m.id).state)
    }

    @Test fun theBaselineIsFrozenBeforeTheFirstStudyAndCannotChange() {
        val phone = phone()
        phone.import(6_000, 0.003, 5)
        val token = OptimizationCancellation()
        val id = phone.create(LEVELS).id
        val m = phone.run(id, token) { if (it.nextStep == MissionStep.BEHAVIOUR) token.cancel() }
        val b = m.baseline!!
        assertTrue(b.intact && m.evidence.isEmpty() && m.candidates.isEmpty())
        assertEquals(listOf("No trade", "Holding", MissionBaseline.SIMPLE), b.benchmarks.map { it.name })
        assertTrue(b.benchmarks[2].trades > 10 && b.benchmarks[2].netReturnPct != null)
        val c = phone.catalog.records(b.datasetId, b.fromMs, b.toMs)!!
        val hold = (c.value(c.size - 1, 3)!! / c.value(0, 0)!! - 1) * 100
        assertEquals("holding pays the costs of two orders", hold, b.benchmarks[1].netReturnPct!!, 0.5)
        assertTrue(b.benchmarks[1].netReturnPct!! < hold)
        assertEquals(b.fingerprint, m.data!!.fingerprint)
        phone.missions.save(m.copy(baseline = b.copy(benchmarks = b.benchmarks.map { it.copy(netReturnPct = -50.0) })))
        val end = phone.run(id)
        assertEquals(MissionState.FAILED, end.state)
        assertEquals(MissionEnding.BLOCKED, end.ending)
        assertTrue(end.message, end.message.contains("baseline"))
        assertNull(end.holdout)
        phone.missions.save(end.copy(baseline = b))
        val done = phone.run(id)
        assertEquals(b, done.baseline)
        assertTrue(done.report, done.report.contains("## Baseline") && b.hash in done.report)
    }

    @Test fun everyFailedRuleHasAReasonAndALesson() {
        val phone = phone()
        phone.import(9_000, pull = 0.0, seed = 3)
        val m = phone.run(phone.create("Gold M5: find any rule that works", MissionBudget(maxCandidates = 6, searchTrials = 60)).id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertTrue(describe(m), m.accepted.isEmpty())
        val failed = m.candidates.filter { it.state == CandidateState.TESTED }
        assertTrue(failed.isNotEmpty() && failed.all { it.critique != null })
        assertTrue("a rule without an effect is not changed", m.candidates.none { it.refines != null && !m.candidates.first { x -> x.number == it.refines }.passed("RANDOM_ENTRY") && it.origin.startsWith("Second try") })
        val kept = phone.memory.all().filter { it.runId == "mission:${m.id}" && it.strategyVersion.startsWith("failure:") }
        assertEquals(failed.map { it.planId }.toSet().size, kept.size)
        assertTrue(kept.all { "Test it again only when" in it.statement && it.category in setOf(ResearchMemoryCategory.REJECTED_HYPOTHESIS, ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT) })
        assertTrue(m.ending == MissionEnding.COMPLETE || m.ending == MissionEnding.INCONCLUSIVE)
        assertEquals(m.ending == MissionEnding.COMPLETE, failed.all { it.verdict == "REJECTED" })

        val graph = HypothesisGraph.of(m, phone.runner.searched(m.id))
        val ids = graph.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(HypothesisGraph.ROOT, ids.first())
        assertTrue("every claim but the first comes from an earlier one", graph.drop(1).withIndex().all { (i, h) -> h.parents.isNotEmpty() && h.parents.all { it in ids } && h.id !in h.parents })
        assertTrue(graph.all { it.falsification.isNotEmpty() && it.claim.isNotEmpty() && it.rationale.isNotEmpty() && it.split.isNotEmpty() })
        assertTrue(graph.filter { it.id.startsWith("rule-") && it.status == HypothesisStatus.REFUTED }.all { it.failures.isNotEmpty() })
        assertFalse(graph.any { it.status == HypothesisStatus.CONFIRMED })

        // The four research engines of the chart read the same records.
        val known = MarketResearch.of(phone.missions.all()!!, phone.runner::searched, phone.trials, "XAUUSD", Timeframe.M5.label)!!
        assertNull("another bar size is another question", MarketResearch.of(phone.missions.all()!!, phone.runner::searched, phone.trials, "XAUUSD", Timeframe.H1.label))
        assertNull(MarketResearch.of(phone.missions.all()!!, phone.runner::searched, phone.trials, "BTCUSDT", Timeframe.M5.label))
        assertTrue("${known.trials} tries", known.trials >= m.searches.sumOf { it.trials } * 9 / 10)
        assertEquals("a formula that failed is counted too", true, known.formulasTried > known.formulas.size)
        assertEquals(failed.map { it.draft.recipe.summary() }.toSet(), known.lessons.map { it.claim }.toSet())
        assertTrue(known.lessons.all { it.reason.isNotEmpty() && it.again.isNotEmpty() && "XAUUSD ${Timeframe.M5.label}" in it.context })
        assertTrue(known.variants.isNotEmpty() && known.variants.any { it.onFront })
        assertTrue(known.ideas.all { it.value in 0.0..1.0 } && known.ideas.count { it.status == IdeaStatus.REFUTED } >= failed.count { it.verdict == "REJECTED" })
        assertTrue("what is known now was not known before", known.asOfMs <= m.log.last().atMs)
    }

    @Test fun aSecondSearchBeginsWithWhatTheFirstOneLearned() {
        val phone = phone()
        phone.import(9_000, 0.004, 5)
        val budget = MissionBudget(maxCandidates = 1, searchTrials = 60)
        val first = phone.run(phone.create(SEARCH, budget).id)
        assertEquals("nothing was known before the first one", emptyList<Any>(), phone.runner.searched(first.id).first().prior)
        val second = phone.run(phone.create(SEARCH, budget).id)
        assertEquals(describe(second), MissionState.COMPLETE, second.state)
        assertEquals(ResearchDirector.methods(listOf(first)), phone.runner.searched(second.id).first().prior)
        assertTrue(second.log.first { it.step == MissionStep.SEARCH }.facts.first(), second.log.first { it.step == MissionStep.SEARCH }.facts.first().startsWith("Earlier searches gave the first order of the methods"))
    }

    @Test fun theLimitsOfTimeAndStorageEndTheWorkAndNotTheReport() {
        var now = TestPhone.NOW
        var stored = 0L
        val phone = TestPhone(tmp.newFolder(), { stored }, { now })
        phone.import(9_000, 0.003, 5)
        val m = phone.run(phone.create(SEARCH, MissionBudget(maxCandidates = 4, searchTrials = 200, maxMinutes = 10)).id) { if (it.nextStep == MissionStep.SEARCH) now += 6 * 60_000L }
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertEquals(SearchEnd.TIME, m.searches.first().end)
        assertNotNull(m.report)
        val full = phone.run(phone.create("Gold M5 trend rules and reversion", MissionBudget(maxCandidates = 3, maxStorageMb = 10)).id) { if (it.nextStep == MissionStep.TEST) stored = 11_000_000L }
        assertEquals(describe(full), MissionState.COMPLETE, full.state)
        assertTrue(describe(full), full.candidates.isNotEmpty() && full.candidates.all { it.state == CandidateState.NOT_TESTED && "storage" in it.note })
        assertEquals(MissionEnding.INCONCLUSIVE, full.ending)
    }

    @Test fun theFirstReasonOfAFailureIsTheMostBasicOne() {
        val base = MissionCandidate(1, "x", TestCandidates.draft(), state = CandidateState.TESTED, verdict = "REJECTED", trades = 200)
        fun of(vararg failed: String, verdict: String = "REJECTED", trades: Int = 200) = MissionCritique.of(base.copy(verdict = verdict, trades = trades, checks = MissionRunner.CHECKS.keys.map { MissionCheck(it, if (it in failed) "FAIL" else "PASS", null, "reason of $it") }))!!
        assertEquals(FailureCause.UNSAFE, of("DEFLATED_SHARPE", "LOOK_AHEAD", "COST_STRESS").cause)
        assertEquals(FailureCause.NO_EDGE, of("COST_STRESS", "RANDOM_ENTRY", "PARAMETER_STABILITY").cause)
        assertEquals(listOf(FailureCause.UNSTABLE, FailureCause.LUCK), of("COST_STRESS", "PARAMETER_STABILITY", "DEFLATED_SHARPE", "PBO").also { assertEquals(FailureCause.COSTS, it.cause) }.also)
        assertEquals(FailureCause.FEW_TRADES, of("RANDOM_ENTRY", verdict = "INCONCLUSIVE", trades = 9).cause)
        assertEquals("costs count before a late order", FailureCause.COSTS, of("LATENCY_STRESS", "COST_STRESS").cause)
        assertEquals(FailureCause.LATE, of("LATENCY_STRESS", "MISSING_DATA").cause)
        assertEquals("bars that are missing show the same as other numbers", listOf(FailureCause.UNSTABLE), of("LATENCY_STRESS", "MISSING_DATA", "PARAMETER_STABILITY").also)
        assertEquals("reason of PBO", of("PBO").detail)
        assertNull(MissionCritique.of(base.copy(verdict = "ACCEPTED")))
        assertNull(MissionCritique.of(base.copy(state = CandidateState.WAITING, verdict = "")))
        assertEquals(FailureCause.NOT_TESTED, MissionCritique.of(base.copy(state = CandidateState.NOT_VALID, verdict = "", note = "why"))!!.cause)
        assertTrue(FailureCause.entries.filter { it.canChange }.none { it == FailureCause.NO_EDGE || it == FailureCause.LUCK || it == FailureCause.TOO_SMALL_TO_SEE })
        // The same failed check says no with many trades, and nothing while an edge is still possible.
        fun chance(possible: Double) = MissionCritique.of(base.copy(verdict = "INCONCLUSIVE", checks = listOf(MissionCheck("RANDOM_ENTRY", "FAIL", null, "Not better.")), sight = "Up to $possible R.", possibleEdgeR = possible))!!
        assertEquals(FailureCause.NO_EDGE to "Not better. Up to 0.04 R.", chance(0.04).let { it.cause to it.detail })
        assertEquals(FailureCause.TOO_SMALL_TO_SEE to "Not better. Up to 0.3 R.", chance(0.3).let { it.cause to it.detail })
        assertFalse(chance(0.3).permitsRefinement)
    }

    private companion object {
        const val SEARCH = "Gold M5: search for strategies and evolve them"
        const val LEVELS = "Research Gold M5 and discover why support levels break or reverse."
    }
}

internal object TestCandidates {
    fun draft() = com.fot.core.p23.qx.QxAiDraft("d", "XAUUSD", com.fot.core.model.Timeframe.M5, "local/test", "audit", com.fot.core.p23.qx.QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 20, 50, 14, 50, 1.5, 2.0,
        "A made hypothesis that is long enough for the check of the text.", "It is only chance, nothing more."))
}
