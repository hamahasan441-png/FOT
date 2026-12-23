package com.fot.core.p23

import com.fot.core.autonomous.research.ExperimentAppendResult
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.p23.v4.protocol.DatasetCapability
import com.fot.core.p23.v4.protocol.DossierExporter
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ProtocolRunStatus
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ProtocolStepStatus
import com.fot.core.p23.v4.protocol.ResearchDossier
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.p23.v4.protocol.ResearchProtocolSpec
import com.fot.core.strategy.model.StopRule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

/** V5 R04: the 15-step research protocol and its dossier (`fot-v5/07 §4`). */
class ResearchProtocolTest {
    private val now = 1_797_292_900_000L

    private fun tempDir(): File = Files.createTempDirectory("fot-r04-").toFile()

    private fun protocolCsv(): File {
        val url = javaClass.classLoader.getResource("datasets/SYNTHETIC_eurusd_h1_protocol.csv")
        assertNotNull("committed protocol dataset missing", url)
        return File(url!!.toURI())
    }

    private class Env(
        val dir: File,
        val catalog: FileDatasetCatalog,
        val datasetId: String,
        val experiments: ImmutableExperimentStore,
        val memory: ResearchMemoryStore,
        val ledger: KnowledgeLedger,
        val versions: StrategyVersionStore,
        val runs: ProtocolRunStore,
        val protocol: ResearchProtocol,
    )

    private fun env(dir: File = tempDir(), experimentFile: File = File(dir, "experiments.json"), importDataset: Boolean = true): Env {
        val catalog = FileDatasetCatalog(File(dir, "catalog")) { now }
        val datasetId = if (importDataset) {
            val existing = catalog.list().firstOrNull()
            existing?.datasetId ?: run {
                val r = CsvDatasetImporter(catalog) { now }.importFile(
                    protocolCsv(),
                    CsvImportRequest(
                        instrument = "EURUSD", assetClass = AssetClass.FX, venue = "synthetic", source = "fot-r04-fixture", licence = DatasetLicence.PUBLIC_TERMS,
                        timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = true,
                    ),
                )
                assertTrue("import failed: $r", r is ImportResult.Success)
                (r as ImportResult.Success).manifest.datasetId
            }
        } else ""
        val experiments = ImmutableExperimentStore(experimentFile) { now }
        val memory = ResearchMemoryStore(File(dir, "memory.json"), { now })
        val ledger = KnowledgeLedger(memory) { now }
        val versions = StrategyVersionStore(File(dir, "versions.json")) { now }
        val runs = ProtocolRunStore(File(dir, "protocol-runs.json")) { now }
        val protocol = ResearchProtocol(experiments, memory, runs, catalog, ledger, versions, TrialRegistry(File(dir, "trials/registry.jsonl")) { now }) { now }
        return Env(dir, catalog, datasetId, experiments, memory, ledger, versions, runs, protocol)
    }

    private val base = ResearchStrategyFactory.baseTrend()

    private fun variants(multipliers: List<Double> = listOf(1.0, 1.5, 2.0, 2.5)): List<WalkForwardVariant> = multipliers.map { m ->
        WalkForwardVariant("atr$m", if (m == 1.5) base else base.copy(stopRule = StopRule.AtrMultiple(m, 14)), parameterValues = mapOf("atrStop" to m))
    }

    private fun spec(datasetId: String, required: Set<DatasetCapability> = emptySet(), signalModel: SignalModel? = null) = ResearchProtocolSpec(
        hypothesis = HypothesisTemplates.toHypothesis(HypothesisTemplates.all.first { it.templateId == "stop_loss_model_expectancy" }, now),
        dataset = DatasetSource.Catalog(datasetId),
        strategy = base,
        variants = variants(),
        splitPlan = WalkForwardConfig(inSampleBars = 300, testBars = 100, trainValidationRatios = listOf(0.7), monteCarloRuns = 50),
        requiredCapabilities = required,
        assetClass = AssetClass.FX,
        generatedAtMs = now,
        signalModel = signalModel,
    )

    private val budgets = ResearchLoopBudgets(maxRuntimeMs = 600_000)

