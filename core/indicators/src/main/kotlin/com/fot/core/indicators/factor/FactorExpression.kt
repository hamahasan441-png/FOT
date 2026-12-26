package com.fot.core.indicators.factor

import java.security.MessageDigest
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs

/** Bar columns a formula can read. [VOLUME] and [VWAP] need volume traded on an exchange, some a perpetual future, and the last three another market. */
enum class FactorField(
    /** What the source must give for this value, or null for a value that every bar has. */
    val need: String? = null,
) {
    OPEN, HIGH, LOW, CLOSE,
    VOLUME("exchange-reported volume"),
    /** Traded value of the bar divided by its volume. */
    VWAP("the traded value of every bar"),
    /** The part of the volume that buyers took from the order book. */
    BOUGHT("the volume that buyers took in every bar"),
    /** The newest funding rate. */
    FUNDING("the funding rate of a perpetual"),
    OPEN_INTEREST("the open interest of a perpetual"),
    /** Accounts that are long, divided by the accounts that are short. */
    LONG_SHORT("the ratio of long to short accounts"),
    /** The same for the positions of the largest traders. */
    TOP_LONG_SHORT("the ratio of long to short positions of large traders"),
    /** The bar of the market that stands beside this one, over the same time. */
    OTHER_HIGH(OTHER), OTHER_LOW(OTHER), OTHER_CLOSE(OTHER);

    val text = name.lowercase(Locale.ROOT)

    /** Only the exchange of a perpetual future states it. */
    val ofFutures: Boolean get() = this == FUNDING || this == OPEN_INTEREST || this == LONG_SHORT || this == TOP_LONG_SHORT
    /** Only a dataset with two markets side by side has it. */
    val ofOther: Boolean get() = this == OTHER_HIGH || this == OTHER_LOW || this == OTHER_CLOSE
}

private const val OTHER = "another market beside this one"

/** Whether an operator looks at one bar, back in time, or across the instruments of a panel. */
enum class OperatorKind { ELEMENT, WINDOW, RECURSIVE, CROSS_SECTION }

/**
 * Every function of the formula language. [series] counts the leading series arguments and
 * [constants] the numeric ones after them. No operator can read a later bar.
 */
enum class FactorOperator(val kind: OperatorKind, val series: Int, val constants: Int = 0, val linear: Boolean = false) {
    ABS(OperatorKind.ELEMENT, 1), SIGN(OperatorKind.ELEMENT, 1), LOG(OperatorKind.ELEMENT, 1),
    MAX(OperatorKind.ELEMENT, 2), MIN(OperatorKind.ELEMENT, 2),
    /** sign(a) * |a|^b */
    POW(OperatorKind.ELEMENT, 2),
    AND(OperatorKind.ELEMENT, 2), OR(OperatorKind.ELEMENT, 2), IF(OperatorKind.ELEMENT, 3),
    DELAY(OperatorKind.WINDOW, 1, 1, true), DELTA(OperatorKind.WINDOW, 1, 1, true),
    MEAN(OperatorKind.WINDOW, 1, 1, true), SUM(OperatorKind.WINDOW, 1, 1, true),
    /** Weights 1..n, the newest bar has weight n. */
    DECAY(OperatorKind.WINDOW, 1, 1, true),
    /** Weights 0.9^age, normalized. */
    GWMA(OperatorKind.WINDOW, 1, 1, true),
    SLOPE(OperatorKind.WINDOW, 1, 1, true), RESI(OperatorKind.WINDOW, 1, 1, true),
    RSQR(OperatorKind.WINDOW, 1, 1), STD(OperatorKind.WINDOW, 1, 1), SKEW(OperatorKind.WINDOW, 1, 1),
    TS_MAX(OperatorKind.WINDOW, 1, 1), TS_MIN(OperatorKind.WINDOW, 1, 1),
    /** Position in the window from 0 (oldest). Ties resolve to the newest bar. */
    TS_ARGMAX(OperatorKind.WINDOW, 1, 1), TS_ARGMIN(OperatorKind.WINDOW, 1, 1),
    TS_RANK(OperatorKind.WINDOW, 1, 1), QUANTILE(OperatorKind.WINDOW, 1, 2),
    CORR(OperatorKind.WINDOW, 2, 1), COV(OperatorKind.WINDOW, 2, 1),
    /** Recursive average x*m/n + previous*(1 - m/n). Its first value is its first input. */
    SMA(OperatorKind.RECURSIVE, 1, 2, true),
    RANK(OperatorKind.CROSS_SECTION, 1), SCALE(OperatorKind.CROSS_SECTION, 1),
    DEMEAN(OperatorKind.CROSS_SECTION, 1), ZSCORE(OperatorKind.CROSS_SECTION, 1);

