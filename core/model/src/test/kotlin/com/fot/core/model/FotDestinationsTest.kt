package com.fot.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5 N01: catalog completeness, uniqueness and legacy resolution. */
@Suppress("DEPRECATION")
class FotDestinationsTest {
    private val all = FotDestinations.all

    /** Phase 11: exactly four main screens and one Settings panel. The old main dashboard (number 1) has no screen of its own. */
    @Test fun the_catalog_has_four_screens_and_the_settings_panel() {
        assertEquals((2..33).toList(), all.map { it.number }.sorted())
        val expectedGroups = mapOf(
            DestinationGroup.CHART to setOf(2, 3, 4, 5, 6, 7, 8, 9, 23),
            DestinationGroup.MASTER_AI to setOf(10, 11, 22),
            DestinationGroup.RESEARCH to setOf(12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 26, 32, 33),
            DestinationGroup.MEMORY to setOf(24, 25, 31),
            DestinationGroup.SETTINGS to setOf(27, 28, 29, 30),
        )
        assertEquals(expectedGroups, all.groupBy({ it.group }, { it.number }).mapValues { it.value.toSet() })
        assertEquals("what does not exist is PLANNED", setOf(13, 21, 30), all.filter { it.status == DestinationStatus.PLANNED }.map { it.number }.toSet())
    }

    @Test fun ids_routes_legacy_ids_and_surfaces_are_unique() {
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertTrue(all.all { Regex("^[a-z0-9]+(-[a-z0-9]+)*$").matches(it.id) })
        val routes = all.flatMap { listOfNotNull(it.route) + it.legacyRoutes }
        assertEquals(routes.size, routes.toSet().size)
        val legacyIds = all.flatMap { it.legacyIds }
        assertEquals(legacyIds.size, legacyIds.toSet().size)
        val surfaces = all.flatMap { it.legacySurfaces }
        assertEquals(surfaces.size, surfaces.toSet().size)
    }

    @Test fun planned_and_section_destinations_are_not_navigable_and_have_no_deep_link() {
        all.forEach { d ->
            assertEquals(d.id, d.route != null, d.navigable)
            assertEquals(d.id, d.route?.let { "fot://$it" }, d.deepLinkPattern)
            if (d.status == DestinationStatus.PLANNED) assertFalse(d.navigable)
            if (!d.navigable) assertTrue("${d.id} explains where it lives today", d.note.isNotBlank())
        }
    }

    @Test fun all_25_legacy_screen_ids_and_routes_resolve() {
        assertEquals(25, FotScreen.entries.size)
        FotScreen.entries.forEach { screen ->
            assertNotNull(screen.id, FotDestinations.forLegacyId(screen.id))
            val dst = FotDestinations.forLegacyId(screen.id)!!
            assertEquals(dst, screen.destination)
            val res = FotDestinations.resolveRoute(screen.route)
            assertTrue("${screen.route} -> $res", res is RouteResolution.Resolved)
            assertEquals(screen.id, dst, (res as RouteResolution.Resolved).destination)
        }
    }

    @Test fun parameterised_routes_resolve_with_validated_params() {
        val r = FotDestinations.resolveRoute("signals/SIG-EURUSD-001") as RouteResolution.Resolved
        assertEquals("ai-command-center", r.destination.id)
        assertEquals(mapOf("signalId" to "SIG-EURUSD-001"), r.params)
        assertTrue(r.legacy)
        val p = FotDestinations.resolveRoute("virtual/positions/POS-1") as RouteResolution.Resolved
        assertEquals("paper-trading-terminal", p.destination.id)
        assertTrue(p.legacy)
        val template = FotDestinations.resolveRoute("strategies/{strategyId}") as RouteResolution.Resolved
        assertEquals("strategy-comparison", template.destination.id)
        assertTrue(template.params.isEmpty())
    }

    @Test fun unknown_routes_and_bad_params_open_the_chart_with_a_notice() {
        for (bad in listOf("nowhere", "", "   ", "signals/../../etc", "signals/<script>", "signals/" + "x".repeat(65), "virtual/unknown/1", "/")) {
            val res = FotDestinations.resolveRoute(bad)
            assertTrue("$bad -> $res", res is RouteResolution.Fallback)
            res as RouteResolution.Fallback
            assertEquals(FotDestinations.HOME, res.destination)
            assertTrue(res.notice.endsWith("opened the chart."))
        }
        assertTrue(FotDestinations.resolveRoute(null) is RouteResolution.Fallback)
        assertTrue("the More hub is gone", FotDestinations.resolveRoute("more") is RouteResolution.Fallback)
    }

