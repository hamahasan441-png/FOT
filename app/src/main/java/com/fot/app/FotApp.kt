package com.fot.app

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.semantics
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
import com.fot.core.designsystem.components.FotToastHost
import com.fot.core.designsystem.components.FotToastQueue
import com.fot.core.designsystem.components.FotTone
import com.fot.core.model.FotDestinations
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
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.model.shell.ShellStatusText
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.feature.autonomous.AutopilotStrip
import com.fot.feature.autonomous.PhoneModelKeepsScreenOn
import com.fot.feature.autonomous.autopilotLine
import com.fot.feature.autonomous.directConnection
import com.fot.feature.autonomous.MasterAiContent
import com.fot.feature.autonomous.OmegaLabScreen
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.UnifiedTerminalScreen
import com.fot.feature.autonomous.UnifiedTerminalWorkspace
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.rememberVoiceCommand
import com.fot.feature.settings.PreferencesSections
import com.fot.feature.workspace.terminal.ChartTemplatesScreen
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.StrategyBuilderScreen
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.fot.core.designsystem.fx.AiMood
import com.fot.core.designsystem.fx.fotCanvas
import com.fot.core.designsystem.theme.FotSoftLanding
import com.fot.core.designsystem.theme.fotReducedMotion
import com.fot.feature.autonomous.FirstMarketScreen
import com.fot.feature.workspace.terminal.LiveResearchPulse
import com.fot.feature.workspace.terminal.LocalLiveResearch
import com.fot.feature.workspace.terminal.LocalOpenMasterAi
import com.fot.feature.workspace.terminal.LocalSpeakToMasterAi

private const val TERMINAL_ROUTE = "terminal"
private const val SETTINGS_ROUTE = "settings"

/** The graph serves every other catalog route by opening the screen of today. These have a page or a handler of their own. */
private val SERVED_ROUTES = setOf("chart-templates", "terminal/{workspace}", "quant-os", "workspace", "chart", "market-watch", "dashboard", "institutional-terminal")
private val ALIAS_ROUTES = FotDestinations.all.flatMap { it.legacyRoutes }.distinct().filter { it !in SERVED_ROUTES }

/** V5 N05: fills a route template's `{name}` placeholders from the back-stack entry's arguments. */
internal fun concreteRoute(template: String?, args: android.os.Bundle?): String? {
    if (template == null || '{' !in template) return template
    var missing = false
    val filled = Regex("\\{([^}]+)\\}").replace(template) { m -> args?.getString(m.groupValues[1]) ?: run { missing = true; "" } }
    return if (missing) null else filled
}

/**
 * The saved route to open at the next start, or null for the chart. An old route opens the screen that
 * shows it now. The settings are a panel and the Lab needs an open mission, so neither is restored.
 */
internal fun restorableRoute(route: String?): String? {
    if (route == null || '{' in route) return null
    val now = FotDestinations.currentRoute(route) ?: return null
    return now.takeIf { it != TERMINAL_ROUTE && it != SETTINGS_ROUTE && it != FotDestinations.LAB_ROUTE && !it.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX) }
}

