package com.fot.core.p23

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.DataQualityValidator
import com.fot.core.p23.marketdata.catalog.DatasetRecord
import com.fot.core.p23.marketdata.catalog.RecordTable
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BigTradeEngine
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.BigTradeRequest
import com.fot.core.p23.quant.FootprintEngine
import com.fot.core.p23.quant.FootprintMode
import com.fot.core.p23.quant.FootprintSettings
import com.fot.core.p23.quant.ImbalanceMethod
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantProvenance
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.SourceKind
import com.fot.core.p23.quant.TradeClassificationMethod
import com.fot.core.p23.quant.TradeEvent
import com.fot.core.p23.quant.VolumeSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Phase 03 regression tests for the foundation repairs: Big Trade duplicate-sequence handling,
 * Footprint true-footprint status, and allocation-free candle validation over a record table.
 */
class FoundationRepairTest {
    private val start = 1_797_292_800_000L
    private val tick = BigDecimal("0.5")

    private fun prov(
        synthetic: Boolean = true,
        source: SourceKind = if (synthetic) SourceKind.SYNTHETIC_FIXTURE else SourceKind.EXCHANGE_TRADE_STREAM,
        quality: QuantDataQuality = if (synthetic) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD,
    ) = QuantProvenance(
        providerId = "test-provider", venue = "test-venue", feedId = "test-feed", sourceKind = source,
        isSynthetic = synthetic, volumeSemantics = VolumeSemantics.REAL_TRADE_VOLUME, capturedAtMs = start, quality = quality,
        licenseLabel = "test data",
    )

    private fun trade(
        id: String, ts: Long, price: String, qty: String,
        side: AggressorSide = AggressorSide.BUY,
        seq: Long? = null,
        method: TradeClassificationMethod = if (side == AggressorSide.UNKNOWN) TradeClassificationMethod.UNKNOWN else TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG,
        estimated: Boolean = false,
        p: QuantProvenance = prov(),
    ) = TradeEvent(
        tradeId = id, sequence = seq, timestampMs = ts, price = BigDecimal(price), quantity = BigDecimal(qty),
        instrument = "TESTUSD", venue = "test-venue", providerId = p.providerId, aggressorSide = side,
        classificationMethod = method, estimatedSide = estimated, provenance = p,
    )

    private val settings = FootprintSettings(
        tickSize = tick, imbalanceRatio = BigDecimal("3.0"), minImbalanceVolume = BigDecimal("1"),
        minSampleSize = 1, stackedMinLevels = 3, method = ImbalanceMethod.HORIZONTAL,
    )

    // ------------------------------------------------------------------ Big Trade duplicate sequence

    @Test
    fun bigTradeDropsTradesWithDuplicateProviderSequenceEvenWhenTradeIdDiffers() {
        val trades = ArrayList<TradeEvent>()
        var seq = 1L
        for (i in 0 until 25) {
            trades.add(trade("n$i", start + i * 1000L, "100.0", (1 + i % 3).toString(), if (i % 2 == 0) AggressorSide.BUY else AggressorSide.SELL, seq = seq++))
        }
        trades.add(trade("big-a", start + 30_000L, "100.0", "200", AggressorSide.BUY, seq = seq)) // seq 26
        // Different trade ID but the same provider sequence: a duplicate event that must not be analysed.
        trades.add(trade("dup-seq", start + 30_100L, "100.0", "900", AggressorSide.SELL, seq = seq))
        seq++
        trades.add(trade("big-b", start + 35_000L, "100.0", "250", AggressorSide.BUY, seq = seq)) // seq 27
        val res = BigTradeEngine.compute(
            BigTradeRequest(
                symbol = "TESTUSD", venue = "test-venue", marketType = QuantMarketType.CRYPTO, session = "24h",
                timeframe = QuantTimeframe.M1, trades = trades, minimumSampleSize = 20, clusterGapMs = 60_000L,
                madMultiplier = BigDecimal("3.0"), percentile = 95.0, asOfMs = start + 120_000L,
            ),
        )
        assertEquals(BigTradeMode.VERIFIED_TRADE_MODE, res.mode)
        assertTrue("duplicate-sequence trade leaked into events: ${res.events.map { it.tradeId }}", res.events.none { it.tradeId == "dup-seq" })
        assertEquals(listOf("big-a", "big-b"), res.events.map { it.tradeId })
        assertEquals(0, res.metrics.bigSellCount)
        assertEquals("450", res.metrics.bigBuyVolume.toPlainString())
        assertTrue(res.warnings.any { it.contains("1 duplicate trade event") })
        assertEquals(QuantDataQuality.DEGRADED, res.dataQuality)
        // The dropped duplicate must not create a fake sequence gap either (seq 26 was seen).
        assertTrue(res.warnings.none { it.contains("sequence gap") })
    }

