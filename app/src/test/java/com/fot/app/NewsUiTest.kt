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
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** The announcements are made for the test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class NewsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun write(tag: String, text: String) { rule.onNodeWithTag(tag).performTextInput(text); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }

    @Test
    fun theOwnerWritesDownReadsAndDeletesAnnouncements() {
        val dir = temp.newFolder()
        val c = controller(dir)
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c) } } }
        rule.waitForIdle()
        rule.onNode(hasText("The news filter says that it does not know", substring = true)).assertExists()
        rule.onNodeWithTag("news_add").assertIsNotEnabled()

        write("news_time", "tomorrow"); write("news_currency", "USD"); write("news_title", "Made payrolls")
        click("news_add")
        waitUntil { c.news.message != null }
        rule.onNode(hasText("The time is not like", substring = true)).assertExists()
        assertTrue(c.news.events.isEmpty())

        c.news.add("2099-01-05 13:30", "USD", "Made payrolls") {}
        c.news.read { "time,currency,title\n2099-01-06 09:00,EUR,Made rates\nbad line".byteInputStream() }
        waitUntil { c.news.events.size == 2 }
        rule.onNode(hasText("1 line(s) were not understood", substring = true)).assertExists()
        rule.onNode(hasText("USD, Made payrolls")).assertExists()

        val first = c.news.events.first()
        click("news_remove_${first.atMs}")
        waitUntil { c.news.events.size == 1 }
        assertEquals("Made rates", controller(dir).news.events.single().title)
        click("news_clear")
        rule.onNode(hasText("Delete the list of news?")).assertExists()
        c.news.clear()
        waitUntil { c.news.events.isEmpty() }
        assertNull(c.news.message)
    }
}
