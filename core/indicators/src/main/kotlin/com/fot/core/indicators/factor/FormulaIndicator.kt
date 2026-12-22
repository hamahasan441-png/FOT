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

/**
 * A formula as a line under the chart. It shows the score that a rule about this formula reads: how far the
 * value is from its recent average, in standard deviations. With [SCORE_BARS] at 0 it shows the value itself.
 */
class FormulaIndicator private constructor(private val expression: FactorExpression, private val tradedVolume: Boolean) : Indicator {
    override val metadata = IndicatorMetadata(
        id = idOf(expression), name = expression.text, category = IndicatorCategory.STATISTICAL,
        description = "A formula that research found or that you wrote. It is no signal before it passed the tests.",
        params = listOf(p(SCORE_BARS, "Compared with the last bars (0 shows the value)", DEFAULT_BARS.toDouble(), 0.0, 120.0, 20.0)),
        outputs = listOf(outSpec("value", "Formula", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = expression.lookback + DEFAULT_BARS - 1,
        missingDataBehavior = "Null while a window is incomplete, when a division by zero occurs, or when the market has no traded volume and the formula needs it.",
    )

    override fun warmUp(params: Map<String, Double>): Int = expression.lookback + maxOf(0, bars(metadata.sanitizedParams(params)) - 1)

    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val n = input.candles.size
        if (expression.fields.any { it.needsTradedVolume } && !tradedVolume)
            return rawResult(metadata, params, n, listOf("value" to DoubleArray(n) { Double.NaN }), warnings = listOf("This formula needs traded volume, and this market gives none."))
        val bars = bars(params)
        val shown = if (bars == 0) expression else FactorExpression.parse(scoreText(expression.text, bars))
        return rawResult(metadata, params, n, listOf("value" to FactorEngine.evaluate(shown, FactorPanel.of("", input.candles, tradedVolume)).single()))
    }

    private fun bars(params: Map<String, Double>) = params.getValue(SCORE_BARS).toInt().let { if (it < 20) 0 else it }

    companion object {
        /** The key that holds the formula in the display options of a chart indicator. */
        const val OPTION = "formula"
        const val SCORE_BARS = "score_bars"
        private const val DEFAULT_BARS = 60
        private const val PREFIX = "formula:"

        /** Distance of [formula] from its mean of the last [bars] bars, in standard deviations. */
        fun scoreText(formula: String, bars: Int): String = "(($formula) - mean($formula, $bars)) / std($formula, $bars)"

        private fun idOf(expression: FactorExpression) = PREFIX + expression.fingerprint.substringAfter(':').take(12)

        /** Throws [FactorSyntaxException] with a reason for the owner when [text] cannot be drawn for one market. */
        fun of(text: String, tradedVolume: Boolean = false): FormulaIndicator {
            val expression = FactorExpression.parse(text)
            if (expression.crossSectional) throw FactorSyntaxException("The formula compares several instruments, and a chart shows one.")
            if (FactorField.VWAP in expression.fields) throw FactorSyntaxException("The formula needs the traded value of every bar.")
            FactorExpression.parse(scoreText(expression.text, 120))
            return FormulaIndicator(expression, tradedVolume)
        }
    }
}
