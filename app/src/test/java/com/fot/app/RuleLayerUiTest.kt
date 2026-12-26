@file:OptIn(com.fot.core.autonomous.evolution.ConfirmationDialogOnly::class)

package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.evolution.ForwardTest
import com.fot.core.p23.qx.evolution.PaperRun
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.evolution.forwardTests
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.OwnerApproval
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** §18: the approved rule of a market draws its signals on the live chart, as its own layer, and stops when it is not trusted. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class RuleLayerUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val hour = 3_600_000L
    private val now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2

    private fun app(dir: File): Pair<TerminalController, AutonomousController> {
        val t = TerminalController(filesDir = dir, wallClockMs = { now })
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc)))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { binanceAnswers { now } })
        val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 600)
        c.live.received(feed.step(t.liveWanted()).updates, feed.clockOffsetMs)
        return t to c
    }

    /** A version of the BTCUSDT 1H rule as the research makes it, through every gate and the owner's approval. */
    private fun promoted(c: AutonomousController, knownTo: Long, version: String): String {
        val store = c.versionStore
        val base = ResearchStrategyFactory.baseTrend()
        // The waves of the test exchange are smooth, so the rule trades the swing: in above EMA(20), out below it.
        val ema20 = Operand.IndicatorValue("ema", "ema", mapOf("period" to 20.0))
        val definition = base.copy(
            id = StrategyEvolution.strategyId("BTCUSDT", Timeframe.H1), version = version, name = "BTCUSDT 1H: trend", supportedTimeframes = setOf(Timeframe.H1),
            entryRules = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_ABOVE, ema20), exitRules = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_BELOW, ema20), invalidationRules = null,
        )
        val params = mapOf(StrategyEvolution.PLAN to "plan-$version", StrategyEvolution.KNOWN_TO to knownTo.toString(), "maxBarsInTrade" to "40")
        val id = (store.createDraftVersion(definition, "test", listOf("test"), parametersNew = params, nowMs = now) as VersionStoreResult.Ok).record.versionId
        fun ev(kind: String, verdict: String) = EvidenceRef(kind, "$kind-$version", "$kind passed", true, verdict, createdAtEpochMs = now)
        assertTrue(store.submitCandidate(id, now) is VersionStoreResult.Ok)
        assertTrue(store.recordBacktest(id, ev("BACKTEST", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordWalkForward(id, ev("WALK_FORWARD", "RESEARCH_SUPPORTED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordOutOfSample(id, ev("OUT_OF_SAMPLE", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordPaperForward(id, ev("PAPER_FORWARD", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordRiskReview(id, ev("RISK_VALIDATION", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordCriticReview(id, ev("CRITIC_REVIEW", "APPROVE"), now) is VersionStoreResult.Ok)
        assertTrue(store.submitForHumanApproval(id, OwnerApproval("owner-1", now, "APPROVAL-$version"), now) is VersionStoreResult.Ok)
        val token = HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, id, "owner-1", "PROMOTE", 1, now)!!
        assertTrue(store.promoteApprovedVersion(id, token, now) is VersionStoreResult.Ok)
        return id
    }

    private fun exists(tag: String): Boolean {
        mainTurn()
        return rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun until(what: String, done: () -> Boolean) {
        rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }
        rule.waitForIdle()
        assertTrue(what, done())
    }

    private fun said(tag: String): String {
        mainTurn()
        val node = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().single()
        return node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun theApprovedRuleDrawsItsSignalsOnNewBarsAndStopsAfterAWorseTest() {
        val dir = temp.newFolder()
        val (t, c) = app(dir)
        val bars = t.candlesFor(0)
        assertTrue("bars: ${bars.size}", bars.size >= 500)
        val knownTo = bars[bars.size - 300].openTimeEpochMs
        val id = promoted(c, knownTo, "abc")
        rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }
        rule.waitForIdle()

        until("the chip of the approved rule") { exists("chart_rule_chip") }
        val chip = said("chart_rule_chip")
        assertTrue(chip, chip.startsWith("Approved rule BTCUSDT 1H: trend, version abc."))
        val view = t.ruleLayer(t.state.activePane())
        assertNotNull(view)
        assertTrue(view!!.text, view.drawn && view.fromMs == knownTo)
        assertTrue(view.text, view.trades.isNotEmpty())
        assertTrue("its trades come from bars that its research never read", view.trades.all { it.entry.timeMs >= knownTo })
        assertTrue("the signals of the rule are drawn", exists("chart_rule_layer"))
        assertTrue(said("chart_rule_layer").contains("on bars that its research never read"))

        tap("chart_rule_chip")
        assertTrue(said("chart_rule_text"), said("chart_rule_text").contains("no order leaves the phone"))
        tap("chart_rule_toggle")
        assertTrue("hidden by the owner", !exists("chart_rule_layer") && exists("chart_rule_chip"))
        tap("chart_rule_toggle")
        assertTrue(exists("chart_rule_layer"))

        // A worse test of this version on new bars stops its signals, with the reason. The version itself stays promoted.
        val store = forwardTests(File(dir, "p2.2/forward-tests"))
        assertNotNull(store.add(worse(id, bars.last().openTimeEpochMs)))
        c.rules.load()
        until("the stopped rule") { t.ruleLayer(t.state.activePane())?.state == "Stopped" }
        assertTrue("nothing of it is drawn", !exists("chart_rule_layer"))
        assertTrue(said("chart_rule_chip").endsWith("Stopped"))
        assertTrue(t.ruleLayer(t.state.activePane())!!.text.contains("was worse than the simple trend rule"))
        assertEquals(com.fot.core.autonomous.evolution.PromotionState.PROMOTED, c.versionStore.find(id)!!.state)
    }

    @Test
    fun aMarketWithoutAnApprovedRuleShowsNoChip() {
        val (t, _) = app(temp.newFolder())
        rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }
        rule.waitForIdle()
        assertTrue(!exists("chart_rule_chip") && !exists("chart_rule_layer"))
    }

    private fun worse(versionId: String, atMs: Long) = ForwardTest(
        strategyId = StrategyEvolution.strategyId("BTCUSDT", Timeframe.H1), versionId = versionId, opponentId = "", look = 1, datasetId = "d", fingerprint = "f",
        fromMs = atMs - 100 * hour, toMs = atMs, bars = 100, rMultiples = listOf(-1.0, -1.0), regimes = emptyMap(),
        returnPct = -2.0, opponentPct = 1.0, holdPct = 0.0, mean = -1.0, low = -1.5, high = -0.5, difference = -3.0, differenceLow = -4.0, differenceHigh = -2.0,
        outcome = ForwardOutcome.WORSE, reason = "", paper = PaperRun(0, 0.0, 0.0, 0, true, ""), atMs = atMs,
    )
}
