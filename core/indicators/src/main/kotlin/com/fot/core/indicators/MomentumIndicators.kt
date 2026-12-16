package com.fot.core.indicators

import kotlin.math.abs

internal object RsiIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "rsi", name = "Relative Strength Index", category = IndicatorCategory.MOMENTUM,
        description = "Wilder RSI using smoothed average gain and loss.",
        params = listOf(p("period", "Period", 14.0, 2.0, 200.0)),
        outputs = listOf(outSpec("rsi", "RSI", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 14,
        missingDataBehavior = "Null until 'period' price changes are available; flat window yields 50.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val n = close.size
        val out = Num.arr(n)
        if (n > period) {
            var gain = 0.0
            var loss = 0.0
            for (i in 1..period) {
                val d = close[i] - close[i - 1]
                if (d >= 0.0) gain += d else loss += -d
            }
            var avgGain = gain / period
            var avgLoss = loss / period
            out[period] = rsiValue(avgGain, avgLoss)
            for (i in period + 1 until n) {
                val d = close[i] - close[i - 1]
                val g = if (d > 0.0) d else 0.0
                val l = if (d < 0.0) -d else 0.0
                avgGain = (avgGain * (period - 1) + g) / period
                avgLoss = (avgLoss * (period - 1) + l) / period
                out[i] = rsiValue(avgGain, avgLoss)
            }
        }
        return rawResult(metadata, params, n, listOf("rsi" to out))
    }

    private fun rsiValue(avgGain: Double, avgLoss: Double): Double = when {
        avgLoss == 0.0 && avgGain == 0.0 -> 50.0
        avgLoss == 0.0 -> 100.0
        avgGain == 0.0 -> 0.0
        else -> 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
    }
}

internal object StochasticIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "stochastic", name = "Stochastic Oscillator", category = IndicatorCategory.MOMENTUM,
        description = "Slow stochastic: %K smoothed by SMA, %D = SMA(%K).",
        params = listOf(
            p("kPeriod", "%K lookback", 14.0, 2.0, 200.0),
            p("smoothK", "%K smoothing", 3.0, 1.0, 50.0),
            p("dPeriod", "%D smoothing", 3.0, 1.0, 50.0),
        ),
        outputs = listOf(outSpec("k", "%K", IndicatorPane.SEPARATE_PANE), outSpec("d", "%D", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 15,
        missingDataBehavior = "Null until the %K lookback and smoothing have warmed up; flat range yields 50.",
    )
    override fun warmUpFor(params: Map<String, Double>): Int =
        params.getValue("kPeriod").toInt() - 1 + params.getValue("smoothK").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val kPeriod = params.getValue("kPeriod").toInt()
        val smoothK = params.getValue("smoothK").toInt()
        val dPeriod = params.getValue("dPeriod").toInt()
        val candles = input.candles
        val n = candles.size
        val hh = Num.highest(Num.high(candles), kPeriod)
        val ll = Num.lowest(Num.low(candles), kPeriod)
        val close = Num.close(candles)
        val rawK = Num.arr(n)
        for (i in 0 until n) {
            if (!hh[i].isFinite() || !ll[i].isFinite()) continue
            val range = hh[i] - ll[i]
            rawK[i] = if (range > 0.0) 100.0 * (close[i] - ll[i]) / range else 50.0
        }
        val k = Num.sma(rawK, smoothK)
        val d = Num.sma(k, dPeriod)
        return rawResult(metadata, params, n, listOf("k" to k, "d" to d))
    }
}

internal object StochRsiIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "stoch_rsi", name = "Stochastic RSI", category = IndicatorCategory.MOMENTUM,
        description = "Stochastic oscillator applied to the RSI series, with %K and %D SMA smoothing.",
        params = listOf(
            p("rsiPeriod", "RSI period", 14.0, 2.0, 200.0),
            p("stochPeriod", "Stochastic period", 14.0, 2.0, 200.0),
            p("kSmooth", "%K smoothing", 3.0, 1.0, 50.0),
            p("dSmooth", "%D smoothing", 3.0, 1.0, 50.0),
        ),
        outputs = listOf(outSpec("k", "%K", IndicatorPane.SEPARATE_PANE), outSpec("d", "%D", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 29,
        missingDataBehavior = "Null until RSI and the stochastic lookback/smoothing warm up; flat RSI window yields 50.",
    )
    override fun warmUpFor(params: Map<String, Double>): Int {
        val rsiPeriod = params.getValue("rsiPeriod").toInt()
        val stochPeriod = params.getValue("stochPeriod").toInt()
        val kSmooth = params.getValue("kSmooth").toInt()
        return rsiPeriod + stochPeriod - 1 + kSmooth - 1
    }
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val rsiPeriod = params.getValue("rsiPeriod").toInt()
        val stochPeriod = params.getValue("stochPeriod").toInt()
        val kSmooth = params.getValue("kSmooth").toInt()
        val dSmooth = params.getValue("dSmooth").toInt()
        val rsiResult = RsiIndicator.calculate(input.copy(params = mapOf("period" to rsiPeriod.toDouble())))
        val rsiValues = rsiResult.output("rsi") ?: emptyList()
        val n = input.candles.size
        val rsi = DoubleArray(n) { i -> rsiValues.getOrNull(i) ?: Double.NaN }
        val hh = Num.highest(rsi, stochPeriod)
        val ll = Num.lowest(rsi, stochPeriod)
        val raw = Num.arr(n)
        for (i in 0 until n) {
            if (!hh[i].isFinite() || !ll[i].isFinite() || !rsi[i].isFinite()) continue
            val range = hh[i] - ll[i]
            raw[i] = if (range > 0.0) 100.0 * (rsi[i] - ll[i]) / range else 50.0
        }
        val k = Num.sma(raw, kSmooth)
        val d = Num.sma(k, dSmooth)
        return rawResult(metadata, params, n, listOf("k" to k, "d" to d))
    }
}

