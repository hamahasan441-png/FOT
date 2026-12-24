package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.ResearchEvent
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchEvents
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.live.ResearchRole
import com.fot.core.autonomous.live.RunState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What a mission says while it works. The words come from the steps that ran, and the result does not depend on a listener. */
class LiveMissionTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun mission(pull: Double, bars: Int, seed: Long, watched: Boolean): Pair<ResearchMission, List<ResearchEvent>> {
        val phone = TestPhone(tmp.newFolder())
        phone.import(bars, pull, seed)
        val heard = ArrayList<ResearchEvent>()
        val id = phone.create("Gold M5: test the reaction at price levels", MissionBudget(maxCandidates = 2)).id
        val m = if (watched) ResearchProbe.within(ResearchEvents { heard += it }, id) { phone.run(id) } else phone.run(id)
        return m to heard
    }

    @Test fun aWatchedMissionSaysItsStepsAndEndsLikeAnUnwatchedOne() {
        val (alone, _) = mission(0.01, 75_000, 1, watched = false)
        val (m, heard) = mission(0.01, 75_000, 1, watched = true)
        assertEquals(alone.candidates, m.candidates)
        assertEquals(alone.holdout, m.holdout)
        assertEquals(alone.report, m.report)
        assertEquals(HoldoutOutcome.CONFIRMED, m.holdout!!.outcome)

        val kinds = heard.map { it.kind }
        assertEquals(ResearchEventKind.RESEARCH_STARTED, kinds.first())
        assertEquals(ResearchEventKind.RESEARCH_COMPLETED, kinds.last())
        for (kind in listOf(ResearchEventKind.DATASET_REQUESTED, ResearchEventKind.DATASET_VALIDATED, ResearchEventKind.SCAN_STARTED, ResearchEventKind.HYPOTHESIS_CREATED,
            ResearchEventKind.STRATEGY_GENERATED, ResearchEventKind.BACKTEST_STARTED, ResearchEventKind.BACKTEST_COMPLETED, ResearchEventKind.WALK_FORWARD_WINDOW_COMPLETED, ResearchEventKind.CANDIDATE_VALIDATED))
            assertTrue("$kind in ${kinds.distinct()}", kind in kinds)
        // Every step of the log was shown once, and each part of the work has its own role.
        val stages = heard.filter { it.kind == ResearchEventKind.STAGE_STARTED && it.source == "mission:${m.id}" }.map { it.subject }
        assertEquals(m.log.map { it.step.name }, stages)
        assertTrue(heard.map { it.role }.toSet().containsAll(listOf(ResearchRole.MASTER_AI, ResearchRole.LEVELS, ResearchRole.VALIDATION)))

        // The last bars belong to the final test. No event shows a price or a time of them.
        val reserved = m.data!!.holdoutFromMs
        for (e in heard) {
            assertTrue("$e", (e.fromMs ?: 0) < reserved && (e.toMs ?: 0) <= reserved)
            assertTrue("$e", e.values.filterKeys { it.endsWith("Ms") }.values.all { it <= reserved })
        }
        val scene = LiveScene.after(null, heard)!!
        assertEquals(RunState.DONE, scene.state)
        assertEquals("XAUUSD", scene.market!!.symbol)
        assertEquals("5m", scene.market!!.timeframe)
    }

    @Test fun aRuleWithoutAnEffectIsShownAsRejected() {
        val (m, heard) = mission(0.0, 9_000, 3, watched = true)
        assertTrue(m.accepted.isEmpty())
        val rejected = heard.filter { it.kind == ResearchEventKind.CANDIDATE_REJECTED }
        assertTrue("${heard.map { it.kind }.distinct()}", rejected.isNotEmpty() && rejected.all { it.text.isNotEmpty() })
        assertTrue(heard.none { it.kind == ResearchEventKind.CANDIDATE_VALIDATED })
    }
}
