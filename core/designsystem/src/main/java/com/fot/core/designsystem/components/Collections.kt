package com.fot.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme

// ------------------------------------------------------------------ data table

enum class FotColumnAlign { START, END, CENTER }

/** How a column takes width: a fixed width, or a share of the remaining width. */
sealed interface FotColumnWidth {
    data class Fixed(val width: Dp) : FotColumnWidth
    data class Weight(val weight: Float) : FotColumnWidth
}

/**
 * Column model (D03 §9). [numeric] columns are right-aligned and monospaced unless [align] says
 * otherwise; [sortKey] makes the column sortable; [cell] renders the text, [renderer] replaces it.
 */
@Immutable
data class FotTableColumn<T>(
    val id: String,
    val header: String,
    val numeric: Boolean = false,
    val align: FotColumnAlign = if (numeric) FotColumnAlign.END else FotColumnAlign.START,
    val width: FotColumnWidth = FotColumnWidth.Weight(1f),
    val sortKey: ((T) -> Comparable<*>?)? = null,
    val cell: (T) -> String = { "" },
    val renderer: (@Composable RowScope.(T) -> Unit)? = null,
) {
    val sortable: Boolean get() = sortKey != null
}

data class FotTableSort(val columnId: String, val ascending: Boolean = true)

/** Sorting used by [FotDataTable]: stable, nulls last in both directions. */
object FotTableSorting {
    @Suppress("UNCHECKED_CAST")
    fun <T> sort(rows: List<T>, columns: List<FotTableColumn<T>>, sort: FotTableSort?): List<T> {
        if (sort == null) return rows
        val key = columns.firstOrNull { it.id == sort.columnId }?.sortKey ?: return rows
        val cmp = Comparator<T> { a, b ->
            val ka = key(a) as Comparable<Any>?
            val kb = key(b) as Comparable<Any>?
            when {
                ka == null && kb == null -> 0
                ka == null -> 1
                kb == null -> -1
                else -> if (sort.ascending) ka.compareTo(kb) else kb.compareTo(ka)
            }
        }
        return rows.sortedWith(cmp) // sortedWith is stable
    }

    /** Header tap: same column flips direction, another column starts ascending. */
    fun next(current: FotTableSort?, columnId: String): FotTableSort =
        if (current?.columnId == columnId) current.copy(ascending = !current.ascending) else FotTableSort(columnId, true)
}

/**
 * Virtualised data table (LazyColumn): only visible rows are composed. Long text cells wrap;
 * numeric cells are right-aligned monospace. [error] and an empty [rows] render their states.
 */