    @Test
    fun bigTradeStillCountsRealSequenceGapsAfterDuplicateRemoval() {
        val trades = ArrayList<TradeEvent>()
        var seq = 1L
        for (i in 0 until 25) {
            trades.add(trade("n$i", start + i * 1000L, "100.0", (1 + i % 3).toString(), if (i % 2 == 0) AggressorSide.BUY else AggressorSide.SELL, seq = seq++))
        }
        trades.add(trade("big-gap", start + 30_000L, "100.0", "200", AggressorSide.BUY, seq = 28)) // gap: 26, 27 missing
        val res = BigTradeEngine.compute(
            BigTradeRequest(
                symbol = "TESTUSD", venue = "test-venue", marketType = QuantMarketType.CRYPTO, session = "24h",
                timeframe = QuantTimeframe.M1, trades = trades, minimumSampleSize = 20, clusterGapMs = 60_000L,
                madMultiplier = BigDecimal("3.0"), percentile = 95.0, asOfMs = start + 120_000L,
            ),
        )
        assertEquals(BigTradeMode.VERIFIED_TRADE_MODE, res.mode)
        assertEquals(listOf("big-gap"), res.events.map { it.tradeId })
        assertTrue(res.warnings.any { it.contains("sequence gap") && it.contains("2 missing") })
        assertEquals(QuantDataQuality.DEGRADED, res.dataQuality)
    }

    // ------------------------------------------------------------------ Footprint true-footprint status

    @Test
    fun footprintIsNotTrueForEmptySyntheticInferredOrUnknownSides() {
        val empty = FootprintEngine.compute(emptyList(), settings, QuantTimeframe.M1)
        assertFalse(empty.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_NO_TRADES, empty.trueFootprintReason)
        assertEquals(0, empty.acceptedEventCount)
        assertTrue(empty.bars.isEmpty())

        val genuineProv = prov(synthetic = false)
        val genuine = listOf(
            trade("g1", start + 10, "100.0", "4", AggressorSide.BUY, seq = 1, p = genuineProv),
            trade("g2", start + 20, "100.0", "2", AggressorSide.SELL, seq = 2, p = genuineProv),
        )
        val real = FootprintEngine.compute(genuine, settings, QuantTimeframe.M1, FootprintMode.BID_ASK)
        assertTrue(real.isTrueFootprint)
        assertNull(real.trueFootprintReason)
        assertEquals(2, real.acceptedEventCount)
        assertEquals(QuantDataQuality.GOOD, real.quality)

        // Synthetic fixture events: mechanics run, but this is not genuine market data.
        val synthetic = FootprintEngine.compute(genuine.map { it.copy(provenance = prov()) }, settings, QuantTimeframe.M1)
        assertFalse(synthetic.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_SYNTHETIC, synthetic.trueFootprintReason)
        assertTrue(synthetic.warnings.any { it.contains("Not a true executed-trade footprint") })

        // Mixed: one synthetic event is enough to deny the true-footprint label.
        val mixed = FootprintEngine.compute(listOf(genuine[0], genuine[1].copy(provenance = prov())), settings, QuantTimeframe.M1)
        assertFalse(mixed.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_SYNTHETIC, mixed.trueFootprintReason)

        // Inferred side (tick-rule style estimate) is not a provider-verified split.
        val inferredProv = prov(synthetic = false, source = SourceKind.BROKER_TICK_STREAM)
        val inferred = listOf(
            trade("i1", start + 10, "100.0", "4", AggressorSide.BUY, seq = 1, method = TradeClassificationMethod.ESTIMATED_UP_TICK, estimated = true, p = inferredProv),
            trade("i2", start + 20, "100.0", "2", AggressorSide.SELL, seq = 2, method = TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG, p = inferredProv),
        )
        val inferredResult = FootprintEngine.compute(inferred, settings, QuantTimeframe.M1)
        assertFalse(inferredResult.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_INFERRED_SIDE, inferredResult.trueFootprintReason)

        // Estimated flag alone (even with a provider-flag label) also counts as inferred.
        val estimatedFlag = FootprintEngine.compute(
            listOf(trade("e1", start + 10, "100.0", "4", AggressorSide.BUY, seq = 1, estimated = true, p = genuineProv)),
            settings, QuantTimeframe.M1,
        )
        assertFalse(estimatedFlag.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_INFERRED_SIDE, estimatedFlag.trueFootprintReason)

        // Unknown aggressor side: the bid/ask split is incomplete, so not a true footprint.
        val unknown = FootprintEngine.compute(
            listOf(
                trade("u1", start + 10, "100.0", "4", AggressorSide.UNKNOWN, seq = 1, p = genuineProv),
                trade("u2", start + 20, "100.0", "2", AggressorSide.BUY, seq = 2, p = genuineProv),
            ),
            settings, QuantTimeframe.M1,
        )
        assertFalse(unknown.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_UNKNOWN_SIDE, unknown.trueFootprintReason)

        // Invalid custom interval: nothing accepted, not a footprint.
        val invalidInterval = FootprintEngine.compute(genuine, settings, QuantTimeframe.M1, barMsOverride = 0L)
        assertFalse(invalidInterval.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_INVALID_INTERVAL, invalidInterval.trueFootprintReason)

        // A rejected off-tick trade does not by itself deny the label for valid genuine trades.
        val withRejected = FootprintEngine.compute(
            genuine + trade("bad", start + 30, "100.2", "4", AggressorSide.BUY, seq = 3, p = genuineProv),
            settings, QuantTimeframe.M1,
        )
        assertTrue(withRejected.isTrueFootprint)
        assertEquals(1, withRejected.invalidCount)
    }

