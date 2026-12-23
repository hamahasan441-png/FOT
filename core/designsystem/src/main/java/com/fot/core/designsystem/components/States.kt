package com.fot.core.designsystem.components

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.fx.rememberFxLoop
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.FotDataState

/**
 * Shared state host. Every screen routes its explicit FotDataState through this component so
 * loading, empty, error, offline, stale and unavailable states behave consistently.
 */
@Composable
fun FotStateHost(
    state: FotDataState,
    emptyTitle: String,
    emptyMessage: String,
    modifier: Modifier = Modifier,
    emptyActionLabel: String? = null,
    onEmptyAction: (() -> Unit)? = null,
    unavailableReason: String? = null,
    onRetry: () -> Unit = {},
    loading: @Composable () -> Unit,
    content: @Composable (degraded: Boolean) -> Unit,
) {
    when (state) {
        FotDataState.CONTENT -> content(false)
        FotDataState.LOADING -> loading()
        FotDataState.EMPTY -> FotEmptyState(
            title = emptyTitle,
            message = emptyMessage,
            actionLabel = emptyActionLabel,
            onAction = onEmptyAction,
            modifier = modifier,
        )
        FotDataState.ERROR -> FotErrorState(
            title = "Could not load this section",
            message = "The last request failed. Sections that already loaded stay usable.",
            onRetry = onRetry,
            modifier = modifier,
        )
        FotDataState.OFFLINE -> Column(modifier.fillMaxWidth().testTag("state_offline")) {
            FotNoticeStrip(
                text = "Offline — showing cached demo data. Cloud actions are disabled.",
                tone = FotTone.NEUTRAL,
            )
            Spacer(Modifier.height(FotSpacing.sm))
            content(true)
        }
        FotDataState.STALE -> Column(modifier.fillMaxWidth().testTag("state_stale")) {
            FotNoticeStrip(
                text = "Stale data — values are cached and may not be current.",
                tone = FotTone.WARNING,
            )
            Spacer(Modifier.height(FotSpacing.sm))
            content(true)
        }
        FotDataState.UNAVAILABLE -> FotUnavailableState(
            title = "Unavailable",
            reason = unavailableReason ?: "This capability is not configured in Phase 2.",
            modifier = modifier,
        )
    }
}

@Composable
fun FotEmptyState(
    title: String?,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector = Icons.Filled.Inbox,
    compact: Boolean = false,
) {
    val colors = FotTheme.tokens.colors
    if (compact) {
        FotCompactEmpty(title, message, modifier)
        return
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(FotSpacing.lg).testTag("state_empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(32.dp))
        Spacer(Modifier.height(FotSpacing.sm))
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FotSpacing.xxs))
        }
        Text(message, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(FotSpacing.md))
            FotButton(text = actionLabel, onClick = onAction, variant = FotButtonVariant.SECONDARY)
        }
    }
}

@Composable
fun FotErrorState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    referenceId: String = "ref demo-err-001",
    onRetry: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotCard(
        modifier = modifier.testTag("state_error"),
        borderColor = colors.negative.copy(alpha = 0.45f),
        background = colors.negative.copy(alpha = 0.06f),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Error, contentDescription = null, tint = colors.negative, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(FotSpacing.xs))
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(message, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xxs))
            Text("Reference: $referenceId", style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            if (onRetry != null) {
                Spacer(Modifier.height(FotSpacing.sm))
                FotButton(text = "Retry", onClick = onRetry, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, leadingIcon = Icons.Filled.Refresh)
            }
        }
    }
}

@Composable
fun FotUnavailableState(
    title: String,
    reason: String,
    modifier: Modifier = Modifier,
) {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(FotSpacing.lg).testTag("state_unavailable"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = colors.unknown, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(FotSpacing.xs))
        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        Spacer(Modifier.height(FotSpacing.xxs))
        Text(reason, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, textAlign = TextAlign.Center)
    }
}

/** Skeleton placeholder. Always paired with a section name nearby; never shows zero as real data. */
@Composable
fun FotSkeleton(
    modifier: Modifier = Modifier,
    height: Dp = 16.dp,
) {
    val t = FotTheme.tokens
    val run = rememberFxLoop(t.fx.lit, t.motion.skeletonShimmerMs * 2)
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(FotRadii.compact))
            .background(t.colors.surfaceRaised)
            .drawBehind {
                if (!t.fx.lit) return@drawBehind
                val x = -size.width + 3f * size.width * run.value
                drawRect(Brush.horizontalGradient(listOf(t.fx.gold.copy(alpha = 0f), t.fx.gold.copy(alpha = 0.16f), t.fx.gold.copy(alpha = 0f)), x - size.width / 2f, x + size.width / 2f))
            }
            .semantics { contentDescription = "Loading" },
    )
}

