package com.fot.core.p23

import com.fot.core.charts.legend.ChartLegend
import com.fot.core.charts.legend.LayerQuality
import com.fot.core.charts.legend.LayerStroke
import com.fot.core.charts.orderflow.FlowPaneLayout
import com.fot.core.charts.orderflow.OrderFlowAnalytics
import com.fot.core.charts.orderflow.OrderFlowCapabilities
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalChartLayer
import com.fot.core.p23.quant.InstitutionalChartLayerBuilder
import com.fot.core.p23.quant.InstitutionalChartLegend
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.InstitutionalReplayEngine
import com.fot.core.p23.quant.InstitutionalTemplates
import com.fot.core.p23.quant.LayerQualityDerivation
import com.fot.core.p23.quant.OrderFlowSnapshotAdapter
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.VolumeDistributionMethod
import com.fot.core.p23.quant.replay.ReplayLayerQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** V5 C02: order-flow visual semantics (render model, quality states, legend, A/B strokes). */
class OrderFlowVisualSemanticsTest {

    private fun dataset(market: QuantMarketType = QuantMarketType.FOREX, count: Int = 240): InstitutionalReplayDataset {
        val series = P23TestFixtures.syntheticSeries(symbol = if (market == QuantMarketType.CRYPTO) "BTCUSD" else "EURUSD", timeframe = Timeframe.H1, count = count)
        val tick = if (market == QuantMarketType.CRYPTO) BigDecimal("0.5") else BigDecimal("0.00001")
        val profile = ProfileConfig(distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        return InstitutionalReplayDataset(
            series = series, symbol = if (market == QuantMarketType.CRYPTO) "BTCUSD" else "EURUSD", marketType = market, quantTimeframe = QuantTimeframe.H1,
            tickSize = tick, sessionDefinition = if (market == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON,
            profileConfig = profile,
            adaptiveConfig = AdaptiveProfileConfig(profile = profile, priorSessionsCount = 3, compositeSessionCount = 3, minBarsPerCandidate = 2),
            footprintSettings = FootprintSettingsLibrary.forMarket(market, tick),
        )
    }

    private fun allOn(market: QuantMarketType) = InstitutionalTemplates.defaultOverlays(market).map { it.copy(enabled = true) }

    private fun build(ds: InstitutionalReplayDataset, step: ReplayStepReport?, overlays: List<com.fot.core.p23.quant.InstitutionalOverlayStyle> = allOn(ds.marketType), synthetic: Boolean = ds.isSynthetic, volumes: List<Double>? = null): InstitutionalChartLayer {
        val bars = ds.quantBars
        return InstitutionalChartLayerBuilder.build(
            overlays = overlays,
            barTimesMs = bars.map { it.openTimeMs },
            closePrices = bars.map { it.close.toDouble() },
            barVolumes = volumes ?: bars.map { it.volume.toDouble() },
            barHighs = bars.map { it.high.toDouble() },
            barLows = bars.map { it.low.toDouble() },
            step = step,
            syntheticInput = synthetic,
        )
    }

    private fun lastStep(ds: InstitutionalReplayDataset): ReplayStepReport = InstitutionalReplayEngine.replayStep(ds, ds.series.candles.lastIndex)

    /** Strips synthetic provenance and approximation flags: the shape a genuine trade-data step has. */
    private fun genuineShaped(step: ReplayStepReport): ReplayStepReport = step.copy(
        footprint = step.footprint?.let { fp -> fp.copy(approximationUsed = false, bars = fp.bars.map { it.copy(approximation = false, provenance = emptyList()) }) },
        profileA = step.profileA?.copy(approximation = false, provenance = emptyList()),
        profileB = step.profileB?.copy(approximation = false, provenance = emptyList()),
        bigTrade = step.bigTrade?.copy(proxyUsed = false, isTrueTradeData = true, provenance = emptyList()),
    )

    @Test
    fun syntheticFxFootprintIsApproximatedWithGlyphReasonInEveryCell() {
        val ds = dataset()
        assertTrue(ds.isSynthetic)
        val layer = build(ds, lastStep(ds))
        val fp = layer.quality("footprint")
        assertEquals(LayerQuality.APPROXIMATED, fp.quality)
        assertEquals(ChartLegend.REASON_APPROX_NO_AGGRESSOR, fp.reason)
        assertEquals(ChartLegend.APPROX_GLYPH, fp.glyph)
        assertTrue(layer.footprints.isNotEmpty())
        assertTrue("every synthetic FX footprint cell is approximated", layer.footprints.all { it.approximation })
        val legendRow = layer.legend().single { it.key == "footprint" }
        assertEquals("Approximated from quotes: no aggressor side", legendRow.reason)
    }

    @Test
    fun noSyntheticOrApproximatedInputProducesGenuine() {
        for (market in QuantMarketType.entries) {
            val ds = dataset(market)
            for (index in listOf(60, 120, ds.series.candles.lastIndex)) {
                val step = InstitutionalReplayEngine.replayStep(ds, index)
                // 1. Synthetic dataset, as replayed.
                build(ds, step).qualities.forEach { (id, s) -> assertFalse("$market/$index $id is GENUINE on synthetic input", s.quality == LayerQuality.GENUINE) }
                // 2. Genuine-shaped engine flags but a synthetic dataset: still never GENUINE.
                build(ds, genuineShaped(step), synthetic = true).qualities.forEach { (id, s) -> assertFalse("$id GENUINE with synthetic flag", s.quality == LayerQuality.GENUINE) }
                // 3. Approximated engine output on a non-synthetic dataset: approximated layers stay APPROXIMATED.
                val approx = build(ds, step, synthetic = false)
                if (step.footprint?.approximationUsed == true) assertEquals(LayerQuality.APPROXIMATED, approx.quality("footprint").quality)
                if (step.profileA?.approximation == true) assertEquals(LayerQuality.APPROXIMATED, approx.quality("dual_hvn:A").quality)
                if (step.bigTrade?.proxyUsed == true) assertEquals(LayerQuality.APPROXIMATED, approx.quality("big_trade").quality)
                assertEquals(LayerQuality.APPROXIMATED, approx.quality("cvd_vwap").quality)
            }
        }
    }

    @Test
    fun genuineStateIsReachableOnlyFromGenuineFlags() {
        val ds = dataset(QuantMarketType.CRYPTO)
        val step = genuineShaped(lastStep(ds))
        assertFalse(LayerQualityDerivation.provenanceSynthetic(step))
        val layer = build(ds, step, synthetic = false)
        assertEquals(LayerQuality.GENUINE, layer.quality("footprint").quality)
        assertEquals(LayerQuality.GENUINE, layer.quality("dual_hvn:A").quality)
        assertEquals(LayerQuality.GENUINE, layer.quality("big_trade").quality)
        // The same step flagged synthetic is capped.
        val capped = build(ds, step, synthetic = true)
        assertEquals(LayerQuality.APPROXIMATED, capped.quality("footprint").quality)
        assertTrue(capped.quality("footprint").reason.startsWith(ChartLegend.REASON_SYNTHETIC))
    }

    @Test
    fun profileAAndBUseDifferentStrokesSoTheyReadApartInGrayscale() {
        val ds = dataset()
        val layer = build(ds, lastStep(ds))
        val a = layer.levels.filter { it.profileTag == "A" }
        val b = layer.levels.filter { it.profileTag == "B" }
        assertTrue(a.isNotEmpty() && b.isNotEmpty())
        assertTrue(a.all { it.stroke == LayerStroke.SOLID })
        assertTrue(b.all { it.stroke == LayerStroke.DASHED })
        val legend = layer.legend()
        val rowA = legend.single { it.key == "dual_hvn:A" }
        val rowB = legend.single { it.key == "dual_hvn:B" }
        assertTrue("legend swatches differ in stroke, not only colour", rowA.stroke != rowB.stroke)
    }

    @Test
    fun legendFollowsOverlayToggles() {
        val ds = dataset()
        val step = lastStep(ds)
        val on = build(ds, step)
        val ids = on.legend().map { it.layerId }.toSet()
        assertEquals(InstitutionalChartLegend.layerIds.toSet(), ids)
        on.legend().forEach { entry -> assertTrue("${entry.key} has a reason", entry.reason.isNotBlank()) }
        val offFootprint = build(ds, step, overlays = allOn(ds.marketType).map { if (it.layerId == "footprint") it.copy(enabled = false) else it })
        assertTrue(offFootprint.legend().none { it.layerId == "footprint" })
        val noPanes = build(ds, step, overlays = allOn(ds.marketType).map { if (it.layerId == FlowPaneLayout.DELTA || it.layerId == FlowPaneLayout.CVD) it.copy(enabled = false) else it })
        assertTrue(noPanes.flowPanes().isEmpty())
        assertEquals(listOf(FlowPaneLayout.DELTA, FlowPaneLayout.CVD), on.flowPanes())
    }

    @Test
    fun inferredLayersShowDottedInTheLegend() {
        val ds = dataset(QuantMarketType.CRYPTO)
        val layer = build(ds, lastStep(ds), synthetic = false)
        layer.legend().filter { it.quality == LayerQuality.INFERRED }.forEach { assertEquals(LayerStroke.DOTTED, it.stroke) }
        layer.legend().filter { it.quality == LayerQuality.APPROXIMATED }.forEach { assertEquals(com.fot.core.charts.legend.LegendSwatchRole.APPROXIMATION, it.swatch) }
    }

    @Test
    fun deltaAndCvdComeFromTheSameBarsAndUnavailableHidesThem() {
        val ds = dataset(QuantMarketType.CRYPTO)
        val step = lastStep(ds)
        val layer = build(ds, step)
        assertEquals(layer.cvd.map { it.barIndex }, layer.delta.map { it.barIndex })
        val flow = step.orderFlow
        if (flow == null || flow.cvd.points.isEmpty() || flow.classification == com.fot.core.p23.quant.SideClassificationLabel.UNAVAILABLE) {
            assertEquals(LayerQuality.UNAVAILABLE, layer.quality(FlowPaneLayout.CVD).quality)
            assertFalse(layer.isDrawn(FlowPaneLayout.CVD))
            assertTrue(layer.legend().any { it.layerId == FlowPaneLayout.CVD })
        }
    }

    @Test
    fun noVolumeMakesProfileAndFootprintUnavailableNotZero() {
        val ds = dataset()
        val layer = build(ds, lastStep(ds), volumes = ds.quantBars.map { 0.0 })
        for (id in listOf("footprint", "dual_hvn", "poc_value", "cvd_vwap")) {
            assertEquals(id, LayerQuality.UNAVAILABLE, layer.quality(id).quality)
            assertEquals(InstitutionalChartLegend.REASON_NO_VOLUME, layer.quality(id).reason)
            assertFalse(layer.isDrawn(id))
        }
        assertTrue(layer.levels.none { it.layerId == "poc_value" || it.layerId == "dual_hvn" })
        assertTrue(layer.footprints.isEmpty())
        assertTrue(layer.vwap.isEmpty())
        // Legend entries survive: the user is told why.
        assertTrue(layer.legend().any { it.layerId == "footprint" && it.quality == LayerQuality.UNAVAILABLE })
    }

    @Test
    fun missingEngineResultKeepsEveryLegendEntryAsUnavailable() {
        val ds = dataset()
        val layer = build(ds, step = null)
        val legend = layer.legend()
        assertEquals(InstitutionalChartLegend.layerIds.toSet(), legend.map { it.layerId }.toSet())
        assertTrue(legend.all { it.quality == LayerQuality.UNAVAILABLE && it.reason == InstitutionalChartLegend.REASON_NO_RESULT })
        // A layer with no book data is hidden with a reason.
        val withStep = build(ds, lastStep(ds))
        assertEquals(LayerQuality.UNAVAILABLE, withStep.quality("liquidity_heatmap").quality)
        assertTrue(withStep.heatBands.isEmpty())
    }

    @Test
    fun orderFlowSnapshotAdapterMatchesTheSnapshotPath() {
        val candles = P23TestFixtures.syntheticSeries(symbol = "EURUSD", timeframe = Timeframe.H1, count = 200).candles
        val snapshot = OrderFlowAnalytics.analyze(candles)
        val overlays = allOn(QuantMarketType.FOREX)
        val layer = OrderFlowSnapshotAdapter.toLayer(snapshot, overlays)
        assertNotNull(snapshot.profile)
        val profile = snapshot.profile!!
        fun level(kind: String) = layer.levels.single { it.kind == kind }.price.toDouble()
        assertEquals(profile.pointOfControl!!, level("POC"), 0.0)
        assertEquals(profile.valueAreaHigh!!, level("VAH"), 0.0)
        assertEquals(profile.valueAreaLow!!, level("VAL"), 0.0)
        assertEquals(snapshot.vwap.mapIndexedNotNull { i, v -> v?.let { i to it } }, layer.vwap.map { it.barIndex to it.value })
        // The snapshot path has no footprint cells or markers; neither does the adapted layer.
        assertTrue(layer.footprints.isEmpty())
        assertTrue(layer.markers.isEmpty())
        // Quality states come from the capability, never guessed.
        for ((capId, layerId) in OrderFlowSnapshotAdapter.CAPABILITY_TO_LAYER) {
            val cap = snapshot.capabilities.single { it.id == capId }
            assertEquals(layerId, ChartLegend.fromCapability(cap), layer.quality(layerId))
        }
        assertEquals(LayerQuality.UNAVAILABLE, layer.quality(OrderFlowCapabilities.FOOTPRINT).quality)
        assertEquals(LayerQuality.UNAVAILABLE, layer.quality(FlowPaneLayout.CVD).quality)
        // Synthetic flag: nothing genuine, profile/VWAP approximated.
        val synthetic = OrderFlowSnapshotAdapter.toLayer(snapshot, overlays, syntheticInput = true)
        assertTrue(synthetic.qualities.values.none { it.quality == LayerQuality.GENUINE })
        assertEquals(LayerQuality.APPROXIMATED, synthetic.quality("poc_value").quality)
    }

    @Test
    fun replayGateQualitiesMapOneToOne() {
        assertEquals(LayerQuality.entries.map { it.name }, ReplayLayerQuality.entries.map { it.name })
        ReplayLayerQuality.entries.forEach { q ->
            assertEquals(q.name, LayerQualityDerivation.fromReplay(q, "r").quality.name)
        }
    }
}
