package com.fot.core.indicators.factor

import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Closed bars of one or more instruments on one time axis. NaN marks a missing value.
 * A column that the source does not provide is absent, never filled with a substitute.
 */
class FactorPanel(val instruments: List<String>, val size: Int, private val columns: Map<FactorField, List<DoubleArray>>) {
    init {
        require(instruments.isNotEmpty() && columns.values.all { it.size == instruments.size && it.all { row -> row.size == size } })
    }

    val fields: Set<FactorField> get() = columns.keys

    fun column(field: FactorField): Array<DoubleArray> =
        requireNotNull(columns[field]) { "The data has no ${field.text}." }.toTypedArray()

    companion object {
        /** What a formula can read from [bars]. [tradedVolume] states that their volume was traded on an exchange. */
        fun fields(bars: List<Candle>, tradedVolume: Boolean): Set<FactorField> = buildSet {
            add(FactorField.OPEN); add(FactorField.HIGH); add(FactorField.LOW); add(FactorField.CLOSE)
            if (bars.any { it.futures != null }) FUTURES.forEach { (field, read) ->
                if (enough(bars.count { it.futures?.let(read) != null }.toLong(), bars.size.toLong())) add(field)
            }
            if (enough(bars.count { it.other != null }.toLong(), bars.size.toLong())) addAll(OTHERS.keys)
            if (!tradedVolume) return@buildSet
            add(FactorField.VOLUME)
            if (enough(bars.count { it.tradedValue != null }.toLong(), bars.size.toLong())) add(FactorField.VWAP)
            if (enough(bars.count { it.boughtVolume != null }.toLong(), bars.size.toLong())) add(FactorField.BOUGHT)
        }

        /** A value that more than one bar in twenty lacks would shrink every study to the bars that have it. */
        fun enough(having: Long, all: Long): Boolean = having > 0 && having * 20 >= all * 19

        /** Has the columns of [fields]. */
        fun of(instrument: String, bars: List<Candle>, tradedVolume: Boolean): FactorPanel =
            FactorPanel(listOf(instrument), bars.size, buildMap {
                fun put(field: FactorField, read: (Candle) -> Double) =
                    put(field, listOf(DoubleArray(bars.size) { i -> read(bars[i]).let { if (it.isFinite()) it else Double.NaN } }))
                put(FactorField.OPEN) { it.open }
                put(FactorField.HIGH) { it.high }
                put(FactorField.LOW) { it.low }
                put(FactorField.CLOSE) { it.close }
                val given = fields(bars, tradedVolume)
                if (FactorField.VOLUME in given) put(FactorField.VOLUME) { if (it.volume >= 0) it.volume else Double.NaN }
                if (FactorField.VWAP in given) put(FactorField.VWAP) { c -> c.tradedValue?.takeIf { c.volume > 0 }?.let { it / c.volume } ?: Double.NaN }
                if (FactorField.BOUGHT in given) put(FactorField.BOUGHT) { it.boughtVolume ?: Double.NaN }
                FUTURES.forEach { (field, read) -> if (field in given) put(field) { it.futures?.let(read) ?: Double.NaN } }
                OTHERS.forEach { (field, read) -> if (field in given) put(field) { it.other?.let(read) ?: Double.NaN } }
            })

        private val FUTURES: Map<FactorField, (FuturesState) -> Double?> = mapOf(FactorField.FUNDING to { f -> f.fundingRate }, FactorField.OPEN_INTEREST to { f -> f.openInterest },
            FactorField.LONG_SHORT to { f -> f.longShort }, FactorField.TOP_LONG_SHORT to { f -> f.topLongShort })
        private val OTHERS: Map<FactorField, (OtherBar) -> Double> = mapOf(FactorField.OTHER_HIGH to { o -> o.high }, FactorField.OTHER_LOW to { o -> o.low }, FactorField.OTHER_CLOSE to { o -> o.close })
    }
}

