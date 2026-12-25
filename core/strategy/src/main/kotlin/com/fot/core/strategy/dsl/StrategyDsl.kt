package com.fot.core.strategy.dsl

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Candle
import kotlinx.serialization.Serializable

/**
 * Validated internal strategy representation (DSL).
 *
 * The strategy builder and the backtest engine never interpret user text as code:
 * a strategy is only a tree of typed operands and operators. Operand offsets are
 * restricted to zero (current bar) or positive values (earlier bars), so an
 * expression can never read a future bar.
 */
@Serializable
sealed interface Operand {
@Serializable
    data class IndicatorValue(
        val indicatorId: String,
        val outputKey: String,
        val params: Map<String, Double> = emptyMap(),
        val offset: Int = 0,
    ) : Operand

@Serializable
    data object Close : Operand
@Serializable
    data object Open : Operand
@Serializable
    data object High : Operand
@Serializable
    data object Low : Operand
@Serializable
    data object Volume : Operand
@Serializable
    data class Constant(val value: Double) : Operand

    /**
     * A formula in the language of [FactorExpression]. It reads one instrument, and it can read
     * volume only when the strategy declares that need. Undefined bars never satisfy a condition.
     */
@Serializable
    data class Formula(val text: String) : Operand
}

@Serializable
enum class RuleOperator {
    GT,
    GTE,
    LT,
    LTE,
    CROSSES_ABOVE,
    CROSSES_BELOW,
    RISING,
    FALLING,
    IS_TRUE,
    ;

    val isBinary: Boolean get() = this != IS_TRUE && this != RISING && this != FALLING
    val isUnary: Boolean get() = !isBinary
}

@Serializable
sealed interface RuleExpr {
@Serializable
    data class Condition(
        val left: Operand,
        val operator: RuleOperator,
        val right: Operand? = null,
    ) : RuleExpr

@Serializable
    data class And(val expressions: List<RuleExpr>) : RuleExpr
@Serializable
    data class Or(val expressions: List<RuleExpr>) : RuleExpr
@Serializable
    data class Not(val expression: RuleExpr) : RuleExpr
}

/** Convenience constructors used by the builder and the strategy catalogue. */
object Rules {
    fun all(vararg expressions: RuleExpr): RuleExpr = RuleExpr.And(expressions.toList())
    fun all(expressions: List<RuleExpr>): RuleExpr = RuleExpr.And(expressions)
    fun any(vararg expressions: RuleExpr): RuleExpr = RuleExpr.Or(expressions.toList())
    fun any(expressions: List<RuleExpr>): RuleExpr = RuleExpr.Or(expressions)
    fun not(expression: RuleExpr): RuleExpr = RuleExpr.Not(expression)

    fun indicator(
        indicatorId: String,
        outputKey: String,
        vararg params: Pair<String, Double>,
        offset: Int = 0,
    ): Operand.IndicatorValue = Operand.IndicatorValue(indicatorId, outputKey, params.toMap(), offset)

    fun compare(left: Operand, operator: RuleOperator, right: Operand): RuleExpr.Condition =
        RuleExpr.Condition(left, operator, right)

    fun above(left: Operand, right: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.GT, right)
    fun aboveOrEqual(left: Operand, right: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.GTE, right)
    fun below(left: Operand, right: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.LT, right)
    fun belowOrEqual(left: Operand, right: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.LTE, right)
    fun crossesAbove(left: Operand, right: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.CROSSES_ABOVE, right)
    fun crossesBelow(left: Operand, right: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.CROSSES_BELOW, right)
    fun rising(left: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.RISING, null)
    fun falling(left: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.FALLING, null)
    fun isTrue(left: Operand): RuleExpr.Condition = RuleExpr.Condition(left, RuleOperator.IS_TRUE, null)

    fun constant(value: Double): Operand = Operand.Constant(value)

    /** Stands for a side or an exit that a strategy does not have. No price is that low, so it is false on every bar. */
    val NEVER: RuleExpr = below(Operand.Close, constant(-1.0))
}

