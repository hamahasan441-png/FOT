package com.fot.core.indicators

import com.fot.core.model.Candle

/** Indicator categories used by the P2.1 modular indicator engine. */
enum class IndicatorCategory { TREND, MOMENTUM, VOLATILITY, VOLUME, STATISTICAL }

/** Whether an indicator draws on the price pane or in its own pane. */
enum class IndicatorPane { OVERLAY, SEPARATE_PANE }

/** Market-data inputs an indicator needs. Missing requirements yield all-null series plus a warning. */
enum class DataRequirement { OHLC, VOLUME, BENCHMARK, BUY_VOLUME }

data class IndicatorParam(
    val key: String,
    val label: String,
    val defaultValue: Double,
    val min: Double,
    val max: Double,
    val step: Double = 1.0,
    val integerOnly: Boolean = true,
)

data class IndicatorOutputSpec(
    val key: String,
    val label: String,
    val pane: IndicatorPane = IndicatorPane.OVERLAY,
    /** The values have another unit than the other lines of the pane, so they cannot share a scale. */
    val ownScale: Boolean = false,
)

/**
 * Complete descriptor of one indicator. Every indicator in the registry exposes its parameters,
 * outputs, pane, warm-up, missing-data behaviour and calculation version.
 */
data class IndicatorMetadata(
    val id: String,
    val name: String,
    val category: IndicatorCategory,
    val description: String,
    val params: List<IndicatorParam>,
    val outputs: List<IndicatorOutputSpec>,
    val pane: IndicatorPane,
    val warmUpBars: Int,
    val missingDataBehavior: String,
    val calculationVersion: String = "1.0.0",
    val dataRequirements: Set<DataRequirement> = setOf(DataRequirement.OHLC),
    val volumeSemanticsNote: String? = null,
)

data class IndicatorInput(
    val candles: List<Candle>,
    val params: Map<String, Double> = emptyMap(),
    val benchmarkCandles: List<Candle>? = null,
)

/** One output series aligned 1:1 with the input candles. Warm-up / unavailable positions are null. */
data class IndicatorOutput(
    val key: String,
    val label: String,
    val pane: IndicatorPane,
    val values: List<Double?>,
    val ownScale: Boolean = false,
)

data class VolumeProfileBin(val priceLow: Double, val priceHigh: Double, val volume: Double)

data class VolumeProfileResult(
    val bins: List<VolumeProfileBin>,
    val pointOfControl: Double?,
    val valueAreaHigh: Double?,
    val valueAreaLow: Double?,
    val totalVolume: Double,
    val valueAreaPercent: Double,
    val anchorIndex: Int?,
    val approximationNote: String,
)

data class IndicatorResult(
    val indicatorId: String,
    val name: String,
    val version: String,
    val params: Map<String, Double>,
    val outputs: List<IndicatorOutput>,
    val profile: VolumeProfileResult? = null,
    val warnings: List<String> = emptyList(),
) {
    fun output(key: String): List<Double?>? = outputs.firstOrNull { it.key == key }?.values
}

/**
 * A pure, causal indicator. Implementations must never read candles after index i when producing
 * a value for index i, and must always return output lists of the same length as the input.
 */
interface Indicator {
    val metadata: IndicatorMetadata
    fun warmUp(params: Map<String, Double>): Int = metadata.warmUpBars
    fun calculate(input: IndicatorInput): IndicatorResult
}

internal const val VOLUME_SEMANTICS_NOTE: String =
    "Uses supplied candle volume (synthetic/broker tick volume); not centralized exchange volume"

/** Base class that sanitizes caller parameters before calculation. */
internal abstract class ParamIndicator : Indicator {
    final override fun warmUp(params: Map<String, Double>): Int =
        warmUpFor(metadata.sanitizedParams(params))

    protected open fun warmUpFor(params: Map<String, Double>): Int = metadata.warmUpBars
}

internal fun IndicatorMetadata.sanitizedParams(requested: Map<String, Double>): Map<String, Double> {
    val out = LinkedHashMap<String, Double>(params.size)
    for (p in params) {
        val raw = requested[p.key]
        var v = if (raw != null && raw.isFinite()) raw else p.defaultValue
        v = v.coerceIn(p.min, p.max)
        if (p.integerOnly) v = kotlin.math.round(v)
        out[p.key] = v
    }
    return out
}

internal fun IndicatorMetadata.defaults(): Map<String, Double> =
    params.associate { it.key to it.defaultValue }

internal fun p(key: String, label: String, default: Double, min: Double, max: Double, step: Double = 1.0, integerOnly: Boolean = true): IndicatorParam =
    IndicatorParam(key, label, default, min, max, step, integerOnly)