    @Test
    fun pinnedDatasetFingerprintMismatchStopsBeforeExperimentExecution() {
        val e = env()
        val d = e.protocol.run(spec(e.datasetId).copy(expectedDatasetFingerprint = "wrong-fingerprint"), budgets)
        assertEquals(ProtocolRunStatus.ABORTED, d.status)
        assertTrue(d.steps.any { it.step == 2 && it.reason.contains("DATASET_FINGERPRINT_MISMATCH") })
        assertTrue(d.steps.none { it.step >= 3 })
        assertEquals(0, e.experiments.count())
    }

    @Test
    fun endToEndOnTheCommittedSyntheticDatasetRecordsAllFifteenStepsAndCapsAtT4() {
        val e = env()
        val d = e.protocol.run(spec(e.datasetId), budgets)
        assertEquals(d.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, d.status)
        assertEquals((1..15).toList(), d.steps.map { it.step })
        assertTrue(d.steps.none { it.status == ProtocolStepStatus.STOPPED })
        assertTrue(d.steps.all { it.reason.isNotBlank() && it.recordHash.length == 64 })
        // Synthetic data: the finding is capped at T4 and the reason is stated.
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT.name, d.licenceCap)
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT.name, d.tierOutcome)
        assertTrue(d.downgradeReasons.any { it.contains("Synthetic dataset") })
        assertTrue(d.dataset!!.isSynthetic)
        // Every artefact is linked and stored.
        assertNotNull(e.experiments.find(d.experimentId!!))
        assertTrue(e.memory.cards().any { it.cardHash == d.runCardHash })
        val claim = e.memory.all().single { it.id == d.claimId }
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, claim.tier)
        assertNotNull(claim.evidenceContext)
        assertEquals("EURUSD", claim.evidenceContext!!.instrument)
        // Step 15: a draft, never submitted or promoted.
        val draft = e.versions.find(d.draftVersionId!!)
        assertNotNull(draft)
        assertTrue(draft!!.versionId.contains("-r04-"))
        assertEquals("DRAFT", draft.state.name)
        // Every verdict names its policy.
        assertTrue(d.verdicts.isNotEmpty())
        assertTrue(d.verdicts.all { it.policyVersion.isNotBlank() })
        assertTrue(d.noPromotion && d.simulatedOnly)
        assertEquals(d, ResearchDossier.fromJson(d.toJson()))
        assertEquals(d.dossierHash, d.withHash().dossierHash)
        val md = DossierExporter.toMarkdown(d)
        assertTrue(md.contains("No promotion"))
        assertTrue(md.contains("| 15 | Improvement proposal |"))
    }

    @Test
    fun mixedVariantWfoCannotEstablishAiCandidateSuperiority() {
        val e = env()
        val baseSpec = spec(e.datasetId)
        val d = e.protocol.run(baseSpec.copy(hypothesis = baseSpec.hypothesis.copy(templateId = "qx-ai-recipe-v1")), budgets)
        assertEquals(d.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, d.status)
        assertTrue(d.verdicts.any { it.name == "CANDIDATE_BASELINE_COMPARISON" && it.outcome == "INCONCLUSIVE" })
        assertEquals("INCONCLUSIVE", e.experiments.find(d.experimentId!!)!!.verdict)
        assertTrue(d.downgradeReasons.any { it.contains("matched candidate-versus-baseline") })
        assertTrue(d.noPromotion)
    }

    @Test
    fun identicalFixedStrategiesHaveZeroPairedDifferenceAndKeepResearchGate() {
        val e = env()
        val original = spec(e.datasetId)
        val fixed = original.copy(hypothesis = original.hypothesis.copy(templateId = "qx-ai-recipe-v1"),
            variants = listOf(WalkForwardVariant("baseline", base), WalkForwardVariant("candidate", base)),
            maxHoldingBars = 12)
        val dossier = e.protocol.run(fixed, budgets)
        val paired = dossier.verdicts.single { it.name == "FIXED_PAIR_NET_RETURN_PP" }
        assertEquals(paired.reason, "RECORDED", paired.outcome)
        assertEquals(0.0, paired.value!!, 0.0)
        assertTrue(paired.sampleSize!! >= 2)
        assertEquals("INCONCLUSIVE", e.experiments.find(dossier.experimentId!!)!!.verdict)
    }

    @Test
    fun capabilityMismatchStopsAtStepTwoWithAStatedReason() {
        val e = env()
        val d = e.protocol.run(spec(e.datasetId, required = setOf(DatasetCapability.BOOK_DEPTH)), budgets)
        assertEquals(ProtocolRunStatus.ABORTED, d.status)
        assertEquals(2, d.steps.size)
        assertEquals(ProtocolStepStatus.STOPPED, d.steps.last().status)
        assertTrue(d.steps.last().reason, d.steps.last().reason.startsWith("CAPABILITY_MISMATCH"))
        assertTrue(d.steps.last().reason.contains("BOOK_DEPTH"))
        assertNull(d.experimentId)
        assertNull(d.claimId)
        assertTrue(DossierExporter.toMarkdown(d).contains("NOT RUN"))
    }

    @Test
    fun lookAheadAbortsTheRunAtStepEightAndNothingIsRecorded() {
        val peeking = SignalModel { c -> List(c.size) { i -> StrategySignal(i, c[i].openTimeEpochMs, longEntry = i + 1 < c.size && c[i + 1].close > c[i].close) } }
        val e = env()
        val d = e.protocol.run(spec(e.datasetId, signalModel = peeking), budgets)
        assertEquals(ProtocolRunStatus.ABORTED, d.status)
        assertEquals(8, d.steps.size)
        assertEquals(ProtocolStepStatus.INCONCLUSIVE, d.steps[3].status)
        assertEquals(ProtocolStepStatus.STOPPED, d.steps.last().status)
        assertTrue(d.steps.last().reason, d.steps.last().reason.startsWith("LEAKAGE_DETECTED"))
        assertNull(d.experimentId)
        assertTrue(e.memory.all().none { it.tier != null })
    }

    @Test
    fun resumeAfterSimulatedProcessDeathReproducesEveryStepHash() {
        val reference = env().let { it.protocol.run(spec(it.datasetId), budgets) }

        val dir = tempDir()
        val first = env(dir)
        val halted = first.protocol.run(spec(first.datasetId), budgets, ProtocolRunOptions(haltAfterStep = 7))
        assertEquals(ProtocolRunStatus.INCOMPLETE, halted.status)
        assertEquals(7, halted.steps.size)
        assertEquals(7, ProtocolRunStore(File(dir, "protocol-runs.json")).get(halted.runId)!!.steps.size)

        val resumedEnv = env(dir) // new process: every store reloaded from disk
        val resumed = resumedEnv.protocol.run(spec(resumedEnv.datasetId), budgets)
        assertEquals(resumed.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, resumed.status)
        assertEquals(reference.steps.map { it.recordHash }, resumed.steps.map { it.recordHash })
        assertEquals(reference.specHash, resumed.specHash)
    }

    /** Numbers in the records are written the same way on an English, a German and a Kurdish phone. */
    @Test
    fun theLanguageOfThePhoneChangesNoRecord() {
        fun records() = env().let { it.protocol.run(spec(it.datasetId), budgets) }.steps.map { it.recordHash }
        val reference = records()
        val before = Locale.getDefault()
        try {
            for (tag in listOf("ckb-IQ", "de-DE")) { Locale.setDefault(Locale.forLanguageTag(tag)); assertEquals(tag, reference, records()) }
        } finally { Locale.setDefault(before) }
    }

    @Test
    fun aPlanOfAnEarlierVersionOfTheAppRunsAgainAndItsOldRecordStays() {
        val e = env()
        val hash = spec(e.datasetId).hash()
        val sample = env().let { it.protocol.run(spec(it.datasetId), budgets); it.experiments.all().single() }
        val old = sample.copy(experimentId = ResearchProtocol.experimentId(hash, 1), summary = "written by an earlier version", recordHash = "")
        assertTrue(e.experiments.append(old) is ExperimentAppendResult.Ok)
        assertEquals("written by an earlier version", ResearchProtocol.experiment(e.experiments, hash)!!.summary)
        val d = e.protocol.run(spec(e.datasetId), budgets)
        assertEquals(d.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, d.status)
        assertEquals(d.experimentId, ResearchProtocol.experiment(e.experiments, hash)!!.experimentId)
        assertEquals("written by an earlier version", e.experiments.find(old.experimentId)!!.summary)
        assertEquals(2, e.experiments.count())
    }

    @Test
    fun theSameSpecReproducesTheSameDossierAndARerunIsIdempotent() {
        val a = env().let { it.protocol.run(spec(it.datasetId), budgets) }
        val e = env()
        val b = e.protocol.run(spec(e.datasetId), budgets)
        assertEquals(a.steps, b.steps)
        assertEquals(a.verdicts, b.verdicts)
        // Rerun in the same stores: same records, no duplicate claim, experiment or draft.
        val again = e.protocol.run(spec(e.datasetId), budgets)
        assertEquals(ProtocolRunStatus.COMPLETE, again.status)
        assertEquals(b.steps.map { it.recordHash }, again.steps.map { it.recordHash })
        assertEquals(b.claimId, again.claimId)
        assertEquals(1, e.memory.all().count { it.runId == b.runId && it.tier != null })
        assertEquals(b.draftVersionId, again.draftVersionId)
    }

    @Test
    fun aPersistenceFailureAtStepTwelveAbortsWithoutAnyTierChange() {
        val dir = tempDir()
        val blocked = File(dir, "experiments-is-a-directory").apply { mkdirs(); File(this, "x").writeText("x") }
        val e = env(dir, experimentFile = blocked)
        val d = e.protocol.run(spec(e.datasetId), budgets)
        assertEquals(ProtocolRunStatus.ABORTED, d.status)
        assertEquals(12, d.steps.size)
        assertTrue(d.steps.last().reason, d.steps.last().reason.startsWith("PERSISTENCE_FAILURE"))
        assertNull(d.claimId)
        assertNull(d.tierOutcome)
        assertTrue(e.memory.all().none { it.tier != null })
    }

    @Test
    fun aZeroExperimentBudgetStopsAtStepThreeAndUnfrozenCriteriaStopAtStepOne() {
        val e = env()
        val d = com.fot.core.p23.v4.V4AutonomousResearchLoop.runProtocol(e.protocol, spec(e.datasetId), ResearchLoopBudgets(maxExperiments = 0, maxRuntimeMs = 600_000))
        assertEquals(3, d.steps.size)
        assertTrue(d.steps.last().reason.startsWith("EXPERIMENT_BUDGET_ZERO"))
        val s = spec(e.datasetId)
        val unfrozen = e.protocol.run(s.copy(hypothesis = s.hypothesis.copy(frozenBeforeValidation = false)), budgets)
        assertEquals(1, unfrozen.steps.size)
        assertTrue(unfrozen.steps.single().reason.startsWith("CRITERIA_NOT_FROZEN"))
    }

    @Test
    fun theCommittedExampleDossierMatchesTheSchemaAndTheMarkdownExport() {
        val e = env()
        val d = e.protocol.run(spec(e.datasetId), budgets)
        val schema = Json.parseToJsonElement(repoFile("fot-v5/schemas/research_dossier_v1.schema.json").readText())
        val errors = SchemaCheck.validate(schema, Json.parseToJsonElement(d.toJson()))
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
        val examples = repoFile("fot-v5/delivery/examples")
        val example = File(examples, "R04_example_dossier.json")
        val exampleMd = File(examples, "R04_example_dossier.md")
        // The committed example is this run, byte for byte: regenerate with FOT_WRITE_R04_EXAMPLE=1.
        // When a record changed, raise ResearchProtocol.ENGINE first. Otherwise plans that a phone already tested are refused.
        if (System.getenv("FOT_WRITE_R04_EXAMPLE") == "1") {
            example.writeText(d.toJson() + "\n")
            exampleMd.writeText(DossierExporter.toMarkdown(d))
        }
        val exampleErrors = SchemaCheck.validate(schema, Json.parseToJsonElement(example.readText()))
        assertTrue(exampleErrors.joinToString("\n"), exampleErrors.isEmpty())
        assertEquals(d.dossierHash, ResearchDossier.fromJson(example.readText()).dossierHash)
        assertEquals(DossierExporter.toMarkdown(d), exampleMd.readText())
        // A dossier with a missing required field or a T6 outcome fails the schema.
        val broken = JsonObject(Json.parseToJsonElement(d.toJson()).jsonObject - "specHash")
        assertFalse(SchemaCheck.validate(schema, broken).isEmpty())
        val t6 = JsonObject(Json.parseToJsonElement(d.toJson()).jsonObject + ("tierOutcome" to JsonPrimitive("T6_PRODUCTION_APPROVED")))
        assertFalse(SchemaCheck.validate(schema, t6).isEmpty())
    }

    @Test
    fun theProtocolSourceNeverPromotesNeverNamesT6AndNeverTrades() {
        val dir = repoFile("core/p23/src/main/kotlin/com/fot/core/p23/v4/protocol")
        val text = dir.listFiles()!!.filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val code = text.lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }.joinToString("\n")
        for (forbidden in listOf("T6_", "promote(", "approve(", "submitForApproval", "submitForReview", "placeOrder", "Broker", "LIVE_EXECUTION")) {
            assertFalse("protocol code names $forbidden", code.contains(forbidden))
        }
    }

    @Test
    fun benchmarkProtocolOverheadOverTheEnginesItCalls() {
        assumeTrue(System.getenv("FOT_BENCHMARK") == "1")
        val dir = tempDir()
        val csv = File(dir, "bench.csv")
        val rnd = java.util.Random(7)
        csv.bufferedWriter().use { w ->
            w.write("timestamp,open,high,low,close,volume\n")
            var p = 1.1
            for (i in 0 until 50_000) {
                val o = p
                p *= 1.0 + rnd.nextGaussian() * 0.0012 + if ((i / 400) % 2 == 0) 0.00012 else -0.00012
                val c = p
                w.write("${1_704_067_200_000L + i * 3_600_000L},$o,${maxOf(o, c) + 0.0004},${minOf(o, c) - 0.0004},$c,${1000 + i % 300}\n")
            }
        }
        val catalog = FileDatasetCatalog(File(dir, "catalog")) { now }
        val r = CsvDatasetImporter(catalog) { now }.importFile(csv, CsvImportRequest("EURUSD", AssetClass.FX, "synthetic", "bench", DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = true))
        val id = (r as ImportResult.Success).manifest.datasetId
        val grid = variants((1..20).map { 0.75 + it * 0.125 })
        val s = spec(id).copy(variants = grid, splitPlan = WalkForwardConfig(inSampleBars = 4_000, testBars = 1_000, trainValidationRatios = listOf(0.7), monteCarloRuns = 50))
        val ds = (com.fot.core.autonomous.execution.DatasetSourceResolver(com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider(catalog)).resolve(s.dataset) as com.fot.core.autonomous.execution.DatasetResolveResult.Resolved).dataset
        val req = com.fot.core.autonomous.execution.BacktestLabRequest(strategy = s.strategy, series = ds.series, costs = s.costs, warmUpBars = 50, generatedAtEpochMs = now, provenance = ds.provenance)
        // The engines alone, called as the protocol calls them: full-period backtest, trade analysis, regimes, WFO, stability grid, cost stress.
        fun engines() {
            val full = com.fot.core.autonomous.execution.BacktestLabEngine.run(req)
            com.fot.core.autonomous.research.FailureIntelligence.analyzeBacktestReport(full, ds.series.candles, ds.series.dataWarnings, generatedAtEpochMs = now)
            com.fot.core.autonomous.research.SuccessIntelligence.analyzeTrades(full.trades, com.fot.core.autonomous.research.SuccessContext(full.symbol, full.timeframeLabel, ds.series.candles, generatedAtEpochMs = now))
            val labels = com.fot.core.autonomous.regime.RegimeModels.DEFAULT.classifyAll(ds.series.candles)
            com.fot.core.autonomous.regime.RegimeTransitions.matrix(labels, com.fot.core.autonomous.regime.RegimeModels.DEFAULT.tag, ds.provenance.datasetId)
            com.fot.core.autonomous.execution.WalkForwardOptimizer.run(com.fot.core.autonomous.execution.WalkForwardOptimizationRequest(variants = s.allVariants, series = ds.series, config = s.splitPlan, costs = s.costs, generatedAtEpochMs = now, provenance = ds.provenance))
            s.allVariants.forEach { com.fot.core.autonomous.execution.BacktestLabEngine.run(req.copy(strategy = it.definition)) }
            com.fot.core.autonomous.stats.CostStress.run(s.costs, s.statPolicy, full.trades.size) { c -> com.fot.core.autonomous.execution.BacktestLabEngine.run(req.copy(costs = c)).metrics?.netReturnPct }
        }
        fun timed(block: () -> Unit): Double { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1e6 }
        engines() // JIT warm-up
        var last: ResearchDossier? = null
        val protocolMs = (1..2).minOf { i ->
            val protocol = ResearchProtocol(ImmutableExperimentStore(File(dir, "e$i.json")) { now }, ResearchMemoryStore(File(dir, "m$i.json"), { now }), ProtocolRunStore(File(dir, "r$i.json")), catalog) { now }
            timed { last = protocol.run(s, ResearchLoopBudgets(maxRuntimeMs = 3_600_000)) }
        }
        assertEquals(last!!.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, last!!.status)
        val enginesMs = (1..2).minOf { timed { engines() } }
        val overhead = (protocolMs - enginesMs) / enginesMs * 100
        println("R04 benchmark: protocol ${"%.0f".format(Locale.ROOT, protocolMs)} ms, engines ${"%.0f".format(Locale.ROOT, enginesMs)} ms, overhead ${"%.1f".format(Locale.ROOT, overhead)}%")
        assertTrue("overhead ${"%.1f".format(Locale.ROOT, overhead)}% > 10%", overhead <= 10.0)
    }

    private fun repoFile(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, path)
            if (f.exists()) return f
            dir = dir.parentFile
        }
        error("repo file $path not found")
    }
}

