package com.fot.core.charts

import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe

/**
 * Renderer-neutral chart contracts (P1 D06, D13-05 UNDECIDED).
 * Nothing in this module imports a chart library. Candidate renderers live only in the spike module.
 */
enum class ChartCapabilityState(val label: String) {
    PREVIEW_ONLY("Preview only · renderer undecided"),
    NOT_CONFIGURED("Not configured"),
    BLOCKED_BY_DECISION("Blocked by open decision"),
    UNAVAILABLE("Unavailable"),
}

data class ChartSeries(
    val instrumentId: InstrumentId,
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val sourceLabel: String,
    val asOfEpochMs: Long,
    val isSynthetic: Boolean = true,
)

enum class OverlayKind { ENTRY, STOP_LOSS, TAKE_PROFIT, SIGNAL, SESSION }

/** Renderer-neutral price overlay. Persist this, not renderer objects. */
data class ChartOverlay(
    val id: String,
    val label: String,
    val price: Double,
    val kind: OverlayKind,
)

data class ChartDrawing(
    val id: String,
    val label: String,
    val kind: String,
    val anchorTimeMs: Long,
    val price: Double,
    val locked: Boolean = false,
    /** V5 C03: optional research link; the persisted form is [com.fot.core.charts.drawing.DrawingObject.evidenceRef]. */
    val evidenceRef: com.fot.core.charts.drawing.EvidenceRef? = null,
)

data class ChartViewport(
    val firstVisibleIndex: Int,
    val visibleCount: Int,
) {
    fun clamp(total: Int): ChartViewport {
        if (total <= 0) return ChartViewport(0, 0)
        val count = visibleCount.coerceIn(1, total)
        val first = firstVisibleIndex.coerceIn(0, total - count)
        return ChartViewport(first, count)
    }

    fun visibleRange(total: Int): IntRange {
        val c = clamp(total)
        return if (c.visibleCount == 0) IntRange.EMPTY else c.firstVisibleIndex until (c.firstVisibleIndex + c.visibleCount)
    }
}

data class ChartCapability(
    val id: String,
    val title: String,
    val state: ChartCapabilityState,
    val note: String,
)

/**
 * Port for a future chart renderer (Phase 4+). It has no dependency on any chart SDK.
 * A renderer is selected only after the D13-05 decision is approved.
 */
interface ChartRendererPort {
    val rendererId: String
    val decisionReference: String
    fun supports(capabilityId: String): Boolean
}

object ChartCapabilities {
    /**
     * Phase 2 preview scope. P1 lists 36 capabilities (CHT-001..036); the preview canvas
     * exposes only candles + basic overlays. Every other capability stays blocked or not configured.
     */
    fun phase2Preview(): List<ChartCapability> = listOf(
        ChartCapability("CHT-001", "Candlesticks / OHLC", ChartCapabilityState.PREVIEW_ONLY, "Compose preview canvas; not a renderer selection"),
        ChartCapability("CHT-002", "Tick & Bid/Ask", ChartCapabilityState.NOT_CONFIGURED, "No tick feed in Phase 2"),
        ChartCapability("CHT-003", "Multi-Asset Data", ChartCapabilityState.PREVIEW_ONLY, "Synthetic demo instruments only"),
        ChartCapability("CHT-004", "Market Sessions & Calendar", ChartCapabilityState.NOT_CONFIGURED, "Awaiting licensed calendar data (Phase 3)"),
        ChartCapability("CHT-007", "Indicators & Custom Formulas", ChartCapabilityState.BLOCKED_BY_DECISION, "D13-10 UNDECIDED"),
        ChartCapability("CHT-012", "ICT / SMC", ChartCapabilityState.BLOCKED_BY_DECISION, "D13-15/D13-16 definitions blocked"),
        ChartCapability("CHT-026", "Entry / SL / TP", ChartCapabilityState.PREVIEW_ONLY, "Overlay contract only; no order path"),
        ChartCapability("CHT-031", "Multi-Chart Layouts", ChartCapabilityState.BLOCKED_BY_DECISION, "D13-05 / D13-13 UNDECIDED"),
        ChartCapability("CHT-034", "Offline Mode & Sync", ChartCapabilityState.NOT_CONFIGURED, "Local cache foundation only; no sync backend"),
    )
}
