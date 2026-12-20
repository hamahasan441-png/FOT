package com.fot.core.model.shell

import com.fot.core.model.DestinationGroup
import com.fot.core.model.FotDestination
import com.fot.core.model.FotDestinations
import com.fot.core.model.RouteResolution

/**
 * V5 N02: primary navigation by group (`05 §1`, V5-DEC-02 decided (a)). The rail shows the six
 * groups plus More (the catalogue hub, so every destination stays reachable until N03/W packages
 * give groups their own workspace switchers); the phone bar shows Home · Trade · Intelligence ·
 * Research · More, and More holds Strategy, Portfolio & Risk and System.
 */
enum class FotNavGroup(val key: String, val label: String, val landingRoute: String, val group: DestinationGroup?) {
    HOME("home", "Home", "dashboard", DestinationGroup.HOME),
    TRADE("trade", "Trade", "terminal", DestinationGroup.TRADE),
    INTELLIGENCE("intelligence", "Intelligence", "intelligence", DestinationGroup.INTELLIGENCE),
    RESEARCH("research", "Research", "research", DestinationGroup.RESEARCH),
    STRATEGY("strategy", "Strategy", "strategy-builder", DestinationGroup.STRATEGY),
    PORTFOLIO_RISK("portfolio", "Portfolio & Risk", "virtual", DestinationGroup.PORTFOLIO_RISK),
    MORE("more", "More", "more", null),
}

object FotNavGroups {
    /** Medium and wider: the six groups, then More. */
    val rail: List<FotNavGroup> = listOf(
        FotNavGroup.HOME, FotNavGroup.TRADE, FotNavGroup.INTELLIGENCE, FotNavGroup.RESEARCH,
        FotNavGroup.STRATEGY, FotNavGroup.PORTFOLIO_RISK, FotNavGroup.MORE,
    )

    /** Compact: five slots (`05 §1.1`). */
    val bottom: List<FotNavGroup> = listOf(FotNavGroup.HOME, FotNavGroup.TRADE, FotNavGroup.INTELLIGENCE, FotNavGroup.RESEARCH, FotNavGroup.MORE)

    private val byGroup: Map<DestinationGroup, FotNavGroup> = FotNavGroup.entries.mapNotNull { g -> g.group?.let { it to g } }.toMap()

    /** The catalog destination a route belongs to, or null for hubs and unknown routes. */
    fun destinationFor(route: String?): FotDestination? = when (val r = FotDestinations.resolveRoute(route)) {
        is RouteResolution.Resolved -> r.destination
        else -> null
    }

    /**
     * The nav group a route belongs to. System destinations and the More hub belong to More: on
     * the rail they have no group of their own; System is reached from the top bar and the palette.
     */
    fun groupFor(route: String?): FotNavGroup? {
        if (route == null) return null
        if (route == FotNavGroup.MORE.landingRoute) return FotNavGroup.MORE
        val destination = destinationFor(route) ?: return null
        return byGroup[destination.group] ?: FotNavGroup.MORE
    }

    /** The highlighted item for a route: on Compact, groups that are not in the bar highlight More. */
    fun selectedFor(route: String?, compact: Boolean): FotNavGroup? {
        val g = groupFor(route) ?: return null
        val items = if (compact) bottom else rail
        return if (g in items) g else FotNavGroup.MORE
    }

    /**
     * Breadcrumbs for drill-downs in Research and Strategy (`05 §4`): group › destination › detail.
     * Empty on a group's landing route and outside those two groups.
     */
    fun breadcrumbs(route: String?): List<FotBreadcrumb> {
        val destination = destinationFor(route) ?: return emptyList()
        val group = byGroup[destination.group] ?: return emptyList()
        if (group != FotNavGroup.RESEARCH && group != FotNavGroup.STRATEGY) return emptyList()
        if (route == group.landingRoute) return emptyList()
        val crumbs = mutableListOf(FotBreadcrumb(group.label, group.landingRoute), FotBreadcrumb(destination.title, destination.route?.takeIf { '{' !in it }))
        val detail = route?.substringAfterLast('/', "")?.takeIf { route.contains('/') && it.isNotBlank() && !it.startsWith("{") }
        if (detail != null) crumbs += FotBreadcrumb(detail, null)
        return crumbs.mapIndexed { i, c -> if (i == crumbs.lastIndex) c.copy(route = null) else c }
    }
}

/** One breadcrumb; [route] is null for the current (last) crumb. */
data class FotBreadcrumb(val label: String, val route: String?)

// ------------------------------------------------------------------ shell status

