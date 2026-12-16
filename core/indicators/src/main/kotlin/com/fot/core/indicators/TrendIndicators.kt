package com.fot.core.indicators

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

internal object SmaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "sma", name = "Simple Moving Average", category = IndicatorCategory.TREND,
        description = "Arithmetic mean of the last N close prices.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("sma", "SMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available. Empty input returns all nulls.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        return rawResult(metadata, params, input.candles.size, listOf("sma" to Num.sma(Num.close(input.candles), period)))
    }
}

internal object EmaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "ema", name = "Exponential Moving Average", category = IndicatorCategory.TREND,
        description = "Exponential moving average seeded with the SMA of the first N closes.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("ema", "EMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available. Empty input returns all nulls.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        return rawResult(metadata, params, input.candles.size, listOf("ema" to Num.ema(Num.close(input.candles), period)))
    }
}

internal object WmaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "wma", name = "Weighted Moving Average", category = IndicatorCategory.TREND,
        description = "Linearly weighted moving average; the newest close has the largest weight.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("wma", "WMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' closes are available. Empty input returns all nulls.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        return rawResult(metadata, params, input.candles.size, listOf("wma" to Num.wma(Num.close(input.candles), period)))
    }
}

internal object VwmaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "vwma", name = "Volume-Weighted Moving Average", category = IndicatorCategory.TREND,
        description = "Rolling sum(close * volume) / sum(volume).",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("vwma", "VWMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' bars with positive total volume exist.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val n = input.candles.size
        val c = Num.close(input.candles)
        val v = Num.volume(input.candles)
        val out = Num.arr(n)
        if (period > 0 && period <= n) {
            for (i in period - 1 until n) {
                var pv = 0.0
                var vv = 0.0
                var ok = true
                for (j in i - period + 1..i) {
                    if (!c[j].isFinite() || !v[j].isFinite()) { ok = false; break }
                    pv += c[j] * v[j]
                    vv += v[j]
                }
                if (ok && vv > 0.0) out[i] = pv / vv
            }
        }
        return rawResult(metadata, params, n, listOf("vwma" to out))
    }
}

internal object HmaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "hma", name = "Hull Moving Average", category = IndicatorCategory.TREND,
        description = "Hull MA: WMA(2*WMA(n/2) - WMA(sqrt(n)), sqrt(n)).",
        params = listOf(p("period", "Period", 16.0, 4.0, 500.0)),
        outputs = listOf(outSpec("hma", "HMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 10,
        missingDataBehavior = "Null until the nested WMAs have enough closes; empty input returns all nulls.",
    )
    private fun half(period: Int) = (period / 2).coerceAtLeast(1)
    private fun root(period: Int) = floor(sqrt(period.toDouble())).toInt().coerceAtLeast(1)
    override fun warmUpFor(params: Map<String, Double>): Int {
        val period = params.getValue("period").toInt()
        val h = half(period)
        val r = root(period)
        return maxOf(h - 1, r - 1) + r - 1
    }
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val h = half(period)
        val r = root(period)
        val x = Num.close(input.candles)
        val halfWma = Num.wma(x, h)
        val rootWma = Num.wma(x, r)
        val diff = Num.arr(x.size)
        for (i in x.indices) {
            if (halfWma[i].isFinite() && rootWma[i].isFinite()) diff[i] = 2.0 * halfWma[i] - rootWma[i]
        }
        return rawResult(metadata, params, x.size, listOf("hma" to Num.wma(diff, r)))
    }
}

internal object DemaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "dema", name = "Double Exponential Moving Average", category = IndicatorCategory.TREND,
        description = "2 * EMA(n) - EMA(EMA(n)).",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("dema", "DEMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 38,
        missingDataBehavior = "Null until both EMA passes have warmed up.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 2 * (params.getValue("period").toInt() - 1)
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val x = Num.close(input.candles)
        val e1 = Num.ema(x, period)
        val e2 = Num.emaFrom(e1, period, period - 1)
        val out = Num.arr(x.size)
        for (i in x.indices) if (e1[i].isFinite() && e2[i].isFinite()) out[i] = 2.0 * e1[i] - e2[i]
        return rawResult(metadata, params, x.size, listOf("dema" to out))
    }
}

