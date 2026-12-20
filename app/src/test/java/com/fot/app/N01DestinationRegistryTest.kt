@file:Suppress("DEPRECATION")

package com.fot.app

import com.fot.core.designsystem.components.FotTopDestination
import com.fot.core.model.FotDestinations
import com.fot.core.model.FotScreen
import com.fot.core.model.RouteResolution
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.feature.autonomous.QuantDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * V5 N01: every route the NavHost declares, every legacy screen id and every legacy enum view
 * resolves through the destination catalog. The 25-screen assertion in NavigationAndShellTest is
 * kept unchanged (V5-DEC-03 is undecided); this test adds "all 25 legacy ids resolve".
 */
class N01DestinationRegistryTest {
    private fun navHostRoutes(): List<String> {
        val src = File("src/main/java/com/fot/app/FotApp.kt").readText()
        val terminal = Regex("""TERMINAL_ROUTE\s*=\s*"([^"]+)"""").find(src)!!.groupValues[1]
        val literal = Regex("""composable\("([^"]+)"\)""").findAll(src).map { it.groupValues[1] }.toList()
        val viaConst = if (Regex("""composable\(TERMINAL_ROUTE\)""").containsMatchIn(src)) listOf(terminal) else emptyList()
        return viaConst + literal
    }

    @Test fun every_nav_host_route_resolves_to_a_destination_or_the_more_hub() {
        val routes = navHostRoutes()
        // V5 N03: two route templates were added, `terminal/{workspace}` (Unified Terminal workspaces) and
        // `quant-os/{section}`, so the NavHost declares 33 routes (was 31).
        assertEquals("NavHost declares 33 routes (05 §3 / N01 acceptance 2, plus the two N03 templates)", 33, routes.size)
        assertEquals(routes.size, routes.toSet().size)
        routes.forEach { route ->
            val res = FotDestinations.resolveRoute(route)
            assertTrue("$route -> $res", res is RouteResolution.Resolved || res is RouteResolution.Hub)
        }
        // V5 N03: the catalog's `terminal/<workspace>` destination routes are served by the NavHost's
        // `terminal/{workspace}` template rather than declared one by one; every other route is declared as is.
        val workspaceRoutes = FotDestinations.knownRoutes.filter { it.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX) && '{' !in it }.toSet()
        assertEquals(7, workspaceRoutes.size)
        assertTrue("terminal/{workspace}" in routes)
        assertEquals(FotDestinations.knownRoutes - workspaceRoutes, routes.toSet())
    }

    @Test fun all_25_legacy_screen_ids_resolve() {
        assertEquals(25, FotScreen.entries.size)
        FotScreen.entries.forEach { assertNotNull(it.id, FotDestinations.forLegacyId(it.id)) }
    }

    @Test fun legacy_enum_views_resolve_through_the_catalog() {
        FotTopDestination.entries.forEach { top ->
            val res = top.destination
            assertTrue("$top -> $res", res is RouteResolution.Resolved || res is RouteResolution.Hub)
        }
        assertEquals("advanced-chart-workspace", (FotTopDestination.WORKSPACE.destination as RouteResolution.Resolved).destination.id)
        QuantDestination.entries.forEach { assertNotNull("quant-os#${it.tag}", it.destination) }
        InstitutionalWorkspace.entries.forEach { assertNotNull("institutional-terminal#${it.tag}", it.destination) }
        assertEquals("backtesting-lab", QuantDestination.BACKTEST_LAB.destination!!.id)
        assertEquals("trading-focus", InstitutionalWorkspace.TRADING_FOCUS.destination!!.id)
    }
}
