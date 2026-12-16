package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotScreenScaffold
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.feature.dashboard.DashboardScreen
import com.fot.feature.intelligence.AiIntelligenceScreen
import com.fot.feature.intelligence.DecisionReplayScreen
import com.fot.feature.intelligence.LearningMemoryScreen
import com.fot.feature.intelligence.RiskDashboardScreen
import com.fot.feature.intelligence.SignalCenterScreen
import com.fot.feature.intelligence.SignalDetailScreen
import com.fot.feature.intelligence.StrategyDetailScreen
import com.fot.feature.intelligence.StrategyIntelligenceScreen
import com.fot.feature.marketwatch.MarketWatchScreen
import com.fot.feature.research.BacktestingWorkspaceScreen
import com.fot.feature.research.PerformanceAnalyticsScreen
import com.fot.feature.research.QuantResearchScreen
import com.fot.feature.settings.AiProviderManagementScreen
import com.fot.feature.settings.BrokerConnectionsScreen
import com.fot.feature.settings.DataBackupAuditScreen
import com.fot.feature.settings.DataProviderManagementScreen
import com.fot.feature.settings.MoreScreen
import com.fot.feature.settings.NotificationsAlertsScreen
import com.fot.feature.settings.SettingsScreen
import com.fot.feature.virtual.TradeHistoryScreen
import com.fot.feature.virtual.VirtualOrderDetailScreen
import com.fot.feature.virtual.VirtualPositionManagementScreen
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
 * Records genuine rendered screenshots of all 25 canonical screens (plus the More hub and the
 * Plan tab of SCR-02) at a representative phone viewport (412 × 915 dp, xhdpi).
 * Run with: ./gradlew :app:recordRoborazziDebug --tests '*PhoneScreenshotsTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class PhoneScreenshotsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun scr01_dashboard() = rule.captureFot("scr01_dashboard") { DashboardScreen() }

    @Test
    fun scr02_workspace() = rule.captureFot("scr02_workspace") { WorkspaceScreen() }

    @Test
    fun scr02_workspace_plan_tab() {
        rule.captureFotAfter(
            name = "scr02_workspace_plan_tab",
            interaction = { onNodeWithTag("workspace_tab_1").performClick() },
        ) { WorkspaceScreen() }
    }

    @Test
    fun scr03_chart() = rule.captureFot("scr03_chart") { ChartScreen() }

    @Test
    fun scr04_market_watch() = rule.captureFot("scr04_market_watch") { MarketWatchScreen() }

    @Test
    fun scr05_signal_center() = rule.captureFot("scr05_signal_center") { SignalCenterScreen() }

    @Test
    fun scr06_signal_detail() = rule.captureFot("scr06_signal_detail") { SignalDetailScreen() }

    @Test
    fun scr07_ai_intelligence() = rule.captureFot("scr07_ai_intelligence") { AiIntelligenceScreen() }

    @Test
    fun scr08_strategy_intelligence() = rule.captureFot("scr08_strategy_intelligence") { StrategyIntelligenceScreen() }

    @Test
    fun scr09_strategy_detail() = rule.captureFot("scr09_strategy_detail") { StrategyDetailScreen() }

    @Test
    fun scr10_quant_research() = rule.captureFot("scr10_quant_research") { QuantResearchScreen() }

    @Test
    fun scr11_backtesting_workspace() = rule.captureFot("scr11_backtesting_workspace") { BacktestingWorkspaceScreen() }

    @Test
    fun scr12_virtual_trading() = rule.captureFot("scr12_virtual_trading") { VirtualTradingScreen() }

    @Test
    fun scr13_virtual_order_detail() = rule.captureFot("scr13_virtual_order_detail") { VirtualOrderDetailScreen() }

    @Test
    fun scr14_virtual_position_management() = rule.captureFot("scr14_virtual_position_management") { VirtualPositionManagementScreen() }

    @Test
    fun scr15_trade_history() = rule.captureFot("scr15_trade_history") { TradeHistoryScreen() }

    @Test
    fun scr16_performance_analytics() = rule.captureFot("scr16_performance_analytics") { PerformanceAnalyticsScreen() }

    @Test
    fun scr17_risk_dashboard() = rule.captureFot("scr17_risk_dashboard") { RiskDashboardScreen() }

    @Test
    fun scr18_broker_connections() = rule.captureFot("scr18_broker_connections") { BrokerConnectionsScreen() }

    @Test
    fun scr19_ai_provider_management() = rule.captureFot("scr19_ai_provider_management") { AiProviderManagementScreen() }

    @Test
    fun scr20_data_provider_management() = rule.captureFot("scr20_data_provider_management") { DataProviderManagementScreen() }

    @Test
    fun scr21_learning_memory() = rule.captureFot("scr21_learning_memory") { LearningMemoryScreen() }

    @Test
    fun scr22_decision_replay() = rule.captureFot("scr22_decision_replay") { DecisionReplayScreen() }

    @Test
    fun scr23_notifications_alerts() = rule.captureFot("scr23_notifications_alerts") { NotificationsAlertsScreen() }

    @Test
    fun scr24_settings() = rule.captureFot("scr24_settings") { SettingsScreen() }

    @Test
    fun scr24_settings_high_contrast() = rule.captureFot(
        name = "scr24_settings_high_contrast",
        appearance = FotAppearance.HIGH_CONTRAST,
    ) { SettingsScreen(appearance = FotAppearance.HIGH_CONTRAST) }

    @Test
    fun scr25_data_backup_audit() = rule.captureFot("scr25_data_backup_audit") { DataBackupAuditScreen() }

    @Test
    fun more_hub() = rule.captureFot("more_hub") {
        FotScreenScaffold(title = "More", subtitle = "All 25 canonical screens · Phase 2 demo build") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FotSpacing.md)
                    .padding(bottom = 24.dp),
            ) {
                MoreScreen()
            }
        }
    }

    @Test
    fun shell_phone_chart_terminal() = rule.captureFot("shell_phone_chart_terminal") {
        FotApp(uiState = FotUiState())
    }
}
