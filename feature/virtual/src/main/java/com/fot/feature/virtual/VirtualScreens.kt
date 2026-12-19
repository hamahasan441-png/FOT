package com.fot.feature.virtual

import com.fot.core.designsystem.theme.FotWidthClass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.DirectionBadge
import com.fot.core.designsystem.components.FotAccountHeader
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotOrderSummary
import com.fot.core.designsystem.components.FotPositionSummary
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.FotWarningBanner
import com.fot.core.designsystem.components.VenueBadge
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState
import com.fot.core.model.Venue
import com.fot.core.model.VirtualAccountSummary
import com.fot.core.model.VirtualOrderState
import com.fot.core.model.VirtualOrderSummary
import com.fot.core.model.VirtualPositionSummary

/**
 * SCR-12 Virtual Trading. Overview of the FOT_VIRTUAL demo account, orders, positions and
 * history. Order creation, reset and clone are disabled: no virtual engine exists in Phase 2.
 */
@Composable
fun VirtualTradingScreen(
    state: FotDataState = FotDataState.CONTENT,
    account: VirtualAccountSummary = SyntheticFixtures.virtualAccount,
    orders: List<VirtualOrderSummary> = SyntheticFixtures.virtualOrders(),
    positions: List<VirtualPositionSummary> = SyntheticFixtures.virtualPositions(),
    onBack: (() -> Unit)? = null,
    onOpenOrder: (String) -> Unit = {},
    onOpenPosition: (String) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Positions", "Orders", "History")

    FotStatefulScrollScreen(
        title = "Virtual Trading",
        subtitle = "FOT Virtual demo account · not broker execution",
        state = state,
        onBack = onBack,
        onRetry = onRetry,
        emptyTitle = "No virtual account yet",
        emptyMessage = "A virtual demo account needs the Local Virtual Trading Engine (Phase 10) and approved account defaults (D13-19 UNDECIDED).",
        unavailableReason = "Virtual account data is unavailable. The virtual trading engine is NOT_CONFIGURED (Phase 10).",
        loadingLabels = listOf("Account summary", "Orders & positions"),
        actions = { FotTag("DEMO") },
    ) { degraded ->
        if (degraded) {
            FotWarningBanner("Cached demo positions as of ${SyntheticFixtures.AS_OF_LABEL}. Valuations are stale and new orders are disabled.")
        }
        FotNoticeStrip("Venue banner: FOT Virtual — not broker execution. All balances, orders and positions are synthetic fixtures.", FotTone.WARNING)
        FotAccountHeader(account = account)
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "virtual_tab")
        when (tabIndex) {
            0 -> {
                if (positions.isEmpty()) {
                    FotEmptyState(
                        title = "No open demo positions",
                        message = "Open positions appear after the virtual trading engine fills an order (Phase 10).",
                        modifier = Modifier.testTag("virtual_positions_empty"),
                    )
                } else {
                    positions.forEach { pos ->
                        FotPositionSummary(position = pos, modifier = Modifier.testTag("virtual_position_card"))
                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                            FotButton(text = "Manage position", onClick = { onOpenPosition(pos.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f), testTag = "open_position_${pos.id}")
                            FotButton(text = "Order detail", onClick = { onOpenOrder(orders.first().id) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            1 -> {
                if (orders.isEmpty()) {
                    FotEmptyState(
                        title = "No demo orders",
                        message = "Orders appear after Gate 2 risk and the virtual order state machine exist (Phases 9-10).",
                        modifier = Modifier.testTag("virtual_orders_empty"),
                    )
                } else {
                    orders.forEach { order ->
                        FotOrderSummary(order = order)
                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                            FotButton(text = "Open order detail", onClick = { onOpenOrder(order.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.fillMaxWidth(), testTag = "open_order_${order.id}")
                        }
                    }
                }
            }
            else -> {
                FotEmptyState(
                    title = "No closed demo trades",
                    message = "Closed virtual trades and reviews appear after positions close (Phase 10). No sample history is invented here; Trade History shows the sample-fixture layout.",
                    modifier = Modifier.testTag("virtual_history_empty"),
                )
            }
        }
        Spacer(Modifier.height(FotSpacing.xs))
        FotButton(text = "New demo order", onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth(), testTag = "new_order_button")
        Text(
            "New order disabled: requires deterministic Risk Gate 2 and the virtual order engine (Phases 9-10). Queued offline orders never auto-execute after reconnect.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.warning,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            FotButton(text = "Reset account", onClick = {}, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
            FotButton(text = "Clone account", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
        }
        Text("Reset/clone disabled: account model (D13-19) and fill assumptions (D13-20) are UNDECIDED; no backend exists (D13-08).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Text(SyntheticFixtures.DEMO_TAG + " · no real funds · not trading results", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

/**
 * SCR-13 Virtual Order Detail. Full state history, fill model, costs, linked records and audit.
 * Mockup only: no order state machine or fill engine exists in Phase 2.
 */
@Composable
fun VirtualOrderDetailScreen(
    state: FotDataState = FotDataState.CONTENT,
    order: VirtualOrderSummary = SyntheticFixtures.virtualOrders().first(),
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    val timeline = listOf(
        VirtualOrderState.CREATED,
        VirtualOrderState.VALIDATING,
        VirtualOrderState.APPROVED,
        VirtualOrderState.PENDING,
        VirtualOrderState.PARTIALLY_FILLED,
        VirtualOrderState.FILLED,
    )
    FotStatefulScrollScreen(
        title = "Virtual Order Detail",
        subtitle = "${order.id} · ${order.instrument.symbol} · demo fixture",
        state = state,
        onBack = onBack,
        emptyTitle = "Order not found",
        emptyMessage = "This demo order does not exist in the fixture set.",
        unavailableReason = "Order detail is unavailable. The virtual order engine is NOT_CONFIGURED (Phase 10).",
        loadingLabels = listOf("Order header", "State timeline", "Costs & audit"),
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached order detail — no submission is possible offline. Queued state stays visible and requires revalidation.", FotTone.WARNING)
        }
        FotNoticeStrip("No order submission occurs in Phase 2. This is a synthetic order fixture showing the planned screen layout.", FotTone.INFO)

        FotCard(modifier = Modifier.testTag("order_detail_header")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(order.instrument.symbol, style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                    Spacer(Modifier.width(FotSpacing.xs))
                    DirectionBadge(order.side)
                    Spacer(Modifier.weight(1f))
                    FotBadge(order.state.label, FotTone.WARNING)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Order ID", order.id)
                FotKeyValueRow("Type", order.type, mono = false)
                FotKeyValueRow("Quantity", order.quantityLabel, mono = false)
                FotKeyValueRow("Order price", order.priceLabel)
                FotKeyValueRow("Created", order.createdLabel, mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                VenueBadge(order.venue)
                val note = order.note
                if (note != null) {
                    Spacer(Modifier.height(FotSpacing.xs))
                    Text(note, style = MaterialTheme.typography.bodySmall, color = colors.warning)
                }
            }
        }

        FotCard {
            Column {
                Text("State timeline (ordered list)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                timeline.forEachIndexed { index, s ->
                    val isCurrent = s == order.state
                    val isPast = index < timeline.indexOf(order.state).coerceAtLeast(0) && timeline.contains(order.state)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                        Text("${index + 1}.", style = FotTextStyles.numericSmall, color = colors.accent, modifier = Modifier.width(22.dp))
                        Text(
                            s.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = when {
                                isCurrent -> colors.textPrimary
                                isPast -> colors.textSecondary
                                else -> colors.textMuted
                            },
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            isCurrent -> FotBadge("CURRENT", FotTone.PRIMARY)
                            isPast -> FotBadge("earlier (fixture)", FotTone.NEUTRAL)
                            else -> FotBadge("not reached", FotTone.NEUTRAL)
                        }
                    }
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Timeline states follow the planned state machine (D05). Timestamps and transition reasons are fixture labels; the real state machine and ambiguous-intrabar flag arrive in Phase 10.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotCard {
            Column {
                Text("Fill model & costs (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Fill model", "NOT IMPLEMENTED · Phase 10", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Price source", "Synthetic demo feed (fixture)", mono = false)
                FotKeyValueRow("Spread cost", "≈ $0.86 (fixture estimate)", mono = false)
                FotKeyValueRow("Slippage", "Not modelled", mono = false)
                FotKeyValueRow("Commission", "Not modelled", mono = false)
                FotKeyValueRow("Ambiguous intrabar", "AMBIGUOUS_INTRABAR flag arrives with Phase 10", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Costs and fill assumptions (D13-20 UNDECIDED) are not approved. Values illustrate layout only.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotCard {
            Column {
                Text("Links & idempotency", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Idempotency key", "idem-${order.id.lowercase()}-fixture")
                FotKeyValueRow("Venue", "FOT_VIRTUAL", mono = false)
                FotKeyValueRow("Linked signal", "SIG-DEMO-001 (fixture link)", mono = false)
                FotKeyValueRow("Risk assessment", "Fixture PASS — not a Gate 2 approval", mono = false)
                FotKeyValueRow("Cancel / expire reason", "n/a · pending fixture", mono = false)
            }
        }

        FotCard {
            Column {
                Text("Audit events (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                listOf(
                    "15 Dec 2026 · 00:08 UTC · Demo order created in fixture (no submission)",
                    "15 Dec 2026 · 00:08 UTC · Queued offline label attached in fixture",
                    "15 Dec 2026 · 00:09 UTC · Revalidation pending — never auto-executes",
                ).forEach { line ->
                    Row(modifier = Modifier.padding(vertical = 2.dp)) {
                        Text("•", style = MaterialTheme.typography.bodySmall, color = colors.accent)
                        Spacer(Modifier.width(6.dp))
                        Text(line, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
        }
        Text(SyntheticFixtures.DEMO_TAG + " · simulated order fixture · not broker execution", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

/**
 * SCR-14 Virtual Position Management. Shows position risk, bracket controls, modification
 * tickets and event log. Every action is disabled until the engine exists (Phase 10).
 */
@Composable
fun VirtualPositionManagementScreen(
    state: FotDataState = FotDataState.CONTENT,
    position: VirtualPositionSummary = SyntheticFixtures.virtualPositions().first(),
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "Virtual Position Management",
        subtitle = "${position.instrument.symbol} · ${position.id} · demo fixture",
        state = state,
        onBack = onBack,
        emptyTitle = "No open position selected",
        emptyMessage = "Open positions appear after the virtual trading engine fills an order (Phase 10). Return to Virtual Trading to see demo fixtures.",
        unavailableReason = "Position management is unavailable. The virtual engine is NOT_CONFIGURED (Phase 10).",
        loadingLabels = listOf("Position summary", "Bracket controls", "Event log"),
    ) { degraded ->
        if (degraded) {
            FotWarningBanner("Cached position — price, valuation and modifications are unavailable or disabled until fresh data arrives.")
        }
        FotNoticeStrip("Venue: FOT Virtual — not broker execution. No real position exists and no order is protected.", FotTone.WARNING)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wide = FotWidthClass.forWidth(maxWidth).atLeast(FotWidthClass.EXPANDED)
            val summary: @Composable () -> Unit = {
                FotPositionSummary(position = position)
                FotCard {
                    Column {
                        Text("Current valuation (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Valuation source", "Synthetic demo feed (fixture)", mono = false)
                        FotKeyValueRow("Unrealised P&L", "${position.pnlLabel} · fixture", valueColor = colors.positive)
                        FotKeyValueRow("R multiple", "1.3R (fixture estimate)", mono = false)
                        FotKeyValueRow("Stale price risk", "BTC/USD feed stale in fixture", valueColor = colors.warning, mono = false)
                    }
                }
            }
            val controls: @Composable () -> Unit = {
                FotCard {
                    Column {
                        Text("Modify bracket", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotTextField(value = "4,270.00", onValueChange = {}, label = "Stop loss (disabled)", enabled = false, supportingText = "Fixture SL — editing disabled in Phase 2")
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotTextField(value = "4,340.00", onValueChange = {}, label = "Take profit 1 (disabled)", enabled = false, supportingText = "Fixture TP1 — editing disabled in Phase 2")
                        Spacer(Modifier.height(FotSpacing.sm))
                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                            FotButton(text = "Modify SL/TP", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                            FotButton(text = "Partial close", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(FotSpacing.xs))
                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                            FotButton(text = "Break-even", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                            FotButton(text = "Trailing stop", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text(
                            "All position actions are disabled: modifications need the Phase 10 engine, a fresh valuation, a risk-impact preview and a confirmation sheet (focus-trapped, not default destructive).",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning,
                        )
                    }
                }
                FotCard {
                    Column {
                        Text("Event log (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        listOf(
                            "14 Dec 2026 · 18:22 UTC · Fixture entry filled at 4,288.40",
                            "14 Dec 2026 · 18:22 UTC · Stop 4,270.00 and TP 4,340.00 attached (fixture)",
                            "15 Dec 2026 · 00:00 UTC · Marked to synthetic demo price 4,312.50",
                            "15 Dec 2026 · 00:10 UTC · Price freshness checked (fixture)",
                        ).forEach { line ->
                            Row(modifier = Modifier.padding(vertical = 2.dp)) {
                                Text("•", style = MaterialTheme.typography.bodySmall, color = colors.accent)
                                Spacer(Modifier.width(6.dp))
                                Text(line, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                            }
                        }
                    }
                }
            }
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) { summary() }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) { controls() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    summary()
                    controls()
                }
            }
        }
        FotTag("DEMO POSITION FIXTURE · PHASE 10 REQUIRED")
    }
}

/**
 * SCR-15 Trade History. One clearly-labelled sample fixture row shows the table layout. There is
 * no real or simulated trading history in Phase 2, and no performance claim is made.
 */
@Composable
fun TradeHistoryScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    var filter by remember { mutableStateOf("All") }
    FotStatefulScrollScreen(
        title = "Trade History",
        subtitle = "Closed demo trades · sample fixture only",
        state = state,
        onBack = onBack,
        emptyTitle = "No closed trades yet",
        emptyMessage = "History appears after open positions close. In Phase 2 the virtual trading engine does not exist (Phase 10), so there are no closed trades.",
        unavailableReason = "Trade history is unavailable. No virtual ledger exists (Phase 10).",
        loadingLabels = listOf("History filters", "Trade rows"),
        actions = { FotBadge("SAMPLE FIXTURE", FotTone.WARNING) },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached history — new sync is pending and export is limited to local policy.", FotTone.WARNING)
        }
        FotNoticeStrip("SAMPLE FIXTURE — NOT TRADING RESULTS. Zero real or simulated trades exist in Phase 2. The row below is demo markup for layout review only.", FotTone.WARNING)
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            listOf("All", "Winners", "Losers").forEach { label ->
                FotFilterChip(text = label, selected = filter == label, onClick = { filter = label })
            }
        }
        FotCard(modifier = Modifier.testTag("trade_history_sample")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("TRD-DEMO-3001", style = FotTextStyles.numericSmall, color = colors.accent, modifier = Modifier.weight(1f))
                    FotBadge("SAMPLE FIXTURE", FotTone.WARNING)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("EUR/USD", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.width(FotSpacing.xs))
                    DirectionBadge(com.fot.core.model.Direction.LONG)
                    Spacer(Modifier.weight(1f))
                    Text("+12.4 pips (fixture)", style = FotTextStyles.numericSmall, color = colors.positive)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Opened", "14 Dec 2026 · 09:12 UTC (fixture)", mono = false)
                FotKeyValueRow("Closed", "14 Dec 2026 · 13:40 UTC (fixture)", mono = false)
                FotKeyValueRow("R multiple", "1.2R (fixture)", mono = false)
                FotKeyValueRow("Costs", "≈ $1.10 (fixture estimate)", mono = false)
                FotKeyValueRow("Venue", "FOT_VIRTUAL — not broker execution", mono = false)
                FotKeyValueRow("Linked signal", "SIG-DEMO-001 (fixture)", mono = false)
                FotKeyValueRow("Ambiguous intrabar", "None flagged in fixture", mono = false)
                FotKeyValueRow("Decision quality", "Process review pending — Phase 13", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "Open trade review", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Trade review arrives with Phase 13. Filters apply to real rows only in Phase 10+.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        FotCard {
            Column {
                Text("History summary", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Real closed trades", "0")
                FotKeyValueRow("Sample fixture rows", "1")
                FotKeyValueRow("Performance claims", "None — insufficient sample")
            }
        }
        FotButton(text = "Export history", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
        Text("Export disabled: data licence and retention policy (D13-18) are UNDECIDED; no export pipeline exists.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

@Suppress("unused")
private val unusedVenue = Venue.FOT_VIRTUAL
