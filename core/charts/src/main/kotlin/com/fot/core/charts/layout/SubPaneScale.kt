package com.fot.core.charts.layout

/** The values at the lower and the upper edge of a pane below the prices. */
class SubPaneScale(val low: Double, val high: Double) {
    /** Where [value] stands in a pane that begins at [top]. */
    fun y(value: Double, top: Float, height: Float): Float = top + height * ((high - value) / (high - low)).toFloat()

    companion object {
        private const val ROOM = 0.12

        /** One scale for all [lines] of a pane, so that two lines cross on the screen where their values cross. Null when no line has a value in view. */
        fun of(lines: List<List<Double?>>, visible: IntRange): SubPaneScale? {
            var low = Double.POSITIVE_INFINITY
            var high = Double.NEGATIVE_INFINITY
            for (line in lines) for (i in visible) line.getOrNull(i)?.let { low = minOf(low, it); high = maxOf(high, it) }
            if (low > high) return null
            if (high <= low) { low -= 1.0; high += 1.0 }
            val room = (high - low) * ROOM
            return SubPaneScale(low - room, high + room)
        }
    }
}
