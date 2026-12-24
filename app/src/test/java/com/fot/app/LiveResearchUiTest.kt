package com.fot.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.live.ResearchPace
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.LiveResearch
import com.fot.feature.workspace.terminal.LocalLiveResearch
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A real test of the engine, seen on the chart while it runs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class LiveResearchUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private lateinit var c: TerminalController
    private lateinit var live: LiveResearch
    private val file by lazy { File(temp.root, "ai-visual.json") }

    private fun start(pace: ResearchPace, liveView: Boolean = true) {
        c = TerminalController(filesDir = temp.newFolder(), persist = false)
        live = LiveResearch(file, File(temp.root, "journal"))
        assertTrue(live.change(live.settings.copy(pace = pace, liveView = liveView)))
        rule.setContent { FotTheme { FotWindowClassProvider(reduceMotionPreference = false) { CompositionLocalProvider(LocalLiveResearch provides live) { ChartTerminalScreen(controller = c) } } } }
        rule.waitForIdle()
        // The engine runs in real time, so the frames do too.
        rule.mainClock.autoAdvance = false
    }

    private fun until(ms: Long, done: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            rule.mainClock.advanceTimeBy(32)
            rule.waitForIdle()
            if (done()) return
            assertTrue("not reached in $ms ms", System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    private fun series() = c.liveMarket().let { m -> MarketSeries(m.symbol, c.state.activePane().timeframe(), c.candlesFor(0)) }
    private fun request() = BacktestLabRequest(ResearchStrategyFactory.baseTrend(), series())
    private fun <T> behind(work: () -> T) = FutureTask(work).also { Thread(it).start() }
    private fun about() = rule.onNodeWithTag("chart_live_layer", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    private fun lines() = (0..1).flatMap { rule.onAllNodesWithTag("chart_ai_line_$it", useUnmergedTree = true).fetchSemanticsNodes() }.map { it.config[SemanticsProperties.Text].single().text }

    private fun same(a: BacktestLabReport, b: BacktestLabReport) {
        assertEquals(a.trades, b.trades)
        assertEquals(a.equityCurve, b.equityCurve)
        assertEquals(a.metrics, b.metrics)
    }

    @Test
    fun aTestIsSeenWhileItRunsAndGivesTheSameResult() {
        start(ResearchPace.NORMAL)
        val alone = BacktestLabEngine.run(request())
        val chart = c.candlesFor(0)
        val run = behind { live.run("r1", "Backtest of the base rule") { BacktestLabEngine.run(request()) } }
        until(8_000) { live.scene?.test?.let { it.bar in 1 until it.bars } == true && about().isNotEmpty() }
        assertTrue(about(), about().startsWith("Works on the chart: "))
        assertTrue("${lines()}", lines().any { it.startsWith("Bar ") && "deepest fall" in it })
        rule.onNodeWithTag("chart_ai_stage").assertExists()
        rule.onNodeWithTag("chart_live_pace").assertExists()

        // A hand on the chart stops the camera, and the owner can give the chart back.
        c.zoomViewport(0, c.state.activePane(), c.candlesFor(0).size, 0.8)
        until(4_000) { !live.follows }
        until(4_000) { rule.onAllNodesWithTag("chart_live_follow").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("chart_live_follow").performSemanticsAction(SemanticsActions.OnClick)
        until(2_000) { live.follows }

        until(20_000) { run.isDone }
        same(alone, run.get())
        assertEquals("the bars never change", chart, c.candlesFor(0))
        // The marks go away by themselves. The steps stay in the journal.
        until(20_000) { rule.onAllNodesWithTag("chart_ai_stage").fetchSemanticsNodes().isEmpty() }
        assertEquals("", about())
        assertTrue(live.journal!!.read("r1").isNotEmpty())
    }

    @Test
    fun aWalkForwardNamesItsWindow() {
        start(ResearchPace.SLOW)
        fun walk() = WalkForwardOptimizer.run(WalkForwardOptimizationRequest(listOf(WalkForwardVariant("base", ResearchStrategyFactory.baseTrend())), series(),
            WalkForwardConfig(inSampleBars = 100, testBars = 40, stepBars = 40, trainValidationRatios = listOf(0.7), minTrades = 1, minEvaluatedWindows = 1)))
        val alone = walk()
        assertTrue("bars ${series().candles.size}: ${alone.ratioReports.single().folds.map { it.validationReason }}", alone.ratioReports.single().folds.any { it.testReport != null })
        val run = behind { live.run("w1", "Walk-forward") { walk() } }
        val seen = mutableSetOf<String>()
        until(30_000) { seen += lines(); run.isDone }
        assertEquals(alone, run.get())
        assertTrue("$seen", seen.any { it.startsWith("Window ") && "of" in it })
        until(5_000) { live.scene?.windows?.size == alone.ratioReports.single().folds.size }
    }

    @Test
    fun withoutTheLiveViewNothingIsShownAndNothingWaits() {
        start(ResearchPace.SLOW, liveView = false)
        val alone = BacktestLabEngine.run(request())
        val run = behind { live.run("r2", "Backtest") { BacktestLabEngine.run(request()) to com.fot.core.autonomous.live.ResearchProbe.heldMs() } }
        until(8_000) { run.isDone && live.scene != null }
        same(alone, run.get().first)
        assertEquals(0L, run.get().second)
        assertEquals("", about())
        rule.onNodeWithTag("chart_ai_stage").assertDoesNotExist()
        // The choice is there after a restart.
        assertFalse(LiveResearch(file).settings.liveView)
        assertEquals(ResearchPace.SLOW, LiveResearch(file).settings.pace)
    }
}
