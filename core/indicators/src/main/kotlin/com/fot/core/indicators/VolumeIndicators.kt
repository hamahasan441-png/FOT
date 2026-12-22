package com.fot.core.indicators

internal object VolumeIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "volume", name = "Volume", category = IndicatorCategory.VOLUME,
        description = "Candle volume supplied by the data feed.",
        params = emptyList(),
        outputs = listOf(outSpec("volume", "Volume", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 0,
        missingDataBehavior = "Null where the feed supplies no finite volume value.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        return rawResult(metadata, params, input.candles.size, listOf("volume" to Num.volume(input.candles)))
    }
}

internal object VolumeSmaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "volume_sma", name = "Volume SMA", category = IndicatorCategory.VOLUME,
        description = "Simple moving average of candle volume.",
        params = listOf(p("period", "Period", 20.0, 2.0, 500.0)),
        outputs = listOf(outSpec("volume_sma", "Volume SMA", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' volume values are available.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val values = Num.sma(Num.volume(input.candles), period)
        return rawResult(metadata, params, input.candles.size, listOf("volume_sma" to values))
    }
}

internal object VolumeDeltaIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "volume_delta", name = "Volume Delta", category = IndicatorCategory.VOLUME,
        description = "Volume that buyers took from the order book minus volume that sellers took, for one bar and as a sum over the last bars.",
        params = listOf(p("period", "Bars in the sum", 60.0, 2.0, 500.0)),
        outputs = listOf(outSpec("delta", "Delta", IndicatorPane.SEPARATE_PANE), outSpec("delta_sum", "Delta sum", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 0,
        missingDataBehavior = "Null where the source does not state the buy volume. It is never estimated from prices.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME, DataRequirement.BUY_VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun warmUpFor(params: Map<String, Double>) = 0
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val delta = DoubleArray(input.candles.size) { input.candles[it].volumeDelta ?: Double.NaN }
        val sum = Num.sma(delta, period).let { mean -> DoubleArray(mean.size) { mean[it] * period } }
        val warnings = if (delta.isNotEmpty() && delta.all { it.isNaN() }) listOf("This market does not state how much of the volume buyers took.") else emptyList()
        return rawResult(metadata, params, input.candles.size, listOf("delta" to delta, "delta_sum" to sum), warnings = warnings)
    }
}

internal object ObvIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "obv", name = "On-Balance Volume", category = IndicatorCategory.VOLUME,
        description = "Cumulative volume added on up-closes and subtracted on down-closes; starts at 0.",
        params = emptyList(),
        outputs = listOf(outSpec("obv", "OBV", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 0,
        missingDataBehavior = "Starts at 0 for the first bar; null only when input is empty.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val candles = input.candles
        val n = candles.size
        val out = Num.arr(n)
        if (n > 0) {
            var acc = 0.0
            out[0] = 0.0
            for (i in 1 until n) {
                val v = candles[i].volume
                if (!v.isFinite()) { out[i] = Double.NaN; continue }
                when {
                    candles[i].close > candles[i - 1].close -> acc += v
                    candles[i].close < candles[i - 1].close -> acc -= v
                }
                out[i] = acc
            }
        }
        return rawResult(metadata, params, n, listOf("obv" to out))
    }
}

internal object AdLineIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "ad_line", name = "Accumulation / Distribution Line", category = IndicatorCategory.VOLUME,
        description = "Cumulative money flow multiplier times volume.",
        params = emptyList(),
        outputs = listOf(outSpec("ad_line", "A/D Line", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 0,
        missingDataBehavior = "Zero range bars contribute zero; empty input returns all nulls.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val candles = input.candles
        val n = candles.size
        val out = Num.arr(n)
        var acc = 0.0
        for (i in 0 until n) {
            val c = candles[i]
            val range = c.high - c.low
            val mfm = if (range > 0.0) ((c.close - c.low) - (c.high - c.close)) / range else 0.0
            val mfv = if (c.volume.isFinite()) mfm * c.volume else 0.0
            acc += mfv
            out[i] = if (c.volume.isFinite()) acc else Double.NaN
        }
        return rawResult(metadata, params, n, listOf("ad_line" to out))
    }
}

internal object CmfIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "cmf", name = "Chaikin Money Flow", category = IndicatorCategory.VOLUME,
        description = "Sum(money flow volume) / sum(volume) over the period.",
        params = listOf(p("period", "Period", 20.0, 2.0, 300.0)),
        outputs = listOf(outSpec("cmf", "Chaikin Money Flow", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 19,
        missingDataBehavior = "Null until 'period' bars exist; zero total volume yields 0.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("period").toInt() - 1
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val period = params.getValue("period").toInt()
        val candles = input.candles
        val n = candles.size
        val mfv = DoubleArray(n) { i ->
            val c = candles[i]
            val range = c.high - c.low
            val mfm = if (range > 0.0) ((c.close - c.low) - (c.high - c.close)) / range else 0.0
            if (c.volume.isFinite() && range > 0.0) mfm * c.volume else 0.0
        }
        val vol = Num.volume(candles)
        val out = Num.arr(n)
        for (i in period - 1 until n) {
            var sumMfv = 0.0
            var sumVol = 0.0
            var ok = true
            for (j in i - period + 1..i) {
                if (!vol[j].isFinite()) { ok = false; break }
                sumMfv += mfv[j]
                sumVol += vol[j]
            }
            if (!ok) continue
            out[i] = if (sumVol > 0.0) sumMfv / sumVol else 0.0
        }
        return rawResult(metadata, params, n, listOf("cmf" to out))
    }
}

