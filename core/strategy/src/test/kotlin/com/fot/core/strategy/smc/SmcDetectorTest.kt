package com.fot.core.strategy.smc

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.strategy.TestFixtures
import com.fot.core.strategy.TestFixtures.HOUR_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmcDetectorTest {
    private fun barAt(
        time: Long,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 1_000.0,
    ): Candle = Candle(time, open, high, low, close, volume)

    private fun hourly(
        i: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
    ): Candle = barAt(TestFixtures.BASE_TIME + i * HOUR_MS, open, high, low, close)

    private fun doji(i: Int, close: Double): Candle =
        hourly(i, close, close + 1.0, close - 1.0, close)

    @Test
    fun ruleCatalogHasPreciseRuleForEveryKindAndEveryEvidenceIsTraceable() {
        assertEquals(SmcKind.entries.size, SmcRuleCatalog.rules.size)
        assertEquals(SmcRuleCatalog.rules.size, SmcRuleCatalog.rules.map { it.id }.toSet().size)
        SmcKind.entries.forEach { kind ->
            val rule = SmcRuleCatalog.forKind(kind)
            assertEquals(kind, rule.kind)
            assertTrue("${kind.name} needs rule text", rule.ruleText.length > 30)
            assertTrue("${kind.name} needs timeframe requirement", rule.timeframeRequirement.isNotBlank())
            assertTrue("${kind.name} needs confirmation", rule.confirmation.isNotBlank())
            assertTrue("${kind.name} needs invalidation", rule.invalidation.isNotBlank())
            assertTrue("${kind.name} needs evidence fields", rule.evidenceFields.isNotEmpty())
            assertEquals(rule, SmcRuleCatalog.ruleById(rule.id))
        }
        var price = 100.0
        val series = (0 until 120).map { i ->
            price += if ((i / 12) % 2 == 0) 0.4 else -0.35
            val open = price - 0.2
            val close = price + 0.25
            hourly(i, open, maxOf(open, close) + 0.35, minOf(open, close) - 0.35, close)
        }
        val evidence = SmcDetector.detectAll(series)
        assertTrue(evidence.isNotEmpty())
        evidence.forEach { item ->
            val rule = SmcRuleCatalog.ruleById(item.ruleId)
            assertNotNull("Evidence ${item.id} has unknown rule ${item.ruleId}", rule)
            assertEquals(item.kind, rule!!.kind)
            assertEquals(rule.ruleText, item.ruleText)
            assertEquals(rule.timeframeRequirement, item.timeframeNote)
            assertTrue(item.isHeuristic)
            assertFalse(item.subjective)
            assertTrue(item.fromIndex >= 0)
            assertTrue(item.toIndex >= item.fromIndex)
            assertTrue(item.toIndex <= series.lastIndex)
            assertTrue(item.evidence.isNotEmpty())
            assertTrue(item.zone.low <= item.zone.high)
        }
        // Sorted by toIndex.
        val sorted = evidence.sortedWith(compareBy({ it.toIndex }, { it.fromIndex }, { it.kind.ordinal }))
        assertEquals(evidence.map { it.id }, sorted.map { it.id })
    }

    @Test
    fun swingStructureDetectsHigherHighsLowerLowsBosAndChoch() {
        val closes = listOf(
            10.0, 11.0, 12.0, 13.0, 14.0, 15.0, 14.0, 13.0, 12.0, 11.0,
            10.0, 9.0, 8.0, 9.0, 10.0, 11.0, 12.0, 13.0, 14.0, 15.0,
            17.0, 15.0, 14.0, 13.0, 12.0, 11.0, 10.0, 9.0, 8.0, 7.0,
            6.0, 7.0, 8.0, 9.0, 10.0,
        )
        val candles = closes.mapIndexed { i, close -> doji(i, close) }
        val swings = SmcDetector.findSwings(candles)
        assertTrue(swings.any { it.isHigh && it.index == 5 })
        assertTrue(swings.any { !it.isHigh && it.index == 12 })
        assertTrue(swings.any { it.isHigh && it.index == 20 })

        val structure = SmcDetector.detectStructure(candles)
        val swingEvidence = structure.filter { it.kind == SmcKind.SWING_STRUCTURE }
        assertTrue(swingEvidence.any { e -> e.evidence.any { it.contains("Higher high") } })
        assertTrue(swingEvidence.any { e -> e.evidence.any { it.contains("Lower low") } })
        val bos = structure.filter { it.kind == SmcKind.BOS && it.direction == Direction.LONG }
        assertTrue("Expected a bullish BOS after closing above the swing high", bos.any { it.toIndex == 20 })
        val choch = structure.filter { it.kind == SmcKind.CHOCH && it.direction == Direction.SHORT }
        assertTrue("Expected a bearish CHoCH after closing below the swing low", choch.any { it.toIndex == 30 })
        structure.forEach { e ->
            assertEquals(ConfirmationStatus.CONFIRMED, e.status)
            assertTrue(e.direction != Direction.NEUTRAL)
            assertTrue(e.ruleId == "SMC-R02" || e.ruleId == "SMC-R03" || e.ruleId == "SMC-R01")
        }
    }

    @Test
    fun marketStructureShiftRequiresDisplacementBody() {
        val candles = ArrayList<Candle>()
        for (i in 0 until 16) {
            candles.add(hourly(i, 100.0, 100.5, 99.5, 100.0))
        }
        candles.add(hourly(16, 100.0, 100.5, 99.5, 100.0))
        candles.add(hourly(17, 100.5, 101.5, 100.0, 101.0))
        candles.add(hourly(18, 101.0, 103.5, 100.5, 103.0)) // pivot high expected at high 103.5
        candles.add(hourly(19, 103.0, 101.5, 100.5, 101.0))
        candles.add(hourly(20, 101.0, 100.5, 99.5, 100.0))
        candles.add(hourly(21, 100.0, 101.0, 99.5, 100.5))
        candles.add(hourly(22, 100.5, 101.5, 100.0, 101.0))
        candles.add(hourly(23, 100.0, 107.5, 99.5, 107.0)) // body 7.0, close breaks 103.5
        val structure = SmcDetector.detectStructure(candles)
        val mss = structure.filter { it.kind == SmcKind.MSS }
        assertTrue("Expected MSS with displacement body", mss.any { it.direction == Direction.LONG && it.toIndex == 23 })
        assertTrue(mss.first().evidence.any { it.contains("ATR(14)") })
        val displacement = SmcDetector.detectZones(candles).filter { it.kind == SmcKind.DISPLACEMENT }
        assertTrue(displacement.any { it.toIndex == 23 && it.direction == Direction.LONG })
    }

    @Test
    fun fairValueGapIsProvisionalThenConfirmedOnTouchAndInvalidatedWithInversion() {
        val base = listOf(
            hourly(0, 9.5, 10.0, 9.0, 9.5),
            hourly(1, 9.5, 12.0, 9.5, 11.5),
            hourly(2, 11.5, 14.0, 12.0, 13.5),
        )
        val provisional = SmcDetector.detectZones(base).filter { it.kind == SmcKind.FAIR_VALUE_GAP }
        assertEquals(1, provisional.size)
        val p = provisional.single()
        assertEquals(10.0, p.zone.low, 1e-9)
        assertEquals(12.0, p.zone.high, 1e-9)
        assertEquals(Direction.LONG, p.direction)
        assertEquals(ConfirmationStatus.PROVISIONAL, p.status)
        assertEquals("SMC-R07", p.ruleId)
        assertEquals(10.0, p.invalidationPrice!!, 1e-9)

        val touched = base + hourly(3, 13.0, 13.0, 11.0, 11.5)
        val confirmed = SmcDetector.detectZones(touched).filter { it.kind == SmcKind.FAIR_VALUE_GAP }.single()
        assertEquals(ConfirmationStatus.CONFIRMED, confirmed.status)
        assertTrue(confirmed.evidence.any { it.contains("First touch at bar 3") })

        val violated = base + hourly(3, 11.5, 11.8, 8.5, 9.0)
        val zones = SmcDetector.detectZones(violated)
        val invalidated = zones.filter { it.kind == SmcKind.FAIR_VALUE_GAP }.single()
        assertEquals(ConfirmationStatus.INVALIDATED, invalidated.status)
        val inversion = zones.filter { it.kind == SmcKind.INVERSION_FVG }.single()
        assertEquals(Direction.SHORT, inversion.direction)
        assertEquals(ConfirmationStatus.CONFIRMED, inversion.status)
        assertEquals(10.0, inversion.zone.low, 1e-9)
        assertEquals(12.0, inversion.zone.high, 1e-9)
        assertEquals(12.0, inversion.invalidationPrice!!, 1e-9)
        assertEquals("SMC-R08", inversion.ruleId)
    }

    @Test
    fun liquiditySweepDetectsWickBeyondSwingHighAndCloseBackInside() {
        val candles = listOf(
            hourly(0, 10.0, 10.5, 9.5, 10.0),
            hourly(1, 10.5, 11.5, 10.5, 11.0),
            hourly(2, 12.0, 15.0, 12.0, 14.0),
            hourly(3, 13.0, 12.5, 11.0, 11.5),
            hourly(4, 11.0, 11.0, 10.0, 10.5),
            hourly(5, 11.0, 16.0, 11.0, 13.0),
        )
        val sweeps = SmcDetector.detectLiquidity(candles).filter { it.kind == SmcKind.LIQUIDITY_SWEEP }
        assertTrue(sweeps.isNotEmpty())
        val sweep = sweeps.first()
        assertEquals(Direction.SHORT, sweep.direction)
        assertEquals(2, sweep.fromIndex)
        assertEquals(5, sweep.toIndex)
        assertEquals(16.0, sweep.invalidationPrice!!, 1e-9)
        assertEquals(ConfirmationStatus.CONFIRMED, sweep.status)
        assertTrue(sweep.evidence.any { it.contains("Buy-side sweep") })
    }

    @Test
    fun equalHighsWithinFiveBasisPointsAreFlaggedAsLiquidityPool() {
        val closes = listOf(10.0, 10.0, 10.2, 12.0, 10.2, 10.0, 12.0, 10.2, 10.0, 9.9, 9.8)
        val candles = closes.mapIndexed { i, c -> hourly(i, c, c + 0.2, c - 0.2, c) }
        val equal = SmcDetector.detectLiquidity(candles).filter { it.kind == SmcKind.EQUAL_HIGHS_LOWS }
        assertTrue(
            "Expected an equal-highs pool",
            equal.any { it.direction == Direction.NEUTRAL && kotlin.math.abs(it.zone.low - 12.2) < 1e-9 && kotlin.math.abs(it.zone.high - 12.2) < 1e-9 },
        )
        assertTrue(equal.first().evidence.any { it.contains("Equal highs") })
    }

    @Test
    fun orderBlockLifecycleProducesBreakerAndMitigationBlocks() {
        val candles = ArrayList<Candle>()
        for (i in 0 until 16) {
            candles.add(hourly(i, 100.0, 100.6, 99.4, 100.0))
        }
        candles.add(hourly(16, 100.0, 100.5, 98.5, 98.8)) // bearish block candle
        candles.add(hourly(17, 99.0, 106.5, 98.8, 106.0)) // bullish displacement (body 7.0)
        val formed = SmcDetector.detectZones(candles)
        val ob = formed.filter { it.kind == SmcKind.ORDER_BLOCK && it.fromIndex == 16 && it.direction == Direction.LONG }.single()
        assertEquals(98.5, ob.zone.low, 1e-9)
        assertEquals(100.5, ob.zone.high, 1e-9)
        assertEquals(ConfirmationStatus.PROVISIONAL, ob.status)
        assertEquals(98.5, ob.invalidationPrice!!, 1e-9)
        assertEquals("SMC-R09", ob.ruleId)

        val touched = ArrayList(candles)
        touched.add(hourly(18, 100.0, 100.4, 99.2, 99.8))
        val confirmedOb = SmcDetector.detectZones(touched).filter { it.kind == SmcKind.ORDER_BLOCK && it.fromIndex == 16 && it.direction == Direction.LONG }.single()
        assertEquals(ConfirmationStatus.CONFIRMED, confirmedOb.status)

        val invalidated = ArrayList(candles)
        invalidated.add(hourly(18, 99.0, 99.5, 96.5, 97.0)) // close below 98.5
        invalidated.add(hourly(19, 97.0, 99.8, 96.8, 97.5)) // retest from below -> mitigation
        invalidated.add(hourly(20, 97.5, 101.5, 97.4, 101.0)) // close above 100.5 -> breaker
        val zones = SmcDetector.detectZones(invalidated)
        val failedOb = zones.filter { it.kind == SmcKind.ORDER_BLOCK && it.fromIndex == 16 && it.direction == Direction.LONG }.single()
        assertEquals(ConfirmationStatus.INVALIDATED, failedOb.status)
        assertTrue(failedOb.evidence.any { it.contains("Invalidated") })
        val breaker = zones.filter { it.kind == SmcKind.BREAKER_BLOCK && it.fromIndex == 16 }.single()
        assertEquals(Direction.LONG, breaker.direction)
        assertEquals(20, breaker.toIndex)
        assertEquals(ConfirmationStatus.CONFIRMED, breaker.status)
        assertEquals(98.5, breaker.invalidationPrice!!, 1e-9)
        val mitigation = zones.filter { it.kind == SmcKind.MITIGATION_BLOCK && it.fromIndex == 16 }.single()
        assertEquals(Direction.SHORT, mitigation.direction)
        assertEquals(19, mitigation.toIndex)
        assertEquals(ConfirmationStatus.CONFIRMED, mitigation.status)
        assertEquals(100.5, mitigation.invalidationPrice!!, 1e-9)
    }

    @Test
    fun dealingRangePremiumDiscountAndOteUseDeterministicRetracementMath() {
        val candles = listOf(
            hourly(0, 101.0, 102.0, 100.0, 101.0),
            hourly(1, 101.0, 130.0, 101.0, 129.0),
            hourly(2, 129.0, 160.0, 129.0, 159.0),
            hourly(3, 159.0, 200.0, 158.0, 199.0),
            hourly(4, 199.0, 199.0, 188.0, 191.0),
            hourly(5, 191.0, 191.0, 175.0, 176.0),
            hourly(6, 176.0, 176.0, 165.0, 166.0),
            hourly(7, 166.0, 166.0, 164.0, 164.0),
            hourly(8, 164.0, 164.0, 150.0, 151.0),
            hourly(9, 151.0, 160.0, 130.0, 155.0),
        )
        val context = SmcDetector.detectContext(candles)
        val range = context.filter { it.kind == SmcKind.DEALING_RANGE }.single()
        assertEquals(100.0, range.zone.low, 1e-9)
        assertEquals(200.0, range.zone.high, 1e-9)
        assertEquals(Direction.NEUTRAL, range.direction)

        val pd = context.filter { it.kind == SmcKind.PREMIUM_DISCOUNT }.single()
        assertEquals(Direction.SHORT, pd.direction)
        assertEquals(150.0, pd.zone.low, 1e-9)
        assertEquals(200.0, pd.zone.high, 1e-9)
        assertEquals(200.0, pd.invalidationPrice!!, 1e-9)

        val ote = context.filter { it.kind == SmcKind.OTE }.single()
        assertEquals(Direction.LONG, ote.direction)
        assertEquals(200.0 - 0.79 * 100.0, ote.zone.low, 1e-9)
        assertEquals(200.0 - 0.62 * 100.0, ote.zone.high, 1e-9)
        assertEquals(ConfirmationStatus.PROVISIONAL, ote.status)
        assertEquals(100.0, ote.invalidationPrice!!, 1e-9)
        assertEquals("SMC-R15", ote.ruleId)
    }

    @Test
    fun sessionSetupGroupsBarsByUtcSessionHoursAndEmitsOnlyCompletedGroups() {
        val base = TestFixtures.BASE_TIME + 8 * HOUR_MS
        val candles = (0 until 11).map { i ->
            barAt(base + i * HOUR_MS, 100.0 + i, 100.5 + i, 99.5 + i, 100.2 + i)
        }
        val sessions = SmcDetector.detectContext(candles).filter { it.kind == SmcKind.SESSION_SETUP }
        assertTrue(sessions.isNotEmpty())
        val london = sessions.first { it.evidence.any { line -> line.contains("LONDON") } }
        assertEquals(0, london.fromIndex)
        assertEquals(3, london.toIndex)
        assertTrue(london.evidence.any { it.contains("UTC session LONDON") })
        val overlap = sessions.firstOrNull { it.evidence.any { line -> line.contains("LONDON_NY_OVERLAP") } }
        assertNotNull(overlap)
        assertEquals(4, overlap!!.fromIndex)
        assertEquals(7, overlap.toIndex)
        // The last NEW_YORK group (hours 16-18) is incomplete and must not be emitted.
        assertTrue(sessions.none { it.evidence.any { line -> line.contains("NEW_YORK") } })
        sessions.forEach { assertEquals(ConfirmationStatus.CONFIRMED, it.status) }
    }

    @Test
    fun shortAndEmptySeriesReturnEmptyWithoutThrowing() {
        assertTrue(SmcDetector.detectAll(emptyList()).isEmpty())
        val twoBars = listOf(hourly(0, 1.0, 2.0, 0.5, 1.5), hourly(1, 1.5, 2.5, 1.0, 2.0))
        assertTrue(SmcDetector.detectAll(twoBars).isEmpty())
        SmcDetector.detect(twoBars, setOf(SmcKind.FAIR_VALUE_GAP, SmcKind.BOS))
    }
}
