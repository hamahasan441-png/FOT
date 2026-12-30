package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.ProviderMatrix
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.marketdata.quotes.RawQuote
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings say what every source can really do, and show the bid and ask that is saved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class SourcesUiTest {
    @get:Rule val rule = mainThreadRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller() = AutonomousController(filesDir = temp.root, terminal = TerminalController(filesDir = temp.root))
    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun `every source is listed and says why something is missing`() {
        val c = controller()
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.MARKET_DATA)) } } }
        ProviderMatrix.entries.forEach { rule.onNodeWithTag("source_${it.id}").performScrollTo().assertIsDisplayed() }
        val blocked = ProviderMatrix.of("rithmic")!!
        assertTrue(!shown("source_open_rithmic"))
        rule.onNodeWithTag("source_rithmic").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(shown("source_open_rithmic"))
        assertTrue(rule.onAllNodesWithText(blocked.functions.first().reason).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun `rithmic lists its futures, says what a connection needs and asks for no login`() {
        val c = controller()
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.MARKET_DATA)) } } }
        rule.onNodeWithTag("rithmic").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("rithmic_state").performScrollTo().assertIsDisplayed()
        com.fot.core.p23.marketdata.live.Brokers.RITHMIC_FUTURES.forEach { assertTrue(it.symbol, shown("rithmic_pair_${it.symbol}")) }
        rule.onNodeWithTag("rithmic_filter").performScrollTo().performTextInput("gold")
        rule.waitForIdle()
        assertTrue(shown("rithmic_pair_GC") && shown("rithmic_pair_MGC"))
        assertTrue(!shown("rithmic_pair_ES"))
    }

    /** These buttons stand in a row that scrolls sideways, and a test scrolls only that one. */
    private fun press(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) }

    @Test fun `saved bid and ask are shown, checked and deleted after a second tap`() {
        val c = controller()
        val archive = c.quoteArchive!!
        val start = 19_800 * 86_400_000L
        archive.open(QuoteManifest("XAUUSD", "file", "Dukascopy", 1_000, "USER", false)).use { w -> w.covers(start); w.add(RawQuote(start + 5, 2_000_000, 2_000_300)); w.finish() }
        val tag = "XAUUSDfile"
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.STORAGE)) } } }
        rule.waitUntil(10_000) { shown("quotes_check_$tag") }
        press("quotes_check_$tag")
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Every day is whole.").fetchSemanticsNodes().isNotEmpty() }
        File(temp.root, "quotes").walk().first { it.isFile && it.extension != "json" }.let { f -> f.writeBytes(f.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }) }
        press("quotes_check_$tag")
        rule.waitUntil(10_000) { rule.onAllNodesWithText("damaged or missing", substring = true).fetchSemanticsNodes().isNotEmpty() }
        press("quotes_delete_$tag")
        rule.waitForIdle()
        assertTrue("one tap deletes nothing", archive.all().size == 1)
        press("quotes_delete_$tag")
        rule.waitUntil(10_000) { !shown("quotes_check_$tag") }
        assertTrue(archive.all().isEmpty())
    }
}
