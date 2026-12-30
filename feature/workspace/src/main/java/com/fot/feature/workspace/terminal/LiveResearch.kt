package com.fot.feature.workspace.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import com.fot.core.autonomous.live.AiVisualSettings
import com.fot.core.autonomous.live.CursorDirector
import com.fot.core.autonomous.live.LiveCamera
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.PaceControl
import com.fot.core.autonomous.live.ResearchCursor
import com.fot.core.autonomous.live.ResearchEvent
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchEvents
import com.fot.core.autonomous.live.ResearchJournal
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.live.ResearchRole
import com.fot.core.autonomous.live.RunState
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

/** The live view of research. Null where the app has none, as in a test of one screen. */
val LocalLiveResearch = staticCompositionLocalOf<LiveResearch?> { null }

/**
 * Takes the events of running research to the screen. The engines write them from their own threads and never wait for
 * a reader. [poll] runs on the main thread, only while something shows the research.
 */
@Stable
class LiveResearch(settingsFile: File? = null, journalFolder: File? = null) {
    /** One run and what the screen knows about it. */
    private class Run(val id: String, val byOwner: Boolean) {
        val director = CursorDirector()
        var scene: LiveScene? = null
        var opened: LiveMarket? = null
        var asked = false
        var overSince = 0L
    }

    private class Working(val pace: PaceControl, val byOwner: Boolean, val count: AtomicInteger = AtomicInteger(1))

    private val store = settingsFile?.let { P23JsonStore(it, AiVisualSettings.serializer()) }
    var settings: AiVisualSettings by mutableStateOf((store?.load() as? StoreLoadResult.Loaded)?.value ?: AiVisualSettings())
        private set

    /** The steps of finished runs. Only the owner reads them. */
    val journal: ResearchJournal? = journalFolder?.let { ResearchJournal(it) }
    val events: ResearchEvents = ResearchEvents(keep = journal?.let { it::append })

    private val working = ConcurrentHashMap<String, Working>()
    private val runs = LinkedHashMap<String, Run>()
    private var shown: Run? = null
    private var read = 0L
    /** Screens that show research now. */
    internal val viewers = AtomicInteger()
    private var cameraAt = 0L
    private var following: Pair<String, Int>? = null

    /** Runs that work now. */
    var running: Int by mutableIntStateOf(0)
        private set
    /** What the newest run looks like. It stays for a while after the end. */
    var scene: LiveScene? by mutableStateOf(null)
        private set
    /** All runs that the screen knows, the newest first. */
    var scenes: List<LiveScene> by mutableStateOf(emptyList())
        private set
    var cursors: List<ResearchCursor> by mutableStateOf(emptyList())
        private set
    /** False after the owner moved the chart while research runs. */
    var follows: Boolean by mutableStateOf(true)
        private set
    /** Grows when research of the owner has something to show and the chart should come to the front. */
    var chartCalls: Int by mutableIntStateOf(0)
        private set

    /** Shows a dataset until a time on the chart, unless it is there already. The controller that reads datasets sets it. */
    var openMarket: (market: LiveMarket, untilMs: Long?) -> Unit = { _, _ -> }

    /** Null terminal asks about automatic navigation. Lab-only work never navigates the owner. */
    var mayShow: (String, TerminalController?) -> Boolean = { _, _ -> true }
    fun visibleOn(terminal: TerminalController): Boolean = scene?.runId?.let { mayShow(it, terminal) } ?: true

    /** Returns false when the choice could not be stored. It counts until the app ends. */
    fun change(next: AiVisualSettings): Boolean {
        settings = next
        working.values.forEach { it.pace.pace = next.pace }
        if (!next.liveView) { working.values.forEach { it.pace.leave() }; cursors = emptyList() }
        return store?.save(next) ?: true
    }