internal object TemaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "tema", name = "Triple Exponential Moving Average", category = IndicatorCategory.TREND,
        description = "3 * EMA1 - 3 * EMA2 + EMA3.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("tema", "TEMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 57,
        missingDataBehavior = "Null until all three EMA passes have warmed up.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 3 * (params.getValue("period").toInt() - 1)
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val x = Num.close(input.candles)
        val e1 = Num.ema(x, period)
        val e2 = Num.emaFrom(e1, period, period - 1)
        val e3 = Num.emaFrom(e2, period, 2 * (period - 1))
        val out = Num.arr(x.size)
        for (i in x.indices) {
            if (e1[i].isFinite() && e2[i].isFinite() && e3[i].isFinite()) out[i] = 3.0 * e1[i] - 3.0 * e2[i] + e3[i]
        }
        return rawResult(metadata, params, x.size, listOf("tema" to out))
    }
}

internal object KamaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "kama", name = "Kaufman Adaptive Moving Average", category = IndicatorCategory.TREND,
        description = "Adaptive MA using the efficiency ratio and fast/slow smoothing constants.",
        params = listOf(
            p("period", "Efficiency period", 10.0, 2.0, 200.0),
            p("fast", "Fast period", 2.0, 1.0, 100.0),
            p("slow", "Slow period", 30.0, 2.0, 500.0),
        ),
        outputs = listOf(outSpec("kama", "KAMA")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 9,
        missingDataBehavior = "Seeded with the close at index period-1; null before that.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val fast = params.getValue("fast").toInt()
        val slow = params.getValue("slow").toInt().coerceAtLeast(fast + 1)
        val x = Num.close(input.candles)
        val n = x.size
        val out = Num.arr(n)
        if (n > period - 1 && period >= 1) {
            val fastSc = 2.0 / (fast + 1.0)
            val slowSc = 2.0 / (slow + 1.0)
            var prev = x[period - 1]
            out[period - 1] = prev
            for (i in period until n) {
                val change = abs(x[i] - x[i - period])
                var volatility = 0.0
                var ok = x[i].isFinite() && x[i - period].isFinite()
                for (j in i - period + 1..i) {
                    if (!x[j].isFinite() || !x[j - 1].isFinite()) { ok = false; break }
                    volatility += abs(x[j] - x[j - 1])
                }
                if (!ok) continue
                val er = if (volatility > 0.0) change / volatility else 0.0
                val sc = er * (fastSc - slowSc) + slowSc
                prev = prev + sc * sc * (x[i] - prev)
                out[i] = prev
            }
        }
        return rawResult(metadata, params, n, listOf("kama" to out))
    }
}

internal object SupertrendIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "supertrend", name = "Supertrend", category = IndicatorCategory.TREND,
        description = "ATR-banded trend line. Direction +1 = up-trend, -1 = down-trend.",
        params = listOf(
            p("period", "ATR period", 10.0, 2.0, 200.0),
            p("multiplier", "ATR multiplier", 3.0, 0.1, 20.0, step = 0.1, integerOnly = false),
        ),
        outputs = listOf(outSpec("supertrend", "Supertrend"), outSpec("direction", "Direction (+1/-1)")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 9,
        missingDataBehavior = "Null until the ATR warm-up completes; empty input returns all nulls.",
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val mult = params.getValue("multiplier")
        val candles = input.candles
        val n = candles.size
        val st = Num.arr(n)
        val dirArr = Num.arr(n)
        val atr = Num.rma(Num.trueRange(candles), period)
        val hl2 = Num.hl2(candles)
        val close = Num.close(candles)
        val first = period - 1
        if (n > first && atr[first].isFinite()) {
            val upper = Num.arr(n)
            val lower = Num.arr(n)
            for (i in first until n) {
                if (atr[i].isFinite()) {
                    upper[i] = hl2[i] + mult * atr[i]
                    lower[i] = hl2[i] - mult * atr[i]
                }
            }
            var prevUpper = upper[first]
            var prevLower = lower[first]
            var prevClose = close[first]
            var dir = if (close[first] >= hl2[first]) 1 else -1
            st[first] = if (dir == 1) prevLower else prevUpper
            dirArr[first] = dir.toDouble()
            for (i in first + 1 until n) {
                if (!upper[i].isFinite() || !lower[i].isFinite()) continue
                val finalUpper = if (upper[i] < prevUpper || prevClose > prevUpper) upper[i] else prevUpper
                val finalLower = if (lower[i] > prevLower || prevClose < prevLower) lower[i] else prevLower
                val newDir = if (dir == 1) {
                    if (close[i] < finalLower) -1 else 1
                } else {
                    if (close[i] > finalUpper) 1 else -1
                }
                st[i] = if (newDir == 1) finalLower else finalUpper
                dirArr[i] = newDir.toDouble()
                prevUpper = finalUpper
                prevLower = finalLower
                prevClose = close[i]
                dir = newDir
            }
        }
        return rawResult(metadata, params, n, listOf("supertrend" to st, "direction" to dirArr))
    }
}

