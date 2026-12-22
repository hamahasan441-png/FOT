package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
/** The deterministic panel of `tools/qx/factor_golden.py`, generated with the same integers. */
internal object FactorPanels {
    const val INSTRUMENTS = 12
    const val BARS = 330

    val golden: FactorPanel by lazy {
        val columns = FactorField.entries.associateWith { List(INSTRUMENTS) { DoubleArray(BARS) } }
        var state = 20260518L
        fun draw(n: Int): Int {
            state = (state * 1103515245L + 12345L) % 2147483648L
            return ((state shr 16) % n).toInt()
        }
        for (k in 0 until INSTRUMENTS) {
            var close = 10_000 + 3 * k
            for (i in 0 until BARS) {
                val open = close + draw(11) - 5
                close = open + draw(121) - 60
                val high = maxOf(open, close) + draw(40)
                val low = minOf(open, close) - draw(40)
                fun put(field: FactorField, value: Double) { columns.getValue(field)[k][i] = value }
                put(FactorField.OPEN, open / 128.0)
                put(FactorField.HIGH, high / 128.0)
                put(FactorField.LOW, low / 128.0)
                put(FactorField.CLOSE, close / 128.0)
                put(FactorField.VOLUME, (1000 + draw(9000)).toDouble())
                put(FactorField.VWAP, (low * 128 + (high - low) * draw(129)) / 16384.0)
            }
        }
        FactorPanel(List(INSTRUMENTS) { "T$it" }, BARS, columns)
    }

    /** The last value of a library factor on a history of one instrument. */
    fun last(id: String, bars: List<com.fot.core.model.Candle>, tradedVolume: Boolean = true): Double? =
        FactorEngine.evaluate(FactorLibrary.find(id)!!.expression, FactorPanel.of("T", bars, tradedVolume))
            .single().lastOrNull()?.takeIf { it.isFinite() }

    fun FactorPanel.prefix(bars: Int) = FactorPanel(instruments, bars,
        fields.associateWith { field -> column(field).map { it.copyOf(bars) } })

    fun FactorPanel.only(instrument: Int) = FactorPanel(listOf(instruments[instrument]), size,
        fields.associateWith { field -> listOf(column(field)[instrument]) })
}