    /**
     * Runs [work] as research that can be watched. With a [title] the start and the end are said here, otherwise the work
     * says them itself. [byOwner] is false for work that goes on by itself: it never brings the chart to the front.
     */
    fun <T> run(id: String, title: String? = null, byOwner: Boolean = true, holdLimitMs: Long = HOLD_LIMIT_MS, active: () -> Boolean = { true }, ending: (T) -> String = { "" }, work: () -> T): T {
        // A test inside a run that is watched already belongs to that run.
        if (ResearchProbe.current() != null) return work()
        val mine = working.compute(id) { _, w -> w?.also { it.count.incrementAndGet() } ?: Working(PaceControl().apply { pace = settings.pace }, byOwner) }!!
        running = working.size
        // The chart needs a moment to come to the front. Until then the first test already runs at the pace of the owner.
        if (byOwner && viewers.get() > 0 && settings.liveView && settings.openChart) mine.pace.watch(HEAD_START_MS)
        try {
            return ResearchProbe.within(events, id, pace = mine.pace, holdLimitMs = holdLimitMs, running = active) {
                fun say(kind: ResearchEventKind, text: String) { if (title != null) ResearchProbe.current()!!.emit(kind, text = text) }
                say(ResearchEventKind.RESEARCH_STARTED, title.orEmpty())
                val result = try { work() } catch (e: Throwable) { say(ResearchEventKind.RESEARCH_COMPLETED, "The research stopped: ${e.message ?: e.javaClass.simpleName}"); throw e }
                result.also { say(ResearchEventKind.RESEARCH_COMPLETED, ending(it).ifEmpty { "The research is over." }) }
            }
        } finally {
            working.compute(id) { _, w -> w?.takeIf { it.count.decrementAndGet() > 0 } }
            running = working.size
        }
    }

    /** Takes the new events in. */
    fun poll(nowMs: Long) {
        if (events.latest != read) {
            val new = events.since(read)
            read = new.lastOrNull()?.seq ?: read
            new.forEach { take(it, nowMs) }
            while (runs.size > MOST_RUNS) runs.remove(runs.keys.first())
            scenes = runs.values.mapNotNull { it.scene }.reversed()
        }
        for (r in runs.values) if (r.scene?.state == RunState.DONE && !working.containsKey(r.id)) { if (r.overSince == 0L) r.overSince = nowMs } else r.overSince = 0L
        val now = runs.values.lastOrNull { working.containsKey(it.id) } ?: runs.values.lastOrNull { it.overSince == 0L || !settings.cleanUp || nowMs - it.overSince < FAREWELL_MS }
        shown = now
        scene = now?.scene
        if (now != null) call(now)
    }

    /** The chart shows [market] now. Gives the cursors of the research on it, and lets the owner's pace count. */
    fun look(nowMs: Long, market: LiveMarket, wide: Boolean = false) {
        val now = shown
        val s = now?.scene
        val here = settings.liveView && s?.market?.sameAs(market) == true
        cursors = if (!here || !settings.cursors || s?.state == RunState.DONE) emptyList() else now!!.director.cursors(nowMs, settings.cursorCount, wide)
        if (here) working[now!!.id]?.pace?.watch(WATCH_MS)
    }

    private fun take(e: ResearchEvent, nowMs: Long) {
        // A run that starts again becomes the newest one.
        if (e.kind == ResearchEventKind.RESEARCH_STARTED) runs.remove(e.runId)
        val run = runs.getOrPut(e.runId) { Run(e.runId, working[e.runId]?.byOwner ?: false) }
        run.scene = LiveScene.after(run.scene, listOf(e))
        run.director.accept(e, nowMs)
        if (e.kind in TO_SEE) run.asked = true
    }

    /** Brings the chart to the front once for a run, and shows each of its markets once. The owner may leave again. */
    private fun call(run: Run) {
        val s = run.scene ?: return
        if (!mayShow(run.id, null) || !settings.liveView || !settings.openChart || !run.byOwner || !run.asked || s.state == RunState.DONE) return
        val market = s.market ?: return
        if (run.opened?.sameAs(market) == true) return
        val first = run.opened == null
        run.opened = market
        if (first) chartCalls++
        if (market.datasetId.isNotEmpty()) openMarket(market, s.toMs)
    }