    val text = name.lowercase(Locale.ROOT)

    companion object {
        val byText = entries.associateBy { it.text }
    }
}

sealed interface FactorNode {
    data class Number(val value: Double) : FactorNode
    data class Field(val field: FactorField) : FactorNode
    /** [symbol] is one of + - * / < <= */
    data class Binary(val symbol: String, val left: FactorNode, val right: FactorNode) : FactorNode
    data class Call(val operator: FactorOperator, val inputs: List<FactorNode>, val constants: List<Double> = emptyList()) : FactorNode {
        val window: Int get() = constants[0].toInt()
    }

    /** The formula in its language. Parsing it gives the same tree. */
    fun text(): String = when (this) {
        is Number -> number(value)
        is Field -> field.text
        is Binary -> "(${left.text()} $symbol ${right.text()})"
        is Call -> "${operator.text}(${(inputs.map { it.text() } + constants.map(::number)).joinToString(", ")})"
    }

    private fun number(x: Double) = if (x % 1.0 == 0.0 && abs(x) < 1e15) x.toLong().toString() else x.toString().replace("E", "e")
}

class FactorSyntaxException(message: String) : IllegalArgumentException(message)

/**
 * A formula over closed bars, for example `-1 * ts_max(corr(ts_rank(volume, 5), ts_rank(high, 5), 5), 3)`.
 *
 * The language has fixed fields and operators, no names, loops or calls to code, and limits on
 * size and window, so a formula written by a model can be parsed and computed safely.
 */
class FactorExpression private constructor(val text: String, val root: FactorNode) {
    val fields: Set<FactorField>
    val crossSectional: Boolean

    /** True when the value also depends on how far back the history starts. */
    val recursive: Boolean

    /** Bars before the current one that the windows reach. */
    val lookback: Int

    init {
        val found = sortedSetOf<FactorField>()
        var cross = false
        var recurs = false
        fun reach(node: FactorNode): Int = when (node) {
            is FactorNode.Number -> 0
            is FactorNode.Field -> { found += node.field; 0 }
            is FactorNode.Binary -> maxOf(reach(node.left), reach(node.right))
            is FactorNode.Call -> {
                if (node.operator.kind == OperatorKind.CROSS_SECTION) cross = true
                if (node.operator.kind == OperatorKind.RECURSIVE) recurs = true
                node.inputs.maxOf(::reach) + when {
                    node.operator.kind != OperatorKind.WINDOW -> 0
                    node.operator == FactorOperator.DELAY || node.operator == FactorOperator.DELTA -> node.window
                    else -> node.window - 1
                }
            }
        }
        lookback = reach(root)
        fields = found
        crossSectional = cross
        recursive = recurs
    }

    /** What the data must also give, when [given] is what it has. Null when the formula can be computed. */
    fun missing(given: Set<FactorField>): String? = when {
        given.containsAll(fields) -> null
        // The traded value and the buyers are parts of a volume that is not there either.
        FactorField.VOLUME !in given && fields.any { it in OF_VOLUME } -> FactorField.VOLUME.need
        else -> fields.first { it !in given }.need
    }

    /** Two units that this formula adds or compares, such as a price and a volume, or null when its units fit. */
    val unitConflict: String? by lazy { FactorUnits.conflict(root) }

    /** Normal form: equal for formulas that differ only in order, scaling or notation. */
    val canonical: String by lazy { FactorCanonicalForm.of(root).text() }

    /** Identifies the calculation. Two formulas with one fingerprint give the same values. */
    val fingerprint: String by lazy { "fx1:" + sha256(canonical).take(24) }

    /** Identifies the information in a formula: scale, offset and sign are left out. */
    val signalFingerprint: String by lazy {
        "sx1:" + sha256(FactorCanonicalForm.of(root).shape()).take(24)
    }

    /** Identifies the order that a formula gives: scale and offset are left out, the direction is kept. */
    val orderFingerprint: String by lazy {
        "ox1:" + sha256(FactorCanonicalForm.of(root).directedShape()).take(24)
    }

    override fun toString(): String = text

