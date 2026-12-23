package com.fot.core.indicators

import kotlin.math.sqrt

internal object ZScoreIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "zscore", name = "Z-Score", category = IndicatorCategory.STATISTICAL,
        description = "(Close - SMA) / population standard deviation over the rolling window.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("zscore", "Z-Score", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available; zero dispersion yields 0.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val mean = Num.sma(close, period)
        val sd = Num.stdev(close, period, sample = false)
        val out = Num.arr(close.size)
        for (i in close.indices) {
            if (!mean[i].isFinite() || !sd[i].isFinite()) continue
            out[i] = if (sd[i] > 0.0) (close[i] - mean[i]) / sd[i] else 0.0
        }
        return rawResult(metadata, params, close.size, listOf("zscore" to out))
    }
}

internal object RollingMeanIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "rolling_mean", name = "Rolling Mean", category = IndicatorCategory.STATISTICAL,
        description = "Rolling arithmetic mean of close.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("mean", "Mean")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        return rawResult(metadata, params, close.size, listOf("mean" to Num.sma(close, period)))
    }
}

internal object RollingStdDevIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "rolling_stddev", name = "Rolling Standard Deviation", category = IndicatorCategory.STATISTICAL,
        description = "Rolling population standard deviation of close.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("stddev", "Std. dev.", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        return rawResult(metadata, params, close.size, listOf("stddev" to Num.stdev(close, period, sample = false)))
    }
}

internal object RollingCorrelationIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "rolling_correlation", name = "Rolling Correlation", category = IndicatorCategory.STATISTICAL,
        description = "Rolling Pearson correlation between this close series and an aligned benchmark close series.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("correlation", "Correlation", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "All null when benchmarkCandles is missing, shorter than candles, or dispersion is zero.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.BENCHMARK),
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val n = candles.size
        val benchmark = input.benchmarkCandles
        if (benchmark == null || benchmark.size < n) {
            return allNullResult(metadata, params, n, listOf("Benchmark series missing or shorter than candles; correlation not computed."))
        }
        val x = Num.close(candles)
        val y = Num.close(benchmark)
        val out = Num.arr(n)
        for (i in period - 1 until n) {
            var sx = 0.0
            var sy = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!x[j].isFinite() || !y[j].isFinite()) { ok = false; break }
                sx += x[j]; sy += y[j]
            }
            if (!ok) continue
            val mx = sx / period
            val my = sy / period
            var cov = 0.0
            var vx = 0.0
            var vy = 0.0
            for (j in i - period + 1..i) {
                val dx = x[j] - mx
                val dy = y[j] - my
                cov += dx * dy
                vx += dx * dx
                vy += dy * dy
            }
            if (vx > 0.0 && vy > 0.0) {
                out[i] = (cov / sqrt(vx * vy)).coerceIn(-1.0, 1.0)
            }
        }
        return rawResult(metadata, params, n, listOf("correlation" to out))
    }
}

internal object RollingBetaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "rolling_beta", name = "Rolling Beta", category = IndicatorCategory.STATISTICAL,
        description = "Rolling covariance(close, benchmark) / variance(benchmark) over the window.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("beta", "Beta", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "All null when benchmarkCandles is missing, shorter than candles, or benchmark variance is zero.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.BENCHMARK),
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val n = candles.size
        val benchmark = input.benchmarkCandles
        if (benchmark == null || benchmark.size < n) {
            return allNullResult(metadata, params, n, listOf("Benchmark series missing or shorter than candles; beta not computed."))
        }
        val x = Num.close(candles)
        val y = Num.close(benchmark)
        val out = Num.arr(n)
        for (i in period - 1 until n) {
            var sx = 0.0
            var sy = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!x[j].isFinite() || !y[j].isFinite()) { ok = false; break }
                sx += x[j]; sy += y[j]
            }
            if (!ok) continue
            val mx = sx / period
            val my = sy / period
            var cov = 0.0
            var vy = 0.0
            for (j in i - period + 1..i) {
                val dx = x[j] - mx
                val dy = y[j] - my
                cov += dx * dy
                vy += dy * dy
            }
            if (vy > 0.0) out[i] = cov / vy
        }
        return rawResult(metadata, params, n, listOf("beta" to out))
    }
}

