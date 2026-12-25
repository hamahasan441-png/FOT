package com.fot.core.p23.desk

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.model.Direction
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable

/** What a slot is there for, and how much of its share one trade may lose. */
@Serializable
enum class SlotKind(val label: String, val riskPct: Double) {
    /** A rule that passed its tests. */
    CONTENDER("Contender", 1.0),

    /** A simple known rule to compare with. It trades small, and no result makes it a rule to use. */
    OBSERVER("Observer", 0.1),
}

/** One market and bar length. */
@Serializable
data class DeskSeries(val instrument: Instrument, val timeframe: Timeframe) {
    val stepMs: Long get() = timeframe.minutes * 60_000L
    val label: String get() = "${instrument.symbol} ${timeframe.label}"
}

/** What the owner asks a slot to do. */
data class SlotPlan(
    val kind: SlotKind,
    val name: String,
    val strategy: StrategyDefinition,
    val series: DeskSeries,
    val costs: ExecutionCosts,
    val maxBarsInTrade: Int? = null,
    /** The version of a contender. */
    val versionId: String? = null,
)

/** One of the places of the desk with the strategy that trades there. */
@Serializable
data class DeskSlot(
    val number: Int,
    val id: String,
    val kind: SlotKind,
    val name: String,
    val strategy: StrategyDefinition,
    val series: DeskSeries,
    val costs: ExecutionCosts,
    val maxBarsInTrade: Int? = null,
    val versionId: String? = null,
    val startedAtMs: Long,
    val session: PaperEngineSnapshot,
    /** The engine that traded last. */
    val engineVersion: Int,
    /** True when the open trade or the waiting order began with another engine. */
    val mixed: Boolean = false,
    /** Set when the slot ends as soon as its trade is closed. Says why. */
    val ending: String? = null,
    /** How long after its signal the order of the open trade was made. */
    val entryDelayMs: Long = 0,
    /** The measured spread that the open trade paid, in percent, or null when it paid the assumed one. */
    val entrySpreadPct: Double? = null,
)

/** How it is known what came first in a bar that touched the stop and the target. */
@Serializable
enum class InsideBar { /** The candles of one minute said it. */ MINUTES, /** They did not, so the stop counts. */ WORST_CASE }

/** One finished trade of the desk. [mixed] trades and those that the owner closed say nothing about the rule. */
@Serializable
data class DeskTrade(
    val id: String,
    val slotId: String,
    val kind: SlotKind,
    val versionId: String? = null,
    val strategyId: String,
    val strategyVersion: String,
    val name: String,
    val symbol: String,
    val timeframe: Timeframe,
    val direction: Direction,
    val entryTimeMs: Long,
    val exitTimeMs: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val netPnl: Double,
    val costs: Double,
    val rMultiple: Double,
    val exitReason: String,
    /** The market state at the signal. */
    val regime: String,
    val engineVersion: Int,
    val mixed: Boolean = false,
    val entryDelayMs: Long = 0,
    /** Null when the bar of the exit touched one of both prices only. */
    val insideBar: InsideBar? = null,
    /** The measured spread that the entry paid, in percent, or null when it is the assumed one. */
    val spreadPct: Double? = null,
)

@Serializable
data class DeskState(
    val slots: List<DeskSlot> = emptyList(),
    val account: List<AccountPoint> = emptyList(),
    /** What slots that are gone won and lost. */
    val endedPnl: Double = 0.0,
    val stops: List<DeskStop> = emptyList(),
    val nextId: Int = 1,
    /** The owner lets the desk go on while the app is closed. */
    val continuous: Boolean = false,
    val onlyCharging: Boolean = false,
) {
    val stopped: Boolean get() = stops.lastOrNull()?.let { it.untilMs == null } == true
}

/** What finished trades say about a rule: only those of one engine, begun and ended by the rule itself. */
class DeskEvidence(all: List<DeskTrade>, engineVersion: Int = PaperTradingEngine.ENGINE_VERSION) {
    val trades = all.filter { it.engineVersion == engineVersion && !it.mixed && it.exitReason != PaperTradingEngine.OWNER_EXIT }
    val leftOut = all.size - trades.size
    val rMultiples: List<Double> = trades.map { it.rMultiple }
    val meanR: Double? = rMultiples.takeIf { it.isNotEmpty() }?.average()

    /** Fewer trades than this say nothing about a mean. */
    val enough: Boolean get() = trades.size >= ENOUGH

    companion object { const val ENOUGH = 30 }
}