    companion object {
        private val OF_VOLUME = setOf(FactorField.VOLUME, FactorField.VWAP, FactorField.BOUGHT)

        internal fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        const val MAX_TEXT = 2_000
        const val MAX_NODES = 320
        const val MAX_DEPTH = 24
        const val MAX_WINDOW = 512
        const val MAX_LOOKBACK = 1_500

        fun parse(text: String): FactorExpression {
            if (text.length > MAX_TEXT) throw FactorSyntaxException("The formula is longer than $MAX_TEXT characters.")
            val expression = FactorExpression(text.trim(), Parser(text).parse())
            if (expression.fields.isEmpty()) throw FactorSyntaxException("The formula reads no market field.")
            if (expression.lookback > MAX_LOOKBACK) throw FactorSyntaxException("The formula reaches back more than $MAX_LOOKBACK bars.")
            return expression
        }
    }

    /** Recursive descent: comparison, sum, product, unary minus, primary. */
    private class Parser(private val text: String) {
        private var at = 0
        private var nodes = 0
        private var depth = 0

        fun parse(): FactorNode {
            val node = comparison()
            space()
            if (at != text.length) fail("Unexpected '${text[at]}'")
            return node
        }

        private fun fail(message: String): Nothing = throw FactorSyntaxException("$message at position ${at + 1}.")

        private fun <T : FactorNode> node(value: T): T {
            if (++nodes > MAX_NODES) fail("More than $MAX_NODES parts")
            return value
        }

        private fun space() { while (at < text.length && text[at].isWhitespace()) at++ }

        private fun take(symbol: String): Boolean {
            space()
            if (!text.startsWith(symbol, at)) return false
            at += symbol.length
            return true
        }

        private fun comparison(): FactorNode {
            if (++depth > MAX_DEPTH) fail("Nested deeper than $MAX_DEPTH levels")
            val left = sum()
            val result = when {
                take("<=") -> node(FactorNode.Binary("<=", left, sum()))
                take(">=") -> { val right = sum(); node(FactorNode.Binary("<=", right, left)) }
                take("<") -> node(FactorNode.Binary("<", left, sum()))
                take(">") -> { val right = sum(); node(FactorNode.Binary("<", right, left)) }
                else -> left
            }
            depth--
            return result
        }

        private fun sum(): FactorNode {
            var left = product()
            while (true) left = when {
                take("+") -> node(FactorNode.Binary("+", left, product()))
                take("-") -> node(FactorNode.Binary("-", left, product()))
                else -> return left
            }
        }

        private fun product(): FactorNode {
            var left = unary()
            while (true) left = when {
                take("*") -> node(FactorNode.Binary("*", left, unary()))
                take("/") -> node(FactorNode.Binary("/", left, unary()))
                else -> return left
            }
        }

        private fun unary(): FactorNode {
            var negative = false
            while (take("-")) negative = !negative
            val value = primary()
            return when {
                !negative -> value
                value is FactorNode.Number -> FactorNode.Number(-value.value)
                else -> node(FactorNode.Binary("*", FactorNode.Number(-1.0), value))
            }
        }

        private fun number(): Double {
            space()
            val start = at
            if (at < text.length && text[at] == '-') at++
            while (at < text.length && (text[at].isDigit() || text[at] == '.')) at++
            if (at < text.length && text[at] == 'e') {
                at++
                if (at < text.length && text[at] == '-') at++
                while (at < text.length && text[at].isDigit()) at++
            }
            return text.substring(start, at).toDoubleOrNull()?.takeIf { it.isFinite() } ?: run { at = start; fail("A number is needed") }
        }

        private fun primary(): FactorNode {
            if (take("(")) {
                val inside = comparison()
                if (!take(")")) fail("')' is missing")
                return inside
            }
            space()
            if (at >= text.length) fail("The formula ends too early")
            if (text[at].isDigit() || text[at] == '.') return node(FactorNode.Number(number()))
            val start = at
            while (at < text.length && (text[at] in 'a'..'z' || text[at] == '_')) at++
            val word = text.substring(start, at)
            if (!take("(")) {
                val field = FactorField.entries.firstOrNull { it.text == word }
                if (field == null) { at = start; fail("Unknown field '$word'") }
                return node(FactorNode.Field(field))
            }
            val operator = FactorOperator.byText[word] ?: run { at = start; fail("Unknown function '$word'") }
            val inputs = ArrayList<FactorNode>(operator.series)
            repeat(operator.series) { i ->
                if (i > 0 && !take(",")) fail("$word needs ${operator.series + operator.constants} arguments")
                inputs += comparison()
            }
            val constants = ArrayList<Double>(operator.constants)
            repeat(operator.constants) {
                if (!take(",")) fail("$word needs ${operator.series + operator.constants} arguments")
                constants += number()
            }
            if (!take(")")) fail("')' is missing")
            check(operator, constants)
            return node(FactorNode.Call(operator, inputs, constants))
        }

