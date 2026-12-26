package com.fot.app

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.desk.DeskSeries
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.feature.autonomous.AlertKind
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.OwnerAlert
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Messages of the phone: only what the owner chose, once for each signal, and a tap leads to the signal. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class OwnerAlertsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val hour = 3_600_000L
    @Volatile private var now = 1_797_292_800_000L + 90 * 24 * hour + 60_000L
    private val requests = AtomicInteger()

    private fun app(dir: File): AutonomousController {
        val served = binanceAnswers { now }
        val t = TerminalController(filesDir = dir, wallClockMs = { now })
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc)))
        return AutonomousController(filesDir = dir, terminal = t, liveTransport = { DownloadTransport { requests.incrementAndGet(); served.execute(it) } })
    }

    private fun AutonomousController.lookNow() {
        val done = AtomicBoolean()
        alerts.look { done.set(true) }
        val end = System.nanoTime() + 60_000_000_000L
        while (!done.get()) { assertTrue("the look did not end", System.nanoTime() < end); ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        ShadowLooper.idleMainLooper()
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }

    @Test
    fun aWatchedMarketTellsANewSignalOnceAlsoAfterARestart() {
        val dir = temp.newFolder()
        val c = app(dir)
        val told = ArrayList<OwnerAlert>()
        val scheduled = ArrayList<Boolean>()
        c.alerts.post = { synchronized(told) { told += it }; true }
        c.alerts.schedule = { scheduled += it }
        c.lookNow()
        assertEquals("nothing is asked before the owner wants it", 0, requests.get())
        c.alerts.watch(DeskSeries(btc, Timeframe.H1))
        assertEquals(listOf(true), scheduled)
        c.lookNow()
        val once = requests.get()
        assertTrue(once > 0)
        assertEquals("", c.alerts.rules.watched.single().problem)
        c.lookNow()
        assertEquals("no bar has ended, so only the time is asked", once + 1, requests.get())
        var hours = 0
        while (told.isEmpty() && hours++ < 150) { now += hour; c.lookNow() }
        val alert = told.single()
        assertEquals(AlertKind.SIGNAL, alert.kind)
        assertTrue(alert.title, alert.title.startsWith("BUY reading: BTCUSDT") || alert.title.startsWith("SELL reading: BTCUSDT"))
        assertTrue(alert.text, "not advice" in alert.text)
        assertTrue(alert.text, "not tested on the past of this market" in alert.text)
        // A new start of the app reads the same bar again and tells nothing.
        val again = app(dir)
        val more = ArrayList<OwnerAlert>()
        again.alerts.post = { synchronized(more) { more += it }; true }
        assertEquals(1, again.alerts.rules.watched.size)
        var planned = 0
        again.alerts.schedule = { if (it) planned++ }
        again.alerts.appStarted()
        assertEquals("a restore on another phone brings the rules, so Android is asked again", 1, planned)
        again.alerts.forget(DeskSeries(btc, Timeframe.H1)); again.alerts.watch(DeskSeries(btc, Timeframe.H1))
        again.lookNow()
        assertEquals(emptyList<String>(), more.map { it.id })
        assertTrue("the bar was read", again.alerts.rules.watched.single().readUntilMs > 0)
    }

    @Test
    fun aMarketThatDoesNotAnswerIsNamedAndAskedAgain() {
        val c = app(temp.newFolder())
        c.alerts.watch(DeskSeries(btc, Timeframe.H1))
        c.terminal.updateLiveSettings(c.terminal.liveSettings.copy(enabled = false))
        c.lookNow()
        assertTrue(c.alerts.rules.watched.single().problem.isNotEmpty())
        assertEquals(0L, c.alerts.rules.watched.single().readUntilMs)
        c.terminal.updateLiveSettings(c.terminal.liveSettings.copy(enabled = true))
        c.lookNow()
        assertEquals("", c.alerts.rules.watched.single().problem)
    }

    @Test
    fun theSettingsWatchTheMarketOnTheChartAndSayWhatAndroidHides() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val c = app(temp.newFolder())
        rule.setContent { FotTheme { Column { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.ALERTS)) } } }
        rule.waitForIdle()
        rule.onNodeWithTag("alerts_watch").assertDoesNotExist()
        rule.onNodeWithTag("alerts_none").assertExists()
        rule.onNodeWithTag("alerts_blocked").assertDoesNotExist()
        rule.runOnIdle { c.live.openOnChart("BTCUSDT"); c.terminal.updateActivePane(timeframeLabel = Timeframe.H1.label) }
        rule.waitForIdle()
        click("alerts_watch")
        rule.onNodeWithTag("alerts_watched_BTCUSDT_${Timeframe.H1.label}").assertExists()
        rule.onNodeWithTag("alerts_watch").assertDoesNotExist()
        rule.onNodeWithTag("alerts_blocked").assertExists()
        click("alerts_stop_BTCUSDT_${Timeframe.H1.label}")
        assertTrue(c.alerts.rules.watched.isEmpty())
    }

    @Test
    fun finishedResearchIsToldOnlyWhenTheOwnerWantsItAndIsAway() {
        val c = app(temp.newFolder())
        val told = ArrayList<OwnerAlert>()
        c.alerts.post = { told += it; true }
        fun end(state: MissionState) = c.alerts.missionEnded(ResearchMission(java.util.UUID.randomUUID().toString(), 1, ResearchGoal("Gold: find a trend rule"), MissionBudget(), state = state))
        end(MissionState.COMPLETE)
        assertTrue("off at first", told.isEmpty())
        c.alerts.tellMissions(true)
        c.alerts.appVisible(true); end(MissionState.COMPLETE)
        assertTrue("the owner sees it on the screen", told.isEmpty())
        c.alerts.appVisible(false); end(MissionState.WAITS); end(MissionState.CANCELLED)
        assertTrue(told.isEmpty())
        end(MissionState.COMPLETE)
        assertEquals(listOf("Gold: find a trend rule"), told.map { it.text })
    }

    @Test
    fun aMessageOfThePhoneHidesItsContentOnALockedScreenAndIsShownOnce() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val alert = OwnerAlert(AlertKind.SIGNAL, "sig-1", "BUY reading: BTCUSDT 1H", "Price 1, stop 2, target 3.", "BTCUSDT", "1H")
        assertTrue(AlertPoster.post(context, alert)); assertTrue(AlertPoster.post(context, alert))
        val shown = shadowOf(manager).allNotifications.single()
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, shown.visibility)
        assertNotNull(shown.publicVersion)
        assertFalse("BTCUSDT" in shown.publicVersion.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString())
        val intent = shadowOf(shown.contentIntent).savedIntent
        val c = app(temp.newFolder())
        AlertPoster.tapped(intent, c.alerts)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(c.alerts.tapped)
        assertEquals("BTCUSDT", c.terminal.state.activePane().instrumentId)
        assertEquals("sig-1", c.terminal.readings.chosen)
        // Another app cannot lead FOT anywhere with a made-up message.
        c.alerts.opened()
        AlertPoster.tapped(Intent().putExtra(AlertPoster.KIND, "SIGNAL").putExtra(AlertPoster.ID, "x").putExtra(AlertPoster.SYMBOL, "../evil").putExtra(AlertPoster.TIMEFRAME, "1H"), c.alerts)
        assertFalse(c.alerts.tapped)
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse("the app knows that nobody saw it", AlertPoster.post(context, alert))
    }

    @Test
    fun deletingEverythingNeedsTheWord() {
        val c = app(temp.newFolder())
        var erased = 0
        c.eraseEverything = { erased++; false }
        rule.setContent { FotTheme { Column { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.STORAGE)) } } }
        rule.waitForIdle()
        click("erase_open")
        fun enabled() = androidx.compose.ui.semantics.SemanticsProperties.Disabled !in rule.onNodeWithTag("erase_now").fetchSemanticsNode().config
        assertFalse(enabled())
        rule.onNodeWithTag("erase_word").performTextInput("delete")
        rule.waitForIdle()
        assertFalse("only the exact word", enabled())
        rule.onNodeWithTag("erase_word").performTextInput("x")
        click("erase_keep")
        click("erase_open")
        rule.onNodeWithTag("erase_word").performTextInput("DELETE")
        rule.waitForIdle()
        assertTrue(enabled())
        click("erase_now")
        assertEquals(1, erased)
        rule.onNodeWithTag("erase_failed").assertExists()
    }
}
