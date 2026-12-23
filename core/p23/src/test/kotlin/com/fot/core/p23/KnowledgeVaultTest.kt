package com.fot.core.p23

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.MemoryRecordResult
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.EvidenceGrade
import com.fot.core.p23.agent.knowledge.FaultyRules
import com.fot.core.p23.agent.knowledge.KnowledgeItem
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeOrigin
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.agent.knowledge.KnowledgePackStore
import com.fot.core.p23.agent.knowledge.KnowledgeQuery
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.KnowledgeVault
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.zoo.Catalogs
import com.fot.core.strategy.catalog.StrategyCatalog
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KnowledgeVaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = 86_400_000L
    private val now = checkNotNull(KnowledgePack.dayMs("2026-06-01"))
    private val memory by lazy { ResearchMemoryStore(File(tmp.root, "memory.json")) { now } }
    private val ledger by lazy { KnowledgeLedger(memory) { now } }
    private val packs by lazy { KnowledgePackStore(File(tmp.root, "packs")) }
    private val vault by lazy { KnowledgeVault(memory, packs) { now } }

    private fun item(id: String, text: String, title: String = "Note $id", from: String = "2020-01-01", expires: String? = null, assetClasses: List<AssetClass> = emptyList(),
                     timeframes: List<String> = emptyList(), about: List<String> = emptyList(), contradicts: List<String> = emptyList(), evidence: EvidenceGrade = EvidenceGrade.REPORT) =
        KnowledgeItem(id, KnowledgeSubject.STRATEGY, title, text, evidence, availableFrom = from, expires = expires, assetClasses = assetClasses, timeframes = timeframes, about = about, contradicts = contradicts)

    private fun pack(vararg items: KnowledgeItem, id: String = "mine", version: Int = 1) = KnowledgePack(KnowledgePack.SCHEMA, id, version, "My notes", "Owner", "Own work", items.toList())

    private fun text(pack: KnowledgePack) = Json { encodeDefaults = true }.encodeToString(KnowledgePack.serializer(), pack)

    private fun install(pack: KnowledgePack) = packs.install(text(pack))

    private fun claim(statement: String, category: ResearchMemoryCategory, run: String = "run-1", strategy: String = "", symbol: String = "XAUUSD", timeframe: String = "1H",
                      synthetic: Boolean = false, dataToMs: Long? = null): String {
        val draft = ClaimDraft(runId = run, statement = statement, category = category, datasetIds = listOf("ds-1"), synthetic = synthetic, licenceUnknown = false, symbol = symbol,
            timeframe = timeframe, strategyVersion = strategy,
            evidenceContext = dataToMs?.let { ClaimEvidenceContext(symbol, AssetClass.METAL, timeframe, dataToMs = it) })
        val result = ledger.record(draft, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:$run", "runcard:$run"), "test")
        return (result as? LedgerResult.Accepted ?: throw AssertionError("$result")).entry.id
    }

    private fun search(text: String, asOf: Long? = null, limit: Int = 50) = vault.search(KnowledgeQuery(text, asOfMs = asOf, limit = limit))

    @Test fun theBuiltInPackIsValidAndDescribesThingsThatExist() {
        val core = packs.builtIn
        assertEquals(emptyList<String>(), core.errors())
        assertEquals(KnowledgeSubject.entries.toSet(), core.items.mapTo(HashSet()) { it.subject })
        assertTrue(core.items.all { it.evidence != EvidenceGrade.UNVERIFIED && it.tags.isNotEmpty() })
        val known = IndicatorRegistry.ids().map { "indicator:$it" } + StrategyCatalog.examples().map { "strategy:${it.id}" } + QxRecipeFamily.entries.map { "strategy:${QxRecipeCompiler.strategyId(it)}" } +
            AgentToolCatalog.all.map { "tool:${it.name}" } + FactorLibrary.all().map { "factor:${it.id}" }
        assertEquals(emptyList<String>(), core.items.flatMap { it.about }.distinct() - known.toSet())
        assertEquals(emptyList<String>(), core.items.flatMap { it.contradicts } - core.items.map { "${core.id}#${it.id}" }.toSet())
        assertTrue("a reference in a report can be read", core.items.all { packs.find(core.ref(it)) == it })
    }

    @Test fun packsAreVersionedKeptAndRemoved() {
        val first = pack(item("a", "Wide stops need smaller positions."))
        assertEquals(null, (install(first) as KnowledgePackStore.Result.Installed).replaced)
        assertTrue(install(first) is KnowledgePackStore.Result.Unchanged)
        val changed = pack(item("a", "Wide stops need much smaller positions."))
        assertTrue("other text needs a higher version", install(changed) is KnowledgePackStore.Result.Rejected)
        assertEquals(1, (install(changed.copy(version = 2)) as KnowledgePackStore.Result.Installed).replaced)

        val restarted = KnowledgePackStore(File(tmp.root, "packs"))
        assertEquals(emptyList<String>(), restarted.problems)
        assertEquals(listOf(2), restarted.imported().map { it.version })
        assertEquals("the old version stays readable", "Wide stops need smaller positions.", restarted.find("mine@1#a")!!.text)
        assertEquals(1, KnowledgeVault(memory, restarted) { now }.search(KnowledgeQuery("wide stops smaller")).hits.count { it.origin == KnowledgeOrigin.IMPORTED })

        assertTrue(restarted.remove("mine"))
        assertFalse(restarted.remove("mine"))
        assertFalse("the pack of the app stays", restarted.remove("fot-core"))
        assertNull(restarted.find("mine@1#a"))
        assertEquals(emptyList<KnowledgePack>(), KnowledgePackStore(File(tmp.root, "packs")).imported())
    }

    @Test fun aBrokenPackIsRefusedAndABrokenFileIsReported() {
        fun refused(pack: KnowledgePack) = (install(pack) as KnowledgePackStore.Result.Rejected).message
        assertTrue(packs.install("not json") is KnowledgePackStore.Result.Rejected)
        assertTrue(packs.install("{\"schema\":1}") is KnowledgePackStore.Result.Rejected)
        assertTrue(refused(pack(item("a", "x"), item("a", "y"))).contains("twice"))
        assertTrue(refused(pack(item("a", "x"), id = "fot-core", version = 9)).contains("belongs to the pack of the app"))
        assertTrue(refused(pack(item("a", "x"), id = "../up")).contains("ID"))
        assertTrue(refused(pack(item("a", "x", from = "2020-02-31"))).contains("availableFrom"))
        assertTrue(refused(pack(item("a", "x", expires = "2019-01-01"))).contains("expires"))
        assertTrue(refused(pack(item("a", "x", evidence = EvidenceGrade.PEER_REVIEWED))).contains("reference"))
        assertTrue(refused(pack(item("a", "x")).copy(schema = 2)).contains("not supported"))
        assertEquals(emptyList<KnowledgePack>(), packs.imported())

        val directory = File(tmp.root, "broken").apply { mkdirs() }
        File(directory, "bad.v1.json").writeText("{")
        assertEquals(1, KnowledgePackStore(directory).problems.size)
        assertEquals(listOf("fot-core"), KnowledgePackStore(directory).active().map { it.id })
    }

    @Test fun relevantEntriesComeFirstAlsoForKurdishWords() {
        assertEquals("fot-core@1#pairs-cointegration", search("pairs cointegration").hits.first().ref)
        assertEquals("fot-core@1#support-resistance-fx", search("support and resistance levels in currencies").hits.first().ref)
        val id = claim("The gold breakout lost money after costs.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, strategy = "gold-breakout@1")
        assertEquals("claim:$id", search("زێڕ شکاندن").hits.first().ref)
        assertEquals("Arabic letter forms", search("پشتگیری").hits.map { it.ref }, search("پشتگيري").hits.map { it.ref })
        assertEquals(0, search("zzzz").matching)
        assertTrue(search("gold").hits.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertTrue(vault.search(KnowledgeQuery("gold", subjects = setOf(KnowledgeSubject.NEGATIVE))).hits.all { it.subject == KnowledgeSubject.NEGATIVE })
    }

    @Test fun researchOnOldDataDoesNotSeeLaterKnowledge() {
        install(pack(item("early", "Quasar rule one.", from = "2020-01-01"), item("late", "Quasar rule two.", from = "2025-01-01"), item("gone", "Quasar rule three.", from = "2020-01-01", expires = "2022-12-31")))
        claim("Quasar rule measured.", ResearchMemoryCategory.VERIFIED_FINDING, dataToMs = KnowledgePack.dayMs("2024-01-01"))
        fun at(day: String) = search("quasar", asOf = KnowledgePack.dayMs(day))
        assertEquals(setOf("mine@1#early", "mine@1#gone"), at("2022-12-31").hits.mapTo(HashSet()) { it.ref })
        assertEquals(mapOf(KnowledgeVault.LATER to 2), at("2022-12-31").hidden)
        assertEquals(mapOf(KnowledgeVault.LATER to 2, "expired" to 1), at("2023-01-01").hidden)
        assertEquals(2, at("2024-01-01").hits.size)
        assertEquals(3, search("quasar").hits.size)
    }

    @Test fun aRepeatedResultIsOneEntryAndAnOppositeResultIsShown() {
        val end = now - 10 * day
        claim("The quasar rule gained.", ResearchMemoryCategory.VERIFIED_FINDING, run = "a", strategy = "quasar@1", dataToMs = end)
        claim("The quasar rule gained.", ResearchMemoryCategory.VERIFIED_FINDING, run = "b", strategy = "quasar@1", dataToMs = end)
        assertEquals(listOf(1), search("quasar").hits.map { it.repeats })
        claim("The quasar rule lost.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, run = "c", strategy = "quasar@1", dataToMs = end)
        claim("The quasar rule lost here.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, run = "d", strategy = "quasar@1", timeframe = "4H", dataToMs = end)
        val hits = search("quasar").hits
        assertEquals(3, hits.size)
        assertEquals("another timeframe is no contradiction", setOf("The quasar rule gained.", "The quasar rule lost."), hits.filter { it.contradictedBy.isNotEmpty() }.mapTo(HashSet()) { it.text })

        install(pack(item("x", "Pulsar goes up."), item("y", "Pulsar goes down.", contradicts = listOf("mine#x"))))
        assertTrue(search("pulsar").hits.all { it.contradictedBy.size == 1 && it.warnings.any { w -> w.startsWith("Contradicted by 1 entry") } })
    }

    @Test fun everythingIsThereOnceWithWhatDidNotHoldMarked() {
        val of = packs.active().sumOf { it.items.size }
        assertEquals("every entry of the pack is another one", of, vault.everything().size)
        claim("The quasar rule gained.", ResearchMemoryCategory.VERIFIED_FINDING, run = "a", strategy = "quasar@1")
        claim("The quasar rule gained.", ResearchMemoryCategory.VERIFIED_FINDING, run = "b", strategy = "quasar@1")
        claim("The quasar rule lost.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, run = "c", strategy = "quasar@1", timeframe = "4H")
        val back = claim("The quasar rule never loses.", ResearchMemoryCategory.VERIFIED_FINDING, run = "d", strategy = "quasar@1", timeframe = "1D")
        assertTrue(ledger.invalidate(back, "Wrong costs.", listOf("review-1")) is LedgerResult.Accepted)
        val own = vault.everything().filter { it.ref.startsWith("claim:") }
        assertEquals(setOf(Triple("The quasar rule gained.", false, 1), Triple("The quasar rule lost.", true, 0)), own.map { Triple(it.text, it.negative, it.repeats) }.toSet())
        assertTrue("what the pack says did not hold is there too", vault.everything().any { it.negative && !it.ref.startsWith("claim:") })
    }

    @Test fun resultsOfARuleThatCouldNeverTradeAreTakenBack() {
        val old = claim("The breakout was rejected.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, strategy = "breakout.donchian_breakout@1.0.0")
        val repaired = claim("The breakout was rejected.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, run = "b", strategy = "breakout.donchian_breakout@1.1.0")
        val asked = memory.record("c", ResearchMemoryCategory.REJECTED_HYPOTHESIS, "The question was refused.", listOf("experiment:e", FaultyRules.QUESTION)) as MemoryRecordResult.Recorded
        assertEquals(2, FaultyRules.withdraw(memory) { now })
        assertEquals("only once", 0, FaultyRules.withdraw(memory) { now })
        assertEquals(setOf(old, asked.entry.id), memory.all().filter { it.isInvalidated }.map { it.id }.toSet())
        assertEquals(listOf("claim:$repaired"), search("breakout was rejected").hits.map { it.ref }.filter { it.startsWith("claim:") })
        // The rules and the question of today have other numbers than the faulty ones.
        val rules = Catalogs.builtInStrategies()
        assertTrue(rules.none { "${it.id}@${it.version}" in FaultyRules.versions })
        assertTrue(rules.map { it.id }.containsAll(FaultyRules.versions.map { it.substringBefore('@') }))
        val questions = HypothesisTemplates.all.map { "hypothesis:" + HypothesisTemplates.toHypothesis(it, now).id }
        assertEquals(listOf(FaultyRules.QUESTION.dropLast(1) + "2"), questions.filter { it.startsWith(FaultyRules.QUESTION.dropLast(1)) })
    }

    @Test fun packItemsShowOwnResultsAndWarnAboutOtherMarkets() {
        install(pack(item("rule", "Quasar idea.", about = listOf("strategy:quasar"), assetClasses = listOf(AssetClass.EQUITY), timeframes = listOf("1D"))))
        val id = claim("It lost after costs.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, strategy = "quasar@1", dataToMs = now - day)
        claim("Synthetic only.", ResearchMemoryCategory.VERIFIED_FINDING, run = "s", strategy = "quasar@1", synthetic = true, dataToMs = now - day)
        val hit = vault.search(KnowledgeQuery("quasar idea", assetClass = AssetClass.METAL, timeframe = "1H")).hits.first { it.ref == "mine@1#rule" }
        assertEquals(listOf("claim:$id: rejected on XAUUSD 1H"), hit.ownResults)
        assertEquals(2, hit.warnings.count { it.startsWith("The evidence is from another") })
        assertTrue(search("quasar idea").hits.first { it.ref == "mine@1#rule" }.warnings.isEmpty())
        val synthetic = search("synthetic only").hits.first { it.text == "Synthetic only." }
        assertTrue(synthetic.warnings.any { it.startsWith("Synthetic data") })
    }

    @Test fun anInvalidatedClaimIsLeftOutAndOldEvidenceCountsLess() {
        val id = claim("The quasar rule gained.", ResearchMemoryCategory.VERIFIED_FINDING, strategy = "quasar@1", dataToMs = now - 400 * day)
        val fresh = claim("The quasar rule gained again.", ResearchMemoryCategory.VERIFIED_FINDING, run = "b", strategy = "quasar@2", dataToMs = now - day)
        val hits = search("quasar rule gained").hits
        assertEquals(listOf("claim:$fresh", "claim:$id"), hits.map { it.ref }.filter { it.startsWith("claim:") })
        assertTrue(hits.first { it.ref == "claim:$id" }.warnings.any { it.contains("older than a year") })
        assertTrue(ledger.invalidate(id, "Wrong costs.", listOf("review-1")) is LedgerResult.Accepted)
        assertEquals(mapOf("invalidated" to 1), search("quasar rule gained").hidden)
    }

    @Test fun theBriefForAModelHasNoImportedTextAndStaysShort() {
        install(pack(item("secret", "Momentum private note of the owner.", title = "Momentum private")))
        claim("Momentum private measurement text.", ResearchMemoryCategory.REJECTED_HYPOTHESIS, strategy = "momentum@1", dataToMs = now - day)
        val brief = vault.brief(KnowledgeQuery("momentum trend private", instrument = "XAUUSD", timeframe = "1H"))
        assertTrue(brief.text.length in 1..KnowledgeVault.BRIEF_CHARS)
        assertFalse(brief.text, brief.text.contains("private"))
        assertTrue(brief.text, brief.text.contains("- Own result: momentum@1 on XAUUSD 1H: rejected hypothesis"))
        assertEquals(brief.text.lines().size, brief.refs.size)
        assertTrue(brief.refs.none { it.startsWith("mine@") })
        assertEquals("", vault.brief(KnowledgeQuery("momentum", asOfMs = 0L)).text)
    }

    @Test fun theToolReadsAsOfTheLastVisibleBar() {
        val start = checkNotNull(KnowledgePack.dayMs("2001-01-01"))
        fun candles(n: Int) = List(n) { Candle(start + it * day, 1.0, 1.1, 0.9, 1.0, 1.0) }
        val facade = P23Facade(filesDir = null, nowMs = { now })
        fun call(agent: String, input: Map<String, String>) = facade.invokeTool(AgentToolCall("SearchKnowledge", agent, input), ToolExecutionContext(AgentSkills.byId(agent)!!.permissions, enforceAgentAllowlist = true))
        fun ok(input: Map<String, String>) = (call("learning_researcher", input) as? ToolResult.Success ?: throw AssertionError("${call("learning_researcher", input)}")).output
        fun visible(synthetic: Boolean) { facade.toolBackend.currentSeries = { MarketSeries("EURUSD", Timeframe.D1, candles(10), isSynthetic = synthetic, volumeAvailable = true) } }

        visible(synthetic = false)
        val replay = ok(mapOf("query" to "backtest overfitting probability", "limit" to "3"))
        assertEquals((start + 10 * day).toString(), replay["asOfMs"])
        assertFalse(replay.getValue("refs"), replay.getValue("refs").contains("#pbo"))
        assertTrue(replay["hidden"], replay.getValue("hidden").contains(KnowledgeVault.LATER))
        visible(synthetic = true)
        val present = ok(mapOf("query" to "backtest overfitting probability", "limit" to "3"))
        assertTrue(present.getValue("refs"), present.getValue("refs").split(",").first() == "fot-core@1#pbo")
        assertTrue(present.getValue("results").contains("Evidence: Published study"))
        assertEquals("none", ok(mapOf("query" to "zzzz"))["results"])
        assertEquals("none", ok(mapOf("query" to "zzzz"))["hidden"])
        assertTrue(call("learning_researcher", mapOf("query" to "x y", "subject" to "GOSSIP")) is ToolResult.Failure)
        assertTrue("not allowed for this role", call("risk_analyst", mapOf("query" to "costs")) is ToolResult.Failure)
        assertNotNull(call("independent_critic", mapOf("query" to "costs", "subject" to "NEGATIVE")) as? ToolResult.Success)
    }
}
