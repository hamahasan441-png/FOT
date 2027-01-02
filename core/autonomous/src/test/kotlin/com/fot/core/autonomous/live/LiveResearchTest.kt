package com.fot.core.autonomous.live

import com.fot.core.autonomous.P22TestFixtures
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.live.ResearchEventKind.*
import com.fot.core.autonomous.research.ResearchStrategyFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveResearchTest {
    @get:Rule val folder = TemporaryFolder()
    private val series = P22TestFixtures.series(count = 400)
    private val request = BacktestLabRequest(ResearchStrategyFactory.baseTrend(), series)

    private fun walk() = WalkForwardOptimizer.run(WalkForwardOptimizationRequest(listOf(WalkForwardVariant("base", ResearchStrategyFactory.baseTrend())), series,
        WalkForwardConfig(inSampleBars = 100, testBars = 40, trainValidationRatios = listOf(0.7), minTrades = 1, minEvaluatedWindows = 1)))

    private fun same(a: BacktestLabReport, b: BacktestLabReport) {
        assertEquals(a.trades, b.trades)
        assertEquals(a.equityCurve, b.equityCurve)
        assertEquals(a.metrics, b.metrics)
    }

    @Test fun a_watched_and_slowed_test_gives_the_result_of_a_fast_one() {
        val alone = BacktestLabEngine.run(request)
        val events = ResearchEvents()
        same(alone, ResearchProbe.within(events, "turbo") { BacktestLabEngine.run(request) })
        val pace = PaceControl().apply { pace = ResearchPace.FAST; watch(60_000) }
        val held = ResearchProbe.within(events, "visual", pace = pace) { same(alone, BacktestLabEngine.run(request)); ResearchProbe.heldMs() }
        assertTrue("the slow run waited $held ms", held in 200L..4_000L)
        assertNull(ResearchProbe.current())
        assertEquals(0L, ResearchProbe.heldMs())
    }

    @Test fun every_trade_of_the_engine_is_an_event_with_its_place() {
        val events = ResearchEvents()
        val report = ResearchProbe.within(events, "r") { BacktestLabEngine.run(request) }
        assertTrue(report.trades.isNotEmpty())
        val said = events.since(0)
        val closed = said.filter { it.kind == TRADE_CLOSED }
        assertEquals(report.trades.map { listOf(it.entryTimeMs, it.exitTimeMs, it.entryPrice, it.exitPrice, it.rMultiple) }, closed.map { listOf(it.fromMs, it.toMs, it.price, it.toPrice, it.values["r"]) })
        assertEquals(report.trades.size, said.count { it.kind == TRADE_OPENED })
        assertEquals(series.live, closed.first().market)
        val scene = LiveScene.after(null, said)!!
        assertEquals(report.trades.size, scene.closed)
        assertEquals(report.trades.sumOf { it.rMultiple }, scene.totalR, 1e-9)
        assertEquals(report.equityCurve.last(), scene.test!!.equity.last(), 1e-6)
        assertTrue(scene.test!!.done)
    }

    @Test fun nothing_is_slowed_while_nobody_looks_or_after_a_stop() {
        val pace = PaceControl().apply { pace = ResearchPace.SLOW }
        assertEquals(0L, ResearchProbe.within(ResearchEvents(), "a", pace = pace) { BacktestLabEngine.run(request); ResearchProbe.heldMs() })
        pace.watch(60_000)
        assertEquals(0L, ResearchProbe.within(ResearchEvents(), "b", pace = pace, running = { false }) { BacktestLabEngine.run(request); ResearchProbe.heldMs() })
        val held = ResearchProbe.within(ResearchEvents(), "c", pace = pace, holdLimitMs = 100) { BacktestLabEngine.run(request); ResearchProbe.heldMs() }
        assertTrue("held $held ms", held in 100L..250L)
    }

    @Test fun a_walk_forward_shows_each_window_and_only_the_test_bars_as_trades() {
        val events = ResearchEvents()
        val alone = walk()
        val report = ResearchProbe.within(events, "w") { walk() }
        assertEquals(alone, report)
        val folds = report.ratioReports.single().folds
        val said = events.since(0)
        assertEquals(folds.size, said.count { it.kind == WALK_FORWARD_WINDOW_STARTED })
        assertEquals(folds.size, said.count { it.kind == WALK_FORWARD_WINDOW_COMPLETED })
        // Training, the check and the repeats of the overfitting test are counted and not drawn.
        assertEquals(folds.count { it.testReport != null }, said.count { it.kind == BACKTEST_STARTED })
        val scene = LiveScene.after(null, said)!!
        assertEquals(folds.size, scene.windows.size)
        assertEquals(folds.map { it.testReport != null }, scene.windows.map { it.phase == WindowPhase.TESTED })
        for (w in scene.windows) assertTrue(w.trainToMs < w.testFromMs)
        // A window is frozen before its first test bar.
        for (w in said.filter { it.kind == WALK_FORWARD_WINDOW_COMPLETED && it.values["tested"] == 1.0 }) {
            val frozen = said.single { it.kind == WALK_FORWARD_WINDOW_FROZEN && it.subject == w.subject }
            val test = said.first { it.kind == BACKTEST_STARTED && it.seq > frozen.seq }
            assertTrue(test.seq < w.seq && test.fromMs == w.values["testFromMs"]!!.toLong())
        }
    }

    @Test fun a_fixed_rule_learns_nothing_before_a_window_and_says_so() {
        val events = ResearchEvents()
        val report = ResearchProbe.within(events, "f") { WalkForwardOptimizer.run(WalkForwardOptimizationRequest(listOf(WalkForwardVariant("base", ResearchStrategyFactory.baseTrend())), series,
            WalkForwardConfig(inSampleBars = 200, testBars = 40, trainValidationRatios = listOf(0.7), minTrades = 1, minEvaluatedWindows = 1, tradesPerTest = 2), fixedRule = true)) }
        val said = events.since(0)
        val began = said.filter { it.kind == WALK_FORWARD_WINDOW_STARTED }
        assertEquals(report.ratioReports.single().folds.size, began.size)
        assertTrue(began.joinToString { it.text }, began.isNotEmpty() && began.none { "Trains" in it.text })
        val scene = LiveScene.after(null, said.takeWhile { it != began.first() } + began.first())!!
        assertTrue(scene.window!!.fixed && scene.window!!.phase == WindowPhase.CHECK)
        assertTrue(LiveScene.after(null, said)!!.windows.all { it.fixed && it.phase == WindowPhase.TESTED && it.version == "base" })
    }

    @Test fun a_search_shows_what_was_tried_and_goes_on_after_a_stop() {
        val events = ResearchEvents(nowMs = { 1L })
        fun tried(round: Int, number: Int, t: Double?, kept: Boolean = false) = events.publish { seq, at ->
            ResearchEvent(seq, "run", STRATEGY_TRIED, ResearchRole.MATH, at, text = "strategy $number",
                values = mapOf("round" to round.toDouble(), "number" to number.toDouble(), "planned" to 40.0) + (t?.let { mapOf("t" to it, "kept" to if (kept) 1.0 else 0.0) } ?: emptyMap()))
        }
        tried(1, 1, 0.5, kept = true); tried(1, 2, null); tried(1, 3, -1.0)
        val first = LiveScene.after(null, events.since(0))!!
        assertEquals(LiveSearch(1, 3, 40, 1, 0.5, "strategy 3", listOf(0.5, -1.0)), first.search)
        assertTrue("hundreds of tries are no notes", first.notes.isEmpty())
        // The app was closed and the search went on with its eleventh strategy. The second search begins anew.
        assertEquals(11, LiveScene.after(null, listOf(tried(1, 11, 2.0)))!!.search!!.tried)
        assertEquals(LiveSearch(2, 1, 40, 1, 0.1, "strategy 1", listOf(0.1)), LiveScene.after(first, listOf(tried(2, 1, 0.1, kept = true)))!!.search)
    }

    @Test fun a_full_list_drops_the_oldest_flow_and_counts_it() {
        val kept = ArrayList<ResearchEvent>()
        val events = ResearchEvents(flowCapacity = 10, milestoneCapacity = 5, keep = kept::add)
        ResearchProbe.within(events, "x") {
            repeat(30) { ResearchProbe.current()!!.emit(BARS_TESTED, "t") }
            repeat(8) { ResearchProbe.current()!!.emit(HYPOTHESIS_CREATED, text = "$it") }
        }
        assertEquals(15, events.since(0).size)
        assertEquals(20L to 3L, events.dropped)
        assertEquals("the journal has every step", 8, kept.size)
        assertEquals(38L, events.latest)
        assertEquals(listOf(37L, 38L), events.since(36).map { it.seq })
    }

    @Test fun a_journal_that_cannot_be_written_never_stops_research() {
        val events = ResearchEvents(keep = { error("disk full") })
        same(BacktestLabEngine.run(request), ResearchProbe.within(events, "x") { BacktestLabEngine.run(request) })
    }

    @Test fun the_journal_survives_a_restart_and_a_cut_line() {
        val dir = folder.newFolder()
        val journal = ResearchJournal(dir, maxRuns = 2, maxLines = 4)
        val events = ResearchEvents(keep = journal::append)
        ResearchProbe.within(events, "mission:1") { repeat(6) { ResearchProbe.current()!!.emit(STAGE_STARTED, text = "step $it") } }
        journal.flush()
        val file = dir.listFiles()!!.single()
        file.appendText("{\"seq\":9,")
        val read = ResearchJournal(dir).read("mission:1")
        assertEquals(4, read.size)
        assertEquals("step 0", read.first().text)
        assertTrue(read.last().text.contains("full"))
    }

    // ---- Cursors

    private fun event(seq: Long, kind: ResearchEventKind, role: ResearchRole, time: Long? = 1_000L * seq, price: Double? = 1.0, subject: String = "", market: LiveMarket? = series.live, values: Map<String, Double> = emptyMap()) =
        ResearchEvent(seq, "r", kind, role, 0L, market, subject, time, time, price, text = "$kind $seq", values = values)

    @Test fun there_is_a_cursor_only_for_a_role_that_works() {
        val d = CursorDirector(dwellMs = 100, lingerMs = 1_000)
        assertEquals(emptyList<ResearchCursor>(), d.cursors(0, CursorCount.SIX))
        d.accept(event(1, STAGE_STARTED, ResearchRole.STRUCTURE), 0)
        d.accept(event(2, PATTERN_DETECTED, ResearchRole.PATTERNS), 0)
        assertEquals(listOf(ResearchRole.PATTERNS, ResearchRole.STRUCTURE), d.cursors(10, CursorCount.SIX).map { it.role })
        assertEquals(listOf(ResearchRole.PATTERNS), d.cursors(10, CursorCount.ONE).map { it.role })
        // A step that is still running keeps its cursor. A single finding does not.
        assertEquals(listOf(ResearchRole.STRUCTURE), d.cursors(5_000, CursorCount.SIX).map { it.role })
        d.accept(event(3, STAGE_COMPLETED, ResearchRole.STRUCTURE), 5_000)
        assertEquals(emptyList<ResearchCursor>(), d.cursors(6_500, CursorCount.SIX))
    }

    @Test fun waiting_is_shown_as_waiting_and_the_end_removes_every_cursor() {
        val d = CursorDirector()
        for ((i, r) in ResearchRole.entries.withIndex()) d.accept(event(i + 1L, STAGE_STARTED, r), 0)
        assertEquals(6, d.cursors(1, CursorCount.SIX).size)
        assertEquals(4, d.cursors(1, CursorCount.AUTO).size)
        d.accept(event(20, RESEARCH_WAITING, ResearchRole.MASTER_AI), 2)
        val one = d.cursors(600_000, CursorCount.SIX).single()
        assertEquals(CursorState.WAITING, one.state)
        d.accept(event(21, RESEARCH_COMPLETED, ResearchRole.MASTER_AI), 3)
        assertEquals(emptyList<ResearchCursor>(), d.cursors(600_001, CursorCount.SIX))
    }

    @Test fun fast_events_are_led_through_and_never_pile_up() {
        val d = CursorDirector(dwellMs = 100)
        repeat(50) { d.accept(event(it + 1L, PATTERN_DETECTED, ResearchRole.PATTERNS), 0) }
        val seen = LinkedHashSet<Long>()
        for (t in 0..2_000L step 50) d.cursors(t, CursorCount.ONE).forEach { seen += it.seq }
        assertTrue(seen.size in 2..CursorDirector.MAX_QUEUE)
        assertEquals("the newest place is reached", 50L, seen.last())
        // Bars of a test are followed at once.
        repeat(100) { d.accept(event(100L + it, BARS_TESTED, ResearchRole.VALIDATION, values = mapOf("bar" to it.toDouble(), "bars" to 100.0)), 3_000) }
        assertEquals(199L, d.cursors(3_001, CursorCount.ONE).single().seq)
    }

    @Test fun another_market_takes_the_cursors_with_it() {
        val d = CursorDirector()
        d.accept(event(1, STAGE_STARTED, ResearchRole.STRUCTURE), 0)
        d.accept(event(2, PATTERN_DETECTED, ResearchRole.PATTERNS, market = LiveMarket("BTCUSDT", "1h", "d")), 0)
        assertEquals(listOf(ResearchRole.PATTERNS), d.cursors(1, CursorCount.SIX).map { it.role })
    }

    @Test fun names_never_cover_each_other_and_stay_on_the_chart() {
        val points = List(6) { 300f to 200f }
        val boxes = CursorLabels.place(points, List(6) { 120f to 24f }, 360f, 420f, 8f)
        for (i in boxes.indices) for (j in 0 until i) assertFalse("$i and $j", boxes[i].hits(boxes[j]))
        assertTrue(boxes.all { it.left >= 0 && it.top >= 0 && it.left + it.width <= 360f && it.top + it.height <= 420f })
    }

    @Test fun markets_are_the_same_only_with_the_same_data() {
        val a = LiveMarket("BTCUSDT", "1h", "one")
        assertTrue(a.sameAs(LiveMarket("btcusdt", "1h")))
        assertFalse(a.sameAs(LiveMarket("BTCUSDT", "1h", "two")))
        assertFalse(a.sameAs(LiveMarket("BTCUSDT", "4h", "one")))
        assertFalse(a.sameAs(null))
    }
}
