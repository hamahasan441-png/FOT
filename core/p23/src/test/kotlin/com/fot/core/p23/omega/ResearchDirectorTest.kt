package com.fot.core.p23.omega

import com.fot.core.p23.omega.dna.MethodRecord
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.omega.research.ResearchDirector
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.SearchSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What decides about the next experiment, and what must not. */
class ResearchDirectorTest {
    @Test fun aTestWhoseAnswerIsKnownIsWorthLess() {
        val values = (0..100).map { ResearchDirector.value(it / 100.0, 0) }
        assertTrue("$values", values.all { it in 0.0..1.0 + 1e-12 })
        assertEquals("nothing to learn and nothing to find", 0.0, values[0], 0.0)
        assertTrue("a sure answer teaches nothing, but the entry can be used", values[100] > 0.5 && values[100] < values[50])
        assertTrue("an open question beats an unlikely one", values[50] > 2 * values[5])
        assertEquals("the best is a rule that works twice out of three times", 1.0, values.max(), 1e-3)
    }

    @Test fun repeatsMakeItWorthLess() {
        val one = ResearchDirector.value(0.4, 0)
        assertEquals(one / 3, ResearchDirector.value(0.4, 2), 1e-12)
        assertTrue("a new kind comes before a slightly better chance", ResearchDirector.value(0.35, 0) > ResearchDirector.value(0.5, 1))
    }

    private fun mission(state: MissionState, vararg methods: MethodRecord) = ResearchMission("m", 1L, ResearchGoal.parse("Gold M5: search for strategies").let { it as? ResearchGoal ?: throw AssertionError("$it") }, MissionBudget(), state = state,
        searches = listOf(SearchSummary(1, 60, 5, 3, 1, SearchEnd.BUDGET, methods.toList())))

    @Test fun earlierSearchesGiveAStartAndNoMore() {
        assertEquals(emptyList<MethodRecord>(), ResearchDirector.methods(emptyList()))
        val done = mission(MissionState.COMPLETE, MethodRecord(SearchMethod.TUNE, 30, 3.0), MethodRecord(SearchMethod.COMBINE, 2, 1.0), MethodRecord(SearchMethod.CHANGE, 0, 0.0))
        val more = mission(MissionState.COMPLETE, MethodRecord(SearchMethod.TUNE, 10, 5.0))
        val prior = ResearchDirector.methods(listOf(done, more)).associateBy { it.method }
        assertEquals("a method that was never used says nothing", setOf(SearchMethod.TUNE, SearchMethod.COMBINE), prior.keys)
        assertEquals("eight points in forty uses", 0.2, prior.getValue(SearchMethod.TUNE).let { it.gain / it.used }, 1e-12)
        assertEquals("hundreds of uses count like a few", 4, prior.getValue(SearchMethod.TUNE).used)
        assertEquals("and two like two", 2, prior.getValue(SearchMethod.COMBINE).used)
        assertEquals("a mission that was stopped says nothing", emptyList<MethodRecord>(), ResearchDirector.methods(listOf(mission(MissionState.CANCELLED, MethodRecord(SearchMethod.TUNE, 30, 3.0)))))
    }
}
