package com.fot.core.p23.marketdata

import com.fot.core.p23.quant.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** V5 H01: volume engines report UNAVAILABLE instead of computing on placeholder volume. */
class VolumeAbsentEnginesTest {
    private val start = 1_797_292_800_000L
    private val hour = 3_600_000L

    private fun prov(volume: VolumeSemantics) = QuantProvenance(
        providerId = "catalog-import", venue = "test", feedId = "catalog-import", sourceKind = SourceKind.BROKER_OHLCV,
        isSynthetic = true, volumeSemantics = volume, capturedAtMs = start, quality = QuantDataQuality.DEGRADED, licenseLabel = "test",
    )

    private fun bars(volume: VolumeSemantics, n: Int = 30) = (0 until n).map { i ->
        val o = 1.1000 + (i % 5) * 0.0001
        QuantBar(
            openTimeMs = start + i * hour, closeTimeMs = start + (i + 1) * hour,
            open = BigDecimal.valueOf(o), high = BigDecimal.valueOf(o + 0.0003), low = BigDecimal.valueOf(o - 0.0002),
            close = BigDecimal.valueOf(o + 0.0001), volume = BigDecimal.ZERO, instrument = "EURUSD", provenance = prov(volume),
        )
    }

    @Test
    fun footprintApproximationIsUnavailableWithoutVolume() {
        val settings = FootprintSettingsLibrary.forMarket(QuantMarketType.FOREX, BigDecimal("0.00001")).copy(allowOhlcvApproximation = true)
        val res = FootprintEngine.approximateFromOhlcv(bars(VolumeSemantics.ABSENT), settings)
        assertEquals(QuantDataQuality.UNAVAILABLE, res.quality)
        assertTrue(res.bars.isEmpty())
        assertTrue(res.unavailableFields.contains("totalVolume"))
        assertTrue(res.warnings.contains(VOLUME_ABSENT_WARNING))
        // Bars with real volume still produce the labelled approximation.
        val withVolume = FootprintEngine.approximateFromOhlcv(bars(VolumeSemantics.BROKER_TICK_VOLUME, 3), settings)
        assertEquals(3, withVolume.bars.size)
    }

    @Test
    fun bigTradeIgnoresVolumelessBarsAndSaysSo() {
        val res = BigTradeEngine.compute(BigTradeRequest("EURUSD", "broker", QuantMarketType.FOREX, "London", QuantTimeframe.H1, bars = bars(VolumeSemantics.ABSENT), minimumSampleSize = 20))
        assertEquals(BigTradeMode.UNAVAILABLE_MODE, res.mode)
        assertTrue(res.clusters.isEmpty())
        assertTrue(res.events.isEmpty())
        assertTrue(res.warnings.contains(VOLUME_ABSENT_WARNING))
    }

    @Test
    fun volumeProfileHasNoBucketsWithoutVolume() {
        val session = SessionDefinition("test-24h", "Test 24h UTC", QuantMarketType.FOREX, "UTC", 0, 1440, allDay = true)
        val config = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        val asOf = start + 30 * hour
        val profile = VolumeProfileEngine.developingProfile(bars(VolumeSemantics.ABSENT), emptyList(), session, config, asOf, "EURUSD")
        assertTrue(profile.buckets.isEmpty())
        assertEquals(null, profile.poc)
        assertTrue(profile.warnings.contains(VOLUME_ABSENT_WARNING))
    }
}
