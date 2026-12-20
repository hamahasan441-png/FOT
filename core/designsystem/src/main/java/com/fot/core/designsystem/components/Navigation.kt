package com.fot.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShowChart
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme

/**
 * Primary navigation destinations. Routes match FotScreen.route for root screens.
 * V5 N01: a legacy view; [destination] resolves each route through the catalog (tested).
 */
@Deprecated("V5 N01: navigation entries come from FotDestinations; N02 replaces this enum.")
enum class FotTopDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    DASHBOARD("dashboard", "Dashboard", Icons.Filled.Dashboard),
    WORKSPACE("workspace", "Workspace", Icons.Filled.ShowChart),
    SIGNALS("signals", "Signals", Icons.Filled.Notifications),
    VIRTUAL("virtual", "Virtual", Icons.Filled.AccountBalance),
    MORE("more", "More", Icons.Filled.MoreVert),
    RISK("risk", "Risk", Icons.Filled.Shield),
    RESEARCH("research", "Research", Icons.Filled.Science),
    ;

    /** V5 N01: how this entry's route resolves in the destination catalog (More is a hub). */
    val destination: com.fot.core.model.RouteResolution get() = com.fot.core.model.FotDestinations.resolveRoute(route)
}

/**
 * Phone bottom navigation: Dashboard, Workspace, Signals, Virtual, More.
 * Icon + label always; selected state is announced.
 */
@Deprecated("V5 N02: the app shell uses FotGroupBottomBar (Shell.kt).")
@Composable
fun FotBottomBar(
    selectedRoute: String?,
    onNavigate: (FotTopDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FotTheme.tokens.colors
    val items = listOf(
        FotTopDestination.DASHBOARD,
        FotTopDestination.WORKSPACE,
        FotTopDestination.SIGNALS,
        FotTopDestination.VIRTUAL,
        FotTopDestination.MORE,
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val isSelected = selectedRoute == item.route
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .clickable(role = Role.Tab) { onNavigate(item) }
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                            contentDescription = "${item.label} tab${if (isSelected) ", selected" else ""}"
                        }
                        .testTag("bottom_nav_${item.route}")
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = if (isSelected) colors.accent else colors.textSecondary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) colors.accent else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Tablet/foldable navigation rail, 72dp wide with icon + label. Shows Risk and Research
 * when the width allows, matching D07 §7.2.
 */
@Deprecated("V5 N02: the app shell uses FotGroupNavRail (Shell.kt).")
@Composable
fun FotNavRail(
    selectedRoute: String?,
    onNavigate: (FotTopDestination) -> Unit,
    modifier: Modifier = Modifier,
    /** V5 N04: when set, a search item at the end of the rail opens the command palette. */
    onSearch: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    val items = listOf(
        FotTopDestination.DASHBOARD,
        FotTopDestination.WORKSPACE,
        FotTopDestination.SIGNALS,
        FotTopDestination.VIRTUAL,
        FotTopDestination.RESEARCH,
        FotTopDestination.RISK,
        FotTopDestination.MORE,
    )
    Surface(
        modifier = modifier.width(FotSpacing.navRailWidth),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEach { item ->
                val isSelected = selectedRoute == item.route
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Tab) { onNavigate(item) }
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                            contentDescription = "${item.label} tab${if (isSelected) ", selected" else ""}"
                        }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 40.dp, height = 26.dp)
                            .background(
                                if (isSelected) colors.accent.copy(alpha = 0.16f) else Color.Transparent,
                                RoundedCornerShape(percent = 50),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = if (isSelected) colors.accent else colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) colors.accent else colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            if (onSearch != null) {
                FotIconButton(
                    icon = Icons.Filled.Search,
                    contentDescription = "Search commands and workspaces (Ctrl+K)",
                    onClick = onSearch,
                    tint = colors.textSecondary,
                    testTag = "rail_search",
                )
            }
        }
    }
}

/** Screen header used by every screen: back action, title, subtitle and optional actions. */
@Composable
fun FotScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            FotIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
                testTag = "back_button",
            )
        } else {
            Spacer(Modifier.width(FotSpacing.xs))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actions != null) {
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        } else {
            Spacer(Modifier.width(FotSpacing.xs))
        }
    }
}

/**
 * Standard screen container: canvas background, header, an optional demo strip and scrollable
 * body padding. Detail screens pass [onBack]; top-level destinations leave it null.
 */
@Composable
fun FotScreenScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    showDemoStrip: Boolean = true,
    statusInset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .then(if (statusInset) Modifier.statusBarsPadding() else Modifier),
    ) {
        FotScreenHeader(title = title, subtitle = subtitle, onBack = onBack, actions = actions)
        if (showDemoStrip) {
            Box(modifier = Modifier.padding(horizontal = FotSpacing.md, vertical = 4.dp)) {
                FotDemoStrip()
            }
        }
        Spacer(Modifier.height(4.dp))
        content()
    }
}

/** Scrollable body column used inside FotScreenScaffold. */
@Composable
fun FotScrollBody(
    modifier: Modifier = Modifier,
    contentPadding: Int = 16,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(FotSpacing.sm),
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = contentPadding.dp, vertical = 4.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = verticalArrangement,
    ) {
        content()
    }
}
