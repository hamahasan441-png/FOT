package com.fot.core.p23.omega.chart

import com.fot.core.p23.desk.DeskSeries
import kotlinx.serialization.Serializable

/** A market that FOT looks at while it is closed. */
@Serializable
data class WatchedMarket(
    val series: DeskSeries,
    /** The end of the last bar that was read. */
    val readUntilMs: Long = 0L,
    /** Why the last look gave nothing, or empty. */
    val problem: String = "",
)

/** What the owner wants to be told by the phone. Everything is off until the owner chooses it. */
@Serializable
data class AlertRules(val missions: Boolean = false, val watched: List<WatchedMarket> = emptyList())
