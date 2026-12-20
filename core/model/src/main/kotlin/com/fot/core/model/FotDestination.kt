package com.fot.core.model

/*
 * V5 N01 destination registry (`fot-v5/05 §2-3`). One typed catalog of the 30 target workspaces.
 * Navigation, the command palette, deep links and tests read from it. `FotScreen`,
 * `FotTopDestination`, `QuantDestination` and `InstitutionalWorkspace` remain as deprecated views
 * that resolve through it. This package changes no navigation behaviour: every destination's
 * [FotDestination.route] is the route that opens it today.
 *
 * V5 N03: the Trade workspaces are views of one Unified Terminal. Each has a `terminal/<tag>` route
 * that selects the workspace and lands on `terminal`; `institutional-terminal` is a legacy alias of
 * Trading Focus, and `quant-os/<section>` resolves to the destination of that Quant OS section.
 */

/** The seven target groups (`05 §2`; group names are V5-DEC-02, PROVISIONAL). */
enum class DestinationGroup(val label: String) {
    HOME("Home"),
    TRADE("Trade"),
    INTELLIGENCE("Intelligence"),
    RESEARCH("Research"),
    STRATEGY("Strategy"),
    PORTFOLIO_RISK("Portfolio & Risk"),
    SYSTEM("System"),
}

/**
 * What backs the destination today: its own route when it has one, otherwise the shell section
 * that hosts it ([FotDestination.legacySurfaces]). [LIVE_ENGINE] means a real engine or real
 * implementation (its data may still be synthetic); it never means live market data. [FIXTURE]
 * means static fixture screens. [PLANNED] means nothing exists yet. Only destinations with a
 * route are navigable; the others are reached through their host section until N03/W packages
 * give them a route.
 */
enum class DestinationStatus { LIVE_ENGINE, FIXTURE, PLANNED }

data class FotDestination(
    /** Stable kebab-case id, e.g. `backtesting-lab`. */
    val id: String,
    /** Row number in `05 §2` (1-30). */
    val number: Int,
    val group: DestinationGroup,
    val title: String,
    /** The route that opens it today; null when it has no route of its own (a section, or PLANNED). May be parameterised (`a/{id}`). */
    val route: String?,
    /** `fot://` + route for navigable destinations; null otherwise. */
    val deepLinkPattern: String?,
    /** `FotScreen` ids (`SCR-xx`) that resolve here. */
    val legacyIds: List<String>,
    /** Other current routes that resolve here (aliases, parameterised details, hubs of sections). */
    val legacyRoutes: List<String>,
    /** In-shell sections that resolve here: `quant-os#<QuantDestination.tag>`, `institutional-terminal#<InstitutionalWorkspace.tag>`. */
    val legacySurfaces: List<String>,
    val status: DestinationStatus,
    /** Where the capability lives today when it has no route of its own (`05 §2` "Existing surfaces"). */
    val note: String = "",
) {
    val navigable: Boolean get() = route != null
}

/** Result of resolving a route or deep link against the catalog. */
sealed interface RouteResolution {
    /** [route] resolved to [destination]; [legacy] when it was an alias rather than the destination's own route. */
    data class Resolved(
        val destination: FotDestination,
        val route: String,
        val params: Map<String, String>,
        val legacy: Boolean,
    ) : RouteResolution

    /** A navigation hub that lists destinations rather than being one (the More catalogue). */
    data class Hub(val route: String) : RouteResolution

    /** Unknown route or invalid parameter: open [destination] (Home) and show [notice] without blocking. */
    data class Fallback(val destination: FotDestination, val requested: String, val notice: String) : RouteResolution
}

object FotDestinations {
    const val DEEP_LINK_SCHEME = "fot://"

    /** Navigation hubs that are not destinations. */
    val HUB_ROUTES: Set<String> = setOf("more")

    /** Allowed parameter values in parameterised routes and deep links. */
    val PARAM_PATTERN: Regex = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$")

    private fun d(
        number: Int,
        id: String,
        group: DestinationGroup,
        title: String,
        route: String?,
        status: DestinationStatus,
        legacyIds: List<String> = emptyList(),
        legacyRoutes: List<String> = emptyList(),
        legacySurfaces: List<String> = emptyList(),
        note: String = "",
    ) = FotDestination(
        id = id, number = number, group = group, title = title, route = route,
        deepLinkPattern = route?.let { DEEP_LINK_SCHEME + it },
        legacyIds = legacyIds, legacyRoutes = legacyRoutes, legacySurfaces = legacySurfaces, status = status, note = note,
    )

    private const val QUANT = "quant-os#"
    private const val INST = "institutional-terminal#"

