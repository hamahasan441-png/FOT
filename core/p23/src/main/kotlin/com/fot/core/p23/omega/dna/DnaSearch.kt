package com.fot.core.p23.omega.dna

import com.fot.core.p23.common.Hashing
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.Locale
import java.util.Random
import kotlin.math.ln
import kotlin.math.sqrt

/** One strategy that was tried, also when it failed. Nothing that was tried is left out of the count. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DnaTrial(
    val number: Int,
    val dna: StrategyDna,
    val method: SearchMethod,
    /** Numbers of the trials that this one was made from. */
    val parents: List<Int> = emptyList(),
    /** Where a start of the search came from, or empty. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val origin: String = "",
    /** On the first part of the bars; null when it could not be tested. */
    val score: DnaScore? = null,
    /** The best one of its kind at that moment. */
    val kept: Boolean = false,
    /** On the later part of the development bars. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val later: DnaScore? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val firstContexts: Map<String, DnaScore> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val laterContexts: Map<String, DnaScore> = emptyMap(),
) {
    val fitness: Double get() = fitness(dna, score)

    /** A search fills this map with one place for each kind of strategy, so that it does not end with copies of one idea. */
    val place: String get() = listOf(dna.trigger.kind.family, dna.sides.name, when { score == null -> "-"; score.meanBars <= 8 -> "short"; score.meanBars <= 24 -> "medium"; else -> "long" }).joinToString("/")

    companion object {
        /** Fewer trades than the final test asks for prove nothing. */
        const val MIN_TRADES = 30
        private const val PRICE_OF_A_PART = 0.03
        /** The strength of the result without its best period, less a price for every part that was chosen. */
        fun fitness(dna: StrategyDna, s: DnaScore?): Double = when {
            s == null -> -100.0
            s.trades < MIN_TRADES -> -50.0 + s.trades / MIN_TRADES.toDouble()
            else -> s.robust - PRICE_OF_A_PART * dna.complexity
        }
    }
}

@Serializable
enum class SearchEnd(val label: String) {
    BUDGET("Every planned trial was made."), STAGNATION("The last trials gave nothing new."), TIME("The time was used."), CANCELLED("The search was stopped.")
}

/** How often a method was used and how often it gave something that was kept. */
@Serializable
data class MethodRecord(val method: SearchMethod, val used: Int, val gain: Double)

class DnaStart(val dna: StrategyDna, val origin: String)

/** [chosen] did well in both parts of the bars. They still need the complete test, which knows how many were tried. */
class DnaResult(val trials: List<DnaTrial>, val end: SearchEnd, val chosen: List<DnaTrial>, val methods: List<MethodRecord>) {
    /** Kinds of strategies that the search has seen. */
    val places: Int get() = trials.filter { it.score != null }.map { it.place }.distinct().size

    fun answer(): String {
        val tested = trials.count { it.score != null }
        val finalists = trials.filter { it.later != null }
        return "$tested strategies of $places kinds were tried on the first part of the bars. ${finalists.size} of them were tried on the later part, and " +
            (if (chosen.isEmpty()) "none did well there too." else "${chosen.size} did well there too.") + " ${end.label}"
    }
}

/**
 * Looks for strategies on one market. It has four loops: it moves numbers, changes parts, tries new ideas, and learns
 * which of these methods still gives something. It keeps the best strategy of every kind and prefers simple ones. What
 * comes out is a proposal. After hundreds of trials some look good by luck, and only the later test can tell.
 *
 * The same bars and settings give the same trials. A search that was stopped goes on from [known], the trials made so far.
 */