/**
 * Computes a [FactorExpression] for every bar of a panel. The value at a bar reads that bar and
 * earlier ones only. A missing input, a zero denominator, a correlation of a constant window and
 * an incomplete window give NaN, never zero.
 *
 * Ranks and comparisons treat values closer than about 1e-11 of their size as equal. Otherwise
 * rounding noise would order values that are mathematically the same.
 */
object FactorEngine {
    /** One series for each instrument of the panel. */
    fun evaluate(expression: FactorExpression, panel: FactorPanel): List<DoubleArray> =
        Run(panel).values(expression.root).map { row -> DoubleArray(row.size) { i -> row[i].let { if (it.isFinite()) it else Double.NaN } } }

    private class Run(private val panel: FactorPanel) {
        private val done = HashMap<FactorNode, Array<DoubleArray>>()

        fun values(node: FactorNode): Array<DoubleArray> = done.getOrPut(node) {
            when (node) {
                is FactorNode.Number -> Array(panel.instruments.size) { DoubleArray(panel.size) { node.value } }
                is FactorNode.Field -> panel.column(node.field)
                is FactorNode.Binary -> binary(node)
                is FactorNode.Call -> call(node)
            }
        }

        private inline fun each(a: Array<DoubleArray>, b: Array<DoubleArray>, f: (Double, Double) -> Double) =
            Array(a.size) { r -> DoubleArray(panel.size) { i -> f(a[r][i], b[r][i]) } }

        private inline fun each(a: Array<DoubleArray>, f: (Double) -> Double) =
            Array(a.size) { r -> DoubleArray(panel.size) { i -> f(a[r][i]) } }

        private fun binary(node: FactorNode.Binary): Array<DoubleArray> {
            val a = values(node.left)
            val b = values(node.right)
            return when (node.symbol) {
                "+" -> each(a, b) { x, y -> x + y }
                "-" -> each(a, b) { x, y -> x - y }
                "*" -> each(a, b) { x, y -> x * y }
                "/" -> if (node.right is FactorNode.Number) each(a) { it / node.right.value } else each(a, b, ::divide)
                "<" -> each(a, b) { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else if (x < y && !same(x, y)) 1.0 else 0.0 }
                else -> each(a, b) { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else if (x < y || same(x, y)) 1.0 else 0.0 }
            }
        }

        private fun call(node: FactorNode.Call): Array<DoubleArray> {
            val a = values(node.inputs[0])
            val b = node.inputs.getOrNull(1)?.let(::values) ?: a
            if (node.operator.kind == OperatorKind.CROSS_SECTION) return across(node.operator, a)
            if (node.operator.kind == OperatorKind.WINDOW) return Array(a.size) { r -> window(node, a[r], b[r]) }
            return when (node.operator) {
                FactorOperator.ABS -> each(a) { abs(it) }
                FactorOperator.SIGN -> each(a) { if (it.isNaN()) it else sign(it) }
                FactorOperator.LOG -> each(a) { if (it > 0) ln(it) else Double.NaN }
                FactorOperator.MAX -> each(a, b) { x, y -> maxOf(x, y) }
                FactorOperator.MIN -> each(a, b) { x, y -> minOf(x, y) }
                FactorOperator.POW -> each(a, b) { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else sign(x) * abs(x).pow(y) }
                FactorOperator.AND -> each(a, b) { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else if (x != 0.0 && y != 0.0) 1.0 else 0.0 }
                FactorOperator.OR -> each(a, b) { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else if (x != 0.0 || y != 0.0) 1.0 else 0.0 }
                // Both branches must be known, so a formula has one warm-up length.
                FactorOperator.IF -> values(node.inputs[2]).let { c ->
                    Array(a.size) { r -> DoubleArray(panel.size) { i ->
                        if (a[r][i].isNaN() || b[r][i].isNaN() || c[r][i].isNaN()) Double.NaN else if (a[r][i] != 0.0) b[r][i] else c[r][i]
                    } }
                }
                else -> Array(a.size) { r -> recursive(a[r], node.constants[1] / node.constants[0]) }
            }
        }

