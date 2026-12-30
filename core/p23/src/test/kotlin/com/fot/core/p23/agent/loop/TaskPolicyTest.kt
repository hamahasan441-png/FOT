package com.fot.core.p23.agent.loop

import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.agent.loop.AgentFixtures.Companion.call
import com.fot.core.p23.agent.loop.AgentFixtures.Script
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskPolicyTest {
    @get:Rule val folder = TemporaryFolder()
    private val f by lazy { AgentFixtures(folder.root) }

    private fun agreed() = f.task().let { task ->
        task.copy(mandate = TaskMandate.freeze(task, TaskAccess("endpoint", false, false, "2", f.tools().permitted())))
    }

    @Test fun compactStatePinsAnOlderClarificationFailedCheckAndEvidenceIndex() {
        val task = agreed().copy(
            plan = listOf("Read the authorized chart", "Check prior evidence"),
            notes = listOf(AgentNote(1, NoteKind.OWNER, "M5 only"), AgentNote(2, NoteKind.CHECK, "Contradictory observation")) +
                List(10) { AgentNote(3, NoteKind.REFUSED, "Later refusal $it ".repeat(24)) },
            evidence = List(12) { i -> AgentEvidence("E${i + 1}", "StudyPriceLevels", emptyMap(), "host",
                if (i == 1) EvidenceState.FAILED else EvidenceState.OK, "history ".repeat(400)) },
        ).revise(PlanTrigger.REJECTED, "Evidence conflicted.")
        val phone = com.fot.core.p23.omega.ai.phone.PhonePrompt.room(4_096)
        for (room in listOf(PromptRoom.FULL, phone)) {
            val p = AgentPrompts.next(task, f.tools().world(), f.tools().specs(), false, room = room)
            val view = p.user + p.then
            for (s in listOf(task.goal, task.id, "M5 only", "Contradictory observation", "Unsuccessful E2", "E1", "E12")) {
                assertTrue(s, s in view)
            }
        }
        assertEquals(12, task.evidence.size)
        assertTrue(task.mandate!!.matches(task))
    }

    @Test fun noSilentGoalBudgetOrPermissionChangeAndAClarificationIsSeparate() {
        val task = agreed()
        val mandate = task.mandate!!
        assertFalse(mandate.matches(task.copy(goal = "different")))
        assertFalse(mandate.matches(task.copy(limits = task.limits.copy(toolCalls = 35))))
        assertFalse(mandate.copy(access = mandate.access.copy(account = true)).matches(task))
        val s = Script({ listOf(call("AskOwner", """{"question":"Which bars?"}""")) })
        val asked = f.runner(s).run(task)
        val reply = AgentRunner.answered(asked, "Use only closed bars.")
        assertEquals(task.goal, reply.goal)
        assertTrue(mandate.matches(reply))
        assertEquals(PlanTrigger.OWNER, reply.revisions.last().why)
        assertEquals(listOf(1, 2), reply.revisions.map { it.version })
        assertEquals(1, reply.revisions.last().parent)
        val blocked = AgentRunner(s, f.tools(), f.store::save, { f.now }, stillAuthorized = { false }).run(reply)
        assertEquals(AgentTaskState.PAUSED, blocked.state)
        assertEquals(1, s.ids.size)
        assertTrue(f.facade.toolRegistry.auditLog().isEmpty())
    }

    @Test fun eligibilityAlwaysWinsAndTieBreaksAreReproducibleAndEvidenceLinked() {
        val disabled = AgentToolSpec("level", "level", state = ToolCapabilityState.DISABLED)
        val a = AgentToolSpec("A", "level study", quality = 1, cost = 1)
        val b = AgentToolSpec("B", "level study", quality = 2, cost = 1)
        val c = AgentToolSpec("C", "level study", quality = 2, cost = 2)
        val list = listOf(a, c, disabled, b)
        assertEquals("B", AgentPrompts.search("ئاست", list).first().name)
        val recent = listOf(AgentEvidence("E2", "B", emptyMap(), "host", EvidenceState.FAILED))
        fun rank(l: List<AgentToolSpec>) = CapabilityOrder.rank("level", l, emptySet(), recent)
        assertEquals(listOf("A", "C", "B"), rank(list).map { it.spec.name })
        assertEquals(rank(list), rank(list.reversed()))
        assertTrue("E2" in rank(list).last().summary())
        assertFalse("host" in rank(list).last().summary())
    }

    @Test fun uncertainWritesAreNotRepeatedAndKeysCannotAlias() {
        assertNotEquals(AgentEvidence.key("T", mapOf("a" to "x,b=y")), AgentEvidence.key("T", mapOf("a" to "x", "b" to "y")))
        val t = f.task().copy(state = AgentTaskState.RUNNING, found = listOf("DrawOnChart"), evidence = listOf(
            AgentEvidence("E1", "DrawOnChart", emptyMap(), "host", EvidenceState.STARTED, readOnly = false)))
        val write = f.tools().specs().firstOrNull { it.name == "DrawOnChart" }
        // An optional drawing backend is not configured in the fixture. Provide only a typed test descriptor.
        val tools = object : AgentTools by f.tools() {
            override fun specs() = listOf(write?.let { AgentToolSpec(it.name, "draw", readOnly = false) }
                ?: AgentToolSpec("DrawOnChart", "draw", readOnly = false))
        }
        val s = Script({ listOf(call("DrawOnChart")) })
        val result = f.runner(s, tools).run(t)
        assertEquals(EvidenceState.INTERRUPTED, result.evidence.single().state)
        assertTrue(result.notes.any { "reconcile" in it.text })
        assertTrue(f.facade.toolRegistry.auditLog().isEmpty())
    }

    @Test fun preserveLostChargesAndMakeACorruptOrMissingPrimaryReadOnly() {
        class Crash : Error()
        val t = agreed()
        assertTrue(runCatching { f.runner(Script({ throw Crash() })).run(t) }.exceptionOrNull() is Crash)
        val interrupted = f.store.load().single()
        assertEquals(RequestState.LOST, interrupted.requests.single().state)
        assertEquals(0, interrupted.reservedUsd.compareTo(BigDecimal("0.1")))
        assertTrue(f.store.save(interrupted))
        val file = folder.root.resolve("agent/${t.id}.json")
        assertTrue(file.delete())
        val restored = f.store.load().single()
        assertEquals(AgentTaskState.STOPPED, restored.state)
        assertTrue("Recovered record" in restored.message)
        assertEquals(t.goal, restored.goal)
    }

    @Test fun providerReceivesNoCredentialOrPhonePathAndEvidenceRemainsLocal() {
        val sample = "XAUUSD account_id=92817 password: abcdefgh /storage/emulated/0/bars.csv"
        val task = f.task(goal = sample)
        val s = Script({ listOf(call("GetMarketStructure")) })
        val finished = f.runner(s).run(task)
        assertEquals(sample, finished.goal)
        assertFalse(s.prompts.first().user.contains("92817"))
        assertFalse(s.prompts.first().user.contains("abcdefgh"))
        assertFalse(s.prompts.first().user.contains("bars.csv"))
        assertTrue(s.prompts.first().user.contains("XAUUSD"))
        val safe = AgentPrompt("rules", "ok", emptyList(), listOf(AgentTurn("E1", true, "T",
            mapOf("note" to "bearer abcdefgh"), "token-fictitious000")), "secret=demo-only").sanitized()
        assertFalse(safe.turns.first().args.toString().contains("abcdefgh"))
        assertFalse(safe.turns.first().result.contains("fictitious"))
        assertFalse(safe.then.contains("demo-only"))
    }
}