/** A minimal JSON Schema (draft 2020-12 subset) checker: type, required, properties, additionalProperties, enum, not, items, const, minimum. */
internal object SchemaCheck {
    fun validate(schema: JsonElement, value: JsonElement, path: String = "$"): List<String> {
        val s = schema as? JsonObject ?: return emptyList()
        val errors = ArrayList<String>()
        s["type"]?.let { t ->
            val types = if (t is JsonArray) t.map { it.jsonPrimitive.content } else listOf(t.jsonPrimitive.content)
            if (types.none { matches(it, value) }) { errors += "$path: expected ${types.joinToString("|")}"; return errors }
        }
        s["const"]?.let { if (it != value) errors += "$path: expected const $it" }
        s["enum"]?.let { e -> if (e.jsonArray.none { it == value }) errors += "$path: $value not in enum" }
        s["not"]?.let { n -> if (validate(n, value, path).isEmpty()) errors += "$path: matches a forbidden schema" }
        s["minimum"]?.let { m -> (value as? JsonPrimitive)?.doubleOrNull?.let { if (it < m.jsonPrimitive.doubleOrNull!!) errors += "$path: below minimum" } }
        if (value is JsonObject) {
            s["required"]?.jsonArray?.forEach { r -> if (r.jsonPrimitive.content !in value) errors += "$path: missing ${r.jsonPrimitive.content}" }
            val props = s["properties"] as? JsonObject
            value.forEach { (k, v) ->
                val ps = props?.get(k)
                when {
                    ps != null -> errors += validate(ps, v, "$path.$k")
                    s["additionalProperties"] == JsonPrimitive(false) -> errors += "$path: unexpected property $k"
                    s["additionalProperties"] is JsonObject -> errors += validate(s["additionalProperties"]!!, v, "$path.$k")
                }
            }
        }
        if (value is JsonArray) s["items"]?.let { item -> value.forEachIndexed { i, v -> errors += validate(item, v, "$path[$i]") } }
        return errors
    }

    private fun matches(type: String, v: JsonElement): Boolean = when (type) {
        "null" -> v is JsonNull
        "object" -> v is JsonObject
        "array" -> v is JsonArray
        "string" -> v is JsonPrimitive && v.isString
        "boolean" -> v is JsonPrimitive && !v.isString && v.booleanOrNull != null
        "integer" -> v is JsonPrimitive && !v.isString && v.longOrNull != null
        "number" -> v is JsonPrimitive && !v.isString && v.doubleOrNull != null
        else -> false
    }
}
