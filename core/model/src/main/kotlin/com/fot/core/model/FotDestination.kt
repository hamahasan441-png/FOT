package com.fot.core.model

/*
 * Destination registry. One typed catalog of the workspaces of the app. Navigation, the command
 * palette, deep links and tests read from it. The app has exactly three main screens (V5-DEC-10): Chart,
 * Research and Settings. Research holds the sections of three areas: Master AI, Research and Memory.
 * The conversation with Master AI is a sheet over every screen, so it has no route.
 *
 * The routes of earlier versions stay in the catalog as aliases, so a saved session, a deep link or
 * an old screen id opens the real screen of today. The Chart workspaces are views of one terminal:
 * each has a `terminal/<tag>` route that selects the workspace and lands on `terminal`. The sections
 * of Research have `<area>/<section>` routes.
 */

/** The chart, the three areas of Research and the settings. */
enum class DestinationGroup(val label: String) {
    CHART("Chart"),
    MASTER_AI("Analysis"),
    RESEARCH("Research"),
    MEMORY("Memory"),
    SETTINGS("Settings"),
    ;

    /** First part of the routes of this area, for example `master-ai`. */
    val key: String get() = name.lowercase().replace('_', '-')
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
    /** Stable number, in `05 §2` for 2-30. */
    val number: Int,
    val group: DestinationGroup,
    val title: String,
    /** The route that opens it; null when it has no route of its own (a section, or PLANNED). May be parameterised (`a/{id}`). */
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

    /** Unknown route or invalid parameter: open [destination] (the chart) and show [notice] without blocking. */
    data class Fallback(val destination: FotDestination, val requested: String, val notice: String) : RouteResolution
}

object FotDestinations {
    const val DEEP_LINK_SCHEME = "fot://"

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

    /** The open mission on the whole screen. */
    const val LAB_ROUTE = "omega-lab"

    /** V5 N03: `quant-os/<QuantDestination.tag>` opens that Quant OS section and resolves to its destination. */
    const val QUANT_SECTION_PREFIX = "quant-os/"

    /** Area part of a section route, for example `research` in `research/backtest_lab`. */
    val SECTION_PREFIXES: Map<String, DestinationGroup> = linkedMapOf(
        "master-ai/" to DestinationGroup.MASTER_AI, "research/" to DestinationGroup.RESEARCH, "memory/" to DestinationGroup.MEMORY,
    )

