package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.qx.QxMoveResearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The study of large moves on imported data and inside a mission. The prices are made by the test. */
class MoveResearchTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aSentenceAboutLargeMovesStartsTheStudyAndItReadsNoReservedBar() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(24_000, pull = 0.0, seed = 4)
        val m = phone.run(phone.create("Discover the conditions that precede major gold 5m movements", MissionBudget(maxCandidates = 1, searchTrials = 0)).id)
        assertEquals(listOf(MissionTopic.MOVES), m.goal.topics)
        val facts = m.log.first { it.step == MissionStep.STUDY }.facts
        assertTrue(facts.joinToString("\n"), facts.any { it.startsWith("Large moves within 12 bars") })
        val shown = m.evidence.single { it.title == "Large moves" }
        assertTrue(shown.drawings.isNotEmpty())
        // A line is known only after its move, and no move lies in the reserved bars.
        assertTrue(shown.drawings.all { it.seenUntilMs <= m.data!!.holdoutFromMs })
        val entries = phone.trials.readEntries()!!.filter { it.family == TrialRegistry.family(TrialRegistry.ANY, "moves") }
        assertTrue("every tested condition counts as a trial", entries.size >= 10)
        assertTrue(phone.memory.all().any { it.runId.startsWith("move-study:") })
    }

    @Test fun theSameStudyAgainStoresNothingNew() {
        val phone = TestPhone(tmp.newFolder())
        val id = phone.import(12_000, pull = 0.0, seed = 6)
        val research = QxMoveResearch(phone.catalog, phone.trials, null) { Long.MAX_VALUE }
        val done = research.run(id) as QxMoveResearch.Result.Done
        val ledger = KnowledgeLedger(phone.memory) { TestPhone.NOW }
        assertTrue(research.remember(done, ledger, phone.memory) >= 1)
        assertEquals(0, research.remember(research.run(id) as QxMoveResearch.Result.Done, ledger, phone.memory))
        assertEquals(done.report, (research.run(id) as QxMoveResearch.Result.Done).report)
    }

    @Test fun theStudyStopsBeforeTheLimitOfTheDataset() {
        val phone = TestPhone(tmp.newFolder())
        val id = phone.import(12_000, pull = 0.0, seed = 8)
        val limit = TestPhone.start + 9_000 * TestPhone.step
        val done = QxMoveResearch(phone.catalog, null, null) { limit }.run(id) as QxMoveResearch.Result.Done
        assertTrue(done.series.candles.last().openTimeEpochMs < limit)
        assertTrue(QxMoveResearch(phone.catalog, null, null) { null }.run(id) is QxMoveResearch.Result.Unavailable)
    }
}
