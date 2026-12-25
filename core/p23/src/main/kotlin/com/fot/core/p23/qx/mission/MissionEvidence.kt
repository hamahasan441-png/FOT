package com.fot.core.p23.qx.mission

import com.fot.core.charts.drawing.DrawingObject
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** One finding of a mission, as the chart shows it. It is made from the development data only, so it says nothing about the untouched bars. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MissionEvidence(
    val title: String,
    val text: String,
    val drawings: List<DrawingObject> = emptyList(),
    /** A formula that the chart draws as a line, or empty. */
    val formula: String = "",
    /** The name under which FOT keeps the formula, or empty. */
    val indicator: String = "",
    /** The form of a shape without prices, oldest bar first, or empty. */
    val shape: List<Double> = emptyList(),
    /** Rank correlation of [formula] with the next move on the first and on the later part of the development bars. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val first: Double? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val later: Double? = null,
) {
    val fromMs: Long? get() = drawings.minOfOrNull(::begin)
    val untilMs: Long? get() = drawings.maxOfOrNull { it.seenUntilMs }

    /** The time of the newest drawing, and of the earlier ones that lie at most [spanMs] before its end. Null without drawings. */
    fun period(spanMs: Long): LongRange? {
        val last = drawings.maxByOrNull { it.seenUntilMs } ?: return null
        return minOf(begin(last), drawings.map(::begin).filter { it >= last.seenUntilMs - spanMs }.minOrNull() ?: Long.MAX_VALUE)..last.seenUntilMs
    }

    private fun begin(d: DrawingObject): Long = d.anchors.minOf { it.timeMs }
}
