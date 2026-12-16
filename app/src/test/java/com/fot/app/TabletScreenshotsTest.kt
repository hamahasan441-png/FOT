package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.fot.feature.dashboard.DashboardScreen
import com.fot.feature.intelligence.AiIntelligenceScreen
import com.fot.feature.intelligence.DecisionReplayScreen
import com.fot.feature.intelligence.RiskDashboardScreen
import com.fot.feature.intelligence.SignalCenterScreen
import com.fot.feature.intelligence.SignalDetailScreen
import com.fot.feature.intelligence.StrategyIntelligenceScreen
import com.fot.feature.marketwatch.MarketWatchScreen
import com.fot.feature.settings.SettingsScreen
import com.fot.feature.virtual.VirtualTradingScreen
import com.fot.feature.workspace.ChartScreen
import com.fot.feature.workspace.WorkspaceScreen
import org.robolectric.annotation.GraphicsMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Records rendered tablet screenshots (1280 × 800 dp, mdpi): navigation rail shell and the ten
 * high-fidelity screens plus trade planning and replay. Proves responsive foundations without
 * locking D13-13 device priority.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")
class TabletScreenshotsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun tablet_shell_chart_terminal() = rule.captureFot("tablet_shell_chart_terminal") { FotApp(uiState = FotUiState()) }

    @Test
    fun tablet_scr01_dashboard() = rule.captureFot("tablet_scr01_dashboard") { DashboardScreen() }

    @Test
    fun tablet_scr02_workspace_intelligence() = rule.captureFot("tablet_scr02_workspace_intelligence") { WorkspaceScreen() }

    @Test
    fun tablet_scr02_workspace_plan() {
        rule.captureFotAfter(
            name = "tablet_scr02_workspace_plan",
            interaction = { onNodeWithTag("right_tab_1").performClick() },
        ) { WorkspaceScreen() }
    }

    @Test
    fun tablet_scr03_chart() = rule.captureFot("tablet_scr03_chart") { ChartScreen() }

    @Test
    fun tablet_scr04_market_watch() = rule.captureFot("tablet_scr04_market_watch") { MarketWatchScreen() }

    @Test
    fun tablet_scr05_signal_center() = rule.captureFot("tablet_scr05_signal_center") { SignalCenterScreen() }

    @Test
    fun tablet_scr06_signal_detail() = rule.captureFot("tablet_scr06_signal_detail") { SignalDetailScreen() }

    @Test
    fun tablet_scr07_ai_intelligence() = rule.captureFot("tablet_scr07_ai_intelligence") { AiIntelligenceScreen() }

    @Test
    fun tablet_scr08_strategy_intelligence() = rule.captureFot("tablet_scr08_strategy_intelligence") { StrategyIntelligenceScreen() }

    @Test
    fun tablet_scr12_virtual_trading() = rule.captureFot("tablet_scr12_virtual_trading") { VirtualTradingScreen() }

    @Test
    fun tablet_scr17_risk_dashboard() = rule.captureFot("tablet_scr17_risk_dashboard") { RiskDashboardScreen() }

    @Test
    fun tablet_scr22_decision_replay() = rule.captureFot("tablet_scr22_decision_replay") { DecisionReplayScreen() }

    @Test
    fun tablet_scr24_settings() = rule.captureFot("tablet_scr24_settings") { SettingsScreen() }
}
