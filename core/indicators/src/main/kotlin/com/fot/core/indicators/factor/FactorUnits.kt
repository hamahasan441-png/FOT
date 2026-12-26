package com.fot.core.indicators.factor

import kotlin.math.abs

/**
 * The unit of a formula. A price and a volume can be multiplied and divided, but their sum or comparison depends on
 * the currency and on the size of a lot, so it says nothing about a market. The prices of two markets are two units.
 *
 * A written number goes with every unit, because formulas use small ones against a division by zero. A logarithm is
 * a plain number: another unit only moves it by a constant.
 */
internal object FactorUnits {
    /** Exponents of the price, the volume and the price of the other market. */
    private data class Unit(val price: Double = 0.0, val volume: Double = 0.0, val other: Double = 0.0) {
        val plain get() = abs(price) < NEAR && abs(volume) < NEAR && abs(other) < NEAR

        fun like(b: Unit) = plus(b, -1.0).plain
        fun plus(b: Unit, times: Double = 1.0) = Unit(price + times * b.price, volume + times * b.volume, other + times * b.other)
        fun times(x: Double) = Unit(price * x, volume * x, other * x)

        override fun toString(): String = if (plain) "a plain number" else
            listOf("price" to price, "volume" to volume, "price of the other market" to other).filter { abs(it.second) >= NEAR }
                .joinToString(" x ") { (name, x) -> if (abs(x - 1) < NEAR) name else "$name^${if (x % 1.0 == 0.0) x.toInt() else x}" }
    }

    private class Mixed(message: String) : Exception(message)

    private const val NEAR = 1e-9
    private val PLAIN = Unit()

    /** What [root] mixes, or null when its units fit. */
    fun conflict(root: FactorNode): String? = try { unit(root); null } catch (e: Mixed) { e.message }

    /** Null stands for a number, which goes with every unit. */
    private fun unit(node: FactorNode): Unit? = when (node) {
        is FactorNode.Number -> null
        is FactorNode.Field -> of(node.field)
        is FactorNode.Binary -> {
            val a = unit(node.left)
            val b = unit(node.right)
            when (node.symbol) {
                "*" -> if (a == null && b == null) null else (a ?: PLAIN).plus(b ?: PLAIN)
                "/" -> if (a == null && b == null) null else (a ?: PLAIN).plus(b ?: PLAIN, -1.0)
                "+", "-" -> same(node, a, b)
                else -> { same(node, a, b); PLAIN }
            }
        }
        is FactorNode.Call -> call(node, node.inputs.map(::unit))
    }

    private fun call(node: FactorNode.Call, of: List<Unit?>): Unit? = when (node.operator) {
        FactorOperator.MAX, FactorOperator.MIN -> same(node, of[0], of[1])
        FactorOperator.IF -> { plain(node, of[0]); same(node, of[1], of[2]) }
        FactorOperator.AND, FactorOperator.OR -> { of.forEach { plain(node, it) }; PLAIN }
        FactorOperator.POW -> {
            plain(node, of[1])
            val power = node.inputs[1] as? FactorNode.Number
            // A power that changes from bar to bar would give every bar another unit.
            if (power == null) { plain(node, of[0]); PLAIN } else of[0]?.times(power.value)
        }
        FactorOperator.COV -> (of[0] ?: PLAIN).plus(of[1] ?: PLAIN)
        FactorOperator.SIGN, FactorOperator.LOG, FactorOperator.RSQR, FactorOperator.SKEW, FactorOperator.TS_ARGMAX, FactorOperator.TS_ARGMIN, FactorOperator.TS_RANK,
        FactorOperator.CORR, FactorOperator.RANK, FactorOperator.SCALE, FactorOperator.ZSCORE -> PLAIN
        FactorOperator.ABS, FactorOperator.DELAY, FactorOperator.DELTA, FactorOperator.MEAN, FactorOperator.SUM, FactorOperator.DECAY, FactorOperator.GWMA, FactorOperator.SLOPE,
        FactorOperator.RESI, FactorOperator.STD, FactorOperator.TS_MAX, FactorOperator.TS_MIN, FactorOperator.QUANTILE, FactorOperator.SMA, FactorOperator.DEMEAN -> of[0]
    }

    private fun same(node: FactorNode, a: Unit?, b: Unit?): Unit? {
        if (a != null && b != null && !a.like(b)) throw Mixed("'${node.text().short()}' mixes $a with $b.")
        return a ?: b
    }

    private fun plain(node: FactorNode, x: Unit?) {
        if (x != null && !x.plain) throw Mixed("'${node.text().short()}' needs a plain number and gets $x.")
    }

    private fun String.short() = if (length > 80) take(77) + "..." else this

    private fun of(field: FactorField): Unit = when (field) {
        FactorField.OPEN, FactorField.HIGH, FactorField.LOW, FactorField.CLOSE, FactorField.VWAP -> Unit(price = 1.0)
        FactorField.VOLUME, FactorField.BOUGHT, FactorField.OPEN_INTEREST -> Unit(volume = 1.0)
        FactorField.OTHER_HIGH, FactorField.OTHER_LOW, FactorField.OTHER_CLOSE -> Unit(other = 1.0)
        FactorField.FUNDING, FactorField.LONG_SHORT, FactorField.TOP_LONG_SHORT -> PLAIN
    }
}
