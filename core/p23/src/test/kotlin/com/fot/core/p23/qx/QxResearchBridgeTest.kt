package com.fot.core.p23.qx

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.*
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.*
import org.junit.Test

class QxResearchBridgeTest {
    private val start = 1_800_000_000_000L
    private val step = 300_000L
    private val bars = (0 until 900).map { i ->
        val price = 100.0 + i * 0.1
        Candle(start + i * step, price, price + 1, price - 1, price + 0.2, 0.0)
    }
    private val source = DatasetSource.Catalog("fixture", start, start + 799 * step)
    private fun bridge(synthetic: Boolean = false, licence: String = "TEST_FIXTURE") : QxResearchBridge {
        val series = MarketSeries("XAUUSD", Timeframe.M5, bars, isSynthetic = synthetic,
            volumeAvailable = false, datasetId = "fixture")
        val p = DatasetProvenance("fixture", "Historical test fixture", 2,
            DatasetFingerprint.v2(bars, 5, false), licence, synthetic)
        return QxResearchBridge(DatasetSourceResolver(CatalogDatasetProvider { CatalogLoad.Found(series, p) }))
    }
    private fun request() = QxResearchRequest(source, QxResearchIdea.ATR_STOP_COMPARISON,
        AssetClass.METAL, ExecutionCosts(spreadTicks = 2.0, tickSize = 0.01, slippagePct = 0.01),
        reservedFromMs = start + 800 * step, frozenAtMs = start + 901 * step)

    @Test fun timeExitIsFrozenAndCannotSilentlyChangeOnResume() {
        val b = bridge()
        fun spec(bars: Int?) = (b.prepare(request().copy(maxHoldingBars = bars)) as QxResearchPreparation.Ready).spec
        val legacy = spec(null)
        val bounded = spec(12)
        assertEquals(12, bounded.maxHoldingBars)
        assertNotEquals(legacy.hash(), bounded.hash())
        assertNotEquals(bounded.hash(), spec(13).hash())
        assertEquals(legacy.hash(), bounded.copy(maxHoldingBars = null).hash())
        assertTrue(b.prepare(request().copy(maxHoldingBars = 0)) is QxResearchPreparation.Blocked)
    }

    @Test fun freezesTwoExistingStrategiesOnExplicitDevelopmentWindow() {
        val r = request()
        val a = bridge().prepare(r) as QxResearchPreparation.Ready
        val b = bridge().prepare(r) as QxResearchPreparation.Ready
        assertEquals(800, a.developmentBars)
        assertEquals(source, a.spec.dataset)
        assertEquals(2, a.spec.allVariants.size)
        assertEquals(a.datasetFingerprint, a.spec.expectedDatasetFingerprint)
        assertEquals(DatasetFingerprint.v2(bars.take(800), 5, false), a.datasetFingerprint)
        assertTrue(a.spec.hypothesis.frozenBeforeValidation)
        assertEquals(a.spec.hash(), b.spec.hash())
        val alternative = bridge().prepare(r.copy(idea = QxResearchIdea.STRUCTURE_MOMENTUM_COMPARISON)) as QxResearchPreparation.Ready
        assertNotEquals(a.spec.hash(), alternative.spec.hash())
        assertNotEquals(a.spec.strategy.id, alternative.spec.strategy.id)
    }

    @Test fun rejectsUnboundedOverlappingAndTooShortRanges() {
        val r = request()
        for (invalid in listOf(
            r.copy(selection = source.copy(toMs = null)),
            r.copy(reservedFromMs = start + 799 * step + 1),
            r.copy(selection = source.copy(toMs = start + 100 * step)),
            r.copy(assetClass = AssetClass.UNKNOWN),
            r.copy(costs = ExecutionCosts(slippagePct = 0.0)),
        )) assertTrue(bridge().prepare(invalid) is QxResearchPreparation.Blocked)
    }

    @Test fun missingSyntheticAndUnknownLicenceDoNotProduceResearchSpec() {
        val missing = QxResearchBridge(DatasetSourceResolver(CatalogDatasetProvider { CatalogLoad.Missing }))
        assertTrue(missing.prepare(request()) is QxResearchPreparation.Blocked)
        assertTrue(bridge(synthetic = true).prepare(request()) is QxResearchPreparation.Blocked)
        assertTrue(bridge(licence = "UNKNOWN").prepare(request()) is QxResearchPreparation.Blocked)
    }

