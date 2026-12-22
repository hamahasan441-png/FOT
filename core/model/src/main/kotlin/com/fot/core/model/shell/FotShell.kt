package com.fot.core.model.shell

import com.fot.core.model.DestinationGroup
import com.fot.core.model.FotDestination
import com.fot.core.model.FotDestinations
import com.fot.core.model.RouteResolution

/**
 * The four main screens (Phase 11). The phone bar and the rail show exactly these. Settings is a
 * panel over the screen that is open, so it is no item here.
 */
enum class FotNavGroup(
    val key: String, val label: String, val landingRoute: String, val group: DestinationGroup,
    /** Name under which saved layouts and the last session are stored. The chart keeps the name of earlier versions. */
    val layoutKey: String,
) {
    CHART("chart", "Chart", "terminal", DestinationGroup.CHART, "TRADE"),
    MASTER_AI("master-ai", "Master AI", "master-ai/ai_intelligence", DestinationGroup.MASTER_AI, "MASTER_AI"),
    RESEARCH("research", "Research", "research/discovery", DestinationGroup.RESEARCH, "RESEARCH"),
    MEMORY("memory", "Memory", "memory/knowledge", DestinationGroup.MEMORY, "MEMORY"),
}

object FotNavGroups {
    /** The same four items on every width. */
    val items: List<FotNavGroup> = FotNavGroup.entries

    private val byGroup: Map<DestinationGroup, FotNavGroup> = FotNavGroup.entries.associateBy { it.group }

    /** The catalog destination a route belongs to, or null for unknown routes. */
    fun destinationFor(route: String?): FotDestination? = when (val r = FotDestinations.resolveRoute(route)) {
        is RouteResolution.Resolved -> r.destination
        else -> null
    }

    /** The main screen a route belongs to, or null for the Settings panel and unknown routes. */
    fun groupFor(route: String?): FotNavGroup? = destinationFor(route)?.let { byGroup[it.group] }

    /**
     * Breadcrumbs for the pages that stand outside the sections of a screen (the strategy builder and
     * the chart templates): screen › page. Empty everywhere else, because the sections have their own row.
     */
    fun breadcrumbs(route: String?): List<FotBreadcrumb> {
        val destination = destinationFor(route) ?: return emptyList()
        val group = byGroup[destination.group] ?: return emptyList()
        if (group == FotNavGroup.CHART || route.orEmpty().substringBefore('/') in SECTION_SCREENS) return emptyList()
        return listOf(FotBreadcrumb(group.label, group.landingRoute), FotBreadcrumb(destination.title, null))
    }

    private val SECTION_SCREENS = FotDestinations.SECTION_PREFIXES.keys.map { it.removeSuffix("/") }.toSet()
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

/** Text for the global status bar; pure so it is unit-tested. */
object ShellStatusText {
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

    fun jobs(s: ShellStatus): String = if (s.jobs > 0) "JOBS ${s.jobs}" else "JOBS idle"

    fun instrument(s: ShellStatus): String = listOfNotNull(s.instrument ?: "No instrument", s.timeframe).joinToString(" · ")
}
