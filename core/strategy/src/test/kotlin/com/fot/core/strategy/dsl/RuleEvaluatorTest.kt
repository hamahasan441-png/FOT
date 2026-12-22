package com.fot.core.strategy.dsl

import com.fot.core.model.Candle
import com.fot.core.strategy.TestFixtures
import com.fot.core.strategy.model.MarketDataNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEvaluatorTest {
    private fun candle(close: Double, open: Double = close, time: Long = TestFixtures.BASE_TIME): Candle =
        Candle(time, open, maxOf(open, close) + 1.0, minOf(open, close) - 1.0, close, 1_000.0)

    @Test
    fun comparisonOperatorsUseOnlyCurrentValuesAndEmitFalseForNulls() {
        val candles = listOf(candle(10.0), candle(12.0), candle(11.0))
        val gt = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(11.0))
        val gte = RuleExpr.Condition(Operand.Close, RuleOperator.GTE, Operand.Constant(11.0))
        val lt = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(11.0))
        val lte = RuleExpr.Condition(Operand.Close, RuleOperator.LTE, Operand.Constant(11.0))
        assertEquals(listOf(false, true, false), RuleEvaluator.evaluate(gt, candles))
        assertEquals(listOf(false, true, true), RuleEvaluator.evaluate(gte, candles))
        assertEquals(listOf(true, false, false), RuleEvaluator.evaluate(lt, candles))
        assertEquals(listOf(true, false, true), RuleEvaluator.evaluate(lte, candles))
    }

    @Test
    fun crossoverOperatorsNeedBothCurrentAndPreviousValues() {
        val candles = listOf(candle(9.0), candle(10.0), candle(11.0), candle(10.0), candle(9.0))
        val above = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_ABOVE, Operand.Constant(10.0))
        val below = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_BELOW, Operand.Constant(10.0))
        assertEquals(listOf(false, false, true, false, false), RuleEvaluator.evaluate(above, candles))
        // Close sequence 9,10,11,10,9 vs 10: crosses below on the bar that goes from >=10 to <10 (index 4).
        assertEquals(listOf(false, false, false, false, true), RuleEvaluator.evaluate(below, candles))
        assertEquals(emptyList<Boolean>(), RuleEvaluator.evaluate(above, emptyList()))
    }

    @Test
    fun risingFallingAndIsTrueOperatorsBehaveAsSpecified() {
        val candles = listOf(candle(10.0), candle(11.0), candle(11.0), candle(10.0))
        val rising = RuleExpr.Condition(Operand.Close, RuleOperator.RISING, null)
        val falling = RuleExpr.Condition(Operand.Close, RuleOperator.FALLING, null)
        val truthy = RuleExpr.Condition(Operand.Close, RuleOperator.IS_TRUE, null)
        assertEquals(listOf(false, true, false, false), RuleEvaluator.evaluate(rising, candles))
        assertEquals(listOf(false, false, false, true), RuleEvaluator.evaluate(falling, candles))
        assertEquals(listOf(true, true, true, true), RuleEvaluator.evaluate(truthy, candles))
        val zeroBars = listOf(candle(0.0), candle(-1.0), candle(1.0))
        assertEquals(listOf(false, false, true), RuleEvaluator.evaluate(truthy, zeroBars))
    }

    @Test
    fun booleanCombinatorsCombineConditionsWithoutForcingMissingValuesTrue() {
        val candles = listOf(candle(10.0), candle(12.0), candle(11.0))
        val aboveTen = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(10.0))
        val aboveEleven = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(11.0))
        val and = RuleExpr.And(listOf(aboveTen, aboveEleven))
        val or = RuleExpr.Or(listOf(aboveTen, aboveEleven))
        val not = RuleExpr.Not(aboveEleven)
        assertEquals(listOf(false, true, false), RuleEvaluator.evaluate(and, candles))
        assertEquals(listOf(false, true, true), RuleEvaluator.evaluate(or, candles))
        assertEquals(listOf(true, false, true), RuleEvaluator.evaluate(not, candles))
    }

    @Test
    fun unaryOperatorWithRightOperandIsRejectedByValidation() {
        val malformed = RuleExpr.Condition(Operand.Close, RuleOperator.RISING, Operand.Constant(1.0))
        val strategy = TestFixtures.simpleStrategy().copy(entryRules = malformed)
        val errors = com.fot.core.strategy.builder.StrategyValidator.validate(strategy)
        assertTrue(errors.any { it.contains("unary operator") })
    }

    @Test
    fun negativeOffsetEvaluatesToFalseAndValidatorReportsNoLookaheadViolation() {
        val lookahead = RuleExpr.Condition(
            Operand.IndicatorValue("ema", "ema", mapOf("period" to 20.0), offset = -1),
            RuleOperator.GT,
            Operand.Constant(0.0),
        )
        val candles = listOf(candle(10.0), candle(11.0), candle(12.0))
        assertEquals(listOf(false, false, false), RuleEvaluator.evaluate(lookahead, candles))
        val strategy = TestFixtures.simpleStrategy().copy(entryRules = lookahead)
        val errors = com.fot.core.strategy.builder.StrategyValidator.validate(strategy)
        assertTrue(errors.any { it.contains("negative offset", ignoreCase = true) })
    }

    @Test
    fun formulasReadClosedBarsAndUndefinedValuesNeverMeetACondition() {
        val candles = listOf(10.0, 11.0, 13.0, 12.0, 15.0).map { candle(it) }
        val rising = RuleExpr.Condition(Operand.Formula("delta(close, 2)"), RuleOperator.GT, Operand.Constant(1.0))
        assertEquals(listOf(false, false, true, false, true), RuleEvaluator.evaluate(rising, candles))
        val undefined = RuleExpr.Condition(Operand.Formula("delta(close, 2)"), RuleOperator.LTE, Operand.Constant(100.0))
        assertEquals(listOf(false, false, true, true, true), RuleEvaluator.evaluate(undefined, candles))
    }

    @Test
    fun validationRejectsFormulasThatAStrategyCannotCompute() {
        fun errors(text: String) = com.fot.core.strategy.builder.StrategyValidator.validate(TestFixtures.simpleStrategy().copy(
            entryRules = RuleExpr.Condition(Operand.Formula(text), RuleOperator.GT, Operand.Constant(0.0))))
        assertTrue(errors("delta(close, 2)").isEmpty())
        assertTrue(errors("delta(close, -2)").any { it.contains("invalid formula") })
        assertTrue(errors("rank(close)").any { it.contains("compares instruments") })
        assertTrue(errors("vwap - close").any { it.contains("declare MarketDataNeed.TRADED_VALUE") })
        assertTrue(errors("mean(volume, 5)").any { it.contains("declare MarketDataNeed.VOLUME") })
    }

    @Test
    fun aRuleOnBuyVolumeDeclaresItAndGivesNoSignalWithoutIt() {
        val buyers = RuleExpr.Condition(Operand.Formula("2 * bought - volume"), RuleOperator.GT, Operand.Constant(0.0))
        fun errors(vararg needs: MarketDataNeed) = com.fot.core.strategy.builder.StrategyValidator.validate(TestFixtures.simpleStrategy().copy(entryRules = buyers, requiredMarketData = setOf(MarketDataNeed.OHLC, *needs)))
        assertTrue(errors(MarketDataNeed.VOLUME).single().contains("declare MarketDataNeed.BUY_VOLUME"))
        assertTrue(errors(MarketDataNeed.VOLUME, MarketDataNeed.BUY_VOLUME).isEmpty())
        val bars = listOf(10.0, 11.0, 13.0).mapIndexed { i, c -> candle(c).copy(openTimeEpochMs = i * 60_000L, volume = 10.0, boughtVolume = 4.0 + i) }
        assertEquals(listOf(false, false, true), RuleEvaluator.evaluate(buyers, bars))
        val without = RuleExpr.Condition(Operand.Formula("2 * bought - volume"), RuleOperator.LT, Operand.Constant(1e9))
        assertEquals(listOf(false, false, false), RuleEvaluator.evaluate(without, bars.map { it.copy(boughtVolume = null) }))
    }

    @Test
    fun aStoredFormulaRuleIsReadBackUnchanged() {
        val rule: RuleExpr = RuleExpr.Condition(Operand.Formula("std(close, 20)"), RuleOperator.CROSSES_ABOVE, Operand.Constant(1.0))
        val text = kotlinx.serialization.json.Json.encodeToString(RuleExpr.serializer(), rule)
        assertEquals(rule, kotlinx.serialization.json.Json.decodeFromString(RuleExpr.serializer(), text))
    }

    @Test
    fun introspectionFindsIndicatorValuesDepthAndConditionCounts() {
        val condA = RuleExpr.Condition(
            Operand.IndicatorValue("ema", "ema", mapOf("period" to 20.0)),
            RuleOperator.GT,
            Operand.Close,
        )
        val condB = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(1.0))
        val expr = RuleExpr.And(listOf(condA, RuleExpr.Not(condB)))
        val indicators = RuleIntrospection.indicatorValues(expr)
        assertEquals(1, indicators.size)
        assertEquals("ema", indicators.first().indicatorId)
        assertEquals(3, RuleIntrospection.maxDepth(expr))
        assertEquals(2, RuleIntrospection.conditionCount(expr))
        assertFalse(RuleEvaluator.evaluate(expr, emptyList()).isNotEmpty())
    }
}
