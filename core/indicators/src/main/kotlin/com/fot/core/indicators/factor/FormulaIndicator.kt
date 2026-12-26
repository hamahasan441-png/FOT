package com.fot.core.indicators.factor

import com.fot.core.indicators.Indicator
import com.fot.core.indicators.IndicatorCategory
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorMetadata
import com.fot.core.indicators.IndicatorPane
import com.fot.core.indicators.IndicatorResult
import com.fot.core.indicators.outSpec
import com.fot.core.indicators.p
import com.fot.core.indicators.rawResult
import com.fot.core.indicators.sanitizedParams
import com.fot.core.model.Candle
import java.util.Collections
import java.util.Random

/**
 * A formula as a line under the chart, or an indicator of two to four named lines, such as
 * `upper = mean(close, 20) + 2 * std(close, 20); lower = mean(close, 20) - 2 * std(close, 20)`.
 *
 * One formula shows the score that a rule about it reads: how far the value is from its recent average, in standard
 * deviations. With [SCORE_BARS] at 0 it shows the value itself. Named lines always show their values. They stand on the
 * prices when every line is a price.
 */
class FormulaIndicator private constructor(val lines: List<Line>, private val tradedVolume: Boolean) : Indicator {
    class Line(val name: String, val expression: FactorExpression)

    private val single: FactorExpression? = lines.singleOrNull()?.expression
    private val lookback = lines.maxOf { it.expression.lookback }

    override val metadata = if (single != null) IndicatorMetadata(
        id = idOf(single.fingerprint), name = single.text, category = IndicatorCategory.STATISTICAL,
        description = "A formula that research found or that you wrote. It is no signal before it passed the tests.",
        params = listOf(p(SCORE_BARS, "Compared with the last bars (0 shows the value)", DEFAULT_BARS.toDouble(), 0.0, 120.0, 20.0)),
        outputs = listOf(outSpec(SINGLE, "Formula", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = lookback + DEFAULT_BARS - 1, missingDataBehavior = MISSING,
    ) else {
        val pane = if (lines.all { isPrice(it.expression) }) IndicatorPane.OVERLAY else IndicatorPane.SEPARATE_PANE
        IndicatorMetadata(
            id = idOf("fl1:" + FactorExpression.sha256(lines.map { it.expression.fingerprint }.sorted().joinToString()).take(24)),
            name = lines.joinToString("; ") { "${it.name} = ${it.expression.text}" }, category = IndicatorCategory.STATISTICAL,
            description = "An indicator of ${lines.size} formulas. It is no signal before it passed the tests.",
            params = emptyList(), outputs = lines.map { outSpec(it.name, it.name, pane) }, pane = pane, warmUpBars = lookback, missingDataBehavior = MISSING,
        )
    }

    override fun warmUp(params: Map<String, Double>): Int = lookback + if (single == null) 0 else maxOf(0, bars(metadata.sanitizedParams(params)) - 1)

    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val n = input.candles.size
        val panel = FactorPanel.of("", input.candles, tradedVolume)
        lines.firstNotNullOfOrNull { it.expression.missing(panel.fields) }?.let { need ->
            return rawResult(metadata, params, n, lines.map { it.name to DoubleArray(n) { Double.NaN } }, warnings = listOf("This formula needs $need, which this market does not give."))
        }
        val bars = if (single == null) 0 else bars(params)
        return rawResult(metadata, params, n, lines.map { it.name to FactorEngine.evaluate(if (bars == 0) it.expression else FactorExpression.parse(scoreText(it.expression.text, bars)), panel).single() })
    }

    private fun bars(params: Map<String, Double>) = params.getValue(SCORE_BARS).toInt().let { if (it < 20) 0 else it }

    companion object {
        /** The key that holds the formula in the display options of a chart indicator. */
        const val OPTION = "formula"
        const val SCORE_BARS = "score_bars"
        const val MAX_LINES = 4
        /** The name of the line of an indicator that is only one formula. */
        const val SINGLE = "value"
        private const val DEFAULT_BARS = 60
        private const val PREFIX = "formula:"
        private const val MISSING = "Null while a window is incomplete, when a division by zero occurs, or when the market does not give a value that the formula needs."
        private val NAMED = Regex("([A-Za-z][A-Za-z0-9_]{0,15})\\s*=(?!=)\\s*(.+)", RegexOption.DOT_MATCHES_ALL)
        private val words = FactorField.entries.map { it.text }.toSet() + FactorOperator.byText.keys

        /** Distance of [formula] from its mean of the last [bars] bars, in standard deviations. */
        fun scoreText(formula: String, bars: Int): String = "(($formula) - mean($formula, $bars)) / std($formula, $bars)"

        private fun idOf(fingerprint: String) = PREFIX + fingerprint.substringAfter(':').take(12)

        /** Throws [FactorSyntaxException] with a reason for the owner when [text] cannot be drawn for one market. */
        fun of(text: String, tradedVolume: Boolean = false): FormulaIndicator {
            val lines = lines(text)
            if (lines.any { it.expression.crossSectional }) throw FactorSyntaxException("The formula compares several instruments, and a chart shows one.")
            lines.singleOrNull()?.let { FactorExpression.parse(scoreText(it.expression.text, 120)) }
            return FormulaIndicator(lines, tradedVolume)
        }

        /** The lines of [text]. A formula alone, with or without a name, is one line with the name [SINGLE]. */
        fun lines(text: String): List<Line> {
            val parts = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size < 2) return listOf(Line(SINGLE, FactorExpression.parse(parts.firstOrNull()?.let { NAMED.matchEntire(it)?.groupValues?.get(2) ?: it }.orEmpty())))
            if (parts.size > MAX_LINES) throw FactorSyntaxException("An indicator has $MAX_LINES lines at most.")
            val lines = parts.map { part ->
                val (name, formula) = (NAMED.matchEntire(part) ?: throw FactorSyntaxException("'${part.take(40)}' has no name. Write upper = ...; lower = ....")).destructured
                if (name.lowercase() in words) throw FactorSyntaxException("'$name' is a word of the formula language and no name for a line.")
                Line(name.lowercase(), FactorExpression.parse(formula))
            }
            if (lines.map { it.name }.toSet().size < lines.size) throw FactorSyntaxException("Two lines have the same name.")
            if (lines.map { it.expression.fingerprint }.toSet().size < lines.size) throw FactorSyntaxException("Two lines are the same calculation.")
            return lines
        }

        /** The answers of [isPrice]. The chart asks again at every change. */
        private val known = Collections.synchronizedMap(object : LinkedHashMap<String, Boolean>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 200
        })

