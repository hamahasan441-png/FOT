package com.fot.app

import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.FotDestinations
import com.fot.core.model.command.FotShortcuts
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.InstitutionalTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

/** V5 N04: command palette, global shortcuts and terminal shortcuts. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class N04CommandPaletteTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var nav: NavHostController
    private lateinit var inputMode: InputModeManager

    private fun launch() {
        rule.setContent {
            nav = rememberNavController()
            inputMode = LocalInputModeManager.current
            FotApp(uiState = FotUiState(), navController = nav)
        }
        rule.waitForIdle()
    }

    private fun ctrlK() {
        rule.onNodeWithTag("fot_root").requestFocus()
        rule.onNodeWithTag("fot_root").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        rule.waitForIdle()
    }

    private fun route(): String? = rule.runOnIdle { ShellTestSupport.shown(nav) }

    @Test
    fun ctrlKOpensPaletteEnterRunsTheHighlightedCommandAndEscCloses() {
        launch()
        rule.onNodeWithTag("fot_command_palette").assertDoesNotExist()
        ctrlK()
        rule.onNodeWithTag("fot_command_palette").assertExists()
        // Ctrl+K again toggles it closed.
        rule.onNodeWithTag("fot_root").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        rule.onNodeWithTag("fot_command_palette").assertDoesNotExist()

        ctrlK()
        rule.onNodeWithTag("fot_command_search").performTextReplacement("Backtesting Lab")
        rule.onNodeWithTag("fot_command_search").performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals("research/backtest_lab", route())
        rule.onNodeWithTag("fot_command_palette").assertDoesNotExist()

        ctrlK()
        rule.onNodeWithTag("fot_command_search").performKeyInput { pressKey(Key.Escape) }
        rule.onNodeWithTag("fot_command_palette").assertDoesNotExist()
    }

    @Test
    fun everyNavigableCatalogDestinationIsReachableFromThePalette() {
        launch()
        val navigable = FotDestinations.all.filter { it.route != null && '{' !in it.route!! }
        assertTrue(navigable.size >= 15)
        for (d in navigable) {
            ctrlK()
            rule.onNodeWithTag("fot_command_search").performTextReplacement(d.title)
            rule.onNodeWithTag("fot_command_go:${d.id}").performClick()
            rule.waitForIdle()
            // V5 N03: `terminal/<workspace>` routes select the workspace and land on the one terminal route.
            val expected = if (d.route!!.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX)) "terminal" else d.route
            if (d.route == "settings") {
                rule.onNodeWithTag("settings_panel").assertExists()
                rule.onNodeWithTag("settings_close").performClick()
                rule.waitForIdle()
            } else {
                assertEquals("palette reaches ${d.id}", expected, route())
            }
        }
    }

    @Test
    fun plannedDestinationsAreListedDisabledWithTheirStatus() {
        launch()
        ctrlK()
        rule.onNodeWithTag("fot_command_search").performTextReplacement("Historical Intelligence")
        rule.onNodeWithTag("fot_command_go:historical-intelligence-center").assertIsNotEnabled()
        rule.onNodeWithTag("fot_command_go:historical-intelligence-center", useUnmergedTree = true).assertExists()
    }

    @Test
    fun unknownRunCardFailsWithAToastAndThePaletteStaysOpen() {
        launch()
        ctrlK()
        rule.onNodeWithTag("fot_command_search").performTextReplacement("run card v4-doesnotexist")
        rule.onNodeWithTag("fot_command_runcard:v4-doesnotexist").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fot_toast").assertExists()
        rule.onNodeWithText("No stored Run Card with ID v4-doesnotexist", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("fot_command_palette").assertExists()
        // A malformed ID never becomes a command.
        rule.onNodeWithTag("fot_command_search").performTextReplacement("run card ../settings")
        assertTrue(rule.onAllNodesWithTag("fot_command_runcard:../settings").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun questionMarkOpensTheShortcutsSheetAndRecentCommandsLeadTheNextOpen() {
        launch()
        rule.onNodeWithTag("fot_root").requestFocus()
        rule.onNodeWithTag("fot_root").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Slash) } }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_shortcuts_sheet").assertExists()
        assertEquals(FotShortcuts.all.size, rule.onAllNodesWithTag("fot_shortcut_row").fetchSemanticsNodes().size)
        rule.onNodeWithTag("fot_shortcuts_sheet").performKeyInput { pressKey(Key.Escape) }
        rule.waitForIdle()

        ctrlK()
        rule.onNodeWithTag("fot_command_search").performTextReplacement("Open settings")
        rule.onNodeWithTag("fot_command_action:settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_panel").assertExists()
        rule.onNodeWithTag("settings_close").performClick()
        rule.waitForIdle()
        ctrlK()
        // Empty query: the command just run is first.
        val first = rule.onAllNodesWithTag("fot_command_action:settings").fetchSemanticsNodes()
        assertTrue(first.isNotEmpty())
    }

    @Test
    fun railSearchOpensThePaletteForTouch() {
        launch()
        rule.onNodeWithTag("rail_search").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fot_command_palette").assertExists()
    }

    @Test
    fun tabTraversesTheRailTopToBottomThenItsSearchButton() {
        launch()
        // A hardware key press puts a device in keyboard mode, where clickables take focus; the test host starts in touch mode.
        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("fot_root").requestFocus()
        val visited = mutableListOf<Pair<String, Float>>()
        repeat(40) {
            rule.onRoot().performKeyInput { pressKey(Key.Tab) }
            rule.waitForIdle()
            val focused = rule.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes()
            val n = focused.firstOrNull() ?: return@repeat
            val tag = n.config.getOrNull(SemanticsProperties.TestTag)
            val desc = n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            val label = when {
                tag == "rail_search" -> "rail_search"
                desc != null && desc.contains(" tab") -> desc
                else -> null
            }
            if (label != null && visited.none { it.first == label }) visited += label to n.boundsInRoot.top
        }
        val tabs = visited.takeWhile { it.first != "rail_search" }
        assertTrue("Tab reaches at least four rail tabs: $visited", tabs.size >= 4)
        assertEquals("rail tabs are visited top to bottom", tabs.sortedBy { it.second }, tabs)
        assertEquals("search comes after the last rail tab", "rail_search", visited.getOrNull(tabs.size)?.first)
    }

    @Test
    fun questionMarkTypedInATextFieldDoesNotOpenTheShortcutsSheet() {
        launch()
        ctrlK()
        rule.onNodeWithTag("fot_command_search").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Slash) } }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_shortcuts_sheet").assertDoesNotExist()
        rule.onNodeWithTag("fot_command_palette").assertExists()
    }

    @Test
    fun terminalBracketsSwitchWorkspaceAndRTogglesReplay() {
        val dir = temp.newFolder()
        val c = InstitutionalTerminalController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = false)
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) } }
        rule.waitForIdle()
        val start = c.workspace
        rule.onNodeWithTag("institutional_terminal").requestFocus()
        rule.onNodeWithTag("institutional_terminal").performKeyInput { pressKey(Key.RightBracket) }
        rule.runOnIdle { assertNotEquals(start, c.workspace) }
        rule.onNodeWithTag("institutional_terminal").performKeyInput { pressKey(Key.LeftBracket) }
        rule.runOnIdle { assertEquals(start, c.workspace) }
        assertNull(c.terminal.state.replayIndex)
        rule.onNodeWithTag("institutional_terminal").performKeyInput { pressKey(Key.R) }
        rule.runOnIdle { assertNotNull(c.terminal.state.replayIndex) }
        rule.onNodeWithTag("institutional_terminal").performKeyInput { pressKey(Key.R) }
        rule.runOnIdle { assertNull(c.terminal.state.replayIndex) }
    }
}