internal object MacdIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "macd", name = "MACD", category = IndicatorCategory.MOMENTUM,
        description = "EMA(fast) - EMA(slow), signal EMA of MACD, histogram = MACD - signal.",
        params = listOf(
            p("fast", "Fast EMA", 12.0, 2.0, 200.0),
            p("slow", "Slow EMA", 26.0, 2.0, 400.0),
            p("signal", "Signal EMA", 9.0, 2.0, 100.0),
        ),
        outputs = listOf(
            outSpec("macd", "MACD", IndicatorPane.SEPARATE_PANE),
            outSpec("signal", "Signal", IndicatorPane.SEPARATE_PANE),
            outSpec("histogram", "Histogram", IndicatorPane.SEPARATE_PANE),
        ),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 33,
        missingDataBehavior = "Null until the slow EMA and signal EMA have warmed up.",
    )
    override fun warmUpFor(params: Map<String, Double>): Int {
        val start = maxOf(params.getValue("fast").toInt(), params.getValue("slow").toInt()) - 1
        return start + params.getValue("signal").toInt() - 1
    }
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val fast = params.getValue("fast").toInt()
        val slow = params.getValue("slow").toInt()
        val signalPeriod = params.getValue("signal").toInt()
        val close = Num.close(input.candles)
        val n = close.size
        val ef = Num.ema(close, fast)
        val es = Num.ema(close, slow)
        val macdRaw = Num.sub(ef, es)
        val start = maxOf(fast, slow) - 1
        val signalRaw = Num.emaFrom(macdRaw, signalPeriod, start)
        val histogramRaw = Num.sub(macdRaw, signalRaw)
        val wu = warmUpFor(params)
        fun mask(a: DoubleArray) = DoubleArray(n) { i -> if (i >= wu) a[i] else Double.NaN }
        val macd = mask(macdRaw)
        val signal = mask(signalRaw)
        val histogram = mask(histogramRaw)
        return rawResult(metadata, params, n, listOf("macd" to macd, "signal" to signal, "histogram" to histogram))
    }
}

internal object CciIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "cci", name = "Commodity Channel Index", category = IndicatorCategory.MOMENTUM,
        description = "(Typical price - SMA) / (0.015 * mean absolute deviation).",
        params = listOf(p("period", "Period", 20.0, 2.0, 300.0)),
        outputs = listOf(outSpec("cci", "CCI", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' bars are available; zero deviation yields 0.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val tp = Num.hlc3(input.candles)
        val n = tp.size
        val sma = Num.sma(tp, period)
        val out = Num.arr(n)
        for (i in 0 until n) {
            if (!sma[i].isFinite()) continue
            var dev = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!tp[j].isFinite()) { ok = false; break }
                dev += abs(tp[j] - sma[i])
            }
            if (!ok) continue
            val meanDev = dev / period
            out[i] = if (meanDev > 0.0) (tp[i] - sma[i]) / (0.015 * meanDev) else 0.0
        }
        return rawResult(metadata, params, n, listOf("cci" to out))
    }
}

internal object RocIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "roc", name = "Rate of Change", category = IndicatorCategory.MOMENTUM,
        description = "Percentage change of close versus close 'period' bars ago.",
        params = listOf(p("period", "Period", 12.0, 1.0, 300.0)),
        outputs = listOf(outSpec("roc", "ROC %", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 12,
        missingDataBehavior = "Null until 'period' prior closes exist; zero base price yields null.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val out = Num.arr(close.size)
        for (i in period until close.size) {
            val base = close[i - period]
            if (base != 0.0 && base.isFinite() && close[i].isFinite()) out[i] = (close[i] - base) / base * 100.0
        }
        return rawResult(metadata, params, close.size, listOf("roc" to out))
    }
}