        /** True for a value that lies near the price and moves with it: when every price is higher by one amount, so is the value. */
        internal fun isPrice(e: FactorExpression): Boolean = known[e.fingerprint] ?: run {
            val low = FactorEngine.evaluate(e, FactorPanel.of("", bars(0.0), true)).single()
            val high = FactorEngine.evaluate(e, FactorPanel.of("", bars(RAISED), true)).single()
            val change = low.indices.filter { low[it].isFinite() && high[it].isFinite() }.map { high[it] - low[it] }
            (change.size > 100 && change.all { it in 0.8 * RAISED..1.25 * RAISED } && low.last() in 50.0..200.0).also { known[e.fingerprint] = it }
        }

        private const val RAISED = 10.0

        /** Invented bars around 100, all higher by [raised]. */
        private fun bars(raised: Double): List<Candle> {
            val r = Random(20_261_223L)
            val futures = MadeFutures(7L)
            val other = MadeOther(7L)
            var price = 100.0
            return List(FactorExpression.MAX_WINDOW + 200) { i ->
                val open = price
                price += 0.2 * r.nextGaussian() + 0.01 * (100.0 - price)
                val volume = 50.0 + r.nextInt(100)
                val top = maxOf(open, price) + 0.2 * r.nextDouble()
                val bottom = minOf(open, price) - 0.2 * r.nextDouble()
                Candle(i * 3_600_000L, open + raised, top + raised, bottom + raised, price + raised, volume, tradedValue = volume * ((open + price) / 2 + raised), boughtVolume = volume * (0.3 + 0.4 * r.nextDouble()), futures = futures.next(), other = other.next())
            }
        }
    }
}