/**
 * Root of the app: theme, the main screens Chart and Research, and the Settings panel and the Master AI sheet,
 * which open over the screen that is on. The bar is at the bottom on Compact and a rail on wider windows.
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
    /** A new phone asks which market the chart opens, instead of showing made-up prices. */
    askForMarket: Boolean = false,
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

        val appContext = LocalContext.current.applicationContext
        val controllers = remember {
            FotControllers.shared(
                appContext,
                instrument = SyntheticFixtures.instruments.firstOrNull { it.id.value == prefs.defaultInstrumentId } ?: SyntheticFixtures.defaultInstrument,
                timeframe = Timeframe.entries.firstOrNull { it.label == prefs.defaultTimeframe } ?: Timeframe.H1,
            )
        }
        // V5 N05: the one layout store (files/fot/layout/layout_store.json), shared by the shell and both terminals.
        val layoutStore = controllers.layoutStore
        val terminalController = controllers.terminal
        val autonomousController = controllers.autonomous
        val institutionalController = controllers.institutional
        // A mission that the owner did not stop goes on when the app opens again.
        LaunchedEffect(autonomousController) { autonomousController.resumeMissionLater(directConnection(appContext, autonomousController).mission) }
        // WorkManager may be deferred. While visible, also wake on the owner's chosen wall clock.
        val nextStart = autonomousController.missions.filter { it.queued }.mapNotNull { it.notBeforeMs }.minOrNull()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(autonomousController, lifecycle, nextStart, autonomousController.power.rules.queueHeld) {
            if (nextStart == null || autonomousController.power.rules.queueHeld) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val remaining = nextStart - System.currentTimeMillis()
                    if (remaining <= 0L) break
                    delay(minOf(remaining, 60_000L))
                }
                autonomousController.resumeMissionLater(directConnection(appContext, autonomousController).mission)
            }
        }
        LaunchedEffect(autonomousController) { autonomousController.researcher.appStarted(); autonomousController.alerts.appStarted() }

        // V5 N04: command palette, shortcuts sheet and recents (bounded to 20, files/fot/command_recents.txt).
        val commandCenter = remember { CommandCenter(File(appContext.filesDir, "fot/command_recents.txt")) }
        val toasts = remember { FotToastQueue() }
        LiveFeedEffect(autonomousController.live, terminalController)
        DeskEffect(autonomousController.desk)
        PhoneModelKeepsScreenOn()
        val symbols = terminalController.instruments.map { it.symbol }
        val commands = remember(symbols) {
            FotCommandCatalog.build(
                instruments = symbols,
                timeframes = Timeframe.entries.map { it.label },
                chartLayers = ChartLayers.shown.map { FotCommandCatalog.LayerRef(it.id, it.label) },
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
                    // V5 N04: Ctrl/⌘+K from any focus (preview pass); "?" only when no text field takes it (bubbling pass).
                    .onPreviewKeyEvent { ev -> if (CommandKeys.isPaletteKey(ev)) { commandCenter.togglePalette(); true } else false }
                    .onKeyEvent { ev -> if (CommandKeys.isShortcutsKey(ev)) { commandCenter.openShortcuts(); true } else false }
                    .focusRequester(rootFocus)
                    .focusable()
                    // The speed measurements of the module benchmark find the parts of the app by these names.
                    .semantics { testTagsAsResourceId = true }
                    .testTag("fot_root"),
            ) {
                // The ground of every screen. It is painted once into a layer of its own, so a movement above it does not paint it again.
                Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.fotCanvas())
                // V5 D05: one window class from window metrics (the D13-13 override applies to the width class).
                val windowClass = currentFotWindowClass()
                val showRail = !windowClass.isCompact
                // V5 N02: one primary navigation on every route, by group (05 §1, V5-DEC-02).
                val selectedGroup = FotNavGroups.groupFor(concreteRoute)

                val back: () -> Unit = { navController.popBackStack() }
                var settingsOpen by rememberSaveable { mutableStateOf(false) }
                // Master AI is no screen: it opens over the one that is on, and keeps the lower part of a phone.
                var aiOpen by rememberSaveable { mutableStateOf(false) }
                var aiTall by rememberSaveable { mutableStateOf(false) }
                val openMasterAi: () -> Unit = { settingsOpen = false; aiOpen = true }
                val speak = rememberVoiceCommand(autonomousController, openMasterAi)
                val goTerminal: () -> Unit = {
                    if (navController.currentDestination?.route != TERMINAL_ROUTE && !navController.popBackStack(TERMINAL_ROUTE, inclusive = false)) {
                        navController.navigate(TERMINAL_ROUTE) { launchSingleTop = true }
                    }
                }
                val goChart: (UnifiedTerminalWorkspace, ChartMode) -> Unit = { workspace, mode ->
                    institutionalController.selectUnifiedWorkspace(workspace)
                    terminalController.setMode(mode)
                    goTerminal()
                }
                // The one way to open a route: old routes open the screen of today, the settings open as a panel,
                // and the sections of a screen replace each other, so Back always returns to the chart.
                val openRoute: (String) -> Unit = { route ->
                    val target = FotDestinations.currentRoute(route)
                    when {
                        target == null -> toasts.show("This version has no page \"$route\".", FotTone.WARNING)
                        target == SETTINGS_ROUTE -> settingsOpen = true
                        target == TERMINAL_ROUTE -> goTerminal()
                        target.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX) -> {
                            val workspace = UnifiedTerminalWorkspace.byTag(target.removePrefix(FotDestinations.TERMINAL_WORKSPACE_PREFIX))
                            if (workspace != null) institutionalController.selectUnifiedWorkspace(workspace)
                            else toasts.show("Unknown chart workspace; the chart is open.", FotTone.WARNING)
                            goTerminal()
                        }
                        QuantDestination.forRoute(target) != null -> navController.navigate(target) {
                            popUpTo(TERMINAL_ROUTE) { inclusive = false }
                            launchSingleTop = true
                        }
                        else -> navController.navigate(target) { launchSingleTop = true }
                    }
                }
                val openSection: (QuantDestination) -> Unit = { openRoute(it.route) }
                // The chart opens as it was left, Research opens its last section, and the settings open over both.
                val navigateGroup: (FotNavGroup) -> Unit = { group ->
                    settingsOpen = group == FotNavGroup.SETTINGS
                    when (group) {
                        FotNavGroup.CHART -> goTerminal()
                        FotNavGroup.RESEARCH -> openSection(autonomousController.lastSection)
                        FotNavGroup.SETTINGS -> aiOpen = false
                    }
                }
                val shownGroup = if (settingsOpen) FotNavGroup.SETTINGS else selectedGroup
                // A route that only leads somewhere else: it leaves the back stack first.
                val redirect: @Composable (() -> Unit) -> Unit = { open ->
                    LaunchedEffect(Unit) {
                        navController.popBackStack()
                        open()
                    }
                }

                // V5 N05: one layout menu state for the top-bar icon (Medium+), the palette command (every width)
                // and the prompts drawn at the root.
                val layoutMenuState = remember { LayoutMenuState() }
                val layoutContext = selectedGroup?.let { group ->
                    LayoutMenuContext(
                        store = layoutStore,
                        group = group,
                        currentRoute = concreteRoute,
                        onNavigate = openRoute,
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
                            route == TERMINAL_ROUTE -> { goChart(UnifiedTerminalWorkspace.ADVANCED_CHART, ChartMode.WORKSPACE); null }
                            else -> { openRoute(route); null }
                        }
                    }
                    is FotCommandAction.SetInstrument -> {
                        val target = terminalController.instruments.firstOrNull { it.symbol == action.symbol }
                        if (target == null) {
                            "Unknown instrument ${action.symbol}"
                        } else {
                            terminalController.updateActivePane(instrumentId = target.id.value)
                            null
                        }
                    }
                    is FotCommandAction.SetTimeframe -> {
                        if (Timeframe.entries.none { it.label == action.label }) {
                            "Unknown timeframe ${action.label}"
                        } else {
                            terminalController.updateActivePane(timeframeLabel = action.label)
                            null
                        }
                    }
                    is FotCommandAction.ToggleChartLayer -> { terminalController.toggleLayer(action.layerId); null }
                    FotCommandAction.RunBacktest -> {
                        terminalController.runBacktest()
                        terminalController.strategyError ?: run {
                            goChart(UnifiedTerminalWorkspace.ADVANCED_CHART, ChartMode.WORKSPACE)
                            toasts.show("Simulated backtest finished on the current chart (research only).", FotTone.INFO)
                            null
                        }
                    }
                    is FotCommandAction.OpenRunCard -> {
                        if (autonomousController.openRunCard(action.runId)) {
                            openSection(autonomousController.destination)
                            null
                        } else {
                            "No stored Run Card with ID ${action.runId}"
                        }
                    }
                    FotCommandAction.OpenSettings -> { settingsOpen = true; null }
                    FotCommandAction.ShowShortcuts -> { commandCenter.openShortcuts(); null }
                    FotCommandAction.OpenLayouts -> if (layoutContext == null) "This page has no layouts" else { layoutMenuState.open = true; null }
                }

                // Research of the owner that has something to show brings the chart to the front, once for a run.
                val research = autonomousController.research
                LiveResearchPulse(research)
                var answered by remember { mutableIntStateOf(research.chartCalls) }
                LaunchedEffect(research.chartCalls) { if (research.chartCalls != answered) { answered = research.chartCalls
                    // The Lab shows the same chart already.
                    if (navController.currentDestination?.route != FotDestinations.LAB_ROUTE) { settingsOpen = false; aiTall = false; goTerminal() }
                } }

                // A tapped message of the phone leads to the chart with its signal.
                AlertsEffect(autonomousController.alerts) { settingsOpen = false; aiTall = false; goTerminal() }
                OrdersEffect(autonomousController.orders, terminalController) { openSection(QuantDestination.PAPER_TRADING) }

                // A full chart needs the whole screen. The line above it still names the source of the prices.
                val wholeChart = terminalController.immersive && currentRoute == TERMINAL_ROUTE && institutionalController.unifiedWorkspace.institutional == null
                BackHandler(enabled = wholeChart) { terminalController.immersive = false }
                // The Lab has a bar of its own.
                val fullChart = wholeChart || currentRoute == FotDestinations.LAB_ROUTE
                val shellModifier = if (fullChart) Modifier.fillMaxSize().systemBarsPadding() else Modifier.fillMaxSize()
                Column(modifier = shellModifier) {
                if (!fullChart) ShellTopBar(
                    source = shellStatus,
                    compact = !showRail,
                    onRisk = { openRoute("risk") },
                    onSearch = commandCenter::openPalette,
                    onMasterAi = { if (aiOpen) aiOpen = false else openMasterAi() },
                    onSpeak = speak,
                    mood = {
                        when {
                            terminalController.activity().let { it != null && it.end == null } || autonomousController.missionRunning -> AiMood.WORKS
                            autonomousController.chat.tasks.tasks.any { it.state == AgentTaskState.ASKS } -> AiMood.WAITS
                            else -> AiMood.REST
                        }
                    },
                    // V5 N05: the layout menu of the group on screen (none for unknown routes). Medium+ only:
                    // the Compact top bar has no room for another icon (N02 chrome budget), so Compact opens it from the palette.
                    layoutMenu = if (showRail) layoutContext?.let { ctx -> { LayoutMenu(layoutMenuState, ctx, showTrigger = true) } } else null,
                )
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (showRail && !fullChart) {
                        FotGroupNavRail(items = FotNavGroups.items, selected = shownGroup, onSelect = navigateGroup, onSearch = commandCenter::openPalette)
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (!fullChart) FotBreadcrumbs(FotNavGroups.breadcrumbs(concreteRoute), onNavigate = openRoute)
                        Box(modifier = Modifier.weight(1f).fillMaxWidth().testTag("fot_shell_content")) {
                            // V5 N05: Compact anchors the palette-opened layout menu at the content's top end.
                            if (!showRail && layoutContext != null) {
                                Box(Modifier.align(Alignment.TopEnd)) { LayoutMenu(layoutMenuState, layoutContext, showTrigger = false) }
                            }
                            // The old screen goes before the new one comes, so two screens are never read on top of each other.
                            val ms = if (fotReducedMotion()) 0 else FotTheme.tokens.fx.time.screenMs
                            val come = fadeIn(tween(ms, delayMillis = ms / 3)) + slideInVertically(tween(ms, delayMillis = ms / 3, easing = FotSoftLanding)) { it / 40 }
                            val go = fadeOut(tween(ms / 3))
                            CompositionLocalProvider(LocalOpenMasterAi provides openMasterAi, LocalSpeakToMasterAi provides speak, LocalLiveResearch provides autonomousController.research) {
                            NavHost(navController = navController, startDestination = TERMINAL_ROUTE, modifier = Modifier.fillMaxSize(),
                                enterTransition = { come }, exitTransition = { go }, popEnterTransition = { come }, popExitTransition = { go },
                            ) {
                                // V5 N03: the one Unified Terminal route. Advanced Chart is the shell B chart terminal.
                                composable(TERMINAL_ROUTE) {
                                    if (askForMarket && controllers.firstMarket.needed) FirstMarketScreen(controllers.firstMarket, autonomousController.live) { openSection(QuantDestination.RESEARCH_DATA) }
                                    else UnifiedTerminalScreen(
                                        controller = institutionalController,
                                        autonomousController = autonomousController,
                                        advancedChart = { selector ->
                                            ChartTerminalScreen(
                                                controller = terminalController,
                                                onOpenTemplates = { openRoute("chart-templates") },
                                                onOpenStrategyBuilder = { openRoute("strategy-builder") },
                                                onOpenQuantOs = openMasterAi,
                                                onOpenInstitutionalTerminal = { institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.TRADING_FOCUS) },
                                                onOpenCanonical = { key ->
                                                    when (key) {
                                                        "positions" -> openSection(QuantDestination.PAPER_TRADING)
                                                        "risk" -> openSection(QuantDestination.RISK)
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
                                    redirect { openRoute(FotDestinations.TERMINAL_WORKSPACE_PREFIX + tag) }
                                }
                                composable("chart-templates") {
                                    ChartTemplatesScreen(controller = terminalController, onBack = back)
                                }
                                composable("strategy-builder") {
                                    StrategyBuilderScreen(controller = terminalController, onBack = back)
                                }
                                // Research: one route per section, by area.
                                FotDestinations.SECTION_PREFIXES.forEach { (prefix, _) ->
                                    composable("$prefix{section}") { entry ->
                                        val section = QuantDestination.forRoute(prefix + entry.arguments?.getString("section"))
                                        if (section == null) {
                                            redirect { toasts.show("This screen has no such section; the chart is open.", FotTone.WARNING) }
                                        } else {
                                            // The route says which section is open. A panel that opens another section tells the controller, and the route follows.
                                            LaunchedEffect(section) {
                                                autonomousController.selectDestination(section)
                                                snapshotFlow { autonomousController.destination }.collect { next ->
                                                    if (next != section && navController.currentBackStackEntry?.id == entry.id) openSection(next)
                                                }
                                            }
                                            QuantOsScreen(
                                                controller = autonomousController,
                                                section = section,
                                                onSelectSection = openSection,
                                                onOpenChart = goTerminal,
                                                onOpenTemplates = { openRoute("chart-templates") },
                                                onOpenTerminalWorkspaces = { openRoute("institutional-terminal") },
                                                onOpenLab = { openRoute(FotDestinations.LAB_ROUTE) },
                                                onOpenMasterAi = openMasterAi,
                                            )
                                        }
                                    }
                                }
                                composable(FotDestinations.LAB_ROUTE) { OmegaLabScreen(autonomousController, onClose = { if (!navController.popBackStack()) goTerminal() }, onOpenMasterAi = openMasterAi) }
                                composable(SETTINGS_ROUTE) { redirect { settingsOpen = true } }
                                // Routes of earlier versions (N03 and before).
                                composable("quant-os") { redirect { openRoute("quant-os") } }
                                composable("quant-os/{section}") { entry ->
                                    val tag = entry.arguments?.getString("section")
                                    redirect { openRoute(FotDestinations.QUANT_SECTION_PREFIX + tag) }
                                }
                                composable("institutional-terminal") {
                                    redirect {
                                        if (institutionalController.unifiedWorkspace.institutional == null) {
                                            institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.forInstitutional(institutionalController.workspace))
                                        }
                                        goTerminal()
                                    }
                                }
                                listOf("dashboard", "workspace").forEach { route ->
                                    composable(route) { redirect { goChart(UnifiedTerminalWorkspace.ADVANCED_CHART, ChartMode.WORKSPACE) } }
                                }
                                composable("chart") { redirect { goChart(UnifiedTerminalWorkspace.ADVANCED_CHART, ChartMode.FOCUS) } }
                                composable("market-watch") {
                                    redirect {
                                        institutionalController.selectUnifiedWorkspace(UnifiedTerminalWorkspace.ADVANCED_CHART)
                                        terminalController.openWatchlist()
                                        goTerminal()
                                    }
                                }
                                ALIAS_ROUTES.forEach { route -> composable(route) { redirect { openRoute(route) } } }
                            }
                            }
                            if (aiOpen) MasterAiSheet(aiTall, { aiTall = it }, onClose = { aiOpen = false }) {
                                MasterAiContent(autonomousController, onOpenChart = { aiTall = false; goTerminal() },
                                    // On a phone the sheet lies on the lower part of the chart, where the mark can be.
                                    onShowPlace = { aiTall = false; if (windowClass.isCompact) aiOpen = false; goTerminal() }, onSection = { aiOpen = false; openSection(it) },
                                    onOpenLab = { aiOpen = false; openRoute(FotDestinations.LAB_ROUTE) })
                            }
                        }
                    }
                }
                // V5 N05: restore the last route once per launch (after the graph is set), then record each route.
                var layoutRestored by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    if (!layoutRestored) {
                        layoutRestored = true
                        val last = restorableRoute(layoutStore.session().route)
                        // A catalog route the graph does not serve stays on the chart instead of failing.
                        if (last != null && navController.currentDestination?.route == TERMINAL_ROUTE) runCatching { openRoute(last) }
                    }
                }
                LaunchedEffect(concreteRoute, layoutRestored) {
                    if (layoutRestored && concreteRoute != null && FotDestinations.currentRoute(concreteRoute) == concreteRoute && concreteRoute != SETTINGS_ROUTE) {
                        layoutStore.updateSession(concreteRoute, FotNavGroups.groupFor(concreteRoute)?.layoutKey)
                    }
                }
                layoutStore.notice?.let { notice ->
                    LaunchedEffect(notice) {
                        toasts.show(notice, FotTone.WARNING)
                        layoutStore.dismissNotice()
                    }
                }
                autonomousController.backups?.let { backups ->
                    backups.notice?.let { notice -> LaunchedEffect(notice) { toasts.show(notice, FotTone.INFO); backups.noticeShown() } }
                }
                // One line of text, so the chart keeps its height. A wide screen shows it in the status bar.
                if (!fullChart) {
                    AutopilotStrip(autonomousController, show = !showRail && currentRoute == TERMINAL_ROUTE)
                }
                if (!fullChart) ShellStatusBar(source = shellStatus, compact = !showRail, onRisk = { openRoute("risk") }, jobs = { autopilotLine(autonomousController) })
                if (!showRail && !fullChart) {
                    FotGroupBottomBar(items = FotNavGroups.items, selected = shownGroup, onSelect = navigateGroup, onSpeak = speak)
                }
                }
                CommandPaletteHost(
                    center = commandCenter,
                    commands = commands,
                    execute = ::executeCommand,
                    onFailure = { reason -> toasts.show(reason, FotTone.WARNING) },
                )
                LayoutPrompts(layoutMenuState, layoutContext)
                if (settingsOpen) SettingsPanel(onClose = { settingsOpen = false }) {
                    QuantSettingsSections(
                        autonomousController, startOpen = emptySet(), reduceMotion = prefs.reduceMotion, onReduceMotionChange = onReduceMotionChange,
                        chart = {
                            PreferencesSections(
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
                            )
                        },
                    )
                }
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
    onMasterAi: () -> Unit,
    onSpeak: () -> Unit,
    mood: () -> AiMood,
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
        onMasterAi = onMasterAi,
        layoutMenu = layoutMenu,
        mood = mood(),
        onSpeak = onSpeak.takeUnless { compact },
    )
}

@Composable
private fun ShellStatusBar(source: ShellStatusSource, compact: Boolean, onRisk: () -> Unit, jobs: () -> String? = { null }) {
    val status = source.status.value
    FotGlobalStatusBar(
        dataText = ShellStatusText.data(status),
        dataTone = ShellPresentation.dataTone(status),
        riskText = ShellStatusText.risk(status),
        riskTone = ShellPresentation.risk(status.riskState).tone,
        paperText = ShellStatusText.paper(status),
        jobsText = jobs() ?: ShellStatusText.jobs(status),
        onRisk = onRisk,
        compact = compact,
        modeText = source.mode,
    )
}
