package com.fot.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.testing.TestListenableWorkerBuilder
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.OosBaseline
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.model.Timeframe
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.desk.PaperDesk
import com.fot.core.p23.desk.SlotKind
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Random
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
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

/** The researcher on its screen: it starts only when the owner wants it, asks one question and stops at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ResearcherUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val scheduled = ArrayList<Pair<Boolean, Boolean>>()

    @After fun end() = LayoutStore.dropSharedInstances()

    /** The archive of the exchange: made candles for every market and month, with their checksum. */
    private val archive = DownloadTransport { r ->
        asked += r.url
        val (symbol, bars, month) = Regex("spot/monthly/klines/([A-Z]+)/(4h|1h)/\\1-\\2-(\\d{4}-\\d{2})\\.zip").find(r.url)!!.destructured
        val name = "$symbol-$bars-$month"
        val from = YearMonth.parse(month)
        val start = from.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val end = from.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val step = if (bars == "4h") 14_400_000L else 3_600_000L
        val random = Random(name.hashCode().toLong())
        val text = StringBuilder()
        var p = 100.0
        for (t in start until end step step) {
            val q = p * (1 + 0.01 * random.nextGaussian())
            val volume = 10 + random.nextInt(9)
            text.append("$t,$p,${maxOf(p, q) * 1.002},${minOf(p, q) * 0.998},$q,$volume,${t + step - 1},${volume * (p + q) / 2},13,${volume * 0.5},${volume * p * 0.5},0\n")
            p = q
        }
        val zip = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("$name.csv").apply { time = 0 }); it.write(text.toString().toByteArray()); it.closeEntry() } }.toByteArray()
        val body = if (r.url.endsWith(".CHECKSUM")) "${Hashing.sha256(zip)}  $name.zip\n".toByteArray() else zip
        FetchResponse(200, null, null, null, body.inputStream(), body.size.toLong())
    }

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true, archiveTransport = { archive }, liveTransport = { binanceAnswers(System::currentTimeMillis) }).apply {
        power.phone = { PhoneState(batteryPercent = 90) }
        researcher.schedule = { on, charging -> scheduled += on to charging }
        selectDestination(QuantDestination.DISCOVERY)
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun until(limitMs: Long = 60_000, what: () -> Boolean) { rule.waitUntil(limitMs) { mainTurn(); what() }; rule.waitForIdle() }
    private fun shows(tag: String, text: String) { rule.onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).assertExists() }

    @Test
    fun theOwnerAsksForOneQuestionAndSwitchesItOnAndOff() {
        val dir = temp.newFolder()
        val c = controller(dir)
        rule.setContent { QuantOsScreen(controller = c) }
        until { c.researcher.view != null }
        shows("researcher_section", "Off")
        shows("researcher_section", "None can be asked now")
        shows("researcher_check_prices", "Accept the terms of the archive")
        assertEquals("nothing is fetched before the terms are accepted", 0, asked.size)

        click("researcher_schools")
        click("dropdown_item_1")
        until { c.researcher.view?.state?.school == "All schools" }
        click("researcher_schools")
        click("dropdown_item_0")
        until { c.researcher.view?.state?.school == "" }
        assertEquals("a preference never downloads prices", 0, asked.size)
        click("researcher_terms")
        until { c.researcher.view!!.next.isNotEmpty() }
        val first = c.researcher.view!!.next.first()
        rule.onNodeWithTag("researcher_next").assertTextContains(first.text)
        rule.onNodeWithTag("researcher_why").assertTextContains("Why: ${first.why}")
        click("researcher_more")
        rule.onNodeWithTag("researcher_question_2").assertExists()
        assertEquals(0, asked.size)

        // The phone does not charge, but the owner asked for it now.
        // A whole mission over six years of prices: it needs about 40 s alone on four cores, and more beside other tests.
        click("researcher_ask")
        until(240_000) { c.researcher.working == null && c.researcher.waiting != null && !c.missionActive && c.researcher.view!!.state.notes.any { it.missionId.isNotEmpty() && it.atMs > 0 } && c.researcher.view!!.use!!.missionsTonight == 1 }
        val mission = MissionStore(File(dir, "p2.2/qx-missions")).all()!!.single()
        assertEquals("${c.researcher.waiting} ${mission.message}", MissionState.COMPLETE, mission.state)
        assertEquals(first.key, mission.question!!.key)
        assertEquals(0, mission.budget.aiProposals)
        assertTrue("one market, its months and their checksums: ${asked.size}", asked.all { "/${first.symbol}/" in it } && asked.size == 2 * 72)
        until { c.researcher.view!!.state.notes.size >= 3 }
        shows("researcher_section", "The question is answered.")
        shows("researcher_section", "1 of 2")
        shows("researcher_diary", "${first.text} ${first.why}")
        assertTrue(c.researcher.view!!.checks.first { it.name == "Count" }.ok)
        assertTrue(c.researcher.view!!.next.none { it.key == first.key })

        // Switched on it asks Android for time, and waits for the charger.
        click("researcher_on")
        until { c.researcher.view!!.state.on && c.researcher.working == null && c.researcher.waiting != null }
        assertEquals(true to true, scheduled.last())
        val why = c.researcher.waiting!!
        // By day it says that it works at night.
        assertTrue(why, "It works when the phone charges" in why || "It works at night" in why)
        shows("researcher_section", why)
        // The one button that stops everything stops it too.
        c.desk.stopEverything()
        until { !c.researcher.view!!.state.on && c.desk.message != null }
        assertEquals(false, scheduled.last().first)
        assertTrue("also the researcher" in c.desk.message!!)

        // After a restart everything is still known, and it stays off.
        LayoutStore.dropSharedInstances()
        val again = controller(dir)
        scheduled.clear()
        again.researcher.appStarted()
        again.researcher.load()
        until { again.researcher.view != null }
        assertEquals(c.researcher.view!!.state.notes, again.researcher.view!!.state.notes)
        assertFalse(again.researcher.view!!.state.on)
        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun anObserverMakesRoomForAContender() {
        val dir = temp.newFolder()
        val c = controller(dir)
        val base = StrategyCatalog.byId("breakout.donchian_breakout")!!
        fun version(symbol: String): com.fot.core.autonomous.evolution.StrategyVersionRecord {
            val definition = base.copy(id = StrategyEvolution.strategyId(symbol, Timeframe.H1), version = "v", name = "$symbol rule", supportedTimeframes = setOf(Timeframe.H1))
            val id = (c.versionStore.createDraftVersion(definition, "test", listOf("test"), parametersNew = mapOf(StrategyEvolution.PLAN to "plan"), nowMs = 1) as VersionStoreResult.Ok).record.versionId
            fun evidence(kind: String, verdict: String) = EvidenceRef(kind, "test", "test", passed = true, verdict = verdict)
            c.versionStore.submitCandidate(id, 1)
            c.versionStore.recordBacktest(id, evidence("BACKTEST", "PASSED"), 1)
            c.versionStore.recordWalkForward(id, evidence("WALK_FORWARD", "RESEARCH_SUPPORTED"), 1)
            c.versionStore.attachResearchMetadata(id, OosBaseline(List(60) { if (it % 3 == 0) 1.6 else -0.5 }, "test"), null, nowMs = 1)
            return c.versionStore.find(id)!!
        }
        val btc = version("BTCUSDT")
        fun <T> aside(what: () -> T): T { val got = AtomicReference<Result<T>?>(); thread { got.set(runCatching(what)) }; until { got.get() != null }; return got.get()!!.getOrThrow() }
        assertTrue("Live prices of Binance are off" in aside { c.desk.place(btc) }!!)
        c.terminal.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true))
        c.desk.fillWithObservers()
        until { c.desk.working == null && c.desk.message != null }
        val desk = c.desk.desk!!
        assertEquals(PaperDesk.SLOTS, desk.state.slots.size)

        assertNull(aside { c.desk.place(btc) })
        assertEquals(1, desk.state.slots.count { it.kind == SlotKind.CONTENDER })
        assertEquals("the trend rules stay", 5, desk.state.slots.count { it.kind == SlotKind.OBSERVER && it.series.timeframe == Timeframe.H1 })
        assertNull("twice is once", aside { c.desk.place(btc) })
        assertEquals(PaperDesk.SLOTS, desk.state.slots.size)
        assertEquals(emptySet<String>(), aside { c.desk.losing() })
        aside { c.desk.endVersion(btc.versionId, "test") }
        assertTrue(desk.state.slots.none { it.kind == SlotKind.CONTENDER })
        c.desk.stopEverything()
        until { desk.state.stopped }
        assertEquals("The paper desk is stopped.", aside { c.desk.place(btc) })
    }

    @Test
    fun androidWakesItOnlyWhenThePhoneCanSpareIt() {
        val night = ResearcherWork.request(onlyCharging = true).workSpec
        assertEquals(3_600_000L, night.intervalDuration)
        assertTrue(night.constraints.requiresCharging() && night.constraints.requiresBatteryNotLow() && night.constraints.requiresStorageNotLow())
        assertEquals(NetworkType.CONNECTED, night.constraints.requiredNetworkType)
        assertFalse(ResearcherWork.request(onlyCharging = false).workSpec.constraints.requiresCharging())
        // Switched off it returns at once.
        val context: Context = ApplicationProvider.getApplicationContext()
        val end = AtomicReference<ListenableWorker.Result?>()
        thread { end.set(runBlocking { TestListenableWorkerBuilder<ResearcherWorker>(context).build().doWork() }) }
        until { end.get() != null }
        assertTrue(end.get() is ListenableWorker.Result.Success)
        assertEquals("It is switched off.", FotControllers.shared(context).autonomous.researcher.waiting)
    }
}
