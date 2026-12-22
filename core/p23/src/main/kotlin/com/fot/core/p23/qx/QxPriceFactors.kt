package com.fot.core.p23.qx

import com.fot.core.model.Candle
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.sqrt

/** Single-instrument, price-only qlib158 definitions from the pinned Vibe-Trading catalog.
 * Reads at most the last 61 closed bars. Volume semantics and cross-sectional panels require
 * separate adapters. See the bundled qx/zoo attribution and catalog revision.
 */
object QxPriceFactors {
    private enum class Rolling {
        ROC, MA, STD, BETA, RSQR, RESI, MAX, MIN, QTLU, QTLD, RANK, RSV,
        IMAX, IMIN, IMXD, CNTP, CNTN, CNTD, SUMP, SUMN, SUMD
    }

    private val kbar = QxBarFactor.entries.associateBy { it.catalogId }
    private val windows = buildMap {
        for (method in Rolling.entries) for (n in listOf(5, 10, 20, 30, 60)) {
            put("qlib158_" + method.name.lowercase() + n, method to n)
        }
    }
    val ids: Set<String> = kbar.keys + windows.keys

    fun value(id: String, bars: List<Candle>): Double? {
        val last = bars.lastOrNull() ?: return null
        kbar[id]?.let { return it.value(last) }
        val (method, n) = windows[id] ?: return null
        if (bars.size < n) return null
        val window = bars.subList(bars.size - n, bars.size)
        val current = last.close
        fun ratio(a: Double, b: Double): Double? =
            if (b == 0.0 || !b.isFinite()) null else a / (b + b.sign * 1e-12)
        val raw = when (method) {
            Rolling.ROC -> bars.getOrNull(bars.lastIndex - n)?.let { ratio(it.close, current) }
            Rolling.MA -> ratio(window.map { it.close }.average(), current)
            Rolling.MAX -> ratio(window.maxOf { it.high }, current)
            Rolling.MIN -> ratio(window.minOf { it.low }, current)
            Rolling.QTLU, Rolling.QTLD -> {
                val prices = window.map { it.close }.sorted()
                val position = (n - 1) * if (method == Rolling.QTLU) 0.8 else 0.2
                val i = floor(position).toInt()
                ratio(prices[i] + (prices[minOf(i + 1, n - 1)] - prices[i]) * (position - i), current)
            }
            Rolling.RANK -> (window.count { it.close < current } + 0.5 * (window.count { it.close == current } + 1)) / n
            Rolling.RSV -> {
                val low = window.minOf { it.low }
                ratio(current - low, window.maxOf { it.high } - low)
            }
            Rolling.IMAX, Rolling.IMIN, Rolling.IMXD -> {
                val high = window.maxOf { it.high }
                val low = window.minOf { it.low }
                val highIndex = window.indexOfLast { it.high == high }
                val lowIndex = window.indexOfLast { it.low == low }
                when (method) {
                    Rolling.IMAX -> highIndex
                    Rolling.IMIN -> lowIndex
                    else -> highIndex - lowIndex
                } / n.toDouble()
            }
            Rolling.STD, Rolling.BETA, Rolling.RESI, Rolling.RSQR -> {
                val mean = window.map { it.close }.average()
                val center = (n - 1) / 2.0
                var xx = 0.0
                var xy = 0.0
                var yy = 0.0
                for ((i, candle) in window.withIndex()) {
                    val dx = i - center
                    val dy = candle.close - mean
                    xx += dx * dx
                    xy += dx * dy
                    yy += dy * dy
                }
                when (method) {
                    Rolling.STD -> ratio(sqrt(yy / (n - 1)), current)
                    Rolling.BETA -> ratio(xy / xx, current)
                    Rolling.RESI -> ratio(current - (mean + xy / xx * center), current)
                    else -> if (yy == 0.0) null else xy * xy / (xx * yy)
                }
            }
            Rolling.CNTP, Rolling.CNTN, Rolling.CNTD, Rolling.SUMP, Rolling.SUMN, Rolling.SUMD -> {
                var previous = bars.getOrNull(bars.lastIndex - n)?.close ?: return null
                var ups = 0
                var downs = 0
                var gain = 0.0
                var loss = 0.0
                for (bar in window) {
                    val delta = bar.close - previous
                    if (delta > 0) { ups++; gain += delta }
                    if (delta < 0) { downs++; loss -= delta }
                    previous = bar.close
                }
                when (method) {
                    Rolling.CNTP -> ups.toDouble() / n
                    Rolling.CNTN -> downs.toDouble() / n
                    Rolling.CNTD -> (ups - downs).toDouble() / n
                    Rolling.SUMP -> ratio(gain, gain + loss)
                    Rolling.SUMN -> ratio(loss, gain + loss)
                    else -> ratio(gain - loss, gain + loss)
                }
            }
        }
        return raw?.takeIf { it.isFinite() }
    }
}
