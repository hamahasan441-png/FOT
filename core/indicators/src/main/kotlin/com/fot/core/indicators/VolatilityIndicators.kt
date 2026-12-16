package com.fot.core.indicators

import kotlin.math.log10
import kotlin.math.sqrt

internal object AtrIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "atr", name = "Average True Range", category = IndicatorCategory.VOLATILITY,
        description = "Wilder-smoothed true range.",
        params = listOf(p("period", "Period", 14.0, 2.0, 300.0)),
        outputs = listOf(outSpec("atr", "ATR", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 13,
        missingDataBehavior = "Null until 'period' bars are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val atr = Num.rma(Num.trueRange(input.candles), period)
        return rawResult(metadata, params, input.candles.size, listOf("atr" to atr))
    }
}

internal object BollingerIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "bollinger", name = "Bollinger Bands", category = IndicatorCategory.VOLATILITY,
        description = "SMA middle band with population standard-deviation bands and %B.",
        params = listOf(
            p("period", "Period", 20.0, 2.0, 300.0),
            p("multiplier", "Std-dev multiplier", 2.0, 0.1, 10.0, step = 0.1, integerOnly = false),
        ),
        outputs = listOf(
            outSpec("middle", "Middle"), outSpec("upper", "Upper"), outSpec("lower", "Lower"),
            outSpec("percent_b", "%B", IndicatorPane.SEPARATE_PANE),
        ),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' bars are available; zero-width bands yield %B = 0.5.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val mult = params.getValue("multiplier")
        val close = Num.close(input.candles)
        val n = close.size
        val middle = Num.sma(close, period)
        val sd = Num.stdev(close, period, sample = false)
        val upper = Num.arr(n)
        val lower = Num.arr(n)
        val pctB = Num.arr(n)
        for (i in 0 until n) {
            if (!middle[i].isFinite() || !sd[i].isFinite()) continue
            upper[i] = middle[i] + mult * sd[i]
            lower[i] = middle[i] - mult * sd[i]
            val width = upper[i] - lower[i]
            pctB[i] = if (width > 0.0) (close[i] - lower[i]) / width else 0.5
        }
        return rawResult(
            metadata, params, n,
            listOf("middle" to middle, "upper" to upper, "lower" to lower, "percent_b" to pctB),
        )
    }
}

internal object KeltnerIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "keltner", name = "Keltner Channels", category = IndicatorCategory.VOLATILITY,
        description = "EMA middle band with ATR-based upper and lower bands.",
        params = listOf(
            p("emaPeriod", "EMA period", 20.0, 2.0, 300.0),
            p("atrPeriod", "ATR period", 10.0, 2.0, 300.0),
            p("multiplier", "ATR multiplier", 2.0, 0.1, 10.0, step = 0.1, integerOnly = false),
        ),
        outputs = listOf(outSpec("middle", "Middle"), outSpec("upper", "Upper"), outSpec("lower", "Lower")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until both the EMA and ATR have warmed up.",
    )
    override fun warmUpFor(params: Map<String, Double>) =
        maxOf(params.getValue("emaPeriod").toInt() - 1, params.getValue("atrPeriod").toInt() - 1)
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val emaPeriod = params.getValue("emaPeriod").toInt()
        val atrPeriod = params.getValue("atrPeriod").toInt()
        val mult = params.getValue("multiplier")
        val candles = input.candles
        val n = candles.size
        val middle = Num.ema(Num.close(candles), emaPeriod)
        val atr = Num.rma(Num.trueRange(candles), atrPeriod)
        val upper = Num.arr(n)
        val lower = Num.arr(n)
        for (i in 0 until n) {
            if (!middle[i].isFinite() || !atr[i].isFinite()) continue
            upper[i] = middle[i] + mult * atr[i]
            lower[i] = middle[i] - mult * atr[i]
        }
        return rawResult(metadata, params, n, listOf("middle" to middle, "upper" to upper, "lower" to lower))
    }
}

internal object DonchianIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "donchian", name = "Donchian Channels", category = IndicatorCategory.VOLATILITY,
        description = "Highest high, lowest low and their midpoint over the period.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("upper", "Upper"), outSpec("middle", "Middle"), outSpec("lower", "Lower")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' bars are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val upper = Num.highest(Num.high(candles), period)
        val lower = Num.lowest(Num.low(candles), period)
        val middle = DoubleArray(candles.size) { i ->
            if (upper[i].isFinite() && lower[i].isFinite()) (upper[i] + lower[i]) / 2.0 else Double.NaN
        }
        return rawResult(metadata, params, candles.size, listOf("upper" to upper, "middle" to middle, "lower" to lower))
    }
}

internal object HistoricalVolatilityIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "historical_volatility", name = "Historical Volatility", category = IndicatorCategory.VOLATILITY,
        description = "Annualised sample standard deviation of log returns, in percent.",
        params = listOf(
            p("period", "Lookback", 20.0, 2.0, 500.0),
            p("annualization", "Periods per year", 252.0, 1.0, 8760.0),
        ),
        outputs = listOf(outSpec("hv", "Historical volatility %", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 20,
        missingDataBehavior = "Null until 'period' log returns are available; non-positive prices yield null.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val ann = params.getValue("annualization")
        val sd = Num.stdev(Num.logReturns(Num.close(input.candles)), period, sample = true)
        val out = DoubleArray(sd.size) { i -> if (sd[i].isFinite()) sd[i] * sqrt(ann) * 100.0 else Double.NaN }
        return rawResult(metadata, params, input.candles.size, listOf("hv" to out))
    }
}