    @Test fun deep_links_resolve_through_the_same_table() {
        val r = FotDestinations.resolveDeepLink("fot://risk") as RouteResolution.Resolved
        assertEquals("risk-management-center", r.destination.id)
        val q = FotDestinations.resolveDeepLink("fot://signals/SIG-1?ref=notification") as RouteResolution.Resolved
        assertEquals("SIG-1", q.params["signalId"])
        val bad = FotDestinations.resolveDeepLink("https://example.com/risk") as RouteResolution.Fallback
        assertEquals("https://example.com/risk", bad.requested)
        val unknown = FotDestinations.resolveDeepLink("fot://nope") as RouteResolution.Fallback
        assertEquals("fot://nope", unknown.requested)
        all.filter { it.navigable && '{' !in it.route!! }.forEach { d ->
            assertEquals(d, (FotDestinations.resolveDeepLink(d.deepLinkPattern) as RouteResolution.Resolved).destination)
        }
    }

    @Test fun lookups_by_id_and_surface() {
        assertEquals("Backtesting Laboratory", FotDestinations.byId("backtesting-lab")!!.title)
        assertNull(FotDestinations.byId("nope"))
        assertEquals("backtesting-lab", FotDestinations.forQuantDestinationTag("backtest_lab")!!.id)
        assertEquals("footprint-terminal", FotDestinations.forInstitutionalWorkspaceTag("footprint")!!.id)
        assertNull(FotDestinations.forSurface("quant-os#missing"))
    }

    @Test fun resolution_is_stateless_so_restored_back_stacks_resolve_identically() {
        val routes = FotDestinations.knownRoutes.toList()
        assertEquals(routes.map(FotDestinations::resolveRoute), routes.map(FotDestinations::resolveRoute))
    }

    @Test fun every_old_route_has_a_screen_of_today() {
        val expected = mapOf(
            "dashboard" to "terminal", "workspace" to "terminal", "chart" to "terminal", "market-watch" to "terminal",
            "replay" to "terminal/replay", "institutional-terminal" to "terminal/focus", "terminal/footprint" to "terminal/footprint",
            "quant-os" to "master-ai/ai_intelligence", "intelligence" to "master-ai/ai_intelligence", "signals" to "master-ai/ai_intelligence",
            "signals/SIG-1" to "master-ai/ai_intelligence", "risk" to "master-ai/risk",
            "research" to "research/discovery", "backtesting" to "research/backtest_lab", "strategies" to "research/strategy_lab",
            "strategies/STRAT-1" to "research/strategy_lab", "virtual" to "research/paper_trading", "virtual/orders/O-1" to "research/paper_trading",
            "virtual/history" to "research/paper_trading", "data-providers" to "research/research_data",
            "learning" to "memory/history_reports", "performance" to "memory/history_reports",
            "settings" to "settings", "ai-providers" to "settings", "brokers" to "settings", "backup-audit" to "settings", "alerts" to "settings",
            "strategy-builder" to "strategy-builder", "chart-templates" to "chart-templates",
            // The sections of the earlier Quant OS screen keep their section.
            "quant-os/live_chart" to "terminal", "quant-os/settings" to "settings", "quant-os/learning_center" to "memory/learning_center",
            "quant-os/template_studio" to "research/template_studio", "quant-os/backtest_lab" to "research/backtest_lab",
        )
        expected.forEach { (old, now) -> assertEquals(old, now, FotDestinations.currentRoute(old)) }
        assertNull(FotDestinations.currentRoute("more"))
        assertNull(FotDestinations.currentRoute(null))
        FotDestinations.knownRoutes.filter { '{' !in it }.forEach { route ->
            val now = FotDestinations.currentRoute(route)
            assertNotNull(route, now)
            assertEquals("$route -> $now stays where it is", now, FotDestinations.currentRoute(now))
        }
    }

    @Test fun a_section_opens_only_on_its_own_screen() {
        assertEquals("backtesting-lab", (FotDestinations.resolveRoute("research/backtest_lab") as RouteResolution.Resolved).destination.id)
        for (bad in listOf("research/knowledge", "memory/backtest_lab", "master-ai/settings", "research/nope", "research/../x", "memory/<b>")) {
            assertTrue(bad, FotDestinations.resolveRoute(bad) is RouteResolution.Fallback)
        }
    }
}