    /** Moves the chart to the bars that are tested now, unless the owner took it. */
    fun follow(terminal: TerminalController, nowMs: Long) {
        val s = scene ?: return
        if (!mayShow(s.runId, terminal)) return
        val hands = terminal.movesByHand
        if (following?.first != s.runId) { following = s.runId to hands; follows = true }
        if (follows && following?.second != hands) follows = false
        if (!follows || !settings.liveView || !settings.camera || terminal.state.replayAsOfMs != null || nowMs - cameraAt < CAMERA_REST_MS) return
        if (s.market?.sameAs(terminal.liveMarket()) != true) return
        val next = LiveCamera.next(s, terminal.shownPeriod(), terminal.barMs(), settings.pace) ?: return
        cameraAt = nowMs
        terminal.followPeriod(next.fromMs, next.toMs)
    }

    /** The owner gives the chart back to the research. */
    fun followAgain(terminal: TerminalController) { following = scene?.let { it.runId to terminal.movesByHand }; follows = true; cameraAt = 0L }

    /** Shows the bars from [fromMs] to [toMs] and stays there until the owner follows again. False when the chart has none of them. */
    fun lookAt(terminal: TerminalController, fromMs: Long, toMs: Long): Boolean {
        scene?.let { following = it.runId to terminal.movesByHand }
        follows = false
        return terminal.showPeriod(fromMs, toMs)
    }

    /** The chart is not on the screen any more. */
    fun unseen() { working.values.forEach { it.pace.leave() }; cursors = emptyList() }

    companion object {
        /** The longest time that watching may add to one run. */
        const val HOLD_LIMIT_MS = 180_000L
        private const val WATCH_MS = 700L
        private const val HEAD_START_MS = 1_500L
        private const val FAREWELL_MS = 8_000L
        private const val CAMERA_REST_MS = 700L
        private const val MOST_RUNS = 6
        private val TO_SEE = setOf(ResearchEventKind.DATASET_VALIDATED, ResearchEventKind.CHART_OPENED, ResearchEventKind.DRAWING_CREATED, ResearchEventKind.INDICATOR_ADDED,
            ResearchEventKind.PATTERN_DETECTED, ResearchEventKind.BACKTEST_STARTED, ResearchEventKind.WALK_FORWARD_WINDOW_STARTED)
    }
}

/** Reads the events while the caller is on the screen. [terminal] is given by the chart only: then the camera and the pace follow. */
@Composable
fun LiveResearchPulse(live: LiveResearch, terminal: TerminalController? = null, wide: Boolean = false) {
    var resumed by remember(live, terminal) { mutableStateOf(false) }
    LifecycleResumeEffect(live, terminal) {
        live.viewers.incrementAndGet()
        resumed = true
        onPauseOrDispose {
            resumed = false
            live.viewers.decrementAndGet()
            if (terminal != null) live.unseen()
        }
    }
    if (!resumed) return
    val busy = live.running > 0 || live.scene != null
    LaunchedEffect(live, terminal, wide, busy, live.running) {
        do {
            val now = withFrameMillis { it }
            live.poll(now)
            if (terminal != null && live.visibleOn(terminal)) { live.look(now, terminal.liveMarket(), wide); live.follow(terminal, now) }
            // Only the active chart needs the cursor cadence. Other surfaces show event summaries.
            delay(when {
                live.running == 0 -> REST_MS
                terminal == null || !live.settings.liveView -> SUMMARY_MS
                else -> PULSE_MS
            })
        } while (live.running > 0 || live.scene != null && live.settings.cleanUp)
        live.poll(withFrameMillis { it })
    }
}

private const val PULSE_MS = 30L
private const val SUMMARY_MS = 150L
private const val REST_MS = 500L