internal object RealizedVolatilityIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "realized_volatility", name = "Realized Volatility", category = IndicatorCategory.VOLATILITY,
        description = "Annualised root-mean-square of log returns over the period, in percent.",
        params = listOf(
            p("period", "Lookback", 20.0, 2.0, 500.0),
            p("annualization", "Periods per year", 252.0, 1.0, 8760.0),
        ),
        outputs = listOf(outSpec("rv", "Realized volatility %", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 20,
        missingDataBehavior = "Null until 'period' log returns are available; non-positive prices yield null.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val ann = params.getValue("annualization")
        val r = Num.logReturns(Num.close(input.candles))
        val n = r.size
        val out = Num.arr(n)
        for (i in period until n) {
            var sumSq = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!r[j].isFinite()) { ok = false; break }
                sumSq += r[j] * r[j]
            }
            if (ok) out[i] = sqrt((ann / period) * sumSq) * 100.0
        }
        return rawResult(metadata, params, n, listOf("rv" to out))
    }
}

internal object VolatilityPercentileIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "volatility_percentile", name = "Volatility Percentile", category = IndicatorCategory.VOLATILITY,
        description = "Percentile rank (0-100) of current historical volatility inside a rolling lookback.",
        params = listOf(
            p("period", "Volatility window", 20.0, 2.0, 500.0),
            p("lookback", "Percentile lookback", 100.0, 2.0, 500.0),
            p("annualization", "Periods per year", 252.0, 1.0, 8760.0),
        ),
        outputs = listOf(outSpec("percentile", "Volatility percentile", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 119,
        missingDataBehavior = "Null until 'period' returns and a full 'lookback' of volatility values exist.",
    )
    override fun warmUpFor(params: Map<String, Double>) =
        params.getValue("period").toInt() + params.getValue("lookback").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val lookback = params.getValue("lookback").toInt()
        val ann = params.getValue("annualization")
        val close = Num.close(input.candles)
        val n = close.size
        val r = Num.logReturns(close)
        val vol = Num.arr(n)
        val sd = Num.stdev(r, period, sample = true)
        for (i in 0 until n) if (sd[i].isFinite()) vol[i] = sd[i] * sqrt(ann) * 100.0
        val out = Num.arr(n)
        val first = period + lookback - 1
        for (i in first until n) {
            if (!vol[i].isFinite()) continue
            var count = 0
            var valid = 0
            for (j in i - lookback + 1..i) {
                if (!vol[j].isFinite()) continue
                valid++
                if (vol[j] <= vol[i] + 1e-12) count++
            }
            if (valid == lookback) out[i] = 100.0 * count / valid
        }
        return rawResult(metadata, params, n, listOf("percentile" to out))
    }
}

internal object StdDevBandsIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "stddev_bands", name = "Standard Deviation Bands", category = IndicatorCategory.VOLATILITY,
        description = "SMA middle band with k population standard-deviation bands.",
        params = listOf(
            p("period", "Period", 20.0, 2.0, 300.0),
            p("multiplier", "Std-dev multiplier", 2.0, 0.1, 10.0, step = 0.1, integerOnly = false),
        ),
        outputs = listOf(outSpec("middle", "Middle"), outSpec("upper", "Upper"), outSpec("lower", "Lower")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' bars are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val mult = params.getValue("multiplier")
        val close = Num.close(input.candles)
        val middle = Num.sma(close, period)
        val sd = Num.stdev(close, period, sample = false)
        val upper = Num.arr(close.size)
        val lower = Num.arr(close.size)
        for (i in close.indices) {
            if (!middle[i].isFinite() || !sd[i].isFinite()) continue
            upper[i] = middle[i] + mult * sd[i]
            lower[i] = middle[i] - mult * sd[i]
        }
        return rawResult(metadata, params, close.size, listOf("middle" to middle, "upper" to upper, "lower" to lower))
    }
}

internal object ChoppinessIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "choppiness", name = "Choppiness Index", category = IndicatorCategory.VOLATILITY,
        description = "100 * log10(sum(TR,n) / (highest high - lowest low)) / log10(n); clamped to 0..100.",
        params = listOf(p("period", "Period", 14.0, 2.0, 300.0)),
        outputs = listOf(outSpec("choppiness", "Choppiness", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 13,
        missingDataBehavior = "Null until 'period' bars exist or when the price range is zero.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val n = candles.size
        val tr = Num.trueRange(candles)
        val hh = Num.highest(Num.high(candles), period)
        val ll = Num.lowest(Num.low(candles), period)
        val out = Num.arr(n)
        if (period > 1) {
            val logN = log10(period.toDouble())
            for (i in period - 1 until n) {
                if (!hh[i].isFinite() || !ll[i].isFinite()) continue
                var sumTr = 0.0
                var ok = true
                for (j in i - period + 1..i) {
                    if (!tr[j].isFinite()) { ok = false; break }
                    sumTr += tr[j]
                }
                if (!ok) continue
                val range = hh[i] - ll[i]
                if (range <= 0.0 || sumTr <= 0.0) continue
                val raw = 100.0 * log10(sumTr / range) / logN
                out[i] = raw.coerceIn(0.0, 100.0)
            }
        }
        return rawResult(metadata, params, n, listOf("choppiness" to out))
    }
}
