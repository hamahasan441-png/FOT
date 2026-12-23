package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class PositionsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val requests: MutableList<String> = Collections.synchronizedList(ArrayList())

    /** Sixty reports. The newest one came out yesterday. */
    private val cftc = DownloadTransport { r ->
        requests += r.url
        val last = LocalDate.now(ZoneOffset.UTC).minusDays(4)
        val body = (0 until 60).joinToString(",", "[", "]") { i ->
            val day = last.minusWeeks(59L - i)
            """{"published":"${Instant.ofEpochSecond(day.plusDays(3).atStartOfDay(ZoneOffset.UTC).toEpochSecond())}","day":"${day}T00:00:00.000","open_contracts":"1000","longs":"${400 + i}","shorts":"300"}"""
        }
        FetchResponse(200, null, null, null, body.byteInputStream())
    }

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), liveTransport = { cftc })
    private fun click(tag: String) { rule.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }

    @Test
    fun theOwnerSwitchesTheReportOnAndMasterAiAnswersFromIt() {
        val dir = temp.newFolder()
        val c = controller(dir)
        assertEquals("EURUSD", c.activeSeries().symbol)
        fun ask(text: String): String {
            c.chat.send(text)
            waitUntil { !c.chat.busy && c.chat.messages.lastOrNull()?.fromOwner == false }
            return c.chat.messages.last().text
        }
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c) } } }
        rule.waitForIdle()
        assertTrue(ask("How are hedge funds positioned?").contains("switched off"))
        assertTrue("nothing is asked before the owner agrees", requests.isEmpty())

        click("positions_enabled")
        click("positions_load")
        waitUntil { !c.positions.loading }
        rule.onNodeWithText("euro, leveraged funds").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("459 / 300").assertExists()
        assertTrue(requests.single(), "099741" in requests.single())

        val answer = ask("How are hedge funds positioned?")
        assertTrue(answer, "more long than short contracts in euro" in answer && "15.9 %" in answer)
        val evidence = c.chat.messages.last().evidence
        assertTrue(evidence.toString(), evidence.any { "long 459, short 300" in it.text })
        assertEquals("the stored report is used", 1, requests.size)

        val again = controller(dir)
        assertTrue(again.positions.enabled)
        assertEquals(459L, again.positions.stored("EURUSD")!!.report.longs)
        click("positions_enabled")
        assertFalse(c.positions.enabled)
        rule.onAllNodesWithTag("positions_load").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        assertFalse(controller(dir).positions.enabled)
    }
}
