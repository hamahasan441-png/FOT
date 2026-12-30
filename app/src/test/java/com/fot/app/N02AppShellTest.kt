package com.fot.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDestinations
import com.fot.core.model.shell.FotNavGroups
import com.fot.core.p23.qx.campaign.Campaign
import com.fot.core.p23.qx.campaign.CampaignBook
import com.fot.core.p23.qx.campaign.IdeaReader
import com.fot.core.p23.qx.campaign.Permission
import com.fot.core.p23.storage.P23JsonStore
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.ChartToolboxTab
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Shared helpers for the V5 N02 shell tests. */
internal object ShellTestSupport {
    /** Opens a part of the toolbox of the chart, whether another one is open or not. */
    fun tools(rule: ComposeContentTestRule, tab: ChartToolboxTab) {
        if (rule.onAllNodesWithTag("terminal_toolbox").fetchSemanticsNodes().isEmpty()) rule.onNodeWithTag("terminal_tools_toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_toolbox_tab_${tab.ordinal}").performScrollTo().performClick()
        rule.waitForIdle()
    }

    /**
     * Waits for the first reading of the engines. It is worked out on a thread of its own, and its marks can widen the
     * price scale. A test that measures the chart, or taps twice at one place, must not meet that moment.
     */
    fun reading(rule: androidx.compose.ui.test.junit4.ComposeTestRule, c: com.fot.feature.workspace.terminal.TerminalController) {
        rule.waitUntil(60_000) { mainTurn(); c.readingOf() != null }
        rule.waitForIdle()
    }

    /** Opens a section of Research from its list. */
    fun section(rule: ComposeContentTestRule, tag: String) {
        rule.onNodeWithTag("quant_section_menu").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("quant_dest_$tag").performScrollTo().performClick()
        rule.waitForIdle()
    }

    fun tagPrefix(prefix: String) = SemanticsMatcher("testTag starts with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }

    /** Every route the catalog knows, with sample values for parameterised ones. */
    /**
     * The Lab takes the whole screen. It has no bar of the shell, and without a mission no chart either, so there are no prices
     * without a source. With a mission the line above its chart names the source ([OmegaLabUiTest]).
     */
    fun assertLabHasNoBars(rule: androidx.compose.ui.test.junit4.ComposeTestRule) {
        rule.onNodeWithTag("lab_empty").assertExists()
        listOf("fot_shell_provenance", "fot_global_status", "fot_bottom_bar", "lab_chart").forEach { assertEquals(it, 0, rule.onAllNodesWithTag(it, useUnmergedTree = true).fetchSemanticsNodes().size) }
    }

    fun concreteRoutes(): List<String> = FotDestinations.knownRoutes.map { r ->
        when (r) {
            "signals/{signalId}" -> "signals/SIG-DEMO-001"
            "strategies/{strategyId}" -> "strategies/${SyntheticFixtures.strategies().first().id}"
            "virtual/orders/{orderId}" -> "virtual/orders/${SyntheticFixtures.virtualOrders().first().id}"
            "virtual/positions/{positionId}" -> "virtual/positions/${SyntheticFixtures.virtualPositions().first().id}"
            // V5 N03: the catalog now also knows `quant-os/<section>`.
            "quant-os/{section}" -> "quant-os/backtest_lab"
            "terminal/{workspace}" -> "terminal/replay"
            "master-ai/{section}" -> "master-ai/risk"
            "research/{section}" -> "research/discovery"
            "memory/{section}" -> "memory/saved_research"
            else -> r
        }
    }.sorted()

    /** A campaign of the owner that has begun, as the phone keeps it. */
    fun saveCampaign() {
        // It asks Android for time at night. Here Android knows no battery, so its real watch for the charger would fail.
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
        val reading = IdeaReader.read("After a fast fall, Bitcoin often turns").reading!!
        val c = Campaign("made", 1, 1L, "After a fast fall", "After a fast fall, Bitcoin often turns", reading, Permission(IdeaReader.markets.take(1), 14, 40, "0"), nights = listOf("2026-12-28", "2026-12-29"))
        val file = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "fot/p2.2/campaigns.json").apply { parentFile!!.mkdirs() }
        assertTrue(P23JsonStore(file, CampaignBook.serializer()).save(CampaignBook(listOf(c))))
    }

