package com.fot.core.indicators

import com.fot.core.indicators.factor.FormulaValues
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

class IndicatorQualityTest {
    private val requiredIds = listOf(
        "sma", "ema", "wma", "vwma", "hma", "dema", "tema", "kama", "supertrend", "ichimoku", "psar", "adx",
        "swing_levels", "level_visit",
        "rsi", "stochastic", "stoch_rsi", "macd", "cci", "roc", "momentum", "williams_r",
        "awesome_oscillator", "trix", "mfi",
        "atr", "bollinger", "keltner", "donchian", "historical_volatility", "realized_volatility",
        "volatility_percentile", "choppiness",
        "volume", "volume_sma", "volume_delta", "obv", "ad_line", "cmf", "vwap", "anchored_vwap", "volume_profile",
        "fixed_range_volume_profile", "session_volume_profile",
        "zscore", "rolling_stddev", "rolling_correlation", "rolling_beta",
        "regression_channel", "linreg_slope", "percentile_rank", "atr_normalized_movement",
        "volatility_adjusted_momentum", "return_distribution", "drawdown", "regime_statistics", "session_clock", "structure_shift", "order_block",
    )

    private fun synth(n: Int = 300, seed: Long = 42L, startMs: Long = 1_797_240_000_000L): List<Candle> {
        val rnd = java.util.Random(seed)
        var price = 1.0850
        val step = 300_000L
        return List(n) { i ->
            val open = price
            val move = (rnd.nextDouble() - 0.5) * 0.0025
            val close = (open * (1.0 + move)).coerceAtLeast(0.1)
            val high = maxOf(open, close) + rnd.nextDouble() * 0.0008
            val low = minOf(open, close) - rnd.nextDouble() * 0.0008
            val volume = 1000.0 + rnd.nextDouble() * 4000.0
            price = close
            Candle(startMs + i * step, open, high, low, close, volume, volume * (high + low) / 2, volume * (0.5 + move * 200))
        }
    }

    private fun benchmark(n: Int, seed: Long = 7L): List<Candle> {
        val rnd = java.util.Random(seed)
        var price = 1.25
        return List(n) { i ->
            val open = price
            val close = open * (1.0 + (rnd.nextDouble() - 0.5) * 0.002)
            price = close
            Candle(i * 300_000L, open, maxOf(open, close) + 0.0003, minOf(open, close) - 0.0003, close, 500.0)
        }
    }