internal object RegressionChannelIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "regression_channel", name = "Regression Channel", category = IndicatorCategory.STATISTICAL,
        description = "Rolling OLS fit of close on bar index, with ±k standard-error bands at the current bar.",
        params = listOf(
            p("period", "Period", 20.0, 2.0, 500.0),
            p("multiplier", "Error band multiplier", 2.0, 0.1, 10.0, step = 0.1, integerOnly = false),
        ),
        outputs = listOf(outSpec("middle", "Middle"), outSpec("upper", "Upper"), outSpec("lower", "Lower")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val mult = params.getValue("multiplier")
        val close = Num.close(input.candles)
        val n = close.size
        val mid = Num.arr(n)
        val upper = Num.arr(n)
        val lower = Num.arr(n)
        val meanX = (period - 1) / 2.0
        var sxx = 0.0
        for (j in 0 until period) sxx += (j - meanX) * (j - meanX)
        for (i in period - 1 until n) {
            var meanY = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!close[j].isFinite()) { ok = false; break }
                meanY += close[j]
            }
            if (!ok) continue
            meanY /= period
            var sxy = 0.0
            for (k in 0 until period) sxy += (k - meanX) * (close[i - period + 1 + k] - meanY)
            val slope = if (sxx > 0.0) sxy / sxx else 0.0
            val intercept = meanY - slope * meanX
            val fitted = intercept + slope * (period - 1)
            var ssResid = 0.0
            for (k in 0 until period) {
                val fit = intercept + slope * k
                val d = close[i - period + 1 + k] - fit
                ssResid += d * d
            }
            val se = if (period > 2) sqrt(ssResid / (period - 2)) else 0.0
            mid[i] = fitted
            upper[i] = fitted + mult * se
            lower[i] = fitted - mult * se
        }
        return rawResult(metadata, params, n, listOf("middle" to mid, "upper" to upper, "lower" to lower))
    }
}

internal object LinRegSlopeIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "linreg_slope", name = "Linear Regression Slope", category = IndicatorCategory.STATISTICAL,
        description = "Slope of the rolling OLS fit of close on bar index.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("slope", "Slope", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val n = close.size
        val out = Num.arr(n)
        val meanX = (period - 1) / 2.0
        var sxx = 0.0
        for (j in 0 until period) sxx += (j - meanX) * (j - meanX)
        for (i in period - 1 until n) {
            var meanY = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!close[j].isFinite()) { ok = false; break }
                meanY += close[j]
            }
            if (!ok) continue
            meanY /= period
            var sxy = 0.0
            for (k in 0 until period) sxy += (k - meanX) * (close[i - period + 1 + k] - meanY)
            out[i] = if (sxx > 0.0) sxy / sxx else 0.0
        }
        return rawResult(metadata, params, n, listOf("slope" to out))
    }
}

internal object PercentileRankIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "percentile_rank", name = "Percentile Rank", category = IndicatorCategory.STATISTICAL,
        description = "Percent of the last 'period' closes that are less than or equal to the current close.",
        params = listOf(p("period", "Lookback", 100.0, 2.0, 1000.0)),
        outputs = listOf(outSpec("percentile", "Percentile rank", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 99,
        missingDataBehavior = "Null until 'period' closes are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val n = close.size
        val out = Num.arr(n)
        for (i in period - 1 until n) {
            if (!close[i].isFinite()) continue
            var count = 0
            var ok = true
            for (j in i - period + 1..i) {
                if (!close[j].isFinite()) { ok = false; break }
                if (close[j] <= close[i]) count++
            }
            if (ok) out[i] = 100.0 * count / period
        }
        return rawResult(metadata, params, n, listOf("percentile" to out))
    }
}

