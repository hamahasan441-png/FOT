package com.fot.core.charts.layout

/*
 * V5 C01 label layout engine (pure Kotlin, renderer-neutral). Places chart labels by priority so no
 * two placed labels intersect; lower-priority labels are dropped (and stay reachable through the
 * inspector), never drawn on top of another.
 */

/** Label kinds in the C01 priority order (lower ordinal = more important). */
enum class LabelKind {
    LAST_PRICE,
    CROSSHAIR,
    POSITION_RISK,
    POC,
    VALUE_AREA,
    HVN_LVN,
    SESSION_LEVEL,
    STRUCTURE,
    OTHER,
}

/** Axis-aligned box in pixels (top-left origin). */
data class LabelBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun intersects(o: LabelBox, gap: Float = 0f): Boolean =
        left < o.right + gap && o.left < right + gap && top < o.bottom + gap && o.top < bottom + gap
}

/**
 * A label to place. [anchorX]/[anchorY] is where the label wants its left edge / vertical centre.
 * [priority] breaks ties inside a [kind] (higher first); [canShiftY] lets the engine move the label
 * up or down (by at most [maxShiftPx]) before dropping it, as for price-axis tags.
 */
data class LabelCandidate(
    val id: String,
    val text: String,
    val widthPx: Float,
    val heightPx: Float,
    val anchorX: Float,
    val anchorY: Float,
    val kind: LabelKind = LabelKind.OTHER,
    val priority: Int = 0,
    val canShiftY: Boolean = false,
    val maxShiftPx: Float = 0f,
)

data class PlacedLabel(val candidate: LabelCandidate, val box: LabelBox) {
    val id: String get() = candidate.id
    /** Baseline-free vertical centre of the placed box. */
    val centerY: Float get() = (box.top + box.bottom) / 2f
}

data class LabelPlacement(val placed: List<PlacedLabel>, val dropped: List<String>)

object LabelLayout {
    /**
     * Places [candidates] inside [bounds] in priority order (kind, then [LabelCandidate.priority]
     * descending, then input order). A label is placed at its anchor if it fits; otherwise, when
     * [LabelCandidate.canShiftY], at the nearest free vertical slot within its shift limit;
     * otherwise it is dropped. Labels wider or taller than [bounds] are dropped. Deterministic.
     */
    fun place(candidates: List<LabelCandidate>, bounds: LabelBox, minGapPx: Float = 2f): LabelPlacement {
        val order = candidates.indices.sortedWith(
            compareBy<Int> { candidates[it].kind.ordinal }
                .thenByDescending { candidates[it].priority }
                .thenBy { it },
        )
        val placed = ArrayList<PlacedLabel>(candidates.size)
        val dropped = ArrayList<String>()
        for (i in order) {
            val c = candidates[i]
            if (c.widthPx <= 0f || c.heightPx <= 0f || c.widthPx > bounds.width || c.heightPx > bounds.height) {
                dropped.add(c.id)
                continue
            }
            val left = c.anchorX.coerceIn(bounds.left, bounds.right - c.widthPx)
            val wantTop = (c.anchorY - c.heightPx / 2f).coerceIn(bounds.top, bounds.bottom - c.heightPx)
            val box = findSlot(left, wantTop, c, bounds, placed, minGapPx)
            if (box == null) dropped.add(c.id) else placed.add(PlacedLabel(c, box))
        }
        return LabelPlacement(placed, dropped)
    }

    private fun findSlot(left: Float, wantTop: Float, c: LabelCandidate, bounds: LabelBox, placed: List<PlacedLabel>, gap: Float): LabelBox? {
        val first = LabelBox(left, wantTop, left + c.widthPx, wantTop + c.heightPx)
        if (placed.none { it.box.intersects(first, gap) }) return first
        if (!c.canShiftY || c.maxShiftPx <= 0f) return null
        // Candidate tops: just above or just below each blocking label in this column.
        val tops = ArrayList<Float>()
        for (p in placed) {
            if (p.box.left >= left + c.widthPx + gap || left >= p.box.right + gap) continue
            tops.add(p.box.top - gap - c.heightPx)
            tops.add(p.box.bottom + gap)
        }
        var best: LabelBox? = null
        var bestShift = Float.MAX_VALUE
        for (t in tops) {
            val shift = kotlin.math.abs(t - wantTop)
            if (shift > c.maxShiftPx || shift >= bestShift) continue
            if (t < bounds.top || t + c.heightPx > bounds.bottom) continue
            val box = LabelBox(left, t, left + c.widthPx, t + c.heightPx)
            if (placed.none { it.box.intersects(box, gap) }) {
                best = box
                bestShift = shift
            }
        }
        return best
    }
}