/** Where the active chart's data comes from. */
enum class ShellDataSource { SYNTHETIC, FIXTURE, HISTORICAL, DELAYED, LIVE, UNKNOWN }

enum class ShellDataQuality(val label: String) { GOOD("GOOD"), DEGRADED("DEGRADED"), UNKNOWN("UNKNOWN") }

enum class ShellFeedMode(val label: String) { DEMO("Demo feed"), REPLAY("Replay"), STREAMING("Streaming"), NOT_CONNECTED("Not connected"), UNKNOWN("Unknown") }

/** Risk Engine state as the shell shows it; the Risk Engine has the final veto. */
enum class ShellRiskState(val label: String) { PASS("PASS"), WARNING("WARNING"), BLOCKED("BLOCKED"), UNKNOWN("UNKNOWN") }

enum class ShellPaperSession(val label: String) { RUNNING("running"), PAUSED("paused"), IDLE("idle"), UNKNOWN("unknown") }

/** Names match `FotProvenance` in the design system, which renders them. */
enum class ShellProvenance { LIVE, DELAYED, HISTORICAL, SYNTHETIC, FIXTURE, UNKNOWN }

/**
 * V5 N02: everything the global top bar and status bar show (prompt §9). Read-only: built from the
 * existing controllers; the shell never writes back. A failing source is UNKNOWN, never omitted.
 */
data class ShellStatus(
    val dataSource: ShellDataSource = ShellDataSource.UNKNOWN,
    val dataQuality: ShellDataQuality = ShellDataQuality.UNKNOWN,
    val feedMode: ShellFeedMode = ShellFeedMode.UNKNOWN,
    val riskState: ShellRiskState = ShellRiskState.UNKNOWN,
    val paperSession: ShellPaperSession = ShellPaperSession.UNKNOWN,
    val jobs: Int = 0,
    val notifications: Int = 0,
    val instrument: String? = null,
    val timeframe: String? = null,
    val sourceLabel: String? = null,
    /** True only when the feed itself proved a licensed, connected live stream. */
    val liveVerified: Boolean = false,
) {
    val provenance: ShellProvenance get() = ShellProvenancePolicy.provenance(dataSource, feedMode, liveVerified)

    companion object {
        val UNKNOWN = ShellStatus()
    }
}

object ShellProvenancePolicy {
    /**
     * The one provenance the shell may show. SYNTHETIC and FIXTURE can never become LIVE or
     * DELAYED, whatever the feed mode or flags say (prompt §10). LIVE needs a LIVE source, a
     * streaming feed and verification; a LIVE or DELAYED claim without them is UNKNOWN.
     */
    fun provenance(source: ShellDataSource, feedMode: ShellFeedMode, liveVerified: Boolean): ShellProvenance = when (source) {
        ShellDataSource.SYNTHETIC -> ShellProvenance.SYNTHETIC
        ShellDataSource.FIXTURE -> ShellProvenance.FIXTURE
        ShellDataSource.HISTORICAL -> ShellProvenance.HISTORICAL
        ShellDataSource.DELAYED -> if (liveVerified && feedMode == ShellFeedMode.STREAMING) ShellProvenance.DELAYED else ShellProvenance.UNKNOWN
        ShellDataSource.LIVE -> if (liveVerified && feedMode == ShellFeedMode.STREAMING) ShellProvenance.LIVE else ShellProvenance.UNKNOWN
        ShellDataSource.UNKNOWN -> ShellProvenance.UNKNOWN
    }
}

/** Text for the global status bar and the notification badge; pure so it is unit-tested. */
object ShellStatusText {
    const val MAX_COUNT = 99

    fun count(n: Int): String = when {
        n <= 0 -> ""
        n > MAX_COUNT -> "$MAX_COUNT+"
        else -> n.toString()
    }

    fun data(s: ShellStatus): String = buildString {
        append("DATA ")
        append(s.sourceLabel ?: s.provenance.name)
        append(" · ")
        append(s.feedMode.label)
        append(" · ")
        append(s.dataQuality.label)
        if (s.provenance != ShellProvenance.LIVE) append(" · NO LIVE TRADING")
    }

    fun risk(s: ShellStatus): String = "RISK ${s.riskState.label}"

    fun paper(s: ShellStatus): String = "PAPER ${s.paperSession.label} (simulated)"

    fun jobs(s: ShellStatus): String = if (s.jobs > 0) "JOBS ${count(s.jobs)}" else "JOBS idle"

    fun instrument(s: ShellStatus): String = listOfNotNull(s.instrument ?: "No instrument", s.timeframe).joinToString(" · ")
}