internal object VwapIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "vwap", name = "VWAP (session)", category = IndicatorCategory.VOLUME,
        description = "Volume-weighted typical price, reset at each UTC day boundary.",
        params = emptyList(),
        outputs = listOf(outSpec("vwap", "VWAP")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 0,
        missingDataBehavior = "Null when cumulative session volume is zero; resets every UTC day.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val candles = input.candles
        val n = candles.size
        val out = Num.arr(n)
        var day = Long.MIN_VALUE
        var pv = 0.0
        var vv = 0.0
        for (i in 0 until n) {
            val d = Math.floorDiv(candles[i].openTimeEpochMs, 86_400_000L)
            if (d != day) { day = d; pv = 0.0; vv = 0.0 }
            val c = candles[i]
            val tp = (c.high + c.low + c.close) / 3.0
            if (c.volume.isFinite() && c.volume > 0.0 && tp.isFinite()) {
                pv += tp * c.volume
                vv += c.volume
            }
            out[i] = if (vv > 0.0) pv / vv else Double.NaN
        }
        return rawResult(metadata, params, n, listOf("vwap" to out))
    }
}

internal object AnchoredVwapIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "anchored_vwap", name = "Anchored VWAP", category = IndicatorCategory.VOLUME,
        description = "Volume-weighted typical price accumulated from a chosen anchor bar index.",
        params = listOf(p("anchorIndex", "Anchor bar index", 0.0, 0.0, 1_000_000.0)),
        outputs = listOf(outSpec("anchored_vwap", "Anchored VWAP")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 0,
        missingDataBehavior = "Null before the anchor index and when accumulated volume is zero.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE,
    )
    override fun warmUpFor(params: Map<String, Double>) = params.getValue("anchorIndex").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val anchor = params.getValue("anchorIndex").toInt()
        val candles = input.candles
        val n = candles.size
        val out = Num.arr(n)
        var pv = 0.0
        var vv = 0.0
        for (i in anchor until n) {
            val c = candles[i]
            val tp = (c.high + c.low + c.close) / 3.0
            if (c.volume.isFinite() && c.volume > 0.0 && tp.isFinite()) {
                pv += tp * c.volume
                vv += c.volume
            }
            out[i] = if (vv > 0.0) pv / vv else Double.NaN
        }
        return rawResult(metadata, params, n, listOf("anchored_vwap" to out))
    }
}

internal object VolumeProfileIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "volume_profile", name = "Volume Profile", category = IndicatorCategory.VOLUME,
        description = "Causal expanding volume profile (POC, VAH, VAL) computed from OHLCV candles. " +
            "OHLCV approximation, not order flow.",
        params = listOf(
            p("bins", "Price bins", 24.0, 4.0, 200.0),
            p("valueAreaPercent", "Value area %", 70.0, 10.0, 100.0, step = 5.0, integerOnly = false),
        ),
        outputs = listOf(outSpec("poc", "POC"), outSpec("vah", "VAH"), outSpec("val", "VAL")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 0,
        missingDataBehavior = "Null when no positive volume exists in the range.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE + ". " + VolumeProfileCalculator.APPROXIMATION_NOTE,
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val bins = params.getValue("bins").toInt()
        val pct = params.getValue("valueAreaPercent")
        val candles = input.candles
        val n = candles.size
        val poc = Num.arr(n)
        val vah = Num.arr(n)
        val valArr = Num.arr(n)
        for (i in 0 until n) {
            val p = VolumeProfileCalculator.compute(candles, 0, i, bins, pct, anchorIndex = 0)
            poc[i] = p.pointOfControl ?: Double.NaN
            vah[i] = p.valueAreaHigh ?: Double.NaN
            valArr[i] = p.valueAreaLow ?: Double.NaN
        }
        val full = if (n > 0) VolumeProfileCalculator.compute(candles, 0, n - 1, bins, pct, anchorIndex = 0) else null
        return rawResult(
            metadata, params, n,
            listOf("poc" to poc, "vah" to vah, "val" to valArr),
            profile = full,
        )
    }
}

internal object FixedRangeVolumeProfileIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "fixed_range_volume_profile", name = "Fixed Range Volume Profile", category = IndicatorCategory.VOLUME,
        description = "Volume profile over an explicit [fromIndex, toIndex] range. With toIndex = -1 the " +
            "range expands causally to the current bar. OHLCV approximation, not order flow.",
        params = listOf(
            p("fromIndex", "From bar index", 0.0, 0.0, 1_000_000.0),
            p("toIndex", "To bar index (-1 = current bar)", -1.0, -1.0, 1_000_000.0),
            p("bins", "Price bins", 24.0, 4.0, 200.0),
            p("valueAreaPercent", "Value area %", 70.0, 10.0, 100.0, step = 5.0, integerOnly = false),
        ),
        outputs = listOf(outSpec("poc", "POC"), outSpec("vah", "VAH"), outSpec("val", "VAL")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 0,
        missingDataBehavior = "Null before the range is complete (fixed toIndex) or when no volume exists.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE + ". " + VolumeProfileCalculator.APPROXIMATION_NOTE,
    )
    private fun fixedTo(params: Map<String, Double>, from: Int): Int? {
        val raw = params.getValue("toIndex").toInt()
        return if (raw < 0) null else maxOf(raw, from)
    }
    override fun warmUpFor(params: Map<String, Double>): Int {
        val from = params.getValue("fromIndex").toInt()
        val to = fixedTo(params, from)
        return if (to == null) from else to
    }
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val from = params.getValue("fromIndex").toInt()
        val to = fixedTo(params, from)
        val bins = params.getValue("bins").toInt()
        val pct = params.getValue("valueAreaPercent")
        val candles = input.candles
        val n = candles.size
        val poc = Num.arr(n)
        val vah = Num.arr(n)
        val valArr = Num.arr(n)
        var profile: VolumeProfileResult? = null
        if (from < n) {
            if (to == null) {
                for (i in from until n) {
                    val p = VolumeProfileCalculator.compute(candles, from, i, bins, pct, anchorIndex = from)
                    poc[i] = p.pointOfControl ?: Double.NaN
                    vah[i] = p.valueAreaHigh ?: Double.NaN
                    valArr[i] = p.valueAreaLow ?: Double.NaN
                }
                profile = VolumeProfileCalculator.compute(candles, from, n - 1, bins, pct, anchorIndex = from)
            } else {
                profile = VolumeProfileCalculator.compute(candles, from, minOf(to, n - 1), bins, pct, anchorIndex = from)
                for (i in to until n) {
                    poc[i] = profile.pointOfControl ?: Double.NaN
                    vah[i] = profile.valueAreaHigh ?: Double.NaN
                    valArr[i] = profile.valueAreaLow ?: Double.NaN
                }
            }
        }
        return rawResult(
            metadata, params, n,
            listOf("poc" to poc, "vah" to vah, "val" to valArr),
            profile = profile,
        )
    }
}

internal object SessionVolumeProfileIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "session_volume_profile", name = "Session Volume Profile", category = IndicatorCategory.VOLUME,
        description = "Causal volume profile computed from the start of the current UTC session up to each bar. " +
            "OHLCV approximation, not order flow.",
        params = listOf(
            p("bins", "Price bins", 24.0, 4.0, 200.0),
            p("valueAreaPercent", "Value area %", 70.0, 10.0, 100.0, step = 5.0, integerOnly = false),
        ),
        outputs = listOf(outSpec("poc", "POC"), outSpec("vah", "VAH"), outSpec("val", "VAL")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 0,
        missingDataBehavior = "Null when the session has no positive volume.",
        dataRequirements = setOf(DataRequirement.OHLC, DataRequirement.VOLUME),
        volumeSemanticsNote = VOLUME_SEMANTICS_NOTE + ". " + VolumeProfileCalculator.APPROXIMATION_NOTE,
    )
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val bins = params.getValue("bins").toInt()
        val pct = params.getValue("valueAreaPercent")
        val candles = input.candles
        val n = candles.size
        val poc = Num.arr(n)
        val vah = Num.arr(n)
        val valArr = Num.arr(n)
        var sessionStart = 0
        var lastDay = if (n > 0) Math.floorDiv(candles[0].openTimeEpochMs, 86_400_000L) else 0L
        for (i in 0 until n) {
            val day = Math.floorDiv(candles[i].openTimeEpochMs, 86_400_000L)
            if (day != lastDay) { lastDay = day; sessionStart = i }
            val p = VolumeProfileCalculator.compute(candles, sessionStart, i, bins, pct, anchorIndex = sessionStart)
            poc[i] = p.pointOfControl ?: Double.NaN
            vah[i] = p.valueAreaHigh ?: Double.NaN
            valArr[i] = p.valueAreaLow ?: Double.NaN
        }
        val lastProfile = if (n > 0) VolumeProfileCalculator.compute(candles, sessionStart, n - 1, bins, pct, anchorIndex = sessionStart) else null
        return rawResult(
            metadata, params, n,
            listOf("poc" to poc, "vah" to vah, "val" to valArr),
            profile = lastProfile,
        )
    }
}
