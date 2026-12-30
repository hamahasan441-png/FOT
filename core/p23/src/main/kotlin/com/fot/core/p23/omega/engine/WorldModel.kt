package com.fot.core.p23.omega.engine

import com.fot.core.model.Direction

enum class Verdict(val label: String) { BUY("Buy"), SELL("Sell"), WAIT("Wait"), NO_TRADE("No trade") }

data class WorldState(
    val symbol: String, val timeframe: String, val feedId: String, val synthetic: Boolean,
    /** The close of the last finished bar, and the time of the reading. */
    val closedMs: Long, val asOfMs: Long,
    val verdict: Verdict,
    /** Why, the most important first. */
    val reasons: List<String>,
    /** Null for WAIT and NO TRADE. */
    val idea: TradeIdea?,
    /** What would make this reading wrong. */
    val invalidation: String,
    val voices: List<FamilyVoice>, val conflicts: List<String>,
    /** What was not known. */
    val unknown: List<String>,
    val certainty: Certainty,
    /** Tested chances, or null when the engine abstains. */
    val chances: ProbabilityReading?,
    val cross: List<CrossMarket>,
    /** The rules that made it, with the engines that could not speak. */
    val rules: String = WorldModel.VERSION,
    val publicationLagMs: Long = 0L,
) {
    companion object { const val WHAT_IT_IS = "A reading by fixed rules, not a forecast. How such readings ended is counted below." }
}

/**
 * Puts all evidence into one state by rules that anyone can check:
 * 1. A filter that blocks, an anomaly or a changed market gives NO TRADE.
 * 2. Each family of evidence has one voice. A side needs [AGREE] families, and more of them than the other side has.
 * 3. The direction of the price must not speak against it.
 * 4. Stop and target come from the exit engine, and the entry check must pass.
 * Else the answer is WAIT. No weight was fitted to data, so there is nothing to overfit and no promise either.
 */
object WorldModel {
    const val VERSION = "world-1"
    const val AGREE = 2
    private const val HEARD = 0.3

    fun read(x: EngineInput, runtime: EngineRuntime, cross: List<CrossMarket> = emptyList(), cancelled: () -> Boolean = { false }): Pair<WorldState, Readings> = read(x, runtime, emptySet(), cross, null, cancelled)

