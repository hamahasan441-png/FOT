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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.fx.drawSpark
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Direction
import com.fot.core.model.Venue
import com.fot.core.model.VirtualAccountSummary
import com.fot.core.model.VirtualOrderSummary
import com.fot.core.model.VirtualPositionSummary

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

/** Horizontal meter used for risk limits and usage. Paired with a numeric value in text. */
@Composable
fun FotMeter(
    fraction: Float?,
    modifier: Modifier = Modifier,
    tone: FotTone = FotTone.PRIMARY,
) {
    val t = FotTheme.tokens
    val tint = tone.color()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .fotGlass(4.dp)
            .drawWithCache {
                val r = CornerRadius(size.height / 2f)
                val end = size.width * (fraction ?: 1f).coerceIn(0f, 1f)
                val fill = if (t.fx.lit) Brush.horizontalGradient(listOf(tint.copy(alpha = 0.35f), tint), 0f, end.coerceAtLeast(1f)) else SolidColor(tint)
                onDrawBehind {
                    when {
                        fraction == null -> drawRoundRect(t.colors.unknown.copy(alpha = 0.35f), cornerRadius = r)
                        end > 0f -> {
                            drawRoundRect(fill, size = Size(end, size.height), cornerRadius = r)
                            if (t.fx.lit && end > size.height) drawSpark(Offset(end - size.height / 2f, size.height / 2f), size.height * 0.18f, tint, t.fx.star, 0.9f)
                        }
                    }
                }
            },
    )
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