    fun shown(nav: NavHostController): String? = nav.currentBackStackEntry?.let { concreteRoute(it.destination.route, it.arguments) }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class N02AppShellPhoneTest {
    @get:Rule
    val rule = createComposeRule()
    private lateinit var nav: NavHostController

    private fun launch() {
        rule.setContent {
            nav = rememberNavController()
            FotApp(uiState = FotUiState(), navController = nav)
        }
        rule.waitForIdle()
    }

    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    /** V5-DEC-10: exactly three main destinations. */
    @Test
    fun bottomBarHasExactlyTheThreeMainScreens() {
        launch()
        val tags = rule.onAllNodes(ShellTestSupport.tagPrefix("bottom_nav_")).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }
        assertEquals(listOf("chart", "research", "settings").map { "bottom_nav_$it" }, tags)
    }

    /** Prompt §7 and acceptance 1–2: one badge, one status bar, one bottom bar on every catalog route. */
    @Test
    fun everyCatalogRouteShowsOneProvenanceBadgeOneStatusBarAndOneBottomBar() {
        launch()
        val routes = ShellTestSupport.concreteRoutes()
        assertTrue("routes: $routes", routes.size >= 30)
        for (route in routes) {
            rule.runOnIdle { nav.navigate(route) { launchSingleTop = true } }
            rule.waitForIdle()
            // Every route of the catalog, old or new, opens the screen of today; the settings open over it.
            val now = FotDestinations.currentRoute(route)
            if (now == "settings") {
                assertEquals("$route opens the panel", 1, count("settings_panel"))
                rule.onNodeWithTag("settings_close").performClick()
                rule.waitForIdle()
                assertEquals(0, count("settings_panel"))
            } else {
                val expected = if (now!!.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX)) "terminal" else now
                assertEquals("$route opens $now", expected, rule.runOnIdle { ShellTestSupport.shown(nav) })
            }
            if (now == FotDestinations.LAB_ROUTE) {
                ShellTestSupport.assertLabHasNoBars(rule)
                continue
            }
            assertEquals("$route: provenance badges in the shell", 1, count("fot_shell_provenance"))
            assertEquals("$route: global status bars", 1, count("fot_global_status"))
            assertEquals("$route: bottom bars", 1, count("fot_bottom_bar"))
            assertEquals("$route: synthetic data is labelled SYNTHETIC", 1, count("fot_provenance_synthetic"))
            assertEquals("$route: nothing claims LIVE", 0, count("fot_provenance_live"))
            assertTrue("$route: no second (terminal) bottom bar", rule.onAllNodes(ShellTestSupport.tagPrefix("mobile_ws_"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun riskIsUnknownOnStartAndTappingItOpensTheRiskSection() {
        launch()
        rule.onNodeWithTag("fot_shell_risk").assertIsDisplayed()
        assertEquals(1, count("fot_risk_unknown"))
        rule.onNodeWithTag("fot_shell_risk").performClick()
        rule.waitForIdle()
        assertEquals("master-ai/risk", rule.runOnIdle { ShellTestSupport.shown(nav) })
        rule.onNodeWithTag("risk_paper").assertExists()
    }

    /** Prompt §8 and acceptance 3: chrome (global top bar + status bar + bottom bar) ≤ 15% on Compact. */
    @Test
    fun compactChromeIsWithinFifteenPercentOfTheViewport() {
        launch()
        val root = rule.onNodeWithTag("fot_root").fetchSemanticsNode().boundsInRoot.height
        val content = rule.onNodeWithTag("fot_shell_content").fetchSemanticsNode().boundsInRoot.height
        val share = (root - content) / root
        println("N02 chrome Compact 360x800: %.1f of %.1f px = %.1f%%".format(root - content, root, share * 100))
        listOf("fot_top_bar", "fot_top_bar_instrument", "fot_shell_provenance", "fot_shell_risk", "fot_top_bar_search", "fot_top_bar_master_ai", "fot_global_status", "fot_bottom_bar").forEach { t ->
            println("N02 bar $t ${rule.onNodeWithTag(t).fetchSemanticsNode().boundsInRoot}")
        }
        assertTrue("chrome ${share * 100}%", share <= 0.15f + 1e-3f)
    }

    @Test
    fun institutionalTerminalInTheShellUsesAHeaderWorkspaceSelectorNotASecondBottomBar() {
        launch()
        rule.runOnIdle { nav.navigate("institutional-terminal") }
        rule.waitForIdle()
        assertEquals(1, count("fot_bottom_bar"))
        // V5 N03: the route now opens the Unified Terminal (Trading Focus), whose selector lists every unified
        // workspace; it replaced the institutional-only selector in the same header slot.
        rule.onNodeWithTag("unified_workspace_selector").assertExists()
        assertEquals(0, count("institutional_workspace_selector"))
        assertEquals(0, count("institutional_feed_status"))
        assertEquals(0, count("institutional_quality"))
    }

    @Test
    fun thePagesOutsideTheSectionsShowBreadcrumbsThatNavigateBack() {
        launch()
        rule.runOnIdle { nav.navigate("strategy-builder") }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_breadcrumbs").assertExists()
        rule.onNodeWithTag("fot_breadcrumb_0", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals("research/autopilot", rule.runOnIdle { ShellTestSupport.shown(nav) })
        assertEquals("the sections have their own row", 0, count("fot_breadcrumbs"))
    }

    @Test
    fun aScreenOpensItsLastSectionAndBackReturnsToTheChart() {
        launch()
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        assertEquals("research/autopilot", rule.runOnIdle { ShellTestSupport.shown(nav) })
        ShellTestSupport.section(rule, "backtest_lab")
        assertEquals("research/backtest_lab", rule.runOnIdle { ShellTestSupport.shown(nav) })
        ShellTestSupport.section(rule, "knowledge")
        assertEquals("memory/knowledge", rule.runOnIdle { ShellTestSupport.shown(nav) })
        rule.onNodeWithTag("knowledge_panel").assertExists()
        rule.onNodeWithTag("bottom_nav_chart").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        assertEquals("memory/knowledge", rule.runOnIdle { ShellTestSupport.shown(nav) })
        assertEquals("only the chart lies below", 2, rule.runOnIdle { nav.currentBackStack.value.count { it.destination.route != null } })
        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        assertEquals("terminal", rule.runOnIdle { ShellTestSupport.shown(nav) })
    }

    /** The autopilot says on the chart what it does, in one line, and only there. */
    @Test
    fun aCampaignHasOneLineBelowTheChart() {
        ShellTestSupport.saveCampaign()
        launch()
        rule.waitUntil(20_000) { mainTurn(); count("autopilot_strip") == 1 }
        rule.onNodeWithTag("autopilot_strip").assertTextContains("night 2 of 14", substring = true)
        fun height(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height
        assertTrue("the chart keeps ${height("terminal_chart_pane_0") / height("fot_root")}", height("terminal_chart_pane_0") / height("fot_root") >= 0.70f)
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        assertEquals(0, count("autopilot_strip"))
    }

    /** The directive of the owner: the chart gets nine tenths of the screen when the controls are away. */
    @Test
    fun aFullChartLeavesNineTenthsToTheChartAndComesBack() {
        launch()
        fun chart() = rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().boundsInRoot.let { it.height * it.width }
        val root = rule.onNodeWithTag("fot_root").fetchSemanticsNode().boundsInRoot.let { it.height * it.width }
        println("chart share with the bars: %.1f%%".format(chart() / root * 100))
        assertTrue("with the bars ${chart() / root}", chart() / root >= 0.70f)
        rule.onNodeWithTag("terminal_immersive_toggle").performClick()
        rule.waitForIdle()
        println("chart share of the full chart: %.1f%%".format(chart() / root * 100))
        assertTrue("full ${chart() / root}", chart() / root >= 0.90f)
        assertEquals(0, count("fot_bottom_bar") + count("fot_top_bar") + count("terminal_toolbox"))
        rule.onNodeWithTag("terminal_full_chart_line").assertExists()
        rule.onNode(androidx.compose.ui.test.hasText("SYNTHETIC DEMO", substring = true) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("terminal_full_chart_line"))).assertExists()
        rule.onNodeWithTag("terminal_full_speak").assertExists()
        rule.onNodeWithTag("terminal_full_master_ai").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chat_input").assertExists()
        rule.onNodeWithTag("master_ai_close").performClick()
        rule.onNodeWithTag("terminal_exit_immersive").performClick()
        rule.waitForIdle()
        assertEquals(1, count("fot_bottom_bar"))
    }

    @Test
    fun onAPhoneTheSheetMakesRoomForTheMarkOfASource() {
        launch()
        rule.onNodeWithTag("fot_top_bar_master_ai").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chat_input").performTextInput("Where are support and resistance?")
        rule.onNodeWithTag("chat_send").performScrollTo().performClick()
        rule.waitUntil(60_000) { mainTurn(); count("chart_answer_marks") == 1 }
        rule.waitForIdle()
        val evidence = androidx.compose.ui.test.hasText("Evidence (", substring = true)
        // The chip stands in a row that scrolls sideways, and a test scrolls only that one.
        rule.onNode(evidence).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_evidence_show_E1").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("the sheet lay on the lower part of the chart", 0, count("master_ai_sheet"))
        assertEquals(1, count("chart_answer_marks"))
        rule.onNodeWithTag("chart_quick_marks").assertExists()
    }

    @Test
    fun masterAiOpensOverEveryScreenAndTheChartStaysVisible() {
        launch()
        rule.onNodeWithTag("fot_top_bar_master_ai").performClick()
        rule.waitForIdle()
        val sheet = rule.onNodeWithTag("master_ai_sheet").fetchSemanticsNode().boundsInRoot
        val pane = rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().boundsInRoot
        assertTrue("$pane above $sheet", sheet.top > pane.top + pane.height * 0.2f)
        rule.onNodeWithTag("chat_input").assertExists()
        rule.onNodeWithTag("master_ai_tall").performClick()
        rule.waitForIdle()
        assertTrue(rule.onNodeWithTag("master_ai_sheet").fetchSemanticsNode().boundsInRoot.height > sheet.height * 1.5f)
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("master_ai_sheet").assertExists()
        rule.onNodeWithTag("master_ai_close").performClick()
        rule.waitForIdle()
        assertEquals(0, count("master_ai_sheet"))
        assertEquals("research/autopilot", rule.runOnIdle { ShellTestSupport.shown(nav) })
    }

    @Test
    fun theSettingsPanelOpensOverTheScreenAndKeepsIt() {
        launch()
        rule.runOnIdle { nav.navigate("memory/knowledge") }
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_settings").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_panel").assertExists()
        assertEquals("every category starts closed", 0, SettingsCategory.entries.sumOf { count("settings_open_${it.tag}") })
        for ((category, tags) in listOf(
            SettingsCategory.CHART to listOf("settings_appearance_card", "settings_workspace_card"), SettingsCategory.MASTER_AI to listOf("master_ai_settings", "p23_gateway_url_input"),
            SettingsCategory.PAPER to listOf("p23_paper_enable", "quant_settings_pause"), SettingsCategory.AI_VISUAL to listOf("ai_visual_settings"),
        )) {
            rule.onNodeWithTag("settings_category_${category.tag}").performScrollTo().performClick()
            rule.waitForIdle()
            tags.forEach { rule.onNodeWithTag(it).assertExists() }
            rule.onNodeWithTag("settings_category_${category.tag}").performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(0, count("settings_open_${category.tag}"))
        }
        assertEquals("the screen below stays", "memory/knowledge", rule.runOnIdle { ShellTestSupport.shown(nav) })
        rule.onNodeWithTag("settings_close").performClick()
        rule.waitForIdle()
        assertEquals(0, count("settings_panel"))
        rule.onNodeWithTag("knowledge_panel").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")
class N02AppShellExpandedTest {
    @get:Rule
    val rule = createComposeRule()
    private lateinit var nav: NavHostController

    private fun launch() {
        rule.setContent {
            nav = rememberNavController()
            FotApp(uiState = FotUiState(), navController = nav)
        }
        rule.waitForIdle()
    }

    @Test
    fun aCampaignStandsInTheStatusBarOfAWideScreen() {
        ShellTestSupport.saveCampaign()
        launch()
        rule.waitUntil(20_000) { mainTurn(); rule.onAllNodes(hasText("night 2 of 14", substring = true) and hasTestTag("fot_global_status_jobs"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodesWithTag("autopilot_strip").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun railShowsTheThreeScreensAndOpensTheSettingsPanel() {
        launch()
        val tags = rule.onAllNodes(ShellTestSupport.tagPrefix("rail_nav_")).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        assertEquals(FotNavGroups.items.map { "rail_nav_${it.key}" }, tags)
        assertEquals(3, tags.size)
        assertTrue(rule.onAllNodesWithTag("fot_bottom_bar").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("rail_nav_settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_panel").assertIsDisplayed()
        // Beside the panel the chart stays visible, and a tap on it closes the panel.
        val panel = rule.onNodeWithTag("settings_panel").fetchSemanticsNode().boundsInRoot
        val root = rule.onNodeWithTag("fot_root").fetchSemanticsNode().boundsInRoot
        assertTrue("$panel in $root", panel.left > root.width * 0.4f)
        rule.onNodeWithTag("settings_scrim").performTouchInput { click(androidx.compose.ui.geometry.Offset(10f, 200f)) }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_panel").assertDoesNotExist()
        rule.onNodeWithTag("rail_nav_research").performClick()
        rule.waitForIdle()
        assertEquals("research/autopilot", rule.runOnIdle { ShellTestSupport.shown(nav) })
    }

    @Test
    fun expandedChromeIsWithinTenPercentOfTheViewport() {
        launch()
        val root = rule.onNodeWithTag("fot_root").fetchSemanticsNode().boundsInRoot.height
        val content = rule.onNodeWithTag("fot_shell_content").fetchSemanticsNode().boundsInRoot.height
        val share = (root - content) / root
        println("N02 chrome Expanded 1280x800: %.1f of %.1f px = %.1f%%".format(root - content, root, share * 100))
        assertTrue("chrome ${share * 100}%", share <= 0.10f + 1e-3f)
    }

    @Test
    fun everyCatalogRouteShowsOneProvenanceBadgeAndOneStatusBarOnExpanded() {
        launch()
        for (route in ShellTestSupport.concreteRoutes()) {
            rule.runOnIdle { nav.navigate(route) { launchSingleTop = true } }
            rule.waitForIdle()
            if (route == FotDestinations.LAB_ROUTE) {
                ShellTestSupport.assertLabHasNoBars(rule)
                continue
            }
            assertEquals("$route: badges", 1, rule.onAllNodesWithTag("fot_shell_provenance", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals("$route: status bars", 1, rule.onAllNodesWithTag("fot_global_status", useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }
}

/** Edge cases (prompt §13): landscape phone and 2.0× font keep every shell item visible. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w800dp-h360dp-xhdpi")
class N02AppShellLandscapePhoneTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun landscapePhoneKeepsBadgeRiskSearchAndContent() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_global_status_mode").assertIsDisplayed()
        rule.onNodeWithTag("fot_shell_provenance").assertIsDisplayed()
        rule.onNodeWithTag("fot_shell_risk").assertIsDisplayed()
        rule.onNodeWithTag("fot_top_bar_search").assertIsDisplayed()
        rule.onNodeWithTag("fot_global_status").assertIsDisplayed()
        val content = rule.onNodeWithTag("fot_shell_content").fetchSemanticsNode().boundsInRoot.height
        val root = rule.onNodeWithTag("fot_root").fetchSemanticsNode().boundsInRoot.height
        println("N02 chrome landscape phone 800x360: %.1f%%".format((root - content) / root * 100))
        assertTrue("content keeps most of the height", content / root >= 0.7f)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi", fontScale = 2.0f)
class N02AppShellLargeFontTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun whereOrdersGoIsAlwaysVisible() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_global_status_mode").assertIsDisplayed().assertTextContains("PAPER")
    }

    @Test
    fun twoTimesFontWrapsTheTopBarInsteadOfClippingIt() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_shell_provenance").assertIsDisplayed()
        rule.onNodeWithTag("fot_shell_risk").assertIsDisplayed()
        rule.onNodeWithTag("fot_top_bar_search").assertIsDisplayed()
        rule.onNodeWithTag("bottom_nav_settings").assertIsDisplayed()
        rule.onNodeWithTag("fot_top_bar_master_ai").assertIsDisplayed()
        val search = rule.onNodeWithTag("fot_top_bar_search").fetchSemanticsNode().boundsInRoot
        val root = rule.onNodeWithTag("fot_root").fetchSemanticsNode().boundsInRoot
        assertTrue("search stays on screen: $search in $root", search.right <= root.right + 0.5f)
    }
}
