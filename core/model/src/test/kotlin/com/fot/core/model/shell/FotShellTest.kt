package com.fot.core.model.shell

import com.fot.core.model.DestinationGroup
import com.fot.core.model.FotDestinations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FotShellTest {
    /** V5-DEC-10: exactly three main destinations, the same on every width. */
    @Test
    fun thereAreExactlyThreeMainScreens() {
        assertEquals(listOf("Chart", "Research", "Settings"), FotNavGroups.items.map { it.label })
        assertEquals("every area belongs to one screen", DestinationGroup.entries, FotNavGroups.items.flatMap { it.groups }.sorted())
    }

    @Test
    fun everyScreenLandsInItselfAndEveryRouteBelongsToAScreenOrThePanel() {
        FotNavGroup.entries.forEach { g ->
            val d = FotNavGroups.destinationFor(g.landingRoute)
            assertNotNull("${g.key} lands on a catalog route", d)
            assertTrue("${g.key} lands inside itself", d!!.group in g.groups)
        }
        FotDestinations.all.filter { it.route != null }.forEach { d ->
            assertTrue(d.id, d.group in FotNavGroups.groupFor(d.route)!!.groups)
        }
        assertEquals(FotNavGroup.CHART, FotNavGroups.groupFor("institutional-terminal"))
        assertEquals(FotNavGroup.RESEARCH, FotNavGroups.groupFor("quant-os"))
        assertEquals(FotNavGroup.RESEARCH, FotNavGroups.groupFor("signals/SIG-1"))
        assertEquals(FotNavGroup.RESEARCH, FotNavGroups.groupFor("research/paper_trading"))
        assertEquals(FotNavGroup.RESEARCH, FotNavGroups.groupFor("memory/saved_research"))
        assertEquals(FotNavGroup.SETTINGS, FotNavGroups.groupFor("settings"))
        assertEquals(null, FotNavGroups.groupFor("nowhere"))
    }

    @Test
    fun savedLayoutsOfTheChartKeepTheirName() {
        assertEquals("TRADE", FotNavGroup.CHART.layoutKey)
        assertEquals(3, FotNavGroup.entries.map { it.layoutKey }.toSet().size)
    }

    @Test
    fun breadcrumbsOnlyForPagesOutsideTheSections() {
        assertEquals(listOf("Research", "Strategy Builder"), FotNavGroups.breadcrumbs("strategy-builder").map { it.label })
        assertEquals("research/discovery", FotNavGroups.breadcrumbs("strategy-builder").first().route)
        assertEquals(null, FotNavGroups.breadcrumbs("strategy-builder").last().route)
        for (route in listOf("terminal", "research/backtest_lab", "memory/knowledge", "settings", "nowhere")) assertTrue(route, FotNavGroups.breadcrumbs(route).isEmpty())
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
    fun failingSourcesShowUnknownNeverOmitted() {
        val s = ShellStatus.UNKNOWN
        assertEquals(ShellProvenance.UNKNOWN, s.provenance)
        assertEquals("RISK UNKNOWN", ShellStatusText.risk(s))
        assertTrue(ShellStatusText.data(s).contains("UNKNOWN"))
        assertTrue(ShellStatusText.data(s).contains("NO LIVE TRADING"))
        assertEquals("No instrument", ShellStatusText.instrument(s))
        assertEquals("JOBS idle", ShellStatusText.jobs(s))
        assertEquals("JOBS 1", ShellStatusText.jobs(s.copy(jobs = 1)))
        assertEquals("PAPER unknown (simulated)", ShellStatusText.paper(s))
    }
}
