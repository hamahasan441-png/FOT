package com.fot.core.model

import java.util.Locale
import kotlin.math.absoluteValue

/** Locale-stable formatting for prices, percentages and fixture money values. */
object FotFormat {
    fun price(value: Double, precision: Int): String =
        String.format(Locale.US, "%,.${precision}f", value)

    fun signedPercent(value: Double): String =
        String.format(Locale.US, "%+.2f%%", value)

    fun signedMoney(value: Double): String {
        val sign = if (value < 0) "-" else "+"
        return "$sign$" + String.format(Locale.US, "%,.2f", value.absoluteValue)
    }

    fun money(value: Double): String = "$" + String.format(Locale.US, "%,.2f", value)
}
