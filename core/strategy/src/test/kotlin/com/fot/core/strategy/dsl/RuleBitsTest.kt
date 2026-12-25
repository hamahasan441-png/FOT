package com.fot.core.strategy.dsl

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RuleBitsTest {
    private fun candles(seed: Int, n: Int): List<Candle> {
        val r = Random(seed)
        var p = 100.0
        // Whole prices make equal values common, which is where comparisons differ.
        return List(n) { i -> val o = p; p = (p + r.nextInt(-2, 3)).coerceAtLeast(20.0); Candle(i * 60_000L, o, maxOf(o, p) + r.nextInt(2), minOf(o, p) - r.nextInt(2), p, r.nextInt(3).toDouble()) }
    }

    private fun operand(r: Random): Operand = when (r.nextInt(9)) {
        0 -> Operand.Close; 1 -> Operand.Open; 2 -> Operand.High; 3 -> Operand.Low; 4 -> Operand.Volume
        5 -> Operand.Constant(r.nextInt(90, 110).toDouble())
        6 -> Rules.indicator("donchian", listOf("upper", "lower").random(r), "period" to r.nextInt(2, 6).toDouble(), offset = r.nextInt(-1, 3))
        7 -> Rules.indicator("rsi", "rsi", "period" to r.nextInt(2, 9).toDouble())
        else -> Operand.Formula(listOf("delta(close, 3) / (high - low)", "mean(close, 4)", "log(volume)").random(r))
    }

    private fun rule(r: Random, depth: Int): RuleExpr = when (if (depth == 0) 0 else r.nextInt(5)) {
        2 -> RuleExpr.And(List(r.nextInt(0, 4)) { rule(r, depth - 1) })
        3 -> RuleExpr.Or(List(r.nextInt(0, 4)) { rule(r, depth - 1) })
        4 -> RuleExpr.Not(rule(r, depth - 1))
        else -> RuleOperator.entries.random(r).let { RuleExpr.Condition(operand(r), it, if (it in listOf(RuleOperator.RISING, RuleOperator.FALLING, RuleOperator.IS_TRUE)) null else operand(r)) }
    }

    @Test fun everyRuleHoldsOnTheSameBarsAsInTheEvaluator() {
        var held = 0
        for (seed in 1..6) {
            val r = Random(seed)
            val bars = candles(seed, 240)
            // A small cache is used again and again, so a value that was dropped is computed anew.
            val bits = RuleBits(bars, maxBytes = if (seed % 2 == 0) 1 else 24L shl 20)
            repeat(150) {
                val rule = rule(r, 3)
                val expected = RuleEvaluator.evaluate(rule, bars)
                val got = bits.of(rule)
                assertEquals("$rule", expected, List(bars.size) { got.get(it) })
                assertTrue("no bar after the last", got.length() <= bars.size)
                held += got.cardinality()
            }
        }
        assertTrue("$held", held > 10_000)
    }
}
