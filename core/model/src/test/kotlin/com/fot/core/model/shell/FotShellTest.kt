package com.fot.core.model.shell

import com.fot.core.model.DestinationGroup
import com.fot.core.model.FotDestinations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FotShellTest {
    @Test
    fun phoneBarHasFiveSlotsAndTheRailHasTheSixGroupsPlusMore() {
        assertEquals(listOf("home", "trade", "intelligence", "research", "more"), FotNavGroups.bottom.map { it.key })
        assertEquals(5, FotNavGroups.bottom.size)
        val railGroups = FotNavGroups.rail.mapNotNull { it.group }.toSet()
        assertEquals(DestinationGroup.entries.toSet() - DestinationGroup.SYSTEM, railGroups)
        assertEquals(FotNavGroup.MORE, FotNavGroups.rail.last())
    }

    @Test
    fun everyGroupLandsOnACatalogRouteAndEveryRoutedDestinationHasAGroup() {
        FotNavGroup.entries.filter { it != FotNavGroup.MORE }.forEach { g ->
            val d = FotNavGroups.destinationFor(g.landingRoute)
            assertNotNull("${g.key} lands on a catalog route", d)
            assertEquals("${g.key} lands inside its own group", g.group, d!!.group)
        }
        FotDestinations.all.mapNotNull { it.route }.forEach { route ->
            assertNotNull("route $route has a nav group", FotNavGroups.groupFor(route))
        }
        assertEquals(FotNavGroup.TRADE, FotNavGroups.groupFor("institutional-terminal"))
        assertEquals(FotNavGroup.TRADE, FotNavGroups.groupFor("quant-os"))
        assertEquals(FotNavGroup.INTELLIGENCE, FotNavGroups.groupFor("signals/SIG-1"))
        assertEquals(FotNavGroup.MORE, FotNavGroups.groupFor("settings"))
        assertEquals(FotNavGroup.MORE, FotNavGroups.groupFor("more"))
    }

    @Test
    fun compactHighlightsMoreForGroupsThatAreNotInTheBar() {
        assertEquals(FotNavGroup.MORE, FotNavGroups.selectedFor("virtual", compact = true))
        assertEquals(FotNavGroup.PORTFOLIO_RISK, FotNavGroups.selectedFor("virtual", compact = false))
        assertEquals(FotNavGroup.MORE, FotNavGroups.selectedFor("strategy-builder", compact = true))
        assertEquals(FotNavGroup.RESEARCH, FotNavGroups.selectedFor("backtesting", compact = true))
    }

    @Test
    fun breadcrumbsOnlyForResearchAndStrategyDrillDowns() {
        assertEquals(listOf("Research", "Backtesting Laboratory"), FotNavGroups.breadcrumbs("backtesting").map { it.label })
        assertEquals("research", FotNavGroups.breadcrumbs("backtesting").first().route)
        assertEquals(null, FotNavGroups.breadcrumbs("backtesting").last().route)
        assertEquals(listOf("Strategy", "Strategy Comparison", "STRAT-7"), FotNavGroups.breadcrumbs("strategies/STRAT-7").map { it.label })
        assertTrue(FotNavGroups.breadcrumbs("research").isEmpty())
        assertTrue(FotNavGroups.breadcrumbs("dashboard").isEmpty())
        assertTrue(FotNavGroups.breadcrumbs("virtual").isEmpty())
    }

    /** Prompt §10: SYNTHETIC can never render LIVE, whatever the other fields say. */
    @Test
    fun syntheticOrFixtureSourceNeverRendersLiveOrDelayed() {
        for (mode in ShellFeedMode.entries) for (verified in listOf(false, true)) {
            for (src in listOf(ShellDataSource.SYNTHETIC, ShellDataSource.FIXTURE, ShellDataSource.HISTORICAL, ShellDataSource.UNKNOWN)) {
                val p = ShellStatus(dataSource = src, feedMode = mode, liveVerified = verified).provenance
                assertNotEquals("$src/$mode/$verified", ShellProvenance.LIVE, p)
                assertNotEquals("$src/$mode/$verified", ShellProvenance.DELAYED, p)
            }
            assertEquals(ShellProvenance.SYNTHETIC, ShellStatus(dataSource = ShellDataSource.SYNTHETIC, feedMode = mode, liveVerified = verified).provenance)
        }
    }

    @Test
    fun liveNeedsALiveStreamingVerifiedSourceOtherwiseUnknown() {
        assertEquals(ShellProvenance.LIVE, ShellProvenancePolicy.provenance(ShellDataSource.LIVE, ShellFeedMode.STREAMING, true))
        assertEquals(ShellProvenance.UNKNOWN, ShellProvenancePolicy.provenance(ShellDataSource.LIVE, ShellFeedMode.STREAMING, false))
        assertEquals(ShellProvenance.UNKNOWN, ShellProvenancePolicy.provenance(ShellDataSource.LIVE, ShellFeedMode.REPLAY, true))
        assertEquals(ShellProvenance.UNKNOWN, ShellProvenancePolicy.provenance(ShellDataSource.DELAYED, ShellFeedMode.NOT_CONNECTED, true))
    }

    @Test
    fun failingSourcesShowUnknownNeverOmittedAndCountsOverflow() {
        val s = ShellStatus.UNKNOWN
        assertEquals(ShellProvenance.UNKNOWN, s.provenance)
        assertEquals("RISK UNKNOWN", ShellStatusText.risk(s))
        assertTrue(ShellStatusText.data(s).contains("UNKNOWN"))
        assertTrue(ShellStatusText.data(s).contains("NO LIVE TRADING"))
        assertEquals("No instrument", ShellStatusText.instrument(s))
        assertEquals("", ShellStatusText.count(0))
        assertEquals("7", ShellStatusText.count(7))
        assertEquals("99+", ShellStatusText.count(1_000))
        assertEquals("PAPER unknown (simulated)", ShellStatusText.paper(s))
    }
}