    @Test fun frozenPlanSurvivesReopeningAndRejectsChangedSource() {
        val dir = java.nio.file.Files.createTempDirectory("qx-frozen-test").toFile()
        try {
            val store = QxFrozenPlanStore(dir, bridge())
            val saved = store.freeze(request()) as QxPlanResult.Saved
            assertEquals(listOf(saved.plan.specHash), store.ids())
            assertEquals(saved.plan, (store.freeze(request()) as QxPlanResult.Saved).plan)
            val reopened = QxFrozenPlanStore(dir, bridge())
            val restored = reopened.restore(saved.plan.specHash) as QxPlanResult.Ready
            assertEquals(saved.plan.specHash, restored.prepared.spec.hash())
            assertTrue(QxFrozenPlanStore(dir, bridge(licence = "UNKNOWN")).restore(saved.plan.specHash) is QxPlanResult.Blocked)
            assertTrue(reopened.restore("../outside") is QxPlanResult.Blocked)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aiDraftFreezesAndRestoresWithDatasetIdentity() {
        val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 12, 40, 14, 50, 1.5, 2.0,
            "An EMA crossover may improve cost-adjusted expectancy over the baseline.",
            "Trend conditions may explain the apparent effect.")
        val draft = QxAiDraft("fixture", "XAUUSD", Timeframe.M5, "user/model", "fixture-audit", recipe)
        val r = request().copy(aiDraft = draft)
        val a = bridge().prepare(r) as QxResearchPreparation.Ready
        assertEquals("qx.ai.ema_cross", a.spec.strategy.id)
        assertEquals("qx-ai-recipe-v1", a.spec.hypothesis.templateId)
        assertEquals(a.datasetFingerprint, a.spec.expectedDatasetFingerprint)
        assertTrue(bridge().prepare(r.copy(aiDraft = draft.copy(datasetId = "other"))) is QxResearchPreparation.Blocked)
        val dir = java.nio.file.Files.createTempDirectory("qx-ai-frozen").toFile()
        try {
            val saved = QxFrozenPlanStore(dir, bridge()).freeze(r) as QxPlanResult.Saved
            val restored = QxFrozenPlanStore(dir, bridge()).restore(saved.plan.specHash) as QxPlanResult.Ready
            assertEquals(a.spec.hash(), restored.prepared.spec.hash())
        } finally { dir.deleteRecursively() }
    }

    @Test fun everyTargetThatARuleMayHaveCanBeTested() {
        for (target in listOf(1.5, 1.7, 2.0, 3.0)) {
            val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 12, 40, 14, 50, 1.5, target,
                "An EMA crossover may improve cost-adjusted expectancy over the baseline.",
                "Trend conditions may explain the apparent effect.")
            val spec = (bridge().prepare(request().copy(aiDraft = QxAiDraft("fixture", "XAUUSD", Timeframe.M5, "user/model", "fixture-audit", recipe), design = 2)) as QxResearchPreparation.Ready).spec
            assertEquals(9, spec.stabilityGrid.size)
            for (v in spec.allVariants + spec.stabilityGrid) assertEquals("target $target, ${v.label}", emptyList<String>(), com.fot.core.strategy.builder.StrategyValidator.validate(v.definition))
            // Only a neighbour may have a smaller target. The rule itself keeps its limits, and it is the middle of its neighbours.
            assertEquals(1.5, spec.strategy.riskRequirements.minRiskReward, 0.0)
            assertEquals(1, spec.stabilityGrid.count { it.definition == spec.strategy })
        }
    }

