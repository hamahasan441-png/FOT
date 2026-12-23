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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Storage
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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.FotSigilIcon
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.fx.rememberFxLoop
import com.fot.core.designsystem.fx.rememberFxOnce

/*
 * V5 N02 app shell: global top bar, grouped primary navigation, global status bar and breadcrumbs.
 * One provenance badge per route lives in [FotTopBar]; screens show provenance only where it
 * differs from the global state (`05 §1`, `06 §6`).
 */

/** The sign of a main screen. It draws itself when the screen is opened. */
val FotNavGroup.sigil: FotSigil
    get() = when (this) {
        FotNavGroup.CHART -> FotSigil.READ
        FotNavGroup.MASTER_AI -> FotSigil.THINK
        FotNavGroup.RESEARCH -> FotSigil.RESEARCH
        FotNavGroup.MEMORY -> FotSigil.KNOWLEDGE
    }

val FotNavGroup.icon: ImageVector
    get() = when (this) {
        FotNavGroup.CHART -> Icons.Filled.ShowChart
        FotNavGroup.MASTER_AI -> Icons.Filled.Psychology
        FotNavGroup.RESEARCH -> Icons.Filled.Science
        FotNavGroup.MEMORY -> Icons.Filled.Storage
    }

/**
 * Global top bar (prompt §6.1). Always shows the instrument line, the one provenance badge, the
 * Risk Engine state, the search entry and the button of the Settings panel.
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
    onSettings: (() -> Unit)? = null,
    // V5 N05: the active group's layout menu, shown before search (one icon; no extra chrome row).
    layoutMenu: (@Composable () -> Unit)? = null,
    /** Master AI works on a task. A light runs on the edge of the bar in every screen. */
    working: Boolean = false,
) {
    val t = FotTheme.tokens
    val flows = rememberFxLoop(working, t.fx.time.sweepMs)
    Surface(modifier = modifier.fillMaxWidth().fotBar(lineAtBottom = true, flows = if (working && fxMoves()) flows else null), color = Color.Transparent, contentColor = t.colors.textPrimary) {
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
                if (onSettings != null) {
                    FotIconButton(Icons.Filled.Settings, "Settings", onSettings, tint = t.colors.textSecondary, testTag = "fot_top_bar_settings")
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
) {
    val t = FotTheme.tokens
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = if (compact) t.layout.shellStatusBarCompactHeight else t.layout.shellStatusBarHeight)
            .background(if (t.fx.lit) t.fx.glassBottom else t.colors.surfaceRaised)
            .padding(horizontal = t.space.space3)
            .testTag("fot_global_status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space.space3),
    ) {
        FotText(riskText, color = riskTone.color(), style = t.type.numericDense, maxLines = 1,
            modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Open Risk Management") { onRisk() }.testTag("fot_global_status_risk"))
        FotText(dataText, color = dataTone.color(), style = t.type.numericDense, maxLines = 1,
            modifier = Modifier.weight(1f).testTag("fot_global_status_data"))
        if (!compact) {
            FotText(paperText, color = t.colors.textSecondary, style = t.type.numericDense, maxLines = 1, modifier = Modifier.testTag("fot_global_status_paper"))
            FotText(jobsText, color = t.colors.textSecondary, style = t.type.numericDense, maxLines = 1, modifier = Modifier.testTag("fot_global_status_jobs"))
        }
    }
}

/** Phone primary navigation: the four main screens. */
@Composable
fun FotGroupBottomBar(
    items: List<FotNavGroup>,
    selected: FotNavGroup?,
    onSelect: (FotNavGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = FotTheme.tokens
    Surface(modifier = modifier.fillMaxWidth().fotBar(lineAtBottom = false).testTag("fot_bottom_bar"), color = Color.Transparent, contentColor = t.colors.textPrimary) {
        Column {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().navLight(items.indexOf(selected), items.size).heightIn(min = t.layout.shellBottomBarHeight),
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
            }
        }
    }
}

/** Medium and wider primary navigation: the four main screens, then the search entry. */
@Composable
fun FotGroupNavRail(
    items: List<FotNavGroup>,
    selected: FotNavGroup?,
    onSelect: (FotNavGroup) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = FotTheme.tokens
    Surface(modifier = modifier.width(t.layout.navRailWidth).fillMaxHeight().fotGlass(0.dp).testTag("fot_nav_rail"), color = Color.Transparent, contentColor = t.colors.textPrimary) {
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

/** The light under the open screen. It glides to the next one. */
@Composable
private fun Modifier.navLight(at: Int, of: Int): Modifier {
    val t = FotTheme.tokens
    val fx = t.fx
    if (!fx.lit || at < 0) return this
    val place = animateFloatAsState(at.toFloat(), if (fxMoves()) spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow) else snap(), label = "nav")
    return drawBehind {
        val step = size.width / of
        val x = step * (place.value + 0.5f)
        val reach = fx.size.navLight.toPx() * 1.6f
        drawCircle(Brush.radialGradient(listOf(fx.gold.copy(alpha = 0.30f), fx.violet.copy(alpha = 0.12f), fx.violet.copy(alpha = 0f)), Offset(x, 0f), reach * 1.3f), reach * 1.3f, Offset(x, 0f))
        val line = fx.size.beam.toPx()
        drawRect(Brush.horizontalGradient(listOf(fx.gold.copy(alpha = 0f), fx.goldBright, fx.gold.copy(alpha = 0f)), x - reach, x + reach), Offset(x - reach, 0f), Size(2f * reach, line))
    }
}

@Composable
private fun NavGroupItem(item: FotNavGroup, isSelected: Boolean, onSelect: (FotNavGroup) -> Unit, modifier: Modifier) {
    val t = FotTheme.tokens
    val tint = if (isSelected) t.colors.accent else t.colors.textSecondary
    val run = rememberFxOnce(isSelected, t.fx.time.revealMs)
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
        FotSigilIcon(item.sigil, tint, Modifier.padding(vertical = t.space.space1), size = t.fx.size.sigil, glow = if (isSelected) 1f else 0f, run = if (isSelected) run else null)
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