internal object IchimokuIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "ichimoku", name = "Ichimoku Cloud", category = IndicatorCategory.TREND,
        description = "Tenkan, Kijun, Senkou A/B and Chikou reference values. Spans are indexed at the " +
            "calculation candle (causal, no future data); a renderer may project Senkou forward and Chikou backward.",
        params = listOf(
            p("tenkan", "Tenkan period", 9.0, 2.0, 200.0),
            p("kijun", "Kijun period", 26.0, 2.0, 300.0),
            p("senkouB", "Senkou B period", 52.0, 2.0, 500.0),
        ),
        outputs = listOf(
            outSpec("tenkan", "Tenkan-sen"), outSpec("kijun", "Kijun-sen"),
            outSpec("senkou_a", "Senkou Span A"), outSpec("senkou_b", "Senkou Span B"),
            outSpec("chikou", "Chikou reference (close)"),
        ),
        pane = IndicatorPane.OVERLAY, warmUpBars = 51,
        missingDataBehavior = "All outputs null until the longest lookback (Senkou B) has warmed up.",
    )
    override fun warmUpFor(params: Map<String, Double>): Int =
        maxOf(params.getValue("tenkan").toInt(), params.getValue("kijun").toInt(), params.getValue("senkouB").toInt()) - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val tenkanP = params.getValue("tenkan").toInt()
        val kijunP = params.getValue("kijun").toInt()
        val senkouBP = params.getValue("senkouB").toInt()
        val candles = input.candles
        val n = candles.size
        val high = Num.high(candles)
        val low = Num.low(candles)
        fun mid(period: Int): DoubleArray {
            val hi = Num.highest(high, period)
            val lo = Num.lowest(low, period)
            return DoubleArray(n) { i -> if (hi[i].isFinite() && lo[i].isFinite()) (hi[i] + lo[i]) / 2.0 else Double.NaN }
        }
        val tenkan = mid(tenkanP)
        val kijun = mid(kijunP)
        val senkouB = mid(senkouBP)
        val senkouA = DoubleArray(n) { i -> if (tenkan[i].isFinite() && kijun[i].isFinite()) (tenkan[i] + kijun[i]) / 2.0 else Double.NaN }
        val close = Num.close(candles)
        val wu = warmUpFor(params)
        fun mask(a: DoubleArray): DoubleArray = DoubleArray(n) { i -> if (i >= wu) a[i] else Double.NaN }
        return rawResult(
            metadata, params, n,
            listOf(
                "tenkan" to mask(tenkan), "kijun" to mask(kijun), "senkou_a" to mask(senkouA),
                "senkou_b" to mask(senkouB), "chikou" to mask(close),
            ),
        )
    }
}

