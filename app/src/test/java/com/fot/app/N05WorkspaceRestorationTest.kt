package com.fot.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.fot.core.model.layout.LayoutStore
import com.fot.core.model.layout.LayoutStoreStatus
import com.fot.core.model.shell.FotNavGroup
import com.fot.core.model.shell.FotNavGroups
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * V5 N05 (QA F3): process death on any group restores the same view. A "relaunch" drops the
 * per-process layout store and recreates the whole app composition (fresh controllers and saved
 * state), so everything restored here came from disk.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class N05WorkspaceRestorationTest {
    @get:Rule
    val rule = createComposeRule()
    private lateinit var nav: NavHostController
    private var launchCount by mutableIntStateOf(0)
    private val fotDir: File get() = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "fot")
    private val storeFile: File get() = LayoutStore.fileIn(fotDir)

    @After
    fun dropStores() = LayoutStore.dropSharedInstances()

    private fun launch() {
        rule.setContent {
            key(launchCount) {
                nav = rememberNavController()
                FotApp(uiState = FotUiState(), navController = nav)
            }
        }
        rule.waitForIdle()
    }

    private fun relaunch() {
        rule.runOnIdle {
            LayoutStore.dropSharedInstances()
            launchCount++
        }
        rule.waitForIdle()
    }

    private fun go(route: String) {
        rule.runOnIdle { nav.navigate(route) }
        rule.waitForIdle()
    }

    private fun shownRoute(): String? = rule.runOnIdle {
        nav.currentBackStackEntry?.let { concreteRoute(it.destination.route, it.arguments) }
    }

    /** Compact: the layout menu opens from the command palette (the top bar has no room for its icon). */
    private fun openLayouts() {
        rule.onNodeWithTag("fot_top_bar_search").performClick()
        rule.onNodeWithTag("fot_command_search").performTextReplacement("Layouts")
        rule.onNodeWithTag("fot_command_action:layouts").performClick()
        rule.waitForIdle()
    }

    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun everyScreenRestoresItsLastSectionAfterProcessDeath() {
        val samples = listOf(
            FotNavGroup.RESEARCH to "master-ai/specialists",
            FotNavGroup.RESEARCH to "research/backtest_lab",
            FotNavGroup.RESEARCH to "strategy-builder",
            FotNavGroup.RESEARCH to "memory/saved_research",
            FotNavGroup.CHART to "terminal",
        )
        assertEquals("every screen that keeps a place is covered", FotNavGroup.entries.toSet() - FotNavGroup.SETTINGS, samples.map { it.first }.toSet())
        launch()
        samples.forEach { (group, route) ->
            assertEquals(route, group, FotNavGroups.groupFor(route))
            if (route == "terminal") rule.onNodeWithTag("bottom_nav_chart").performClick() else go(route)
            rule.waitForIdle()
            assertEquals(route, shownRoute())
            relaunch()
            assertEquals("${group.label} restores its last section", route, shownRoute())
            assertEquals(group.layoutKey, LayoutStore.shared(storeFile).session().group)
        }
    }

    /** A session of an earlier version opens the screen that shows that page now. */
    @Test
    fun anOldSavedRouteOpensTheScreenOfToday() {
        launch()
        for ((old, now) in listOf("virtual/positions/POS-1" to "research/paper_trading", "quant-os/learning_center" to "memory/learning_center", "settings" to "terminal")) {
            rule.runOnIdle { LayoutStore.shared(storeFile).updateSession(old, "HOME") }
            relaunch()
            assertEquals(old, now, shownRoute())
            assertEquals("the settings panel is not restored", 0, count("settings_panel"))
        }
    }

    @Test
    fun theTerminalRestoresItsUnifiedWorkspaceAfterProcessDeath() {
        launch()
        rule.onNodeWithTag("unified_workspace_selector").performClick()
        rule.onNodeWithTag("unified_ws_menu_footprint").performClick()
        rule.waitForIdle()
        relaunch()
        assertEquals("terminal", shownRoute())
        assertEquals(1, count("unified_terminal_footprint"))
    }

    @Test
    fun theLayoutMenuSavesAsksBeforeOverwriteAppliesAndResets() {
        launch()
        rule.onNodeWithTag("unified_workspace_selector").performClick()
        rule.onNodeWithTag("unified_ws_menu_footprint").performClick()
        rule.waitForIdle()
        assertEquals("Compact keeps the top bar within its chrome budget: no layout icon", 0, count("layout_menu_button"))

        // Save "Desk".
        openLayouts()
        rule.onNodeWithTag("layout_menu_empty").assertExists()
        rule.onNodeWithTag("layout_menu_save").performClick()
        rule.onNodeWithTag("layout_save_name").performTextInput("Desk")
        rule.onNodeWithTag("layout_save_confirm").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Desk"), LayoutStore.shared(storeFile).layouts("TRADE").map { it.name })

        // Saving the same name asks first; cancelling keeps the old layout.
        rule.onNodeWithTag("unified_workspace_selector").performClick()
        rule.onNodeWithTag("unified_ws_menu_liquidity").performClick()
        openLayouts()
        rule.onNodeWithTag("layout_menu_save").performClick()
        rule.onNodeWithTag("layout_save_name").performTextInput("Desk")
        rule.onNodeWithTag("layout_save_confirm").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("layout_overwrite_confirm").assertExists()
        rule.onNodeWithTag("layout_overwrite_confirm_cancel").performClick()
        rule.waitForIdle()
        val kept = LayoutStore.shared(storeFile).layout("TRADE", "Desk")!!
        assertEquals("FOOTPRINT", kept.sections["institutional"]!!["unifiedWorkspace"])

        // Applying "Desk" brings Footprint back.
        assertEquals(1, count("unified_terminal_liquidity"))
        openLayouts()
        rule.onNodeWithTag("layout_menu_apply_Desk").performClick()
        rule.waitForIdle()
        assertEquals(1, count("unified_terminal_footprint"))

        // Reset asks first, then restores the default workspace; the saved layout stays.
        openLayouts()
        rule.onNodeWithTag("layout_menu_reset").performClick()
        rule.onNodeWithTag("layout_reset_confirm").assertExists()
        rule.onNodeWithTag("layout_reset_confirm_confirm").performClick()
        rule.waitForIdle()
        assertEquals(1, count("unified_terminal_advanced"))
        assertEquals(1, LayoutStore.shared(storeFile).layouts("TRADE").size)

        // Saved layouts survive process death.
        relaunch()
        openLayouts()
        rule.onNodeWithTag("layout_menu_apply_Desk").assertExists()
    }

    @Test
    fun aCorruptStoreIsQuarantinedAndTheAppStartsOnDefaults() {
        storeFile.parentFile!!.mkdirs()
        storeFile.writeText("\u0000\u0001 not a layout")
        launch()
        assertEquals("terminal", shownRoute())
        val quarantine = File(storeFile.parentFile, "quarantine")
        assertTrue(quarantine.list()!!.any { it.startsWith("layout_store.json.corrupt-") })
        go("research")
        relaunch()
        assertEquals("the replaced store works again", "research/discovery", shownRoute())
    }

    @Test
    fun aNewerStoreIsLeftUntouchedAndSavingIsDisabled() {
        storeFile.parentFile!!.mkdirs()
        val newer = "{\"schemaVersion\":99,\"session\":{\"route\":\"research\"}}"
        storeFile.writeText(newer)
        launch()
        assertEquals("a newer session is not half-read", "terminal", shownRoute())
        assertEquals(LayoutStoreStatus.NEWER_SCHEMA_READ_ONLY, LayoutStore.shared(storeFile).status)
        go("backtesting")
        openLayouts()
        rule.onNodeWithTag("layout_menu_save").assertIsNotEnabled()
        assertEquals(newer, storeFile.readText())
    }

    @Test
    fun anUnknownSavedRouteOpensTheTerminal() {
        launch()
        rule.runOnIdle { LayoutStore.shared(storeFile).updateSession("not-a-route", "HOME") }
        relaunch()
        assertEquals("terminal", shownRoute())
        assertNull(restorableRoute("terminal/footprint"))
        assertNull(restorableRoute("institutional-terminal"))
        assertNull(restorableRoute("signals/{signalId}"))
        assertNull(restorableRoute("settings"))
        assertEquals("master-ai/ai_intelligence", restorableRoute("signals/SIG-DEMO-001"))
        assertEquals("research/backtest_lab", restorableRoute("quant-os/backtest_lab"))
    }
}

