package com.fot.core.p23.zoo

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeModels
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FormulaValues
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.factory.ArtifactFactory
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.agent.factory.ArtifactStep
import com.fot.core.p23.agent.knowledge.KnownThing
import com.fot.core.p23.quant.pattern.KnownPattern
import com.fot.core.p23.quant.pattern.KnownPatterns
import com.fot.core.p23.v4.RegimeIntelligenceV4Model
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.RuleEvaluator
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleIntrospection
import com.fot.core.strategy.dsl.RuleShape
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogsTest {
    private val factory = ArtifactFactory(null, { AgentToolCatalog.all }) { 5L }
    private fun read(known: List<KnownThing> = emptyList(), strategies: List<StrategyDefinition> = emptyList()) =
        Catalogs.read(emptyList(), factory.all(), known, strategies, emptyList()).associateBy { it.kind }

    @Test fun everyCatalogHoldsEveryThingOnce() {
        val all = read()
        assertEquals(CatalogKind.entries.toList(), all.keys.toList())
        for (c in all.values) {
            assertEquals("${c.kind} has an ID twice", c.entries.size, c.entries.map { it.id }.distinct().size)
            assertEquals("${c.kind} has a name twice", emptyList<String>(), c.entries.groupBy { it.label.lowercase() }.filter { it.value.size > 1 }.keys.toList())
            assertTrue("${c.kind} says nothing about an entry", c.entries.all { it.label.isNotBlank() && it.detail.length > 10 })
        }
        // The ledger of capabilities states these numbers. A new name for something old must not raise them.
        assertEquals(mapOf(CatalogKind.ALPHA to 381, CatalogKind.PATTERN to 22, CatalogKind.STRATEGY to 28, CatalogKind.ALGORITHM to 82, CatalogKind.MODEL to 3,
            CatalogKind.INDICATOR to 55, CatalogKind.SKILL to 9, CatalogKind.TOOL to 44, CatalogKind.KNOWLEDGE to 0, CatalogKind.NEGATIVE to 0), all.mapValues { it.value.entries.size })
        assertEquals(FactorLibrary.signals.size to FactorLibrary.all().size, all.getValue(CatalogKind.ALPHA).run { entries.size to names })
        assertEquals(KnownPattern.entries.size, all.getValue(CatalogKind.PATTERN).names)
        assertEquals("a market state has two forms", 4, all.getValue(CatalogKind.MODEL).names)
        assertEquals("Rolling Mean", all.getValue(CatalogKind.INDICATOR).search("rolling mean").single().also.single())
        assertEquals("Fixed Range Volume Profile", all.getValue(CatalogKind.INDICATOR).search("volume profile").first { it.also.isNotEmpty() }.label)
        assertTrue("without a phone nothing can run", all.getValue(CatalogKind.TOOL).entries.all { it.detail.endsWith("It cannot be used here.") })
        assertTrue(listOf(CatalogKind.KNOWLEDGE, CatalogKind.NEGATIVE).all { all.getValue(it).entries.isEmpty() })
    }

    @Test fun whatThePhoneMadeCountsOnlyWhenItIsNew() {
        val before = read()
        fun ArtifactResult.id() = (this as ArtifactResult.Stored).artifact.id
        val formula = factory.saveFormula("stretch", "(close - mean(close, 17)) / std(close, 23) * delta(low, 3)", "How far the price is stretched", "owner").id()
        val lines = factory.saveFormula("band", "upper = mean(close, 17) + std(close, 17); lower = mean(close, 17) - std(close, 17)", "A band", "owner").id()
        val steps = factory.saveWorkflow("look", listOf(ArtifactStep("GetMarketStructure", emptyMap()), ArtifactStep("InspectVolatility", emptyMap())), "Look at a market", "owner").id()
        val base = StrategyCatalog.examples().first()
        val renamed = base.copy(id = "own", name = "My own idea", version = "7", regimeFilters = emptyList(), entryRules = Rules.all(base.regimeFilters.map { it.rule } + base.entryRules))
        val changed = base.copy(id = "own", name = "My own idea", version = "8", stopRule = StopRule.Percent(3.0))
        val now = read(listOf(KnownThing("claim:1", "Gold", "It gained.", "Verified", false, 2), KnownThing("claim:2", "Gold", "It lost.", "Rejected", true, 0)), listOf(renamed, changed))
        for ((kind, made) in listOf(CatalogKind.ALPHA to formula, CatalogKind.INDICATOR to lines, CatalogKind.SKILL to steps, CatalogKind.STRATEGY to "own@8")) {
            assertEquals(listOf(made), now.getValue(kind).entries.map { it.id } - before.getValue(kind).entries.map { it.id }.toSet())
        }
        assertEquals("the same rules under another name", listOf("My own idea, version 7"), now.getValue(CatalogKind.STRATEGY).entries.first { it.id == "${base.id}@${base.version}" }.also)
        assertEquals("It gained. Verified. The same came out 2 more times.", now.getValue(CatalogKind.KNOWLEDGE).entries.single().detail)
        assertEquals(listOf("claim:2"), now.getValue(CatalogKind.NEGATIVE).entries.map { it.id })
        assertTrue(factory.retire(formula))
        assertFalse("a retired formula is not offered", read().getValue(CatalogKind.ALPHA).entries.any { it.id == formula })
    }

    @Test fun theSecondFormOfTheMarketStateSaysTheSameTrend() {
        assertEquals("fot-v4-regime-intelligence@1", RegimeIntelligenceV4Model.tag)
        val forms = RegimeModels.all()
        assertEquals("every model of this kind is in the catalog", forms.size, read().getValue(CatalogKind.MODEL).entries.first { it.id == RegimeModels.DEFAULT.tag }.let { 1 + it.also.size })
        for (candles in (1L..3L).map { FormulaValues.market(it, 2_000, 0.0) }) {
            val (one, other) = forms.map { it.classifyAll(candles) }
            val said = one.indices.filter { one[it] != RegimeLabel.UNKNOWN }
            assertTrue(said.size > candles.size / 2)
            assertEquals(said.map { one[it] }, said.map { other[it] })
        }
    }

    /** What the shape of a rule says, the trades must confirm. */
    @Test fun rulesWithAnotherShapeTradeDifferently() {
        // One market with swings and one without any direction.
        val random = java.util.Random(4)
        var last = 100.0
        val walk = FormulaValues.market(3, 6_000, 0.0).map { c ->
            val open = last
            last = open * (1 + 0.004 * random.nextGaussian())
            c.copy(open = open, close = last, high = maxOf(open, last) * (1 + 0.003 * random.nextDouble()), low = minOf(open, last) * (1 - 0.003 * random.nextDouble()))
        }
        val series = listOf(FormulaValues.market(3, 6_000, 0.0), walk).map { MarketSeries("MADE", Timeframe.H1, it, isSynthetic = true, volumeAvailable = true) }
        fun trades(s: StrategyDefinition) = series.flatMap { m -> BacktestLabEngine.run(BacktestLabRequest(s, m)).trades.map { Triple(it.entryIndex, it.exitIndex, it.exitPrice) } }
        val made = Catalogs.builtInStrategies().map { it to trades(it) }
        assertEquals("rules that never trade", emptyList<String>(), made.filter { it.second.size < 5 }.map { it.first.id })
        assertEquals(emptyList<List<String>>(), made.groupBy { it.second }.values.filter { it.size > 1 }.map { g -> g.map { it.first.id } })
        val filtered = made.first { it.first.regimeFilters.isNotEmpty() }.first
        val inside = filtered.copy(regimeFilters = emptyList(), entryRules = Rules.all(listOf(filtered.entryRules) + filtered.regimeFilters.map { it.rule }))
        assertEquals(RuleShape.of(filtered), RuleShape.of(inside))
        assertEquals(trades(filtered), trades(inside))
    }

    /** A condition that is never true, or true on every bar, is a mistake in the rule. Its settings must be known to the indicator. */
    @Test fun everyConditionOfEveryRuleCanBeTrueAndFalse() {
        val markets = (1L..3L).map { FormulaValues.market(it, 4_000, 0.0) }
        fun leaves(r: RuleExpr): List<RuleExpr.Condition> = when (r) {
            is RuleExpr.Condition -> listOf(r)
            is RuleExpr.And -> r.expressions.flatMap(::leaves)
            is RuleExpr.Or -> r.expressions.flatMap(::leaves)
            is RuleExpr.Not -> leaves(r.expression)
        }
        val wrong = ArrayList<String>()
        for (s in Catalogs.builtInStrategies()) {
            val rules = listOfNotNull(s.entryRules, s.exitRules, s.invalidationRules, s.shortEntryRules, s.shortExitRules, s.shortInvalidationRules) + s.regimeFilters.map { it.rule }
            for (c in rules.flatMap(::leaves).distinct()) {
                val values = markets.flatMap { RuleEvaluator.evaluate(c, it).drop(300) }
                if (values.all { it } || values.none { it }) wrong += "${s.id}: ${RuleShape.of(c)} is always ${values.first()}"
            }
            for (v in rules.flatMap(RuleIntrospection::indicatorValues)) {
                val known = IndicatorRegistry.require(v.indicatorId).metadata
                if (v.outputKey !in known.outputs.map { it.key } || !known.params.map { it.key }.containsAll(v.params.keys)) wrong += "${s.id}: $v"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun noPatternIsAnotherOneUnderANewName() {
        // The made markets have short wicks. Some long ones let the candle patterns appear.
        val random = java.util.Random(9)
        val bars = (1L..4L).map { seed -> FormulaValues.market(seed, 4_000, 0.0).map { c -> if (random.nextInt(8) > 0) c else c.copy(low = c.low * (1 - 0.02 * random.nextDouble()), high = c.high * (1 + 0.004 * random.nextDouble())) } }
        val places = HashMap<KnownPattern, MutableSet<Triple<Int, Int, Boolean>>>()
        bars.forEachIndexed { i, candles -> for (size in listOf(16, 24, 48)) for (e in KnownPatterns.find(candles, size)) places.getOrPut(e.kind) { HashSet() } += Triple(i, e.knownAt, e.up) }
        assertEquals("patterns that are never found", emptyList<KnownPattern>(), KnownPattern.entries - places.keys)
        for (a in KnownPattern.entries) for (b in KnownPattern.entries) if (a < b) {
            val both = places.getValue(a).intersect(places.getValue(b)).size
            assertTrue("$a and $b are found at the same places", both < 0.5 * places.getValue(a).union(places.getValue(b)).size)
        }
    }
}
