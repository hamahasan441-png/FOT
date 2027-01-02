package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.charts.drawing.DrawingValidator
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FormulaValues
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.factory.ArtifactState
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.chat.ChatAnswers
import com.fot.core.p23.qx.chat.ChatLanguage
import com.fot.core.p23.v4.OptimizationCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MissionRunnerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val step = TestPhone.step

    private fun phone() = TestPhone(tmp.newFolder())
    private fun describe(m: ResearchMission) = "${m.state} ${m.message}\n${m.report}"

    @Test fun theReportAndFinalTestUseTheSameRuleAndAnOpenedTestCannotSwitchRules() {
        val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 20, 50, 14, 50, 1.5, 2.0, "Trend", "Late entry")
        val draft = QxAiDraft("dataset", "BTCUSD", Timeframe.H1, "local", "test", recipe)
        fun rule(n: Int, floor: Double?, verdict: String = "ACCEPTED") =
            MissionCandidate(n, "Test", draft, state = CandidateState.TESTED, verdict = verdict,
                checks = listOf(MissionCheck("BLOCK_BOOTSTRAP", "PASS", floor, "")))
        val m = ResearchMission("test", 0L, ResearchGoal.parse("Deep research BTC/USD"), MissionBudget(),
            state = MissionState.COMPLETE, candidates = listOf(rule(1, null), rule(3, 0.6), rule(2, 0.6), rule(4, 0.8, "REJECTED")))
        assertEquals(2, m.selectedRule?.number)
        assertTrue(MissionReport.conclusion(m).startsWith("Rule 2 "))
        assertNull(m.confirmedRule)
        val use = HoldoutUse(3, "BTCUSD", 1L, 2L)
        assertEquals(3, m.copy(holdout = use).selectedRule?.number)
        for (outcome in HoldoutOutcome.entries.filter { it != HoldoutOutcome.CONFIRMED })
            assertNull(m.copy(holdout = use.copy(outcome = outcome)).confirmedRule)
        val confirmed = m.copy(holdout = use.copy(outcome = HoldoutOutcome.CONFIRMED, trades = 42, netReturnPct = 3.25))
        assertEquals(3, confirmed.confirmedRule?.number)
        assertNull(confirmed.copy(state = MissionState.CANCELLED).confirmedRule)
        assertNull(confirmed.copy(candidates = emptyList()).selectedRule)
        val status = ChatAnswers(ChatLanguage.KURDISH).mission(confirmed, false).text
        assertTrue(status, "یاسای 3" in status && "42" in status && "+3.25 %" in status)
    }

    @Test fun fiveYearsOfHourlyTestBarsRunFromSoraniInstructionThroughTheFinalReport() {
        val phone = phone()
        val bars = 5 * 365 * 24
        val dataset = phone.import(bars + 24, 0.01, 1, name = "BTCUSD", timeframe = Timeframe.H1, asset = AssetClass.CRYPTO)
        val mission = phone.create("توێژینەوەی قووڵ لەسەر BTC/USD بۆ پێنج ساڵ", MissionBudget(maxCandidates = 2, searchTrials = 80))
        val done = phone.run(mission.id)
        assertEquals(describe(done), MissionState.COMPLETE, done.state)
        val data = requireNotNull(done.data)
        assertEquals(dataset, data.datasetId)
        assertEquals(bars, data.developmentBars + data.holdoutBars)
        assertTrue(data.developmentToMs < data.holdoutFromMs)
        assertEquals(MissionTopic.entries, done.goal.topics)
        assertTrue(done.searches.any { it.trials > 0 })
        assertEquals(MissionStep.entries, done.log.map { it.step })
        assertTrue(done.report.isNotBlank())
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun deepResearchRequiresApprovalForEvenASmallShortfall() {
        val phone = phone()
        phone.import(19 * 288, 0.0, 3)
        val id = phone.create("Deep research gold M5 for 20 days").id
        val short = phone.run(id)
        assertEquals(describe(short), MissionState.NEEDS_ANSWER, short.state)
        assertTrue(short.message, "19 of 20 days" in short.message)
        assertNull(short.data)
        assertNull(short.holdout)
    }

    @Test fun aRealEffectIsFoundTestedAndConfirmedOnUntouchedBars() {
        val phone = phone()
        phone.import(75_000, pull = 0.01, seed = 1)
        val m = phone.run(phone.create(LEVELS).id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertEquals(MissionStep.entries, m.log.map { it.step })
        assertEquals(describe(m), "ACCEPTED", m.candidates.first().verdict)
        assertEquals(describe(m), HoldoutOutcome.CONFIRMED, m.holdout!!.outcome)
        assertEquals("the development ends before the untouched bars", true, m.data!!.developmentToMs < m.holdout!!.fromMs)
        assertEquals(15_000.0, m.data!!.holdoutBars.toDouble(), 2.0)
        val planId = m.candidates.first().planId!!
        val frozen = phone.plans.restore(planId) as com.fot.core.p23.qx.QxPlanResult.Ready
        val replay = phone.bridge.replay(frozen.prepared, m.candidates.first().experimentId?.let(phone.experiments::find), true) { false }
        val run = (replay as com.fot.core.p23.qx.QxReplayResult.Ready).replay
        assertTrue(run.windows.any { it.counted })
        for (w in run.windows) {
            if (!w.counted) assertTrue(w.replayBars.isEmpty())
            else {
                assertEquals(w.barTimesMs.toList(), w.replayBars.map { it.openTimeEpochMs })
                assertTrue(w.replayBars.all { it.openTimeEpochMs < m.data!!.holdoutFromMs })
            }
        }
        val last = m.log.single { it.step == MissionStep.HOLDOUT }.facts
        assertTrue(describe(m), "The test of rule 1 was repeated and gave the same trades." in last)
        val parts = last.filter { it.startsWith("What a part of rule 1 adds. ") }
        assertTrue(describe(m), parts.any { " Exit: " in it } && parts.any { " Target: " in it } && parts.all { " trades with it, " in it })
        assertTrue(phone.memory.all().any { it.runId == "mission:${m.id}" && it.category == ResearchMemoryCategory.VERIFIED_FINDING })
        assertEquals(m.reportHash, MissionReport.of(m.copy(log = m.log.dropLast(1))).second)
        assertEquals(MissionEnding.COMPLETE, m.ending)
        assertTrue(m.report.contains("- End: ${MissionEnding.COMPLETE.label.lowercase()}"))

        // Simulate process death after the verdict was saved and before the log entry.
        val beforeLog = m.copy(state = MissionState.RUNNING, log = m.log.takeWhile { it.step != MissionStep.HOLDOUT })
        phone.missions.save(beforeLog)
        val recovered = phone.open().run(m.id)
        assertEquals(m.holdout, recovered.holdout)
        assertTrue(recovered.log.single { it.step == MissionStep.HOLDOUT }.facts.any { it.contains("without opening") })

        // The bars are used up: a second mission on the same data must not confirm anything with them.
        val second = phone.run(phone.create(LEVELS).id)
        assertEquals(MissionState.COMPLETE, second.state)
        assertNull(second.holdout)
        assertTrue(second.data!!.holdoutProblem, second.data!!.holdoutProblem.contains("already used"))
        assertEquals("the same rule on the same bars is the same experiment", m.candidates.first().planId, second.candidates.first().planId)
        assertEquals(1, phone.plans.ids().size)
    }

    @Test fun pricesWithoutMemoryLeaveTheLastBarsUntouched() {
        val phone = phone()
        val id = phone.import(9_000, pull = 0.0, seed = 3)
        val m = phone.run(phone.create("Gold M5: find any rule that works", MissionBudget(maxCandidates = 6)).id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertTrue(describe(m), m.accepted.isEmpty())
        assertNull(m.holdout)
        assertTrue(m.candidates.count { it.state == CandidateState.TESTED } in 3..6)
        assertTrue(m.candidates.filter { it.state == CandidateState.TESTED }.all { it.why.isNotEmpty() })
        assertTrue(MissionReport.conclusion(m), MissionReport.conclusion(m).startsWith("No rule passed"))
        assertTrue(phone.memory.all().any { it.runId == "mission:${m.id}" && it.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS })
        assertEquals(m.data!!.holdoutFromMs, phone.plans.developmentLimit(id))
        // Other research on this phone stops before the reserved bars too.
        val other = QxLevelResearch(phone.catalog, null, phone.plans::developmentLimit).run(id) as QxLevelResearch.Result.Done
        assertTrue(other.series.candles.last().openTimeEpochMs + step <= m.data!!.holdoutFromMs)
    }

    @Test fun aStoppedMissionGoesOnAfterARestartWithTheSameResult() {
        val whole = phone().let { p -> p.import(6_000, 0.003, 5); p.run(p.create(LEVELS, MissionBudget(maxCandidates = 2)).id) }
        val phone = phone()
        phone.import(6_000, 0.003, 5)
        val id = phone.create(LEVELS, MissionBudget(maxCandidates = 2)).id
        var stops = 0
        var m: ResearchMission
        do {
            // A new process stops after one more step, until nothing is left.
            val next = phone.open()
            val token = OptimizationCancellation()
            val before = next.missions.load(id)!!.log.size
            m = next.run(id, token) { if (it.log.size > before && it.log.size < MissionStep.entries.size) token.cancel() }
            stops++
        } while (m.state == MissionState.PAUSED && stops < 50)
        assertEquals(MissionState.COMPLETE, m.state)
        assertEquals(MissionStep.entries.size, stops)
        fun facts(x: ResearchMission) = x.candidates.map { listOf(it.draft.recipe, it.state, it.verdict, it.trades, it.expectancyR, it.netReturnPct) }
        assertEquals(facts(whole), facts(m))
        assertEquals(whole.log.map { it.summary }, m.log.map { it.summary })
    }

    /** The request of the specification, on made prices with a cause that is known. */
    @Test fun theWholeRequestEndsWithARuleAnIndicatorAndEvidenceForTheChart() {
        val phone = phone()
        phone.import(75_000, pull = 0.01, seed = 1)
        val m = phone.run(phone.create(WHOLE, MissionBudget(maxCandidates = 3)).id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertTrue(m.goal.onChart)
        assertTrue("the trials of every study count, and a real effect is still found: ${describe(m)}", m.accepted.isNotEmpty())
        assertEquals(describe(m), HoldoutOutcome.CONFIRMED, m.holdout!!.outcome)

        val visits = m.evidence.first()
        assertEquals("Visits to levels", visits.title)
        assertEquals(6, visits.drawings.size)
        assertTrue("shapes without a name are evidence too, whether something came after them or not", m.evidence.any { it.shape.size == 24 && it.drawings.isNotEmpty() })
        for (d in m.evidence.flatMap { it.drawings }) {
            assertEquals(emptyList<String>(), DrawingValidator.validate(d))
            assertTrue("no drawing shows anything of the untouched bars", d.seenUntilMs <= m.data!!.holdoutFromMs)
            assertTrue(d.anchors.all { it.timeMs < d.seenUntilMs })
            assertEquals("XAUUSD", d.symbol)
        }
        val made = m.evidence.filter { it.formula.isNotEmpty() }
        assertTrue(describe(m), made.isNotEmpty())
        // The indicator is there after a restart, says where it comes from, and a second research gives it no second name.
        val again = phone.open()
        for (e in made) {
            val a = again.artifacts.find(e.indicator)
            assertTrue("${e.title}: ${e.indicator}", a != null || FactorLibrary.find(e.indicator) != null)
            val said = FactorExpression.parse(e.formula)
            val named = a?.formula?.let(FactorExpression::parse) ?: FactorLibrary.find(e.indicator)!!.expression
            assertTrue("${e.formula} and ${e.indicator} = ${named.canonical}", said.signalFingerprint == named.signalFingerprint || FormulaValues.same(said, named))
            if (a != null) assertTrue(a.purpose, a.purpose.contains("measured on XAUUSD") && a.madeBy == MissionRunner.MADE_BY)
        }
        val names = again.artifacts.all().map { it.id }
        val aside = names.first { it.startsWith("my.level_") }
        assertTrue(again.artifacts.retire(aside))
        val second = again.run(again.create(LEVELS).id)
        assertEquals(names, again.artifacts.all().map { it.id })
        assertTrue("the owner decides what is used", again.artifacts.find(aside)!!.state == ArtifactState.RETIRED && second.log.single { it.step == MissionStep.LEARN }.facts.any { aside in it && "retired" in it })
        val levels = second.evidence.filter { it.formula.isNotEmpty() }
        assertTrue(describe(second), levels.isNotEmpty() && levels.all { x -> x.indicator == made.single { it.title == x.title }.indicator })
        assertEquals("the same places have the same names on the chart", visits.drawings.map { it.id }, second.evidence.first().drawings.map { it.id })
        assertTrue(m.report.contains("## Evidence for the chart") && made.all { "`${it.indicator}`" in m.report })
        assertEquals(m.reportHash, MissionReport.of(m.copy(log = m.log.dropLast(1))).second)
    }

    @Test fun pricesWithoutACauseGiveNoIndicatorAndSaySo() {
        val phone = phone()
        phone.import(9_000, pull = 0.0, seed = 3)
        val m = phone.run(phone.create("Gold M5: identify unknown patterns and create a new indicator").id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertEquals(listOf(MissionTopic.FACTORS, MissionTopic.PATTERNS), m.goal.topics)
        assertTrue(describe(m), m.evidence.none { it.formula.isNotEmpty() } && phone.artifacts.all().isEmpty())
        assertTrue(describe(m), m.log.single { it.step == MissionStep.LEARN }.facts.any { it.startsWith("No formula held") })
        assertTrue("a pattern that told nothing is knowledge too", phone.memory.all().any { it.strategyVersion == "pattern:unnamed" && it.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS })
    }

    @Test fun aMissionThatIsStoppedInTheMiddleOfAStudyCountsItOnce() {
        val text = "Gold M5: identify unknown patterns"
        val whole = phone().also { it.import(20_000, 0.0, 5) }
        val expected = whole.run(whole.create(text).id)
        val phone = phone()
        phone.import(20_000, 0.0, 5)
        val id = phone.create(text).id
        var m: ResearchMission
        var stops = 0
        do {
            val token = OptimizationCancellation()
            // It stops wherever it is then, also inside a study.
            val stop = Thread { Thread.sleep(40L * (stops + 1)); token.cancel() }
            m = phone.open().run(id, token) { if (it.nextStep == MissionStep.STUDY && stop.state == Thread.State.NEW) stop.start() }
            stops++
        } while (m.state == MissionState.PAUSED && stops < 200)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertTrue("it was stopped at least once", stops > 1)
        assertEquals(expected.evidence, m.evidence)
        assertEquals(expected.log.map { it.facts }, m.log.map { it.facts })
        fun counted(p: TestPhone) = p.trials.count(TrialRegistry.ANY, "patterns", TrialMarket("XAUUSD", "5M", TestPhone.start, TestPhone.start + 20_000 * step)).trials
        assertTrue(counted(whole) > 100)
        assertEquals(counted(whole), counted(phone))
        fun kept(p: TestPhone) = p.open().memory.all().map { it.runId to it.statement }.filter { "-study:" in it.first }
        assertEquals("the study without a name and the one with names", 2, kept(whole).map { it.first }.toSet().size)
        assertEquals(kept(whole), kept(phone))
    }

    @Test fun aMissionOfAnEarlierVersionStaysReadable() {
        val phone = phone()
        phone.import(6_000, 0.003, 5)
        val m = phone.run(phone.create(LEVELS).id)
        assertTrue(m.evidence.isNotEmpty())
        // What an earlier version wrote: the same file without the fields that came later.
        fun cut(x: JsonElement): JsonElement = when (x) {
            is JsonObject -> JsonObject((x - setOf("evidence", "viewBefore", "onChart")).mapValues { cut(it.value) })
            is JsonArray -> JsonArray(x.map(::cut))
            else -> x
        }
        val file = File(phone.dir, "missions/${m.id}.json")
        val now = Json.parseToJsonElement(file.readText()).jsonObject
        val payload = cut(now.getValue("payload"))
        file.writeText(JsonObject(now + mapOf("payload" to payload, "payloadSha256" to JsonPrimitive(Hashing.sha256(payload.toString())))).toString())
        assertFalse("a reason may use the word, but the field is gone", "\"evidence\":" in file.readText())
        assertEquals(m.copy(evidence = emptyList()), phone.open().missions.load(m.id))
        assertEquals("its data stays reserved", m.data!!.holdoutFromMs, phone.open().missions.developmentLimit(m.data!!.datasetId))
    }

    @Test fun missingDataIsNamedAndTheMissionContinuesWhenItIsThere() {
        val phone = phone()
        val id = phone.create(GOAL).id
        val waiting = phone.run(id)
        assertEquals(MissionState.NEEDS_DATA, waiting.state)
        assertTrue(waiting.message, waiting.message.contains("gold 5m with 365 days"))
        phone.import(5_000, 0.0, 1, synthetic = true)
        assertTrue("synthetic data is refused", phone.run(id).message.contains("Synthetic"))
        phone.import(5_000, 0.0, 2)
        val short = phone.run(id)
        assertEquals(MissionState.NEEDS_ANSWER, short.state)
        assertTrue(short.message, short.message.contains("17 of 365 days"))
        assertNull("nothing is reserved yet", short.data)
        phone.runner.answer(id, acceptShorter = true)
        val done = phone.run(id)
        assertEquals(describe(done), MissionState.COMPLETE, done.state)
        assertTrue(done.log.first { it.step == MissionStep.DATA }.facts.any { it.contains("The owner accepted this") })
    }

    @Test fun anOwnerBranchSurvivesTheNextCheckpointWithoutASecondBaseline() {
        val phone = phone()
        phone.import(9_000, pull = 0.0, seed = 3)
        val start = phone.create("Gold M5 trends", MissionBudget(maxCandidates = 3, searchTrials = 0))
        var sent = false
        val done = phone.run(start.id) {
            if (!sent && it.nextStep == MissionStep.STUDY) {
                sent = true
                assertFalse(phone.missions.suggest(it.id, LabSuggestion(LabBranch.AI_TEXT, "not authorized")))
                assertTrue(phone.missions.suggest(it.id, LabSuggestion(LabBranch.SWEEP)))
                assertFalse(phone.missions.suggest(it.id, LabSuggestion(LabBranch.BREAKOUT)))
            }
        }
        assertEquals(describe(done), MissionState.COMPLETE, done.state)
        assertTrue(sent)
        assertEquals(start.goal.text, done.baseline!!.idea)
        assertEquals(LabBranch.SWEEP, phone.open().missions.load(done.id)!!.suggestion!!.kind)
        assertTrue(done.candidates.any { it.origin == "Lab branch" && it.state == CandidateState.TESTED })
        assertTrue(HypothesisGraph.of(done).any { "owner-idea" in it.parents })
        assertEquals(0, done.aiRequests)
        assertFalse(phone.missions.suggest(done.id, LabSuggestion(LabBranch.REVERSION)))
    }

    @Test fun finalProposalSeesDevelopmentChecksWithinTheOriginalBudget() {
        val phone = phone()
        phone.import(9_000, pull = 0.0, seed = 3)
        val mission = phone.create("Gold M5: find any rule that works", MissionBudget(maxCandidates = 6, aiProposals = 2), "vendor/model")
        val done = phone.run(mission.id) {
            if (it.nextStep == MissionStep.STUDY && it.suggestion == null)
                assertTrue(phone.missions.suggest(it.id, LabSuggestion(LabBranch.AI_TEXT, "Wait for a second close")))
        }
        assertEquals(describe(done), MissionState.COMPLETE, done.state)
        assertTrue(phone.asked.last().contains("Wait for a second close"))
        assertFalse(phone.asked.first().contains("Wait for a second close"))
        assertEquals(2, done.aiRequests)
        assertEquals(2, phone.asked.size)
        assertTrue(phone.asked.last().startsWith("Development checks only."))
        assertTrue(phone.asked.last().contains(" trades,"))
        assertTrue(done.candidates.count { it.state == CandidateState.TESTED } <= 6)
        assertNull(done.holdout)
    }

    @Test fun aLostAnswerOfTheModelCountsAndIsNotAskedAgain() {
        val phone = phone()
        phone.import(6_000, 0.0, 7)
        val m = phone.create("Gold M5 support levels", MissionBudget(maxCandidates = 1, aiProposals = 2), "vendor/model")
        phone.answer = { throw OutOfMemoryError("killed") }
        runCatching { phone.run(m.id) }
        assertEquals(1, phone.missions.load(m.id)!!.aiRequests)
        assertEquals(MissionState.RUNNING, phone.missions.load(m.id)!!.state)
        val again = phone.open()
        val done = again.run(m.id)
        assertEquals(describe(done), MissionState.COMPLETE, done.state)
        assertEquals(1, again.asked.size)
        assertEquals(2, done.aiRequests)
        assertTrue("the model gets results of the development data", again.asked.single().contains("expected by chance"))
    }

    @Test fun refusesWhatItCannotKeep() {
        val phone = phone()
        assertTrue(phone.runner.create("short", MissionBudget()) is MissionRunner.Created.Refused)
        assertTrue(phone.runner.create(GOAL, MissionBudget(maxCandidates = 50)) is MissionRunner.Created.Refused)
        assertTrue(phone.runner.create(GOAL, MissionBudget(aiProposals = 1)) is MissionRunner.Created.Refused)
        assertEquals(MissionState.NEEDS_ANSWER, phone.run(phone.create("Find a rule that works").id).state)
        val cancelled = phone.create(GOAL)
        assertEquals(MissionState.CANCELLED, phone.runner.cancel(cancelled.id)!!.state)
        assertEquals(MissionState.CANCELLED, phone.run(cancelled.id).state)
        // A damaged mission may reserve data, so nothing new starts and no data is released.
        val file = File(phone.dir, "missions/${cancelled.id}.json")
        file.writeText(file.readText().replace("Cancelled by the owner.", "Changed"))
        val reopened = phone.open()
        assertNull(reopened.missions.load(cancelled.id))
        assertNull(reopened.plans.developmentLimit("any"))
        assertTrue(reopened.runner.create(GOAL, MissionBudget()) is MissionRunner.Created.Refused)
        assertFalse(reopened.missions.ids().isEmpty())
        assertNotNull(reopened)
    }

    private companion object {
        const val LEVELS = "Research Gold M5 and discover why support levels break or reverse."
        const val WHOLE = "Study XAUUSD M5 data, discover why support levels sometimes break and sometimes reverse, identify unknown patterns, create a new indicator and strategy, validate them, and display the evidence on my chart."
        const val GOAL = "Research one year of Gold M5 data, discover why support levels break or reverse, and develop a robust strategy."
    }
}