@Composable
fun <T> FotDataTable(
    columns: List<FotTableColumn<T>>,
    rows: List<T>,
    modifier: Modifier = Modifier,
    sort: FotTableSort? = null,
    onSortChange: ((FotTableSort) -> Unit)? = null,
    rowKey: ((T) -> Any)? = null,
    emptyText: String = "No rows.",
    error: String? = null,
    onRowClick: ((T) -> Unit)? = null,
    state: LazyListState = rememberLazyListState(),
    testTag: String = "fot_table",
) {
    val tokens = FotTheme.tokens
    val sorted = FotTableSorting.sort(rows, columns, sort)
    Column(modifier.testTag(testTag)) {
        Row(
            Modifier.fillMaxWidth().background(tokens.colors.surfaceRaised).padding(horizontal = tokens.space.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            columns.forEach { col ->
                val sortedHere = sort?.columnId == col.id
                val headerMod = Modifier.columnWidth(this, col.width)
                    .heightIn(min = if (col.sortable) FotSpacing.touchTarget else tokens.space.space7)
                    .then(
                        if (col.sortable && onSortChange != null) {
                            Modifier.clickable(role = Role.Button, onClickLabel = "Sort by ${col.header}") {
                                onSortChange(FotTableSorting.next(sort, col.id))
                            }
                        } else {
                            Modifier
                        },
                    )
                    .semantics {
                        heading()
                        if (sortedHere) stateDescription = if (sort!!.ascending) "Sorted ascending" else "Sorted descending"
                    }
                    .testTag("${testTag}_header_${col.id}")
                Row(headerMod, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = col.align.arrangement()) {
                    FotText(col.header, color = tokens.colors.textSecondary, style = tokens.type.caption, maxLines = 2)
                    if (sortedHere) {
                        Icon(
                            if (sort!!.ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                            contentDescription = null,
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(tokens.space.space4),
                        )
                    }
                }
            }
        }
        FotHairline()
        when {
            error != null -> FotNotice(error, tone = tokens.colors.negative, testTag = "${testTag}_error")
            sorted.isEmpty() -> FotText(
                emptyText,
                color = tokens.colors.textMuted,
                modifier = Modifier.padding(tokens.space.space3).testTag("${testTag}_empty"),
            )
            else -> LazyColumn(state = state, modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(sorted, key = rowKey?.let { k -> { _: Int, item: T -> k(item) } }) { index, row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(if (onRowClick != null) Modifier.clickable { onRowClick(row) }.heightIn(min = FotSpacing.touchTarget) else Modifier)
                            .padding(horizontal = tokens.space.space2, vertical = tokens.space.space1)
                            .testTag("${testTag}_row_$index"),
                        verticalAlignment = Alignment.Top,
                    ) {
                        columns.forEach { col ->
                            Row(Modifier.columnWidth(this, col.width), horizontalArrangement = col.align.arrangement()) {
                                val renderer = col.renderer
                                if (renderer != null) {
                                    renderer(row)
                                } else {
                                    androidx.compose.material3.Text(
                                        col.cell(row),
                                        style = if (col.numeric) tokens.type.numericDense else tokens.type.label,
                                        color = tokens.colors.textPrimary,
                                        textAlign = when (col.align) {
                                            FotColumnAlign.START -> TextAlign.Start
                                            FotColumnAlign.END -> TextAlign.End
                                            FotColumnAlign.CENTER -> TextAlign.Center
                                        },
                                    )
                                }
                            }
                        }
                    }
                    FotHairline()
                }
            }
        }
    }
}

private fun FotColumnAlign.arrangement(): Arrangement.Horizontal = when (this) {
    FotColumnAlign.START -> Arrangement.Start
    FotColumnAlign.END -> Arrangement.End
    FotColumnAlign.CENTER -> Arrangement.Center
}

private fun Modifier.columnWidth(scope: RowScope, width: FotColumnWidth): Modifier = when (width) {
    is FotColumnWidth.Fixed -> this.width(width.width)
    is FotColumnWidth.Weight -> with(scope) { this@columnWidth.weight(width.weight) }
}

// ------------------------------------------------------------------ provenance and risk

/** Where displayed data comes from (`06 §7`). Synthetic data is never shown as LIVE. */
enum class FotProvenance(val label: String, val tone: FotTone, val description: String) {
    LIVE("LIVE", FotTone.BULL, "Live market data"),
    DELAYED("DELAYED", FotTone.WARNING, "Delayed market data"),
    HISTORICAL("HISTORICAL", FotTone.NEUTRAL, "Historical data"),
    SYNTHETIC("SYNTHETIC", FotTone.WARNING, "Synthetic demo data, not real market data"),
    FIXTURE("FIXTURE", FotTone.INFO, "Bundled fixture data"),
    APPROXIMATED("APPROXIMATED", FotTone.WARNING, "Approximated from coarser data"),
    DEGRADED("DEGRADED", FotTone.DANGER, "Data quality degraded"),
    UNKNOWN("UNKNOWN", FotTone.UNKNOWN, "Data source unknown"),
}

/** Provenance chip; text, tone and an accessible description. Never collapsed by layouts. */
@Composable
fun FotProvenanceBadge(provenance: FotProvenance, modifier: Modifier = Modifier, detail: String? = null) {
    FotBadge(
        text = if (detail != null) "${provenance.label} · $detail" else provenance.label,
        tone = provenance.tone,
        modifier = modifier.testTag("fot_provenance_${provenance.name.lowercase()}"),
        semanticLabel = if (detail != null) "${provenance.description}: $detail" else provenance.description,
    )
}

/** Risk Engine verdict as a chip. The Risk Engine has the final veto; BLOCKED reads as blocked. */
enum class FotRiskState(val label: String, val tone: FotTone) {
    PASS("RISK PASS", FotTone.BULL),
    WARNING("RISK WARNING", FotTone.WARNING),
    BLOCKED("RISK BLOCKED", FotTone.DANGER),
    UNKNOWN("RISK UNKNOWN", FotTone.UNKNOWN),
}

@Composable
fun FotRiskStateChip(state: FotRiskState, modifier: Modifier = Modifier, label: String? = null) {
    val icon = when (state) {
        FotRiskState.PASS -> Icons.Filled.CheckCircle
        FotRiskState.WARNING -> Icons.Filled.Warning
        FotRiskState.BLOCKED -> Icons.Filled.Block
        FotRiskState.UNKNOWN -> Icons.Filled.Help
    }
    FotBadge(
        text = label ?: state.label,
        tone = state.tone,
        modifier = modifier.testTag("fot_risk_${state.name.lowercase()}"),
        icon = icon,
        semanticLabel = "Risk engine: ${state.label.removePrefix("RISK ").lowercase()}",
    )
}

// ------------------------------------------------------------------ status bar

data class FotStatusItem(val text: String, val tone: FotTone = FotTone.NEUTRAL, val fill: Boolean = false)

/** Single-line footer bar; an item with [FotStatusItem.fill] takes the remaining width. */
@Composable
fun FotStatusBar(items: List<FotStatusItem>, modifier: Modifier = Modifier, testTag: String = "fot_status_bar") {
    val tokens = FotTheme.tokens
    Row(
        modifier.fillMaxWidth().heightIn(min = tokens.space.space6).background(tokens.colors.surfaceRaised)
            .padding(horizontal = tokens.space.space3).testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.space.space3),
    ) {
        items.forEach { item ->
            FotText(
                item.text,
                color = item.tone.color(),
                style = tokens.type.numericDense,
                maxLines = 1,
                modifier = if (item.fill) Modifier.weight(1f) else Modifier,
            )
        }
    }
}

