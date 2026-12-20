package com.fot.core.model

import com.fot.core.model.shell.FotNavGroup
import com.fot.core.model.shell.FotNavGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5 N03: one terminal route; workspace routes, legacy aliases and `quant-os/<section>` resolve through the catalog. */
class N03TerminalRoutesTest {

    @Test fun everyTradeWorkspaceHasATerminalWorkspaceRoute() {
        val trade = FotDestinations.all.filter { it.group == DestinationGroup.TRADE }
        assertEquals((2..9).toList(), trade.map { it.number })
        trade.forEach { d ->
            val route = d.route!!
            assertTrue("${d.id} -> $route", route == "terminal" || route.startsWith(FotDestinations.TERMINAL_WORKSPACE_PREFIX))
            val res = FotDestinations.resolveRoute(route) as RouteResolution.Resolved
            assertEquals(d, res.destination)
            assertEquals(false, res.legacy)
            assertEquals(FotNavGroup.TRADE, FotNavGroups.groupFor(route))
        }
        assertEquals("trading-focus", (FotDestinations.resolveRoute("terminal/focus") as RouteResolution.Resolved).destination.id)
        assertEquals("adaptive-dual-hvn", (FotDestinations.resolveRoute("terminal/dualhvn") as RouteResolution.Resolved).destination.id)
    }

    @Test fun legacyTerminalRoutesResolveToTheUnifiedTerminalDestinations() {
        val focus = FotDestinations.resolveRoute("institutional-terminal") as RouteResolution.Resolved
        assertEquals("trading-focus", focus.destination.id)
        assertTrue(focus.legacy)
        for (r in listOf("workspace", "chart", "market-watch", "quant-os")) {
            val res = FotDestinations.resolveRoute(r) as RouteResolution.Resolved
            assertEquals(r, "advanced-chart-workspace", res.destination.id)
            assertTrue(r, res.legacy)
        }
    }

    @Test fun quantOsSectionsResolveToTheirGroupDestination() {
        val expected = mapOf(
            "backtest_lab" to ("backtesting-lab" to FotNavGroup.RESEARCH),
            "ai_intelligence" to ("ai-command-center" to FotNavGroup.INTELLIGENCE),
            "paper_trading" to ("paper-trading-terminal" to FotNavGroup.PORTFOLIO_RISK),
            "template_studio" to ("strategy-builder" to FotNavGroup.STRATEGY),
            "live_chart" to ("advanced-chart-workspace" to FotNavGroup.TRADE),
        )
        expected.forEach { (tag, pair) ->
            val route = "quant-os/$tag"
            val res = FotDestinations.resolveRoute(route) as RouteResolution.Resolved
            assertEquals(route, pair.first, res.destination.id)
            assertEquals(mapOf("section" to tag), res.params)
            assertTrue(res.legacy)
            assertEquals(route, pair.second, FotNavGroups.groupFor(route))
        }
        assertTrue("quant-os/{section}" in FotDestinations.knownRoutes)
    }

    @Test fun unknownOrUnsafeQuantSectionsFallBackHome() {
        for (bad in listOf("quant-os/nope", "quant-os/../x", "quant-os/<b>", "quant-os/")) {
            val res = FotDestinations.resolveRoute(bad)
            assertTrue("$bad -> $res", res is RouteResolution.Fallback || (bad == "quant-os/" && res is RouteResolution.Resolved))
        }
    }
}
