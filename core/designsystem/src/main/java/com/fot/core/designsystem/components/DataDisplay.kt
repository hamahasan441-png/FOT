package com.fot.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Direction
import com.fot.core.model.EvidenceItem
import com.fot.core.model.EvidenceKind
import com.fot.core.model.RiskAssessmentRecord
import com.fot.core.model.RiskVerdict
import com.fot.core.model.TradePlanDraft
import com.fot.core.model.Venue
import com.fot.core.model.VirtualAccountSummary
import com.fot.core.model.VirtualOrderSummary
import com.fot.core.model.VirtualPositionSummary
import com.fot.core.model.FotFormat

/** Metric tile with a text label, unit-bearing value and optional signed delta. */
@Composable
fun FotMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    delta: String? = null,
    deltaTone: FotTone = FotTone.NEUTRAL,
    note: String? = null,
    mono: Boolean = true,
) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier) {
        Column {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text(
                text = value,
                style = if (mono) FotTextStyles.numericLarge else MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
            )
            if (delta != null) {
                Spacer(Modifier.height(2.dp))
                Text(delta, style = FotTextStyles.numericSmall, color = deltaTone.color())
            }
            if (note != null) {
                Spacer(Modifier.height(4.dp))
                Text(note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

/** Generic information row used by secondary screens (providers, research, settings). */
@Composable
fun FotListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailingText: String? = null,
    trailingBadge: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val colors = FotTheme.tokens.colors
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = FotSpacing.sm, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(FotSpacing.sm))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) colors.textPrimary else colors.textMuted)
                if (subtitle != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            if (trailingText != null) {
                Spacer(Modifier.width(FotSpacing.xs))
                Text(trailingText, style = FotTextStyles.numericSmall, color = colors.textSecondary)
            }
            if (trailingBadge != null) {
                Spacer(Modifier.width(FotSpacing.xs))
                trailingBadge()
            }
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(FotRadii.card),
            border = BorderStroke(1.dp, colors.borderSubtle),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(FotRadii.card),
            border = BorderStroke(1.dp, colors.borderSubtle),
            content = content,
        )
    }
}

/** Intelligence / evidence card container with a title and optional trailing badge. */
@Composable
fun FotIntelligenceCard(
    title: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    FotCard(modifier = modifier) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    if (eyebrow != null) {
                        Text(eyebrow.uppercase(), style = MaterialTheme.typography.labelSmall, color = FotTheme.tokens.colors.accent)
                        Spacer(Modifier.height(2.dp))
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, color = FotTheme.tokens.colors.textPrimary)
                }
                if (trailing != null) trailing()
            }
            Spacer(Modifier.height(FotSpacing.sm))
            content()
        }
    }
}

/** Evidence and invalidation panel: every item carries text, icon and tone. */
@Composable
fun FotEvidencePanel(
    items: List<EvidenceItem>,
    modifier: Modifier = Modifier,
) {
    val colors = FotTheme.tokens.colors
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
        items.forEach { item ->
            val (tone, icon) = when (item.kind) {
                EvidenceKind.SUPPORT -> FotTone.BULL to Icons.Filled.CheckCircle
                EvidenceKind.CONTRADICT -> FotTone.DANGER to Icons.Filled.ReportProblem
                EvidenceKind.MISSING -> FotTone.UNKNOWN to Icons.Filled.Help
                EvidenceKind.INVALIDATION -> FotTone.WARNING to Icons.Filled.Block
            }
            val tint = tone.color()
            Surface(
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                color = colors.surfaceRaised,
                shape = RoundedCornerShape(FotRadii.control),
                border = BorderStroke(1.dp, colors.borderSubtle),
            ) {
                Row(modifier = Modifier.padding(FotSpacing.sm), verticalAlignment = Alignment.Top) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp).padding(top = 1.dp))
                    Spacer(Modifier.width(FotSpacing.xs))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(item.label, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            FotBadge(item.kind.label, tone, icon = null)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(item.detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
        }
    }
}

