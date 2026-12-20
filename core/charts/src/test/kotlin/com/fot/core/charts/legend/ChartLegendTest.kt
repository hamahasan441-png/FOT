package com.fot.core.charts.legend

import com.fot.core.charts.orderflow.OrderFlowAvailability
import com.fot.core.charts.orderflow.OrderFlowCapabilities
import com.fot.core.charts.orderflow.OrderFlowCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartLegendTest {

    @Test
    fun severityOrderIsUnavailableApproximatedInferredGenuine() {
        val g = LayerQualityState.genuine()
        val i = LayerQualityState.inferred("i")
        val a = LayerQualityState.approximated("a")
        val u = LayerQualityState.unavailable("u")
        assertEquals(u, ChartLegend.worstOf(listOf(g, i, a, u)))
        assertEquals(a, ChartLegend.worstOf(listOf(g, a, i)))
        assertEquals(i, ChartLegend.worst(g, i))
        assertEquals(g, ChartLegend.worstOf(listOf(g)))
        assertNull(ChartLegend.worstOf(emptyList()))
    }

    @Test
    fun syntheticCapNeverLeavesGenuineOrInferred() {
        for (q in LayerQuality.entries) {
            val capped = ChartLegend.capForSynthetic(LayerQualityState(q, "r"), synthetic = true)
            assertTrue("$q -> ${capped.quality}", capped.quality.severity >= LayerQuality.APPROXIMATED.severity)
            assertFalse(capped.quality == LayerQuality.GENUINE)
            assertEquals(LayerQualityState(q, "r"), ChartLegend.capForSynthetic(LayerQualityState(q, "r"), synthetic = false))
        }
        assertEquals("r", ChartLegend.capForSynthetic(LayerQualityState.unavailable("r"), true).reason)
    }

    @Test
    fun drawnAndGlyphFollowTheGrammar() {
        assertFalse(LayerQualityState.unavailable("x").drawn)
        assertTrue(LayerQualityState.inferred("x").drawn)
        assertEquals("≈", LayerQualityState.approximated("x").glyph)
        assertNull(LayerQualityState.genuine().glyph)
        assertNull(LayerQualityState.inferred("x").glyph)
    }

    @Test
    fun capabilityMappingUsesAvailabilityAndApproximationFlag() {
        val all = OrderFlowCapabilities.all(hasVolume = true)
        val byId = all.associateBy { it.id }
        assertEquals(LayerQuality.APPROXIMATED, ChartLegend.fromCapability(byId.getValue(OrderFlowCapabilities.POC)).quality)
        assertEquals(LayerQuality.UNAVAILABLE, ChartLegend.fromCapability(byId.getValue(OrderFlowCapabilities.FOOTPRINT)).quality)
        assertEquals(LayerQuality.UNAVAILABLE, ChartLegend.fromCapability(byId.getValue(OrderFlowCapabilities.DELTA)).quality)
        // No OHLCV capability maps to GENUINE: every one is flagged as an approximation.
        assertTrue(all.map(ChartLegend::fromCapability).none { it.quality == LayerQuality.GENUINE })
        // Without volume, everything is UNAVAILABLE and the reason is the capability note.
        OrderFlowCapabilities.all(hasVolume = false).forEach { cap ->
            val state = ChartLegend.fromCapability(cap)
            assertEquals(LayerQuality.UNAVAILABLE, state.quality)
            assertEquals(cap.note, state.reason)
        }
        val notConfigured = OrderFlowCapability("x", "X", OrderFlowAvailability.NOT_CONFIGURED, "no provider")
        assertEquals(LayerQuality.UNAVAILABLE, ChartLegend.fromCapability(notConfigured).quality)
    }
}