internal fun outSpec(key: String, label: String, pane: IndicatorPane = IndicatorPane.OVERLAY, ownScale: Boolean = false): IndicatorOutputSpec =
    IndicatorOutputSpec(key, label, pane, ownScale)

internal fun spec(meta: IndicatorMetadata, key: String): IndicatorOutputSpec =
    meta.outputs.first { it.key == key }

/** Convert a raw array (NaN = unavailable) into a nullable, finite-only list. */
internal fun DoubleArray.toNullable(): List<Double?> = List(size) { i ->
    val v = this[i]
    if (v.isFinite()) v else null
}

internal fun DoubleArray.padTo(n: Int): DoubleArray {
    if (size == n) return this
    val out = DoubleArray(n) { Double.NaN }
    for (i in 0 until minOf(n, size)) out[i] = this[i]
    return out
}

internal fun rawResult(
    meta: IndicatorMetadata,
    params: Map<String, Double>,
    candlesSize: Int,
    series: List<Pair<String, DoubleArray>>,
    profile: VolumeProfileResult? = null,
    warnings: List<String> = emptyList(),
): IndicatorResult {
    val outputs = series.map { (key, values) ->
        val s = spec(meta, key)
        IndicatorOutput(key, s.label, s.pane, values.padTo(candlesSize).toNullable(), s.ownScale)
    }
    return IndicatorResult(meta.id, meta.name, meta.calculationVersion, params, outputs, profile, warnings)
}

internal fun allNullResult(
    meta: IndicatorMetadata,
    params: Map<String, Double>,
    candlesSize: Int,
    warnings: List<String> = emptyList(),
): IndicatorResult = rawResult(
    meta = meta,
    params = params,
    candlesSize = candlesSize,
    series = meta.outputs.map { it.key to DoubleArray(0) },
    warnings = warnings,
)

/** Raw nullable-safe numeric helpers. NaN marks "not available". */
internal object Num {
    fun arr(n: Int, value: Double = Double.NaN): DoubleArray = DoubleArray(n) { value }

    fun close(c: List<Candle>): DoubleArray = DoubleArray(c.size) { c[it].close }
    fun open(c: List<Candle>): DoubleArray = DoubleArray(c.size) { c[it].open }
    fun high(c: List<Candle>): DoubleArray = DoubleArray(c.size) { c[it].high }
    fun low(c: List<Candle>): DoubleArray = DoubleArray(c.size) { c[it].low }
    fun volume(c: List<Candle>): DoubleArray = DoubleArray(c.size) { c[it].volume }
    fun hl2(c: List<Candle>): DoubleArray = DoubleArray(c.size) { (c[it].high + c[it].low) / 2.0 }
    fun hlc3(c: List<Candle>): DoubleArray = DoubleArray(c.size) { (c[it].high + c[it].low + c[it].close) / 3.0 }