internal object MomentumIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "momentum", name = "Momentum", category = IndicatorCategory.MOMENTUM,
        description = "Close minus close 'period' bars ago.",
        params = listOf(p("period", "Period", 10.0, 1.0, 300.0)),
        outputs = listOf(outSpec("momentum", "Momentum", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 10,
        missingDataBehavior = "Null until 'period' prior closes exist.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val out = Num.arr(close.size)
        for (i in period until close.size) if (close[i].isFinite() && close[i - period].isFinite()) out[i] = close[i] - close[i - period]
        return rawResult(metadata, params, close.size, listOf("momentum" to out))
    }
}

internal object WilliamsRIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "williams_r", name = "Williams %R", category = IndicatorCategory.MOMENTUM,
        description = "-100 * (highest high - close) / (highest high - lowest low) over the period.",
        params = listOf(p("period", "Period", 14.0, 2.0, 300.0)),
        outputs = listOf(outSpec("williams_r", "Williams %R", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 13,
        missingDataBehavior = "Null until 'period' bars are available; flat range yields -50.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val hh = Num.highest(Num.high(candles), period)
        val ll = Num.lowest(Num.low(candles), period)
        val close = Num.close(candles)
        val out = Num.arr(candles.size)
        for (i in candles.indices) {
            if (!hh[i].isFinite() || !ll[i].isFinite()) continue
            val range = hh[i] - ll[i]
            out[i] = if (range > 0.0) -100.0 * (hh[i] - close[i]) / range else -50.0
        }
        return rawResult(metadata, params, candles.size, listOf("williams_r" to out))
    }
}

internal object AwesomeOscillatorIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "awesome_oscillator", name = "Awesome Oscillator", category = IndicatorCategory.MOMENTUM,
        description = "SMA((high+low)/2, fast) - SMA((high+low)/2, slow).",
        params = listOf(
            p("fast", "Fast period", 5.0, 2.0, 100.0),
            p("slow", "Slow period", 34.0, 3.0, 300.0),
        ),
        outputs = listOf(outSpec("ao", "Awesome Oscillator", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 33,
        missingDataBehavior = "Null until the slow SMA has warmed up.",
    )
    override fun warmUpFor(params: Map<String, Double>) = maxOf(params.getValue("fast").toInt(), params.getValue("slow").toInt()) - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val fast = params.getValue("fast").toInt()
        val slow = params.getValue("slow").toInt()
        val median = Num.hl2(input.candles)
        val ao = Num.sub(Num.sma(median, fast), Num.sma(median, slow))
        return rawResult(metadata, params, input.candles.size, listOf("ao" to ao))
    }
}

internal object TrixIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "trix", name = "TRIX", category = IndicatorCategory.MOMENTUM,
        description = "1-bar percentage change of a triple-smoothed EMA.",
        params = listOf(p("period", "EMA period", 15.0, 2.0, 200.0)),
        outputs = listOf(outSpec("trix", "TRIX %", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 43,
        missingDataBehavior = "Null until three EMA passes plus one change bar are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 3 * (params.getValue("period").toInt() - 1) + 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val close = Num.close(input.candles)
        val e1 = Num.ema(close, period)
        val e2 = Num.emaFrom(e1, period, period - 1)
        val e3 = Num.emaFrom(e2, period, 2 * (period - 1))
        val out = Num.arr(close.size)
        for (i in 1 until close.size) {
            val prev = e3[i - 1]
            if (prev.isFinite() && e3[i].isFinite() && prev != 0.0) out[i] = (e3[i] - prev) / prev * 100.0
        }
        return rawResult(metadata, params, close.size, listOf("trix" to out))
    }
}

internal object MfiIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "mfi", name = "Money Flow Index", category = IndicatorCategory.MOMENTUM,
        description = "Volume-weighted RSI over positive and negative typical-price money flow.",
        params = listOf(p("period", "Period", 14.0, 2.0, 200.0)),
        outputs = listOf(outSpec("mfi", "MFI", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 14,
        missingDataBehavior = "Null until 'period' flow bars are available; zero flow yields 50.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val tp = Num.hlc3(input.candles)
        val volume = Num.volume(input.candles)
        val n = tp.size
        val posFlow = Num.arr(n)
        val negFlow = Num.arr(n)
        for (i in 1 until n) {
            if (!tp[i].isFinite() || !tp[i - 1].isFinite() || !volume[i].isFinite() || volume[i] < 0.0) continue
            val flow = tp[i] * volume[i]
            posFlow[i] = if (tp[i] > tp[i - 1]) flow else 0.0
            negFlow[i] = if (tp[i] < tp[i - 1]) flow else 0.0
        }
        val out = Num.arr(n)
        for (i in period until n) {
            var pos = 0.0
            var neg = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!posFlow[j].isFinite() || !negFlow[j].isFinite()) { ok = false; break }
                pos += posFlow[j]
                neg += negFlow[j]
            }
            if (!ok) continue
            out[i] = when {
                pos == 0.0 && neg == 0.0 -> 50.0
                neg == 0.0 -> 100.0
                pos == 0.0 -> 0.0
                else -> 100.0 - 100.0 / (1.0 + pos / neg)
            }
        }
        return rawResult(metadata, params, n, listOf("mfi" to out))
    }
}