// ------------------------------------------------------------------ split pane

/**
 * Two panes side by side with a drag handle. [firstWidth] is the first pane's width; drags call
 * [onFirstWidthChange] with the new width, clamped so neither pane is narrower than its minimum.
 * The visible handle is narrow; a transparent 48 dp drag zone is centred on it.
 */
@Composable
fun FotSplitPane(
    firstWidth: Dp,
    onFirstWidthChange: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    minFirst: Dp = FotTheme.tokens.layout.compactPanelWidth,
    minSecond: Dp = FotTheme.tokens.layout.panelMinWidth,
    handleDescription: String = "Drag to resize panes",
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    val tokens = FotTheme.tokens
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val handle = tokens.space.space3
        val maxFirst = (maxWidth - minSecond - handle).coerceAtLeast(minFirst)
        val w = firstWidth.coerceIn(minFirst, maxFirst)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(w).fillMaxHeight()) { first() }
            Box(Modifier.width(handle).fillMaxHeight().background(tokens.colors.surfaceRaised), contentAlignment = Alignment.Center) {
                Box(Modifier.width(1.dp).height(tokens.space.space8).background(tokens.colors.borderStrong))
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { second() }
        }
        // 48 dp drag zone centred on the narrow visual strip, drawn above both panes.
        val hit = FotSpacing.touchTarget
        Box(
            Modifier
                .offset(x = w + handle / 2 - hit / 2)
                .width(hit)
                .fillMaxHeight()
                .pointerInput(maxFirst) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val next = (w + with(density) { drag.x.toDp() }).coerceIn(minFirst, maxFirst)
                        onFirstWidthChange(next)
                    }
                }
                .semantics { contentDescription = handleDescription }
                .testTag("fot_split_handle"),
        )
    }
}