    /** V5 N03: Unified Terminal workspace routes are `terminal/<UnifiedTerminalWorkspace.tag>`. */
    const val TERMINAL_WORKSPACE_PREFIX = "terminal/"
    private const val TERMINAL = TERMINAL_WORKSPACE_PREFIX

    /** V5 N03: `quant-os/<QuantDestination.tag>` opens that Quant OS section and resolves to its destination. */
    const val QUANT_SECTION_PREFIX = "quant-os/"

    val all: List<FotDestination> = listOf(
        d(1, "main-dashboard", DestinationGroup.HOME, "Main Dashboard", "dashboard", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-01")),
        d(
            2, "trading-focus", DestinationGroup.TRADE, "Trading Focus", "${TERMINAL}focus", DestinationStatus.LIVE_ENGINE,
            legacyRoutes = listOf("institutional-terminal"),
            legacySurfaces = listOf("${INST}focus"), note = "Unified Terminal workspace (N03); shell B Focus mode stays a layout of Advanced Chart.",
        ),
        d(
            3, "advanced-chart-workspace", DestinationGroup.TRADE, "Advanced Chart Workspace", "terminal", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-02", "SCR-03", "SCR-04"), legacyRoutes = listOf("workspace", "chart", "market-watch", "quant-os", "${TERMINAL}{workspace}"),
            legacySurfaces = listOf("${QUANT}live_chart"), note = "Unified Terminal Advanced Chart (shell B chart terminal). P2 workspace/chart/market-watch routes open it (market watch opens its watchlist panel, N03).",
        ),
        d(4, "footprint-terminal", DestinationGroup.TRADE, "Footprint Terminal", "${TERMINAL}footprint", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}footprint"), note = "Unified Terminal workspace (N03; real engine, synthetic data)."),
        d(5, "order-flow-intelligence", DestinationGroup.TRADE, "Order Flow Intelligence", "${TERMINAL}orderflow", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}orderflow"), note = "Unified Terminal workspace (N03); the shell B order-flow panel stays in Advanced Chart."),
        d(6, "volume-profile-workspace", DestinationGroup.TRADE, "Volume Profile Workspace", "${TERMINAL}profile", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}profile"), note = "Unified Terminal workspace (N03); Profile A/B comparison."),
        d(7, "adaptive-dual-hvn", DestinationGroup.TRADE, "HVN / Adaptive Dual HVN", "${TERMINAL}dualhvn", DestinationStatus.LIVE_ENGINE, note = "Unified Terminal workspace (N03): the dual-HVN view of the Volume Profile data (DualHvnEngine, 6 Dual-HVN templates)."),
        d(8, "big-trade-intelligence", DestinationGroup.TRADE, "Big Trade Intelligence", "${TERMINAL}bigtrade", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}bigtrade"), note = "Unified Terminal workspace (N03; proxy on FX)."),
        d(9, "liquidity-intelligence", DestinationGroup.TRADE, "Liquidity Intelligence", "${TERMINAL}liquidity", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}liquidity"), note = "Unified Terminal workspace (N03; book UNAVAILABLE)."),
        d(
            10, "ai-command-center", DestinationGroup.INTELLIGENCE, "AI Command Center", "intelligence", DestinationStatus.FIXTURE,
            legacyIds = listOf("SCR-07", "SCR-05", "SCR-06"), legacyRoutes = listOf("signals", "signals/{signalId}"),
            legacySurfaces = listOf("${QUANT}ai_intelligence", "${INST}master"),
            note = "P2 AI Intelligence screen (fixture). Real engines: Quant OS AI Intelligence (V4 Agent Command Center) and Institutional Master Trader. Signals become its Signals view.",
        ),
        d(11, "specialist-agent-control", DestinationGroup.INTELLIGENCE, "Specialist Agent Control Center", null, DestinationStatus.LIVE_ENGINE, note = "Today the V4 Specialist Workspace section of Quant OS AI Intelligence."),
        d(12, "quant-research-center", DestinationGroup.RESEARCH, "Quantitative Research Center", "research", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-10"), legacySurfaces = listOf("${QUANT}research_data")),
        d(13, "historical-intelligence-center", DestinationGroup.RESEARCH, "Historical Intelligence Center", null, DestinationStatus.PLANNED, note = "Genuine gap (W01)."),
        d(
            14, "backtesting-lab", DestinationGroup.RESEARCH, "Backtesting Laboratory", "backtesting", DestinationStatus.FIXTURE,
            legacyIds = listOf("SCR-11"), legacySurfaces = listOf("${QUANT}backtest_lab", "${INST}research"),
            note = "P2 Backtesting screen (fixture). Real engine: Quant OS Backtest Lab and Institutional Strategy Research.",
        ),
        d(15, "walk-forward-research", DestinationGroup.RESEARCH, "Walk-Forward Research Workspace", null, DestinationStatus.LIVE_ENGINE, note = "Today the walk-forward section of Backtest Lab, Institutional walk-forward and shell B walk-forward."),
        d(16, "monte-carlo-analysis", DestinationGroup.RESEARCH, "Monte Carlo Analysis", null, DestinationStatus.LIVE_ENGINE, note = "Today inside the walk-forward report (one engine since R01)."),
        d(17, "strategy-builder", DestinationGroup.STRATEGY, "Strategy Builder", "strategy-builder", DestinationStatus.LIVE_ENGINE, legacyRoutes = listOf("chart-templates"), legacySurfaces = listOf("${QUANT}template_studio"), note = "Templates (chart templates, Template Studio) join the Strategy group (W03)."),
        d(18, "strategy-optimizer", DestinationGroup.STRATEGY, "Strategy Optimizer", null, DestinationStatus.LIVE_ENGINE, note = "Today the V4 Strategy Evolution Studio bounded optimizer (1 parameter)."),
        d(
            19, "strategy-comparison", DestinationGroup.STRATEGY, "Strategy Comparison", null, DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-08", "SCR-09"), legacyRoutes = listOf("strategies", "strategies/{strategyId}"),
            note = "Today the Strategy Comparison section of Backtest Lab; P2 Strategy Intelligence screens (fixture) are legacy aliases.",
        ),
        d(
            20, "paper-trading-terminal", DestinationGroup.PORTFOLIO_RISK, "Paper Trading Terminal", "virtual", DestinationStatus.FIXTURE,
            legacyIds = listOf("SCR-12", "SCR-13", "SCR-15"), legacyRoutes = listOf("virtual/orders/{orderId}", "virtual/history"),
            legacySurfaces = listOf("${QUANT}paper_trading", "${INST}paper"),
            note = "P2 Virtual Trading (fixture). Real engine: the simulated paper session in Quant OS and the Institutional Terminal.",
        ),
        d(21, "portfolio-intelligence", DestinationGroup.PORTFOLIO_RISK, "Portfolio Intelligence", "virtual/positions/{positionId}", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-14")),
        d(22, "risk-management-center", DestinationGroup.PORTFOLIO_RISK, "Risk Management Center", "risk", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-17")),
        d(23, "decision-replay", DestinationGroup.INTELLIGENCE, "Decision Replay", "replay", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-22"), legacySurfaces = listOf("${INST}replay")),
        d(
            24, "research-history", DestinationGroup.RESEARCH, "Research and Experiment History", "learning", DestinationStatus.FIXTURE,
            legacyIds = listOf("SCR-21"), legacySurfaces = listOf("${QUANT}history_reports", "${QUANT}learning_center", "${QUANT}strategy_lab"),
        ),
        d(25, "performance-analytics", DestinationGroup.RESEARCH, "Performance Analytics", "performance", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-16")),
        d(26, "data-provider-management", DestinationGroup.SYSTEM, "Data Provider Management", "data-providers", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-20")),
        d(
            27, "integration-management", DestinationGroup.SYSTEM, "Integration Management", "ai-providers", DestinationStatus.FIXTURE,
            legacyIds = listOf("SCR-19", "SCR-18"), legacyRoutes = listOf("brokers"),
            note = "Brokerage is shown as PROHIBITED (research and paper only), not as 'not connected'.",
        ),
        d(28, "system-health", DestinationGroup.SYSTEM, "System Health and Integrity", "backup-audit", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-25")),
        d(29, "settings", DestinationGroup.SYSTEM, "Settings and Configuration", "settings", DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-24"), legacySurfaces = listOf("${QUANT}settings")),
        d(30, "notification-center", DestinationGroup.SYSTEM, "Notification and Event Center", "alerts", DestinationStatus.FIXTURE, legacyIds = listOf("SCR-23")),
    )

    val HOME: FotDestination = all.first { it.id == "main-dashboard" }

    private val byIdMap: Map<String, FotDestination> = all.associateBy { it.id }
    private val byLegacyIdMap: Map<String, FotDestination> = buildMap { all.forEach { dst -> dst.legacyIds.forEach { put(it, dst) } } }
    private val bySurfaceMap: Map<String, FotDestination> = buildMap { all.forEach { dst -> dst.legacySurfaces.forEach { put(it, dst) } } }

    /** Exact (non-parameterised) routes → (destination, isLegacy). */
    private val exactRoutes: Map<String, Pair<FotDestination, Boolean>>

    /** Parameterised routes keyed by their prefix before `{` (e.g. `signals/`) → (template, destination, isLegacy). */
    private val templateRoutes: Map<String, Triple<String, FotDestination, Boolean>>

    init {
        val exact = HashMap<String, Pair<FotDestination, Boolean>>()
        val templates = HashMap<String, Triple<String, FotDestination, Boolean>>()
        all.forEach { dst ->
            (listOfNotNull(dst.route).map { it to false } + dst.legacyRoutes.map { it to true }).forEach { (r, legacy) ->
                if ('{' in r) {
                    val prefix = r.substringBefore('{')
                    require(templates.put(prefix, Triple(r, dst, legacy)) == null) { "Duplicate route template prefix $prefix" }
                } else {
                    require(exact.put(r, dst to legacy) == null) { "Duplicate route $r" }
                }
            }
        }
        exactRoutes = exact
        templateRoutes = templates
    }

    fun byId(id: String?): FotDestination? = id?.let { byIdMap[it] }

    /** A `FotScreen` id (`SCR-xx`) → its target destination. */
    fun forLegacyId(screenId: String?): FotDestination? = screenId?.let { byLegacyIdMap[it] }

    /** An in-shell section (`quant-os#<tag>` or `institutional-terminal#<tag>`) → its target destination. */
    fun forSurface(surface: String?): FotDestination? = surface?.let { bySurfaceMap[it] }

    fun forQuantDestinationTag(tag: String): FotDestination? = forSurface("quant-os#$tag")

    fun forInstitutionalWorkspaceTag(tag: String): FotDestination? = forSurface("institutional-terminal#$tag")

    /** Every route this catalog knows: destination routes, legacy aliases and hubs. */
    val knownRoutes: Set<String> get() = exactRoutes.keys + templateRoutes.values.map { it.first } + HUB_ROUTES + "${QUANT_SECTION_PREFIX}{section}"

    /**
     * Resolves a concrete route (`signals/SIG-1`) or a template (`signals/{signalId}`). O(1): one
     * hash lookup for exact routes, one more for parameterised ones. Never throws.
     */
    fun resolveRoute(route: String?): RouteResolution {
        val r = route?.trim()?.trimEnd('/').orEmpty()
        if (r.isEmpty()) return fallback(route.orEmpty(), "No route given; opened Home.")
        if (r in HUB_ROUTES) return RouteResolution.Hub(r)
        exactRoutes[r]?.let { (dst, legacy) -> return RouteResolution.Resolved(dst, r, emptyMap(), legacy) }
        if (r.startsWith(QUANT_SECTION_PREFIX)) {
            val tag = r.removePrefix(QUANT_SECTION_PREFIX)
            if (tag == "{section}") return RouteResolution.Resolved(byIdMap.getValue("advanced-chart-workspace"), r, emptyMap(), true)
            val dst = if (PARAM_PATTERN.matches(tag)) forQuantDestinationTag(tag) else null
            return if (dst != null) RouteResolution.Resolved(dst, r, mapOf("section" to tag), true)
            else fallback(r, "Unknown Quant OS section in '$r'; opened Home.")
        }
        val slash = r.lastIndexOf('/')
        if (slash <= 0) return fallback(r, "Unknown destination '$r'; opened Home.")
        val prefix = r.substring(0, slash + 1)
        val value = r.substring(slash + 1)
        val (template, dst, legacy) = templateRoutes[prefix] ?: return fallback(r, "Unknown destination '$r'; opened Home.")
        val name = template.substringAfter('{').substringBefore('}')
        if (value == "{$name}") return RouteResolution.Resolved(dst, template, emptyMap(), legacy)
        if (!PARAM_PATTERN.matches(value)) return fallback(r, "Invalid identifier in '$r'; opened Home.")
        return RouteResolution.Resolved(dst, r, mapOf(name to value), legacy)
    }

    /** Resolves `fot://<route>`; any other scheme falls back to Home. */
    fun resolveDeepLink(uri: String?): RouteResolution {
        val u = uri?.trim().orEmpty()
        if (!u.startsWith(DEEP_LINK_SCHEME)) return fallback(u, "Unsupported link; opened Home.")
        return when (val res = resolveRoute(u.removePrefix(DEEP_LINK_SCHEME).substringBefore('?').substringBefore('#'))) {
            is RouteResolution.Fallback -> res.copy(requested = u)
            else -> res
        }
    }

    private fun fallback(requested: String, notice: String) = RouteResolution.Fallback(HOME, requested, notice)
}