class DnaSearch(private val test: (StrategyDna) -> DnaScore?, private val later: (StrategyDna) -> DnaScore?, private val changes: DnaChanges, private val random: Random, private val budget: Int,
    /** What earlier searches say about the methods. It counts for the choice of the next one and not in the result. */
    private val prior: List<MethodRecord> = emptyList()) {
    private val trials = ArrayList<DnaTrial>()
    private val seen = HashSet<String>()
    private val best = LinkedHashMap<String, DnaTrial>()
    private val used = IntArray(SearchMethod.entries.size)
    private val gain = DoubleArray(SearchMethod.entries.size)

    fun run(starts: List<DnaStart>, known: List<DnaTrial> = emptyList(), cancelled: () -> Boolean = { false }, overTime: () -> Boolean = { false }, made: (DnaTrial) -> Unit = {}): DnaResult {
        val stored = known.associateBy { it.dna.key() }
        val keep = budget / 6
        var quiet = 0

        /** Returns what the trial was worth: 1 for a better strategy of a known kind, less for a new kind, 0 for nothing. */
        fun trial(dna: StrategyDna, method: SearchMethod, parents: List<Int>, origin: String = ""): Double {
            seen += dna.key()
            val old = stored[dna.key()]
            val score = if (old != null) old.score else test(dna)
            var t = DnaTrial(trials.size + 1, dna, method, parents, origin, score)
            val rival = best[t.place]
            // The same trades under another name are nothing new.
            val copy = score != null && best.values.any { it.score!!.behaviour == score.behaviour && it.fitness >= t.fitness }
            val worth = when {
                score == null || score.trades < DnaTrial.MIN_TRADES || copy -> 0.0
                rival == null -> if (score.robust > 0) 0.5 else 0.1
                t.fitness > rival.fitness -> if (t.fitness > rival.fitness + CLEARLY) 1.0 else 0.3
                else -> 0.0
            }
            if (worth > 0) {
                t = t.copy(kept = true)
                best.values.removeIf { it.score!!.behaviour == score!!.behaviour }
                best[t.place] = t
            }
            trials += t
            if (old == null) made(t)
            return worth
        }

        fun stop(): SearchEnd? = when { cancelled() -> SearchEnd.CANCELLED; overTime() -> SearchEnd.TIME; else -> null }
        fun result(end: SearchEnd, chosen: List<DnaTrial> = emptyList()) = DnaResult(trials.toList(), end, chosen, SearchMethod.entries.map { MethodRecord(it, used[it.ordinal], gain[it.ordinal]) })

        // Every start, and one new strategy for each trigger that the market allows.
        for (s in starts) { if (s.dna.errors().isEmpty() && s.dna.key() !in seen && trials.size < budget - keep) { stop()?.let { return result(it) }; trial(s.dna, SearchMethod.DISCOVER, emptyList(), s.origin) } }
        for (kind in changes.triggers()) { val d = changes.fresh(kind); if (d.errors().isEmpty() && d.key() !in seen && trials.size < budget - keep) { stop()?.let { return result(it) }; trial(d, SearchMethod.DISCOVER, emptyList()) } }

        var end = SearchEnd.BUDGET
        while (trials.size < budget - keep) {
            stop()?.let { if (it == SearchEnd.CANCELLED) return result(it); end = it }
            if (end == SearchEnd.TIME) break
            if (quiet >= maxOf(MIN_QUIET, budget / 4)) { end = SearchEnd.STAGNATION; break }
            val method = method()
            var worth = 0.0
            for (attempt in 0 until ATTEMPTS) {
                val a = parent()
                val b = if (method == SearchMethod.COMBINE) parent() else null
                val child = changes.make(method, a?.dna, b?.dna)
                if (child == null || child.key() in seen) continue
                worth = trial(child, method, if (method == SearchMethod.DISCOVER) emptyList() else listOfNotNull(a, b).map { it.number }.distinct())
                break
            }
            used[method.ordinal]++
            gain[method.ordinal] += worth
            quiet = if (worth > 0) 0 else quiet + 1
        }

        // A part that adds nothing is taken away. This uses the trials that were kept back.
        for (t in finalists()) {
            var x = t
            var again = true
            while (again && trials.size < budget) {
                again = false
                for (d in DnaChanges.simpler(x.dna)) {
                    if (d.key() in seen || trials.size >= budget) continue
                    stop()?.let { if (it == SearchEnd.CANCELLED) return result(it) }
                    trial(d, SearchMethod.SIMPLIFY, listOf(x.number))
                    val simple = trials.last()
                    if (simple.fitness < x.fitness) continue
                    if (best[x.place] === x) best.remove(x.place)
                    if ((best[simple.place]?.fitness ?: Double.NEGATIVE_INFINITY) <= simple.fitness) best[simple.place] = simple
                    x = simple
                    again = true
                    break
                }
            }
        }

        // The later part is read once, for a few strategies that no other one beats in every respect.
        val last = finalists().map { t ->
            if (stop() == SearchEnd.CANCELLED) return result(SearchEnd.CANCELLED)
            val old = stored[t.dna.key()]?.later
            t.copy(later = old ?: later(t.dna)).also { trials[t.number - 1] = it; if (old == null) made(it) }
        }
        return result(end, last.filter { it.later != null && it.later.trades >= MIN_LATER && it.later.meanR > 0 }.sortedByDescending { minOf(it.score!!.t, it.later!!.t) })
    }

    /** The method with the most hope: what it gave so far, and more for one that was seldom tried. */
    private fun method(): SearchMethod {
        fun uses(m: SearchMethod) = used[m.ordinal] + (prior.firstOrNull { it.method == m }?.used ?: 0)
        fun gave(m: SearchMethod) = gain[m.ordinal] + (prior.firstOrNull { it.method == m }?.gain ?: 0.0)
        val all = SearchMethod.entries.sumOf(::uses)
        val open = SearchMethod.entries.filter { it == SearchMethod.DISCOVER || best.isNotEmpty() }
        return open.firstOrNull { uses(it) == 0 } ?: open.maxBy { gave(it) / uses(it) + CURIOSITY * sqrt(ln(all.toDouble()) / uses(it)) }
    }

    /** The better one of three from the map, where a strategy that no other one beats in every respect comes first. */
    private fun parent(): DnaTrial? {
        val all = best.values.toList()
        if (all.isEmpty()) return null
        val front = front(all).toSet()
        return List(3) { all[random.nextInt(all.size)] }.maxWith(compareBy({ if (it in front) 1 else 0 }, { it.fitness }))
    }

    private fun finalists(): List<DnaTrial> = front(best.values.filter { it.score!!.robust > 0 && it.score.trades >= DnaTrial.MIN_TRADES }).sortedByDescending { it.fitness }.take(MAX_LATER)

    companion object {
        const val VERSION = "dna-search-1"
        /** Fewer trials cannot even look at every kind of strategy. */
        const val MIN_TRIALS = 40
        private const val ATTEMPTS = 12
        private const val CLEARLY = 0.1
        private const val CURIOSITY = 0.35
        private const val MIN_QUIET = 40
        const val MAX_LATER = 12
        private const val MIN_LATER = 10

        /** Strategies of [all] that no other one beats in result, fall, number of trades and simplicity together. */
        fun front(all: List<DnaTrial>): List<DnaTrial> = all.filter { a -> all.none { b -> b !== a && beats(b, a) } }

        private fun beats(b: DnaTrial, a: DnaTrial): Boolean {
            val x = b.score ?: return false
            val y = a.score ?: return true
            val more = doubleArrayOf(x.robust - y.robust, y.drawdownR - x.drawdownR, (x.trades - y.trades).toDouble(), (a.dna.complexity - b.dna.complexity).toDouble())
            return more.all { it >= 0 } && more.any { it > 0 }
        }

        /** A search on [bench] whose random numbers follow from the bars, the costs and [name]. */
        fun on(bench: DnaBench, formulas: List<String>, budget: Int, name: String, prior: List<MethodRecord> = emptyList()): DnaSearch {
            val c = bench.series.candles
            fun random(part: String) = Random(Hashing.sha256("$name|$part|${bench.series.symbol}|${bench.series.timeframe}|${c.first().openTimeEpochMs}|${c.last().openTimeEpochMs}|${c.size}").take(15).toLong(16))
            return DnaSearch(bench::search, bench::later, DnaChanges(random("changes"), bench.fields, formulas), random("choice"), budget, prior)
        }

        internal fun text(x: Double) = String.format(Locale.ROOT, "%.2f", x)
    }
}
