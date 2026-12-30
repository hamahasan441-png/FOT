package com.fot.core.p23.omega.found

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.omega.engine.EngineGroup
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.exam.ExamDesk
import com.fot.core.p23.qx.QxFrozenPlan
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.evolution.ErrorLedger
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.evolution.NewBars
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale

@Serializable data class FoundBook(val engines: List<FoundEngine> = emptyList())

/**
 * Makes engines of rules that passed every test, watches them in silence, and keeps what became of them.
 *
 * An engine gets no voice here. New prices can only bring it to the owner, and only [giveVoice] lets it speak. The other
 * way needs nobody: an engine that new prices speak against is muted at once. Every look at new prices is paid from the
 * one budget for luck that all tests on new bars share.
 */
class FoundEngines(
    file: File?,
    private val looks: SilentLooks,
    private val plans: QxFrozenPlanStore,
    /** The verdict of the finished test of a plan, or null. */
    private val verdict: (planId: String) -> String?,
    private val catalog: DatasetCatalog,
    private val budget: () -> ErrorLedger,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    sealed interface Result {
        val engine: FoundEngine?
        /** [text] says what happened, for the owner. */
        data class Done(override val engine: FoundEngine, val text: String, val look: SilentLook? = null) : Result
        data class Refused(val reason: String, override val engine: FoundEngine? = null) : Result
    }

    /** How far the next look is. [cases] counts what no look has read yet. It says nothing about the result, so it may be shown at any time. */
    data class Progress(val cases: Int, val need: Int, val untilMs: Long?)

    private val store = file?.let { P23JsonStore(it, FoundBook.serializer()) }
    private val loaded = store?.load()
    private var book: FoundBook = (loaded as? StoreLoadResult.Loaded)?.value ?: FoundBook()

    /** Set when the list could not be read or saved. Then no engine is made, because an old one could be made again. */
    @Volatile var problem: String? = null
        private set

    @Synchronized fun all(): List<FoundEngine> = book.engines
    fun find(id: String): FoundEngine? = all().firstOrNull { it.id == id }
    fun looksOf(id: String): List<SilentLook> = looks.all().orEmpty().filter { it.engineId == id }
    /** Those that wait for the owner. */
    fun waiting(): List<FoundEngine> = all().filter { it.stage == FoundStage.YOUR_WORD }

    @Synchronized private fun put(e: FoundEngine): FoundEngine? {
        val next = FoundBook(if (book.engines.any { it.id == e.id }) book.engines.map { if (it.id == e.id) e else it } else book.engines + e)
        if (store != null && !store.save(next)) { problem = store.lastSaveWarning ?: "The found engines could not be saved."; return null }
        problem = null
        book = next
        return e
    }

    private fun FoundEngine.to(stage: FoundStage, why: String, byOwner: Boolean = false) = copy(stage = stage, steps = steps + FoundStep(nowMs(), stage, why, byOwner))

    // ---- From a rule to an engine

    /** Makes an engine of the tested plan [planId] and counts what it said in the past. The same rule on the same market gives the engine that is there already. */
    fun make(planId: String, name: String, missionId: String = "", campaignId: String = "", interrupted: () -> Boolean = { false }): Result {
        val plan = plans.all()?.firstOrNull { it.specHash == planId } ?: return Result.Refused("The plan is not on this phone, or the saved plans cannot be read.")
        val draft = plan.request.aiDraft ?: return Result.Refused("Only a written rule can become an engine.")
        if (verdict(planId) != "ACCEPTED") return Result.Refused("The rule did not pass every test, so no engine is made of it.")
        if (draft.recipe.reads.any { it.ofOther }) return Result.Refused("The rule compares two markets. An engine reads one chart.")
        val id = FoundEngine.idOf(draft.recipe, draft.symbol, draft.timeframe)
        val there = find(id)
        if (there != null && there.stage != FoundStage.DRAFT) return Result.Done(there, "This engine is there already: ${there.short}, ${there.stage.label.lowercase()}.")
        val e = there ?: synchronized(this) {
            val title = name.trim().take(MAX_NAME).ifEmpty { "Rule ${planId.take(6)}" }
            val made = FoundEngine(id, book.engines.size + 1, title, 1 + book.engines.count { it.name == title && it.symbol == draft.symbol && it.timeframe == draft.timeframe }, draft.symbol, draft.timeframe,
                plan.request.assetClass, draft.recipe, planId, missionId, campaignId, nowMs())
            put(made.to(FoundStage.DRAFT, "The rule passed every test of its plan."))
        } ?: return Result.Refused(problem!!)
        return count(e, plan, interrupted)
    }

    /** Goes on with an engine whose past was not counted yet. */
    fun resume(id: String, interrupted: () -> Boolean = { false }): Result {
        val e = find(id) ?: return Result.Refused(GONE)
        if (e.stage != FoundStage.DRAFT) return Result.Done(e, e.stage.about)
        return count(e, plans.all()?.firstOrNull { it.specHash == e.planId } ?: return Result.Refused("The plan of ${e.short} is not on this phone.", e), interrupted)
    }

    private fun count(e: FoundEngine, plan: QxFrozenPlan, interrupted: () -> Boolean): Result {
        val sel = plan.request.selection
        val s = (CatalogSeriesProvider(catalog).loadRange(sel.datasetId, sel.fromMs, sel.toMs) as? CatalogLoad.Found)?.series ?: return Result.Refused("The prices of this rule are not on this phone any more.", e)
        val rule = e.rule()
        FoundSides.problem(rule, s)?.let { return done(e.to(FoundStage.REFUSED, it)) }
        val cut = s.candles.size * 3 / 5
        val all = FoundSides.cases(rule, s, 0)
        // A move that reaches over the cut belongs to neither part.
        val first = all.cases.filter { it.bar + FoundSides.HORIZON + 1 < cut }
        val later = all.cases.filter { it.bar >= cut }
        fun mean(of: List<FoundCase>) = if (of.isEmpty()) 0.0 else of.sumOf { it.gain(all.driftPct) } / of.size
        val (like, share) = alike(s, later, interrupted) ?: return Result.Refused("Stopped.", e)
        val months = (s.candles.last().openTimeEpochMs - s.candles.first().openTimeEpochMs) / MONTH_MS
        val past = FoundPast(s.candles.first().openTimeEpochMs, s.candles[cut].openTimeEpochMs, s.candles.last().openTimeEpochMs, first.size, later.size, mean(first), mean(later),
            ExamDesk.roundTripPct(plan.request.costs, s.candles.last().close), if (months > 0) all.cases.size / months else 0.0, like, share)
        val counted = e.copy(past = past)
        val why = when {
            later.size < MIN_LATER -> "It spoke only ${later.size} times in the later part of the past. At least $MIN_LATER are needed."
            past.firstPct <= 0 || past.laterPct <= 0 -> "The price did not go to its side in both parts of the past, so the rule earned with its stop and target and not with its side."
            share >= ALIKE -> "In ${percent(share)} of its cases it says what ${like!!.label} says already. It would count one fact twice."
            else -> null
        }
        return done(if (why != null) counted.to(FoundStage.REFUSED, why) else counted.to(FoundStage.SILENT, "It spoke ${first.size + later.size} times in the past, and the price went to its side in both parts. Now it is watched in silence."))
    }

    private fun done(e: FoundEngine, look: SilentLook? = null): Result = put(e)?.let { Result.Done(it, it.steps.last().why, look) } ?: Result.Refused(problem!!, find(e.id))

    /** The engine of FOT that took the same side most often in the last of [cases]. Null when it was stopped. */
    private fun alike(s: MarketSeries, cases: List<FoundCase>, interrupted: () -> Boolean): Pair<EngineId?, Double>? {
        val asked = cases.takeLast(COMPARED)
        if (asked.isEmpty()) return null to 0.0
        val runtime = EngineRuntime()
        val engines = EngineId.entries.filter { it.group != EngineGroup.RESEARCH && it.group != EngineGroup.EXECUTION }.toSet()
        val same = HashMap<EngineId, Int>()
        val step = s.timeframe.minutes * 60_000L
        for (c in asked) {
            if (interrupted()) return null
            val r = runtime.read(EngineInput.at(s, s.candles[c.bar].openTimeEpochMs + step + s.publicationLagMs), engines, interrupted)
            r.evidence.groupBy { it.engine }.forEach { (id, said) ->
                fun clear(d: Direction) = said.filter { it.side == d }.maxOfOrNull { it.clarity } ?: 0.0
                val lean = clear(Direction.LONG) - clear(Direction.SHORT)
                if (lean > 0 && c.side == Direction.LONG || lean < 0 && c.side == Direction.SHORT) same.merge(id, 1, Int::plus)
            }
        }
        val best = same.maxWithOrNull(compareBy<Map.Entry<EngineId, Int>> { it.value }.thenByDescending { it.key.number }) ?: return null to 0.0
        return best.key to best.value.toDouble() / asked.size
    }

    // ---- The silent watch

    /** The first bar that counts for the test that runs now. What spoke for it once is not asked again. */
    private fun since(e: FoundEngine, before: List<SilentLook>): Long =
        maxOf(e.madeAtMs, before.lastOrNull { it.outcome == ForwardOutcome.BETTER }?.let { it.toMs + e.timeframe.minutes * 60_000L } ?: 0L)

    /** A mission may have kept the prices since then for itself. The watch goes on with the first ones that nobody keeps. */
    private fun newBars(e: FoundEngine, from: Long): NewBars.Found? {
        val bars = NewBars(catalog, plans::developmentLimit)
        val step = e.timeframe.minutes * 60_000L
        val starts = catalog.list().filter { it.resolution.timeframe == e.timeframe && e.fits(it.instrument, e.timeframe.label) }.map { it.timeRangeUtc.lastEventMs + step }.filter { it > from }
        return (listOf(from) + starts.distinct().sorted()).firstNotNullOfOrNull { bars.after(e.symbol, e.timeframe, it, FoundSides.WARM_UP, FoundSides.HORIZON + 2, e.recipe.reads, null, plans::developmentLimitFrom) }
    }

    /**
     * The prices of a market from this time on belong to an engine that is watched there, or null. A new mission would keep
     * the end of them for itself, so FOT gives its own missions only prices from before.
     */
    fun keepsFrom(symbol: String, timeframe: Timeframe): Long? {
        val here = all().filter { watched(it.stage) && it.fits(symbol, timeframe.label) }
        if (here.isEmpty()) return null
        val done = looks.all().orEmpty()
        return here.minOf { e -> since(e, done.filter { it.engineId == e.id }) }
    }

    /** Cases that no look has counted yet. */
    private fun fresh(found: FoundCases, data: NewBars.Found, mine: List<SilentLook>): Int {
        val last = mine.lastOrNull()?.toMs ?: return found.cases.size
        return found.cases.count { data.series.candles[it.bar].openTimeEpochMs > last }
    }

    private fun watched(stage: FoundStage) = stage == FoundStage.SILENT || stage == FoundStage.YOUR_WORD || stage == FoundStage.VOICE

    /** How many new cases are here for the next look, and how many it needs. */
    fun progress(id: String): Progress? {
        val e = find(id)?.takeIf { watched(it.stage) } ?: return null
        val before = looks.all()?.filter { it.engineId == id } ?: return null
        val from = since(e, before)
        val data = newBars(e, from)
        val now = data?.let { fresh(FoundSides.cases(e.rule(), it.series, it.first), it, run(before)) } ?: 0
        return Progress(now, SilentVerdict.CASES, data?.series?.candles?.last()?.openTimeEpochMs)
    }

    /** The looks since new prices spoke for the engine last. */
    private fun run(before: List<SilentLook>) = before.takeLastWhile { it.outcome != ForwardOutcome.BETTER }

    /** Those that wait for new prices, or whose past was not counted yet. */
    fun toWatch(): List<FoundEngine> = all().filter { watched(it.stage) || it.stage == FoundStage.DRAFT }

    /**
     * Compares an engine with the prices that came after it, once enough of them are here. This must happen before a mission
     * reads these prices, because a mission keeps the end of them for itself.
     */
    fun watch(id: String, interrupted: () -> Boolean = { false }): Result {
        val saved = find(id) ?: return Result.Refused(GONE)
        val before = looks.all()?.filter { it.engineId == id } ?: return Result.Refused("An earlier look cannot be read, so it is not known how often this engine was tested.", saved)
        // The app may have ended between a look and its consequence.
        val e = if (saved.counted < before.size) (follow(saved, before) as? Result.Done ?: return Result.Refused(problem!!, saved)).engine else saved
        if (!watched(e.stage)) return Result.Refused("${e.short} is not watched. ${e.stage.about}", e)
        val rule = e.rule()
        val from = since(e, before)
        val data = newBars(e, from) ?: return Result.Refused("There are no new prices of ${e.market} for ${e.short} yet.", e)
        FoundSides.problem(rule, data.series)?.let { return Result.Refused(it, e) }
        val found = FoundSides.cases(rule, data.series, data.first)
        val mine = run(before)
        val fresh = fresh(found, data, mine)
        // Only the number of cases is told here. A result that was seen would have to count as a look.
        if (fresh < SilentVerdict.CASES) return Result.Refused("${e.short} spoke $fresh times on new prices${if (mine.isEmpty()) "" else " since its last look"}. A look needs ${SilentVerdict.CASES}.", e)
        if (interrupted()) return Result.Refused("Stopped.", e)
        val level = budget().level(e.subject) ?: return Result.Refused("An earlier test cannot be read, so it is not known how much luck this one may have.", e)
        val plan = plans.all()?.firstOrNull { it.specHash == e.planId }
        val cost = plan?.let { ExamDesk.roundTripPct(it.request.costs, data.series.candles.last().close) } ?: e.past?.costPct ?: 0.0
        val judged = SilentVerdict.judge(found.gains, cost, mine.size + 1, level, SEED) ?: return Result.Refused("The new prices could not be judged.", e)
        val look = looks.add(SilentLook(engineId = id, look = mine.size + 1, datasetId = data.datasetId, fingerprint = data.fingerprint, fromMs = data.series.candles[data.first].openTimeEpochMs, toMs = data.series.candles.last().openTimeEpochMs,
            gains = found.gains, driftPct = found.driftPct, costPct = cost, low = judged.low, high = judged.high, outcome = judged.outcome, reason = judged.reason, atMs = nowMs(), level = level, chance = judged.chance))
            ?: return Result.Refused("The look could not be saved, so its result does not count.", e)
        return follow(e, before + look)
    }

    /** What the looks mean for the engine. New prices never give it a voice; they can only take it away. */
    private fun follow(e: FoundEngine, looks: List<SilentLook>): Result {
        var now = e
        for (look in looks.drop(e.counted)) {
            now = now.copy(counted = now.counted + 1)
            if (!watched(now.stage)) continue
            val speaks = now.stage == FoundStage.VOICE
            now = when (look.outcome) {
                ForwardOutcome.WORSE -> now.copy(proven = false).to(FoundStage.MUTED, "New prices speak against it. ${look.reason}")
                ForwardOutcome.BETTER -> now.copy(proven = true).let { if (speaks) it.to(FoundStage.VOICE, "New prices speak for it again. ${look.reason}") else it.to(FoundStage.YOUR_WORD, "New prices speak for it. ${look.reason}") }
                // Nobody has to prove that a voice is wrong before it is taken away. It is enough that it does not help any more.
                ForwardOutcome.UNDECIDED -> if (speaks && look.mean <= 0) now.copy(proven = false).to(FoundStage.MUTED, "It does not help on new prices any more. ${look.reason}") else now.to(now.stage, "The new prices decide nothing yet. ${look.reason}")
            }
        }
        return done(now, looks.lastOrNull())
    }

    // ---- The owner

    /** Lets an engine speak. Returns why it cannot, or null. Nothing but a tap of the owner calls this. */
    fun giveVoice(id: String): String? {
        val e = find(id) ?: return GONE
        if (e.stage == FoundStage.VOICE) return null
        if (!e.mayHaveVoice) return if (e.stage == FoundStage.SILENT) "New prices have not spoken for ${e.short} yet, so it stays silent." else "${e.short} cannot get a voice. ${e.stage.about}"
        return if (put(e.to(FoundStage.VOICE, "You gave it a voice.", byOwner = true)) == null) problem else null
    }

    /** Takes the voice away or leaves the engine silent. It is watched further and can get a voice later. */
    fun keepSilent(id: String): String? {
        val e = find(id) ?: return GONE
        if (e.stage != FoundStage.VOICE && e.stage != FoundStage.YOUR_WORD) return "${e.short} is silent already."
        return if (put(e.to(FoundStage.SILENT, "You keep it silent.", byOwner = true)) == null) problem else null
    }

    companion object {
        /** Cases of the later part of the past that an engine needs. */
        const val MIN_LATER = 30
        /** An engine that says what a built-in one says in this share of its cases tells nothing new. */
        const val ALIKE = 0.8
        private const val COMPARED = 60
        const val MAX_NAME = 80
        private const val SEED = 20_261_230L
        private const val MONTH_MS = 30.4 * 86_400_000.0
        private const val GONE = "This engine is not on this phone any more."
        private fun percent(x: Double) = String.format(Locale.ROOT, "%.0f %%", x * 100)
    }
}
