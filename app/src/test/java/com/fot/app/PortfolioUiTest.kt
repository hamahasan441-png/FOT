package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.paper.PaperAccountState
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperOpenPosition
import com.fot.core.autonomous.paper.PaperTradingStore
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Direction
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.risk.PortfolioAnswer
import com.fot.core.p23.risk.PortfolioReading
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.Collections
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class PortfolioUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val day = 86_400_000L
    private val requests: MutableList<String> = Collections.synchronizedList(ArrayList())
    private fun market(symbol: String) = Instrument(InstrumentId(symbol), symbol, symbol, AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val markets = listOf("BTCUSDT", "ETHUSDT", "PAXGUSDT").map(::market)

    /** Ether follows bitcoin and moves twice as far. Gold moves on its own. */
    private fun move(symbol: String, d: Long): Double {
        val common = 0.02 * Random(d * 31).nextGaussian()
        val own = Random(d * 31 + symbol.hashCode()).nextGaussian()
        return when (symbol) { "BTCUSDT" -> common; "ETHUSDT" -> 2 * common + 0.004 * own; else -> 0.01 * own }
    }

    private val exchange = DownloadTransport { r ->
        requests += r.url
        val now = System.currentTimeMillis()
        val query = r.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val body = if (r.url.endsWith("/time")) """{"serverTime":$now}""" else {
            assertEquals("1d", query["interval"])
            val last = (query["endTime"]?.toLong() ?: now) / day
            var price = 100.0
            (last - query.getValue("limit").toInt() + 1..last).joinToString(",", "[", "]") { d ->
                val open = price
                price *= 1 + move(query.getValue("symbol"), d)
                """[${d * day},"$open","${maxOf(open, price)}","${minOf(open, price)}","$price","10",${(d + 1) * day - 1},"1000",10,"5","500","0"]"""
            }
        }
        FetchResponse(200, null, null, null, body.byteInputStream())
    }

    private fun controller(dir: File, live: List<Instrument> = markets): AutonomousController {
        val t = TerminalController(filesDir = dir)
        assertTrue(t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = live.isNotEmpty(), instruments = live)))
        return AutonomousController(filesDir = dir, terminal = t, liveTransport = { exchange })
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }
    private fun AutonomousController.reading(): PortfolioReading = (portfolio.read() as PortfolioAnswer.Known).reading

    /** A saved session with an open position worth [exposure] of its 10,000. */
    private fun save(dir: File, symbol: String, direction: Direction, exposure: Double, timeframe: String = "1H") {
        val position = PaperOpenPosition("p", symbol, direction, "d", 1, 2, 1L, 100.0, 90.0, 90.0, 120.0, exposure / 100, exposure / 100, 0.0, 10.0, 100.0,
            worstPrice = 100.0, bestPrice = 100.0, lastExitPrice = 0.0, entryRegime = "TREND", riskStatusAtEntry = RiskState.PASS, templateId = "t", templateVersion = "v1",
            strategyId = "s", strategyVersion = "1", entryWhy = "", supportingEvidence = emptyList(), counterEvidence = emptyList(), invalidation = "")
        assertTrue(PaperTradingStore(File(File(dir, "p2.2").apply { mkdirs() }, "paper_session_${symbol}_$timeframe.json".lowercase())).save(PaperEngineSnapshot(strategyId = "s", strategyVersion = "1", templateId = "t", templateVersion = "v1",
            symbol = symbol, timeframeLabel = timeframe, feedLabel = "live", dataIsSynthetic = false, nextBarIndex = 3, startIndex = 0, paused = true,
            account = PaperAccountState(10_000.0, 10_000.0, 0.0, 0.0, 10_000.0, 10_000.0, 10_000.0, 0L, 0.0, 0.0, exposure), position = position)))
    }

    @Test
    fun theOwnerSeesWhichMarketsAreOneRiskAndMasterAiSaysTheSame() {
        val c = controller(temp.newFolder())
        rule.setContent { FotTheme { QuantOsScreen(controller = c, section = QuantDestination.RISK) } }
        rule.waitForIdle()
        assertTrue("nothing is asked before the owner wants it", requests.none { "1d" in it })
        click("portfolio_measure")
        waitUntil { !c.portfolio.loading && c.portfolio.answer != null }
        val r = (c.portfolio.answer as PortfolioAnswer.Known).reading
        assertFalse(r.held)
        assertEquals(90, r.days)
        assertEquals("ETHUSDT", r.holdings.first().symbol)
        assertTrue("${r.closest}", r.closest.third > 0.98 && setOf(r.closest.first, r.closest.second) == setOf("BTCUSDT", "ETHUSDT"))
        rule.onNodeWithTag("portfolio_ETHUSDT").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("BTCUSDT and ETHUSDT", substring = true).assertExists()
        rule.onNodeWithText("unrelated markets of 3", substring = true).assertExists()

        val asked = requests.size
        c.chat.send("Do my markets move together?")
        waitUntil { !c.chat.busy && c.chat.messages.lastOrNull()?.fromOwner == false }
        val answer = c.chat.messages.last()
        assertTrue(answer.text, "your 3 live markets carry the risk of about" in answer.text && "comes from ETHUSDT" in answer.text)
        assertEquals(3, answer.evidence.size)
        assertEquals("the bars of today are asked once", asked, requests.size)
    }

    @Test
    fun openPositionsCountWithTheirAmountAndSide() {
        val dir = temp.newFolder()
        save(dir, "BTCUSDT", Direction.LONG, 8_000.0)
        save(dir, "ETHUSDT", Direction.SHORT, 4_000.0)
        val r = controller(dir).reading()
        assertTrue(r.held)
        assertEquals(mapOf("BTCUSDT" to 0.4, "ETHUSDT" to -0.2), r.holdings.associate { it.symbol to it.weight })
        assertTrue("a short of the market that moves twice as far offsets most of it", r.volatility < 0.2 * r.unrelated)

        // A second session on the same market adds to it.
        save(dir, "BTCUSDT", Direction.LONG, 6_000.0, "4H")
        assertEquals(14_000.0 / 30_000, controller(dir).reading().holdings.single { it.symbol == "BTCUSDT" }.weight, 1e-12)

        // One open position is no portfolio, so the live markets are read.
        val one = temp.newFolder()
        save(one, "BTCUSDT", Direction.LONG, 8_000.0)
        assertFalse(controller(one).reading().held)
    }

    @Test
    fun aReplayReadsOnlyDaysThatWereOverThen() {
        val dir = temp.newFolder()
        save(dir, "BTCUSDT", Direction.LONG, 8_000.0)
        save(dir, "ETHUSDT", Direction.LONG, 4_000.0)
        val c = controller(dir)
        assertTrue(c.reading().held)
        c.terminal.toggleReplay()
        val asOf = c.activeSeries().candles.last().openTimeEpochMs + c.activeSeries().timeframe.minutes * 60_000L
        val r = c.reading()
        assertFalse("positions of today do not belong to the past", r.held)
        assertTrue(r.lastDayMs + day <= asOf)
        assertTrue(r.lastDayMs + 2 * day > asOf)
    }

    @Test
    fun aMissingMarketOrNetworkIsSaid() {
        val c = controller(temp.newFolder(), markets.take(1))
        rule.setContent { FotTheme { QuantOsScreen(controller = c, section = QuantDestination.RISK) } }
        click("portfolio_measure")
        waitUntil { c.portfolio.answer != null }
        rule.onNodeWithTag("portfolio_message").performScrollTo().assertTextContains("at least two live markets", substring = true)
        val off = controller(temp.newFolder())
        off.live.setEnabled(false)
        assertTrue((off.portfolio.read() as PortfolioAnswer.None).reason, "switched off" in (off.portfolio.read() as PortfolioAnswer.None).reason)
    }
}
