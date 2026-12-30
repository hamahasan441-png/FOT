package com.fot.core.p23.omega.engine

import com.fot.core.model.Candle
import java.util.concurrent.CopyOnWriteArrayList

/** What goes over the bus. Listeners get typed events and never call each other. */
sealed interface OmegaEvent {
    val atMs: Long
    data class Computed(override val atMs: Long, val result: EngineResult<*>, val nanos: Long, val reused: Boolean) : OmegaEvent
    data class World(override val atMs: Long, val state: WorldState) : OmegaEvent
    data class Signal(override val atMs: Long, val record: SignalRecord, /** False for a signal that was found while the past was loaded. */ val fresh: Boolean) : OmegaEvent
}

/** Listeners are called one after the other in the thread of the sender. One that fails does not stop the others, and its error is counted. */
class OmegaBus {
    private val listeners = CopyOnWriteArrayList<(OmegaEvent) -> Unit>()
    @Volatile var failures = 0; private set

    fun listen(listener: (OmegaEvent) -> Unit): () -> Unit { listeners += listener; return { listeners -= listener } }
    fun send(event: OmegaEvent) = listeners.forEach { try { it(event) } catch (_: RuntimeException) { failures++ } }
}

object EngineRegistry {
    val all: List<OmegaEngine<*>> = listOf(
        StructureEngine, RegimeEngine, LevelEngine, TimeframeEngine, ProfileEngine, DeltaEngine, BigTradeWatch, AbsorptionEngine, LiquidityEngine, SweepEngine, AuctionEngine, TrapEngine,
        ProbabilityEngine, ScenarioEngine, SentimentEngine, ShiftEngine, EntryEngine, SizingEngine, ExitEngine, FilterEngine, DiscoveryEngine, FormulaEngine, EvolutionEngine, LearningEngine,
    )
    fun of(id: EngineId): OmegaEngine<*> = all.first { it.id == id }
}

/** The results of all engines at one time. */
class Readings(val asOfMs: Long, val results: Map<EngineId, EngineResult<*>>, /** How long the last calculation of each engine took. */ val nanos: Map<EngineId, Long> = emptyMap(),
    /** What the found engines with a voice said. */
    val found: List<Evidence> = emptyList()) {
    fun ready(id: EngineId): EngineResult.Ready<*>? = results[id] as? EngineResult.Ready<*>
    /** The output of [engine], or null when it has none now. */
    @Suppress("UNCHECKED_CAST")
    fun <O : Any> of(engine: OmegaEngine<O>): O? = (results[engine.id] as? EngineResult.Ready<O>)?.output
    val evidence: List<Evidence> get() = results.values.filterIsInstance<EngineResult.Ready<*>>().flatMap { it.evidence } + found
}

/**
 * Runs the engines and keeps their last results. An engine runs again only when something changed that it looks at: a new
 * trade does not count the swings again. Give each chart its own runtime. Not for the main thread.
 */
class EngineRuntime(val bus: OmegaBus = OmegaBus(), private val engines: List<OmegaEngine<*>> = EngineRegistry.all, private val nanos: () -> Long = System::nanoTime) {
    private val kept = HashMap<EngineId, Pair<Any, EngineResult<*>>>()
    private val took = HashMap<EngineId, Long>()

    // A provider can correct an interior bar without changing the last bar or the length.
    // Compare the bounded snapshot once per read. Each cached engine keeps only a revision token.
    private var previousBars: List<Candle> = emptyList()
    private var revision = Any()

    /** All that decides the result of an engine. */
    private fun key(e: OmegaEngine<*>, x: EngineInput): Any {
        val bars = with(x.series) {
            listOf(revision, feedId, symbol, timeframe, volumeAvailable, volumeSemantics, datasetId, isSynthetic, publicationLagMs)
        }
        return buildList {
            add(bars)
            if (e.watches.any { it == Need.TRADES || it == Need.SIDES }) add(x.flow?.let { it.asOfMs to it.trades })
            if (Need.BOOK in e.watches) { add(x.flow?.dom?.timestampMs); add(x.spreadPct) }
            if (Need.POSITIONS in e.watches) { add(x.positions?.report); add(x.crowd.lastOrNull()?.head) }
            if (Need.PLAN in e.watches) add(x.idea)
            if (Need.ACCOUNT in e.watches) add(x.account)
            if (Need.RESEARCH in e.watches) add(x.research)
            // Age and news depend on the clock.
            if (e.id == EngineId.PROFILE) add(x.flow?.profile)
            if (e.id == EngineId.FILTERS) { add(x.asOfMs); add(x.news); add(x.usualSpreadPct); add(x.spreadPct) }
        }
    }

    @Synchronized fun read(x: EngineInput, only: Set<EngineId>? = null, cancelled: () -> Boolean = { false }): Readings {
        if (previousBars != x.bars) {
            previousBars = x.bars.toList()
            revision = Any()
        }
        val out = LinkedHashMap<EngineId, EngineResult<*>>()
        for (e in engines) {
            if (only != null && e.id !in only) continue
            if (cancelled()) break
            val k = key(e, x)
            val old = kept[e.id]?.takeIf { it.first == k }
            val start = nanos()
            val r = old?.second ?: e.read(x)
            // A defect or a running bar must not stick.
            if (old == null && r !is EngineResult.Failed) kept[e.id] = k to r
            out[e.id] = r
            val time = nanos() - start
            if (old == null) took[e.id] = time
            bus.send(OmegaEvent.Computed(x.asOfMs, r, time, old != null))
        }
        return Readings(x.asOfMs, out, took.filterKeys { it in out })
    }
}
