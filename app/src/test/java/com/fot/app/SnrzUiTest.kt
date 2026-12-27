package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.ReadingMode
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.omega.snrz.SnrzRoute
import com.fot.core.p23.omega.snrz.SnrzState
import com.fot.feature.autonomous.AlertKind
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.OwnerAlert
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean

/** SNRZ on a live market: the template, all bar sizes, signals that stay, and messages of the phone. The exchange is made for the test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class SnrzUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val five = 300_000L
    @Volatile private var now = SMALL.first + 146_000 * five + 5_000
    private lateinit var t: TerminalController

    private fun live(dir: File = temp.newFolder()): File {
        t = TerminalController(filesDir = dir, wallClockMs = { now })
        assertTrue(t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc))))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        return dir
    }

    private fun receive() {
        val feed = LiveMarketFeed(BinanceSpotProvider(exchange { now }) { now }, { now }, historyBars = 500)
        t.publishLive(feed.step(t.liveWanted()).updates, feed.clockOffsetMs)
    }

    private fun show() { rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }; rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(60_000) { mainTurn(); condition() }; rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun spoken(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")
    private fun draw() = rule.runOnIdle { rule.activity.window.decorView.run { draw(Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))) } }

    @Test
    fun theTemplateReadsEveryBarSizeOfTheLiveMarketAndKeepsItsSignals() {
        val dir = live()
        assertEquals(1, t.liveWanted().size)
        assertTrue(t.applyTemplateById("builtin.snrz"))
        assertEquals("the market stays", listOf("BTCUSDT" to "1H", "BTCUSDT" to "5m"), t.state.panes.map { it.instrumentId to it.timeframeLabel })
        assertEquals("one answer on the chart", ReadingMode.OFF, t.readings.mode)
        assertEquals("every size is loaded", SnrzRoute.wanted(), t.liveWanted().mapTo(HashSet()) { it.timeframe })
        receive()
        show()
        waitUntil { t.snrzOf() != null }
        val shown = t.snrzOf()!!
        assertEquals("the pair of the two panes", SnrzRoute.H1_M5, t.snrzRoute())
        assertEquals("each pair has its bars", SnrzRoute.entries.toSet(), shown.report.routes.filterValues { it.state != SnrzState.TOO_SHORT }.keys)
        assertTrue(shown.saved.isNotEmpty())
        draw()
        for (pane in 0..1) assertTrue(spoken("chart_snrz_layer_$pane"), "SNRZ, 1H" in spoken("chart_snrz_layer_$pane") && "zone to " in spoken("chart_snrz_layer_$pane"))
        assertTrue(spoken("snrz_pill"), spoken("snrz_pill").startsWith("SNRZ, 1H with 5m. "))
        click("snrz_pill")
        assertEquals(1, count("snrz_sheet"))
        assertEquals("it says what the past showed", 1, count("snrz_standing"))
        for (r in SnrzRoute.entries) assertEquals(1, count("snrz_pair_${r.name}"))
        click("snrz_pair_D1_H1")
        assertEquals(SnrzRoute.D1_H1, t.snrzRoute())
        assertTrue(spoken("chart_snrz_layer_0"), "SNRZ, 1D" in spoken("chart_snrz_layer_0"))

        // Six hours later the bars have moved on, and what was written stands as it was.
        val before = shown.saved
        repeat(6) { now += 12 * five; rule.runOnIdle { receive() }; waitUntil { t.snrzOf()?.report?.asOfMs?.let { it >= now - 60_000 } == true } }
        val after = t.snrzOf()!!.saved.associateBy { it.id }
        for (s in before) after.getValue(s.id).let { assertEquals(listOf(s.entry, s.stop, s.first, s.second, s.closedMs), listOf(it.entry, it.stop, it.first, it.second, it.closedMs)) }

        // The next start of the app knows them all, also the chosen pair.
        val old = after.keys
        t.snrz.reader.stop()
        live(dir)
        assertTrue(t.isLayerVisible(ChartLayers.SNRZ))
        assertEquals(SnrzRoute.D1_H1, t.snrz.route)
        receive()
        t.snrz.reader.ask(t.snrzRequest()!!)
        val end = System.nanoTime() + 60_000_000_000L
        while (t.snrzOf() == null) { assertTrue(System.nanoTime() < end); ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        assertTrue(t.snrzOf()!!.saved.mapTo(HashSet()) { it.id }.containsAll(old))
    }

    @Test
    fun aHiddenLayerReadsNothingAndTheOwnersModeComesBack() {
        live()
        t.readings.choose(ReadingMode.PRO)
        t.applyTemplateById("builtin.snrz")
        assertEquals(ReadingMode.OFF, t.readings.mode)
        t.applyTemplateById("builtin.multi_timeframe")
        assertEquals("the mode of the owner is back", ReadingMode.PRO, t.readings.mode)
        assertNull(t.snrzRequest())
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "15m")
        t.toggleLayer(ChartLayers.SNRZ)
        assertEquals(SnrzRoute.H1_M15, t.snrzRoute())
        assertEquals(6, t.liveWanted().filter { it.instrument.id == btc.id }.size)
        t.toggleLayer(ChartLayers.SNRZ)
        assertTrue(t.liveWanted().size <= 2)
        assertNull(t.snrzOf())
    }

    @Test
    fun aReplayShowsOnlyWhatWasKnownThen() {
        live()
        t.applyTemplateById("builtin.snrz")
        receive()
        show()
        waitUntil { t.snrzOf() != null }
        rule.runOnIdle { t.toggleReplay(); t.stepReplay(-30) }
        val at = t.state.replayAsOfMs!!
        waitUntil { t.snrzOf()?.report?.asOfMs == at }
        val shown = t.snrzOf()!!
        assertTrue(SnrzRoute.entries.flatMap { shown.signals(it) }.all { it.closedMs <= at && (it.endedMs ?: 0) <= at })
        assertTrue(shown.report.frames.values.all { it.closedMs <= at })
    }

    @Test
    fun theDemoSaysThatItHasTooFewBarsAndSavesNothing() {
        t = TerminalController(filesDir = temp.newFolder(), wallClockMs = { now })
        t.applyTemplateById("builtin.snrz")
        show()
        waitUntil { t.snrzOf() != null }
        assertTrue(t.snrzOf()!!.report.synthetic && t.snrzOf()!!.saved.isEmpty())
        click("snrz_pill")
        assertEquals(1, count("snrz_page_answer"))
        assertEquals("demo prices are not counted", 0, count("snrz_track"))
    }

    @Test
    fun aWatchedPairTellsANewSignalOnceAndOpensIt() {
        val dir = live()
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { exchange { now } })
        val told = ArrayList<OwnerAlert>()
        c.alerts.post = { synchronized(told) { told += it }; true }
        fun look() {
            val done = AtomicBoolean()
            c.alerts.look { done.set(true) }
            val end = System.nanoTime() + 60_000_000_000L
            while (!done.get()) { assertTrue("the look did not end", System.nanoTime() < end); ShadowLooper.idleMainLooper(); Thread.sleep(2) }
            ShadowLooper.idleMainLooper()
        }
        assertNull("the layer is hidden", c.alerts.offeredSnrz())
        t.applyTemplateById("builtin.snrz")
        val pair = c.alerts.offeredSnrz()!!
        assertEquals(SnrzRoute.H1_M5, pair.route)
        c.alerts.watchSnrz(pair)
        assertNull("it is watched already", c.alerts.offeredSnrz())
        var looks = 0
        while (told.isEmpty() && looks++ < 400) { now += 3 * five; look() }
        val alert = told.single()
        assertEquals("", c.alerts.rules.snrz.single().problem)
        assertEquals(AlertKind.SNRZ, alert.kind)
        assertTrue(alert.title, Regex("SNRZ (BUY|SELL): BTCUSDT 1H . 5m").matches(alert.title))
        assertTrue(alert.text, "not proven" in alert.text && "targets" in alert.text)
        look()
        assertEquals("nothing is told twice", 1, told.size)
        // The message opens the market, the pair and the signal, also when another look was on the chart.
        t.applyTemplateById("builtin.clean_price_action")
        c.alerts.open(alert.kind, alert.id, alert.symbol, alert.timeframe)
        assertTrue(c.alerts.tapped)
        assertEquals("BTCUSDT" to "5m", t.state.activePane().let { it.instrumentId to it.timeframeLabel })
        assertEquals(alert.id, t.snrz.chosen)
        assertTrue(t.snrz.open && t.isLayerVisible(ChartLayers.SNRZ))
        assertEquals(SnrzRoute.H1_M5, t.snrzRoute())
        c.alerts.opened()
        c.alerts.open(AlertKind.SNRZ, "x", "../evil", "H1_M5")
        c.alerts.open(AlertKind.SNRZ, "x", "BTCUSDT", "../evil")
        assertFalse(c.alerts.tapped)
        c.alerts.forgetSnrz(pair)
        assertTrue(c.alerts.rules.snrz.isEmpty())
        // The same from the settings.
        rule.setContent { FotTheme { Column { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.ALERTS)) } } }
        rule.waitForIdle()
        click("alerts_snrz_watch")
        assertEquals(1, count("alerts_snrz_BTCUSDT_H1_M5"))
        assertEquals(0, count("alerts_snrz_watch"))
        click("alerts_snrz_stop_BTCUSDT_H1_M5")
        assertTrue(c.alerts.rules.snrz.isEmpty())
    }

    private companion object {
        /** Closes of 5-minute bars, a walk without memory with a slow wave, from a Monday on. */
        val SMALL: Pair<Long, DoubleArray> = (1_750_636_800_000L) to DoubleArray(150_000).also { p ->
            val r = Random(11)
            var x = 50_000.0
            for (i in p.indices) { x *= 1 + 0.0012 * r.nextGaussian() + 0.00004 * kotlin.math.sin(i / 400.0); p[i] = x }
        }

        /** One bar of [step] that begins at [open], made from the small ones that are over at [until]. */
        fun bar(open: Long, step: Long, until: Long): String? {
            val (from, p) = SMALL
            val a = ((open - from) / 300_000L).toInt()
            val b = minOf(a + (step / 300_000L).toInt(), ((until - from) / 300_000L).toInt() + 1, p.size)
            if (a < 1 || b <= a) return null
            var high = p[a - 1]; var low = p[a - 1]
            for (i in a until b) { high = maxOf(high, p[i] * 1.0004); low = minOf(low, p[i] * 0.9996) }
            return """[$open,"${p[a - 1]}","$high","$low","${p[b - 1]}","10",${open + step - 1},"1",10,"1","1","0"]"""
        }

        fun exchange(clock: () -> Long) = DownloadTransport { r ->
            val query = r.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val body = when (r.url.substringBefore('?').substringAfterLast('/')) {
                "time" -> """{"serverTime":${clock()}}"""
                "klines", "uiKlines" -> {
                    val step = Timeframe.entries.first { it.label.lowercase() == query.getValue("interval").lowercase() }.minutes * 60_000L
                    val until = minOf(clock(), query["endTime"]?.toLong() ?: Long.MAX_VALUE)
                    val limit = query["limit"]?.toInt() ?: 500
                    val first = query["startTime"]?.toLong()?.let { Math.floorDiv(it + step - 1, step) * step } ?: (until / step * step - (limit - 1) * step)
                    generateSequence(first) { it + step }.takeWhile { it <= until }.take(limit).mapNotNull { bar(it, step, clock()) }.joinToString(",", "[", "]")
                }
                else -> "{}"
            }
            FetchResponse(200, null, null, null, body.byteInputStream())
        }
    }
}