    // ------------------------------------------------------------------ allocation-free validation

    @Test
    fun recordTableCandleReaderValidationMatchesCandleListValidation() {
        val hour = 3_600_000L
        val candles = listOf(
            Candle(start, 100.0, 101.0, 99.0, 100.5, 10.0),
            Candle(start + hour, 100.5, 102.0, 100.0, 101.5, 12.0),
            Candle(start + hour, 100.5, 102.0, 100.0, 101.7, 12.0), // same timestamp, different close
            Candle(start + 3 * hour, 101.5, 103.0, 101.0, 102.0, 8.0), // gap
            Candle(start + 4 * hour, 102.0, 103.5, 101.5, 103.0, 15.0),
        )
        val listReport = DataQualityValidator.validateSeries(candles, Timeframe.H1, isSynthetic = false)
        val table = RecordTable.of(candles.map { DatasetRecord(it.openTimeEpochMs, it.open, it.high, it.low, it.close, it.volume) })
        val readerReport = DataQualityValidator.validateSeries(table.candleReader(), Timeframe.H1, isSynthetic = false)
        assertEquals(listReport, readerReport)
        assertEquals(1, readerReport.duplicateCount)
        assertEquals(1, readerReport.gapCount)
        assertTrue(readerReport.issues.any { it.contains("duplicate timestamp") })
        assertEquals(candles.first().openTimeEpochMs, readerReport.firstEventMs)
        assertEquals(candles.last().openTimeEpochMs, readerReport.lastEventMs)

        // Absent volume surfaces as the documented placeholder, exactly like RecordTable.candles().
        val noVolume = RecordTable.of(listOf(DatasetRecord(start, 1.0, 1.2, 0.9, 1.1, volume = null)))
        val noVolumeReport = DataQualityValidator.validateSeries(noVolume.candleReader(), Timeframe.H1)
        val listNoVolume = DataQualityValidator.validateSeries(noVolume.candles(), Timeframe.H1)
        assertEquals(listNoVolume, noVolumeReport)
    }

    @Test
    fun recordTableReaderSkipsRowsWithoutOpenPriceLikeCandles() {
        val hour = 3_600_000L
        val table = RecordTable.of(
            listOf(
                DatasetRecord(start + hour, 1.0, 1.2, 0.9, 1.1, 5.0),
                DatasetRecord(start, bid = 1.0, ask = 1.1), // event row without OHLC
                DatasetRecord(start + 2 * hour, 1.1, 1.3, 1.0, 1.2, 6.0),
            ),
        )
        val reader = table.candleReader()
        assertEquals(2, reader.size)
        assertEquals(table.candles().map { it.openTimeEpochMs }, (0 until reader.size).map { reader.timestampAt(it) })
        val report = DataQualityValidator.validateSeries(reader, Timeframe.H1)
        assertEquals(DataQualityValidator.validateSeries(table.candles(), Timeframe.H1), report)
    }

    @Test
    fun recordTableSameValuesMatchesDatasetRecordEquality() {
        val a = DatasetRecord(start, 1.0, 1.2, 0.9, 1.1, 5.0, side = "BUY")
        val identical = a.copy()
        val differentSide = a.copy(side = "SELL")
        val differentValue = a.copy(close = 1.15)
        val table = RecordTable.of(listOf(a, identical, differentSide, differentValue))
        assertTrue(table.sameValues(0, 1))
        assertFalse(table.sameValues(0, 2))
        assertFalse(table.sameValues(0, 3))
        assertEquals(table[0] == table[1], table.sameValues(0, 1))
        assertEquals(table[0] == table[2], table.sameValues(0, 2))
        assertEquals(table[0] == table[3], table.sameValues(0, 3))
    }
}
