package com.fot.core.p23.qx

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.ai.*
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StrategyLifecycle
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class QxAiDiscoveryTest {
    private val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_RSI_CONFIRM, 12, 40, 14, 55, 1.5, 2.0,
        "An EMA crossover with momentum confirmation may improve cost-adjusted expectancy.",
        "The apparent effect may reflect a trending regime.")
    private val payload = Json.encodeToString(QxStrategyRecipe.serializer(), recipe)

    private fun response(request: AiExecutionRequest, raw: String = payload,
                         model: String = "user/model", fallback: List<String> = emptyList(),
                         privacy: Boolean = true) = AiExecutionResult(
        requestId = request.requestId, taskKind = request.taskKind, modelId = model,
        status = AiExecutionStatus.OK, content = raw, fallbackChain = fallback,
        auditId = "fixture-audit", privacyApplied = PrivacyApplied(true, privacy, true, privacy, privacy, "fixture"),
    )

    private fun propose(execute: (AiExecutionRequest) -> AiExecutionResult) =
        QxAiDiscovery.propose("fixture", "XAUUSD", Timeframe.M5, "user/model",
            "Compare momentum strategies after costs", "request-1", execute)

    @Test fun exactModelProducesBoundDraftWithoutTools() {
        val result = propose { r ->
            assertEquals("user/model", r.modelOverride)
            assertFalse(r.privacy.allowFallbacks)
            assertFalse(r.allowTools)
            assertTrue(r.privacy.zeroDataRetention)
            response(r)
        } as QxDiscoveryResult.Proposed
        assertEquals(recipe, result.draft.recipe)
        assertEquals("fixture", result.draft.datasetId)
        val strategy = QxRecipeCompiler.compile(result.draft, AssetClass.METAL, 1800000000000L)
        assertEquals(StrategyLifecycle.DRAFT, strategy.lifecycle)
        assertTrue(StrategyValidator.validate(strategy).isEmpty())
        assertNull(strategy.ownerApproval)
        assertNull(strategy.shortEntryRules)
    }

    @Test fun malformedExtraUnsafeAndOutOfBoundsFieldsRejected() {
        val extra = payload.dropLast(1) + ",\"code\":\"execute\"}"
        val unsafe = Json.encodeToString(QxStrategyRecipe.serializer(), recipe.copy(hypothesis = "Guaranteed profit without testing or any independent validation."))
        val badPeriods = Json.encodeToString(QxStrategyRecipe.serializer(), recipe.copy(fastPeriod = 100))
        for (raw in listOf("not json", extra, unsafe, badPeriods)) {
            assertTrue(propose { response(it, raw) } is QxDiscoveryResult.Blocked)
        }
    }

    @Test fun offGridStopOrTargetRejectedAsFakeNovelty() {
        for (bad in listOf(recipe.copy(atrMultiple = 1.50001), recipe.copy(targetR = 2.05), recipe.copy(atrMultiple = 1.500000000001))) {
            val raw = Json.encodeToString(QxStrategyRecipe.serializer(), bad)
            assertTrue(propose { response(it, raw) } is QxDiscoveryResult.Blocked)
        }
        val onGrid = Json.encodeToString(QxStrategyRecipe.serializer(), recipe.copy(atrMultiple = 2.3, targetR = 2.9))
        assertTrue(propose { response(it, onGrid) } is QxDiscoveryResult.Proposed)
        assertTrue(QxAiDiscovery.onGrid(0.8) && QxAiDiscovery.onGrid(3.0) && !QxAiDiscovery.onGrid(Double.NaN))
    }

    @Test fun noSilentModelChangeOrUnverifiedPrivacy() {
        assertTrue(propose { response(it, model = "other/model") } is QxDiscoveryResult.Blocked)
        assertTrue(propose { response(it, fallback = listOf("other/model")) } is QxDiscoveryResult.Blocked)
        assertTrue(propose { response(it, privacy = false) } is QxDiscoveryResult.Blocked)
    }

    @Test fun configurationKeyTracksRulesNotProse() {
        assertEquals(recipe.configurationKey(), recipe.copy(alternative = "Another plausible regime-dependent explanation.").configurationKey())
        assertNotEquals(recipe.configurationKey(), recipe.copy(fastPeriod = 13).configurationKey())
    }
}