/** Deterministic risk assessment panel. UNKNOWN never looks like PASS. */
@Composable
fun FotRiskPanel(
    assessment: RiskAssessmentRecord,
    modifier: Modifier = Modifier,
    title: String = "Risk assessment",
) {
    val colors = FotTheme.tokens.colors
    val borderTone = when (assessment.verdict) {
        RiskVerdict.PASS -> colors.positive
        RiskVerdict.WARNING -> colors.warning
        RiskVerdict.BLOCKED -> colors.negative
        RiskVerdict.UNKNOWN -> colors.unknown
    }
    FotCard(modifier = modifier.testTag("risk_panel"), borderColor = borderTone.copy(alpha = 0.45f)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                RiskVerdictBadge(assessment.verdict)
            }
            Spacer(Modifier.height(FotSpacing.sm))
            assessment.reasons.forEach { reason ->
                Row(modifier = Modifier.padding(bottom = 4.dp)) {
                    Text("•", style = MaterialTheme.typography.bodySmall, color = borderTone)
                    Spacer(Modifier.width(6.dp))
                    Text(reason, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.height(4.dp))
            FotKeyValueRow("Policy version", assessment.policyVersion)
            FotKeyValueRow("Evaluated", assessment.evaluatedLabel)
            FotKeyValueRow(
                label = "Freshness",
                value = if (assessment.isFresh) "Fresh (fixture)" else "Stale / unknown",
                valueColor = if (assessment.isFresh) colors.textPrimary else colors.warning,
            )
            if (assessment.usagePercent != null) {
                FotKeyValueRow("Limit usage", "${assessment.usagePercent}% (fixture)")
            }
            if (assessment.verdict == RiskVerdict.UNKNOWN) {
                Spacer(Modifier.height(FotSpacing.xs))
                FotNoticeStrip("UNKNOWN is never PASS. Trading actions stay disabled.", FotTone.UNKNOWN, icon = Icons.Filled.Help)
            }
            if (!assessment.isFresh && assessment.verdict != RiskVerdict.UNKNOWN) {
                Spacer(Modifier.height(FotSpacing.xs))
                FotNoticeStrip("Cached assessment — a fresh risk check is required before any action.", FotTone.WARNING)
            }
        }
    }
}

/**
 * Trade-plan preview. The review button is disabled in Phase 2 because the deterministic
 * Risk Engine (Gate 2) and virtual-order pipeline arrive in Phases 9-10. The reason is always shown.
 */
