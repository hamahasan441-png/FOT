package com.fot.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fot.app.command.CommandCenter
import com.fot.app.command.CommandKeys
import com.fot.app.command.CommandPaletteHost
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotToastHost
import com.fot.core.designsystem.components.FotToastQueue
import com.fot.core.designsystem.components.FotTone
import com.fot.core.model.FotDestinations
import com.fot.core.model.RouteResolution
import com.fot.core.model.layout.LayoutStore
import com.fot.core.model.command.FotCommand
import com.fot.core.model.command.FotCommandAction
import com.fot.core.model.command.FotCommandCatalog
import com.fot.core.database.preferences.WorkspaceLayoutPreference
import com.fot.app.shell.ShellPresentation
import com.fot.app.shell.ShellStatusSource
import com.fot.core.designsystem.components.FotBreadcrumbs
import com.fot.core.designsystem.components.FotGlobalStatusBar
import com.fot.core.designsystem.components.FotGroupBottomBar
import com.fot.core.designsystem.components.FotGroupNavRail
import com.fot.core.designsystem.components.FotTopBar
import com.fot.core.model.shell.FotNavGroup
import com.fot.core.model.shell.FotNavGroups
import com.fot.core.model.shell.ShellStatusText
import com.fot.core.designsystem.components.FotScreenScaffold
import com.fot.core.designsystem.components.FotTopDestination
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotScreen
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.UnifiedTerminalScreen
import com.fot.feature.autonomous.UnifiedTerminalWorkspace
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.dashboard.DashboardScreen
import com.fot.feature.intelligence.AiIntelligenceScreen
import com.fot.feature.intelligence.DecisionReplayScreen
import com.fot.feature.intelligence.LearningMemoryScreen
import com.fot.feature.intelligence.RiskDashboardScreen
import com.fot.feature.intelligence.SignalCenterScreen
import com.fot.feature.intelligence.SignalDetailScreen
import com.fot.feature.intelligence.StrategyDetailScreen
import com.fot.feature.intelligence.StrategyIntelligenceScreen
import com.fot.feature.research.BacktestingWorkspaceScreen
import com.fot.feature.research.PerformanceAnalyticsScreen
import com.fot.feature.research.QuantResearchScreen
import com.fot.feature.settings.AiProviderManagementScreen
import com.fot.feature.settings.BrokerConnectionsScreen
import com.fot.feature.settings.DataBackupAuditScreen
import com.fot.feature.settings.DataProviderManagementScreen
import com.fot.feature.settings.MoreScreen
import com.fot.feature.settings.NotificationsAlertsScreen
import com.fot.feature.settings.SettingsScreen
import com.fot.feature.virtual.TradeHistoryScreen
import com.fot.feature.virtual.VirtualOrderDetailScreen
import com.fot.feature.virtual.VirtualPositionManagementScreen
import com.fot.feature.virtual.VirtualTradingScreen
import com.fot.feature.workspace.terminal.ChartTemplatesScreen
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.StrategyBuilderScreen
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File

private const val TERMINAL_ROUTE = "terminal"

/** V5 N05: routes that only redirect to the terminal; they are never recorded as the last route. */
private val REDIRECT_ROUTES = setOf("terminal/{workspace}", "institutional-terminal", "workspace", "chart", "market-watch")

/** V5 N05: fills a route template's `{name}` placeholders from the back-stack entry's arguments. */
internal fun concreteRoute(template: String?, args: android.os.Bundle?): String? {
    if (template == null || '{' !in template) return template
    var missing = false
    val filled = Regex("\\{([^}]+)\\}").replace(template) { m -> args?.getString(m.groupValues[1]) ?: run { missing = true; "" } }
    return if (missing) null else filled
}

/**
 * V5 N05: a saved route is restored only when the catalog knows it (a destination, an alias the
 * graph serves, or the More hub) and it is not a terminal redirect. Anything else, including an
 * unknown route from an older or newer build, opens the terminal as before.
 */
