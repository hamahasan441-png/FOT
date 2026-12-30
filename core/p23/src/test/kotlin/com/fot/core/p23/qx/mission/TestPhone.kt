package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.factory.ArtifactFactory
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
import com.fot.core.p23.marketdata.catalog.SideBySide
import com.fot.core.p23.omega.dna.SearchStore
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ResearchProtocol
import org.junit.Test
import java.io.File
import java.util.Random

/** One installation. [open] again reads the same files, as after a restart. */
internal class TestPhone(val dir: File, private val stored: () -> Long = { 0L }, private val now: () -> Long = { NOW }) {
    val catalog = FileDatasetCatalog(File(dir, "catalog"))
    val missions = MissionStore(File(dir, "missions"))
    val bridge = QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog)))
    val plans = QxFrozenPlanStore(File(dir, "plans"), bridge, missions::developmentLimit, catalog::researchScope, catalog::coverageEnd)
    val memory = ResearchMemoryStore(File(dir, "memory.json")) { now() }
    val experiments = ImmutableExperimentStore(File(dir, "experiments.json"))
    val trials = TrialRegistry(File(dir, "trials.jsonl")) { 1L }
    val protocol = ResearchProtocol(experiments, memory, ProtocolRunStore(File(dir, "runs.json")), catalog, KnowledgeLedger(memory) { now() }, trials = trials)
    var plansRun = 0
    var asked = ArrayList<String>()
    var answer: () -> QxDiscoveryResult = { QxDiscoveryResult.Blocked("no model") }
    val artifacts = ArtifactFactory(File(dir, "artifacts.json"), { AgentToolCatalog.all }) { now() }
    val calendar = com.fot.core.p23.marketdata.news.EconomicCalendar(File(dir, "news-revisions.json"), now)
    val runner = MissionRunner(missions, catalog, bridge, plans, experiments, memory, trials, { KnowledgeSearchResult(emptyList(), 0, emptyMap()) },
        runPlan = { id, token -> plansRun++; bridge.run((plans.restore(id) as QxPlanResult.Ready).prepared, protocol, ProtocolRunOptions(cancellation = token)) },
        propose = { _, _, goal -> asked += goal; answer() }, nowMs = now, artifacts = artifacts, searches = SearchStore(File(dir, "searches")), storedBytes = stored, calendar = calendar)

    fun open() = TestPhone(dir, stored, now)

    /**
     * Test prices that return to 1000 by the share [pull] of the distance. After [calmFrom] they do not return
     * any more. With [falls] they lose about half of their value from there on, so supports break.
     */
    fun import(bars: Int, pull: Double, seed: Long, calmFrom: Int = bars, synthetic: Boolean = false, name: String = "XAUUSD", falls: Boolean = false,
        timeframe: Timeframe = Timeframe.M5, asset: AssetClass = AssetClass.METAL, runs: Boolean = false,
    ): String {
        val interval = timeframe.minutes * 60_000L
        val first = start - start % interval
        val random = Random(seed)
        var price = 1_000.0
        var way = 0.0
        val text = StringBuilder("timestamp,open,high,low,close,volume\n")
        for (i in 0 until bars) {
            val open = price
            var high = price
            var low = price
            if (runs && i >= calmFrom && (way == 0.0 || random.nextInt(60) == 0)) way = if (random.nextBoolean()) 0.08 else -0.08
            repeat(12) {
                val noise = 0.5 * random.nextGaussian()
                price += when {
                    i < calmFrom -> noise - pull * (price - 1_000.0)
                    runs -> price / 1_000 * (noise + way)
                    falls -> price / 1_000 * (noise - 0.0025)
                    else -> noise
                }
                high = maxOf(high, price)
                low = minOf(low, price)
            }
            text.append("${first + i * interval},$open,$high,$low,$price,100\n")
        }
        val request = CsvImportRequest(instrument = name, assetClass = asset, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = timeframe,
            volumeSemantics = when {
                synthetic -> DatasetVolumeSemantics.SYNTHETIC
                asset == AssetClass.CRYPTO -> DatasetVolumeSemantics.EXCHANGE
                else -> DatasetVolumeSemantics.TICK_COUNT
            }, isSynthetic = synthetic, instrumentType = if (asset == AssetClass.CRYPTO) InstrumentType.SPOT else InstrumentType.CFD)
        return CsvDatasetImporter(catalog).import(text.toString().byteInputStream(), request).let { it as? ImportResult.Success ?: throw AssertionError("$it") }.manifest.datasetId
    }

    /**
     * Test prices of gold and silver, side by side. Both move together. What gold does alone goes away again by the share
     * [pull] of it in every step. Returns the datasets of gold, of silver and of both.
     */
    fun importPair(bars: Int, pull: Double, seed: Long): Triple<String, String, String> {
        val random = Random(seed)
        var both = 1_000.0
        var alone = 0.0
        val gold = StringBuilder("timestamp,open,high,low,close,volume\n")
        val silver = StringBuilder("timestamp,open,high,low,close,volume\n")
        for (i in 0 until bars) {
            val g = DoubleArray(13)
            val s = DoubleArray(13)
            for (k in 0..12) {
                if (k > 0) { both += 0.4 * random.nextGaussian(); alone += 0.4 * random.nextGaussian() - pull * alone }
                g[k] = both + alone
                s[k] = both / 40
            }
            for ((text, p) in listOf(gold to g, silver to s)) text.append("${start + i * step},${p[0]},${p.max()},${p.min()},${p[12]},100\n")
        }
        val request = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
            volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD)
        fun id(r: ImportResult) = (r as? ImportResult.Success ?: throw AssertionError("$r")).manifest.datasetId
        val first = id(CsvDatasetImporter(catalog).import(gold.toString().byteInputStream(), request))
        val other = id(CsvDatasetImporter(catalog).import(silver.toString().byteInputStream(), request.copy(instrument = "XAGUSD")))
        return Triple(first, other, id(SideBySide(catalog).make(first, other)))
    }

    fun create(text: String, budget: MissionBudget = MissionBudget(maxCandidates = 1), model: String = "") =
        runner.create(text, budget, model).let { it as? MissionRunner.Created.Saved ?: throw AssertionError("$it") }.mission

    fun run(id: String, token: OptimizationCancellation = OptimizationCancellation(), changed: (ResearchMission) -> Unit = {}) = runner.run(id, token, changed)!!

    companion object {
        const val NOW = 1_900_000_000_000L
        const val step = 300_000L
        const val start = 1_600_000_000_000L - 1_600_000_000_000L % step
    }
}