// ------------------------------------------------------------------ tabs

/** Underlined, scrollable tabs; each tab is a 48 dp selectable with the Tab role. */
@Composable
fun FotTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "fot_tab",
) {
    val tokens = FotTheme.tokens
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
            tabs.forEachIndexed { i, label ->
                val selected = i == selectedIndex
                Column(
                    Modifier
                        .heightIn(min = FotSpacing.touchTarget)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(i) })
                        .padding(horizontal = tokens.space.space4)
                        .testTag("${testTagPrefix}_$i"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Spacer(Modifier.height(tokens.space.space3))
                    FotText(label, color = if (selected) tokens.colors.accent else tokens.colors.textSecondary, style = tokens.type.label, maxLines = 1)
                    Spacer(Modifier.height(tokens.space.space2))
                    Box(Modifier.width(tokens.space.space6).height(tokens.space.space1).background(if (selected) tokens.colors.accent else Color.Transparent))
                }
            }
        }
        FotHairline()
    }
}

// ------------------------------------------------------------------ command palette (UI only)

data class FotCommandItem(
    val id: String,
    val title: String,
    val group: String = "",
    val shortcut: String? = null,
    /** V5 N04: a disabled item stays listed with its [status] and cannot be run. */
    val enabled: Boolean = true,
    val status: String? = null,
)

/** Ranking for the palette: title prefix > word prefix > substring; case-insensitive; stable. */
object FotCommandFilter {
    fun filter(items: List<FotCommandItem>, query: String, limit: Int = 50): List<FotCommandItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items.take(limit)
        return items.mapNotNull { item ->
            val t = item.title.lowercase()
            val rank = when {
                t.startsWith(q) -> 0
                t.split(' ', '-', '/', '·').any { it.startsWith(q) } -> 1
                t.contains(q) || item.group.lowercase().contains(q) -> 2
                else -> null
            }
            rank?.let { it to item }
        }.sortedBy { it.first }.map { it.second }.take(limit)
    }
}

/**
 * Command palette surface: search field and result list.
 *
 * V5 N04: with [preRanked] the caller has already ranked [items] (the app's fuzzy ranker), so no
 * filtering happens here. [highlightedIndex] marks the keyboard selection; [searchModifier] lets the
 * caller attach focus and key handling to the search field.
 */