    @Test fun aFormulaIsFrozenAndVolumeNeedsExchangeData() {
        val recipe = QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, 1.5, 2.0,
            "A close far above its recent mean may continue in the same direction.",
            "Trend conditions may explain the apparent effect.", "delta(close, 5)", 60, 1.0)
        val draft = QxAiDraft("fixture", "XAUUSD", Timeframe.M5, "user/model", "fixture-audit", recipe)
        val ready = bridge().prepare(request().copy(aiDraft = draft)) as QxResearchPreparation.Ready
        assertEquals("qx.ai.factor_score", ready.spec.strategy.id)
        val volume = bridge().prepare(request().copy(aiDraft = draft.copy(recipe = recipe.copy(formula = "mean(volume, 5)"))))
        assertTrue((volume as QxResearchPreparation.Blocked).reason.contains("exchange-reported volume"))
        val dir = java.nio.file.Files.createTempDirectory("qx-factor-frozen").toFile()
        try {
            val saved = QxFrozenPlanStore(dir, bridge()).freeze(request().copy(aiDraft = draft)) as QxPlanResult.Saved
            val restored = QxFrozenPlanStore(dir, bridge()).restore(saved.plan.specHash) as QxPlanResult.Ready
            assertEquals(ready.spec.hash(), restored.prepared.spec.hash())
        } finally { dir.deleteRecursively() }
    }

    private fun batchDraft() = QxAiDraft("fixture", "XAUUSD", Timeframe.M5, "user/model", "fixture-audit",
        QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 12, 40, 14, 50, 1.5, 2.0,
            "An EMA crossover may improve cost-adjusted expectancy over the baseline.",
            "Trend conditions may explain the apparent effect."))

    private fun batchDossier(id: String, status: com.fot.core.p23.v4.protocol.ProtocolRunStatus) =
        com.fot.core.p23.v4.protocol.ResearchDossier(
            runId = "fixture-run", specHash = id, protocolVersion = "fixture", status = status,
            hypothesisId = "fixture-h", researchQuestion = "Fixture", strategyVersion = "1", policyVersion = "fixture",
            seed = 1L, dataset = null, licenceCap = null, summary = "Fixture", steps = emptyList(),
            verdicts = emptyList(), stopReasons = emptyList(), downgradeReasons = emptyList(),
            regimeTable = emptyList(), attribution = emptyMap(), comparison = emptyList(), experimentId = null,
            runCardHash = null, claimId = null, tierOutcome = null, draftVersionId = null, limitations = emptyList())

    @Test fun batchCountsDuplicateProposalsButRunsOnlyOnePlan() {
        val dir = java.nio.file.Files.createTempDirectory("qx-batch").toFile()
        try {
            val b = bridge()
            var calls = 0
            var runs = 0
            val loop = QxDiscoveryLoop(java.io.File(dir, "batches"), b, QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, _ -> calls++; QxDiscoveryResult.Proposed(batchDraft()) },
                runPlan = { id, _ -> runs++; batchDossier(id, com.fot.core.p23.v4.protocol.ProtocolRunStatus.COMPLETE) })
            val created = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 3) as QxBatchResult.Saved
            assertEquals(0, calls)
            val done = loop.run(created.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) as QxBatchResult.Saved
            assertEquals(3, calls)
            assertEquals(1, runs)
            assertEquals(listOf(QxAttemptState.COMPLETE, QxAttemptState.DUPLICATE, QxAttemptState.DUPLICATE), done.batch.attempts.map { it.state })
            assertTrue(done.batch.finished)
            loop.run(created.batch.id, com.fot.core.p23.v4.OptimizationCancellation())
            assertEquals(3, calls)
            assertEquals(1, runs)
        } finally { dir.deleteRecursively() }
    }

    @Test fun incompleteProtocolResumesFrozenPlanWithoutAnotherModelCall() {
        val dir = java.nio.file.Files.createTempDirectory("qx-batch-resume").toFile()
        try {
            val b = bridge()
            var calls = 0
            val runIds = mutableListOf<String>()
            fun open() = QxDiscoveryLoop(java.io.File(dir, "batches"), b, QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, _ -> calls++; QxDiscoveryResult.Proposed(batchDraft()) },
                runPlan = { id, _ ->
                    runIds += id
                    batchDossier(id, if (runIds.size == 1) com.fot.core.p23.v4.protocol.ProtocolRunStatus.INCOMPLETE
                        else com.fot.core.p23.v4.protocol.ProtocolRunStatus.COMPLETE)
                })
            val created = open().create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            val paused = open().run(created.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) as QxBatchResult.Saved
            assertEquals(QxAttemptState.PAUSED, paused.batch.attempts.single().state)
            val finished = open().run(created.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) as QxBatchResult.Saved
            assertTrue(finished.batch.finished)
            assertEquals(1, calls)
            assertEquals(2, runIds.size)
            assertEquals(runIds.first(), runIds.last())
        } finally { dir.deleteRecursively() }
    }

    @Test fun interruptedModelAttemptIsCountedAndNeverSilentlyRetried() {
        val dir = java.nio.file.Files.createTempDirectory("qx-batch-interrupt").toFile()
        try {
            val b = bridge()
            var calls = 0
            val loop = QxDiscoveryLoop(java.io.File(dir, "batches"), b, QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, _ -> calls++; error("fixture interrupted") },
                runPlan = { _, _ -> error("must not run") })
            assertTrue(loop.create(request(), "user/model", "Compare cost-adjusted strategies", 4) is QxBatchResult.Blocked)
            val created = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            val stopped = loop.run(created.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) as QxBatchResult.Saved
            assertEquals(QxAttemptState.INTERRUPTED, stopped.batch.attempts.single().state)
            assertTrue(stopped.batch.finished)
            loop.run(created.batch.id, com.fot.core.p23.v4.OptimizationCancellation())
            assertEquals(1, calls)
        } finally { dir.deleteRecursively() }
    }

    @Test fun discoveryMemorySurvivesNewBatchAndAllowsChangedPremise() {
        val dir = java.nio.file.Files.createTempDirectory("qx-cross-batch").toFile()
        try {
            val b = bridge()
            var runs = 0
            var latestGoal = ""
            fun open() = QxDiscoveryLoop(java.io.File(dir, "batches"), b,
                QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, goal -> latestGoal = goal; QxDiscoveryResult.Proposed(batchDraft()) },
                runPlan = { id, _ -> runs++; batchDossier(id, com.fot.core.p23.v4.protocol.ProtocolRunStatus.COMPLETE) })
            val first = open().create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            open().run(first.batch.id, com.fot.core.p23.v4.OptimizationCancellation())
            assertEquals(1, runs)
            val second = open().create(request().copy(frozenAtMs = request().frozenAtMs + 1),
                "user/model", "Find another robust trading hypothesis", 1) as QxBatchResult.Saved
            val result = open().run(second.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) as QxBatchResult.Saved
            assertEquals(QxAttemptState.DUPLICATE, result.batch.attempts.single().state)
            assertEquals(first.batch.id, result.batch.attempts.single().duplicateOfBatchId)
            assertEquals(1, runs)
            assertTrue(latestGoal.contains("EMA_CROSS"))
            val changed = open().create(request().copy(costs = request().costs.copy(spreadTicks = 3.0)),
                "user/model", "Compare under changed transaction costs", 1) as QxBatchResult.Saved
            open().run(changed.batch.id, com.fot.core.p23.v4.OptimizationCancellation())
            assertEquals(2, runs)
        } finally { dir.deleteRecursively() }
    }

    @Test fun corruptCrossBatchMemoryBlocksBeforeExternalCall() {
        val dir = java.nio.file.Files.createTempDirectory("qx-cross-batch-corrupt").toFile()
        try {
            val b = bridge()
            val journals = java.io.File(dir, "batches")
            var calls = 0
            val loop = QxDiscoveryLoop(journals, b, QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, _ -> calls++; QxDiscoveryResult.Proposed(batchDraft()) },
                runPlan = { _, _ -> error("must not run") })
            val first = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            val second = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            java.io.File(journals, first.batch.id + ".json").writeText("corrupted")
            assertTrue(loop.run(second.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) is QxBatchResult.Blocked)
            assertEquals(0, calls)
        } finally { dir.deleteRecursively() }
    }

    @Test fun matchingBatchesReuseNegativeKnowledgeWithoutRepeatingBacktest() {
        val dir = java.nio.file.Files.createTempDirectory("qx-cross-batch").toFile()
        try {
            val b = bridge()
            var runs = 0
            var calls = 0
            var lastGoal = ""
            val loop = QxDiscoveryLoop(java.io.File(dir, "batches"), b,
                QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, goal -> calls++; lastGoal = goal; QxDiscoveryResult.Proposed(batchDraft()) },
                runPlan = { id, _ -> runs++; batchDossier(id, com.fot.core.p23.v4.protocol.ProtocolRunStatus.ABORTED) })
            val first = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            loop.run(first.batch.id, com.fot.core.p23.v4.OptimizationCancellation())
            val second = loop.create(request().copy(frozenAtMs = request().frozenAtMs + 1),
                "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            val result = loop.run(second.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) as QxBatchResult.Saved
            assertEquals(QxAttemptState.DUPLICATE, result.batch.attempts.single().state)
            assertTrue(lastGoal.contains("ABORTED"))
            assertEquals(2, calls)
            assertEquals(1, runs)
            val different = loop.create(request().copy(costs = request().costs.copy(spreadTicks = 3.0)),
                "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            loop.run(different.batch.id, com.fot.core.p23.v4.OptimizationCancellation())
            assertEquals(2, runs)
        } finally { dir.deleteRecursively() }
    }

    @Test fun corruptPriorBatchDoesNotSilentlyEraseAttemptHistory() {
        val dir = java.nio.file.Files.createTempDirectory("qx-corrupt-history").toFile()
        try {
            val b = bridge()
            val journals = java.io.File(dir, "batches")
            var calls = 0
            val loop = QxDiscoveryLoop(journals, b, QxFrozenPlanStore(java.io.File(dir, "plans"), b),
                propose = { _, _, _ -> calls++; QxDiscoveryResult.Proposed(batchDraft()) },
                runPlan = { _, _ -> error("must not run") })
            val first = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            val second = loop.create(request(), "user/model", "Compare cost-adjusted strategies", 1) as QxBatchResult.Saved
            java.io.File(journals, first.batch.id + ".json").writeText("broken journal")
            assertTrue(loop.run(second.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) is QxBatchResult.Blocked)
            assertTrue(loop.run(second.batch.id, com.fot.core.p23.v4.OptimizationCancellation()) is QxBatchResult.Blocked)
            assertEquals(0, calls)
        } finally { dir.deleteRecursively() }
    }

    @Test fun backupAloneCannotReplayAPotentiallyChargedRequest() {
        val dir = java.nio.file.Files.createTempDirectory("qx-primary-loss").toFile()
        try {
            val b = bridge()
            var calls = 0
            val journals = dir.resolve("batches")
            val loop = QxDiscoveryLoop(journals, b, QxFrozenPlanStore(dir.resolve("plans"), b),
                propose = { _, _, _ -> calls++; error("must not dispatch") },
                runPlan = { _, _ -> error("must not run") })
            val created = loop.create(request(), "user/model", "Test recovery after restart", 1) as QxBatchResult.Saved
            val id = created.batch.id
            assertTrue(journals.resolve("$id.json").renameTo(journals.resolve("$id.json.bak1")))
            assertTrue(id in loop.ids())
            assertTrue(loop.run(id, com.fot.core.p23.v4.OptimizationCancellation()) is QxBatchResult.Blocked)
            assertEquals(0, calls)
        } finally { dir.deleteRecursively() }
    }

    @Test fun validEnvelopeWithInvalidAttemptBudgetCannotDispatch() {
        val dir = java.nio.file.Files.createTempDirectory("qx-journal-budget").toFile()
        try {
            val b = bridge()
            val journals = dir.resolve("batches")
            val loop = QxDiscoveryLoop(journals, b, QxFrozenPlanStore(dir.resolve("plans"), b),
                propose = { _, _, _ -> error("must not dispatch") },
                runPlan = { _, _ -> error("must not run") })
            val batch = (loop.create(request(), "user/model", "Test guarded recovery", 2) as QxBatchResult.Saved).batch
            val storage = com.fot.core.p23.storage.P23JsonStore(journals.resolve(batch.id + ".json"),
                QxDiscoveryBatch.serializer())
            assertTrue(storage.save(batch.copy(maxAttempts = 20)))
            assertTrue(loop.load(batch.id) is QxBatchResult.Blocked)
        } finally { dir.deleteRecursively() }
    }

    @Test fun earlierFrozenBoundarySurvivesRestartAndCannotBeMovedForwardByChangingCosts() {
        val dir = java.nio.file.Files.createTempDirectory("qx-reserved").toFile()
        try {
            val b = bridge()
            val plans = dir.resolve("plans")
            val r = request()
            val saved = QxFrozenPlanStore(plans, b).freeze(r) as QxPlanResult.Saved
            val reopened = QxFrozenPlanStore(plans, b)
            assertEquals(r.reservedFromMs, reopened.developmentLimit("fixture"))
            assertEquals(Long.MAX_VALUE, reopened.developmentLimit("other"))
            val expanded = r.copy(selection = source.copy(toMs = start + 810 * step),
                reservedFromMs = start + 811 * step, costs = r.costs.copy(spreadTicks = 5.0))
            assertTrue(reopened.freeze(expanded) is QxPlanResult.Blocked)
            val loop = QxDiscoveryLoop(dir.resolve("batches"), b, reopened,
                propose = { _, _, _ -> error("no request") }, runPlan = { _, _ -> error("no run") })
            assertTrue(loop.create(expanded, "user/model", "Test reserved data", 1) is QxBatchResult.Blocked)
            plans.resolve(saved.plan.specHash + ".json").writeText("broken")
            assertNull(reopened.developmentLimit("fixture"))
            assertTrue(reopened.freeze(expanded) is QxPlanResult.Blocked)
        } finally { dir.deleteRecursively() }
    }

    @Test fun fingerprintAndReservedBoundaryAffectFrozenSpecHash() {
        val a = bridge().prepare(request()) as QxResearchPreparation.Ready
        val b = bridge().prepare(request().copy(reservedFromMs = start + 801 * step)) as QxResearchPreparation.Ready
        assertNotEquals(a.spec.hash(), b.spec.hash())
        assertNotEquals(a.spec.hash(), a.spec.copy(expectedDatasetFingerprint = "different").hash())
        assertNotEquals(a.spec.hash(), a.spec.copy(expectedDatasetFingerprint = null).hash())
    }
}
