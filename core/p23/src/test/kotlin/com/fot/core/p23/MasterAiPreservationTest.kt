package com.fot.core.p23

import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateDefaults
import com.fot.core.p23.agent.*
import com.fot.core.p23.agent.loop.*
import com.fot.core.p23.omega.ai.AiProvider
import com.fot.core.p23.omega.director.MasterLayer
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.chat.*
import com.fot.core.p23.qx.mission.*
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Fixtures were produced with the e6deb83c serializers on invented values, outside this build.
 * Changing the current serializers must not change this oracle. CI also pins the raw file digests. */
class MasterAiPreservationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val baseline = Json.parseToJsonElement(bytes("capabilities").decodeToString()).jsonObject
    private fun bytes(key: String) = checkNotNull(javaClass.getResourceAsStream("/preserve-v1/$key.json")).use { it.readBytes() }
    private fun install(key: String, name: String = "$key.json") = File(tmp.root, name).also {
        it.parentFile.mkdirs()
        it.writeBytes(bytes(key))
    }

    @Test fun toolContractsAndSpecialistReachabilityHaveNotNarrowed() {
        val pinned = Json.decodeFromJsonElement(ListSerializer(ToolDescriptor.serializer()), baseline.getValue("tools"))
        val skills = Json.decodeFromJsonElement(ListSerializer(AgentSkill.serializer()), baseline.getValue("skills"))
        val current = AgentToolCatalog.all.associateBy { it.name }
        assertEquals(AgentToolCatalog.all.size, current.size)
        for (old in pinned) {
            val actual = checkNotNull(current[old.name]) { "Removed tool ${old.name}" }
            assertEquals(old.name, old.requiredPermission, actual.requiredPermission)
            assertEquals(old.name, old.sideEffect, actual.sideEffect)
            assertEquals(old.name, old.simulationOnly, actual.simulationOnly)
            assertTrue(old.name, actual.auditRequired && actual.timeoutMs in 1..old.timeoutMs)
            assertTrue(old.name, actual.supportedDataSources.containsAll(old.supportedDataSources))
            assertTrue(old.name, actual.outputDescription.isNotBlank() && actual.failureBehavior.isNotBlank())
            assertEquals(old.name, old.outputDescription, actual.outputDescription)
            assertTrue(old.name, actual.resourceLimits.maxBars >= old.resourceLimits.maxBars)
            assertTrue(old.name, actual.resourceLimits.maxRecords >= old.resourceLimits.maxRecords)
            assertTrue(old.name, actual.resourceLimits.maxInputBytes >= old.resourceLimits.maxInputBytes)
            for (field in old.inputFields) assertEquals(old.name, field, actual.inputFields.single { it.name == field.name })
            assertTrue(old.name, actual.inputFields.filter { it.required }.all { field -> old.inputFields.any { it.name == field.name } })
        }
        for (old in skills) {
            val s = checkNotNull(AgentSkills.byId(old.id))
            assertEquals(old.id, old.permissions, s.permissions)
            assertTrue(old.id, s.toolNames.containsAll(old.toolNames))
            assertTrue(old.id, s.requiredEvidence.containsAll(old.requiredEvidence))
            for (name in s.toolNames) assertTrue("${s.id} / $name", current.getValue(name).requiredPermission in s.permissions)
        }
    }

    @Test fun permissionsProvidersTemplatesAndLifecycleMeaningsStayPresent() {
        fun old(key: String) = baseline.getValue(key).jsonArray.map { it.jsonPrimitive.content }
        fun check(key: String, names: List<String>) = assertEquals(key, old(key), names.filter { it in old(key) })
        check("providers", AiProvider.entries.map { it.name })
        check("permissions", ToolPermission.entries.map { it.name })
        check("layers", MasterLayer.entries.map { it.name })
        check("genes", GeneKind.entries.map { it.name })
        check("templates", ChartTemplateDefaults.builtIns().map { it.id })
        check("states", MissionState.entries.map { it.name })
        check("steps", MissionStep.entries.map { it.name })
        check("endings", MissionEnding.entries.map { it.name })
        check("chatActions", ChatActionKind.entries.map { it.name })
        assertEquals(old("withheld").toSet(), FotAgentTools.WITHHELD)
        assertEquals(old("private").toSet(), FotAgentTools.PRIVATE)
        assertEquals(old("fixed").toSet(), AgentToolCatalog.FILLED)
    }

    @Test fun oldInstallationOpensWithoutLosingHistoryBudgetOrPartlyUsedReserve() {
        val id = "77777777-abcd-4222-8000-0123456789ab"
        val file = install("mission", "missions/$id.json")
        val missions = MissionStore(file.parentFile)
        val old = missions.all()!!.single()
        assertEquals(id, old.id)
        assertEquals(0.01234567, old.data!!.costs.commissionPerUnit, 0.0)
        assertEquals(1673731200000L, missions.developmentLimit(old.datasetId))
        assertEquals(HoldoutOutcome.OPENED, old.holdout!!.outcome)
        assertNull(old.levelRun)
        assertNull(old.mandate)
        missions.save(old)
        assertEquals(old, MissionStore(file.parentFile).load(id))
        val taskFile = install("task", "tasks/agent-aaaabbbb-1234-4999-9000-111122223333.json")
        val tasks = AgentTaskStore(taskFile.parentFile) { 0 }
        val task = tasks.load().single()
        assertEquals(AgentTaskState.PAUSED, task.state)
        assertEquals(RequestState.LOST, task.requests.single().state)
        assertEquals("0.00100001", task.reservedUsd.toPlainString())
        assertTrue(tasks.save(task))
        assertEquals(task, tasks.load().single())
        install("master_ai_chat")
        val settings = install("settings", "master_ai_settings.json")
        val conversation = ConversationStore(tmp.root) { 0 }
        val chat = conversation.messages()
        assertEquals(Json.decodeFromJsonElement(ListSerializer(ChatMessage.serializer()), baseline.getValue("chat")), chat)
        assertEquals(id, chat.last().missionId)
        val owner = conversation.settings()
        assertEquals("ckb-IQ", owner.speechLanguage)
        assertEquals(task.model, owner.model)
        val envelope = Json.parseToJsonElement(settings.readText()).jsonObject
        val encoded = Json { encodeDefaults = true }.encodeToJsonElement(MasterAiSettings.serializer(), owner).jsonObject
        for ((key, value) in envelope.getValue("payload").jsonObject) assertEquals(key, value, encoded[key])
        val memory = ResearchMemoryStore(install("memory"))
        assertNull(memory.lastLoadWarning)
        assertEquals("1.2.3", memory.all().single().strategyVersion)
        val dna = (P23JsonStore(install("dna"), StrategyDna.serializer()).load() as StoreLoadResult.Loaded).value
        assertTrue(dna.errors().isEmpty())
        assertEquals(GeneKind.SWEEP, dna.trigger.kind)
        val template = (P23JsonStore(install("template"), ChartTemplate.serializer()).load() as StoreLoadResult.Loaded).value
        assertEquals("Synthetic saved layout", template.name)
    }

    @Test fun aFreshOlderWriterCannotOverwriteAnUpgradedMandateOrReadStaleBackupAsCurrent() {
        val id = "77777777-abcd-4222-8000-0123456789ab"
        val file = install("mission", "missions/$id.json")
        val store = MissionStore(file.parentFile)
        val old = store.load(id)!!
        val mandate = MissionMandate(MissionForm(old.datasetId, old.data!!.fromMs, old.data.lastMs), null, "owner").freeze()
        val upgraded = old.copy(mandate = mandate)
        store.save(upgraded)
        val earlier = P23JsonStore(file, ResearchMission.serializer())
        assertTrue((earlier.load() as StoreLoadResult.Corrupt).newerSchema)
        assertFalse(P23JsonStore(file, ResearchMission.serializer()).save(old))
        assertEquals(upgraded, store.load(id))
        file.delete()
        assertTrue((P23JsonStore(file, ResearchMission.serializer()).load() as StoreLoadResult.Loaded).recoveredFromBackup)
        assertNull(store.load(id))
        assertNull(store.all())
        assertNull(store.developmentLimit(old.datasetId))
    }
}