/**
 * Evaluates a [RuleExpr] against a candle series. Output is aligned to `candles`:
 * index `i` is true only when every input at index `i` (and `i - 1` for crossover /
 * rising / falling operators) is available and the condition holds. Missing values
 * and warm-up periods evaluate to false; they are never treated as true.
 *
 * Every indicator output is causal by contract, and operands only shift backwards
 * (`offset >= 0`). A negative offset is rejected by the validator and evaluates to
 * false here.
 */
object RuleEvaluator {
    fun evaluate(expr: RuleExpr, candles: List<Candle>): List<Boolean> {
        if (candles.isEmpty()) return emptyList()
        val cache = HashMap<Operand, List<Double?>>()
        val out = ArrayList<Boolean>(candles.size)
        for (i in candles.indices) {
            out.add(evalAt(expr, i, candles, cache))
        }
        return out
    }

    fun resolveSeries(operand: Operand, candles: List<Candle>): List<Double?> {
        val cache = HashMap<Operand, List<Double?>>()
        return resolve(operand, candles, cache)
    }

    private fun evalAt(
        expr: RuleExpr,
        index: Int,
        candles: List<Candle>,
        cache: MutableMap<Operand, List<Double?>>,
    ): Boolean = when (expr) {
        is RuleExpr.Condition -> evalCondition(expr, index, candles, cache)
        is RuleExpr.And -> expr.expressions.isNotEmpty() && expr.expressions.all { evalAt(it, index, candles, cache) }
        is RuleExpr.Or -> expr.expressions.any { evalAt(it, index, candles, cache) }
        is RuleExpr.Not -> !evalAt(expr.expression, index, candles, cache)
    }

    private fun evalCondition(
        condition: RuleExpr.Condition,
        index: Int,
        candles: List<Candle>,
        cache: MutableMap<Operand, List<Double?>>,
    ): Boolean {
        val left = resolve(condition.left, candles, cache)
        val right = condition.right?.let { resolve(it, candles, cache) }
        fun l(i: Int): Double? = left.getOrNull(i)
        fun r(i: Int): Double? = right?.getOrNull(i)
        return when (condition.operator) {
            RuleOperator.GT -> {
                val a = l(index); val b = r(index)
                a != null && b != null && !a.isNaN() && !b.isNaN() && a > b
            }
            RuleOperator.GTE -> {
                val a = l(index); val b = r(index)
                a != null && b != null && !a.isNaN() && !b.isNaN() && a >= b
            }
            RuleOperator.LT -> {
                val a = l(index); val b = r(index)
                a != null && b != null && !a.isNaN() && !b.isNaN() && a < b
            }
            RuleOperator.LTE -> {
                val a = l(index); val b = r(index)
                a != null && b != null && !a.isNaN() && !b.isNaN() && a <= b
            }
            RuleOperator.CROSSES_ABOVE -> {
                if (index <= 0) return false
                val a = l(index); val b = r(index); val ap = l(index - 1); val bp = r(index - 1)
                a != null && b != null && ap != null && bp != null &&
                    !a.isNaN() && !b.isNaN() && !ap.isNaN() && !bp.isNaN() &&
                    a > b && ap <= bp
            }
            RuleOperator.CROSSES_BELOW -> {
                if (index <= 0) return false
                val a = l(index); val b = r(index); val ap = l(index - 1); val bp = r(index - 1)
                a != null && b != null && ap != null && bp != null &&
                    !a.isNaN() && !b.isNaN() && !ap.isNaN() && !bp.isNaN() &&
                    a < b && ap >= bp
            }
            RuleOperator.RISING -> {
                if (index <= 0) return false
                val a = l(index); val ap = l(index - 1)
                a != null && ap != null && !a.isNaN() && !ap.isNaN() && a > ap
            }
            RuleOperator.FALLING -> {
                if (index <= 0) return false
                val a = l(index); val ap = l(index - 1)
                a != null && ap != null && !a.isNaN() && !ap.isNaN() && a < ap
            }
            RuleOperator.IS_TRUE -> {
                val a = l(index)
                a != null && !a.isNaN() && a > 0.0
            }
        }
    }