        private fun across(op: FactorOperator, a: Array<DoubleArray>): Array<DoubleArray> {
            val out = Array(a.size) { DoubleArray(panel.size) { Double.NaN } }
            for (i in 0 until panel.size) {
                val present = a.indices.filter { a[it][i].isFinite() }
                if (present.isEmpty()) continue
                val mean = present.sumOf { a[it][i] } / present.size
                val step = present.maxOf { abs(a[it][i]) } * TIE
                val keys = if (op == FactorOperator.RANK) DoubleArray(present.size) { key(a[present[it]][i], step) } else null
                val size = when (op) {
                    FactorOperator.SCALE -> present.sumOf { abs(a[it][i]) }
                    FactorOperator.ZSCORE -> sqrt(present.sumOf { (a[it][i] - mean).pow(2) } / (present.size - 1))
                    else -> 1.0
                }
                for ((k, r) in present.withIndex()) {
                    val x = a[r][i]
                    out[r][i] = when (op) {
                        FactorOperator.RANK -> (keys!!.count { it < keys[k] } + 0.5 * (keys.count { it == keys[k] } + 1)) / present.size
                        FactorOperator.SCALE -> if (size > 0) x / size else Double.NaN
                        FactorOperator.DEMEAN -> x - mean
                        else -> if (size > 0) (x - mean) / size else Double.NaN
                    }
                }
            }
            return out
        }
    }

    private const val TIE = 1.0 / (1L shl 36)
    private fun key(x: Double, step: Double) = if (step > 0) Math.rint(x / step) else 0.0
    private fun same(a: Double, b: Double) = abs(a - b) <= maxOf(abs(a), abs(b)) * TIE

    /** `a / b` with the signed epsilon of the reference formulas. */
    private fun divide(a: Double, b: Double): Double =
        if (b == 0.0 || !b.isFinite()) Double.NaN else (a / (b + sign(b) * 1e-12)).let { if (it.isFinite()) it else Double.NaN }

    /** A missing input keeps its place in time: the weight of older values goes on shrinking. */
    private fun recursive(x: DoubleArray, weight: Double): DoubleArray {
        val out = DoubleArray(x.size) { Double.NaN }
        var value = Double.NaN
        var old = 1.0
        for (i in x.indices) {
            if (value.isNaN()) value = x[i] else {
                old *= 1.0 - weight
                if (!x[i].isNaN()) {
                    value = (old * value + weight * x[i]) / (old + weight)
                    old = 1.0
                }
            }
            out[i] = value
        }
        return out
    }

