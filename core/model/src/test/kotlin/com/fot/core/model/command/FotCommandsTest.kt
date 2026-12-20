package com.fot.core.model.command

import com.fot.core.model.DestinationStatus
import com.fot.core.model.FotDestinations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FotCommandsTest {

    private val layers = listOf(FotCommandCatalog.LayerRef("volume", "Volume"), FotCommandCatalog.LayerRef("drawings", "Drawings"))
    private val commands = FotCommandCatalog.build(listOf("EURUSD", "GBPUSD", "BTCUSD"), listOf("M1", "M5", "H1", "D1"), layers)

    @Test
    fun everyNavigableCatalogDestinationHasAnEnabledCommandAndPlannedOnesAreDisabled() {
        for (d in FotDestinations.all) {
            val c = commands.single { it.id == "go:${d.id}" }
            val navigable = d.route != null && '{' !in d.route!!
            if (d.status == DestinationStatus.PLANNED) {
                assertFalse("${d.id} is PLANNED", c.enabled)
                assertTrue(c.status!!.startsWith("Planned"))
            } else {
                assertEquals(d.id, navigable, c.enabled)
            }
            if (c.enabled) assertEquals(FotCommandAction.Navigate(d.id, d.route!!), c.action)
            if (!c.enabled) assertTrue("${d.id} explains why", !c.status.isNullOrBlank())
        }
    }

    @Test
    fun noCommandCrossesTheProductBoundary() {
        val forbidden = listOf("live order", "place order", "broker", "execute trade", "real money", "promote", "go live")
        commands.forEach { c ->
            forbidden.forEach { f -> assertFalse("${c.title} contains '$f'", c.title.lowercase().contains(f) && c.enabled) }
        }
        // Integration Management (brokerage shown as PROHIBITED) is a navigation target, not an action.
        assertTrue(commands.none { it.action !is FotCommandAction.Navigate && it.title.contains("broker", ignoreCase = true) })
    }

    @Test
    fun rankingPrefersPrefixThenWordThenSubstringThenSubsequence() {
        val r = FotCommandRanker.rank(commands, "back")
        assertEquals("go:backtesting-lab", r.first().id)
        assertTrue(FotCommandRanker.rank(commands, "bt lab").any { it.id == "go:backtesting-lab" })
        assertEquals("instrument:EURUSD", FotCommandRanker.rank(commands, "eurusd").first().id)
        assertEquals("timeframe:H1", FotCommandRanker.rank(commands, "h1").first().id)
        assertEquals("layer:volume", FotCommandRanker.rank(commands, "volume").first().id)
        assertTrue(FotCommandRanker.rank(commands, "zzzzqqq").isEmpty())
        // Enabled outranks disabled at equal match strength.
        val hist = FotCommandRanker.rank(commands, "historical")
        assertEquals("go:historical-intelligence-center", hist.first().id)
    }

    @Test
    fun recentsLeadAnEmptyQueryAndBoostMatches() {
        val recents = listOf("action:settings", "timeframe:D1")
        val empty = FotCommandRanker.rank(commands, "", recents)
        assertEquals(listOf("action:settings", "timeframe:D1"), empty.take(2).map { it.id })
        assertEquals(commands.size, FotCommandRanker.rank(commands, "", recents, limit = 1_000).size)
        val set = FotCommandRanker.rank(commands, "set timeframe", listOf("timeframe:D1"))
        assertEquals("timeframe:D1", set.first().id)
    }

    @Test
    fun recentCommandsAreBoundedDedupedAndMostRecentFirst() {
        val r = RecentCommands()
        repeat(30) { r.record("c$it") }
        assertEquals(RecentCommands.MAX, r.items.size)
        assertEquals("c29", r.items.first())
        r.record("c15")
        assertEquals("c15", r.items.first())
        assertEquals(r.items.distinct(), r.items)
        assertEquals(listOf("a", "b"), RecentCommands(listOf("a", "a", "b")).items)
    }

    @Test
    fun runCardIdsAreValidatedNeverTreatedAsRoutes() {
        assertEquals("v4-abc123def456", RunCardIds.parse("run card v4-abc123def456"))
        assertEquals("vbt-1f2e3d", RunCardIds.parse("rc: vbt-1f2e3d"))
        assertEquals("r04-0123456789abcdef", RunCardIds.parse("r04-0123456789abcdef"))
        assertEquals("custom.id_1", RunCardIds.parse("Run Card custom.id_1"))
        for (bad in listOf("", "run card", "run card ../settings", "rc: a b", "fot://settings", "javascript:alert(1)", "run backtest", "settings", "rc: x", "run card " + "a".repeat(70))) {
            assertNull("'$bad' must not parse", RunCardIds.parse(bad))
        }
        val cmd = FotCommandCatalog.runCardCommand("run card v4-abc123")!!
        assertEquals(FotCommandAction.OpenRunCard("v4-abc123"), cmd.action)
        assertNull(FotCommandCatalog.runCardCommand("go to research"))
    }

    @Test
    fun shortcutsCoverThePaletteHelpAndTerminalKeys() {
        val keys = FotShortcuts.all.map { it.keys }
        assertTrue(keys.containsAll(listOf(FotShortcuts.PALETTE, FotShortcuts.SHORTCUTS, FotShortcuts.CLOSE, "[ ]", "R", "← →", "+ −")))
        assertEquals(FotShortcuts.SHORTCUTS, commands.single { it.id == "action:shortcuts" }.shortcut)
    }

    /** Prompt §11: filtering 200 commands per keystroke < 16 ms on the JVM. Reported, and asserted on the median. */
    @Test
    fun filtering200CommandsPerKeystrokeIsFast() {
        val many = FotCommandCatalog.build(
            instruments = (1..120).map { "SYM$it" },
            timeframes = listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1"),
            chartLayers = (1..40).map { FotCommandCatalog.LayerRef("layer_$it", "Layer number $it") },
        )
        assertTrue(many.size >= 200)
        val typed = "go to backtesting laboratory"
        repeat(200) { FotCommandRanker.rank(many, typed.take(1 + it % typed.length)) } // warm-up
        val times = ArrayList<Long>()
        repeat(5) {
            for (i in 1..typed.length) {
                val t0 = System.nanoTime()
                FotCommandRanker.rank(many, typed.take(i), listOf("action:settings"))
                times.add(System.nanoTime() - t0)
            }
        }
        times.sort()
        val medianMs = times[times.size / 2] / 1e6
        val p95Ms = times[(times.size * 95) / 100] / 1e6
        val t0 = System.nanoTime()
        val opened = FotCommandRanker.rank(FotCommandCatalog.build((1..120).map { "SYM$it" }, listOf("H1"), emptyList()), "")
        val openMs = (System.nanoTime() - t0) / 1e6
        println("N04 palette: ${many.size} commands, per-keystroke median %.3f ms, p95 %.3f ms; open (catalog build + empty rank) %.3f ms".format(medianMs, p95Ms, openMs))
        assertTrue(opened.isNotEmpty())
        assertTrue("median $medianMs ms", medianMs < 16.0)
    }
}
