package com.fot.core.charts.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** V5 C01: label layout never overlaps, keeps priority order and is deterministic. */
class LabelLayoutTest {
    private val bounds = LabelBox(0f, 0f, 400f, 300f)

    private fun c(id: String, y: Float, kind: LabelKind, x: Float = 300f, w: Float = 80f, h: Float = 14f, shift: Float = 0f, priority: Int = 0) =
        LabelCandidate(id, id, w, h, x, y, kind, priority, canShiftY = shift > 0f, maxShiftPx = shift)

    @Test fun higher_priority_wins_a_collision_and_the_loser_is_dropped() {
        val result = LabelLayout.place(listOf(c("structure", 100f, LabelKind.STRUCTURE), c("last", 102f, LabelKind.LAST_PRICE)), bounds)
        assertEquals(listOf("last"), result.placed.map { it.id })
        assertEquals(listOf("structure"), result.dropped)
    }

    @Test fun every_kind_beats_the_next_in_the_documented_order() {
        val kinds = LabelKind.entries
        val result = LabelLayout.place(kinds.reversed().map { c(it.name, 150f, it) }, bounds)
        assertEquals(listOf(LabelKind.LAST_PRICE.name), result.placed.map { it.id })
        assertEquals(kinds.size - 1, result.dropped.size)
    }

    @Test fun shiftable_labels_move_to_the_nearest_free_slot_within_their_limit() {
        val result = LabelLayout.place(listOf(c("last", 100f, LabelKind.LAST_PRICE), c("poc", 101f, LabelKind.POC, shift = 40f)), bounds)
        assertEquals(2, result.placed.size)
        val poc = result.placed.first { it.id == "poc" }
        assertTrue("moved by ≤ 40 px: ${poc.box}", kotlin.math.abs(poc.centerY - 101f) <= 40f + 7f)
        val tight = LabelLayout.place(listOf(c("last", 100f, LabelKind.LAST_PRICE), c("poc", 101f, LabelKind.POC, shift = 3f)), bounds)
        assertEquals(listOf("poc"), tight.dropped)
    }

    @Test fun labels_are_clamped_inside_bounds_and_oversized_labels_dropped() {
        val result = LabelLayout.place(listOf(c("edge", -50f, LabelKind.OTHER, x = 390f), c("huge", 100f, LabelKind.OTHER, w = 500f)), bounds)
        val edge = result.placed.single()
        assertTrue(edge.box.left >= 0f && edge.box.right <= 400f && edge.box.top >= 0f)
        assertEquals(listOf("huge"), result.dropped)
    }

    @Test fun all_candidates_at_the_same_y_keep_exactly_one_per_column() {
        val result = LabelLayout.place((0 until 30).map { c("l$it", 120f, LabelKind.HVN_LVN) }, bounds)
        assertEquals(1, result.placed.size)
        assertEquals(29, result.dropped.size)
        assertEquals("input order breaks ties", "l0", result.placed.single().id)
    }

    /** Acceptance 2: ≥ 1,000 random cases, no two placed labels intersect, every label accounted for. */
    @Test fun property_no_placed_labels_intersect_over_random_cases() {
        val rnd = Random(20261219)
        repeat(1_500) { case ->
            val n = rnd.nextInt(1, 60)
            val b = LabelBox(0f, 0f, rnd.nextInt(120, 1200).toFloat(), rnd.nextInt(80, 900).toFloat())
            val cands = (0 until n).map { i ->
                val w = rnd.nextInt(10, 140).toFloat()
                val h = rnd.nextInt(8, 24).toFloat()
                LabelCandidate(
                    "c$i", "t$i", w, h, rnd.nextFloat() * b.width, rnd.nextFloat() * b.height,
                    LabelKind.entries[rnd.nextInt(LabelKind.entries.size)], rnd.nextInt(5),
                    canShiftY = rnd.nextBoolean(), maxShiftPx = rnd.nextInt(0, 60).toFloat(),
                )
            }
            val gap = rnd.nextInt(0, 4).toFloat()
            val r = LabelLayout.place(cands, b, gap)
            assertEquals("case $case accounts for every label", n, r.placed.size + r.dropped.size)
            for (i in r.placed.indices) {
                val p = r.placed[i].box
                assertTrue("case $case in bounds", p.left >= b.left - 1e-3f && p.right <= b.right + 1e-3f && p.top >= b.top - 1e-3f && p.bottom <= b.bottom + 1e-3f)
                for (j in i + 1 until r.placed.size) assertFalse("case $case: ${r.placed[i]} vs ${r.placed[j]}", p.intersects(r.placed[j].box))
            }
            // Determinism.
            assertEquals(r, LabelLayout.place(cands, b, gap))
        }
    }

    /** Performance (prompt §11): 200 candidates in ≤ 1 ms, median of 50 runs (JVM, report only above the line). */
    @Test fun two_hundred_candidates_place_within_a_millisecond_median() {
        val rnd = Random(7)
        val b = LabelBox(0f, 0f, 1600f, 900f)
        val cands = (0 until 200).map { i ->
            LabelCandidate("c$i", "t$i", rnd.nextInt(30, 120).toFloat(), 14f, rnd.nextFloat() * 1500f, rnd.nextFloat() * 880f, LabelKind.entries[i % LabelKind.entries.size], canShiftY = i % 2 == 0, maxShiftPx = 30f)
        }
        repeat(200) { LabelLayout.place(cands, b) } // warm-up
        val runs = (0 until 50).map { val t0 = System.nanoTime(); LabelLayout.place(cands, b); System.nanoTime() - t0 }.sorted()
        val medianMs = runs[25] / 1e6
        println("C01 LabelLayout.place(200) median ${"%.3f".format(medianMs)} ms over 50 runs (JVM; not device evidence)")
        assertTrue("median $medianMs ms (budget 1 ms)", medianMs <= 1.0)
    }
}
