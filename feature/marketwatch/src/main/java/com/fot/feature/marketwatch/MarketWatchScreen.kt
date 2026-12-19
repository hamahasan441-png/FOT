package com.fot.feature.marketwatch

import com.fot.core.designsystem.theme.FotWidthClass
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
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
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotFreshnessBadge
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotMarketWatchRow
import com.fot.core.designsystem.components.FotSearchField
import com.fot.core.designsystem.components.FotSkeletonCard
import com.fot.core.designsystem.components.FotStateHost
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.FotWarningBanner
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.DataFreshness
import com.fot.core.model.FotDataState
import com.fot.core.model.Instrument
import com.fot.core.model.WatchlistRow

/**
 * SCR-04 Market Watch. Search, filter chips, instrument list with prices, change, spread,
 * market status, alert toggle and sort. On larger screens the list becomes a two-column grid.
 * All quotes are synthetic demo fixtures.
 */
@Composable
fun MarketWatchScreen(
    state: FotDataState = FotDataState.CONTENT,
    initialRows: List<WatchlistRow> = SyntheticFixtures.watchlist(),
    selectedInstrumentId: String? = null,
    onBack: (() -> Unit)? = null,
    onOpenInstrument: (Instrument) -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    val rows = when (state) {
        FotDataState.OFFLINE -> SyntheticFixtures.watchlist(offline = true)
        FotDataState.STALE -> SyntheticFixtures.watchlist(stale = true)
        else -> initialRows
    }

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        com.fot.core.designsystem.components.FotScreenScaffold(
            title = "Market Watch",
            subtitle = "Demo instruments · not tradeable",
            onBack = onBack,
            actions = {
                FotIconButton(icon = Icons.Filled.Refresh, contentDescription = "Refresh watchlist", onClick = onRefresh)
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FotSpacing.md)
                    .padding(bottom = FotSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
            ) {
                FotStateHost(
                    state = state,
                    emptyTitle = "No instruments yet",
                    emptyMessage = "Search the demo universe and add an instrument to your watchlist. No live feed is connected in Phase 2.",
                    unavailableReason = "Market Watch is unavailable. No licensed feed is configured (D13-03/D13-04 UNDECIDED).",
                    onRetry = onRefresh,
                    loading = {
                        Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                            FotSkeletonCard("Watchlist", lines = 4)
                            FotSkeletonCard("Quotes", lines = 4)
                        }
                    },
                    content = { degraded ->
                        Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                            if (degraded) {
                                FotWarningBanner(
                                    text = if (state == FotDataState.OFFLINE) "Offline — cached quotes as of ${SyntheticFixtures.AS_OF_LABEL}. New alerts may queue but are not sent." else "Stale quotes shown. Alerts are unavailable until the demo feed is fresh.",
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FotFreshnessBadge(if (degraded) DataFreshness.STALE else DataFreshness.FRESH)
                                Spacer(Modifier.padding(start = FotSpacing.xs))
                                Text(
                                    "As of ${SyntheticFixtures.AS_OF_LABEL}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                                Spacer(Modifier.weight(1f))
                                Text("${rows.size} demo instruments", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            }
                            FotSearchField(
                                value = query,
                                onValueChange = { query = it },
                                placeholder = "Search demo instruments (e.g. EUR, XAU)",
                                testTag = "watchlist_search",
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                                listOf("All", "Open", "Alerts", "Stale").forEach { label ->
                                    FotFilterChip(
                                        text = label,
                                        selected = filter == label,
                                        onClick = { filter = label },
                                        testTag = "watch_filter_${label.lowercase()}",
                                    )
                                }
                            }
                            val filtered = rows.filter { row ->
                                val matchesQuery = query.isBlank() ||
                                    row.instrument.symbol.contains(query, ignoreCase = true) ||
                                    row.instrument.displayName.contains(query, ignoreCase = true)
                                val matchesFilter = when (filter) {
                                    "Open" -> row.marketStatus == com.fot.core.model.MarketStatus.OPEN
                                    "Alerts" -> row.alertEnabled
                                    "Stale" -> row.stale
                                    else -> true
                                }
                                matchesQuery && matchesFilter
                            }
                            if (filtered.isEmpty()) {
                                FotEmptyState(
                                    title = if (query.isBlank()) "No instruments match this filter" else "No demo instruments match \"$query\"",
                                    message = if (rows.isEmpty()) "Add an instrument to begin. Search covers the synthetic demo universe only." else "Clear the search or choose another filter. No live instruments are available in Phase 2.",
                                    actionLabel = "Clear filters",
                                    onAction = { query = ""; filter = "All" },
                                    modifier = Modifier.testTag("watchlist_no_results"),
                                )
                            } else {
                                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                    val twoColumns = FotWidthClass.forWidth(maxWidth).atLeast(FotWidthClass.MEDIUM)
                                    if (twoColumns) {
                                        val half = (filtered.size + 1) / 2
                                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                filtered.take(half).forEach { row -> WatchRow(row, selectedInstrumentId, onOpenInstrument) }
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                filtered.drop(half).forEach { row -> WatchRow(row, selectedInstrumentId, onOpenInstrument) }
                                            }
                                        }
                                    } else {
                                        FotCard(padding = 4.dp, modifier = Modifier.testTag("watchlist_table")) {
                                            Column {
                                                filtered.forEach { row -> WatchRow(row, selectedInstrumentId, onOpenInstrument) }
                                            }
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                                FotButton(text = "Add instrument", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                                FotButton(text = "New alert", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                            }
                            Text(
                                "Add and alert actions are disabled in Phase 2: no licensed feed and no alert scheduler exist.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            Text(
                                "Synthetic demo instruments. Instrument list is not an approved universe (D13-17 UNDECIDED).",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun WatchRow(
    row: WatchlistRow,
    selectedInstrumentId: String?,
    onOpenInstrument: (Instrument) -> Unit,
) {
    val colors = FotTheme.tokens.colors
    Column {
        FotMarketWatchRow(
            row = row,
            selected = row.instrument.id.value == selectedInstrumentId,
            onClick = { onOpenInstrument(row.instrument) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Spread ${String.format(java.util.Locale.US, "%.${maxOf(row.instrument.pricePrecision - 1, 0)}f", row.quote.spread)} · ${row.quote.freshness.label}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            if (row.stale) {
                com.fot.core.designsystem.components.FotBadge("STALE", FotTone.WARNING)
            }
            if (row.alertEnabled) {
                Spacer(Modifier.padding(start = 4.dp))
                com.fot.core.designsystem.components.FotBadge("ALERT", FotTone.INFO)
            }
        }
    }
}
