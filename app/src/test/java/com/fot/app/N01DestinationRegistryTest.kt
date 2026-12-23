@file:Suppress("DEPRECATION")

package com.fot.app

import com.fot.core.model.FotDestinations
import com.fot.core.model.FotScreen
import com.fot.core.model.shell.FotNavGroup
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.feature.autonomous.QuantDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V5 N01: every route the NavHost declares, every legacy screen id and every legacy enum view
 * resolves through the destination catalog. The 25-screen assertion in NavigationAndShellTest is
 * kept unchanged (V5-DEC-03 is undecided); this test adds "all 25 legacy ids resolve".
 */
class N01DestinationRegistryTest {
    @Test fun all_25_legacy_screen_ids_resolve() {
        assertEquals(25, FotScreen.entries.size)
        FotScreen.entries.forEach { assertNotNull(it.id, FotDestinations.forLegacyId(it.id)) }
    }

    @Test fun sections_and_chart_workspaces_resolve_through_the_catalog() {
        QuantDestination.entries.forEach { section ->
            assertNotNull(section.tag, section.destination)
            assertEquals("${section.tag} stands on its own screen", section.hub.group, section.destination!!.group)
            assertEquals(section.route, FotDestinations.currentRoute(section.route))
            assertEquals(section, QuantDestination.forRoute(section.route))
        }
        InstitutionalWorkspace.entries.forEach { assertNotNull("institutional-terminal#${it.tag}", it.destination) }
        assertEquals("backtesting-lab", QuantDestination.BACKTEST_LAB.destination!!.id)
        assertEquals("trading-focus", InstitutionalWorkspace.TRADING_FOCUS.destination!!.id)
    }

    /** The first section of a screen is where the catalog says that the screen lands. */
    @Test fun every_screen_lands_on_its_first_section() {
        FotNavGroup.entries.filter { it != FotNavGroup.CHART }.forEach { g ->
            assertEquals(g.landingRoute, QuantDestination.entries.first { it.hub == g }.route)
        }
    }
}