internal object AtrNormalizedMovementIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "atr_normalized_movement", name = "ATR-Normalized Movement", category = IndicatorCategory.STATISTICAL,
        description = "(Close - previous close) / ATR.",
        params = listOf(p("period", "ATR period", 14.0, 2.0, 300.0)),
        outputs = listOf(outSpec("anm", "ATR-normalized movement", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 13,
        missingDataBehavior = "Null until ATR is available or when ATR is zero.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val atr = Num.rma(Num.trueRange(input.candles), period)
        val out = Num.arr(close.size)
        for (i in 1 until close.size) {
            if (atr[i].isFinite() && atr[i] > 0.0 && close[i].isFinite() && close[i - 1].isFinite()) {
                out[i] = (close[i] - close[i - 1]) / atr[i]
            }
        }
        return rawResult(metadata, params, close.size, listOf("anm" to out))
    }
}

internal object VolatilityAdjustedMomentumIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "volatility_adjusted_momentum", name = "Volatility-Adjusted Momentum", category = IndicatorCategory.STATISTICAL,
        description = "(Close - close n bars ago) / ATR.",
        params = listOf(
            p("momentumPeriod", "Momentum period", 10.0, 1.0, 300.0),
            p("atrPeriod", "ATR period", 20.0, 2.0, 300.0),
        ),
        outputs = listOf(outSpec("vam", "Volatility-adjusted momentum", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until momentum and ATR are available or when ATR is zero.",
    )
    override fun warmUpFor(params: Map<String, Double>) =
        maxOf(params.getValue("momentumPeriod").toInt(), params.getValue("atrPeriod").toInt() - 1)
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val momPeriod = params.getValue("momentumPeriod").toInt()
        val atrPeriod = params.getValue("atrPeriod").toInt()
        val close = Num.close(input.candles)
        val atr = Num.rma(Num.trueRange(input.candles), atrPeriod)
        val out = Num.arr(close.size)
        for (i in momPeriod until close.size) {
            if (atr[i].isFinite() && atr[i] > 0.0 && close[i].isFinite() && close[i - momPeriod].isFinite()) {
                out[i] = (close[i] - close[i - momPeriod]) / atr[i]
            }
        }
        return rawResult(metadata, params, close.size, listOf("vam" to out))
    }
}

internal object ReturnDistributionIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "return_distribution", name = "Return Distribution", category = IndicatorCategory.STATISTICAL,
        description = "Rolling simple-return mean, sample standard deviation, skewness and excess kurtosis.",
        params = listOf(p("period", "Return window", 20.0, 3.0, 500.0)),
        outputs = listOf(
            outSpec("mean_return", "Mean return", IndicatorPane.SEPARATE_PANE),
            outSpec("stddev_return", "Return std. dev.", IndicatorPane.SEPARATE_PANE),
            outSpec("skew", "Skewness", IndicatorPane.SEPARATE_PANE, ownScale = true),
            outSpec("excess_kurtosis", "Excess kurtosis", IndicatorPane.SEPARATE_PANE, ownScale = true),
        ),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 20,
        missingDataBehavior = "Null until 'period' returns are available; zero dispersion yields skew/kurtosis 0.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val r = Num.simpleReturns(Num.close(input.candles))
        val n = r.size
        val mean = Num.arr(n)
        val sd = Num.arr(n)
        val skew = Num.arr(n)
        val exKurt = Num.arr(n)
        for (i in period until n) {
            var sum = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!r[j].isFinite()) { ok = false; break }
                sum += r[j]
            }
            if (!ok) continue
            val m = sum / period
            var m2 = 0.0
            var m3 = 0.0
            var m4 = 0.0
            for (j in i - period + 1..i) {
                val d = r[j] - m
                m2 += d * d
                m3 += d * d * d
                m4 += d * d * d * d
            }
            val popVar = m2 / period
            val popSd = sqrt(popVar)
            mean[i] = m
            sd[i] = sqrt(m2 / (period - 1))
            if (popSd > 0.0) {
                skew[i] = (m3 / period) / (popSd * popSd * popSd)
                exKurt[i] = (m4 / period) / (popVar * popVar) - 3.0
            } else {
                skew[i] = 0.0
                exKurt[i] = 0.0
            }
        }
        return rawResult(
            metadata, params, n,
            listOf("mean_return" to mean, "stddev_return" to sd, "skew" to skew, "excess_kurtosis" to exKurt),
        )
    }
}