    @Test
    fun registryContainsEveryRequiredIndicatorExactlyOnceWithCompleteMetadata() {
        val ids = IndicatorRegistry.ids()
        assertEquals("Registry must contain exactly ${requiredIds.size} indicators", requiredIds.size, ids.size)
        assertEquals(requiredIds.toSet(), ids.toSet())
        assertEquals("Indicator ids must be unique", ids.size, ids.toSet().size)
        assertEquals(IndicatorCategory.entries.toSet(), IndicatorRegistry.all.map { it.metadata.category }.toSet())

        for (ind in IndicatorRegistry.all) {
            val m = ind.metadata
            assertTrue("id format: ${m.id}", Regex("[a-z0-9_]+").matches(m.id))
            assertTrue("name blank: ${m.id}", m.name.isNotBlank())
            assertTrue("description blank: ${m.id}", m.description.isNotBlank())
            assertTrue("missingDataBehavior blank: ${m.id}", m.missingDataBehavior.isNotBlank())
            assertTrue("version blank: ${m.id}", m.calculationVersion.isNotBlank())
            assertTrue("outputs empty: ${m.id}", m.outputs.isNotEmpty())
            assertEquals("duplicate output keys: ${m.id}", m.outputs.size, m.outputs.map { it.key }.toSet().size)
            assertEquals("duplicate param keys: ${m.id}", m.params.size, m.params.map { it.key }.toSet().size)
            assertTrue("warmUpBars negative: ${m.id}", m.warmUpBars >= 0)
            for (param in m.params) {
                assertTrue("param default below min: ${m.id}.${param.key}", param.defaultValue >= param.min)
                assertTrue("param default above max: ${m.id}.${param.key}", param.defaultValue <= param.max)
                assertTrue("param min >= max: ${m.id}.${param.key}", param.min < param.max)
            }
            if (m.category == IndicatorCategory.VOLUME) {
                val note = m.volumeSemanticsNote
                assertNotNull("Volume indicator must carry a volume semantics note: ${m.id}", note)
                assertTrue(note!!.contains("not centralized exchange volume"))
            }
        }
        assertEquals("Unknown id must return null", null, IndicatorRegistry.get("does_not_exist"))
        assertEquals("Unknown id compute must return null", null, IndicatorRegistry.compute("does_not_exist", IndicatorInput(emptyList())))
        try {
            IndicatorRegistry.require("does_not_exist")
            fail("require(unknown) must throw")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        assertTrue(IndicatorRegistry.defaultParams("sma").getValue("period") == 20.0)
    }

    /** Every line of every indicator on two made markets, as [FormulaValues] compares them. */
    private fun lines(period: Double?): Map<String, List<DoubleArray>> = IndicatorRegistry.all.associate { i ->
        val settings = if (period == null) emptyMap() else i.metadata.params.filter { it.integerOnly && it.key !in setOf("bins", "fromIndex", "toIndex") }.associate { it.key to period }
        val results = listOf(0.0, 0.5).map { i.calculate(IndicatorInput(FormulaValues.market(1, 700, it), settings, FormulaValues.market(2, 700, it))) }
        i.metadata.id to i.metadata.outputs.mapNotNull { o -> FormulaValues.comparable(results.flatMap { r -> r.output(o.key)!! }.map { it ?: Double.NaN }.toDoubleArray()) }
    }

    @Test
    fun noIndicatorIsAnotherOneUnderANewName() {
        val same = HashMap<String, String>()
        // With the usual settings, and with one length for all of them.
        for (period in listOf(null, 14.0, 20.0)) {
            val all = lines(period).filterValues { it.isNotEmpty() }.toList()
            for ((i, a) in all.withIndex()) for (b in all.drop(i + 1)) {
                fun inside(x: List<DoubleArray>, y: List<DoubleArray>) = x.all { line -> y.any { FormulaValues.same(line, it) } }
                if (inside(a.second, b.second) && inside(b.second, a.second)) same[a.first] = b.first
            }
        }
        assertEquals(IndicatorRegistry.special, same)
    }

    /** A rise that ends, a fall below the last low, a rise above the last high and a return to where it began. */
    @Test
    fun aTurnOfTheStructureAndTheReturnToItsBeginning() {
        val closes = listOf(100, 102, 104, 106, 108, 106, 104, 102, 104, 106, 109, 112, 114, 110, 106, 100, 96, 92, 90, 94, 98, 102, 98, 95, 100, 104, 110, 116, 112, 106, 101, 99, 98, 103, 108).map { it.toDouble() }
        val bars = closes.mapIndexed { i, c -> val o = if (i == 0) 99.0 else closes[i - 1]; Candle(i * 60_000L, o, maxOf(o, c) + 0.5, minOf(o, c) - 0.5, c, 1.0) }
        val seen = ArrayList<StructureBreaks.Bar>()
        StructureBreaks.walk(bars, side = 2) { seen += it }
        val breaks = seen.filter { it.broke != 0 }.map { Triple(it.index, it.broke, it.turn) }
        assertEquals(listOf(Triple(10, 1, false), Triple(15, -1, true), Triple(25, 1, true)), breaks)
        // The last falling bar before the break of bar 25 is bar 23, from 98.5 to 94.5. Bar 31 is the first to come back to it and closes above it.
        val visit = seen.single { it.risingVisit != null }
        assertEquals(31, visit.index)
        assertEquals(listOf(23.0, 94.5, 98.5, 25.0), visit.risingVisit!!.let { listOf(it.index.toDouble(), it.low, it.high, it.knownAt.toDouble()) })
        fun on(r: IndicatorResult, line: String) = r.output(line)!!.withIndex().filter { it.value == 1.0 }.map { it.index }
        val shift = IndicatorRegistry.compute("structure_shift", IndicatorInput(bars, mapOf("side" to 2.0)))!!
        assertEquals(listOf(10), on(shift, "continued_up"))
        assertEquals(listOf(25), on(shift, "turned_up"))
        assertEquals(listOf(15), on(shift, "turned_down"))
        val block = IndicatorRegistry.compute("order_block", IndicatorInput(bars, mapOf("side" to 2.0)))!!
        assertEquals(listOf(31), on(block, "rising"))
    }

    @Test
    fun theClockTellsTheHourAndTheWeekdayInUtc() {
        fun bar(ms: Long) = Candle(ms, 1.0, 1.0, 1.0, 1.0, 1.0)
        // Thursday 1 January 1970 00:00, Sunday 4 January 1970 23:59 and Friday 25 December 2026 13:30.
        val r = IndicatorRegistry.compute("session_clock", IndicatorInput(listOf(bar(0L), bar(3 * 86_400_000L + 86_340_000L), bar(1_798_205_400_000L))))!!
        assertEquals(listOf(0.0, 23.0, 13.0), r.output("hour"))
        assertEquals(listOf(4.0, 7.0, 5.0), r.output("weekday"))
    }

    @Test
    fun aFormerNameGivesTheSameLinesAndNoListShowsIt() {
        val bars = synth(120)
        for ((id, line, now) in listOf(Triple("rolling_mean", "mean", "sma" to "sma"), Triple("stddev_bands", "upper", "bollinger" to "upper"))) {
            assertFalse(id in IndicatorRegistry.ids())
            assertEquals(now, IndicatorRegistry.listed(id, line))
            val settings = mapOf("period" to 30.0, "multiplier" to 1.5)
            val former = IndicatorRegistry.compute(id, IndicatorInput(bars, IndicatorRegistry.sanitizeParams(id, settings)))!!
            assertEquals(id, former.indicatorId)
            assertEquals(IndicatorRegistry.get(id)!!.metadata.outputs.map { it.key }, former.outputs.map { it.key })
            assertEquals(IndicatorRegistry.compute(now.first, IndicatorInput(bars, settings))!!.output(now.second), former.output(line))
            assertEquals(29, IndicatorRegistry.require(id).warmUp(settings))
        }
        assertEquals("sma" to "sma", IndicatorRegistry.listed("sma", "sma"))
    }

    @Test
    fun everyIndicatorReturnsAlignedFiniteOutputWithCorrectWarmUp() {
        val candles = synth(300)
        val bench = benchmark(300)
        for (ind in IndicatorRegistry.all) {
            val meta = ind.metadata
            val input = IndicatorInput(candles, benchmarkCandles = bench)
            val result = ind.calculate(input)
            assertEquals("indicatorId: ${meta.id}", meta.id, result.indicatorId)
            assertEquals("version: ${meta.id}", meta.calculationVersion, result.version)
            assertEquals("output count: ${meta.id}", meta.outputs.size, result.outputs.size)
            val warmUp = ind.warmUp(emptyMap())
            assertTrue("warmUp negative for ${meta.id}", warmUp >= 0)
            for (o in result.outputs) {
                assertEquals("${meta.id}/${o.key} length", candles.size, o.values.size)
                for ((idx, v) in o.values.withIndex()) {
                    if (v != null) assertTrue("${meta.id}/${o.key} non-finite at $idx", v.isFinite())
                    if (idx < warmUp) assertNull("${meta.id}/${o.key} non-null during warm-up at $idx (warmUp=$warmUp)", v)
                }
                assertTrue(
                    "${meta.id}/${o.key} has no finite value on a 300-bar series",
                    o.values.any { it != null },
                )
            }
            // Empty and single-bar inputs must never throw and must preserve alignment.
            val empty = ind.calculate(IndicatorInput(emptyList(), benchmarkCandles = emptyList()))
            assertTrue("${meta.id} empty outputs", empty.outputs.all { it.values.isEmpty() })
            val one = ind.calculate(IndicatorInput(candles.take(1), benchmarkCandles = bench.take(1)))
            assertTrue("${meta.id} single-bar alignment", one.outputs.all { it.values.size == 1 })
        }
    }

    @Test
    fun allIndicatorsAreCausalAndPrefixInvariant() {
        val full = synth(300)
        val prefix = full.take(200)
        val benchFull = benchmark(300)
        val benchPrefix = benchFull.take(200)
        for (ind in IndicatorRegistry.all) {
            val fullRes = ind.calculate(IndicatorInput(full, benchmarkCandles = benchFull))
            val prefixRes = ind.calculate(IndicatorInput(prefix, benchmarkCandles = benchPrefix))
            assertEquals("${ind.metadata.id} output count differs", fullRes.outputs.size, prefixRes.outputs.size)
            for (k in fullRes.outputs.indices) {
                val fullSeries = fullRes.outputs[k].values
                val prefixSeries = prefixRes.outputs[k].values
                assertEquals(prefix.size, prefixSeries.size)
                for (i in prefix.indices) {
                    val a = fullSeries[i]
                    val b = prefixSeries[i]
                    val key = "${ind.metadata.id}/${fullRes.outputs[k].key}[$i]"
                    if (a == null || b == null) {
                        assertTrue("$key null mismatch full=$a prefix=$b", a == null && b == null)
                    } else {
                        val tol = 1e-12 * maxOf(1.0, abs(a), abs(b))
                        assertTrue("$key lookahead detected full=$a prefix=$b", abs(a - b) <= tol)
                    }
                }
            }
        }
    }

    @Test
    fun parameterSanitizationClampsInvalidValues() {
        val candles = synth(60)
        for (ind in IndicatorRegistry.all) {
            val meta = ind.metadata
            if (meta.params.isEmpty()) continue
            val bad = LinkedHashMap<String, Double>()
            for (param in meta.params) {
                bad[param.key] = when {
                    param.key == "anchorIndex" -> -50.0
                    param.key == "fromIndex" -> -10.0
                    param.key == "toIndex" -> -99.0
                    else -> param.max + 1000.0
                }
            }
            val sanitized = IndicatorRegistry.sanitizeParams(meta.id, bad)
            for (param in meta.params) {
                val v = sanitized.getValue(param.key)
                assertTrue("${meta.id}.${param.key} not clamped: $v", v >= param.min && v <= param.max)
                if (param.integerOnly) assertEquals("${meta.id}.${param.key} not integer", v, kotlin.math.round(v), 0.0)
            }
            // Values outside the expected range must not crash computation.
            ind.calculate(IndicatorInput(candles, params = bad))
            val nanParams = meta.params.associate { it.key to Double.NaN }
            val nanSanitized = IndicatorRegistry.sanitizeParams(meta.id, nanParams)
            for (param in meta.params) {
                assertTrue("NaN default fallback ${meta.id}.${param.key}", nanSanitized.getValue(param.key).isFinite())
            }
            assertTrue(IndicatorRegistry.sanitizeParams("unknown", mapOf("period" to 1.0)).isEmpty())
        }
    }

    @Test
    fun benchmarkDependentIndicatorsStayNullWithoutBenchmark() {
        val candles = synth(80)
        for (id in listOf("rolling_correlation", "rolling_beta")) {
            val missing = IndicatorRegistry.compute(id, IndicatorInput(candles, benchmarkCandles = null))!!
            assertTrue("$id should be all null without benchmark", missing.outputs.all { o -> o.values.all { it == null } })
            assertTrue("$id should warn about missing benchmark", missing.warnings.isNotEmpty())
            val short = IndicatorRegistry.compute(id, IndicatorInput(candles, benchmarkCandles = benchmark(10)))!!
            assertTrue("$id should be all null with short benchmark", short.outputs.all { o -> o.values.all { it == null } })
        }
    }

    @Test
    fun volumeProfileIndicatorsExposeProfilesAndPropagateVolumeSemantics() {
        val candles = synth(80)
        for (id in listOf("volume_profile", "fixed_range_volume_profile", "session_volume_profile")) {
            val meta = IndicatorRegistry.require(id).metadata
            val note = meta.volumeSemanticsNote ?: ""
            assertTrue("$id note", note.contains("not centralized exchange volume") && note.contains("OHLCV approximation"))
            val res = IndicatorRegistry.compute(id, IndicatorInput(candles, mapOf("bins" to 16.0)))!!
            val profile = res.profile
            assertNotNull("$id profile", profile)
            assertTrue("$id total volume", profile!!.totalVolume > 0.0)
            assertNotNull("$id POC", profile.pointOfControl)
            assertNotNull("$id VAH", profile.valueAreaHigh)
            assertNotNull("$id VAL", profile.valueAreaLow)
            assertTrue(profile.valueAreaLow!! <= profile.pointOfControl!!)
            assertTrue(profile.pointOfControl!! <= profile.valueAreaHigh!!)
            assertTrue(profile.approximationNote.contains("not tick"))
            assertTrue("$id series non-null", res.outputs.all { o -> o.values.any { it != null } })
        }
    }

    @Test
    fun boundedIndicatorsStayInsideTheirNaturalRanges() {
        val candles = synth(300)
        fun vals(id: String, key: String, params: Map<String, Double> = emptyMap()): List<Double> =
            IndicatorRegistry.compute(id, IndicatorInput(candles, params))!!.output(key)!!.filterNotNull()

        vals("rsi", "rsi").forEach { assertTrue("RSI out of range: $it", it in 0.0..100.0) }
        vals("mfi", "mfi").forEach { assertTrue("MFI out of range: $it", it in 0.0..100.0) }
        vals("stochastic", "k").forEach { assertTrue("Stoch out of range: $it", it in 0.0..100.0) }
        vals("williams_r", "williams_r").forEach { assertTrue("Williams out of range: $it", it in -100.0..0.0) }
        vals("adx", "adx").forEach { assertTrue("ADX out of range: $it", it in 0.0..100.0) }
        vals("choppiness", "choppiness").forEach { assertTrue("Choppiness out of range: $it", it in 0.0..100.0) }
        vals("percentile_rank", "percentile").forEach { assertTrue("Percentile out of range: $it", it in 0.0..100.0) }
        vals("volatility_percentile", "percentile").forEach { assertTrue("Vol percentile out of range: $it", it in 0.0..100.0) }
        vals("drawdown", "drawdown").forEach { assertTrue("Drawdown positive: $it", it <= 1e-12) }
        vals("regime_statistics", "regime").forEach { assertTrue("Regime invalid: $it", it == -1.0 || it == 0.0 || it == 1.0) }
        vals("supertrend", "direction").forEach { assertTrue("Supertrend direction: $it", it == 1.0 || it == -1.0) }
        val corr = IndicatorRegistry.compute(
            "rolling_correlation",
            IndicatorInput(candles, benchmarkCandles = benchmark(300)),
        )!!.output("correlation")!!.filterNotNull()
        assertTrue(corr.isNotEmpty())
        corr.forEach { assertTrue("Correlation out of range: $it", it in -1.0..1.0) }
        assertFalse("Correlation should not be constant", corr.distinct().size < 2)
    }
}
