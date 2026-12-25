package com.fot.app

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.OosBaseline
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.desk.DeskSeries
import com.fot.core.p23.desk.InsideBar
import com.fot.core.p23.desk.PaperDesk
import com.fot.core.p23.desk.SlotKind
import com.fot.core.p23.desk.SlotPlan
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.DeskController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException

/** The desk of ten slots on its screen, and what Android does for it while the app is closed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class PaperDeskUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val hour = 3_600_000L
    /** Time of the exchange. */
    @Volatile private var now = 1_797_292_800_000L + 30 * 24 * hour + 60_000
    @Volatile private var offline = false
    private lateinit var dir: File

    @After fun end() = LayoutStore.dropSharedInstances()

    private fun controller(dir: File) = AutonomousController(
        filesDir = dir, terminal = TerminalController(filesDir = dir, wallClockMs = { now }), persist = true,
        liveTransport = { binanceAnswers { now }.let { served -> DownloadTransport { if (offline && "klines" in it.url) throw IOException("offline") else served.execute(it) } } },
    ).apply {
        terminal.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true))
        selectDestination(QuantDestination.PAPER_TRADING)
    }

    private var allowed = true
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) { dispatchResult(requestCode, allowed) }
        }
    }
    private var shown: AutonomousController? by mutableStateOf(null)
    private fun show(c: AutonomousController) {
        val first = shown == null
        shown = c
        if (first) rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                QuantOsScreen(controller = shown!!)
            }
        }
        c.desk.appVisible(true)
        until { c.desk.desk != null }
    }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun until(what: () -> Boolean) { rule.waitUntil(20_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun shows(tag: String, text: String) { rule.onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).assertExists() }
    private fun DeskController.look() { var done = false; wake { done = true }; until { done && working == null } }

    @Test
    fun theOwnerFillsTheDeskStopsItAndFindsItAgain() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        shows("desk_section", "No slot is used yet")
        click("desk_fill")
        until { c.desk.working == null && c.desk.message != null }
        shows("desk_message", "10 observers added.")
        assertEquals(PaperDesk.SLOTS, c.desk.desk!!.state.slots.size)
        shows("desk_slot_1", "BTCUSDT 1H")
        shows("desk_slot_8", "15m")
        rule.onNodeWithTag("desk_fill").assertDoesNotExist()
        assertTrue("candles from before the start only warm it up", c.desk.desk!!.trades().isEmpty())

        // Ten days without the phone.
        now += 240 * hour
        c.desk.look()
        val desk = c.desk.desk!!
        assertTrue(desk.trades().isNotEmpty() && desk.trades().all { it.kind == SlotKind.OBSERVER })
        val traded = desk.state.slots.first { s -> desk.trades().any { it.slotId == s.id } }.number
        for (score in desk.board().scores) shows("desk_slot_${score.slot.number}", score.text)
        assertTrue(desk.board().scores.any { "Too early to say" in it.text })
        rule.onNodeWithTag("desk_board").assertTextContains("No strategy is proven yet.", substring = true)
        // The book was read before the bars, and orders of the time without the phone paid what is known since.
        assertEquals(0.02, desk.spreads.of("BTCUSDT").last().pct, 1e-9)
        shows("desk_section", "next look")

        offline = true
        now += hour
        c.desk.look()
        assertTrue("every market with a finished candle: ${desk.problems}", desk.problems.keys.count { it.timeframe != Timeframe.H4 } == 8)
        offline = false
        click("desk_stop")
        until { "Everything is stopped" in c.desk.message.orEmpty() }
        assertTrue(desk.state.stopped)
        shows("desk_section", "Stopped by you")
        assertNull(c.desk.nextLookMs)
        val trades = desk.trades().size

        LayoutStore.dropSharedInstances()
        val again = controller(dir)
        show(again)
        assertEquals(trades, again.desk.desk!!.trades().size)
        shows("desk_section", "Stopped by you")
        click("desk_start")
        until { !again.desk.desk!!.state.stopped && again.desk.nextLookMs != null }
        click("desk_end_1")
        until { again.desk.working == null && again.desk.message != null }
        rule.onNodeWithTag("desk_fill").assertExists().let { if (again.desk.desk!!.state.slots.size == 10) shows("desk_slot_1", "ends when its open trade is closed") }
    }

    /** The minutes of the exchange say what came first, and the book says what an order pays. */
    @Test
    fun theDeskAsksForTheMinutesAndTheBook() {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val c = AutonomousController(filesDir = temp.newFolder().also { dir = it }, terminal = TerminalController(filesDir = dir, wallClockMs = { now }), persist = true,
            liveTransport = { binanceAnswers { now }.let { served -> DownloadTransport { asked += it.url; served.execute(it) } } }).apply {
            terminal.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true))
            selectDestination(QuantDestination.PAPER_TRADING)
        }
        show(c)
        // The stop and the target are so close that one hour reaches both. Without a fee, because FOT refuses a trade that costs more than it can earn.
        val tight = StrategyCatalog.byId("breakout.donchian_breakout")!!.copy(id = "tight", name = "Tight", stopRule = com.fot.core.strategy.model.StopRule.Percent(0.11), targetRule = com.fot.core.strategy.model.TargetRule.RiskReward(1.5), supportedTimeframes = setOf(Timeframe.H1))
        val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
        val bars = (0 until 400).map { Candle(now / hour * hour - (400 - it) * hour, 50_000.0, 50_100.0, 49_900.0, 50_000.0, 1.0) }
        val desk = c.desk.desk!!
        assertNull(desk.add(SlotPlan(SlotKind.OBSERVER, "Tight", tight, DeskSeries(btc, Timeframe.H1), LiveSources.assumedCosts(btc).copy(commissionPct = 0.0, slippagePct = 0.0)), bars, now))
        // After 20 looks the usual spread is known for the times without a look too.
        repeat(20) { now += hour; c.desk.look() }
        repeat(10) { now += 24 * hour; c.desk.look() }
        val told = desk.trades().filter { it.insideBar != null }
        assertTrue("${desk.trades().size} trades, ${desk.problems}", told.isNotEmpty())
        assertTrue("$told", told.all { it.insideBar == InsideBar.MINUTES })
        // The high comes in minute 10 and the low in minute 40.
        assertTrue("$told", told.all { it.exitReason == "TAKE_PROFIT" && it.spreadPct!! > 0.019 })
        assertTrue(asked.any { "interval=1m" in it } && asked.any { "/depth?symbol=BTCUSDT" in it })
        assertEquals("the book is read once for each look", 30, asked.count { "/depth?" in it })
    }

    @Test
    fun aTestedRuleTakesASlotAndLeavesItWhenItIsRejected() {
        val c = controller(temp.newFolder())
        val base = StrategyCatalog.byId("breakout.donchian_breakout")!!
        val definition = base.copy(id = StrategyEvolution.strategyId("BTC/USDT", Timeframe.H1), version = "abc", name = "BTCUSDT rule", supportedTimeframes = setOf(Timeframe.H1))
        val id = (c.versionStore.createDraftVersion(definition, "test", listOf("test"), parametersNew = mapOf(StrategyEvolution.PLAN to "plan", "maxBarsInTrade" to "7"), nowMs = 1) as VersionStoreResult.Ok).record.versionId
        fun evidence(kind: String, verdict: String) = EvidenceRef(kind, "test", "test", passed = true, verdict = verdict)
        c.versionStore.submitCandidate(id, 1)
        c.versionStore.recordBacktest(id, evidence("BACKTEST", "PASSED"), 1)
        assertTrue("a rule without its walk-forward test may not compete", c.desk.contenders().isEmpty())
        assertTrue(c.versionStore.recordWalkForward(id, evidence("WALK_FORWARD", "RESEARCH_SUPPORTED"), 1) is VersionStoreResult.Ok)
        assertTrue(c.versionStore.attachResearchMetadata(id, OosBaseline(List(60) { if (it % 3 == 0) 1.6 else -0.5 }, "test"), null, nowMs = 1) is VersionStoreResult.Ok)
        show(c)
        click("desk_add_abc")
        until { c.desk.working == null && c.desk.message != null }
        shows("desk_message", "trades on paper from the next candle on")
        val slot = c.desk.desk!!.state.slots.single()
        assertEquals(Triple(SlotKind.CONTENDER, id, 7), Triple(slot.kind, slot.versionId, slot.maxBarsInTrade))
        rule.onNodeWithTag("desk_add_abc").assertDoesNotExist()
        shows("desk_section", "No tested rule waits")

        now += 480 * hour
        c.desk.look()
        val trades = c.desk.evidence(id).rMultiples
        assertTrue(trades.size > 2)
        assertEquals("the review of a rule reads the desk", trades.size, c.reviewSignals(id)!!.first.tradesSeen)
        c.versionStore.rejectVersion(id, "test", 2)
        now += 24 * hour
        c.desk.look()
        assertTrue(c.desk.desk!!.state.slots.isEmpty())
    }

    @Test
    fun theDeskAsksAndroidOnlyForWhatItNeeds() {
        val c = controller(temp.newFolder())
        val asked = ArrayList<Boolean>()
        c.desk.keepRunning = { on -> asked += on; true }
        show(c)
        click("desk_fill")
        until { c.desk.working == null && c.desk.message != null }
        assertFalse("nothing runs in the background before the owner says so", true in asked)
        rule.onNodeWithTag("desk_charging").assertDoesNotExist()
        allowed = false
        click("desk_background")
        until { true in asked }
        shows("desk_hidden", "Android hides the notification")

        // The app is closed. The desk says when the phone must be awake again: after the next bar of 15 minutes.
        val alarms = ArrayList<Long?>()
        rule.runOnUiThread { c.desk.appVisible(false); c.desk.follow { alarms += it } }
        until { alarms.isNotEmpty() }
        val quarter = hour / 4
        val exchange = alarms.last()!! - System.currentTimeMillis() + now
        assertEquals("${exchange - now}", ((now / quarter + 1) * quarter + DeskController.SETTLE_MS).toDouble(), exchange.toDouble(), 20_000.0)
        assertTrue(c.desk.followed)

        // Only while it charges.
        click("desk_charging")
        until { c.desk.waiting != null }
        shows("desk_section", "when the phone charges")
        assertNull(alarms.last())
        now += 5 * hour
        val before = c.desk.desk!!.state.account.lastOrNull()?.timeMs
        c.desk.look()
        assertEquals(before, c.desk.desk!!.state.account.lastOrNull()?.timeMs)
        c.power.phone = { PhoneState(charging = true) }
        c.desk.look()
        assertTrue(c.desk.desk!!.state.account.last().timeMs > (before ?: 0))
        assertNull(c.desk.waiting)

        asked.clear()
        click("desk_stop")
        until { asked.isNotEmpty() }
        assertEquals(listOf(false), asked)
        until { alarms.last() == null }
    }

    // ------------------------------------------------------------------------------------------------ Android

    /** The desk of an installed app, saved with one slot. */
    private fun savedDesk(background: Boolean) {
        val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
        val bars = (0 until 400).map { Candle(now / hour * hour - (400 - it) * hour, 100.0, 101.0, 99.0, 100.0, 1.0) }
        PaperDesk(File(context.filesDir, "fot/p2.2/desk")).apply {
            assertNull(add(SlotPlan(SlotKind.OBSERVER, "Trend", ResearchStrategyFactory.baseTrend(), DeskSeries(btc, Timeframe.H1), LiveSources.assumedCosts(btc)), bars, now))
            settings(continuous = background)
        }
    }

    @Test
    fun theServiceShowsItselfAndItsButtonStopsEverything() {
        savedDesk(background = true)
        val desk = FotControllers.shared(context).autonomous.desk
        val service = Robolectric.buildService(DeskService::class.java).create().startCommand(0, 1)
        until { desk.followed }
        val note: Notification = shadowOf(service.get()).lastForegroundNotification
        assertEquals("FOT paper desk, simulated only", note.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Stop everything", note.actions.single().title)
        assertTrue(note.flags and Notification.FLAG_ONGOING_EVENT != 0)
        until { "Live prices of Binance are off" in shadowOf(service.get()).lastForegroundNotification.extras.getString(Notification.EXTRA_TEXT).orEmpty() }

        service.withIntent(Intent(context, DeskService::class.java).setAction(DeskService.STOP)).startCommand(0, 2)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        until { desk.desk!!.state.stopped }
        assertFalse(desk.followed || desk.wantsBackground)
    }

    @Test
    fun theDeskGoesOnAfterThePhoneWasSwitchedOnOnlyWhenTheOwnerWantsIt() {
        val app = shadowOf(context as Application)
        savedDesk(background = false)
        // Robolectric does not register this receiver of the manifest by itself.
        assertTrue(Intent.ACTION_BOOT_COMPLETED, listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED).all { action ->
            context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(context.packageName), 0).any { it.activityInfo.name == DeskStart::class.java.name }
        })
        val filter = IntentFilter(Intent.ACTION_BOOT_COMPLETED).apply { addAction(Intent.ACTION_MY_PACKAGE_REPLACED); addAction("another.app.says.so") }
        ContextCompat.registerReceiver(context, DeskStart(), filter, ContextCompat.RECEIVER_EXPORTED)
        android(Intent.ACTION_BOOT_COMPLETED)
        until { FotControllers.shared(context).autonomous.desk.desk != null }
        ShadowLooper.idleMainLooper()
        assertNull(app.nextStartedService)

        LayoutStore.dropSharedInstances()
        savedDeskAgain()
        android(Intent.ACTION_MY_PACKAGE_REPLACED)
        var started: Intent? = null
        until { started = started ?: app.nextStartedService; started != null }
        assertEquals(DeskService::class.java.name, started!!.component!!.className)
        android("another.app.says.so")
        ShadowLooper.idleMainLooper()
        assertNull(app.nextStartedService)
        val work = DeskWork.request().workSpec
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
        assertEquals(hour, work.intervalDuration)
        assertNotNull(work)
    }

    private fun android(action: String) = context.sendBroadcast(Intent(action))

    private fun savedDeskAgain() = PaperDesk(File(context.filesDir, "fot/p2.2/desk")).settings(continuous = true)
}
