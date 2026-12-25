package com.fot.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.shell.FotBreadcrumb
import com.fot.core.model.shell.FotNavGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.fx.AiMood
import com.fot.core.designsystem.fx.FotAiMark
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.FotSigilIcon
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.fx.fotSurface

/*
 * V5 N02 app shell: global top bar, grouped primary navigation, global status bar and breadcrumbs.
 * One provenance badge per route lives in [FotTopBar]; screens show provenance only where it
 * differs from the global state (`05 §1`, `06 §6`).
 */

/** The sign of a main screen.  */
val FotNavGroup.sigil: FotSigil
    get() = when (this) {
        FotNavGroup.CHART -> FotSigil.READ
        FotNavGroup.RESEARCH -> FotSigil.RESEARCH
        FotNavGroup.SETTINGS -> FotSigil.SETTINGS
    }

val FotNavGroup.icon: ImageVector
    get() = when (this) {
        FotNavGroup.CHART -> Icons.Filled.ShowChart
        FotNavGroup.RESEARCH -> Icons.Filled.Science
        FotNavGroup.SETTINGS -> Icons.Filled.Settings
    }

/**
 * Global top bar (prompt §6.1). Always shows the instrument line, the one provenance badge, the
 * Risk Engine state, the search entry and the button of Master AI.
 * Items wrap onto a second line at large font scales instead of being clipped.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FotTopBar(
    instrumentLabel: String,
    provenance: FotProvenance,
    risk: FotRiskState,
    onRisk: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    provenanceDetail: String? = null,
    compact: Boolean = false,
    /** Opens Master AI over the screen that is on. */
    onMasterAi: (() -> Unit)? = null,
    // V5 N05: the active group's layout menu, shown before search (one icon; no extra chrome row).
    layoutMenu: (@Composable () -> Unit)? = null,
    /** What Master AI does now, on its button. */
    mood: AiMood = AiMood.REST,
    /** Listens to the owner. A phone has it in the bottom bar, where there is room for it. */
    onSpeak: (() -> Unit)? = null,
) {
    val t = FotTheme.tokens
    Surface(modifier = modifier.fillMaxWidth().fotBar(lineAtBottom = true), color = Color.Transparent, contentColor = t.colors.textPrimary) {
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().heightIn(min = t.layout.shellTopBarHeight)
                    .padding(horizontal = if (compact) t.space.space2 else t.space.space3).testTag("fot_top_bar"),
                horizontalArrangement = Arrangement.spacedBy(t.space.space2, Alignment.Start),
                verticalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FotText(
                    instrumentLabel,
                    style = t.type.numeric,
                    maxLines = 1,
                    modifier = Modifier.widthIn(max = if (compact) t.space.space9 + t.space.space5 else t.space.space9 + t.space.space9).testTag("fot_top_bar_instrument"),
                )
                Box(Modifier.testTag("fot_shell_provenance")) { FotProvenanceBadge(provenance, detail = provenanceDetail) }
                Box(
                    Modifier.clickable(role = Role.Button, onClickLabel = "Open Risk Management") { onRisk() }
                        .heightIn(min = t.layout.shellTopBarHeight).testTag("fot_shell_risk"),
                    contentAlignment = Alignment.Center,
                ) {
                    // Compact: the icon and the state only, so that all items fit on one line. The status bar spells it out.
                    FotRiskStateChip(risk, label = if (compact) risk.label.removePrefix("RISK ") else null)
                }
                Spacer(Modifier.weight(1f))
                layoutMenu?.invoke()
                FotIconButton(Icons.Filled.Search, "Search commands and workspaces (Ctrl+K)", onSearch, tint = t.colors.textSecondary, testTag = "fot_top_bar_search")
                if (onSpeak != null) SpeakButton(onSpeak)
                if (onMasterAi != null) {
                    Box(
                        Modifier.size(t.space.touchTarget).clickable(role = Role.Button, onClick = onMasterAi)
                            .semantics { contentDescription = "Master AI" + if (mood == AiMood.WORKS) ", works now" else if (mood == AiMood.WAITS) ", asks you something" else "" }
                            .testTag("fot_top_bar_master_ai"),
                        contentAlignment = Alignment.Center,
                    ) { FotAiMark(mood) }
                }
            }
        }
    }
}

/**
 * Global status bar (prompt §6.1): data source and quality, paper session, research jobs and the
 * Risk Engine state. Read-only text; the risk item opens Risk Management. On Compact it is one
 * dense line (the top bar's risk chip is the touch target there).
 */
