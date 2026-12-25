package com.fot.core.indicators

/** When a bar began. A rule reads it to trade in some hours only. */
internal object SessionClockIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "session_clock", name = "Time of Day", category = IndicatorCategory.STATISTICAL,
        description = "The hour (0-23) and the weekday (1 Monday to 7 Sunday) at which the bar began, in UTC. It does not follow summer time.",
        params = emptyList(),
        outputs = listOf(outSpec("hour", "Hour", IndicatorPane.SEPARATE_PANE), outSpec("weekday", "Weekday", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 0,
        missingDataBehavior = "Every bar has a time, so no value is missing.",
    )

    override fun calculate(input: IndicatorInput): IndicatorResult {
        val hour = DoubleArray(input.candles.size) { Math.floorMod(input.candles[it].openTimeEpochMs, DAY_MS).toDouble().let { ms -> Math.floor(ms / HOUR_MS) } }
        // The first day of the epoch was a Thursday.
        val weekday = DoubleArray(input.candles.size) { Math.floorMod(Math.floorDiv(input.candles[it].openTimeEpochMs, DAY_MS) + 3, 7L) + 1.0 }
        return rawResult(metadata, metadata.sanitizedParams(input.params), input.candles.size, listOf("hour" to hour, "weekday" to weekday))
    }

    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 24 * HOUR_MS
}