    fun sma(x: DoubleArray, period: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || period > n) return out
        for (i in period - 1 until n) {
            var s = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                val v = x[j]
                if (!v.isFinite()) { ok = false; break }
                s += v
            }
            if (ok) out[i] = s / period
        }
        return out
    }

    fun ema(x: DoubleArray, period: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || period > n) return out
        var s = 0.0
        for (j in 0 until period) {
            if (!x[j].isFinite()) return out
            s += x[j]
        }
        var prev = s / period
        out[period - 1] = prev
        val k = 2.0 / (period + 1.0)
        for (i in period until n) {
            val v = x[i]
            if (!v.isFinite()) continue
            prev = v * k + prev * (1.0 - k)
            out[i] = prev
        }
        return out
    }

    /** EMA of a series that only becomes valid at [startIndex] (e.g. MACD line). */
    fun emaFrom(x: DoubleArray, period: Int, startIndex: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || startIndex < 0) return out
        val first = startIndex + period - 1
        if (first >= n) return out
        var s = 0.0
        for (j in startIndex..first) {
            if (!x[j].isFinite()) return out
            s += x[j]
        }
        var prev = s / period
        out[first] = prev
        val k = 2.0 / (period + 1.0)
        for (i in first + 1 until n) {
            val v = x[i]
            if (!v.isFinite()) continue
            prev = v * k + prev * (1.0 - k)
            out[i] = prev
        }
        return out
    }

    /** Wilder smoothing (RMA): seeded with the simple mean of the first [period] values. */
    fun rma(x: DoubleArray, period: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || period > n) return out
        var s = 0.0
        for (j in 0 until period) {
            if (!x[j].isFinite()) return out
            s += x[j]
        }
        var prev = s / period
        out[period - 1] = prev
        for (i in period until n) {
            val v = x[i]
            if (!v.isFinite()) continue
            prev = (prev * (period - 1) + v) / period
            out[i] = prev
        }
        return out
    }

    /** Wilder smoothing of a series that only becomes valid at [startIndex]. */
    fun rmaFrom(x: DoubleArray, period: Int, startIndex: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || startIndex < 0) return out
        val first = startIndex + period - 1
        if (first >= n) return out
        var s = 0.0
        for (j in startIndex..first) {
            if (!x[j].isFinite()) return out
            s += x[j]
        }
        var prev = s / period
        out[first] = prev
        for (i in first + 1 until n) {
            val v = x[i]
            if (!v.isFinite()) continue
            prev = (prev * (period - 1) + v) / period
            out[i] = prev
        }
        return out
    }

    fun stdev(x: DoubleArray, period: Int, sample: Boolean = false): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 1 || period > n) return out
        for (i in period - 1 until n) {
            var s = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                val v = x[j]
                if (!v.isFinite()) { ok = false; break }
                s += v
            }
            if (!ok) continue
            val mean = s / period
            var ss = 0.0
            for (j in i - period + 1..i) {
                val d = x[j] - mean
                ss += d * d
            }
            val denom = if (sample) period - 1 else period
            out[i] = kotlin.math.sqrt(ss / denom)
        }
        return out
    }

    fun wma(x: DoubleArray, period: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || period > n) return out
        val denom = period * (period + 1) / 2.0
        for (i in period - 1 until n) {
            var s = 0.0
            var ok = true
            for (j in 0 until period) {
                val v = x[i - period + 1 + j]
                if (!v.isFinite()) { ok = false; break }
                s += v * (j + 1)
            }
            if (ok) out[i] = s / denom
        }
        return out
    }

    fun highest(x: DoubleArray, period: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || period > n) return out
        for (i in period - 1 until n) {
            var m = -Double.MAX_VALUE
            var ok = true
            for (j in i - period + 1..i) {
                val v = x[j]
                if (!v.isFinite()) { ok = false; break }
                if (v > m) m = v
            }
            if (ok) out[i] = m
        }
        return out
    }

    fun lowest(x: DoubleArray, period: Int): DoubleArray {
        val n = x.size
        val out = arr(n)
        if (period <= 0 || period > n) return out
        for (i in period - 1 until n) {
            var m = Double.MAX_VALUE
            var ok = true
            for (j in i - period + 1..i) {
                val v = x[j]
                if (!v.isFinite()) { ok = false; break }
                if (v < m) m = v
            }
            if (ok) out[i] = m
        }
        return out
    }

    fun add(a: DoubleArray, b: DoubleArray): DoubleArray {
        val n = minOf(a.size, b.size)
        return DoubleArray(n) { i ->
            if (a[i].isFinite() && b[i].isFinite()) a[i] + b[i] else Double.NaN
        }
    }

    fun sub(a: DoubleArray, b: DoubleArray): DoubleArray {
        val n = minOf(a.size, b.size)
        return DoubleArray(n) { i ->
            if (a[i].isFinite() && b[i].isFinite()) a[i] - b[i] else Double.NaN
        }
    }

    fun mul(a: DoubleArray, k: Double): DoubleArray = DoubleArray(a.size) { i ->
        if (a[i].isFinite()) a[i] * k else Double.NaN
    }

    fun scaleOffset(a: DoubleArray, base: DoubleArray, mult: Double): DoubleArray {
        val n = minOf(a.size, base.size)
        return DoubleArray(n) { i ->
            if (a[i].isFinite() && base[i].isFinite()) base[i] + a[i] * mult else Double.NaN
        }
    }

    fun trueRange(c: List<Candle>): DoubleArray {
        val n = c.size
        val out = arr(n)
        for (i in 0 until n) {
            if (i == 0) {
                out[i] = c[i].high - c[i].low
            } else {
                val prevClose = c[i - 1].close
                out[i] = maxOf(
                    c[i].high - c[i].low,
                    kotlin.math.abs(c[i].high - prevClose),
                    kotlin.math.abs(c[i].low - prevClose),
                )
            }
        }
        return out
    }

    fun logReturns(x: DoubleArray): DoubleArray {
        val n = x.size
        val out = arr(n)
        for (i in 1 until n) {
            val a = x[i]; val b = x[i - 1]
            if (a.isFinite() && b.isFinite() && a > 0.0 && b > 0.0) {
                out[i] = kotlin.math.ln(a / b)
            }
        }
        return out
    }

    fun simpleReturns(x: DoubleArray): DoubleArray {
        val n = x.size
        val out = arr(n)
        for (i in 1 until n) {
            val a = x[i]; val b = x[i - 1]
            if (a.isFinite() && b.isFinite() && b != 0.0) out[i] = (a - b) / b
        }
        return out
    }
}
