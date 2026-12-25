package com.fot.core.strategy.dsl

import com.fot.core.model.Candle
import java.util.BitSet

/**
 * Evaluates the rules of many strategies on one series. The same values and conditions come back in most of them, so each
 * is computed once. The result is the one of [RuleEvaluator], bit for bit.
 */
class RuleBits(private val candles: List<Candle>, maxBytes: Long = 24L shl 20) {
    private val bars = candles.size
    private val maxSeries = maxOf(8L, maxBytes / (8L * maxOf(1, bars))).toInt()
    private val maxBits = maxOf(64L, maxBytes / maxOf(1L, bars / 8L)).coerceAtMost(4_096L).toInt()
    private val series = object : LinkedHashMap<Operand, DoubleArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Operand, DoubleArray>) = size > maxSeries
    }
    private val bits = object : LinkedHashMap<RuleExpr, BitSet>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<RuleExpr, BitSet>) = size > maxBits
    }

    /** The bars on which [rule] holds. The set is shared: read it only. */
    @Synchronized fun of(rule: RuleExpr): BitSet = bits[rule] ?: compute(rule).also { bits[rule] = it }

    private fun compute(rule: RuleExpr): BitSet = when (rule) {
        is RuleExpr.Condition -> condition(rule)
        is RuleExpr.And -> if (rule.expressions.isEmpty()) BitSet() else (of(rule.expressions[0]).clone() as BitSet).also { b -> for (i in 1 until rule.expressions.size) b.and(of(rule.expressions[i])) }
        is RuleExpr.Or -> BitSet(bars).also { b -> rule.expressions.forEach { b.or(of(it)) } }
        is RuleExpr.Not -> (of(rule.expression).clone() as BitSet).also { it.flip(0, bars) }
    }

    /** One side of a comparison: a value for every bar, or the same one for all. */
    private class Side(val values: DoubleArray?, val constant: Double) {
        fun at(i: Int): Double = if (values != null) values[i] else constant
    }

    private fun side(o: Operand): Side = if (o is Operand.Constant) Side(null, o.value) else Side(values(o), 0.0)

    /** A comparison with a missing value, which is NaN here, is never true. */
    private fun condition(c: RuleExpr.Condition): BitSet {
        val out = BitSet(bars)
        val a = side(c.left)
        val b = c.right?.let(::side) ?: Side(null, Double.NaN)
        when (c.operator) {
            RuleOperator.GT -> for (i in 0 until bars) if (a.at(i) > b.at(i)) out.set(i)
            RuleOperator.GTE -> for (i in 0 until bars) if (a.at(i) >= b.at(i)) out.set(i)
            RuleOperator.LT -> for (i in 0 until bars) if (a.at(i) < b.at(i)) out.set(i)
            RuleOperator.LTE -> for (i in 0 until bars) if (a.at(i) <= b.at(i)) out.set(i)
            RuleOperator.CROSSES_ABOVE -> for (i in 1 until bars) if (a.at(i) > b.at(i) && a.at(i - 1) <= b.at(i - 1)) out.set(i)
            RuleOperator.CROSSES_BELOW -> for (i in 1 until bars) if (a.at(i) < b.at(i) && a.at(i - 1) >= b.at(i - 1)) out.set(i)
            RuleOperator.RISING -> for (i in 1 until bars) if (a.at(i) > a.at(i - 1)) out.set(i)
            RuleOperator.FALLING -> for (i in 1 until bars) if (a.at(i) < a.at(i - 1)) out.set(i)
            RuleOperator.IS_TRUE -> for (i in 0 until bars) if (a.at(i) > 0.0) out.set(i)
        }
        return out
    }

    private fun values(o: Operand): DoubleArray = series[o] ?: RuleEvaluator.resolveSeries(o, candles).let { s -> DoubleArray(bars) { s.getOrNull(it) ?: Double.NaN } }.also { series[o] = it }
}
