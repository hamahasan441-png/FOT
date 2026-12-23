package com.fot.core.p23.quant

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.legend.LayerQuality
import com.fot.core.charts.orderflow.FlowPaneLayout
import com.fot.core.indicators.factor.FactorField
import com.fot.core.marketdata.VolumeSemantics as FeedVolume
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.quant.factor.FormulaOrigin
import com.fot.core.p23.quant.factor.FormulaSearch
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.level.LevelFeature
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelStudyOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.math.BigDecimal
import java.util.Random
import kotlin.math.abs

/** The buy volume that an exchange states reaches the studies, the order flow engine and the chart, and is never estimated. */
class BuyVolumeTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Test prices. Buyers of one bar push the next bar by [push] of their share; 0 means that the buy volume says nothing. */
    private fun series(seed: Long, bars: Int, push: Double, timeframe: Timeframe = Timeframe.M5): MarketSeries {
        val random = Random(seed)
        var price = 1_000.0
        var before = 0.0
        return MarketSeries("BTCUSDT", timeframe, List(bars) { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.3 * random.nextGaussian() + push * before / 12; high = maxOf(high, price); low = minOf(low, price) }
            before = 2 * random.nextDouble() - 1
            val volume = 100.0 + 50 * random.nextDouble()
            Candle(1_599_955_200_000L + i * timeframe.minutes * 60_000L, open, high, low, price, volume, volume * (high + low) / 2, volume * (1 + before) / 2)
        }, isSynthetic = false, volumeAvailable = true, volumeSemantics = FeedVolume.CENTRALIZED_EXCHANGE.label)
    }

    private fun MarketSeries.withoutDetail() = copy(candles = candles.map { it.copy(tradedValue = null, boughtVolume = null) })

    @Test fun aSearchFindsWhatBuyersDoToTheNextBarOnlyWithTheirVolume() {
        val s = series(1, 12_000, push = 1.0)
        val study = TimingStudy.of(s, tradedVolume = true)!!
        val found = FormulaSearch(study, seed = 1).run(budget = 120)
        val best = found.held.first()
        assertTrue(best.result.expression.text, FactorField.BOUGHT in best.result.expression.fields)
        assertTrue(found.found.any { it.origin == FormulaOrigin.ORDER_FLOW })
        val plain = TimingStudy.of(s.withoutDetail(), tradedVolume = true)!!
        assertFalse(FactorField.BOUGHT in plain.fields)
        val without = FormulaSearch(plain, seed = 1).run(budget = 120)
        assertTrue(without.found.none { FactorField.BOUGHT in it.result.expression.fields || it.origin == FormulaOrigin.ORDER_FLOW })
        assertTrue("prices alone do not show it", without.held.all { abs(it.result.later.mean) < abs(best.result.later.mean) / 2 })
    }

    @Test fun buyersAtALevelAreAReasonOfTheStudy() {
        val s = series(2, 25_000, push = 3.0)
        val done = (LevelStudy.run(s, ExecutionCosts(), exchangeVolume = true) as LevelStudyOutcome.Done).result
        val buyers = done.features.first { it.feature == LevelFeature.BUYERS }
        assertTrue("$buyers", buyers.score.holds && buyers.score.selection.mean > 0)
        assertTrue(LevelFeature.BUYERS_BEFORE in done.modelFeatures)
        val without = (LevelStudy.run(s.withoutDetail(), ExecutionCosts(), exchangeVolume = true) as LevelStudyOutcome.Done).result
        assertEquals(LevelFeature.entries - LevelFeature.BUYERS - LevelFeature.BUYERS_BEFORE, without.modelFeatures)
        assertEquals("a level is visited whatever the volume says", without.tests.size, done.tests.size)
        val noise = (LevelStudy.run(series(3, 25_000, push = 0.0), ExecutionCosts(), exchangeVolume = true) as LevelStudyOutcome.Done).result
        assertTrue(noise.held.none { it.feature == LevelFeature.BUYERS || it.feature == LevelFeature.BUYERS_BEFORE })
    }

    @Test fun anImportedDatasetKeepsTheDetailOfEveryBar() {
        val catalog = FileDatasetCatalog(tmp.root)
        val bars = series(4, 300, push = 0.0).candles
        val csv = "timestamp,open,high,low,close,volume,turnover,taker_buy_volume\n" + bars.withIndex().joinToString("\n") { (i, c) ->
            "${c.openTimeEpochMs},${c.open},${c.high},${c.low},${c.close},${c.volume},${if (i == 7) "" else c.tradedValue},${if (i == 9) "" else c.boughtVolume}"
        }
        val manifest = (CsvDatasetImporter(catalog).import(csv.byteInputStream(), CsvImportRequest(instrument = "BTCUSDT", assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5, volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.SPOT)) as ImportResult.Success).manifest
        val expected = bars.mapIndexed { i, c -> if (i == 7) c.copy(tradedValue = null) else if (i == 9) c.copy(boughtVolume = null) else c }
        assertEquals(expected, catalog.candles(manifest.datasetId))
        assertEquals(expected, catalog.records(manifest.datasetId)!!.candles())
        assertEquals(expected.subList(5, 20), (CatalogSeriesProvider(catalog).loadRange(manifest.datasetId, bars[5].openTimeEpochMs, bars[19].openTimeEpochMs) as CatalogLoad.Found).series.candles)
    }

    private fun dataset(s: MarketSeries): InstitutionalReplayDataset {
        val tick = BigDecimal("0.5")
        val profile = ProfileConfig(distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        return InstitutionalReplayDataset(series = s, symbol = s.symbol, marketType = QuantMarketType.CRYPTO, quantTimeframe = QuantTimeframe.H1, tickSize = tick,
            sessionDefinition = SessionCalendar.CRYPTO_UTC_24H, profileConfig = profile,
            adaptiveConfig = AdaptiveProfileConfig(profile = profile, priorSessionsCount = 3, compositeSessionCount = 3, minBarsPerCandidate = 2),
            footprintSettings = FootprintSettingsLibrary.forMarket(QuantMarketType.CRYPTO, tick))
    }

    private fun layer(ds: InstitutionalReplayDataset, step: ReplayStepReport) = InstitutionalChartLayerBuilder.build(
        overlays = InstitutionalTemplates.defaultOverlays(ds.marketType).map { it.copy(enabled = true) }, barTimesMs = ds.quantBars.map { it.openTimeMs },
        closePrices = ds.quantBars.map { it.close.toDouble() }, barVolumes = ds.quantBars.map { it.volume.toDouble() }, step = step, syntheticInput = ds.isSynthetic)

    @Test fun theOrderFlowEngineAddsUpTheStatedVolumeOfTheDay() {
        val ds = dataset(series(5, 60, push = 0.0, timeframe = Timeframe.H1))
        val at = 50
        val step = InstitutionalReplayEngine.replayStep(ds, at)
        val flow = step.orderFlow!!
        assertEquals(SideClassificationLabel.PROVIDER_VERIFIED, flow.classification)
        assertFalse(flow.isProxy)
        val day = ds.series.candles[at].openTimeEpochMs / 86_400_000L
        val today = ds.series.candles.take(at + 1).filter { it.openTimeEpochMs / 86_400_000L == day }.sumOf { it.volumeDelta!! }
        assertEquals(today, flow.cvd.sessionDelta.toDouble(), 1e-6)
        assertEquals(ds.series.candles.take(at + 1).sumOf { it.volumeDelta!! }, flow.aggression.netDelta.toDouble(), 1e-6)
        // The volume at each price is still an approximation, and nothing claims otherwise.
        assertTrue(step.footprint!!.approximationUsed && !step.footprint.isTrueFootprint && "imbalance" in step.footprint.unavailableFields)
        val layer = layer(ds, step)
        assertEquals(LayerQuality.GENUINE, layer.quality(FlowPaneLayout.CVD).quality)
        assertEquals(LayerQuality.APPROXIMATED, layer.quality("footprint").quality)
        assertEquals(ds.series.candles[at].volumeDelta!!, layer.delta.last().value, 1e-9)
    }

    @Test fun oneBarWithoutTheStatementLeavesTheFlowUnknown() {
        val s = series(5, 60, push = 0.0, timeframe = Timeframe.H1)
        for (bars in listOf(s.withoutDetail(), s.copy(candles = s.candles.mapIndexed { i, c -> if (i == 30) c.copy(boughtVolume = null) else c }))) {
            val ds = dataset(bars)
            val step = InstitutionalReplayEngine.replayStep(ds, 50)
            assertEquals(SideClassificationLabel.UNAVAILABLE, step.orderFlow!!.classification)
            assertTrue(layer(ds, step).cvd.isEmpty())
        }
        val synthetic = dataset(s.copy(isSynthetic = true))
        assertTrue(layer(synthetic, InstitutionalReplayEngine.replayStep(synthetic, 50)).quality(FlowPaneLayout.CVD).quality != LayerQuality.GENUINE)
        assertNotNull(InstitutionalReplayEngine.replayStep(synthetic, 50).orderFlow)
    }
}