@Composable
fun FotGlobalStatusBar(
    dataText: String,
    dataTone: FotTone,
    riskText: String,
    riskTone: FotTone,
    paperText: String,
    jobsText: String,
    onRisk: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    /** Where orders of the owner go. It is always visible, on every size of the screen. */
    modeText: String? = null,
) {
    val t = FotTheme.tokens
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = if (compact) t.layout.shellStatusBarCompactHeight else t.layout.shellStatusBarHeight)
            .background(t.colors.surface)
            .padding(horizontal = t.space.space3)
            .testTag("fot_global_status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space.space3),
    ) {
        FotText(riskText, color = riskTone.color(), style = t.type.numericDense, maxLines = 1,
            modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Open Risk Management") { onRisk() }.testTag("fot_global_status_risk"))
        FotText(dataText, color = dataTone.color(), style = t.type.numericDense, maxLines = 1,
            modifier = Modifier.weight(1f).testTag("fot_global_status_data"))
        modeText?.let { FotText(it, color = t.colors.accent, style = t.type.numericDense, maxLines = 1, modifier = Modifier.testTag("fot_global_status_mode")) }
        if (!compact) {
            FotText(paperText, color = t.colors.textSecondary, style = t.type.numericDense, maxLines = 1, modifier = Modifier.testTag("fot_global_status_paper"))
            FotText(jobsText, color = t.colors.textSecondary, style = t.type.numericDense, maxLines = 1, modifier = Modifier.testTag("fot_global_status_jobs"))
        }
    }
}

@Composable
private fun SpeakButton(onSpeak: () -> Unit) = FotIconButton(Icons.Filled.Mic, "Speak to Master AI", onSpeak, tint = FotTheme.tokens.colors.textSecondary, testTag = "fot_speak")

/** Phone primary navigation: the three main screens, then the button that listens. */
@Composable
fun FotGroupBottomBar(
    items: List<FotNavGroup>,
    selected: FotNavGroup?,
    onSelect: (FotNavGroup) -> Unit,
    modifier: Modifier = Modifier,
    onSpeak: (() -> Unit)? = null,
) {
    val t = FotTheme.tokens
    Surface(modifier = modifier.fillMaxWidth().fotBar(lineAtBottom = false).testTag("fot_bottom_bar"), color = Color.Transparent, contentColor = t.colors.textPrimary) {
        Column {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = t.layout.shellBottomBarHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { item ->
                    NavGroupItem(
                        item = item,
                        isSelected = item == selected,
                        onSelect = onSelect,
                        modifier = Modifier.weight(1f).heightIn(min = t.layout.shellBottomBarHeight).testTag("bottom_nav_${item.key}"),
                    )
                }
                if (onSpeak != null) SpeakButton(onSpeak)
            }
        }
    }
}

/** Medium and wider primary navigation: the three main screens, then the search entry. */
@Composable
fun FotGroupNavRail(
    items: List<FotNavGroup>,
    selected: FotNavGroup?,
    onSelect: (FotNavGroup) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = FotTheme.tokens
    Surface(modifier = modifier.width(t.layout.navRailWidth).fillMaxHeight().fotSurface(0.dp).testTag("fot_nav_rail"), color = Color.Transparent, contentColor = t.colors.textPrimary) {
        Column(
            Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = t.space.space2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(t.space.space1),
        ) {
            items.forEach { item ->
                NavGroupItem(
                    item = item,
                    isSelected = item == selected,
                    onSelect = onSelect,
                    modifier = Modifier.fillMaxWidth().heightIn(min = t.layout.shellBottomBarHeight).testTag("rail_nav_${item.key}"),
                )
            }
            FotIconButton(Icons.Filled.Search, "Search commands and workspaces (Ctrl+K)", onSearch, tint = t.colors.textSecondary, testTag = "rail_search")
        }
    }
}

@Composable
private fun NavGroupItem(item: FotNavGroup, isSelected: Boolean, onSelect: (FotNavGroup) -> Unit, modifier: Modifier) {
    val t = FotTheme.tokens
    val tint = if (isSelected) t.colors.accent else t.colors.textSecondary
    Column(
        modifier = modifier
            .clickable(role = Role.Tab) { onSelect(item) }
            .semantics {
                role = Role.Tab
                selected = isSelected
                contentDescription = "${item.label} tab${if (isSelected) ", selected" else ""}"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FotSigilIcon(item.sigil, tint, Modifier.padding(vertical = t.space.space1), size = t.fx.size.sigil)
        FotText(item.label, style = t.type.caption, color = tint, maxLines = 1)
    }
}

/** Drill-down path in Research and Strategy (`05 §4`); the last crumb is the current page. */
@Composable
fun FotBreadcrumbs(crumbs: List<FotBreadcrumb>, onNavigate: (String) -> Unit, modifier: Modifier = Modifier) {
    if (crumbs.isEmpty()) return
    val t = FotTheme.tokens
    Row(
        modifier.fillMaxWidth().padding(horizontal = t.space.space3).heightIn(min = t.layout.shellStatusBarHeight)
            .semantics { contentDescription = "Breadcrumbs: " + crumbs.joinToString(" › ") { it.label } }
            .testTag("fot_breadcrumbs"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space.space2),
    ) {
        crumbs.forEachIndexed { i, c ->
            if (i > 0) FotText("›", style = t.type.caption, color = t.colors.textMuted)
            val route = c.route
            if (route != null) {
                FotText(c.label, style = t.type.caption, color = t.colors.accent, maxLines = 1,
                    modifier = Modifier.clickable(role = Role.Button) { onNavigate(route) }.testTag("fot_breadcrumb_$i"))
            } else {
                FotText(c.label, style = t.type.caption, color = t.colors.textPrimary, maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false).testTag("fot_breadcrumb_$i"))
            }
        }
    }
}
