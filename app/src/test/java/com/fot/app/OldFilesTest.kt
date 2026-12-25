package com.fot.app

import com.fot.core.autonomous.evolution.LearningStoreFile
import com.fot.core.autonomous.evolution.StrategyVersionStoreFile
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.live.AiVisualSettings
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.research.ExperimentStoreFile
import com.fot.core.autonomous.stats.TrialEntry
import com.fot.core.autonomous.template.TemplateOsFile
import com.fot.core.charts.drawing.DrawingFile
import com.fot.core.charts.template.TemplateStoreFile
import com.fot.core.p23.P23PersistedConfig
import com.fot.core.p23.agent.ResearchMemoryFile
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.desk.DeskState
import com.fot.core.p23.desk.DeskTrade
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.qx.QxDiscoveryBatch
import com.fot.core.p23.qx.QxFrozenPlan
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.chat.MasterAiSettings
import com.fot.core.p23.qx.evolution.LevelModelChoice
import com.fot.core.p23.qx.evolution.LevelModelTest
import com.fot.core.p23.qx.evolution.LevelModelVersion
import com.fot.core.p23.qx.mission.PowerRules
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.researcher.ResearcherState
import com.fot.core.p23.quant.scenario.LedgerBook
import com.fot.core.p23.v4.protocol.ProtocolRunFile
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.workspace.terminal.TerminalController
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Files that version 0.4.0 wrote before the OMEGA work. `old_files.zip` was made by the unchanged tests of commit 460320a5,
 * so every price and result in it is made up. `FOT_OLD_FOLDERS` names a folder that holds the ones of all its tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OldFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private val kinds: List<Pair<Regex, KSerializer<*>>> = listOf(
        "qx-missions/[^/]+" to ResearchMission.serializer(), "qx-frozen-plans/[^/]+" to QxFrozenPlan.serializer(),
        "qx-discovery-batches/[^/]+" to QxDiscoveryBatch.serializer(), "qx-protocol-runs" to ProtocolRunFile.serializer(),
        "level-models/tests/[^/]+" to LevelModelTest.serializer(), "level-models/versions/[^/]+" to LevelModelVersion.serializer(),
        "level-models/choices/[^/]+" to LevelModelChoice.serializer(), "researcher" to ResearcherState.serializer(), "power" to PowerRules.serializer(),
        "experiments" to ExperimentStoreFile.serializer(), "learning" to LearningStoreFile.serializer(), "strategy_versions" to StrategyVersionStoreFile.serializer(),
        "template_os" to TemplateOsFile.serializer(), "paper_session[^/]*" to PaperEngineSnapshot.serializer(), "desk/desk" to DeskState.serializer(),
        "master_ai_settings" to MasterAiSettings.serializer(), "agent/agent-[^/]+" to AgentTask.serializer(), "ai-visual" to AiVisualSettings.serializer(),
        "live_feeds?" to LiveFeedSettings.serializer(), "p23_config" to P23PersistedConfig.serializer(), "research_memory" to ResearchMemoryFile.serializer(),
        "knowledge_packs/[^/]+" to KnowledgePack.serializer(), "forecasts" to LedgerBook.serializer(), "manifest" to DatasetManifest.serializer(),
        "chart_templates" to TemplateStoreFile.serializer(), "drawings" to DrawingFile.serializer(),
    ).map { (path, serializer) -> Regex("(.*/)?$path\\.json") to serializer }
    private val lines: List<Pair<Regex, KSerializer<*>>> = listOf(Regex(".*/desk/trades\\.jsonl") to DeskTrade.serializer(), Regex(".*registry\\.jsonl") to TrialEntry.serializer())

    /** The folders that the old version used as the storage of the app. */
    private fun folders(): List<File> {
        System.getenv("FOT_OLD_FOLDERS")?.let { kept ->
            // Some tests write a few letters instead of records, or damage a file.
            return File(kept).listFiles { f -> f.isDirectory }!!.filter { File(kept, "${it.name}.name").let { n -> n.isFile && DAMAGED.none { it in n.readText() } } }
                .flatMap { it.walkTopDown().filter { f -> File(f, "p2.2").isDirectory } }
        }
        val root = temp.newFolder()
        ZipInputStream(javaClass.getResourceAsStream("/old_files.zip")!!).use { zip ->
            generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { e -> File(root, e.name).apply { parentFile!!.mkdirs() }.outputStream().use { zip.copyTo(it) } }
        }
        return root.listFiles()!!.sorted()
    }

    /** What the old text says and the new one does not. A number is the same number in any form. */
    private fun lost(old: JsonElement, new: JsonElement?, at: String): List<String> = when {
        old is JsonNull -> if (new == null || new is JsonNull) emptyList() else listOf("$at is $new")
        old is JsonObject && new is JsonObject -> old.flatMap { (key, value) -> lost(value, new[key], "$at.$key") }
        old is JsonArray && new is JsonArray -> if (old.size != new.size) listOf("$at has ${new.size} of ${old.size}") else old.indices.flatMap { lost(old[it], new[it], "$at[$it]") }
        old is JsonPrimitive && new is JsonPrimitive && (old == new || !old.isString && old.content.toDoubleOrNull()?.let { it == new.content.toDoubleOrNull() } == true) -> emptyList()
        else -> listOf("$at was ${old.toString().take(60)} and is ${new?.toString()?.take(60)}")
    }

    /** The test that wrote the folder, when it is known. */
    private fun nameOf(dir: File): String = generateSequence(dir) { it.parentFile }.map { File(it.parentFile ?: it, "${it.name}.name") }.firstOrNull { it.isFile }?.readText()?.trim() ?: dir.name

    private fun <T> again(serializer: KSerializer<T>, old: JsonElement) = json.encodeToJsonElement(serializer, json.decodeFromJsonElement(serializer, old))

    private fun files(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath }.toSortedSet()

    @Test fun everyRecordOfTheOldVersionKeepsEverythingThatItSays() {
        val problems = ArrayList<String>()
        val read = HashMap<String, Int>()
        for (dir in folders()) for (name in files(dir)) {
            fun look(kind: Pair<Regex, KSerializer<*>>, old: JsonElement) {
                read.merge(kind.second.descriptor.serialName.substringAfterLast('.'), 1, Int::plus)
                runCatching { lost(old, again(kind.second, old), "") }.fold({ l -> l.take(3).forEach { problems += "${nameOf(dir)}/$name $it" } }) { problems += "${nameOf(dir)}/$name ${it.message?.take(200)}" }
            }
            if ("quarantine" in name || "corrupt" in name) continue
            kinds.firstOrNull { it.first.matches(name) }?.let { kind ->
                runCatching { json.parseToJsonElement(File(dir, name).readText()) }.fold({ look(kind, (it as? JsonObject)?.get("payload") ?: it) }) { problems += "${nameOf(dir)}/$name is no JSON" }
            }
            // The first line of the register of trials names its form.
            lines.firstOrNull { it.first.matches(name) }?.let { kind -> File(dir, name).readLines().drop(if ("registry" in name) 1 else 0).filter { it.isNotBlank() }.forEach { look(kind, json.parseToJsonElement(it)) } }
        }
        println("Old records read: ${read.toSortedMap()}")
        assertEquals("", problems.joinToString("\n"))
        assertTrue("$read", read.keys.containsAll(listOf("ResearchMission", "QxFrozenPlan", "TrialEntry", "MasterAiSettings", "AgentTask", "DeskState", "LevelModelTest")))
    }

    @Test fun theAppOpensTheOldFilesAndPutsNoneAside() {
        val problems = ArrayList<String>()
        for (old in folders()) {
            val dir = temp.newFolder()
            old.copyRecursively(dir, overwrite = true)
            val before = files(dir)
            if (before.any { "quarantine" in it || "corrupt" in it }) continue
            val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = true), persist = true)
            // Read only when a screen asks for them.
            c.loadMissions()
            c.researcher.load()
            c.chat.tasks.load()
            c.models
            c.datasetCatalog?.list()
            val saved = before.count { it.startsWith("p2.2/qx-missions/") && it.endsWith(".json") }
            val end = System.nanoTime() + 20_000_000_000
            while (c.missions.size < saved && System.nanoTime() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
            if (c.missions.size != saved) problems += "${nameOf(old)}: ${c.missions.size} of $saved missions"
            // Every plan is prepared again from its data, as before a run. Its hash must be the one that it was saved with.
            val data = FileDatasetCatalog(File(dir, "datasets"))
            val plans = QxFrozenPlanStore(File(dir, "p2.2/qx-frozen-plans"), QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(data))))
            for (id in plans.ids()) (plans.restore(id) as? QxPlanResult.Blocked)?.let { problems += "${nameOf(old)}: plan $id: ${it.reason}" }
            // One test names an instrument that the old version did not have either.
            c.loadWarnings().filterNot { "Saved instrument GBPUSD" in it }.forEach { problems += "${nameOf(old)}: $it" }
            (files(dir) - before).filter { "quarantine" in it || "corrupt" in it }.forEach { problems += "${nameOf(old)}: $it was put aside" }
        }
        assertEquals("", problems.joinToString("\n"))
    }

    private companion object {
        val DAMAGED = listOf("AppBackupTest", "corruptPaperArchive")
    }
}