        private fun check(operator: FactorOperator, constants: List<Double>) {
            if (constants.isEmpty()) return
            val n = constants[0]
            val least = when (operator) {
                FactorOperator.STD, FactorOperator.CORR, FactorOperator.COV, FactorOperator.SLOPE,
                FactorOperator.RESI, FactorOperator.RSQR -> 2.0
                FactorOperator.SKEW -> 3.0
                else -> 1.0
            }
            // A lag below 1 would read the current or a later bar.
            if (n % 1.0 != 0.0 || n < least || n > MAX_WINDOW) fail("${operator.text} needs a whole window from ${least.toInt()} to $MAX_WINDOW")
            if (operator == FactorOperator.SMA && (constants[1] <= 0.0 || constants[1] > n)) fail("sma needs a weight from above 0 to its length")
            if (operator == FactorOperator.QUANTILE && constants[1] !in 0.0..1.0) fail("quantile needs a level from 0 to 1")
        }
    }
}

/**
 * A formula as `offset + sum(coefficient * term)`, each term in a fixed notation. Delays are
 * moved to the fields, constant factors out of every operator that allows it, and arguments
 * without a meaning in their order are sorted.
 */
internal class FactorCanonicalForm private constructor(private val terms: TreeMap<String, Double>, private val offset: Double) {
    private val constant get() = terms.isEmpty()

    fun text(): String = buildString {
        for ((term, coefficient) in terms) {
            if (isNotEmpty()) append('+')
            if (coefficient != 1.0) append(show(coefficient)).append('*')
            append(term)
        }
        if (offset != 0.0 || constant) { if (isNotEmpty()) append('+'); append(show(offset)) }
    }

    fun shape(): String = if (constant) "constant" else unit().second.text()

    fun directedShape(): String = if (constant) "constant" else (if (unit().first < 0) "-" else "") + shape()

    /** The factor and the same terms scaled so that the first coefficient is 1, without offset. */
    private fun unit(): Pair<Double, FactorCanonicalForm> {
        val scale = terms.firstEntry().value
        return scale to FactorCanonicalForm(TreeMap(terms.mapValues { it.value / scale }), 0.0)
    }

    private fun plus(other: FactorCanonicalForm, factor: Double): FactorCanonicalForm {
        val merged = TreeMap(terms)
        for ((term, value) in other.terms) {
            val sum = (merged[term] ?: 0.0) + factor * value
            if (abs(sum) <= 1e-12 * abs(value)) merged.remove(term) else merged[term] = sum
        }
        return FactorCanonicalForm(merged, offset + factor * other.offset)
    }

    private fun times(factor: Double) =
        if (factor == 0.0) number(0.0) else FactorCanonicalForm(TreeMap(terms.mapValues { it.value * factor }), offset * factor)

    /** The product written out term by term, or as one part when that would be long. */
    private fun times(other: FactorCanonicalForm): FactorCanonicalForm {
        if (constant) return other.times(offset)
        if (other.constant) return times(other.offset)
        fun size(form: FactorCanonicalForm) = form.terms.size + if (form.offset != 0.0) 1 else 0
        if (size(this) * size(other) > MAX_PRODUCT) {
            val (x, left) = asProduct()
            val (y, right) = other.asProduct()
            return product(left + right).times(x * y)
        }
        fun parts(form: FactorCanonicalForm) = form.terms.map { splitProduct(it.key) to it.value } +
            if (form.offset != 0.0) listOf(emptyList<String>() to form.offset) else emptyList()
        var result = number(0.0)
        for ((left, x) in parts(this)) for ((right, y) in parts(other)) result = result.plus(product(left + right), x * y)
        return result
    }

    private fun inverse(): FactorCanonicalForm {
        val (scale, parts) = asProduct()
        return product(parts.map { if (it.startsWith("inv(")) it.removeSurrounding("inv(", ")") else "inv($it)" }).times(1.0 / scale)
    }

    private fun addOffset(value: Double) = FactorCanonicalForm(terms, offset + value)

