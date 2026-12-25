package com.fot.core.autonomous

import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.RuleParts
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.dsl.RuleText
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulePartsTest {
    /** Every eighth bar starts a rise when its volume is 200 and a fall when it is 100. The other bars stand still. */
    private val series = MarketSeries("T", Timeframe.M5, buildList {
        var price = 1_000.0
        repeat(8_000) { i ->
            val open = price
            val rises = (i / 8 * 7) % 10 < 5
            if (i % 8 in 1..4) price *= if (rises) 1.004 else 0.996
            add(Candle(1_600_000_000_000L + i * 300_000L, open, maxOf(open, price) + 0.5, minOf(open, price) - 0.5, price, if (i % 8 != 0) 10.0 else if (rises) 200.0 else 100.0))
        }
    }, volumeAvailable = true)

    private val start = RuleExpr.Condition(Operand.Volume, RuleOperator.GT, Operand.Constant(50.0))
    private val useful = RuleExpr.Condition(Operand.Volume, RuleOperator.GT, Operand.Constant(150.0))
    private val useless = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(1.0))
    private val never = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(0.0))
    private val rule = ResearchStrategyFactory.baseTrend().copy(entryRules = RuleExpr.And(listOf(start, useful, useless)), exitRules = never, invalidationRules = null, regimeFilters = emptyList(),
        shortEntryRules = null, shortExitRules = null, shortInvalidationRules = null, requiredMarketData = setOf(MarketDataNeed.OHLC, MarketDataNeed.VOLUME), stopRule = StopRule.Percent(1.0), targetRule = TargetRule.RiskReward(1.5))
    private val request = BacktestLabRequest(rule, series, costs = ExecutionCosts(slippagePct = 0.01), positionManagement = PositionManagement(maxBarsInTrade = 4), workspace = SeriesWorkspace(series))

    @Test fun onlyThePartThatMattersHelps() {
        val parts = RuleParts.measure(request, 1_000, 7_999, 35, 1L)!!.associateBy { it.part }
        assertEquals(setOf("Entry: volume above 50", "Entry: volume above 150", "Entry: close above 1", "Exit: close below 0", "Target", "Exit after 4 bars"), parts.keys)
        val filter = parts.getValue("Entry: volume above 150")
        assertEquals("$filter", true, filter.helped)
        assertTrue("$filter", filter.tradesWithout > filter.trades && filter.mean > 0)
        for (name in listOf("Entry: close above 1", "Entry: volume above 50", "Exit: close below 0")) {
            val same = parts.getValue(name)
            assertNull("$same", same.helped)
            assertEquals("a part that never decides changes nothing", 0.0, same.mean, 0.0)
        }
        assertEquals(parts.values.toList(), RuleParts.measure(request, 1_000, 7_999, 35, 1L))
    }

    @Test fun anExitThatIsMissingIsNoPart() {
        val parts = RuleParts.without(request.copy(strategy = rule.copy(exitRules = Rules.NEVER))).map { it.first }
        assertEquals(listOf("Target", "Exit after 4 bars"), parts.filterNot { it.startsWith("Entry") })
        assertTrue(RuleParts.without(request.copy(strategy = rule.copy(exitRules = Rules.NEVER, shortEntryRules = start, shortExitRules = useful))).any { it.first == "Exit: volume above 150" })
    }

    @Test fun fewWindowsAreNoEvidence() {
        val parts = RuleParts.measure(request, 1_000, 7_999, 3, 1L)!!
        assertTrue(parts.all { it.low == null && it.helped == null })
        assertNull(RuleParts.measure(request, 1_000, 7_999, 35, 1L) { true })
    }

    @Test fun aShortRuleAlsoTradesWithoutItsTarget() {
        val short = request.copy(strategy = rule.copy(entryRules = never, shortEntryRules = RuleExpr.Condition(Operand.Volume, RuleOperator.LT, Operand.Constant(101.0))))
        val target = RuleParts.measure(short, 1_000, 7_999, 35, 1L)!!.first { it.part == "Target" }
        assertTrue("$target", target.trades > 0 && target.tradesWithout > 0)
    }

    @Test fun rulesInWords() {
        val ema = { p: Double -> Operand.IndicatorValue("ema", "ema", mapOf("period" to p)) }
        val cross = RuleExpr.Condition(ema(20.0), RuleOperator.CROSSES_ABOVE, ema(50.0))
        assertEquals("EMA(20) crosses above EMA(50)", RuleText.of(cross).replace("Exponential Moving Average", "EMA"))
        assertEquals("(close above 1 or volume above 50) and not (volume above 150)", RuleText.of(RuleExpr.And(listOf(RuleExpr.Or(listOf(useless, start)), RuleExpr.Not(useful)))))
        assertEquals("Buy", RuleText.parts(rule).first().first)
        assertEquals("1.5 x the risk", RuleText.parts(rule).last().second)
    }
}