internal fun isRestorableRoute(route: String?): Boolean {
    if (route == null || route == TERMINAL_ROUTE || '{' in route || route in REDIRECT_ROUTES) return false
    if (route.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX)) return false
    return when (FotDestinations.resolveRoute(route)) {
        is RouteResolution.Resolved, is RouteResolution.Hub -> true
        else -> false
    }
}

/**
 * Root FOT shell: theme, responsive navigation (bottom bar on compact width, 72dp rail on
 * medium/expanded), and all 25 canonical screens plus the More hub. Device priority (D13-13)
 * remains UNDECIDED: AUTO follows the window size, while Settings may override for review.
 */
@Composable
fun FotApp(
    uiState: FotUiState,
    onAppearanceChange: (FotAppearance) -> Unit = {},
    onReduceMotionChange: (Boolean) -> Unit = {},
    onWorkspaceLayoutChange: (String) -> Unit = {},
    onDefaultInstrumentChange: (Instrument) -> Unit = {},
    onDefaultTimeframeChange: (Timeframe) -> Unit = {},
    navController: NavHostController = rememberNavController(),
) {
    val appearance = if (uiState.preferences.appearance == FotAppearance.HIGH_CONTRAST.name) {
        FotAppearance.HIGH_CONTRAST
    } else {
        FotAppearance.OBSIDIAN_DARK
    }
    FotTheme(appearance = appearance) {
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        // V5 N05: the route with its arguments filled in (`signals/SIG-1`, not `signals/{signalId}`).
        val concreteRoute = backStackEntry?.let { entry -> concreteRoute(entry.destination.route, entry.arguments) }
        val prefs = uiState.preferences

        var instrumentSymbol by rememberSaveable { mutableStateOf(prefs.defaultInstrumentId) }
        var timeframeLabel by rememberSaveable { mutableStateOf(prefs.defaultTimeframe) }
        LaunchedEffect(prefs.defaultInstrumentId) { instrumentSymbol = prefs.defaultInstrumentId }
        LaunchedEffect(prefs.defaultTimeframe) { timeframeLabel = prefs.defaultTimeframe }

        val instrument = SyntheticFixtures.instruments.firstOrNull { it.symbol == instrumentSymbol } ?: SyntheticFixtures.defaultInstrument
        val timeframe = Timeframe.entries.firstOrNull { it.label == timeframeLabel } ?: Timeframe.H1
        val appContext = LocalContext.current.applicationContext
        // V5 N05: the one layout store (files/fot/layout/layout_store.json), shared by the shell and both terminals.
        val layoutStore = remember { LayoutStore.shared(LayoutStore.fileIn(File(appContext.filesDir, "fot"))) }
        // P2.1 chart-first controller: templates and drawings persist under files/fot/; the session in the layout store.
        val terminalController = remember {
            TerminalController(
                filesDir = File(appContext.filesDir, "fot"),
                layoutStore = layoutStore,
                initialInstrument = SyntheticFixtures.instruments.firstOrNull { it.id.value == prefs.defaultInstrumentId } ?: SyntheticFixtures.defaultInstrument,
                initialTimeframe = Timeframe.entries.firstOrNull { it.label == prefs.defaultTimeframe } ?: Timeframe.H1,
            )
        }

        // P2.2 Quant OS controller: autonomous stores persist under files/fot/p2.2/.
        val autonomousController = remember {
            AutonomousController(filesDir = File(appContext.filesDir, "fot"), terminal = terminalController)
        }
        // P2.3.1 institutional terminal preferences persist in their own p2_3_1 file.
        val institutionalController = remember {
            InstitutionalTerminalController(filesDir = File(appContext.filesDir, "fot"), terminal = terminalController, layoutStore = layoutStore)
        }

        // V5 N04: command palette, shortcuts sheet and recents (bounded to 20, files/fot/command_recents.txt).
        val commandCenter = remember { CommandCenter(File(appContext.filesDir, "fot/command_recents.txt")) }
        val toasts = remember { FotToastQueue() }
        LiveFeedEffect(autonomousController.live, terminalController)
        val symbols = terminalController.instruments.map { it.symbol }
        val commands = remember(symbols) {
            FotCommandCatalog.build(
                instruments = symbols,
                timeframes = Timeframe.entries.map { it.label },
                chartLayers = ChartLayers.all.map { FotCommandCatalog.LayerRef(it.id, it.label) },
            )
        }
        val rootFocus = remember { FocusRequester() }
        // V5 N02: one read-only status for the global top bar and status bar.
        val shellStatus = remember { ShellStatusSource(terminalController, autonomousController) }

        // V5 D05: window size classes and Reduce Motion are provided once, at the root.
        FotWindowClassProvider(
            reduceMotionPreference = prefs.reduceMotion,
            widthOverride = when (prefs.workspaceLayout) {
                WorkspaceLayoutPreference.COMPACT -> FotWidthClass.COMPACT
                WorkspaceLayoutPreference.EXPANDED -> FotWidthClass.EXPANDED
                WorkspaceLayoutPreference.AUTO -> null
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(FotTheme.tokens.colors.canvas)
                    // V5 N04: Ctrl/⌘+K from any focus (preview pass); "?" only when no text field takes it (bubbling pass).
                    .onPreviewKeyEvent { ev -> if (CommandKeys.isPaletteKey(ev)) { commandCenter.togglePalette(); true } else false }
                    .onKeyEvent { ev -> if (CommandKeys.isShortcutsKey(ev)) { commandCenter.openShortcuts(); true } else false }
                    .focusRequester(rootFocus)
                    .focusable()
                    .testTag("fot_root"),
            ) {
                // V5 D05: one window class from window metrics (the D13-13 override applies to the width class).
                val windowClass = currentFotWindowClass()
                val showRail = !windowClass.isCompact
                // V5 N02: one primary navigation on every route, by group (05 §1, V5-DEC-02).
                val selectedGroup = FotNavGroups.selectedFor(currentRoute, compact = !showRail)

                val navigateTop: (FotTopDestination) -> Unit = { destination ->
                    if (destination == FotTopDestination.WORKSPACE) {
                        terminalController.setMode(ChartMode.WORKSPACE)
                        // Pop back to the existing terminal entry. Navigating to the same route with
                        // restoreState=true can restore the saved More stack instead of the chart.
                        if (navController.currentDestination?.route != TERMINAL_ROUTE &&
                            !navController.popBackStack(TERMINAL_ROUTE, inclusive = false)
                        ) {
                            navController.navigate(TERMINAL_ROUTE) { launchSingleTop = true }
                        }
                    } else if (destination.route == "more") {
                        // More is a catalogue hub: always land on the hub itself, clearing pushed detail routes.
                        navController.navigate("more") {
                            popUpTo(TERMINAL_ROUTE) { inclusive = false }
                            launchSingleTop = true
                        }
                    } else {
                        navController.navigate(destination.route) {
                            popUpTo(TERMINAL_ROUTE) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }
                val back: () -> Unit = { navController.popBackStack() }
                val navigateGroup: (FotNavGroup) -> Unit = { group ->
                    when (group) {
                        FotNavGroup.TRADE -> navigateTop(FotTopDestination.WORKSPACE)
                        FotNavGroup.MORE -> navigateTop(FotTopDestination.MORE)
                        else -> navController.navigate(group.landingRoute) {
                            popUpTo(TERMINAL_ROUTE) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }
                val openRoute: (String) -> Unit = { route -> navController.navigate(route) { launchSingleTop = true } }
                // V5 N03: legacy terminal routes and `terminal/<workspace>` select a unified workspace, then land on
                // the one terminal route (reusing its back-stack entry, like the Trade group does).
                val goTerminal: () -> Unit = {
                    if (!navController.popBackStack(TERMINAL_ROUTE, inclusive = false)) {
                        navController.navigate(TERMINAL_ROUTE) { launchSingleTop = true }
                    }
                }
                val terminalRedirect: @Composable (() -> Unit) -> Unit = { select ->
                    LaunchedEffect(Unit) {
                        select()
                        goTerminal()
                    }
                }

                // V5 N05: one layout menu state for the top-bar icon (Medium+), the palette command (every width)
                // and the prompts drawn at the root.
                val layoutMenuState = remember { LayoutMenuState() }
                val layoutContext = FotNavGroups.groupFor(currentRoute)?.takeIf { it != FotNavGroup.MORE }?.let { group ->
                    LayoutMenuContext(
                        store = layoutStore,
                        group = group,
                        currentRoute = concreteRoute,
                        onNavigate = { route -> if (route == TERMINAL_ROUTE) goTerminal() else openRoute(route) },
                        onMessage = { text, tone -> toasts.show(text, tone) },
                    )
                }

                // V5 N04: typed command execution. Routes come from the catalog, never from typed text.
                // Returns null on success or the reason it failed (the palette then stays open).
                fun executeCommand(command: FotCommand): String? = when (val action = command.action) {
                    is FotCommandAction.Navigate -> {
                        val destination = FotDestinations.byId(action.destinationId)
                        val route = destination?.route
                        when {
                            destination == null || route == null || '{' in route -> "${command.title}: no route yet"
                            route == TERMINAL_ROUTE -> {
                                institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.ADVANCED_CHART)
                                navigateTop(FotTopDestination.WORKSPACE)
                                null
                            }
                            else -> { navController.navigate(route) { launchSingleTop = true }; null }
                        }
                    }
                    is FotCommandAction.SetInstrument -> {
                        val target = terminalController.instruments.firstOrNull { it.symbol == action.symbol }
                        if (target == null) {
                            "Unknown instrument ${action.symbol}"
                        } else {
                            instrumentSymbol = target.symbol
                            terminalController.updateActivePane(instrumentId = target.id.value)
                            null
                        }
                    }
                    is FotCommandAction.SetTimeframe -> {
                        if (Timeframe.entries.none { it.label == action.label }) {
                            "Unknown timeframe ${action.label}"
                        } else {
                            timeframeLabel = action.label
                            terminalController.updateActivePane(timeframeLabel = action.label)
                            null
                        }
                    }
                    is FotCommandAction.ToggleChartLayer -> { terminalController.toggleLayer(action.layerId); null }
                    FotCommandAction.RunBacktest -> {
                        terminalController.runBacktest()
                        terminalController.strategyError ?: run {
                            navigateTop(FotTopDestination.WORKSPACE)
                            toasts.show("Simulated backtest finished on the current chart (research only).", FotTone.INFO)
                            null
                        }
                    }
                    is FotCommandAction.OpenRunCard -> {
                        if (autonomousController.openRunCard(action.runId)) {
                            navController.navigate("quant-os") { launchSingleTop = true }
                            null
                        } else {
                            "No stored Run Card with ID ${action.runId}"
                        }
                    }
                    FotCommandAction.OpenSettings -> { navController.navigate("settings") { launchSingleTop = true }; null }
                    FotCommandAction.ShowShortcuts -> { commandCenter.openShortcuts(); null }
                    FotCommandAction.OpenLayouts -> if (layoutContext == null) "This page has no layouts" else { layoutMenuState.open = true; null }
                }

                Column(modifier = Modifier.fillMaxSize()) {
                ShellTopBar(
                    source = shellStatus,
                    compact = !showRail,
                    onRisk = { openRoute("risk") },
                    onSearch = commandCenter::openPalette,
                    onNotifications = { openRoute("alerts") },
                    onSettings = { openRoute("settings") },
                    // V5 N05: the layout menu of the group on screen (none for More and unknown routes). Medium+ only:
                    // the Compact top bar has no room for another icon (N02 chrome budget), so Compact opens it from the palette.
                    layoutMenu = if (showRail) layoutContext?.let { ctx -> { LayoutMenu(layoutMenuState, ctx, showTrigger = true) } } else null,
                )
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (showRail) {
                        FotGroupNavRail(items = FotNavGroups.rail, selected = selectedGroup, onSelect = navigateGroup, onSearch = commandCenter::openPalette)
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        FotBreadcrumbs(FotNavGroups.breadcrumbs(currentRoute), onNavigate = openRoute)
                        Box(modifier = Modifier.weight(1f).fillMaxWidth().testTag("fot_shell_content")) {
                            // V5 N05: Compact anchors the palette-opened layout menu at the content's top end.
                            if (!showRail && layoutContext != null) {
                                Box(Modifier.align(Alignment.TopEnd)) { LayoutMenu(layoutMenuState, layoutContext, showTrigger = false) }
                            }
                            NavHost(navController = navController, startDestination = TERMINAL_ROUTE, modifier = Modifier.fillMaxSize()) {
                                // V5 N03: the one Unified Terminal route. Advanced Chart is the shell B chart terminal.
                                composable(TERMINAL_ROUTE) {
                                    UnifiedTerminalScreen(
                                        controller = institutionalController,
                                        autonomousController = autonomousController,
                                        advancedChart = { selector ->
                                            ChartTerminalScreen(
                                                controller = terminalController,
                                                onOpenTemplates = { navController.navigate("chart-templates") },
                                                onOpenStrategyBuilder = { navController.navigate("strategy-builder") },
                                                onOpenQuantOs = { navController.navigate("quant-os") },
                                                onOpenInstitutionalTerminal = { institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.TRADING_FOCUS) },
                                                onOpenCanonical = { key ->
                                                    when (key) {
                                                        "positions" -> {
                                                            val positionId = SyntheticFixtures.virtualPositions().firstOrNull()?.id ?: return@ChartTerminalScreen
                                                            navController.navigate("virtual/positions/$positionId")
                                                        }
                                                        "risk" -> navController.navigate("risk")
                                                        else -> Unit
                                                    }
                                                },
                                                workspaceSelector = selector,
                                            )
                                        },
                                    )
                                }
                                composable("terminal/{workspace}") { entry ->
                                    val tag = entry.arguments?.getString("workspace")
                                    terminalRedirect {
                                        val ws = UnifiedTerminalWorkspace.byTag(tag)
                                        if (ws != null) institutionalController.selectUnifiedWorkspace(ws)
                                        else toasts.show("Unknown terminal workspace; opened the terminal.", FotTone.WARNING)
                                    }
                                }
                                composable("chart-templates") {
                                    ChartTemplatesScreen(controller = terminalController, onBack = back)
                                }
                                composable("strategy-builder") {
                                    StrategyBuilderScreen(controller = terminalController, onBack = back)
                                }
                                composable("quant-os") {
                                    QuantOsScreen(
                                        controller = autonomousController,
                                        onBack = back,
                                        onOpenTemplates = { navController.navigate("chart-templates") },
                                        onOpenStrategyBuilder = { navController.navigate("strategy-builder") },
                                        onOpenInstitutionalTerminal = { navController.navigate("institutional-terminal") },
                                        shellHosted = true,
                                    )
                                }
                                // V5 N03: legacy alias of Trading Focus; keeps the last institutional workspace if one is active.
                                composable("institutional-terminal") {
                                    terminalRedirect {
                                        if (institutionalController.unifiedWorkspace.institutional == null) {
                                            institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.forInstitutional(institutionalController.workspace))
                                        }
                                    }
                                }
                                // V5 N03: `quant-os/<section>` opens that Quant OS section (resolves to its group destination).
                                composable("quant-os/{section}") { entry ->
                                    val section = QuantDestination.entries.firstOrNull { it.tag == entry.arguments?.getString("section") }
                                    LaunchedEffect(section) { section?.let(autonomousController::selectDestination) }
                                    QuantOsScreen(
                                        controller = autonomousController,
                                        onBack = back,
                                        onOpenTemplates = { navController.navigate("chart-templates") },
                                        onOpenStrategyBuilder = { navController.navigate("strategy-builder") },
                                        onOpenInstitutionalTerminal = { navController.navigate("institutional-terminal") },
                                        shellHosted = true,
                                    )
                                }
                                composable("dashboard") {
                                    DashboardScreen(
                                        onOpenWorkspace = { selected ->
                                            instrumentSymbol = selected.symbol
                                            terminalController.updateActivePane(instrumentId = selected.symbol)
                                            terminalController.setMode(ChartMode.WORKSPACE)
                                            navController.navigate(TERMINAL_ROUTE) { launchSingleTop = true }
                                        },
                                        onOpenMarketWatch = { navController.navigate("market-watch") },
                                        onOpenSignals = { navigateTop(FotTopDestination.SIGNALS) },
                                        onOpenSignal = { id -> navController.navigate("signals/$id") },
                                        onOpenRisk = { navController.navigate("risk") },
                                        onOpenVirtual = { navigateTop(FotTopDestination.VIRTUAL) },
                                    )
                                }
                                // V5 N03: the P2 workspace and chart screens are retired; their routes open Advanced Chart.
                                composable("workspace") {
                                    terminalRedirect {
                                        institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.ADVANCED_CHART)
                                        terminalController.setMode(ChartMode.WORKSPACE)
                                    }
                                }
                                composable("chart") {
                                    terminalRedirect {
                                        institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.ADVANCED_CHART)
                                        terminalController.setMode(ChartMode.FOCUS)
                                    }
                                }
                                // V5 N03: Market Watch is the terminal watchlist panel.
                                composable("market-watch") {
                                    terminalRedirect {
                                        institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.ADVANCED_CHART)
                                        terminalController.openWatchlist()
                                    }
                                }
                                composable("signals") {
                                    SignalCenterScreen(
                                        onOpenSignal = { id -> navController.navigate("signals/$id") },
                                    )
                                }
                                composable("signals/{signalId}") { entry ->
                                    val signalId = entry.arguments?.getString("signalId") ?: "SIG-DEMO-001"
                                    val signal = runCatching { SyntheticFixtures.signal(signalId) }.getOrElse { SyntheticFixtures.signal("SIG-DEMO-001") }
                                    SignalDetailScreen(
                                        signal = signal,
                                        onBack = back,
                                        onOpenWorkspace = { selected ->
                                            instrumentSymbol = selected.symbol
                                            terminalController.updateActivePane(instrumentId = selected.symbol)
                                            terminalController.setMode(ChartMode.WORKSPACE)
                                            navController.navigate(TERMINAL_ROUTE) { launchSingleTop = true }
                                        },
                                        onOpenReplay = { navController.navigate("replay") },
                                    )
                                }
                                composable("intelligence") {
                                    AiIntelligenceScreen(
                                        instrument = instrument,
                                        onBack = back,
                                        onOpenReplay = { navController.navigate("replay") },
                                    )
                                }
                                composable("strategies") {
                                    StrategyIntelligenceScreen(
                                        onBack = back,
                                        onOpenStrategy = { id -> navController.navigate("strategies/$id") },
                                    )
                                }
                                composable("strategies/{strategyId}") { entry ->
                                    val strategyId = entry.arguments?.getString("strategyId")
                                    val strategy = SyntheticFixtures.strategies().firstOrNull { it.id == strategyId } ?: SyntheticFixtures.strategies().first()
                                    StrategyDetailScreen(strategy = strategy, onBack = back)
                                }
                                composable("research") {
                                    QuantResearchScreen(
                                        onBack = if (showRail) null else back,
                                        onOpenBacktesting = { navController.navigate("backtesting") },
                                    )
                                }
                                composable("backtesting") {
                                    BacktestingWorkspaceScreen(onBack = back)
                                }
                                composable("virtual") {
                                    VirtualTradingScreen(
                                        onOpenOrder = { id -> navController.navigate("virtual/orders/$id") },
                                        onOpenPosition = { id -> navController.navigate("virtual/positions/$id") },
                                    )
                                }
                                composable("virtual/orders/{orderId}") { entry ->
                                    val orderId = entry.arguments?.getString("orderId")
                                    val order = SyntheticFixtures.virtualOrders().firstOrNull { it.id == orderId } ?: SyntheticFixtures.virtualOrders().first()
                                    VirtualOrderDetailScreen(order = order, onBack = back)
                                }
                                composable("virtual/positions/{positionId}") { entry ->
                                    val positionId = entry.arguments?.getString("positionId")
                                    val position = SyntheticFixtures.virtualPositions().firstOrNull { it.id == positionId } ?: SyntheticFixtures.virtualPositions().first()
                                    VirtualPositionManagementScreen(position = position, onBack = back)
                                }
                                composable("virtual/history") {
                                    TradeHistoryScreen(onBack = back)
                                }
                                composable("performance") {
                                    PerformanceAnalyticsScreen(onBack = back, onOpenBacktesting = { navController.navigate("backtesting") })
                                }
                                composable("risk") {
                                    RiskDashboardScreen(onBack = if (showRail) null else back)
                                }
                                composable("brokers") { BrokerConnectionsScreen(onBack = back) }
                                composable("ai-providers") { AiProviderManagementScreen(onBack = back) }
                                composable("data-providers") { DataProviderManagementScreen(onBack = back) }
                                composable("learning") { LearningMemoryScreen(onBack = back) }
                                composable("replay") { DecisionReplayScreen(onBack = back) }
                                composable("alerts") { NotificationsAlertsScreen(onBack = back) }
                                composable("settings") {
                                    SettingsScreen(
                                        appearance = appearance,
                                        onAppearanceChange = onAppearanceChange,
                                        reduceMotion = prefs.reduceMotion,
                                        onReduceMotionChange = onReduceMotionChange,
                                        workspaceLayout = prefs.workspaceLayout.name,
                                        onWorkspaceLayoutChange = onWorkspaceLayoutChange,
                                        defaultInstrument = SyntheticFixtures.instruments.firstOrNull { it.symbol == prefs.defaultInstrumentId } ?: SyntheticFixtures.defaultInstrument,
                                        onDefaultInstrumentChange = onDefaultInstrumentChange,
                                        defaultTimeframe = Timeframe.entries.firstOrNull { it.label == prefs.defaultTimeframe } ?: Timeframe.H1,
                                        onDefaultTimeframeChange = onDefaultTimeframeChange,
                                        onBack = back,
                                        onOpenAlerts = { navController.navigate("alerts") },
                                        onOpenBackupAudit = { navController.navigate("backup-audit") },
                                    )
                                }
                                composable("backup-audit") { DataBackupAuditScreen(onBack = back) }
                                composable("more") {
                                    FotScreenScaffold(
                                        title = "More",
                                        subtitle = "All 25 canonical screens · Phase 2 demo build",
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(1f)
                                                .verticalScroll(rememberScrollState())
                                                .testTag("more_list")
                                                .padding(horizontal = FotSpacing.md)
                                                .padding(bottom = FotSpacing.lg),
                                        ) {
                                            // V5 N04: touch entry to the command palette (the rail has its own on Medium+).
                                            FotButton(
                                                text = "Search commands and workspaces",
                                                onClick = commandCenter::openPalette,
                                                variant = FotButtonVariant.SECONDARY,
                                                testTag = "more_search_commands",
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            MoreScreen(
                                                currentRoute = currentRoute,
                                                onNavigate = { screen ->
                                                    val target = when (screen) {
                                                        FotScreen.SIGNAL_DETAIL -> "signals/SIG-DEMO-001"
                                                        FotScreen.STRATEGY_DETAIL -> "strategies/${SyntheticFixtures.strategies().first().id}"
                                                        FotScreen.VIRTUAL_ORDER -> "virtual/orders/${SyntheticFixtures.virtualOrders().first().id}"
                                                        FotScreen.VIRTUAL_POSITION -> "virtual/positions/${SyntheticFixtures.virtualPositions().first().id}"
                                                        else -> screen.route
                                                    }
                                                    navController.navigate(target)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // V5 N05: restore the last route once per launch (after the graph is set), then record each route.
                var layoutRestored by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    if (!layoutRestored) {
                        layoutRestored = true
                        val last = layoutStore.session().route
                        if (isRestorableRoute(last) && navController.currentDestination?.route == TERMINAL_ROUTE) {
                            // A catalog route the graph does not serve stays on the terminal instead of failing.
                            runCatching {
                                navController.navigate(last!!) {
                                    popUpTo(TERMINAL_ROUTE) { inclusive = false }
                                    launchSingleTop = true
                                }
                            }
                        }
                    }
                }
                LaunchedEffect(concreteRoute, layoutRestored) {
                    if (layoutRestored && concreteRoute != null && currentRoute !in REDIRECT_ROUTES) {
                        layoutStore.updateSession(concreteRoute, FotNavGroups.groupFor(concreteRoute)?.name)
                    }
                }
                layoutStore.notice?.let { notice ->
                    LaunchedEffect(notice) {
                        toasts.show(notice, FotTone.WARNING)
                        layoutStore.dismissNotice()
                    }
                }
                ShellStatusBar(source = shellStatus, compact = !showRail, onRisk = { openRoute("risk") })
                if (!showRail) {
                    ShellBottomBar(source = shellStatus, selected = selectedGroup, onSelect = navigateGroup)
                }
                }
                CommandPaletteHost(
                    center = commandCenter,
                    commands = commands,
                    execute = ::executeCommand,
                    onFailure = { reason -> toasts.show(reason, FotTone.WARNING) },
                )
                LayoutPrompts(layoutMenuState, layoutContext)
                FotToastHost(toasts, Modifier.align(Alignment.BottomCenter))
                LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }
            }
        }
    }
}

// ------------------------------------------------------------------ V5 N02 shell bars
// Each bar reads the status itself, so a status change recomposes only the bar (prompt §11).

@Composable
private fun ShellTopBar(
    source: ShellStatusSource,
    compact: Boolean,
    onRisk: () -> Unit,
    onSearch: () -> Unit,
    onNotifications: () -> Unit,
    onSettings: () -> Unit,
    layoutMenu: (@Composable () -> Unit)? = null,
) {
    val status = source.status.value
    FotTopBar(
        // Compact shows the symbol only; the timeframe stays on the chart and in the palette.
        instrumentLabel = if (compact) status.instrument ?: "No instrument" else ShellStatusText.instrument(status),
        provenance = ShellPresentation.provenance(status.provenance),
        risk = ShellPresentation.risk(status.riskState),
        onRisk = onRisk,
        onSearch = onSearch,
        compact = compact,
        notificationCount = ShellStatusText.count(status.notifications),
        onNotifications = onNotifications,
        onSettings = onSettings,
        layoutMenu = layoutMenu,
    )
}

@Composable
private fun ShellStatusBar(source: ShellStatusSource, compact: Boolean, onRisk: () -> Unit) {
    val status = source.status.value
    FotGlobalStatusBar(
        dataText = ShellStatusText.data(status),
        dataTone = ShellPresentation.dataTone(status),
        riskText = ShellStatusText.risk(status),
        riskTone = ShellPresentation.risk(status.riskState).tone,
        paperText = ShellStatusText.paper(status),
        jobsText = ShellStatusText.jobs(status),
        onRisk = onRisk,
        compact = compact,
    )
}

@Composable
private fun ShellBottomBar(source: ShellStatusSource, selected: FotNavGroup?, onSelect: (FotNavGroup) -> Unit) {
    val status = source.status.value
    FotGroupBottomBar(items = FotNavGroups.bottom, selected = selected, onSelect = onSelect, moreCount = ShellStatusText.count(status.notifications))
}
