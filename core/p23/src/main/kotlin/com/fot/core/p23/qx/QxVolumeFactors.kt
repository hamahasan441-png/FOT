package com.fot.core.p23.qx

import com.fot.core.model.Candle
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.sign
import kotlin.math.sqrt

/** Exchange-volume-dependent Qlib158 formulas from the pinned Vibe-Trading catalog.
 * Production callers enter through QxSnapshotStudy, which checks catalog volume semantics.
 */
internal object QxVolumeFactors {
    private enum class Method(val needsPrevious: Boolean) {
        VMA(false), VSTD(false), CORR(false), CORD(true), WVMA(true),
        VSUMP(true), VSUMN(true), VSUMD(true)
    }

    private val methods = buildMap {
        for (method in Method.entries) for (n in listOf(5, 10, 20, 30, 60)) {
            put("qlib158_" + method.name.lowercase() + n, method to n)
        }
    }
    val ids: Set<String> get() = methods.keys

    private fun ratio(a: Double, b: Double): Double? {
        if (b == 0.0 || !b.isFinite()) return null
        return (a / (b + b.sign * 1e-12)).takeIf { it.isFinite() }
    }

    private fun sampleStd(values: List<Double>): Double {
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
    }

    private fun correlation(x: List<Double>, y: List<Double>): Double? {
        if (x.all { it == x.first() } || y.all { it == y.first() }) return null
        val mx = x.average()
        val my = y.average()
        var xx = 0.0
        var yy = 0.0
        var xy = 0.0
        for (i in x.indices) {
            val a = x[i] - mx
            val b = y[i] - my
            xx += a * a
            yy += b * b
            xy += a * b
        }
        val value = xy / (sqrt(xx) * sqrt(yy))
        return value.takeIf { it.isFinite() }?.coerceIn(-1.0, 1.0)
    }

    fun value(id: String, bars: List<Candle>): Double? {
        val (method, n) = methods[id] ?: return null
        val first = bars.size - n
        val requiredStart = if (method.needsPrevious) first - 1 else first
        if (requiredStart < 0) return null
        if ((requiredStart until bars.size).any { !bars[it].volume.isFinite() || bars[it].volume < 0 }) return null
        val window = bars.subList(first, bars.size)
        val volumes = window.map { it.volume }
        return when (method) {
            Method.VMA -> ratio(volumes.average(), volumes.last() + 1e-12)
            Method.VSTD -> ratio(sampleStd(volumes), volumes.last() + 1e-12)
            Method.CORR -> correlation(window.map { it.close }, volumes.map { ln1p(it) })
            Method.CORD -> {
                val prices = ArrayList<Double>(n)
                val logVolumes = ArrayList<Double>(n)
                for (i in first until bars.size) {
                    prices += ratio(bars[i].close, bars[i - 1].close) ?: return null
                    val volumeRatio = ratio(bars[i].volume, bars[i - 1].volume) ?: return null
                    logVolumes += ln(1.0 + volumeRatio)
                }
                correlation(prices, logVolumes)
            }
            Method.WVMA -> {
                val weighted = (first until bars.size).map { i ->
                    val priceRatio = ratio(bars[i].close, bars[i - 1].close) ?: return null
                    abs(priceRatio - 1.0) * bars[i].volume
                }
                ratio(sampleStd(weighted), weighted.average())
            }
            Method.VSUMP, Method.VSUMN, Method.VSUMD -> {
                var gain = 0.0
                var loss = 0.0
                for (i in first until bars.size) {
                    val change = bars[i].volume - bars[i - 1].volume
                    gain += maxOf(change, 0.0)
                    loss += maxOf(-change, 0.0)
                }
                val net = when (method) {
                    Method.VSUMP -> gain
                    Method.VSUMN -> loss
                    else -> gain - loss
                }
                ratio(net, gain + loss)
            }
        }
    }
}