    /**
     * [muted] engines still calculate and show what they found, but they do not speak for a side. [found] engines were proven
     * on new prices and got their voice from the owner, so [muted] says nothing about them.
     */
    fun read(x: EngineInput, runtime: EngineRuntime, muted: Set<EngineId>, cross: List<CrossMarket>, found: FoundVoice? = null, cancelled: () -> Boolean): Pair<WorldState, Readings> {
        val planned = setOf(EngineId.ENTRY, EngineId.SIZING)
        val first = runtime.read(x.with(null), EngineId.entries.toSet() - planned, cancelled)
        val heard = found?.speak(x).orEmpty().filter { it.family == Family.FOUND }
        val graph = EvidenceGraph((if (muted.isEmpty()) first.evidence else first.evidence.filter { it.engine !in muted }) + heard, x.asOfMs)
        val exits = first.of(ExitEngine)
        val filters = first.of(FilterEngine)
        val shift = first.of(ShiftEngine)
        val now = x.last?.let { x.closeMs(x.bars.lastIndex) } ?: x.asOfMs
        val voices = graph.voices.filter { v -> v.family != Family.STATISTICS || v.lean != 0.0 }
        fun voices(side: Direction) = voices.filter { it.side == side && kotlin.math.abs(it.lean) >= HEARD }
        val long = voices(Direction.LONG); val short = voices(Direction.SHORT)
        val side = if (long.size >= AGREE && long.size > short.size) Direction.LONG else if (short.size >= AGREE && short.size > long.size) Direction.SHORT else Direction.NEUTRAL
        val trend = voices.firstOrNull { it.family == Family.TREND }?.side ?: Direction.NEUTRAL

        val blocked = filters?.blocked.orEmpty().map { it.text } + listOfNotNull(
            shift?.takeIf { it.anomaly }?.let { "The last bar is far outside of what is usual here." },
            shift?.takeIf { it.shifted }?.let { "The market moves in another way than before." },
            if (filters == null || exits == null) "The engines that a reading needs have no result yet." else null,
        )
        val close = x.last?.close
        val idea = if (side == Direction.NEUTRAL || exits == null || close == null) null else {
            val up = side == Direction.LONG
            val stop = (if (up) exits.structureLong else exits.structureShort)?.takeIf { kotlin.math.abs(close - it) <= 2.0 * kotlin.math.abs(close - exits.volatilityLong) } ?: if (up) exits.volatilityLong else exits.volatilityShort
            TradeIdea(side, close, stop, (if (up) exits.targetLong else exits.targetShort) ?: (close + 2 * (close - stop)), now)
        }
        val planning = if (idea != null) runtime.read(x.with(idea), planned, cancelled) else null
        val entry = planning?.of(EntryEngine)
        val against = side != Direction.NEUTRAL && trend != Direction.NEUTRAL && trend != side

        val why = (if (side == Direction.SHORT) short else long).mapNotNull { v -> (if (side == Direction.SHORT) v.short else v.long)?.text }
        val (verdict, reasons) = when {
            blocked.isNotEmpty() -> Verdict.NO_TRADE to blocked
            side == Direction.NEUTRAL -> Verdict.WAIT to listOf(if (long.isNotEmpty() && short.isNotEmpty()) "The evidence points to both sides." else if (long.size + short.size == 1) "Only one kind of evidence has a side."
                else if (muted.isEmpty()) "No evidence has a clear side." else "No evidence that may speak here has a clear side. ${muted.size} engines are silent.")
            against -> Verdict.WAIT to listOf("The direction of the price is against it.") + why
            entry?.valid != true -> Verdict.WAIT to (entry?.checks?.filter { it.state != CheckState.PASS }?.map { it.text } ?: listOf("The entry could not be checked.")) + why
            else -> (if (side == Direction.LONG) Verdict.BUY else Verdict.SELL) to why
        }
        val used = idea.takeIf { verdict == Verdict.BUY || verdict == Verdict.SELL }
        val results = LinkedHashMap(first.results).apply { planning?.results?.let(::putAll) }
        val unknown = results.values.mapNotNull { r ->
            when (r) {
                is EngineResult.Unavailable -> if (r.engine in planned || r.engine.group == EngineGroup.RESEARCH) null else "${r.engine.label}: ${r.reason}"
                is EngineResult.WarmingUp -> "${r.engine.label}: ${r.have} of ${r.need} bars."
                is EngineResult.Failed -> "${r.engine.label} failed: ${r.error}"
                else -> null
            }
        } + filters?.unknown.orEmpty().map { it.text }
        val state = WorldState(x.series.symbol, x.series.timeframe.label, x.series.feedId, x.series.isSynthetic, now, x.asOfMs, verdict, reasons, used,
            used?.let { "A close ${if (it.side == Direction.LONG) "below" else "above"} ${priceText(it.stop)}." } ?: "The next finished bar can change it.",
            voices, graph.conflicts.map { (a, b) -> "${a.family.label} points up, ${b.family.label.lowercase()} down." }, unknown,
            Certainty.CONFIRMED, first.of(ProbabilityEngine)?.takeIf { !it.abstains }, cross, rules(muted, found?.names.orEmpty()), x.series.publicationLagMs)
        runtime.bus.send(OmegaEvent.World(x.asOfMs, state))
        return state to Readings(x.asOfMs, results, first.nanos + planning?.nanos.orEmpty(), heard)
    }

    /** The name of the rules when [muted] engines are silent and [found] ones speak. Signals of different rules are never counted as the same. */
    fun rules(muted: Set<EngineId>, found: List<String> = emptyList()): String = (if (muted.isEmpty()) VERSION else "$VERSION without ${muted.map { it.number }.sorted().joinToString(",")}") +
        if (found.isEmpty()) "" else " with ${found.joinToString(",")}"

    /**
     * The reading if the running bar ended now. It can change with every trade, so it is tentative: it is never saved, never
     * counted and gives no alert. Null without a running bar.
     */
    fun tentative(x: EngineInput, runtime: EngineRuntime, muted: Set<EngineId> = emptySet(), found: FoundVoice? = null): WorldState? {
        val bar = x.forming ?: return null
        val until = bar.openTimeEpochMs + x.barMs + x.series.publicationLagMs
        val then = EngineInput.at(x.series.copy(candles = x.bars + bar, regimeByIndex = null), until, spreadPct = x.spreadPct, usualSpreadPct = x.usualSpreadPct, news = x.news)
        return read(then, runtime, muted, emptyList(), found) { false }.first.copy(certainty = Certainty.TENTATIVE, asOfMs = x.asOfMs)
    }
}