@Composable
fun FotCommandPalette(
    query: String,
    onQueryChange: (String) -> Unit,
    items: List<FotCommandItem>,
    onSelect: (FotCommandItem) -> Unit,
    modifier: Modifier = Modifier,
    preRanked: Boolean = false,
    highlightedIndex: Int = -1,
    searchModifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val tokens = FotTheme.tokens
    val results = if (preRanked) items else FotCommandFilter.filter(items, query)
    Surface(
        modifier = modifier.fillMaxWidth().testTag("fot_command_palette"),
        color = tokens.colors.surfaceOverlay,
        border = BorderStroke(1.dp, tokens.colors.borderStrong),
        shape = RoundedCornerShape(tokens.radius.sheet),
    ) {
        Column(Modifier.padding(tokens.space.space3)) {
            FotSearchField(value = query, onValueChange = onQueryChange, placeholder = "Search commands and workspaces", modifier = searchModifier, testTag = "fot_command_search")
            if (results.isEmpty()) {
                FotText("No matching command.", color = tokens.colors.textMuted, modifier = Modifier.padding(tokens.space.space3).testTag("fot_command_empty"))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = tokens.layout.intelligencePanelWidth), state = listState) {
                itemsIndexed(results, key = { _, it -> it.id }) { index, item ->
                    val highlighted = index == highlightedIndex
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = FotSpacing.touchTarget)
                            .background(if (highlighted) tokens.colors.accentSubtle else Color.Transparent)
                            .clickable(enabled = item.enabled, role = Role.Button) { onSelect(item) }
                            .semantics {
                                if (!item.enabled) stateDescription = item.status ?: "Unavailable"
                                if (highlighted) selected = true
                            }
                            .padding(horizontal = tokens.space.space2)
                            .testTag("fot_command_${item.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            FotText(item.title, style = tokens.type.body, color = if (item.enabled) tokens.colors.textPrimary else tokens.colors.textDisabled, maxLines = 2)
                            val meta = listOfNotNull(item.group.takeIf { it.isNotEmpty() }, item.status?.takeIf { !item.enabled }).joinToString(" · ")
                            if (meta.isNotEmpty()) FotText(meta, color = tokens.colors.textMuted, style = tokens.type.caption, maxLines = 1)
                        }
                        if (item.shortcut != null) FotText(item.shortcut, color = tokens.colors.textSecondary, style = tokens.type.numericDense)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ decision card and timeline

data class FotEvidenceLink(val label: String, val onOpen: (() -> Unit)? = null)

/** Decision card model (D03 §9). [decision] is shown verbatim (WAIT, ABSTAIN, ENTER_PAPER, ...). */
@Immutable
data class FotDecision(
    val decision: String,
    val plainReason: String,
    val blockers: List<String> = emptyList(),
    val evidenceLinks: List<FotEvidenceLink> = emptyList(),
    val rawDetails: String? = null,
    val tone: FotTone = FotTone.NEUTRAL,
)

/** Decision, the reason in plain words, blockers, evidence links, and raw details behind a disclosure. */
@Composable
fun FotDecisionCard(model: FotDecision, modifier: Modifier = Modifier, testTag: String = "fot_decision_card") {
    val tokens = FotTheme.tokens
    FotCard(modifier = modifier.testTag(testTag)) {
        Column(verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            FotBadge(model.decision, model.tone)
            FotText(model.plainReason, style = tokens.type.body)
            if (model.blockers.isNotEmpty()) {
                FotText("Blocked by", color = tokens.colors.negative, style = tokens.type.caption, modifier = Modifier.semantics { heading() })
                FotBulletList(model.blockers, color = tokens.colors.negative)
            }
            model.evidenceLinks.forEach { link ->
                val open = link.onOpen
                FotText(
                    link.label,
                    color = if (open != null) tokens.colors.accent else tokens.colors.textSecondary,
                    modifier = if (open != null) Modifier.heightIn(min = FotSpacing.touchTarget).clickable(role = Role.Button, onClick = open) else Modifier,
                )
            }
            if (model.rawDetails != null) {
                FotDisclosure("Raw details", testTag = "${testTag}_raw") {
                    FotText(model.rawDetails, color = tokens.colors.textSecondary, style = tokens.type.numericDense)
                }
            }
        }
    }
}

data class FotTimelineEvent(val timeLabel: String, val title: String, val detail: String? = null, val tone: FotTone = FotTone.NEUTRAL)

/** Vertical timeline, oldest first as given. Empty input shows [emptyText]. */
@Composable
fun FotTimeline(events: List<FotTimelineEvent>, modifier: Modifier = Modifier, emptyText: String = "No events yet.") {
    val tokens = FotTheme.tokens
    Column(modifier.testTag("fot_timeline")) {
        if (events.isEmpty()) {
            FotText(emptyText, color = tokens.colors.textMuted, modifier = Modifier.testTag("fot_timeline_empty"))
            return@Column
        }
        events.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = tokens.space.space1), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = tokens.space.space2).size(tokens.space.space3).clip(CircleShape).background(e.tone.color()))
                Spacer(Modifier.width(tokens.space.space3))
                Column(Modifier.weight(1f)) {
                    FotText(e.timeLabel, color = tokens.colors.textMuted, style = tokens.type.numericDense)
                    FotText(e.title, style = tokens.type.label)
                    if (e.detail != null) FotText(e.detail, color = tokens.colors.textSecondary, style = tokens.type.caption)
                }
            }
        }
    }
}