internal object DrawdownIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "drawdown", name = "Drawdown", category = IndicatorCategory.STATISTICAL,
        description = "Percentage decline from the highest close in the rolling lookback (<= 0).",
        params = listOf(p("period", "Lookback", 100.0, 2.0, 2000.0)),
        outputs = listOf(outSpec("drawdown", "Drawdown %", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 99,
        missingDataBehavior = "Null until 'period' closes are available; zero peak yields null.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val n = close.size
        val peak = Num.highest(close, period)
        val out = Num.arr(n)
        for (i in period - 1 until n) {
            if (!peak[i].isFinite() || !close[i].isFinite() || peak[i] == 0.0) continue
            out[i] = (close[i] / peak[i] - 1.0) * 100.0
        }
        return rawResult(metadata, params, n, listOf("drawdown" to out))
    }
}

internal object RegimeStatisticsIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "regime_statistics", name = "Regime Statistics", category = IndicatorCategory.STATISTICAL,
        description = "Rolling annualised mean return and volatility of log returns, plus a causal regime label: " +
            "-1 calm (vol percentile <= lowPct), +1 stressed (>= highPct), 0 normal.",
        params = listOf(
            p("period", "Return window", 60.0, 3.0, 500.0),
            p("annualization", "Periods per year", 252.0, 1.0, 8760.0),
            p("lowPct", "Calm percentile", 20.0, 1.0, 49.0),
            p("highPct", "Stressed percentile", 80.0, 51.0, 99.0),
        ),
        outputs = listOf(
            outSpec("annualized_mean_return", "Annualised mean return %", IndicatorPane.SEPARATE_PANE),
            outSpec("annualized_volatility", "Annualised volatility %", IndicatorPane.SEPARATE_PANE),
            outSpec("regime", "Regime (-1/0/+1)", IndicatorPane.SEPARATE_PANE, ownScale = true),
        ),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 60,
        missingDataBehavior = "Null until 'period' log returns are available; expanding causal volatility history is used for regime.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val ann = params.getValue("annualization")
        val lowPct = params.getValue("lowPct")
        val highPct = params.getValue("highPct")
        val r = Num.logReturns(Num.close(input.candles))
        val n = r.size
        val meanArr = Num.arr(n)
        val volArr = Num.arr(n)
        val regime = Num.arr(n)
        val vols = ArrayList<Double>()
        for (i in period until n) {
            var sum = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!r[j].isFinite()) { ok = false; break }
                sum += r[j]
            }
            if (!ok) continue
            val mean = sum / period
            var ss = 0.0
            for (j in i - period + 1..i) {
                val d = r[j] - mean
                ss += d * d
            }
            val annualMean = mean * ann * 100.0
            val annualVol = sqrt(ss / (period - 1)) * sqrt(ann) * 100.0
            meanArr[i] = annualMean
            volArr[i] = annualVol
            vols.add(annualVol)
            var count = 0
            for (v in vols) if (v <= annualVol + 1e-12) count++
            val pct = 100.0 * count / vols.size
            regime[i] = when {
                pct <= lowPct -> -1.0
                pct >= highPct -> 1.0
                else -> 0.0
            }
        }
        return rawResult(
            metadata, params, n,
            listOf("annualized_mean_return" to meanArr, "annualized_volatility" to volArr, "regime" to regime),
        )
    }
}
