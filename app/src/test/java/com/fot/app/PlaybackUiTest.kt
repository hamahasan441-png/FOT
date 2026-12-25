package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.fot.core.charts.engine.ChartMode
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.PlaySetting
import com.fot.feature.workspace.terminal.PlayStep
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The owner runs a test from below the chart and watches it bar by bar (V5-DEC-15). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class PlaybackUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()
    private lateinit var c: TerminalController
    private val tried = ArrayList<StrategyDefinition>()

    private fun start(still: Boolean = true) {
        c = TerminalController(filesDir = temp.newFolder(), persist = false)
        c.onStrategiesTried = { tried += it; null }
        // A rule that trades on the demo bars.
        c.selectStrategy(c.strategies().first { s -> c.runBacktest(s.id); (c.backtest?.report?.trades?.size ?: 0) >= 2 }.id)
        tried.clear()
        rule.setContent { FotTheme { FotWindowClassProvider(reduceMotionPreference = still) { ChartTerminalScreen(controller = c) } } }
        rule.waitForIdle()
    }

    private fun tap(tag: String) { rule.onNodeWithTag(tag).performClick(); rule.waitForIdle() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun text(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
    private fun fact(tag: String) = rule.onNodeWithTag("playback_fact_$tag").fetchSemanticsNode().config[SemanticsProperties.Text].last().text
    private fun cursor() = rule.onNodeWithTag("chart_playback_layer", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    private fun quick(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitUntil(30_000) { c.testing == null && (c.player != null || c.playNotice != null) }
        rule.waitForIdle()
    }

    @Test
    fun aBacktestPlaysOnTheChartAndHidesWhatComesLater() {
        start()
        val all = c.candlesFor(0).size
        assertEquals(0, count("playback_deck"))
        quick("chart_quick_backtest")
        val player = c.player!!
        assertEquals("one rule, one trial", 1, tried.size)
        assertFalse("Reduce Motion waits for the owner", player.playing)
        rule.onNodeWithTag("playback_deck").assertIsDisplayed()
        assertEquals("the deck takes the place of the quick actions", 0, count("chart_quick_actions"))
        assertEquals("and of the replay banner", 0, count("terminal_replay_banner"))
        assertTrue(c.candlesFor(0).size < all)
        assertEquals(0, c.tradeOverlays(c.state.activePane()).size)
        assertEquals("+0.00 %", fact("result"))

        tap("playback_trade_next")
        assertEquals("Engine: Signal", cursor())
        assertTrue(text("playback_says").contains("entry rule is met"))
        assertEquals("the trade does not exist yet", 0, c.tradeOverlays(c.state.activePane()).size)
        tap("playback_bar_next")
        assertEquals("Engine: Fill", cursor())
        val open = c.tradeOverlays(c.state.activePane()).single()
        assertNull("its end is not known", open.exit)
        assertEquals(open.tradeId, c.selectedTradeId)
        val exit = player.run.trades[0].exitAt
        rule.onNodeWithTag("playback_tape").performSemanticsAction(SemanticsActions.SetProgress) { it(exit.toFloat()) }
        rule.waitForIdle()
        assertEquals(PlayStep.EXIT, player.frame.step)
        assertEquals("1", fact("closed"))
        assertNotNull(c.tradeOverlays(c.state.activePane()).single().exit)

        rule.onNodeWithTag("playback_tape").performSemanticsAction(SemanticsActions.SetProgress) { it((player.run.size - 1).toFloat()) }
        rule.waitForIdle()
        val metrics = c.backtest!!.report.metrics!!
        assertEquals(String.format(java.util.Locale.ROOT, "%+.2f %%", metrics.totalReturnPct), fact("result"))
        assertEquals("${metrics.tradeCount}", fact("closed"))
        assertTrue(text("playback_says").startsWith("Finished"))

        tap("playback_close")
        assertNull(c.player)
        assertNull("the chart is whole again", c.state.replayAsOfMs)
        assertEquals(all, c.candlesFor(0).size)
        assertEquals(1, count("chart_quick_actions"))
    }

    @Test
    fun itPlaysByItselfAndStopsWhenTheOwnerMovesTheChart() {
        start(still = false)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("chart_quick_backtest").performClick()
        val end = System.currentTimeMillis() + 30_000
        while (c.player == null) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); assertTrue(System.currentTimeMillis() < end); Thread.sleep(10) }
        val player = c.player!!
        assertTrue(player.playing)
        rule.mainClock.advanceTimeBy(1_500)
        val before = player.at
        assertTrue("it moved to $before", before > 2)
        tap("playback_speed")
        assertEquals(16, player.speed)
        rule.mainClock.advanceTimeBy(1_500)
        assertTrue("faster: ${player.at}", player.at - before > before)
        rule.runOnIdle { c.panViewport(0, c.state.activePane(), c.candlesFor(0).size, -20) }
        rule.mainClock.advanceTimeBy(500)
        assertFalse(player.playing)
        val rest = player.at
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals(rest, player.at)
    }

    @Test
    fun aWalkForwardShowsLearningThenUnseenBars() {
        start()
        quick("chart_quick_walkforward")
        val player = c.player!!
        assertEquals("every setting that is compared counts as tried", PlaySetting.ALL.size, tried.toSet().size)
        assertEquals("Learner: 1 of 9", cursor())
        assertEquals(1, count("playback_settings"))
        assertEquals(0, count("playback_steps"))
        rule.runOnIdle { c.playAt(8) }
        rule.waitForIdle()
        assertTrue(text("playback_says"), text("playback_says").startsWith("Learning is done"))
        tap("playback_bar_next")
        assertTrue(cursor(), cursor().startsWith("Tester"))
        assertEquals(1, count("playback_steps"))
        assertEquals("the end alone tells how it went", 0, count("playback_promise"))
        rule.runOnIdle { c.playAt(player.run.size - 1) }
        rule.waitForIdle()
        assertEquals(1, count("playback_promise"))
        assertEquals(String.format(java.util.Locale.ROOT, "%+.2f %%", c.walkForward!!.aggregate.compoundedOutOfSampleReturnPct), fact("result"))
    }

    @Test
    fun anotherMarketOrBarSizeEndsTheRunAndAPracticeAfterItIsAnOrdinaryReplay() {
        start()
        quick("chart_quick_backtest")
        rule.runOnIdle { c.updateActivePane(timeframeLabel = "5m") }
        rule.waitForIdle()
        assertNull(c.player)
        assertEquals(0, count("playback_deck"))
        rule.runOnIdle { c.exitReplay() }
        rule.waitForIdle()
        rule.onNodeWithTag("chart_quick_practice").performScrollTo().performClick()
        rule.waitForIdle()
        assertNull(c.player)
        assertEquals(1, count("terminal_replay_banner"))
        // A run that starts during a replay sees only the bars of that replay, and gives them back.
        val asOf = c.state.replayAsOfMs
        val known = c.candlesFor(0).size
        quick("chart_quick_backtest")
        val player = c.player
        if (player != null) {
            assertTrue(player.run.lastMs <= asOf!!)
            tap("playback_close")
        }
        assertEquals(asOf, c.state.replayAsOfMs)
        assertEquals(known, c.candlesFor(0).size)
    }

    @Test
    fun theQuickActionsOpenPanelsAndLayers() {
        start()
        rule.onNodeWithTag("chart_quick_strategy").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("STRATEGIES", c.focusPanel)
        rule.onNodeWithTag("terminal_backtest_watch").performScrollTo().performClick()
        rule.waitForIdle()
        assertNotNull(c.player)
        assertNull("the panel makes room for the chart", c.focusPanel)
        tap("playback_close")
        val before = c.isLayerVisible("smc_evidence")
        rule.onNodeWithTag("chart_quick_structure").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(!before, c.isLayerVisible("smc_evidence"))
    }

    @Test
    fun aResultThatCouldNotBeCountedSaysSoBesideTheRun() {
        start()
        assertEquals(0, count("playback_warning"))
        c.onStrategiesTried = { "This result could not be counted as a trial." }
        quick("chart_quick_backtest")
        assertEquals("This result could not be counted as a trial.", text("playback_warning"))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun aQuickActionOpensThePanelBesideTheChartOfAWideWorkspace() {
        start()
        rule.runOnIdle { c.setMode(ChartMode.WORKSPACE); c.updateWorkspace { it.copy(rightCollapsed = true) } }
        rule.waitForIdle()
        fun state() = rule.onNodeWithTag("chart_quick_plan").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("Not selected", state())
        tap("chart_quick_plan")
        assertEquals("TRADE_PLANNING" to false, c.workspace.rightPanel to c.workspace.rightCollapsed)
        assertEquals("Selected", state())
        rule.runOnIdle { c.updateWorkspace { it.copy(rightCollapsed = true) } }
        rule.waitForIdle()
        assertEquals("the chip follows the panel", "Not selected", state())
    }

    /** Every text of the deck that is cut off, as "tag or text". */
    private fun cut(): List<String> = rule.onAllNodes(hasAnyAncestor(hasTestTag("playback_deck")) and hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
        val found = ArrayList<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        node.config[SemanticsProperties.Text].single().text.takeIf { found.any { it.multiParagraph.didExceedMaxLines || it.layoutInput.maxLines == 1 && it.multiParagraph.maxIntrinsicWidth > it.size.width + 1f } }
    }

    private fun draw() {
        rule.runOnIdle { rule.activity.window.decorView.let { view -> view.draw(Canvas(Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888))) } }
        rule.waitForIdle()
    }

    /** Draws each kind of place and finds texts that do not fit. */
    private fun everyPlaceFits() {
        start()
        for (kind in listOf("chart_quick_backtest", "chart_quick_walkforward")) {
            quick(kind)
            val run = c.player!!.run
            val trade = run.trades.first()
            val places = listOf(0, 4, 8, 9, trade.signalAt, trade.entryAt, trade.entryAt + 1, trade.exitAt, run.size / 2, run.size - 1).filter { it < run.size }
            for (at in places) {
                rule.runOnIdle { c.playAt(at) }
                rule.waitForIdle()
                assertEquals("$kind at $at: ${c.player!!.frame.step}", emptyList<String>(), cut())
                draw()
            }
            val chart = rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().boundsInRoot
            val root = rule.onNodeWithTag("chart_terminal_screen").fetchSemanticsNode().boundsInRoot
            println("$kind: chart ${(chart.height / root.height * 100).toInt()} % of the screen while it plays")
            assertTrue("the chart keeps the larger part", chart.height >= root.height * 0.5f)
            tap("playback_close")
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun everyTextFitsOnANarrowPhone() = everyPlaceFits()

    @Test
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    fun everyTextFitsWithLargeType() = everyPlaceFits()

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun everyTextFitsOnATablet() = everyPlaceFits()
}
