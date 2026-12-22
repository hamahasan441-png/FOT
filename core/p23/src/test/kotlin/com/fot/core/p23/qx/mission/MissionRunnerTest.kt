package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSearchResult
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ResearchProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

class MissionRunnerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val step = 300_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % step

    /** One installation. [open] again reads the same files, as after a restart. */
    private inner class Phone(val dir: File = tmp.newFolder()) {
        val catalog = FileDatasetCatalog(File(dir, "catalog"))
        val missions = MissionStore(File(dir, "missions"))
        val bridge = QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog)))
        val plans = QxFrozenPlanStore(File(dir, "plans"), bridge, missions::developmentLimit)
        val memory = ResearchMemoryStore(File(dir, "memory.json")) { NOW }
        val experiments = ImmutableExperimentStore(File(dir, "experiments.json"))
        val trials = TrialRegistry(File(dir, "trials.jsonl")) { 1L }
        val protocol = ResearchProtocol(experiments, memory, ProtocolRunStore(File(dir, "runs.json")), catalog, KnowledgeLedger(memory) { NOW }, trials = trials)
        var plansRun = 0
        var asked = ArrayList<String>()
        var answer: () -> QxDiscoveryResult = { QxDiscoveryResult.Blocked("no model") }
        val runner = MissionRunner(missions, catalog, bridge, plans, experiments, memory, trials, { KnowledgeSearchResult(emptyList(), 0, emptyMap()) },
            runPlan = { id, token -> plansRun++; bridge.run((plans.restore(id) as QxPlanResult.Ready).prepared, protocol, ProtocolRunOptions(cancellation = token)) },
            propose = { _, _, goal -> asked += goal; answer() }, nowMs = { NOW })

        fun open() = Phone(dir)

        /** Test prices that return to 1000 by the share [pull] of the distance. After [calmFrom] they do not return any more. */
        fun import(bars: Int, pull: Double, seed: Long, calmFrom: Int = bars, synthetic: Boolean = false, name: String = "XAUUSD"): String {
            val random = Random(seed)
            var price = 1_000.0
            val text = StringBuilder("timestamp,open,high,low,close,volume\n")
            for (i in 0 until bars) {
                val open = price
                var high = price
                var low = price
                repeat(12) { price += 0.5 * random.nextGaussian() - (if (i < calmFrom) pull else 0.0) * (price - 1_000.0); high = maxOf(high, price); low = minOf(low, price) }
                text.append("${start + i * step},$open,$high,$low,$price,100\n")
            }
            val request = CsvImportRequest(instrument = name, assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
                volumeSemantics = if (synthetic) DatasetVolumeSemantics.SYNTHETIC else DatasetVolumeSemantics.TICK_COUNT, isSynthetic = synthetic, instrumentType = InstrumentType.CFD)
            return CsvDatasetImporter(catalog).import(text.toString().byteInputStream(), request).let { it as? ImportResult.Success ?: throw AssertionError("$it") }.manifest.datasetId
        }

        fun create(text: String = GOAL, budget: MissionBudget = MissionBudget(maxCandidates = 1), model: String = "") =
            runner.create(text, budget, model).let { it as? MissionRunner.Created.Saved ?: throw AssertionError("$it") }.mission

        fun run(id: String, token: OptimizationCancellation = OptimizationCancellation(), changed: (ResearchMission) -> Unit = {}) = runner.run(id, token, changed)!!
    }

    private fun describe(m: ResearchMission) = "${m.state} ${m.message}\n${m.report}"

    @Test fun aRealEffectIsFoundTestedAndConfirmedOnUntouchedBars() {
        val phone = Phone()
        phone.import(75_000, pull = 0.01, seed = 1)
        val m = phone.run(phone.create(LEVELS).id)
        assertEquals(describe(m), MissionState.COMPLETE, m.state)
        assertEquals(MissionStep.entries, m.log.map { it.step })
        assertEquals(describe(m), "ACCEPTED", m.candidates.first().verdict)
        assertEquals(describe(m), HoldoutOutcome.CONFIRMED, m.holdout!!.outcome)
        assertEquals("the development ends before the untouched bars", true, m.data!!.developmentToMs < m.holdout!!.fromMs)
        assertEquals(15_000.0, m.data!!.holdoutBars.toDouble(), 2.0)
        assertTrue(phone.memory.all().any { it.runId == "mission:${m.id}" && it.category == ResearchMemoryCategory.VERIFIED_FINDING })
        assertEquals(m.reportHash, MissionReport.of(m.copy(log = m.log.dropLast(1))).second)

        // The bars are used up: a second mission on the same data must not confirm anything with them.
        val second = phone.run(phone.create(LEVELS).id)
        assertEquals(MissionState.COMPLETE, second.state)
        assertNull(second.holdout)
        assertTrue(second.data!!.holdoutProblem, second.data!!.holdoutProblem.contains("already used"))
        assertEquals("the same rule on the same bars is the same experiment", m.candidates.first().planId, second.candidates.first().planId)
        assertEquals(1, phone.plans.ids().size)
    }

    @Test fun pricesWithoutMemoryLeaveTheLastBarsUntouched() {
        val phone = Phone()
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
        val whole = Phone().let { p -> p.import(6_000, 0.003, 5); p.run(p.create(LEVELS, MissionBudget(maxCandidates = 2)).id) }
        val phone = Phone()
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

    @Test fun missingDataIsNamedAndTheMissionContinuesWhenItIsThere() {
        val phone = Phone()
        val id = phone.create().id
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

    @Test fun aLostAnswerOfTheModelCountsAndIsNotAskedAgain() {
        val phone = Phone()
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
        val phone = Phone()
        assertTrue(phone.runner.create("short", MissionBudget()) is MissionRunner.Created.Refused)
        assertTrue(phone.runner.create(GOAL, MissionBudget(maxCandidates = 50)) is MissionRunner.Created.Refused)
        assertTrue(phone.runner.create(GOAL, MissionBudget(aiProposals = 1)) is MissionRunner.Created.Refused)
        assertEquals(MissionState.NEEDS_ANSWER, phone.run(phone.create("Find a rule that works").id).state)
        val cancelled = phone.create()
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
        const val NOW = 1_900_000_000_000L
        const val LEVELS = "Research Gold M5 and discover why support levels break or reverse."
        const val GOAL = "Research one year of Gold M5 data, discover why support levels break or reverse, and develop a robust strategy."
    }
}
