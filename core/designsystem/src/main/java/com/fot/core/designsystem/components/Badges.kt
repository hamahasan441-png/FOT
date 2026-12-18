package com.fot.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fot.core.common.FotLabels
import com.fot.core.model.ConnectionState
import com.fot.core.model.DataFreshness
import com.fot.core.model.Direction
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision
import com.fot.core.model.SignalStatus
import com.fot.core.model.Venue
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme

enum class FotTone(val label: String) {
    NEUTRAL("Neutral"),
    PRIMARY("Primary"),
    INFO("Info"),
    WARNING("Warning"),
    DANGER("Danger"),
    UNKNOWN("Unknown"),
    BULL("Bullish"),
    BEAR("Bearish"),
}

@Composable
fun FotTone.color(): Color = when (this) {
    FotTone.NEUTRAL -> FotTheme.tokens.colors.textSecondary
    FotTone.PRIMARY -> FotTheme.tokens.colors.accent
    FotTone.INFO -> FotTheme.tokens.colors.info
    FotTone.WARNING -> FotTheme.tokens.colors.warning
    FotTone.DANGER -> FotTheme.tokens.colors.negative
    FotTone.UNKNOWN -> FotTheme.tokens.colors.unknown
    FotTone.BULL -> FotTheme.tokens.colors.positive
    FotTone.BEAR -> FotTheme.tokens.chart.downCandle
}

/**
 * Status pill. Colour is never the only cue: text is mandatory and an icon is strongly preferred.
 */
