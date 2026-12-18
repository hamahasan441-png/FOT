package com.fot.core.model

import com.fot.core.common.format.PriceFormatter
import java.util.Locale
import kotlin.math.absoluteValue

/** Locale-stable formatting for prices, percentages and fixture money values. */
object FotFormat {
    /** V5 D04: delegates to the shared [PriceFormatter] (grouped; NaN/∞ render as "—"). */
    fun price(value: Double, precision: Int): String =
        PriceFormatter.format(value, precision, grouping = true)

    fun signedPercent(value: Double): String =
        String.format(Locale.US, "%+.2f%%", value)

    fun signedMoney(value: Double): String {
        val sign = if (value < 0) "-" else "+"
        return "$sign$" + String.format(Locale.US, "%,.2f", value.absoluteValue)
    }

    fun money(value: Double): String = "$" + String.format(Locale.US, "%,.2f", value)
}