    private fun window(node: FactorNode.Call, x: DoubleArray, y: DoubleArray): DoubleArray {
        val n = node.window
        val out = DoubleArray(x.size) { Double.NaN }
        when (node.operator) {
            FactorOperator.DELAY -> { for (i in n until x.size) out[i] = x[i - n]; return out }
            FactorOperator.DELTA -> { for (i in n until x.size) out[i] = x[i] - x[i - n]; return out }
            else -> Unit
        }
        val pair = node.operator.series == 2
        val weights = when (node.operator) {
            FactorOperator.DECAY -> DoubleArray(n) { it + 1.0 }
            FactorOperator.GWMA -> DoubleArray(n) { 0.9.pow(n - 1 - it) }
            else -> DoubleArray(0)
        }
        val weightSum = weights.sum()
        val sorted = if (node.operator == FactorOperator.QUANTILE) DoubleArray(n) else weights
        var missing = -1
        for (i in x.indices) {
            if (x[i].isNaN() || (pair && y[i].isNaN())) missing = i
            val from = i - n + 1
            if (from <= missing && missing >= 0 || from < 0) continue
            out[i] = when (node.operator) {
                FactorOperator.SUM -> total(x, from, i)
                FactorOperator.MEAN -> total(x, from, i) / n
                FactorOperator.DECAY, FactorOperator.GWMA -> {
                    var sum = 0.0
                    for (k in 0 until n) sum += weights[k] * x[from + k]
                    sum / weightSum
                }
                FactorOperator.TS_MAX -> { var best = x[from]; for (k in from..i) if (x[k] > best) best = x[k]; best }
                FactorOperator.TS_MIN -> { var best = x[from]; for (k in from..i) if (x[k] < best) best = x[k]; best }
                FactorOperator.TS_ARGMAX -> { var best = from; for (k in from..i) if (x[k] >= x[best]) best = k; (best - from).toDouble() }
                FactorOperator.TS_ARGMIN -> { var best = from; for (k in from..i) if (x[k] <= x[best]) best = k; (best - from).toDouble() }
                FactorOperator.TS_RANK -> {
                    var largest = 0.0
                    for (k in from..i) largest = maxOf(largest, abs(x[k]))
                    val own = key(x[i], largest * TIE)
                    var less = 0
                    var equal = 0
                    for (k in from..i) { val other = key(x[k], largest * TIE); if (other < own) less++ else if (other == own) equal++ }
                    (less + 0.5 * (equal + 1)) / n
                }
                FactorOperator.QUANTILE -> {
                    x.copyInto(sorted, 0, from, i + 1)
                    sorted.sort()
                    val position = (n - 1) * node.constants[1]
                    val low = floor(position).toInt()
                    sorted[low] + (sorted[minOf(low + 1, n - 1)] - sorted[low]) * (position - low)
                }
                FactorOperator.STD -> if (constant(x, from, i)) 0.0 else sqrt(covariance(x, x, from, i))
                FactorOperator.SKEW -> if (constant(x, from, i)) Double.NaN else skew(x, from, i)
                FactorOperator.COV -> covariance(x, y, from, i)
                FactorOperator.CORR -> if (constant(x, from, i) || constant(y, from, i)) Double.NaN
                    else (covariance(x, y, from, i) / (sqrt(covariance(x, x, from, i)) * sqrt(covariance(y, y, from, i)))).coerceIn(-1.0, 1.0)
                else -> trend(node.operator, x, from, i)
            }
        }
        return out
    }

    private fun total(x: DoubleArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (k in from..to) sum += x[k]
        return sum
    }

    private fun constant(x: DoubleArray, from: Int, to: Int): Boolean {
        for (k in from + 1..to) if (x[k] != x[from]) return false
        return true
    }

    private fun covariance(x: DoubleArray, y: DoubleArray, from: Int, to: Int): Double {
        val n = to - from + 1
        val mx = total(x, from, to) / n
        val my = total(y, from, to) / n
        var sum = 0.0
        for (k in from..to) sum += (x[k] - mx) * (y[k] - my)
        return sum / (n - 1)
    }

    /** Sample skewness with the usual correction for small samples. */
    private fun skew(x: DoubleArray, from: Int, to: Int): Double {
        val n = (to - from + 1).toDouble()
        val mean = total(x, from, to) / n
        var second = 0.0
        var third = 0.0
        for (k in from..to) { val d = x[k] - mean; second += d * d; third += d * d * d }
        return sqrt(n * (n - 1)) / (n - 2) * (third / n) / (second / n).pow(1.5)
    }

    /** Least squares line through the window against 0..n-1. */
    private fun trend(op: FactorOperator, x: DoubleArray, from: Int, to: Int): Double {
        val n = to - from + 1
        val mean = total(x, from, to) / n
        val center = (n - 1) / 2.0
        var tt = 0.0
        var tx = 0.0
        var xx = 0.0
        for (k in 0 until n) {
            val t = k - center
            val d = x[from + k] - mean
            tt += t * t
            tx += t * d
            xx += d * d
        }
        return when (op) {
            FactorOperator.SLOPE -> tx / tt
            FactorOperator.RESI -> x[to] - (mean + tx / tt * center)
            else -> if (constant(x, from, to)) Double.NaN else tx * tx / (tt * xx)
        }
    }
}