@Composable
fun FotTradePlanSummary(
    plan: TradePlanDraft,
    modifier: Modifier = Modifier,
    onReview: (() -> Unit)? = null,
    reviewEnabled: Boolean = false,
    reviewDisabledReason: String? = null,
) {
    val colors = FotTheme.tokens.colors
    val entryColor = colors.textPrimary
    val canReview = reviewEnabled && plan.isValidated && plan.hasValidBracket && plan.dataFresh && onReview != null
    val disabledReason = when {
        canReview -> null
        reviewDisabledReason != null -> reviewDisabledReason
        !plan.isValidated -> "Review unavailable: deterministic Risk Gate 2 is not implemented (Phase 9)."
        !plan.hasValidBracket -> "Review unavailable: stop loss / take profit levels are invalid."
        !plan.dataFresh -> "Review unavailable: fresh data is required."
        else -> "Review unavailable: no handler is connected."
    }
    FotCard(modifier = modifier.testTag("trade_plan")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Trade plan (draft fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                DirectionBadge(plan.side)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Entry (limit)", FotFormat.price(plan.entry, plan.instrument.pricePrecision), valueColor = entryColor)
            FotKeyValueRow("Stop loss", FotFormat.price(plan.stopLoss, plan.instrument.pricePrecision), valueColor = colors.negative)
            FotKeyValueRow("Take profit 1", FotFormat.price(plan.takeProfit1, plan.instrument.pricePrecision), valueColor = colors.positive)
            FotKeyValueRow("Take profit 2", FotFormat.price(plan.takeProfit2, plan.instrument.pricePrecision), valueColor = colors.positive)
            FotKeyValueRow("Risk / reward", "${plan.riskReward}R (fixture)")
            FotKeyValueRow("Risk per trade", "${plan.riskPercent}% (fixture)")
            FotKeyValueRow("Indicative size", plan.positionSizeLabel, mono = false)
            FotKeyValueRow("Estimated costs", plan.estimatedCostLabel, mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            VenueBadge(plan.venue)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Indicative preview only. Position sizing and costs are synthetic fixtures.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            if (disabledReason != null) {
                Spacer(Modifier.height(FotSpacing.xs))
                Text(disabledReason, style = MaterialTheme.typography.bodySmall, color = colors.warning, modifier = Modifier.testTag("review_disabled_reason"))
            }
            Spacer(Modifier.height(FotSpacing.sm))
            FotButton(
                text = "Review trade plan",
                onClick = { if (canReview) onReview?.invoke() },
                enabled = canReview,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = Icons.Filled.Info,
                testTag = "review_trade_plan",
            )
        }
    }
}

/** Virtual account summary with mandatory venue label. */
@Composable
fun FotAccountHeader(account: VirtualAccountSummary, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(account.label, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            VenueBadge(account.venue)
            Spacer(Modifier.height(FotSpacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                FotMetricTile("Balance (demo)", account.balanceLabel, modifier = Modifier.weight(1f))
                FotMetricTile("Equity (demo)", account.equityLabel, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(FotSpacing.sm))
            FotKeyValueRow("Exposure", account.exposureLabel, mono = false)
            FotKeyValueRow("Margin used", account.marginLabel, mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Synthetic demo balances. Not trading results and not broker funds.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
fun FotOrderSummary(order: VirtualOrderSummary, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier.testTag("order_${order.id}")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(order.instrument.symbol, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.width(FotSpacing.xs))
                DirectionBadge(order.side)
                Spacer(Modifier.weight(1f))
                FotBadge(order.state.label, if (order.state.name.contains("REJECT") || order.state.name.contains("FAILED")) FotTone.DANGER else FotTone.WARNING)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Order", order.id)
            FotKeyValueRow("Type", order.type, mono = false)
            FotKeyValueRow("Quantity", order.quantityLabel, mono = false)
            FotKeyValueRow("Price", order.priceLabel)
            FotKeyValueRow("Created", order.createdLabel, mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            VenueBadge(order.venue)
            val note = order.note
            if (note != null) {
                Spacer(Modifier.height(FotSpacing.xs))
                Text(note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

@Composable
fun FotPositionSummary(position: VirtualPositionSummary, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier.testTag("position_${position.id}")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(position.instrument.symbol, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.width(FotSpacing.xs))
                DirectionBadge(position.side)
                Spacer(Modifier.weight(1f))
                Text(
                    text = position.pnlLabel,
                    style = FotTextStyles.numeric,
                    color = when (position.pnlIsPositive) {
                        true -> colors.positive
                        false -> FotTheme.tokens.chart.downCandle
                        null -> colors.textSecondary
                    },
                )
            }
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Quantity", position.quantityLabel, mono = false)
            FotKeyValueRow("Entry", position.entryLabel)
            FotKeyValueRow("Current (demo)", position.currentLabel)
            FotKeyValueRow("Risk bracket", position.riskLabel, mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            VenueBadge(position.venue)
        }
    }
}

/** Small labelled state card used by mockup screens for "not configured" panels. */
@Composable
fun FotNotConfiguredCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.Info,
) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier, borderColor = colors.unknown.copy(alpha = 0.35f)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = colors.unknown, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(FotSpacing.xs))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Spacer(Modifier.height(2.dp))
                Text(message, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

/** Horizontal meter used for risk limits and usage. Paired with a numeric value in text. */
@Composable
fun FotMeter(
    fraction: Float?,
    modifier: Modifier = Modifier,
    tone: FotTone = FotTone.PRIMARY,
) {
    val colors = FotTheme.tokens.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .background(colors.surfaceRaised, RoundedCornerShape(4.dp)),
    ) {
        if (fraction == null) {
            Box(
                modifier = Modifier.fillMaxWidth().height(8.dp).background(colors.unknown.copy(alpha = 0.35f), RoundedCornerShape(4.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(8.dp)
                    .background(tone.color(), RoundedCornerShape(4.dp)),
            )
        }
    }
}

/** Vertical spacer with token size. */
@Composable
fun FotGap(height: androidx.compose.ui.unit.Dp) = Spacer(Modifier.height(height))

@Suppress("unused")
private fun directionLabel(direction: Direction): String = direction.label

@Suppress("unused")
private val unusedVenueReference: Venue = Venue.FOT_VIRTUAL

@Suppress("unused")
private val unusedColor: Color = Color.Unspecified