    /** The factor and the terms of a product; a sum stays together as one part. */
    private fun asProduct(): Pair<Double, List<String>> {
        if (offset == 0.0 && terms.size == 1) return terms.firstEntry().value to splitProduct(terms.firstKey())
        val scale = terms.firstEntry().value
        return scale to listOf("(" + times(1.0 / scale).text() + ")")
    }

    companion object {
        private fun show(value: Double): String {
            val rounded = String.format(Locale.ROOT, "%.9e", value).toDouble()
            return if (rounded % 1.0 == 0.0 && abs(rounded) < 1e15) rounded.toLong().toString() else rounded.toString()
        }

        private fun number(value: Double) = FactorCanonicalForm(TreeMap(), value)
        private const val MAX_PRODUCT = 64

        /** Sorted parts, without a part and its inverse. */
        private fun product(parts: List<String>): FactorCanonicalForm {
            val left = parts.toMutableList()
            for (part in parts) if (part in left && "inv($part)" in left) { left.remove(part); left.remove("inv($part)") }
            return if (left.isEmpty()) number(1.0) else term(left.sorted().joinToString("·"))
        }

        private fun term(text: String) = FactorCanonicalForm(TreeMap(mapOf(text to 1.0)), 0.0)

        /** Splits a term at the `·` signs that stand outside brackets. */
        private fun splitProduct(text: String): List<String> {
            val parts = ArrayList<String>()
            var depth = 0
            var start = 0
            for ((i, c) in text.withIndex()) when (c) {
                '(' -> depth++
                ')' -> depth--
                '·' -> if (depth == 0) { parts += text.substring(start, i); start = i + 1 }
            }
            return parts + text.substring(start)
        }

        fun of(node: FactorNode, delay: Int = 0): FactorCanonicalForm = when (node) {
            is FactorNode.Number -> number(node.value)
            is FactorNode.Field -> term(if (delay == 0) node.field.text else "${node.field.text}@$delay")
            is FactorNode.Binary -> binary(node, delay)
            is FactorNode.Call -> call(node, delay)
        }

        private fun binary(node: FactorNode.Binary, delay: Int): FactorCanonicalForm {
            val a = of(node.left, delay)
            val b = of(node.right, delay)
            return when (node.symbol) {
                "+" -> a.plus(b, 1.0)
                "-" -> a.plus(b, -1.0)
                "*" -> a.times(b)
                "/" -> when {
                    b.constant -> if (b.offset != 0.0) a.times(1.0 / b.offset) else term("undefined")
                    !a.constant && a.offset == 0.0 && b.offset == 0.0 && a.shape() == b.shape() -> number(a.unit().first / b.unit().first)
                    else -> a.times(b.inverse())
                }
                else -> { // a < b is (a - b) < 0, written with a leading coefficient of 1
                    val difference = a.plus(b, -1.0)
                    if (difference.constant) term("${node.symbol}(${difference.text()})") else {
                        val scale = difference.terms.firstEntry().value
                        val symbol = if (scale > 0) node.symbol else if (node.symbol == "<") ">" else ">="
                        val limit = -difference.offset / scale
                        term("is(${difference.unit().second.text()}$symbol${show(if (limit == 0.0) 0.0 else limit)})")
                    }
                }
            }
        }

        private fun call(node: FactorNode.Call, delay: Int): FactorCanonicalForm {
            val op = node.operator
            if (op == FactorOperator.DELAY) return of(node.inputs[0], delay + node.window)
            if (op == FactorOperator.DELTA) return of(node.inputs[0], delay).plus(of(node.inputs[0], delay + node.window), -1.0)
            val inputs = node.inputs.map { of(it, delay) }
            val x = inputs[0]
            val constants = node.constants.joinToString("") { "," + show(it) }
            fun plain(arguments: List<String>) = term("${op.text}(${arguments.joinToString(",")}$constants)")
            if (x.constant && inputs.size == 1) return plain(listOf(x.text()))
            if (op.linear) return linear(op, node, x)
            return when (op) {
                FactorOperator.AND, FactorOperator.OR -> plain(inputs.map { it.text() }.sorted())
                // max(a, b) is (a + b + |a - b|) / 2, which gives max(x, 0) and max(-x, 0) one notation.
                FactorOperator.MAX, FactorOperator.MIN -> {
                    val sign = if (op == FactorOperator.MAX) 0.5 else -0.5
                    x.plus(inputs[1], 1.0).times(0.5).plus(magnitude(x.plus(inputs[1], -1.0)), sign)
                }
                FactorOperator.LOG, FactorOperator.POW, FactorOperator.IF -> plain(inputs.map { it.text() })
                FactorOperator.ABS -> magnitude(x)
                FactorOperator.SIGN -> x.terms.firstEntry().value.let { scale ->
                    plain(listOf(x.times(1.0 / scale).text())).times(if (scale > 0) 1.0 else -1.0)
                }
                FactorOperator.STD, FactorOperator.RSQR, FactorOperator.SKEW, FactorOperator.ZSCORE, FactorOperator.DEMEAN -> {
                    val (scale, unit) = x.unit()
                    plain(listOf(unit.text())).times(when (op) {
                        FactorOperator.STD -> abs(scale)
                        FactorOperator.RSQR -> 1.0
                        FactorOperator.ZSCORE, FactorOperator.SKEW -> if (scale > 0) 1.0 else -1.0
                        else -> scale
                    })
                }
                FactorOperator.SCALE -> if (x.offset != 0.0) plain(listOf(x.text())) else {
                    val (scale, unit) = x.unit()
                    plain(listOf(unit.text())).times(if (scale > 0) 1.0 else -1.0)
                }
                FactorOperator.TS_MAX, FactorOperator.TS_MIN, FactorOperator.TS_ARGMAX, FactorOperator.TS_ARGMIN -> {
                    val (scale, unit) = x.unit()
                    val used = if (scale > 0) op else when (op) {
                        FactorOperator.TS_MAX -> FactorOperator.TS_MIN
                        FactorOperator.TS_MIN -> FactorOperator.TS_MAX
                        FactorOperator.TS_ARGMAX -> FactorOperator.TS_ARGMIN
                        else -> FactorOperator.TS_ARGMAX
                    }
                    val value = term("${used.text}(${unit.text()}$constants)")
                    if (op == FactorOperator.TS_MAX || op == FactorOperator.TS_MIN) value.times(scale).addOffset(x.offset) else value
                }
                FactorOperator.TS_RANK -> {
                    // The average rank of -x in n values is n + 1 minus the rank of x.
                    val (scale, unit) = x.unit()
                    val value = plain(listOf(unit.text()))
                    if (scale > 0) value else value.times(-1.0).addOffset(1.0 + 1.0 / node.window)
                }
                FactorOperator.RANK -> {
                    val (scale, unit) = x.unit()
                    plain(listOf(if (scale > 0) unit.text() else unit.times(-1.0).text()))
                }
                FactorOperator.CORR, FactorOperator.COV -> {
                    val y = inputs[1]
                    if (x.constant || y.constant) return plain(inputs.map { it.text() }.sorted())
                    val (a, left) = x.unit()
                    val (b, right) = y.unit()
                    val factor = if (op == FactorOperator.COV) a * b else if (a * b > 0) 1.0 else -1.0
                    plain(listOf(left.text(), right.text()).sorted()).times(factor)
                }
                FactorOperator.QUANTILE -> {
                    val (scale, unit) = x.unit()
                    if (scale > 0) plain(listOf(unit.text())).times(scale).addOffset(x.offset)
                    else term("${op.text}(${unit.text()},${show(node.constants[0])},${show(1.0 - node.constants[1])})").times(scale).addOffset(x.offset)
                }
                else -> plain(inputs.map { it.text() })
            }
        }

        private fun magnitude(x: FactorCanonicalForm): FactorCanonicalForm {
            if (x.constant) return number(abs(x.offset))
            val scale = x.terms.firstEntry().value
            return term("abs(${x.times(1.0 / scale).text()})").times(abs(scale))
        }

        private fun linear(op: FactorOperator, node: FactorNode.Call, x: FactorCanonicalForm): FactorCanonicalForm {
            val n = node.window
            // A sum is n means; a recursive average depends only on m/n.
            val (name, factor) = when (op) {
                FactorOperator.SUM -> "mean" to n.toDouble()
                else -> op.text to 1.0
            }
            val parameter = if (op == FactorOperator.SMA) show(node.constants[1] / n) else show(n.toDouble())
            val keepsConstant = op != FactorOperator.SLOPE && op != FactorOperator.RESI
            if (n == 1 && name != "sma") return x.times(factor)
            var result = number(if (keepsConstant) x.offset * factor else 0.0)
            for ((term, coefficient) in x.terms) result = result.plus(term("$name($term,$parameter)"), coefficient * factor)
            return result
        }
    }
}
