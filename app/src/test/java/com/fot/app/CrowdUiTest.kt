package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The site is made for the test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class CrowdUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val site = DownloadTransport { r ->
        asked += r.url
        val text = when (r.url.substringBefore('?').substringAfterLast('/')) {
            "login.json" -> """{"error":false,"message":"","session":"session-of-the-test"}"""
            "logout.json" -> """{"error":false,"message":""}"""
            else -> """{"error":false,"message":"","symbols":[{"name":"EURUSD","shortPercentage":17,"longPercentage":82,"shortVolume":17.5,"longVolume":82.5,"longPositions":30,"shortPositions":12}]}"""
        }
        FetchResponse(200, null, null, null, text.byteInputStream())
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun write(tag: String, text: String) { rule.onNodeWithTag(tag).performTextInput(text); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }

    @Test
    fun theOwnerSignsInSeesTheNumbersAndSignsOut() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), liveTransport = { site })
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c) } } }
        waitUntil { c.crowd.signedIn == false }
        assertTrue("nothing is asked before the owner signs in", asked.isEmpty())
        rule.onNodeWithTag("crowd_in").assertIsNotEnabled()
        write("crowd_email", "made@example.invalid"); write("crowd_password", "made password")
        click("crowd_in")
        waitUntil { !c.crowd.busy && c.crowd.signedIn == true }
        rule.onNode(hasText("82.5 % / 17.5 % of the lots")).assertExists()
        assertEquals(listOf("login.json", "get-community-outlook.json"), asked.map { it.substringBefore('?').substringAfterLast('/') })
        assertTrue("the password is nowhere on the phone", dir.walkTopDown().filter { it.isFile }.none { f -> f.readText(Charsets.ISO_8859_1).let { "made password" in it || "made+password" in it } })

        c.crowd.known("EURUSD")
        assertEquals("it does not ask again before it is allowed", 2, asked.size)
        click("crowd_load")
        waitUntil { c.crowd.message != null }
        rule.onNode(hasText("at most every 15 minutes", substring = true)).assertExists()
        click("crowd_out")
        waitUntil { c.crowd.signedIn == false }
        rule.onNodeWithTag("crowd_password").assertExists()
        assertTrue(asked.last().contains("logout.json"))
    }
}
