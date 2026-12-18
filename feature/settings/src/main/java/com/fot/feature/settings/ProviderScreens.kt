package com.fot.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.VenueBadge
import com.fot.core.designsystem.components.color
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState
import com.fot.core.model.Venue

/**
 * SCR-18 Broker Connections. Explains the permitted broker modes separately from FOT Virtual.
 * No broker mode or provider is approved (D13-01/D13-02 UNDECIDED); nothing can connect and
 * read-only has no order controls. No live order ticket exists anywhere.
 */
@Composable
fun BrokerConnectionsScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "Broker Connections",
        subtitle = "Permitted modes · no broker approved or connected",
        state = state,
        onBack = onBack,
        emptyTitle = "No broker connected",
        emptyMessage = "Broker integration is conditional on owner approval of D13-01 (mode) and D13-02 (provider). Local virtual trading does not need a broker.",
        unavailableReason = "Broker connections UNAVAILABLE. Broker mode and provider are UNDECIDED (D13-01, D13-02).",
        loadingLabels = listOf("Mode comparison", "Capability matrix"),
        actions = { FotBadge("D13-01/02 UNDECIDED", FotTone.UNKNOWN) },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — broker connections are UNAVAILABLE. Cached status is read-only; linking and refreshing are disabled.", FotTone.WARNING)
        }
        FotNoticeStrip("No broker is connected. No live trading path exists. Broker modes are evaluated in Phase 11 only after written approval.", FotTone.INFO)

        ModeCard(
            title = "FOT Local Virtual",
            status = "PRIMARY SIMULATION · ENGINE PHASE 10",
            tone = FotTone.PRIMARY,
            body = "Runs entirely inside FOT with synthetic or licensed data. Uses the label FOT_VIRTUAL. Never sends an order to a broker. The virtual engine does not exist yet (Phase 10).",
            actionLabel = "Use demo fixtures",
            onClick = {},
            enabled = false,
            reason = "Virtual engine arrives in Phase 10. Demo account shown on Virtual Trading is a fixture.",
        )
        ModeCard(
            title = "Broker Read-only",
            status = "OPTIONAL · UNDECIDED · DISABLED",
            tone = FotTone.UNKNOWN,
            body = "ReadOnlyBrokerPort exposes read, account, symbol and quote methods only. It has no submit-order method. No order controls appear even if connected.",
            actionLabel = "Connect read-only",
            onClick = {},
            enabled = false,
            reason = "Blocked: D13-01 broker mode and D13-02 provider are UNDECIDED. No OAuth flow or credentials exist.",
        )
        ModeCard(
            title = "Broker Demo / Paper",
            status = "SEPARATE MODE · UNDECIDED · DISABLED",
            tone = FotTone.UNKNOWN,
            body = "DemoBrokerPort is separate from FOT Virtual and uses BROKER_DEMO labels. Live endpoints and live credentials are rejected by design.",
            actionLabel = "Connect demo",
            onClick = {},
            enabled = false,
            reason = "Blocked: D13-01/D13-02 UNDECIDED; sandbox, licence and capability proof are required before Phase 11.",
        )

        // Capability matrix.
        FotCard(modifier = Modifier.testTag("broker_capability_matrix")) {
            Column {
                Text("Capability matrix", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                CapabilityRow("Read accounts / positions", "not connected", "not connected", "not connected")
                CapabilityRow("Read quotes & symbols", "demo fixture only", "not connected", "not connected")
                CapabilityRow("Submit orders", "virtual engine (Phase 10)", "NOT AVAILABLE — no submit method", "not connected")
                CapabilityRow("Live order ticket", "none", "none", "none")
                CapabilityRow("Secrets on device", "none", "none (server-side only)", "none (server-side only)")
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Read-only connections expose no order controls. Live endpoints are rejected in all layers (D10 §10.3).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        // Data entitlement & audit.
        FotCard {
            Column {
                Text("Entitlements, health & audit", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Connections", "0")
                FotKeyValueRow("Last sync", "Never")
                FotKeyValueRow("Data entitlement", "Not configured — broker data is not a shared backbone", mono = false)
                FotKeyValueRow("Rate limit / health", "UNAVAILABLE", valueColor = colors.textSecondary, mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Audit log (empty)", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                Text("No broker consent, link, token or request events exist.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        Text("No fake broker integration is shown. Every connect action is disabled until mode, provider, backend and security gates are approved.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

@Composable
private fun ModeCard(
    title: String,
    status: String,
    tone: FotTone,
    body: String,
    actionLabel: String,
    onClick: () -> Unit,
    enabled: Boolean,
    reason: String,
) {
    val colors = FotTheme.tokens.colors
    FotCard(borderColor = tone.color().copy(alpha = 0.3f)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotBadge(status, tone)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(body, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotButton(text = actionLabel, onClick = onClick, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = enabled, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            Text(reason, style = MaterialTheme.typography.bodySmall, color = colors.warning)
        }
    }
}

@Composable
private fun CapabilityRow(capability: String, virtual: String, readOnly: String, demo: String) {
    val colors = FotTheme.tokens.colors
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(capability, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            Text("Local Virtual: $virtual", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            Text("Read-only: $readOnly", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            Text("Demo: $demo", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
        }
    }
}

/**
 * SCR-19 AI Provider Management. No provider exists; keys are server-side only and are never
 * entered on the device. Cloud AI is disabled until D13-06/D13-07/D13-08 are decided.
 */
@Composable
fun AiProviderManagementScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "AI Provider Management",
        subtitle = "Approved providers, routing & budgets · none configured",
        state = state,
        onBack = onBack,
        emptyTitle = "No AI providers configured",
        emptyMessage = "Providers are configured server-side after the owner approves AI architecture, routing and backend hosting (D13-06, D13-07, D13-08). No API key is ever entered or stored on the device.",
        unavailableReason = "AI provider management UNAVAILABLE. Backend NOT_CONFIGURED (D13-08); no cloud AI route exists.",
        loadingLabels = listOf("Provider status", "Task routing & budgets"),
        actions = { FotBadge("NOT CONFIGURED", FotTone.UNKNOWN) },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — provider controls are disabled and cached status is stale. No AI calls are attempted.", FotTone.WARNING)
        }
        FotNoticeStrip("No AI provider is configured. Deterministic analysis is the only allowed path; cloud AI egress is disabled.", FotTone.INFO)

        FotCard(modifier = Modifier.testTag("ai_providers_empty")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Providers", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge("0 CONFIGURED", FotTone.UNKNOWN)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Cloud provider", "NOT_CONFIGURED · D13-06 / D13-07", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Local model", "Not configured / not benchmarked", mono = false)
                FotKeyValueRow("Model catalog", "Not available", mono = false)
                FotKeyValueRow("API keys on device", "None — forbidden by design", valueColor = colors.textSecondary, mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Server-side setup instructions appear only after backend hosting is approved. Key entry is never a device flow.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotCard {
            Column {
                Text("Task routing & fallback", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Routing policy", "UNDECIDED · D13-07", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Fallback chain", "None — fail closed to UNAVAILABLE", mono = false)
                FotKeyValueRow("Data policy", "No provider terms accepted; collection denied not verified", mono = false)
                FotKeyValueRow("Test route", "Disabled — no provider", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "Test provider route", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Test disabled: no provider is configured and key testing must be server-side only.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotCard {
            Column {
                Text("Budgets, usage & failures (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Monthly budget", "Not set · owner decision required")
                FotKeyValueRow("Tokens / cost", "0 — no calls made", mono = false)
                FotKeyValueRow("Latency", "—", mono = false)
                FotKeyValueRow("Failure / rate-limit log", "Empty — no calls made", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Usage charts and cost tables appear once an approved provider route exists (Phase 7). No cost or latency figure is fabricated.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        Text("AI cannot make the final trading decision, cannot override risk and never receives secrets. No cloud call was made by this screen.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

/**
 * SCR-20 Data Provider Management. No feed is licensed or connected. The only active source is
 * the synthetic demo generator; live feeds show UNAVAILABLE and licence gaps are explicit.
 */
@Composable
fun DataProviderManagementScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Feeds", "Coverage", "Quality")
    FotStatefulScrollScreen(
        title = "Data Provider Management",
        subtitle = "Feeds, coverage, entitlements & health · no live feed",
        state = state,
        onBack = onBack,
        emptyTitle = "No data providers",
        emptyMessage = "Provider selection and licences are UNDECIDED (D13-03/D13-04). The synthetic demo feed is generated locally for Phase 2 layouts.",
        unavailableReason = "Live market data UNAVAILABLE. No provider is selected or licensed (D13-03/D13-04 UNDECIDED).",
        loadingLabels = listOf("Feed list", "Coverage & quality"),
        actions = { FotTag("DEMO") },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — all live feeds are UNAVAILABLE. Stored demo history status and coverage remain visible.", FotTone.NEUTRAL)
        }
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "data_provider_tab")
        when (tabIndex) {
            0 -> {
                FotCard(modifier = Modifier.testTag("data_feed_synthetic")) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Synthetic demo feed", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            FotBadge("DEMO ONLY", FotTone.INFO)
                        }
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("Locally generated bars for layout, tests and the chart-renderer benchmark. This is not market data and cannot be used for signals.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Status", "Active for demo previews", valueColor = colors.info, mono = false)
                        FotKeyValueRow("Last successful data", "${SyntheticFixtures.AS_OF_LABEL} (demo)", mono = false)
                        FotKeyValueRow("Latency / health", "Local generation · not a feed health claim", mono = false)
                        FotKeyValueRow("Licence", "FOT-owned synthetic generator", mono = false)
                    }
                }
                FotCard(modifier = Modifier.testTag("data_feed_live")) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Licensed live / historical feed", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            FotBadge("NOT_CONFIGURED", FotTone.UNKNOWN)
                        }
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("No provider is selected (D13-03 live, D13-04 historical). Dukascopy remains blocked pending a written licence. No API key is stored on device or shown here.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Status", "UNAVAILABLE", valueColor = colors.textSecondary, mono = false)
                        FotKeyValueRow("Sync control", "Disabled", mono = false)
                        FotKeyValueRow("Entitlements", "None", mono = false)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotButton(text = "Sync feeds", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                        Text("Sync disabled: no provider credentials exist and ingestion arrives in Phase 3.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
            1 -> {
                FotCard(modifier = Modifier.testTag("data_coverage_matrix")) {
                    Column {
                        Text("Asset coverage matrix", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        CoverageRow("FX (EUR/USD demo)", "Synthetic series only", "Unavailable — no licensed feed")
                        CoverageRow("Metals (XAU/USD demo)", "Synthetic series only", "Unavailable — no licensed feed")
                        CoverageRow("Indices (NAS100 demo)", "Synthetic series only", "Unavailable — no licensed feed")
                        CoverageRow("Crypto (BTC/USD demo)", "Synthetic series only", "Unavailable — no venue feed")
                        CoverageRow("Economic calendar", "Not generated", "Unavailable — no provider")
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("Demo universe is a fixture list, not an approved instrument list (D13-17 UNDECIDED).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
            else -> {
                FotCard {
                    Column {
                        Text("Data quality & licence notes", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Quality score", "Not applicable — synthetic data", mono = false)
                        FotKeyValueRow("Gaps / revisions", "None tracked (demo generator)", mono = false)
                        FotKeyValueRow("Stale feeds", "BTC/USD demo quote marked STALE by fixture", valueColor = colors.warning, mono = false)
                        FotKeyValueRow("Licence expiry", "Not applicable", mono = false)
                        FotKeyValueRow("Non-commercial flag", "Dukascopy BLOCKED pending written licence", valueColor = colors.warning, mono = false)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("Quality scoring, gap detection and revision tracking arrive with the Market Data Engine (Phase 3).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
        }
        Text("No secret values exist in this screen, app storage, logs or the APK.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

@Composable
private fun CoverageRow(asset: String, demo: String, licensed: String) {
    val colors = FotTheme.tokens.colors
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(asset, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text("Demo: $demo", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Text("Licensed: $licensed", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

/**
 * SCR-23 Notifications and Alerts. In-app notifications only in Phase 2. Push, delivery and
 * alert scheduling are NOT_CONFIGURED (D13-12 UNDECIDED); rules shown are clearly fixtures.
 */
@Composable
fun NotificationsAlertsScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "Notifications and Alerts",
        subtitle = "Alert rules, channels & delivery history · not configured",
        state = state,
        onBack = onBack,
        emptyTitle = "No alert rules",
        emptyMessage = "Alerts become available with the alert engine and an approved channel (D13-12 UNDECIDED). Templates cover signals becoming ACTIVE, risk limits near and stale data.",
        unavailableReason = "Alert delivery UNAVAILABLE. Push and background scheduling are NOT_CONFIGURED (D13-12 UNDECIDED).",
        loadingLabels = listOf("Alert rules", "Channels & delivery"),
        actions = { FotBadge("D13-12 UNDECIDED", FotTone.UNKNOWN) },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — local alerts for cached data could be configured in later phases; push/cloud delivery is unavailable. No false delivery guarantee.", FotTone.WARNING)
        }
        FotCard(modifier = Modifier.testTag("notifications_channels")) {
            Column {
                Text("Channels", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                ChannelRow("In-app notifications", "Display inside FOT only", "Not configured", FotTone.UNKNOWN)
                ChannelRow("Android local notifications", "OS permission not requested; no scheduler exists", "Not configured", FotTone.UNKNOWN)
                ChannelRow("Push (FCM)", "Requires D13-12 approval and minimal payload design", "Disabled", FotTone.UNKNOWN)
                ChannelRow("External channels", "Email / webhooks / chat — out of scope pending approval", "Disabled", FotTone.UNKNOWN)
                ChannelRow("Quiet hours", "Not set", "Not configured", FotTone.UNKNOWN)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("No notification permission is requested in Phase 2. Data-sensitive payloads are not sent anywhere.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        FotCard {
            Column {
                Text("Alert rules (sample fixtures)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                AlertRuleRow("EUR/USD demo price above 1.08500", "Sample fixture · not active")
                AlertRuleRow("Signal becomes ACTIVE (demo)", "Template · not active")
                AlertRuleRow("Risk limit near (demo)", "Template · not active")
                AlertRuleRow("Demo data stale > 5 min", "Sample fixture · not active")
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "New alert rule", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Alert creation disabled: alert scheduler is NOT_CONFIGURED and D13-12 is UNDECIDED.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        FotCard {
            Column {
                Text("Delivery history", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotBadge("EMPTY — NO DELIVERIES", FotTone.NEUTRAL)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("No notification has been sent. Permission status: not requested. Test alert is disabled with its reason shown.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "Send test alert", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ChannelRow(name: String, detail: String, status: String, tone: FotTone) {
    val colors = FotTheme.tokens.colors
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Spacer(Modifier.width(FotSpacing.xs))
        FotBadge(status, tone)
    }
}

@Composable
private fun AlertRuleRow(title: String, note: String) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        shape = RoundedCornerShape(8.dp),
        color = FotTheme.tokens.colors.surfaceRaised,
        border = BorderStroke(1.dp, FotTheme.tokens.colors.borderSubtle),
    ) {
        Row(modifier = Modifier.padding(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = FotTheme.tokens.colors.textPrimary)
                Text(note, style = MaterialTheme.typography.labelSmall, color = FotTheme.tokens.colors.textSecondary)
            }
            FotBadge("DISABLED", FotTone.NEUTRAL)
        }
    }
}

@Suppress("unused")
private val unusedVenue = Venue.FOT_VIRTUAL
