package com.fot.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.chart.FotSparkline
import com.fot.core.designsystem.components.DirectionBadge
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotDropdown
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotErrorState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInstrumentSelector
import com.fot.core.designsystem.components.FotLogoMark
import com.fot.core.designsystem.components.FotMarketWatchRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotOrderSummary
import com.fot.core.designsystem.components.FotPositionSummary
import com.fot.core.designsystem.components.FotRiskPanel
import com.fot.core.designsystem.components.FotSearchField
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotSkeletonCard
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTimeframeSelector
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.FotTradePlanSummary
import com.fot.core.designsystem.components.FotUnavailableState
import com.fot.core.designsystem.components.FotWarningBanner
import com.fot.core.designsystem.components.FotWordmark
import com.fot.core.designsystem.components.RiskVerdictBadge
import com.fot.core.designsystem.components.SignalDecisionBadge
import com.fot.core.designsystem.components.SignalStatusBadge
import com.fot.core.designsystem.components.VenueBadge
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.DataFreshness
import com.fot.core.model.Direction
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision
import com.fot.core.model.SignalStatus
import com.fot.core.model.Timeframe
import com.fot.core.model.Venue
import com.fot.core.model.ConnectionState

/** Visual identity board: logo, palette, typography, status semantics. */
@Composable
fun BrandBoard() {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FotSpacing.md),
        verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FotLogoMark(size = 58.dp)
            Spacer(Modifier.width(FotSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                FotWordmark()
                Text("Quantitative Intelligence Terminal", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            Column(horizontalAlignment = Alignment.End) {
                FotBadge("PHASE 2", FotTone.PRIMARY)
                Spacer(Modifier.height(4.dp))
                Text("v0.2.0", style = FotTextStyles.numericSmall, color = colors.textSecondary)
            }
        }
        Text("VISUAL IDENTITY · OBSIDIAN TERMINAL", style = MaterialTheme.typography.labelSmall, color = colors.accent)
        Text(
            "Focus-aperture mark: framing brackets, bullish filled candle, bearish outlined candle and a focus point. Dark-first; high-contrast variant available. No light theme (P1 D07).",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        val swatches = listOf(
            "canvas" to colors.canvas,
            "surface" to colors.surface,
            "raised" to colors.surfaceRaised,
            "overlay" to colors.surfaceOverlay,
            "border" to colors.borderStrong,
            "textPrimary" to colors.textPrimary,
            "textSecondary" to colors.textSecondary,
            "primary" to colors.accent,
            "onPrimary" to colors.onAccent,
            "info" to colors.info,
            "warning" to colors.warning,
            "danger" to colors.negative,
            "unknown" to colors.unknown,
            "bull" to colors.positive,
            "bear" to FotTheme.tokens.chart.downCandle,
            "focusRing" to colors.focusRing,
        )
        swatches.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), modifier = Modifier.fillMaxWidth()) {
                row.forEach { (name, color) ->
                    Column(modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(30.dp)
                                .background(color, RoundedCornerShape(6.dp))
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(6.dp)),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(name, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        FotCard {
            Column {
                Text("TYPE SCALE", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                Spacer(Modifier.height(4.dp))
                Text("Space Grotesk · display", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
                Text("Inter · body text for analysis, evidence and explanations.", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                Text("Caption and metadata use Inter at 12sp with ≥4.5:1 contrast.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Spacer(Modifier.height(2.dp))
                Text("1.08423  +0.24%  4,312.50", style = FotTextStyles.numericLarge, color = colors.textPrimary)
                Text("JetBrains Mono · tabular numbers stay aligned in tables and tickets", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
        }
        FotCard {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                Text("SEMANTIC STATES — colour is never the only cue", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SignalDecisionBadge(SignalDecision.ENTER)
                    SignalDecisionBadge(SignalDecision.WAIT)
                    SignalDecisionBadge(SignalDecision.REJECT)
                    SignalDecisionBadge(SignalDecision.NO_DECISION)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SignalStatusBadge(SignalStatus.ACTIVE)
                    SignalStatusBadge(SignalStatus.CANDIDATE)
                    SignalStatusBadge(SignalStatus.INVALIDATED)
                    SignalStatusBadge(SignalStatus.EXPIRED)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RiskVerdictBadge(RiskVerdict.PASS)
                    RiskVerdictBadge(RiskVerdict.WARNING)
                    RiskVerdictBadge(RiskVerdict.BLOCKED)
                    RiskVerdictBadge(RiskVerdict.UNKNOWN)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    DirectionBadge(Direction.LONG)
                    DirectionBadge(Direction.SHORT)
                    FotBadge("DEMO · SYNTHETIC", FotTone.INFO)
                    VenueBadge(Venue.FOT_VIRTUAL)
                }
            }
        }
        Text("Bullish = filled candle body, bearish = outlined body. UNKNOWN is violet and never green. Warning = amber, blocked = red with icon.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

/** Component library board: actions, inputs, selectors, data display, risk & plan panels. */
@Composable
fun ComponentsBoard() {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FotSpacing.md),
        verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
    ) {
        Text("COMPONENT LIBRARY · SHARED TOKENS", style = MaterialTheme.typography.labelSmall, color = colors.accent)
        FotCard {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                Text("Buttons", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotButton(text = "Primary", onClick = {}, modifier = Modifier.weight(1f))
                    FotButton(text = "Secondary", onClick = {}, variant = FotButtonVariant.SECONDARY, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotButton(text = "Disabled", onClick = {}, enabled = false, modifier = Modifier.weight(1f))
                    FotButton(text = "Loading", onClick = {}, loading = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotButton(text = "Destructive", onClick = {}, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f))
                    FotButton(text = "Ghost", onClick = {}, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f))
                }
            }
        }
        FotCard {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                Text("Inputs & selectors", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                FotTextField(value = "1.0840", onValueChange = {}, label = "Limit price (disabled)", enabled = false, supportingText = "Disabled controls always show a reason.")
                FotSearchField(value = "", onValueChange = {}, placeholder = "Search instruments")
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                    FotInstrumentSelector(
                        selected = SyntheticFixtures.defaultInstrument,
                        instruments = SyntheticFixtures.instruments,
                        onSelect = {},
                    )
                    FotDropdown(label = "Layout", value = "Auto", options = listOf("Auto", "Phone", "Wide"), onSelect = {})
                }
                FotTimeframeSelector(timeframes = listOf(Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.D1), selected = Timeframe.H1, onSelect = {})
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotFilterChip(text = "All", selected = true, onClick = {})
                    FotFilterChip(text = "Enter", selected = false, onClick = {})
                    FotTag("DEMO")
                }
                FotSegmentedTabs(tabs = listOf("Overview", "Rules", "Audit"), selectedIndex = 0, onSelect = {}, testTagPrefix = "board_tab")
            }
        }
        FotCard {
            Column {
                Text("Market watch row & sparkline", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                val row = SyntheticFixtures.watchlist().first()
                FotMarketWatchRow(row = row, onClick = {})
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FotSparkline(values = SyntheticFixtures.candles(SyntheticFixtures.defaultInstrument, Timeframe.H1, 30).map { it.close }, modifier = Modifier.width(96.dp).height(28.dp))
                    Spacer(Modifier.width(FotSpacing.xs))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Feed & freshness", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FotBadge("SYNTHETIC FEED", FotTone.INFO)
                            FotBadge("Fresh", FotTone.BULL)
                            FotBadge("Offline", FotTone.NEUTRAL)
                        }
                    }
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Limit meter", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.width(84.dp))
                    FotMeter(fraction = 0.42f, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(FotSpacing.xs))
                    Text("42%", style = FotTextStyles.numericSmall, color = colors.textPrimary)
                }
            }
        }
        FotRiskPanel(assessment = SyntheticFixtures.riskAssessment(), title = "Risk assessment (fixture)")
        FotTradePlanSummary(plan = SyntheticFixtures.planDraft(SyntheticFixtures.signal("SIG-DEMO-001")))
        FotOrderSummary(order = SyntheticFixtures.virtualOrders().first())
        FotPositionSummary(position = SyntheticFixtures.virtualPositions().first())
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            FotBadge("SYNTHETIC", FotTone.INFO)
            FotBadge("NOT_CONFIGURED", FotTone.UNKNOWN)
            FotBadge("BLOCKED", FotTone.DANGER)
            FotBadge("UNVALIDATED", FotTone.UNKNOWN)
        }
    }
}

/** State library board: loading, empty, error, unavailable, stale/offline notices, banners. */
@Composable
fun StatesBoard() {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FotSpacing.md),
        verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
    ) {
        Text("STATE SYSTEM · PHASE 2", style = MaterialTheme.typography.labelSmall, color = colors.accent)
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            FotBadge("DEMO · SYNTHETIC DATA", FotTone.INFO)
            FotBadge("HIGH CONTRAST READY", FotTone.PRIMARY)
        }
        FotSkeletonCard(label = "Loading — labelled skeleton", lines = 2)
        FotErrorState(
            title = "Could not load this section",
            message = "The last request failed. Sections that already loaded stay usable.",
            onRetry = {},
        )
        FotEmptyState(
            title = "No signals yet",
            message = "Signals appear here once the Signal Engine is available in a later phase.",
            actionLabel = "Open Market Watch",
            onAction = {},
        )
        FotUnavailableState(
            title = "AI analysis unavailable",
            reason = "No AI provider route is approved (D13-06 / D13-07). Deterministic fixtures remain available.",
        )
        FotNoticeStrip("Offline — showing cached demo data. Cloud actions are disabled.", FotTone.NEUTRAL)
        FotNoticeStrip("Stale data — values are cached and may not be current.", FotTone.WARNING)
        FotNoticeStrip("UNKNOWN is never PASS. Trading actions stay disabled.", FotTone.UNKNOWN)
        FotNoticeStrip("BLOCKED — request violates the no-live-trading boundary.", FotTone.DANGER)
        FotNoticeStrip("Available — demo fixture state only.", FotTone.BULL)
        FotWarningBanner("Demonstration warning banner: this is a synthetic fixture warning with an action label.", actionLabel = "Details", onAction = {})
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            FotBadge("Fresh", FotTone.BULL)
            FotBadge("Delayed", FotTone.WARNING)
            FotBadge("Stale", FotTone.WARNING)
            FotBadge("Unavailable", FotTone.UNKNOWN)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Text("Feed:", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            FotBadge(ConnectionState.SYNTHETIC.label, FotTone.INFO)
            FotBadge(ConnectionState.OFFLINE.label, FotTone.NEUTRAL)
            FotBadge(DataFreshness.STALE.label, FotTone.WARNING)
        }
        Text(
            "Every state is explicit, announced to accessibility services and paired with text. Hidden content is never replaced with zeros or fabricated data.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(FotSpacing.md))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FotLogoMark(size = 22.dp)
            Spacer(Modifier.width(6.dp))
            Text("FOT · Phase 2 state library", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
    }
}

@Suppress("unused")
private val unusedColor: Color = Color.Transparent

@Suppress("unused")
private val unusedAppearance: FotAppearance = FotAppearance.HIGH_CONTRAST