@Composable
fun FotBadge(
    text: String,
    tone: FotTone = FotTone.NEUTRAL,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    semanticLabel: String? = null,
) {
    val colors = FotTheme.tokens.colors
    val tint = tone.color()
    Surface(
        modifier = modifier.semantics { if (semanticLabel != null) contentDescription = semanticLabel },
        shape = RoundedCornerShape(percent = 50),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun SignalDecisionBadge(decision: SignalDecision, modifier: Modifier = Modifier) {
    val (tone, icon) = when (decision) {
        SignalDecision.ENTER -> FotTone.BULL to Icons.Filled.CheckCircle
        SignalDecision.WAIT -> FotTone.WARNING to Icons.Filled.Schedule
        SignalDecision.REJECT -> FotTone.DANGER to Icons.Filled.Block
        SignalDecision.NO_DECISION -> FotTone.NEUTRAL to Icons.Filled.Info
    }
    FotBadge(decision.label, tone, modifier, icon, semanticLabel = "Decision: ${decision.label}")
}

@Composable
fun SignalStatusBadge(status: SignalStatus, modifier: Modifier = Modifier) {
    val tone = when (status) {
        SignalStatus.CANDIDATE, SignalStatus.VALIDATING -> FotTone.UNKNOWN
        SignalStatus.ACTIVE, SignalStatus.TRIGGERED -> FotTone.PRIMARY
        SignalStatus.EXPIRED, SignalStatus.CANCELLED -> FotTone.NEUTRAL
        SignalStatus.INVALIDATED -> FotTone.DANGER
        SignalStatus.COMPLETED -> FotTone.INFO
    }
    FotBadge(status.label, tone, modifier, Icons.Filled.Info, semanticLabel = "Signal status: ${status.label}")
}

/** PASS/WARNING/BLOCKED/UNKNOWN chip with shape + icon + text (UNKNOWN is never green). */
@Composable
fun RiskVerdictBadge(verdict: RiskVerdict, modifier: Modifier = Modifier) {
    val (tone, icon) = when (verdict) {
        RiskVerdict.PASS -> FotTone.BULL to Icons.Filled.CheckCircle
        RiskVerdict.WARNING -> FotTone.WARNING to Icons.Filled.Warning
        RiskVerdict.BLOCKED -> FotTone.DANGER to Icons.Filled.Block
        RiskVerdict.UNKNOWN -> FotTone.UNKNOWN to Icons.Filled.Help
    }
    FotBadge(verdict.label, tone, modifier, icon, semanticLabel = "Risk verdict: ${verdict.label}")
}

@Composable
fun DirectionBadge(direction: Direction, modifier: Modifier = Modifier) {
    val tone = when (direction) {
        Direction.LONG -> FotTone.BULL
        Direction.SHORT -> FotTone.BEAR
        Direction.NEUTRAL -> FotTone.NEUTRAL
    }
    FotBadge("${direction.glyph} ${direction.label}", tone, modifier, semanticLabel = "Direction: ${direction.label}")
}

@Composable
fun FotFreshnessBadge(freshness: DataFreshness, asOfLabel: String? = null, modifier: Modifier = Modifier) {
    val tone = when (freshness) {
        DataFreshness.FRESH -> FotTone.BULL
        DataFreshness.DELAYED -> FotTone.INFO
        DataFreshness.STALE -> FotTone.WARNING
        DataFreshness.INCOMPLETE -> FotTone.WARNING
        DataFreshness.UNAVAILABLE -> FotTone.NEUTRAL
        DataFreshness.UNKNOWN -> FotTone.UNKNOWN
    }
    val text = if (asOfLabel != null && freshness in setOf(DataFreshness.STALE, DataFreshness.DELAYED, DataFreshness.INCOMPLETE)) {
        "${freshness.label} · $asOfLabel"
    } else {
        freshness.label
    }
    FotBadge(text, tone, modifier, Icons.Filled.Schedule, semanticLabel = "Data freshness: ${freshness.label}")
}

@Composable
fun FotConnectionBadge(connection: ConnectionState, modifier: Modifier = Modifier) {
    val (tone, icon) = when (connection) {
        ConnectionState.CONNECTED -> FotTone.BULL to Icons.Filled.CheckCircle
        ConnectionState.RECONNECTING -> FotTone.WARNING to Icons.Filled.Schedule
        ConnectionState.OFFLINE -> FotTone.NEUTRAL to Icons.Filled.WifiOff
        ConnectionState.ERROR -> FotTone.DANGER to Icons.Filled.Error
        ConnectionState.READ_ONLY -> FotTone.INFO to Icons.Filled.Lock
        ConnectionState.DEMO -> FotTone.WARNING to Icons.Filled.Info
        ConnectionState.NOT_CONFIGURED -> FotTone.UNKNOWN to Icons.Filled.Help
        ConnectionState.SYNTHETIC -> FotTone.INFO to Icons.Filled.Science
    }
    FotBadge(connection.label, tone, modifier, icon, semanticLabel = "Connection: ${connection.label}")
}

@Composable
fun VenueBadge(venue: Venue, modifier: Modifier = Modifier) {
    val tone = if (venue == Venue.FOT_VIRTUAL) FotTone.WARNING else FotTone.INFO
    FotBadge(venue.label, tone, modifier, Icons.Filled.Info)
}

/** Mandatory synthetic-data label. Put it in the header or top strip of every Phase 2 screen. */
@Composable
fun FotSyntheticBadge(modifier: Modifier = Modifier) {
    FotBadge(FotLabels.SYNTHETIC_DATA, FotTone.INFO, modifier, Icons.Filled.Science, semanticLabel = "Demo data: synthetic, not real market data")
}

/** Thin full-width strip for synthetic-data, not-configured, offline and warning notices. */
@Composable
fun FotNoticeStrip(
    text: String,
    tone: FotTone = FotTone.INFO,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val tint = tone.color()
    val defaultIcon = when (tone) {
        FotTone.WARNING -> Icons.Filled.Warning
        FotTone.DANGER -> Icons.Filled.Error
        FotTone.NEUTRAL -> Icons.Filled.WifiOff
        FotTone.UNKNOWN -> Icons.Filled.Help
        else -> Icons.Filled.Info
    }
    Surface(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        color = tint.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(FotRadii.compact),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = FotSpacing.sm, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon ?: defaultIcon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(FotSpacing.xs))
            Text(text = text, style = MaterialTheme.typography.bodySmall, color = tint)
        }
    }
}

@Composable
fun FotDemoStrip(modifier: Modifier = Modifier) {
    FotNoticeStrip(
        text = "DEMO — synthetic prices, signals and balances. No live market, broker or AI connection.",
        tone = FotTone.INFO,
        modifier = modifier,
        icon = Icons.Filled.Science,
    )
}

@Composable
fun FotNotConfiguredStrip(text: String, modifier: Modifier = Modifier) {
    FotNoticeStrip(text = text, tone = FotTone.UNKNOWN, modifier = modifier, icon = Icons.Filled.Lock)
}

@Composable
fun FotSuccessIcon(modifier: Modifier = Modifier) {
    Icon(Icons.Filled.Check, contentDescription = null, tint = FotTheme.tokens.colors.positive, modifier = modifier.size(16.dp))
}
