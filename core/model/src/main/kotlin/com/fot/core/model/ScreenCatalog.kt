package com.fot.core.model

import com.fot.core.common.FotLabels

enum class ScreenGroup(val label: String) {
    OVERVIEW("Overview"),
    WORKSPACE("Workspace"),
    INTELLIGENCE("Intelligence"),
    VIRTUAL("Virtual & Research"),
    SETTINGS("Data & Settings"),
}

/**
 * Canonical inventory of the 25 screens from fot-p1/registers/screens.csv.
 * IDs, titles and order must not drift from the P1 register.
 * P2 screenshots are captured for every entry and validated by tools/phase2/validate_phase2.py.
 *
 * V5 N01: a legacy view. The target IA is [FotDestinations]; every id here resolves to a
 * destination through [destination] (tested).
 */
@Deprecated("V5 N01: legacy screen inventory; navigate by FotDestinations (each id resolves via FotDestinations.forLegacyId).")
enum class FotScreen(
    val id: String,
    val title: String,
    val group: ScreenGroup,
    val route: String,
    val mockupFidelity: MockupFidelity,
) {
    DASHBOARD("SCR-01", "Main Dashboard", ScreenGroup.OVERVIEW, "dashboard", MockupFidelity.HIGH),
    WORKSPACE("SCR-02", "Full Trading Workspace", ScreenGroup.WORKSPACE, "workspace", MockupFidelity.HIGH),
    CHART("SCR-03", "Institutional Chart", ScreenGroup.WORKSPACE, "chart", MockupFidelity.HIGH),
    MARKET_WATCH("SCR-04", "Market Watch", ScreenGroup.WORKSPACE, "market-watch", MockupFidelity.HIGH),
    SIGNAL_CENTER("SCR-05", "Signal Center", ScreenGroup.INTELLIGENCE, "signals", MockupFidelity.HIGH),
    SIGNAL_DETAIL("SCR-06", "Signal Detail", ScreenGroup.INTELLIGENCE, "signals/{signalId}", MockupFidelity.HIGH),
    AI_INTELLIGENCE("SCR-07", "AI Intelligence Center", ScreenGroup.INTELLIGENCE, "intelligence", MockupFidelity.HIGH),
    STRATEGY_INTELLIGENCE("SCR-08", "Strategy Intelligence", ScreenGroup.INTELLIGENCE, "strategies", MockupFidelity.MOCKUP),
    STRATEGY_DETAIL("SCR-09", "Strategy Detail", ScreenGroup.INTELLIGENCE, "strategies/{strategyId}", MockupFidelity.MOCKUP),
    QUANT_RESEARCH("SCR-10", "Quant Research", ScreenGroup.VIRTUAL, "research", MockupFidelity.MOCKUP),
    BACKTESTING("SCR-11", "Backtesting Workspace", ScreenGroup.VIRTUAL, "backtesting", MockupFidelity.MOCKUP),
    VIRTUAL_TRADING("SCR-12", "Virtual Trading", ScreenGroup.VIRTUAL, "virtual", MockupFidelity.HIGH),
    VIRTUAL_ORDER("SCR-13", "Virtual Order Detail", ScreenGroup.VIRTUAL, "virtual/orders/{orderId}", MockupFidelity.MOCKUP),
    VIRTUAL_POSITION("SCR-14", "Virtual Position Management", ScreenGroup.VIRTUAL, "virtual/positions/{positionId}", MockupFidelity.MOCKUP),
    TRADE_HISTORY("SCR-15", "Trade History", ScreenGroup.VIRTUAL, "virtual/history", MockupFidelity.MOCKUP),
    PERFORMANCE("SCR-16", "Performance Analytics", ScreenGroup.VIRTUAL, "performance", MockupFidelity.MOCKUP),
    RISK("SCR-17", "Risk Dashboard", ScreenGroup.INTELLIGENCE, "risk", MockupFidelity.HIGH),
    BROKER_CONNECTIONS("SCR-18", "Broker Connections", ScreenGroup.SETTINGS, "brokers", MockupFidelity.MOCKUP),
    AI_PROVIDERS("SCR-19", "AI Provider Management", ScreenGroup.SETTINGS, "ai-providers", MockupFidelity.MOCKUP),
    DATA_PROVIDERS("SCR-20", "Data Provider Management", ScreenGroup.SETTINGS, "data-providers", MockupFidelity.MOCKUP),
    LEARNING_MEMORY("SCR-21", "Learning and Memory Center", ScreenGroup.INTELLIGENCE, "learning", MockupFidelity.MOCKUP),
    DECISION_REPLAY("SCR-22", "Decision Replay", ScreenGroup.INTELLIGENCE, "replay", MockupFidelity.MOCKUP),
    NOTIFICATIONS("SCR-23", "Notifications and Alerts", ScreenGroup.SETTINGS, "alerts", MockupFidelity.MOCKUP),
    SETTINGS("SCR-24", "Settings", ScreenGroup.SETTINGS, "settings", MockupFidelity.MOCKUP),
    DATA_BACKUP_AUDIT("SCR-25", "Data Backup and Audit Center", ScreenGroup.SETTINGS, "backup-audit", MockupFidelity.MOCKUP);

    /** Extra labels that must appear in the screen when data is synthetic. */
    val syntheticNotice: String get() = FotLabels.SYNTHETIC_DATA

    /** V5 N01: the target destination this legacy screen resolves to. */
    val destination: FotDestination get() = requireNotNull(FotDestinations.forLegacyId(id)) { "FotScreen $id has no destination" }

    companion object {
        fun byId(id: String): FotScreen? = entries.firstOrNull { it.id == id }
        fun byRoute(route: String): FotScreen? = entries.firstOrNull { it.route == route }
        val allIds: List<String> get() = entries.map { it.id }
    }
}

enum class MockupFidelity(val label: String) {
    HIGH("High-fidelity interactive implementation"),
    MOCKUP("Rendered visual mockup with documented specification"),
}
