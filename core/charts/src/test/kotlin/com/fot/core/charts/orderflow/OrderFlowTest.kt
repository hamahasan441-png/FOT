package com.fot.core.charts.orderflow

import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderFlowTest {
    private fun candles(n: Int = 80): List<Candle> = SyntheticCandles.generate(count = n, timeframeMinutes = 60, startPrice = 100.0, seed = 7L, volatilityPct = 0.004, volumeBase = 1_000.0)

    @Test
    fun capabilitiesAreBoundedByTheDataAndNeverClaimOrderFlowFromOhlcv() {
        val all = OrderFlowCapabilities.all(hasVolume = true)
        val byId = all.associateBy { it.id }
        listOf(
            OrderFlowCapabilities.VOLUME_PROFILE,
            OrderFlowCapabilities.SESSION_VOLUME_PROFILE,
            OrderFlowCapabilities.FIXED_RANGE_VOLUME_PROFILE,
            OrderFlowCapabilities.VALUE_AREA,
            OrderFlowCapabilities.POC,
            OrderFlowCapabilities.VWAP,
            OrderFlowCapabilities.ANCHORED_VWAP,
        ).forEach { id ->
            assertEquals(OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION, byId.getValue(id).availability)
            assertTrue("${byId.getValue(id).note} must state the approximation", byId.getValue(id).note.contains("OHLCV", ignoreCase = true) || byId.getValue(id).note.contains("synthetic", ignoreCase = true))
        }
        listOf(
            OrderFlowCapabilities.DELTA,
            OrderFlowCapabilities.FOOTPRINT,
            OrderFlowCapabilities.BID_ASK_IMBALANCE,
            OrderFlowCapabilities.LIQUIDITY_HEATMAP,
            OrderFlowCapabilities.MARKET_DEPTH,
            OrderFlowCapabilities.AUCTION_MARKET_THEORY,
            OrderFlowCapabilities.ABSORPTION_EXHAUSTION,
        ).forEach { id ->
            assertEquals("$id must not be claimed from OHLCV bars", OrderFlowAvailability.NOT_AVAILABLE, byId.getValue(id).availability)
            assertFalse(byId.getValue(id).approximation)
            assertTrue(byId.getValue(id).note.contains("not", ignoreCase = true) || byId.getValue(id).note.contains("no", ignoreCase = true))
        }
        // Ticks present but no provider configured -> NOT_CONFIGURED, never silently available.
        val tickOnly = OrderFlowCapabilities.all(hasVolume = true, hasTicks = true).first { it.id == OrderFlowCapabilities.DELTA }
        assertEquals(OrderFlowAvailability.NOT_CONFIGURED, tickOnly.availability)
        // No volume -> volume-based layers unavailable.
        val noVolume = OrderFlowCapabilities.all(hasVolume = false).first { it.id == OrderFlowCapabilities.VOLUME_PROFILE }
        assertEquals(OrderFlowAvailability.NOT_AVAILABLE, noVolume.availability)
        assertTrue(all.size >= 14)
    }

    @Test
    fun profilesVwapAndSessionsComputeFromOhlcvOnlyWhenVolumeExists() {
        val src = candles()
        val snapshot = OrderFlowAnalytics.analyze(src, anchorIndex = 10)
        val profile = snapshot.profile
        assertNotNull(profile)
        profile!!
        assertEquals(24, profile.bins.size)
        assertTrue(profile.pointOfControl != null && profile.pointOfControl!! in profile.bins.first().priceLow..profile.bins.last().priceHigh)
        assertTrue(profile.valueAreaHigh!! >= profile.valueAreaLow!!)
        assertTrue(profile.totalVolume > 0.0)
        assertTrue(profile.valueAreaPercent in 10.0..95.0)
        assertTrue(profile.approximationNote.contains("not tick", ignoreCase = true))
        assertTrue(snapshot.approximationNote.contains("OHLCV approximation"))
        assertTrue(snapshot.volumeSemanticsLabel.contains("not centralized exchange volume"))
        assertEquals(src.size, snapshot.vwap.size)
        assertNotNull(snapshot.vwap.last())
        assertNotNull(snapshot.anchoredVwap.last())
        assertNull(snapshot.anchoredVwap[5])
        assertNotNull(snapshot.fixedRangeProfile)
        assertTrue(snapshot.sessions.isNotEmpty())
        assertTrue(snapshot.sessions.all { it.profile.bins.isNotEmpty() && it.profile.pointOfControl != null })
        assertTrue(snapshot.unavailableLayers.contains("Delta"))
        assertTrue(snapshot.unavailableLayers.contains("Footprint"))
        assertFalse(snapshot.unavailableLayers.contains("VWAP"))

        // Empty volume: no profile, no vwap, honest unavailable state.
        val zeroVol = src.map { it.copy(volume = 0.0) }
        val noVol = OrderFlowAnalytics.analyze(zeroVol)
        assertNull(noVol.profile)
        assertNull(noVol.fixedRangeProfile)
        assertTrue(noVol.sessions.isEmpty())
        assertTrue(noVol.vwap.all { it == null })
        assertTrue(noVol.capabilities.first { it.id == OrderFlowCapabilities.VOLUME_PROFILE }.availability == OrderFlowAvailability.NOT_AVAILABLE)
        assertNull(OrderFlowAnalytics.volumeProfile(emptyList()))
    }

    @Test
    fun sessionsAreGroupedByUtcDayAndValueAreaCoversConfiguredShare() {
        // Two UTC days with 4 candles each (hourly from 22:00 UTC across midnight).
        val start = 1_700_000_000_000L - (1_700_000_000_000L % 86_400_000L) // midnight UTC
        val src = (0 until 48).map { i ->
            val open = 100.0 + i * 0.1
            Candle(start + i * 3_600_000L, open, open + 0.5, open - 0.5, open + 0.05, 100.0 + i)
        }
        val sessions = OrderFlowAnalytics.sessionProfiles(src)
        assertEquals(2, sessions.size)
        assertEquals("UTC day 2023-11-14 (synthetic session bucketing)", sessions[0].sessionLabel)
        assertEquals("UTC day 2023-11-15 (synthetic session bucketing)", sessions[1].sessionLabel)
        assertEquals(start, sessions[0].startEpochMs)
        assertEquals(start + 23 * 3_600_000L, sessions[0].endEpochMs)

        val profile = OrderFlowAnalytics.volumeProfile(src, 0, 23, bins = 10, valueAreaPercent = 70.0)!!
        val total = profile.bins.sumOf { it.volume }
        assertEquals(profile.totalVolume, total, 1e-6)
        assertTrue(profile.valueAreaHigh!! >= profile.valueAreaLow!!)
        assertEquals(1, OrderFlowAnalytics.volumeProfile(src, 5, 5)!!.bins.count { it.volume > 0.0 }.coerceAtMost(1))
    }
}
