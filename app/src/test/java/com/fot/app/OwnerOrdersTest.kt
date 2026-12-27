package com.fot.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.LotSize
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.omega.orders.OrderKind
import com.fot.core.p23.omega.orders.OrderSide
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** The paper orders of the owner, from the form to the closed trade. The exchange is made for the test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class OwnerOrdersTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val hour = 3_600_000L
    @Volatile private var now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2
    @Volatile private var online = true
    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false,
        lot = LotSize(0.00001, 0.00001, 9_000.0, now))

    private fun app(dir: File): AutonomousController {
        val served = binanceAnswers { now }
        val t = TerminalController(filesDir = dir, wallClockMs = { now })
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc)))
        return AutonomousController(filesDir = dir, terminal = t, liveTransport = { DownloadTransport { if (online) served.execute(it) else throw IOException("offline") } })
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000L
        while (!done()) { assertTrue("not reached: $what", System.nanoTime() < end); ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        rule.waitForIdle()
    }

    private fun AutonomousController.lookNow() {
        val done = AtomicBoolean()
        orders.look { done.set(true) }
        until("the look") { done.get() }
    }

    private fun AutonomousController.idle(what: String) = until(what) { !orders.working }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun type(tag: String, text: String) { rule.onNodeWithTag(tag).performTextReplacement(text); rule.waitForIdle() }
    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun page(c: AutonomousController) {
        c.selectDestination(QuantDestination.PAPER_TRADING)
        rule.setContent { FotTheme { QuantOsScreen(c) } }
        until("the account") { c.orders.view?.account != null }
    }

    /** A bought position at the price of the made exchange. */
    private fun AutonomousController.buy(stop: String = "49000", target: String = "52000") {
        rule.runOnIdle { orders.draft.symbol = "BTCUSDT"; orders.draft.stop = stop; orders.draft.target = target; orders.largest() }
        idle("the size")
        rule.runOnIdle { orders.check() }
        idle("the check")
        assertTrue(orders.ticket?.result?.stops.toString(), orders.ticket!!.result.allowed)
        rule.runOnIdle { orders.send() }
        idle("the order")
    }

    @Test
    fun anOrderIsCheckedShownSentAndClosedByTheOwner() {
        val c = app(temp.newFolder())
        page(c)
        assertEquals("PAPER", c.orders.badge)
        assertFalse("nothing can be sent before a check", shown("orders_send"))
        rule.runOnIdle { c.orders.draft.symbol = "BTCUSDT" }
        type("orders_stop_price", "49000")
        type("orders_target", "52000")
        click("orders_largest")
        c.idle("the size")
        val size = c.orders.draft.lots.toDouble()
        // Half a percent of 100,000 dollars may be lost at the stop, with fees. The way to it is about 1,005 dollars for one coin.
        assertTrue("$size", size > 0.3 && size * 1005 <= 500)
        click("orders_check")
        c.idle("the check")
        assertTrue(c.orders.ticket!!.result.stops.toString(), shown("orders_send"))
        assertTrue("a check sends nothing", c.orders.view!!.positions.isEmpty() && c.orders.view!!.waiting.isEmpty())
        click("orders_send")
        c.idle("the order")
        val p = c.orders.view!!.positions.single().position
        assertTrue("bought at the ask or worse: ${p.entry}", p.entry >= 50_005)
        assertNull("one check is good for one order", c.orders.ticket)
        assertEquals("PAPER · 1 open, 0 waiting", c.orders.badge)
        click("orders_close_${p.id}")
        assertEquals("the first tap only asks", 1, c.orders.view!!.positions.size)
        click("orders_close_yes_${p.id}")
        c.idle("the close")
        assertTrue(c.orders.view!!.positions.isEmpty())
        val done = c.orders.view!!.closed.single()
        assertTrue("the spread and the fees are lost: ${done.result}", done.result < 0)
        assertTrue(c.orders.view!!.history.size >= 3)
    }

    @Test
    fun aChangeAfterTheCheckNeedsANewCheck() {
        val c = app(temp.newFolder())
        page(c)
        rule.runOnIdle { c.orders.draft.symbol = "BTCUSDT"; c.orders.draft.stop = "49000"; c.orders.draft.target = "52000"; c.orders.draft.lots = "0.1"; c.orders.check() }
        c.idle("the check")
        assertTrue(shown("orders_send"))
        type("orders_size", "0.2")
        assertFalse(shown("orders_send"))
        rule.runOnIdle { c.orders.send() }
        assertTrue(c.orders.view!!.positions.isEmpty())
    }

    @Test
    fun anOrderAboveTheLimitsShowsWhyAndCannotBeSent() {
        val c = app(temp.newFolder())
        page(c)
        rule.runOnIdle { c.orders.draft.symbol = "BTCUSDT"; c.orders.draft.stop = "49000"; c.orders.draft.target = "52000"; c.orders.draft.lots = "3"; c.orders.check() }
        c.idle("the check")
        assertFalse(c.orders.ticket!!.result.allowed)
        assertTrue(shown("orders_reasons"))
        assertFalse(shown("orders_send"))
        rule.runOnIdle { c.orders.send() }
        c.lookNow()
        assertTrue(c.orders.view!!.positions.isEmpty())
    }

    @Test
    fun theStopButtonCancelsWaitingOrdersKeepsPositionsAndStaysAfterARestart() {
        val dir = temp.newFolder()
        val c = app(dir)
        page(c)
        rule.runOnIdle { c.orders.draft.symbol = "BTCUSDT"; c.orders.draft.stop = "48500"; c.orders.draft.target = "52000"; c.orders.draft.kind = OrderKind.LIMIT; c.orders.draft.price = "49500"; c.orders.draft.lots = "0.01"; c.orders.check() }
        c.idle("the check")
        assertTrue(c.orders.ticket!!.result.stops.toString(), c.orders.ticket!!.result.allowed)
        rule.runOnIdle { c.orders.send() }
        c.idle("the order")
        rule.runOnIdle { c.orders.draft.kind = OrderKind.MARKET }
        c.buy()
        assertEquals(1, c.orders.view!!.waiting.size)
        click("orders_stop")
        until("the stop") { c.orders.view?.stopped != null }
        assertTrue(c.orders.view!!.waiting.isEmpty())
        assertEquals("a stop closes no position", 1, c.orders.view!!.positions.size)
        assertEquals("PAPER · orders stopped", c.orders.badge)
        rule.runOnIdle { c.orders.draft.kind = OrderKind.MARKET; c.orders.draft.lots = "0.01"; c.orders.check() }
        c.idle("the check")
        assertFalse(c.orders.ticket!!.result.allowed)

        val again = app(dir)
        again.lookNow()
        assertNotNull("only the owner allows orders again", again.orders.view!!.stopped)
        assertEquals(1, again.orders.view!!.positions.size)
        rule.runOnIdle { again.orders.allowAgain() }
        again.idle("the permission")
        assertNull(again.orders.view!!.stopped)
    }

    @Test
    fun aStopThatWasReachedWhileTheAppWasClosedIsFilledFromTheBars() {
        val dir = temp.newFolder()
        val c = app(dir)
        page(c)
        // So near a stop costs more than a fifth of the risk. It is stopped until the owner allows it.
        rule.runOnIdle { c.orders.draft.symbol = "BTCUSDT"; c.orders.draft.stop = "49850"; c.orders.draft.target = "50700"; c.orders.draft.lots = "0.1"; c.orders.check() }
        c.idle("the check")
        assertEquals(listOf("Costs against the risk"), c.orders.ticket!!.result.stops.map { it.name })
        rule.runOnIdle { c.orders.change(c.orders.view!!.limits.copy(costOfRiskPct = 100.0)) }
        c.idle("the limits")
        c.buy(stop = "49850", target = "50700")
        now += 6 * hour
        val again = app(dir)
        online = false
        again.lookNow()
        assertEquals("without the bars nothing is concluded", 1, again.orders.view!!.positions.size)
        assertNull(again.orders.view!!.positions.single().worth)
        assertTrue(again.orders.view!!.notes.toString(), again.orders.view!!.notes.any { "not known yet" in it })
        online = true
        again.lookNow()
        // The made market falls below 49,850 in its fifth hour, at minute 40, and is above it before.
        val seen = again.orders.view!!
        assertEquals("${seen.notes} ${seen.positions.map { it.position }} ${seen.history.map { it.text }}", 1, seen.closed.size)
        val done = seen.closed.single()
        assertTrue(seen.positions.isEmpty())
        assertEquals("Stop", done.why)
        assertTrue("never better than the stop: ${done.exit}", done.exit <= 49_850 && done.exit > 49_800)
        assertTrue("${done.closedMs}", done.closedMs in (now - 2 * hour)..now)
    }

    @Test
    fun aMarketWithAnOpenPositionStaysInTheLiveList() {
        val c = app(temp.newFolder())
        page(c)
        c.buy()
        rule.runOnIdle { c.live.remove("BTCUSDT") }
        assertEquals(1, c.live.settings.instruments.size)
        assertTrue(c.live.message.orEmpty().contains("Close it first"))
    }

    @Test
    fun theLevelsOfAReadingOnlyFillTheForm() {
        val c = app(temp.newFolder())
        page(c)
        rule.runOnIdle { c.orders.propose("BTCUSDT", up = false, stop = 50_812.34567, target = 48_000.001) }
        assertEquals(OrderSide.SELL, c.orders.draft.side)
        assertEquals("50812.35", c.orders.draft.stop)
        assertEquals("48000", c.orders.draft.target)
        assertEquals("the owner chooses the size", "", c.orders.draft.lots)
        assertNull(c.orders.ticket)
        assertTrue(c.orders.view!!.positions.isEmpty())
    }

    @Test
    fun theOwnerChangesTheLimitsAndAWrongOneIsNotSaved() {
        val dir = temp.newFolder()
        val c = app(dir)
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, setOf(SettingsCategory.PAPER)) } } }
        until("the limits") { c.orders.view != null }
        rule.waitForIdle()
        type("limit_risk", "0")
        assertTrue(shown("limits_problem"))
        type("limit_risk", "0.25")
        type("limit_costs", "150")
        assertTrue("costs above the whole risk are no limit", shown("limits_problem"))
        type("limit_costs", "15")
        click("limits_save")
        c.idle("the limits")
        assertEquals(0.25, c.orders.view!!.limits.riskPct, 0.0)
        val again = app(dir)
        again.lookNow()
        assertEquals(0.25, again.orders.view!!.limits.riskPct, 0.0)
        assertEquals(15.0, again.orders.view!!.limits.costOfRiskPct, 0.0)
    }
}
