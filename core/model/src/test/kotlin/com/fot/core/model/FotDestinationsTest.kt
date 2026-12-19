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

    @Test fun catalog_has_the_30_target_workspaces_in_05_order_with_groups() {
        assertEquals(30, all.size)
        assertEquals((1..30).toList(), all.map { it.number })
        val expectedGroups = mapOf(
            DestinationGroup.HOME to listOf(1),
            DestinationGroup.TRADE to (2..9).toList(),
            DestinationGroup.INTELLIGENCE to listOf(10, 11, 23),
            DestinationGroup.RESEARCH to listOf(12, 13, 14, 15, 16, 24, 25),
            DestinationGroup.STRATEGY to listOf(17, 18, 19),
            DestinationGroup.PORTFOLIO_RISK to listOf(20, 21, 22),
            DestinationGroup.SYSTEM to (26..30).toList(),
        )
        assertEquals(expectedGroups, all.groupBy({ it.group }, { it.number }))
        assertEquals("Historical Intelligence Center", all[12].title)
        assertEquals(DestinationStatus.PLANNED, all[12].status)
        assertEquals("only the genuine gap is PLANNED", listOf(13), all.filter { it.status == DestinationStatus.PLANNED }.map { it.number })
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
        assertEquals("portfolio-intelligence", p.destination.id)
        assertFalse("its own route", p.legacy)
        val template = FotDestinations.resolveRoute("strategies/{strategyId}") as RouteResolution.Resolved
        assertEquals("strategy-comparison", template.destination.id)
        assertTrue(template.params.isEmpty())
    }

    @Test fun unknown_routes_and_bad_params_fall_back_home_with_a_notice() {
        for (bad in listOf("nowhere", "", "   ", "signals/../../etc", "signals/<script>", "signals/" + "x".repeat(65), "virtual/unknown/1", "/")) {
            val res = FotDestinations.resolveRoute(bad)
            assertTrue("$bad -> $res", res is RouteResolution.Fallback)
            res as RouteResolution.Fallback
            assertEquals(FotDestinations.HOME, res.destination)
            assertTrue(res.notice.endsWith("opened Home."))
        }
        assertTrue(FotDestinations.resolveRoute(null) is RouteResolution.Fallback)
        assertEquals(RouteResolution.Hub("more"), FotDestinations.resolveRoute("more"))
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
}