    val all: List<FotDestination> = listOf(
        d(
            2, "trading-focus", DestinationGroup.CHART, "Trading Focus", "${TERMINAL}focus", DestinationStatus.LIVE_ENGINE,
            legacyRoutes = listOf("institutional-terminal"),
            legacySurfaces = listOf("${INST}focus"), note = "A workspace of the terminal; Focus mode of the chart stays a layout of Advanced Chart.",
        ),
        d(
            3, "advanced-chart-workspace", DestinationGroup.CHART, "Advanced Chart Workspace", "terminal", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-01", "SCR-02", "SCR-03", "SCR-04"), legacyRoutes = listOf("dashboard", "workspace", "chart", "market-watch", "${TERMINAL}{workspace}"),
            legacySurfaces = listOf("${QUANT}live_chart"), note = "The chart terminal. The old dashboard, workspace, chart and market watch routes open it.",
        ),
        d(4, "footprint-terminal", DestinationGroup.CHART, "Footprint Terminal", "${TERMINAL}footprint", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}footprint"), note = "A workspace of the terminal."),
        d(5, "order-flow-intelligence", DestinationGroup.CHART, "Order Flow Intelligence", "${TERMINAL}orderflow", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}orderflow"), note = "A workspace of the terminal."),
        d(6, "volume-profile-workspace", DestinationGroup.CHART, "Volume Profile Workspace", "${TERMINAL}profile", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}profile"), note = "A workspace of the terminal."),
        d(7, "adaptive-dual-hvn", DestinationGroup.CHART, "HVN / Adaptive Dual HVN", "${TERMINAL}dualhvn", DestinationStatus.LIVE_ENGINE, note = "A workspace of the terminal: the dual-HVN view of the volume profile."),
        d(8, "big-trade-intelligence", DestinationGroup.CHART, "Big Trade Intelligence", "${TERMINAL}bigtrade", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}bigtrade"), note = "A workspace of the terminal."),
        d(9, "liquidity-intelligence", DestinationGroup.CHART, "Liquidity Intelligence", "${TERMINAL}liquidity", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${INST}liquidity"), note = "A workspace of the terminal."),
        d(
            10, "ai-command-center", DestinationGroup.MASTER_AI, "AI Command Center", "master-ai/ai_intelligence", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-07", "SCR-05", "SCR-06"), legacyRoutes = listOf("intelligence", "signals", "signals/{signalId}", "quant-os"),
            legacySurfaces = listOf("${QUANT}ai_intelligence", "${INST}master"),
            note = "The Master AI cycle, the market observer and the evidence of both.",
        ),
        d(11, "specialist-agent-control", DestinationGroup.MASTER_AI, "Specialist Agent Control Center", "master-ai/specialists", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${QUANT}specialists"), note = "Timeline, trace and reports of the specialists."),
        d(22, "risk-management-center", DestinationGroup.MASTER_AI, "Risk Management Center", "master-ai/risk", DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-17"), legacyRoutes = listOf("risk"), legacySurfaces = listOf("${QUANT}risk"), note = "The last verdicts of the Risk Engine and what it did not know."),
        d(23, "decision-replay", DestinationGroup.CHART, "Decision Replay", "${TERMINAL}replay", DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-22"), legacyRoutes = listOf("replay"), legacySurfaces = listOf("${INST}replay"), note = "A workspace of the terminal."),
        d(33, "autopilot", DestinationGroup.RESEARCH, "Autopilot", "research/autopilot", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${QUANT}autopilot"), note = "An idea of the owner that FOT works on by itself inside of one permission, and the engines that it found."),
        d(12, "quant-research-center", DestinationGroup.RESEARCH, "Quantitative Research Center", "research/discovery", DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-10"), legacyRoutes = listOf("research"), legacySurfaces = listOf("${QUANT}discovery"), note = "Research missions, studies and frozen plans."),
        d(32, "omega-lab", DestinationGroup.RESEARCH, "OMEGA Lab", LAB_ROUTE, DestinationStatus.LIVE_ENGINE, note = "The open research mission on the whole screen: its chart, queue, claims and results."),
        d(13, "historical-intelligence-center", DestinationGroup.RESEARCH, "Historical Intelligence Center", null, DestinationStatus.PLANNED, note = "Genuine gap (W01)."),
        d(
            14, "backtesting-lab", DestinationGroup.RESEARCH, "Backtesting Laboratory", "research/backtest_lab", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-11"), legacyRoutes = listOf("backtesting"), legacySurfaces = listOf("${QUANT}backtest_lab", "${INST}research"),
            note = "Backtest, comparison and walk-forward on the shared engine.",
        ),
        d(15, "walk-forward-research", DestinationGroup.RESEARCH, "Walk-Forward Research Workspace", null, DestinationStatus.LIVE_ENGINE, note = "Today the walk-forward section of Backtest Lab and the frozen plans of Discovery."),
        d(16, "monte-carlo-analysis", DestinationGroup.RESEARCH, "Monte Carlo Analysis", null, DestinationStatus.LIVE_ENGINE, note = "Today inside the walk-forward report (one engine since R01)."),
        d(17, "strategy-builder", DestinationGroup.RESEARCH, "Strategy Builder", "strategy-builder", DestinationStatus.LIVE_ENGINE, legacyRoutes = listOf("chart-templates"), legacySurfaces = listOf("${QUANT}template_studio"), note = "Builder, template studio and chart templates."),
        d(18, "strategy-optimizer", DestinationGroup.RESEARCH, "Strategy Optimizer", null, DestinationStatus.LIVE_ENGINE, note = "Today the bounded optimizer in Strategy Lab (1 parameter) and the grid of a frozen plan."),
        d(
            19, "strategy-comparison", DestinationGroup.RESEARCH, "Strategy Comparison", "research/strategy_lab", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-08", "SCR-09"), legacyRoutes = listOf("strategies", "strategies/{strategyId}"), legacySurfaces = listOf("${QUANT}strategy_lab"),
            note = "Strategy versions, promotion gates and human approval.",
        ),
        d(
            20, "paper-trading-terminal", DestinationGroup.RESEARCH, "Paper Trading Terminal", "research/paper_trading", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-12", "SCR-13", "SCR-14", "SCR-15"), legacyRoutes = listOf("virtual", "virtual/orders/{orderId}", "virtual/positions/{positionId}", "virtual/history"),
            legacySurfaces = listOf("${QUANT}paper_trading", "${INST}paper"),
            note = "Simulated orders and positions of the paper session.",
        ),
        d(21, "portfolio-intelligence", DestinationGroup.RESEARCH, "Portfolio Intelligence", null, DestinationStatus.PLANNED, note = "Nothing measures a portfolio yet. Paper Trading shows the position of its session."),
        d(26, "data-provider-management", DestinationGroup.RESEARCH, "Data Provider Management", "research/research_data", DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-20"), legacyRoutes = listOf("data-providers"), legacySurfaces = listOf("${QUANT}research_data"), note = "Imports, archive downloads, live candles and data quality."),
        d(31, "knowledge-vault", DestinationGroup.MEMORY, "Knowledge Vault", "memory/knowledge", DestinationStatus.LIVE_ENGINE, legacySurfaces = listOf("${QUANT}knowledge"), note = "Knowledge packs, own findings and negative knowledge."),
        d(
            24, "research-history", DestinationGroup.MEMORY, "Research and Experiment History", "memory/history_reports", DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-21", "SCR-16"), legacyRoutes = listOf("learning", "performance"), legacySurfaces = listOf("${QUANT}history_reports", "${QUANT}learning_center", "${QUANT}saved_research"),
            note = "Experiments, versions, reports and learning records.",
        ),
        d(25, "performance-analytics", DestinationGroup.MEMORY, "Performance Analytics", null, DestinationStatus.LIVE_ENGINE, note = "Today the metrics of the stored experiments and reports."),
        d(29, "settings", DestinationGroup.SETTINGS, "Settings and Configuration", "settings", DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-24"), legacySurfaces = listOf("${QUANT}settings"), note = "The Settings panel over the screen that is open."),
        d(
            27, "integration-management", DestinationGroup.SETTINGS, "Integration Management", null, DestinationStatus.LIVE_ENGINE,
            legacyIds = listOf("SCR-19", "SCR-18"), legacyRoutes = listOf("ai-providers", "brokers"),
            note = "The AI model and its key are in the Settings panel. Brokerage is PROHIBITED (research and paper only).",
        ),
        d(28, "system-health", DestinationGroup.SETTINGS, "System Health and Integrity", null, DestinationStatus.LIVE_ENGINE, legacyIds = listOf("SCR-25"), legacyRoutes = listOf("backup-audit"), note = "Stores, load warnings and limits are in the Settings panel."),
        d(30, "notification-center", DestinationGroup.SETTINGS, "Notification and Event Center", null, DestinationStatus.PLANNED, legacyIds = listOf("SCR-23"), legacyRoutes = listOf("alerts"), note = "No event stream exists yet."),
    )

    val HOME: FotDestination = all.first { it.id == "advanced-chart-workspace" }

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
    val knownRoutes: Set<String> get() = exactRoutes.keys + templateRoutes.values.map { it.first } + SECTION_PREFIXES.keys.map { "$it{section}" } + "${QUANT_SECTION_PREFIX}{section}"

    /**
     * Resolves a concrete route (`signals/SIG-1`) or a template (`signals/{signalId}`). O(1): one
     * hash lookup for exact routes, one more for parameterised ones. Never throws.
     */
    fun resolveRoute(route: String?): RouteResolution {
        val r = route?.trim()?.trimEnd('/').orEmpty()
        if (r.isEmpty()) return fallback(route.orEmpty(), "No route given; opened the chart.")
        exactRoutes[r]?.let { (dst, legacy) -> return RouteResolution.Resolved(dst, r, emptyMap(), legacy) }
        if (r.startsWith(QUANT_SECTION_PREFIX)) {
            val tag = r.removePrefix(QUANT_SECTION_PREFIX)
            if (tag == "{section}") return RouteResolution.Resolved(byIdMap.getValue("ai-command-center"), r, emptyMap(), true)
            val dst = if (PARAM_PATTERN.matches(tag)) forQuantDestinationTag(tag) else null
            return if (dst != null) RouteResolution.Resolved(dst, r, mapOf("section" to tag), true)
            else fallback(r, "Unknown Quant OS section in '$r'; opened the chart.")
        }
        SECTION_PREFIXES.entries.firstOrNull { r.startsWith(it.key) }?.let { (prefix, group) ->
            val tag = r.removePrefix(prefix)
            if (tag == "{section}") return RouteResolution.Resolved(all.first { it.group == group && it.route?.startsWith(prefix) == true }, r, emptyMap(), false)
            val dst = if (PARAM_PATTERN.matches(tag)) forQuantDestinationTag(tag)?.takeIf { it.group == group } else null
            return if (dst != null) RouteResolution.Resolved(dst, r, mapOf("section" to tag), false)
            else fallback(r, "Unknown section in '$r'; opened the chart.")
        }
        val slash = r.lastIndexOf('/')
        if (slash <= 0) return fallback(r, "Unknown destination '$r'; opened the chart.")
        val prefix = r.substring(0, slash + 1)
        val value = r.substring(slash + 1)
        val (template, dst, legacy) = templateRoutes[prefix] ?: return fallback(r, "Unknown destination '$r'; opened the chart.")
        val name = template.substringAfter('{').substringBefore('}')
        if (value == "{$name}") return RouteResolution.Resolved(dst, template, emptyMap(), legacy)
        if (!PARAM_PATTERN.matches(value)) return fallback(r, "Invalid identifier in '$r'; opened the chart.")
        return RouteResolution.Resolved(dst, r, mapOf(name to value), legacy)
    }

    /**
     * The route of today for any route that the catalog knows: the section of an old Quant OS or
     * example screen, `settings` for everything that is in the Settings panel, or null when nothing
     * exists yet. A route that is served as it is comes back unchanged.
     */
    fun currentRoute(route: String?): String? {
        val r = resolveRoute(route) as? RouteResolution.Resolved ?: return null
        if (!r.legacy || r.route == "chart-templates") return r.route
        val section = r.route.removePrefix(QUANT_SECTION_PREFIX).takeIf { r.route.startsWith(QUANT_SECTION_PREFIX) && it != "{section}" }
        val prefix = SECTION_PREFIXES.entries.firstOrNull { it.value == r.destination.group }?.key
        return when {
            r.destination.group == DestinationGroup.SETTINGS -> "settings"
            section != null && prefix != null -> prefix + section
            r.destination.route != null -> r.destination.route
            else -> prefix?.let { p -> all.first { it.group == r.destination.group && it.route?.startsWith(p) == true }.route }
        }
    }

    /** Resolves `fot://<route>`; any other scheme falls back to the chart. */
    fun resolveDeepLink(uri: String?): RouteResolution {
        val u = uri?.trim().orEmpty()
        if (!u.startsWith(DEEP_LINK_SCHEME)) return fallback(u, "Unsupported link; opened the chart.")
        return when (val res = resolveRoute(u.removePrefix(DEEP_LINK_SCHEME).substringBefore('?').substringBefore('#'))) {
            is RouteResolution.Fallback -> res.copy(requested = u)
            else -> res
        }
    }

    private fun fallback(requested: String, notice: String) = RouteResolution.Fallback(HOME, requested, notice)
}
