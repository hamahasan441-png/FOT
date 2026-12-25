package com.fot.core.autonomous.live

import com.fot.core.common.noted
import kotlinx.serialization.Serializable

/** The logical part of the one Master AI that did a piece of work. A role is a label of real work, not a separate model. */
@Serializable
enum class ResearchRole(val label: String) {
    MASTER_AI("Master AI"),
    STRUCTURE("Structure"),
    LEVELS("Levels"),
    LIQUIDITY("Liquidity"),
    PATTERNS("Patterns"),
    MATH("Formulas"),
    RISK("Risk"),
    VALIDATION("Validation"),
}

/**
 * A place on a chart that a line of evidence rests on: the bar and the price that an engine calculated. The answer that
 * uses it can lead there, also after a restart. Nothing of it goes to an AI provider.
 */
@Serializable
data class FoundPlace(
    val market: LiveMarket,
    val role: ResearchRole,
    val text: String,
    val timeMs: Long,
    val price: Double,
    /** The end of the last bar that was read for it. A chart that stands before this time must not show it. */
    val seenUntilMs: Long,
    /** The drawing that it belongs to, or empty. */
    val drawing: String = "",
)

/** What an engine did. A [flow] event comes in large numbers and may be left out of the view; every other one is kept. */
@Serializable
enum class ResearchEventKind(val flow: Boolean = false) {
    RESEARCH_STARTED, RESEARCH_WAITING, RESEARCH_COMPLETED,
    STAGE_STARTED, STAGE_COMPLETED,
    DATASET_REQUESTED, DATASET_VALIDATED,
    CHART_OPENED, INSTRUMENT_CHANGED, TIMEFRAME_CHANGED,
    SCAN_STARTED, PATTERN_DETECTED, FORMULA_CREATED, HYPOTHESIS_CREATED,
    INDICATOR_ADDED, DRAWING_CREATED, DRAWING_UPDATED,
    /** One strategy of a search. There are hundreds of them, and the search keeps them all. */
    STRATEGY_TRIED(true),
    STRATEGY_GENERATED,
    BACKTEST_STARTED, BARS_TESTED(true), TRADE_OPENED(true), TRADE_CLOSED(true), BACKTEST_COMPLETED,
    FAILURE_DETECTED,
    WALK_FORWARD_WINDOW_STARTED, WALK_FORWARD_WINDOW_FROZEN, WALK_FORWARD_WINDOW_COMPLETED,
    CANDIDATE_REJECTED, CANDIDATE_VALIDATED,
}

@Serializable
data class LiveMarket(val symbol: String, val timeframe: String, val datasetId: String = "", val synthetic: Boolean = false) {
    /** The dataset decides when both sides name one. Without it the instrument and the timeframe must be the same. */
    fun sameAs(other: LiveMarket?): Boolean = other != null && timeframe == other.timeframe && symbol.equals(other.symbol, true) &&
        (datasetId == other.datasetId || datasetId.isEmpty() || other.datasetId.isEmpty())
}

/**
 * One thing that a running engine did, with its place on the chart. It is made from the values of the
 * engine and never from the text of a model. It is no evidence: that stays in the reports and stores.
 */
@Serializable
data class ResearchEvent(
    val seq: Long,
    val runId: String,
    val kind: ResearchEventKind,
    val role: ResearchRole,
    val atMs: Long,
    val market: LiveMarket? = null,
    /** What the event is about: a trade, a drawing, a window or a rule. */
    val subject: String = "",
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val price: Double? = null,
    val toPrice: Double? = null,
    val text: String = "",
    val values: Map<String, Double> = emptyMap(),
    /** Report, dataset or tool call that holds the evidence. */
    val source: String = "",
)

/**
 * Takes the events of the engines and keeps the latest ones for whoever looks. An engine never waits
 * for a reader: a full list drops its oldest entries, and the number of dropped ones is known.
 */
class ResearchEvents(
    private val flowCapacity: Int = 1_500,
    private val milestoneCapacity: Int = 600,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Sees every event that is not a flow event, on the thread of the engine. */
    private val keep: ((ResearchEvent) -> Unit)? = null,
) {
    private val lock = Any()
    private val flow = ArrayDeque<ResearchEvent>()
    private val milestones = ArrayDeque<ResearchEvent>()
    private var next = 1L
    private var droppedFlow = 0L
    private var droppedMilestones = 0L

    /** Number of the newest event. A reader that knows it has nothing to do. */
    @Volatile var latest: Long = 0L
        private set

    fun publish(make: (seq: Long, atMs: Long) -> ResearchEvent): ResearchEvent {
        val at = nowMs()
        val event = synchronized(lock) {
            val e = make(next++, at)
            val list = if (e.kind.flow) flow else milestones
            if (list.size >= if (e.kind.flow) flowCapacity else milestoneCapacity) {
                list.removeFirst()
                if (e.kind.flow) droppedFlow++ else droppedMilestones++
            }
            list.addLast(e)
            latest = e.seq
            e
        }
        // A view must never stop research, so a journal that cannot be written loses its line and nothing else.
        if (!event.kind.flow) runCatching { keep?.invoke(event) }.noted("Journal of the research")
        return event
    }

    /** The events after [seq] that are still here, in their order. */
    fun since(seq: Long): List<ResearchEvent> = synchronized(lock) {
        if (latest <= seq) return emptyList()
        (flow.takeLastWhile { it.seq > seq } + milestones.takeLastWhile { it.seq > seq }).sortedBy { it.seq }
    }

    val dropped: Pair<Long, Long> get() = synchronized(lock) { droppedFlow to droppedMilestones }
}
