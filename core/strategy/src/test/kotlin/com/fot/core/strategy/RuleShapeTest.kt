package com.fot.core.strategy

import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleShape
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.RegimeFilter
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.dsl.RuleText
import com.fot.core.strategy.model.StrategyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleShapeTest {
    private val fast = Rules.indicator("ema", "ema", "period" to 20.0)
    private val slow = Rules.indicator("ema", "ema", "period" to 50.0)
    private val up = Rules.above(fast, slow)
    private val strong = Rules.above(Rules.indicator("adx", "adx", "period" to 14.0), Rules.constant(20.0))

    @Test fun anotherWayToWriteARuleIsTheSameRule() {
        for ((a, b) in listOf(
            Rules.all(up, strong) to Rules.all(strong, Rules.all(listOf(up)), up),
            up to Rules.below(slow, fast),
            Rules.crossesAbove(Operand.Close, slow) to Rules.crossesBelow(slow, Operand.Close),
            Rules.aboveOrEqual(Operand.Close, slow) to Rules.belowOrEqual(slow, Operand.Close),
            Rules.isTrue(fast) to Rules.above(fast, Rules.constant(-0.0)),
            Rules.not(Rules.not(up)) to up,
            Rules.above(Operand.Close, Rules.indicator("sma", "sma")) to Rules.above(Operand.Close, Rules.indicator("rolling_mean", "mean", "period" to 20.0)),
            Rules.above(Operand.Formula("close / delay(close, 5) - 1"), Rules.constant(0.0)) to Rules.above(Operand.Formula("-1 + close/delay(close,5)"), Rules.constant(0.0)),
            Rules.any(emptyList()) to Rules.all(emptyList()),
        )) assertEquals(RuleShape.of(a), RuleShape.of(b))
    }

    @Test fun whatChangesTheTradesChangesTheShape() {
        for ((a, b) in listOf(
            up to Rules.above(slow, fast),
            up to Rules.aboveOrEqual(fast, slow),
            Rules.all(up, strong) to Rules.any(up, strong),
            // A condition without a value is false, so this is no other way to say "at or below".
            Rules.not(up) to Rules.belowOrEqual(fast, slow),
            Rules.above(Operand.Close, slow) to Rules.above(Operand.Close, Rules.indicator("ema", "ema", "period" to 50.0, offset = 1)),
        )) assertNotEquals(RuleShape.of(a), RuleShape.of(b))
    }

    @Test fun aStrategyIsItsRulesAndNotItsName() {
        val s = StrategyCatalog.byId("trend.ma_adx_pullback")!!
        val shape = RuleShape.of(s)
        assertEquals(shape, RuleShape.of(s.copy(id = "other", name = "Another name", description = "x", createdAtEpochMs = 5, parameters = emptyList())))
        val filter = s.regimeFilters.single()
        assertEquals("a filter is a condition of the entry", shape, RuleShape.of(s.copy(regimeFilters = emptyList(), entryRules = Rules.all(filter.rule, s.entryRules))))
        assertNotEquals(shape, RuleShape.of(s.copy(stopRule = StopRule.Percent(1.0))))
        assertNotEquals(shape, RuleShape.of(s.copy(regimeFilters = listOf(RegimeFilter("x", "y", strong)))))
        // A short side without rules of its own leaves with the rules of the long side.
        val short = s.copy(shortEntryRules = RuleExpr.Not(s.entryRules))
        assertNotEquals(shape, RuleShape.of(short))
        assertEquals(RuleShape.of(short), RuleShape.of(short.copy(shortExitRules = s.exitRules, shortInvalidationRules = s.invalidationRules)))
        // An exit of a short side that never opens says nothing.
        assertEquals(shape, RuleShape.of(s.copy(shortExitRules = up)))
    }

    @Test fun noStrategyOfTheCatalogIsThereTwice() {
        val all = StrategyCatalog.examples()
        assertEquals(all.size, all.map(RuleShape::of).distinct().size)
    }

    @Test fun aSideOrAnExitThatIsMissingIsNotShownAsARule() {
        val s = StrategyCatalog.byId("trend.ma_adx_pullback")!!.copy(invalidationRules = null)
        fun names(x: StrategyDefinition) = RuleText.parts(x).associate { it }
        assertTrue(names(s).getValue("Exit").isNotEmpty() && "Exit a short trade" !in names(s))
        assertEquals("stop, target or time only", names(s.copy(exitRules = Rules.NEVER)).getValue("Exit"))
        val short = names(s.copy(entryRules = Rules.NEVER, exitRules = Rules.NEVER, shortEntryRules = up, shortExitRules = strong))
        assertTrue("$short", "Buy" !in short && "Exit" !in short && "Sell short" in short && "Exit a short trade" in short)
        assertEquals("stop, target or time only", names(s.copy(entryRules = Rules.NEVER, exitRules = Rules.NEVER, shortEntryRules = up, shortExitRules = Rules.NEVER)).getValue("Exit"))
    }
}