/** Labelled skeleton card that mirrors the final layout. */
@Composable
fun FotSkeletonCard(
    label: String,
    modifier: Modifier = Modifier,
    lines: Int = 3,
) {
    FotCard(modifier = modifier.testTag("state_loading")) {
        Column {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = FotTheme.tokens.colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.sm))
            repeat(lines) { index ->
                FotSkeleton(
                    modifier = Modifier.fillMaxWidth(if (index == lines - 1) 0.6f else 1f),
                    height = 14.dp,
                )
                if (index < lines - 1) Spacer(Modifier.height(FotSpacing.xs))
            }
        }
    }
}

@Composable
fun FotLoadingList(labels: List<String>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
        labels.forEach { FotSkeletonCard(it) }
    }
}

/** Inline spinner shown inside a panel while keeping surrounding content visible. */
@Composable
fun FotInlineLoading(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(FotSpacing.md).testTag("state_loading"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = FotTheme.tokens.colors.accent)
        Spacer(Modifier.width(FotSpacing.sm))
        Text(label, style = MaterialTheme.typography.bodySmall, color = FotTheme.tokens.colors.textSecondary)
    }
}

/** Full-area offline placeholder for standalone detail screens. */
@Composable
fun FotOfflinePlaceholder(title: String, message: String, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = modifier.fillMaxSize().padding(FotSpacing.lg).testTag("state_offline"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.CloudOff, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(32.dp))
        Spacer(Modifier.height(FotSpacing.sm))
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FotSpacing.xxs))
        }
        Text(message, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, textAlign = TextAlign.Center)
    }
}

/** Non-blocking warning strip with optional action label. */
@Composable
fun FotWarningBanner(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier, background = colors.warning.copy(alpha = 0.08f), borderColor = colors.warning.copy(alpha = 0.4f), padding = FotSpacing.sm) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(FotSpacing.xs))
            Text(text, style = MaterialTheme.typography.bodySmall, color = colors.warning, modifier = Modifier.weight(1f))
            if (actionLabel != null && onAction != null) {
                FotButton(text = actionLabel, onClick = onAction, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            }
        }
    }
}

@Suppress("unused")
private val unusedColorReference: Color = Color.Transparent

/**
 * Stateful scrolling screen wrapper used by feature screens: header, demo strip, a consistent
 * loading/empty/error/offline/stale/unavailable host and a scrollable content column.
 */
@Composable
fun FotStatefulScrollScreen(
    title: String,
    subtitle: String,
    state: FotDataState,
    emptyTitle: String,
    emptyMessage: String,
    unavailableReason: String,
    loadingLabels: List<String>,
    onBack: (() -> Unit)? = null,
    onRetry: () -> Unit = {},
    actions: (@Composable () -> Unit)? = null,
    content: @Composable (degraded: Boolean) -> Unit,
) {
    com.fot.core.designsystem.components.FotScreenScaffold(
        title = title,
        subtitle = subtitle,
        onBack = onBack,
        actions = actions,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = FotSpacing.md)
                .padding(bottom = FotSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
        ) {
            FotStateHost(
                state = state,
                emptyTitle = emptyTitle,
                emptyMessage = emptyMessage,
                unavailableReason = unavailableReason,
                onRetry = onRetry,
                loading = {
                    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                        loadingLabels.forEach { FotSkeletonCard(it) }
                    }
                },
                content = content,
            )
        }
    }
}

/**
 * V5 D03 compact empty state for panels and lists: without a title it is one muted line (no box,
 * no `state_empty` tag, so a screen can hold many); with a title it is a small bordered box.
 */
@Composable
private fun FotCompactEmpty(title: String?, message: String, modifier: Modifier) {
    val tokens = FotTheme.tokens
    if (title == null) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, modifier = modifier)
        return
    }
    val shape = RoundedCornerShape(tokens.radius.control)
    Column(
        modifier.fillMaxWidth().padding(vertical = tokens.space.space3).clip(shape).background(tokens.colors.surfaceRaised)
            .border(1.dp, tokens.colors.borderSubtle, shape).padding(tokens.space.space3),
    ) {
        Text(title.uppercase(java.util.Locale.US), color = tokens.colors.textSecondary, style = tokens.type.section)
        Spacer(Modifier.height(tokens.space.space1))
        Text(message, color = tokens.colors.textMuted, style = tokens.type.label)
    }
}