internal object PsarIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "psar", name = "Parabolic SAR", category = IndicatorCategory.TREND,
        description = "Parabolic stop-and-reverse trend-following stop level.",
        params = listOf(
            p("step", "Acceleration step", 0.02, 0.001, 0.5, step = 0.01, integerOnly = false),
            p("maxStep", "Maximum acceleration", 0.2, 0.01, 1.0, step = 0.01, integerOnly = false),
        ),
        outputs = listOf(outSpec("psar", "Parabolic SAR")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 1,
        missingDataBehavior = "Null for the first bar and whenever fewer than two bars exist.",
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val step = params.getValue("step")
        val maxStep = params.getValue("maxStep").coerceAtLeast(step)
        val candles = input.candles
        val n = candles.size
        val out = Num.arr(n)
        if (n >= 2) {
            val high = Num.high(candles)
            val low = Num.low(candles)
            var uptrend = candles[1].close >= candles[0].close
            var sar = if (uptrend) low[0] else high[0]
            var ep = if (uptrend) high[1] else low[1]
            var af = step
            out[1] = sar
            for (i in 2 until n) {
                sar = sar + af * (ep - sar)
                if (uptrend) {
                    if (low[i] < sar) {
                        uptrend = false
                        sar = ep
                        ep = low[i]
                        af = step
                        if (high[i] > ep) ep = high[i]
                    } else {
                        if (high[i] > ep) { ep = high[i]; af = minOf(maxStep, af + step) }
                        sar = minOf(sar, low[i - 1], if (i >= 2) low[i - 2] else low[i - 1])
                    }
                } else {
                    if (high[i] > sar) {
                        uptrend = true
                        sar = ep
                        ep = high[i]
                        af = step
                        if (low[i] < ep) ep = low[i]
                    } else {
                        if (low[i] < ep) { ep = low[i]; af = minOf(maxStep, af + step) }
                        sar = maxOf(sar, high[i - 1], if (i >= 2) high[i - 2] else high[i - 1])
                    }
                }
                out[i] = sar
            }
        }
        return rawResult(metadata, params, n, listOf("psar" to out))
    }
}

internal object AdxIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "adx", name = "Average Directional Index", category = IndicatorCategory.TREND,
        description = "Wilder ADX with +DI and -DI directional indicators.",
        params = listOf(p("period", "Period", 14.0, 2.0, 200.0)),
        outputs = listOf(outSpec("adx", "ADX", IndicatorPane.SEPARATE_PANE), outSpec("plus_di", "+DI", IndicatorPane.SEPARATE_PANE), outSpec("minus_di", "-DI", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 26,
        missingDataBehavior = "Null until 2*period-1 bars are available.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 2 * params.getValue("period").toInt() - 2
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val n = candles.size
        val high = Num.high(candles)
        val low = Num.low(candles)
        val tr = Num.trueRange(candles)
        val plusDm = Num.arr(n)
        val minusDm = Num.arr(n)
        for (i in 0 until n) {
            if (i == 0) { plusDm[i] = 0.0; minusDm[i] = 0.0; continue }
            val up = high[i] - high[i - 1]
            val down = low[i - 1] - low[i]
            plusDm[i] = if (up > down && up > 0.0) up else 0.0
            minusDm[i] = if (down > up && down > 0.0) down else 0.0
        }
        val trSm = Num.rma(tr, period)
        val plusSm = Num.rma(plusDm, period)
        val minusSm = Num.rma(minusDm, period)
        val plusDi = Num.arr(n)
        val minusDi = Num.arr(n)
        val dx = Num.arr(n)
        for (i in 0 until n) {
            if (!trSm[i].isFinite() || trSm[i] <= 0.0) continue
            val pdi = 100.0 * plusSm[i] / trSm[i]
            val mdi = 100.0 * minusSm[i] / trSm[i]
            plusDi[i] = pdi
            minusDi[i] = mdi
            val sum = pdi + mdi
            dx[i] = if (sum > 0.0) 100.0 * abs(pdi - mdi) / sum else 0.0
        }
        val adx = Num.rmaFrom(dx, period, period - 1)
        val wu = warmUpFor(params)
        val maskP = DoubleArray(n) { i -> if (i >= wu) plusDi[i] else Double.NaN }
        val maskM = DoubleArray(n) { i -> if (i >= wu) minusDi[i] else Double.NaN }
        return rawResult(metadata, params, n, listOf("adx" to adx, "plus_di" to maskP, "minus_di" to maskM))
    }
}