/** V5 N05: on Medium and wider the layout menu is an icon in the top bar, for the group on screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")
class N05LayoutMenuExpandedTest {
    @get:Rule
    val rule = createComposeRule()
    private lateinit var nav: NavHostController

    @After
    fun dropStores() = LayoutStore.dropSharedInstances()

    @Test
    fun theTopBarIconOpensTheMenuOfTheGroupOnScreen() {
        rule.setContent {
            nav = rememberNavController()
            FotApp(uiState = FotUiState(), navController = nav)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("layout_menu_button").assertExists()
        rule.onNodeWithTag("layout_menu_button").performClick()
        rule.onNodeWithTag("layout_menu_save").performClick()
        rule.onNodeWithTag("layout_save_name").performTextInput("Wide desk")
        rule.onNodeWithTag("layout_save_confirm").performClick()
        rule.waitForIdle()
        val dir = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "fot")
        val saved = LayoutStore.shared(LayoutStore.fileIn(dir)).layout("TRADE", "Wide desk")!!
        assertEquals("terminal", saved.sections[SHELL_LAYOUT_SECTION]!![SHELL_LAYOUT_ROUTE])

        // Research has its own (route-only) layouts.
        rule.runOnIdle { nav.navigate("backtesting") }
        rule.waitForIdle()
        rule.onNodeWithTag("layout_menu_button").performClick()
        rule.onNodeWithTag("layout_menu_empty").assertExists()
        rule.onNodeWithTag("layout_menu_reset").performClick()
        rule.onNodeWithTag("layout_reset_confirm_confirm").performClick()
        rule.waitForIdle()
        assertEquals("reset opens the first section", "research/discovery", rule.runOnIdle { ShellTestSupport.shown(nav) })
    }
}
