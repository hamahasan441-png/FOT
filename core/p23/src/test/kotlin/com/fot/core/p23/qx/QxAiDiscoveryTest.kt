package com.fot.core.p23.qx

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgeBrief
import com.fot.core.p23.ai.*
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.MarketDataNeed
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
            "Compare momentum strategies after costs", "request-1", execute = execute)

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

    @Test fun backgroundKnowledgeIsSentAndRecordedAndItsSizeIsLimited() {
        var sent = ""
        fun with(text: String) = QxAiDiscovery.propose("fixture", "XAUUSD", Timeframe.M5, "user/model", "Compare momentum strategies after costs", "request-1",
            KnowledgeBrief(text, listOf("fot-core@1#ema"))) { sent = it.messages.last().content; response(it) }
        assertEquals(listOf("fot-core@1#ema"), (with("- A lagging mean.") as QxDiscoveryResult.Proposed).draft.knowledgeRefs)
        assertTrue(sent.endsWith("Background knowledge:\n- A lagging mean."))
        sent = ""
        assertTrue(with("k".repeat(QxAiDiscovery.MAX_KNOWLEDGE + 1)) is QxDiscoveryResult.Blocked)
        assertEquals("", sent)
        propose { sent = it.messages.last().content; response(it) }
        assertFalse(sent.contains("Background knowledge"))
    }

    @Test fun noSilentModelChangeOrUnverifiedPrivacy() {
        assertTrue(propose { response(it, model = "other/model") } is QxDiscoveryResult.Blocked)
        assertTrue(propose { response(it, fallback = listOf("other/model")) } is QxDiscoveryResult.Blocked)
        assertTrue(propose { response(it, privacy = false) } is QxDiscoveryResult.Blocked)
    }

    private val factor = QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, 1.5, 2.0,
        "Bars that close near their high after a quiet period may continue in that direction.",
        "The effect may only reflect a rising market.", "mean((close - low) / (high - low), 5)", 60, 1.0)

    private fun parse(recipe: QxStrategyRecipe) = QxAiDiscovery.parseDraft("fixture", "BTCUSDT", Timeframe.H1, "user/model", "audit",
        Json.encodeToString(QxStrategyRecipe.serializer(), recipe))

    @Test fun aProposalThatMixesUnitsIsRefusedAndAStoredOneStaysOpen() {
        val mixed = factor.copy(formula = "mean(close, 5) + ts_rank(volume, 5)")
        assertTrue((parse(mixed) as QxDiscoveryResult.Blocked).reason.contains("mixes price with a plain number"))
        assertTrue(parse(factor.copy(formula = "alpha101_018")) is QxDiscoveryResult.Blocked)
        assertTrue(mixed.errors().isEmpty())
    }

    @Test fun aFactorFormulaBecomesAValidatedStrategy() {
        val draft = (parse(factor) as QxDiscoveryResult.Proposed).draft
        val strategy = QxRecipeCompiler.compile(draft, AssetClass.CRYPTO, 1800000000000L)
        assertTrue(StrategyValidator.validate(strategy).isEmpty())
        assertEquals(setOf(MarketDataNeed.OHLC), strategy.requiredMarketData)
        val volume = QxRecipeCompiler.compile(draft.copy(recipe = factor.copy(formula = "qlib158_vma20")), AssetClass.CRYPTO, 1800000000000L)
        assertTrue(MarketDataNeed.VOLUME in volume.requiredMarketData)
        val buyers = QxRecipeCompiler.compile(draft.copy(recipe = factor.copy(formula = "bought / volume - close / vwap")), AssetClass.CRYPTO, 1800000000000L)
        assertEquals(setOf(MarketDataNeed.OHLC, MarketDataNeed.VOLUME, MarketDataNeed.TRADED_VALUE, MarketDataNeed.BUY_VOLUME), buyers.requiredMarketData)
        val crowd = QxRecipeCompiler.compile(draft.copy(recipe = factor.copy(formula = "funding * long_short - open_interest / top_long_short")), AssetClass.CRYPTO, 1800000000000L)
        assertEquals(setOf(MarketDataNeed.OHLC, MarketDataNeed.FUNDING, MarketDataNeed.OPEN_INTEREST, MarketDataNeed.LONG_SHORT, MarketDataNeed.TOP_LONG_SHORT), crowd.requiredMarketData)

        var state = 7L
        fun draw(): Double { state = (state * 1103515245L + 12345L) % 2147483648L; return ((state shr 16) % 1000) / 1000.0 }
        var price = 100.0
        val bars = List(400) { i ->
            val open = price
            price = open + draw() - 0.5
            com.fot.core.model.Candle(1_700_000_000_000L + i * 3_600_000L, open, maxOf(open, price) + draw() / 2, minOf(open, price) - draw() / 2, price, 10.0)
        }
        val entries = com.fot.core.strategy.dsl.RuleEvaluator.evaluate(strategy.entryRules, bars)
        assertTrue(entries.count { it } in 3..100)
        assertTrue("no decision before the window is full", entries.take(63).none { it })
        // The decision at a bar does not change when later bars arrive.
        for (n in listOf(120, 250, 333)) assertEquals(entries.take(n), com.fot.core.strategy.dsl.RuleEvaluator.evaluate(strategy.entryRules, bars.take(n)))
    }

    @Test fun formulasThatCannotRunOnOneDatasetAreRejected() {
        for (bad in listOf("rank(close)", "alpha101_025", "delay(close, -1)", "java.lang.Runtime", "mean(close, 200)", "",
            "close + " + "1 + ".repeat(100) + "1")) {
            val result = parse(factor.copy(formula = bad))
            assertTrue(bad, result is QxDiscoveryResult.Blocked)
        }
        assertTrue(parse(factor.copy(entryScore = 1.05)) is QxDiscoveryResult.Blocked)
        assertTrue(parse(factor.copy(scoreBars = 5)) is QxDiscoveryResult.Blocked)
        assertTrue(parse(recipe.copy(formula = "close")) is QxDiscoveryResult.Blocked)
        // The factor fields must be present for this family.
        assertTrue(parse(factor.copy(scoreBars = 0)) is QxDiscoveryResult.Blocked)
    }

    @Test fun otherNotationsOfAFormulaAreTheSameRecipe() {
        fun key(formula: String) = factor.copy(formula = formula).configurationKey()
        assertEquals(key("delta(close, 5)"), key("3 * (close - delay(close, 5)) + 1"))
        assertEquals(key("qlib158_kmid"), key(com.fot.core.indicators.factor.FactorLibrary.find("qlib158_kmid")!!.expression.text))
        assertNotEquals("buying low values is another rule", key("delta(close, 5)"), key("-1 * delta(close, 5)"))
        assertNotEquals(key("delta(close, 5)"), key("delta(close, 6)"))
    }

    @Test fun olderRecipesKeepTheirKeyAndStoredForm() {
        val old = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 12, 40, 14, 50, 1.5, 2.0, "x".repeat(40), "y".repeat(20))
        assertEquals(com.fot.core.p23.common.Hashing.sha256("EMA_CROSS|12|40|14|50|1.5|2.0"), old.configurationKey())
        assertFalse("formula" in Json.encodeToString(QxStrategyRecipe.serializer(), old))
    }

    @Test fun theLongestRequestStaysInsideThePublicTextLimit() {
        val request = QxAiDiscovery.buildRequest("S".repeat(80), Timeframe.M15, "user/model", "g".repeat(1000), "id", "k".repeat(QxAiDiscovery.MAX_KNOWLEDGE))
        val size = request.messages.joinToString("\n") { it.content }.length
        assertTrue("$size characters", size <= QxDirectPolicy.MAX_TEXT)
    }

    @Test fun configurationKeyTracksRulesNotProse() {
        assertEquals(recipe.configurationKey(), recipe.copy(alternative = "Another plausible regime-dependent explanation.").configurationKey())
        assertNotEquals(recipe.configurationKey(), recipe.copy(fastPeriod = 13).configurationKey())
    }
}