    private fun resolve(
        operand: Operand,
        candles: List<Candle>,
        cache: MutableMap<Operand, List<Double?>>,
    ): List<Double?> {
        val cached = cache[operand]
        if (cached != null) return cached
        val computed: List<Double?> = when (operand) {
            is Operand.Close -> candles.map { it.close }
            is Operand.Open -> candles.map { it.open }
            is Operand.High -> candles.map { it.high }
            is Operand.Low -> candles.map { it.low }
            is Operand.Volume -> candles.map { it.volume }
            is Operand.Constant -> List(candles.size) { operand.value }
            is Operand.IndicatorValue -> indicatorSeries(operand, candles)
            is Operand.Formula -> formulaSeries(operand, candles)
        }
        cache[operand] = computed
        return computed
    }

    private fun formulaSeries(operand: Operand.Formula, candles: List<Candle>): List<Double?> {
        val expression = FactorExpression.parse(operand.text)
        val panel = FactorPanel.of("", candles, tradedVolume = true)
        // Bars without a value that the formula reads give no signal.
        if (expression.missing(panel.fields) != null) return List(candles.size) { null }
        val values = FactorEngine.evaluate(expression, panel).single()
        return List(values.size) { i -> values[i].takeIf { it.isFinite() } }
    }

    private fun indicatorSeries(operand: Operand.IndicatorValue, candles: List<Candle>): List<Double?> {
        if (operand.offset < 0) return List(candles.size) { null }
        val sanitized = IndicatorRegistry.sanitizeParams(operand.indicatorId, operand.params)
        val result = IndicatorRegistry.compute(
            operand.indicatorId,
            IndicatorInput(candles = candles, params = sanitized),
        )
        val raw = result?.output(operand.outputKey) ?: return List(candles.size) { null }
        if (operand.offset == 0) {
            return List(candles.size) { index -> raw.getOrNull(index) }
        }
        return List(candles.size) { index ->
            val source = index - operand.offset
            if (source < 0) null else raw.getOrNull(source)
        }
    }
}

/** Structural inspection helpers for validation and traceability. */
object RuleIntrospection {
    fun formulas(expr: RuleExpr): List<Operand.Formula> = when (expr) {
        is RuleExpr.Condition -> listOfNotNull(expr.left as? Operand.Formula, expr.right as? Operand.Formula)
        is RuleExpr.And -> expr.expressions.flatMap(::formulas)
        is RuleExpr.Or -> expr.expressions.flatMap(::formulas)
        is RuleExpr.Not -> formulas(expr.expression)
    }.distinct()

    fun indicatorValues(expr: RuleExpr): List<Operand.IndicatorValue> {
        val found = LinkedHashSet<Operand.IndicatorValue>()
        fun visit(e: RuleExpr) {
            when (e) {
                is RuleExpr.Condition -> {
                    (e.left as? Operand.IndicatorValue)?.let { found.add(it) }
                    (e.right as? Operand.IndicatorValue)?.let { found.add(it) }
                }
                is RuleExpr.And -> e.expressions.forEach(::visit)
                is RuleExpr.Or -> e.expressions.forEach(::visit)
                is RuleExpr.Not -> visit(e.expression)
            }
        }
        visit(expr)
        return found.toList()
    }

    fun maxDepth(expr: RuleExpr): Int = when (expr) {
        is RuleExpr.Condition -> 1
        is RuleExpr.Not -> 1 + maxDepth(expr.expression)
        is RuleExpr.And -> if (expr.expressions.isEmpty()) 1 else 1 + expr.expressions.maxOf(::maxDepth)
        is RuleExpr.Or -> if (expr.expressions.isEmpty()) 1 else 1 + expr.expressions.maxOf(::maxDepth)
    }

    fun conditionCount(expr: RuleExpr): Int = when (expr) {
        is RuleExpr.Condition -> 1
        is RuleExpr.Not -> conditionCount(expr.expression)
        is RuleExpr.And -> expr.expressions.sumOf(::conditionCount)
        is RuleExpr.Or -> expr.expressions.sumOf(::conditionCount)
    }
}
