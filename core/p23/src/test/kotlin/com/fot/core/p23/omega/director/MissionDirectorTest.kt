package com.fot.core.p23.omega.director

import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionForm
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.MissionTurn
import com.fot.core.p23.qx.mission.PowerRules
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.TestPhone
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** One order for all work, from saved states only, and nothing in it that the owner did not start. */
class MissionDirectorTest {
    @get:Rule val folder = TemporaryFolder()
    private val phone by lazy { TestPhone(folder.newFolder()) }
    private val json = Json { encodeDefaults = true }
    private fun mission(text: String, at: Long, change: (ResearchMission) -> ResearchMission = { it }) = change(phone.create(text).copy(createdAtMs = at)).also(phone.missions::save)

    @Test fun everyStepAndEveryToolBelongsToOnePart() {
        val tools = AgentToolCatalog.all.map { it.name }
        assertEquals("tools without a part", emptyList<String>(), tools.filter { MissionDirector.layer(it) == null })
        assertEquals("names that are no tool", emptySet<String>(), MissionDirector.toolNames - tools.toSet())
        assertNull(MissionDirector.layer("PlaceRealOrder"))
        val used = (tools.mapNotNull(MissionDirector::layer) + MissionStep.entries.map(MissionDirector::layer)).toSet()
        assertEquals("a part without code is only a word", MasterLayer.entries.toSet(), used)
    }

    @Test fun theQueueKeepsTheOrderOfTheOwnerAlsoAfterARestart() {
        val old = mission("Gold M5 trend one", 1)
        val first = mission("Gold M5 trend two", 2)
        val late = mission("Gold M5 trend three", 3)
        val rests = mission("Gold M5 trend four", 0)
        assertNull("nothing starts that has no turn", MissionDirector.next(phone.missions.all()!!))
        phone.runner.queue(late.id, MissionTurn.LAST)
        phone.runner.queue(old.id, MissionTurn.NORMAL)
        phone.runner.queue(first.id, MissionTurn.FIRST)

        val all = phone.open().missions.all()!!
        val order = ArrayList<String>()
        var left = all
        while (true) { val m = MissionDirector.next(left) ?: break; order += m.id; left = left.filter { it.id != m.id } }
        assertEquals(listOf(first.id, old.id, late.id), order)
        val shown = MissionDirector.order(all.map { MissionDirector.of(it, running = false) })
        assertEquals(listOf(first.id, old.id, late.id, rests.id), shown.map { it.id })
        assertEquals(listOf(WorkState.QUEUED, WorkState.QUEUED, WorkState.QUEUED, WorkState.RESTS), shown.map { it.state })
        assertEquals(MissionTurn.LAST, shown[2].turn)

        phone.runner.queue(first.id, null)
        assertEquals(old.id, MissionDirector.next(phone.missions.all()!!)!!.id)
    }

    @Test fun aMissionLosesItsTurnWhenItStartsAndWhenItEnds() {
        phone.import(6_000, 0.0, 3)
        val m = mission("Gold M5 support levels", 1)
        phone.runner.queue(m.id, MissionTurn.NORMAL)
        val states = ArrayList<ResearchMission>()
        val done = phone.run(m.id) { states += it }
        assertTrue(done.message, done.state == MissionState.COMPLETE)
        assertTrue(states.isNotEmpty() && states.all { it.turn == null })
        assertNull("a finished mission gets no place", phone.runner.queue(m.id, MissionTurn.FIRST)!!.turn)

        val other = mission("Gold M5 trend", 2)
        phone.runner.queue(other.id, MissionTurn.NORMAL)
        assertNull(phone.runner.cancel(other.id)!!.turn)
        val asks = mission("Gold M5 trend", 3) { it.copy(state = MissionState.NEEDS_ANSWER) }
        assertNull("a question is answered first", phone.runner.queue(asks.id, MissionTurn.NORMAL)!!.turn)
        assertNull(MissionDirector.next(phone.missions.all()!!))
    }

    @Test fun aProposalOfMasterAiWaitsUntilTheOwnerGivesItATurn() {
        val data = phone.catalog.get(phone.import(6_000, 0.0, 3))!!
        val made = phone.runner.create(MissionForm(data.datasetId, data.timeRangeUtc.firstEventMs, data.timeRangeUtc.lastEventMs, "", MissionBudget(maxCandidates = 1), ""), "Master AI") as MissionRunner.Created.Saved
        assertNull(MissionDirector.next(phone.missions.all()!!))
        val item = MissionDirector.of(made.mission, running = false)
        assertEquals(WorkState.NEEDS_OWNER, item.state)
        assertTrue(item.now, item.now.startsWith("Master AI wrote it down"))
        assertFalse(phone.runner.queue(made.mission.id, MissionTurn.NORMAL)!!.waitsForOwner)
        assertEquals(made.mission.id, MissionDirector.next(phone.missions.all()!!)!!.id)
    }

    @Test fun anItemSaysItsPartItsLimitsAndItsLastSavedStep() {
        phone.import(6_000, 0.0, 3)
        val m = mission("Gold M5 support levels", 1)
        val states = ArrayList<ResearchMission>()
        phone.run(m.id) { states += it }
        val tests = MissionDirector.of(states.first { it.nextStep == MissionStep.TEST }, running = true)
        assertEquals(WorkState.RUNS to MasterLayer.EXPERIMENT, tests.state to tests.layer)
        assertEquals(MissionStep.TEST.label, tests.now)
        assertEquals(listOf("Time", "Rules"), tests.limits.map { it.name })
        assertTrue(tests.limits.all { it.share in 0f..1f })
        assertNotNull("the step before it is saved", tests.savedMs)
        assertEquals(ResearchMission.MAX_RESTARTS, tests.againMost)
        val stuck = MissionDirector.of(m.copy(state = MissionState.RUNNING, restarts = ResearchMission.MAX_RESTARTS), running = false)
        assertEquals("work that ended the app again and again does not go on by itself", WorkState.RESTS, stuck.state)
        assertEquals(3, MissionDirector.of(m.copy(budget = MissionBudget(aiProposals = 2, aiCapUsd = "1")), false).limits.size)
    }

    @Test fun earlierFilesLoadAndAMissionWithoutATurnIsWrittenAsBefore() {
        val m = phone.create("Gold M5 trend")
        val text = json.encodeToString(ResearchMission.serializer(), m)
        assertFalse(text, "\"turn\"" in text)
        assertEquals(m, json.decodeFromString(ResearchMission.serializer(), text))
        assertFalse("queueHeld" in json.encodeToString(PowerRules.serializer(), PowerRules()))
        assertTrue(json.decodeFromString(PowerRules.serializer(), """{"queueHeld":true}""").queueHeld)
    }
}
