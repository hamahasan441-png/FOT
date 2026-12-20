package com.fot.core.designsystem

import com.fot.core.designsystem.components.FotCommandFilter
import com.fot.core.designsystem.components.FotCommandItem
import com.fot.core.designsystem.components.FotConfirmPhrase
import com.fot.core.designsystem.components.FotTableColumn
import com.fot.core.designsystem.components.FotTableSort
import com.fot.core.designsystem.components.FotTableSorting
import com.fot.core.designsystem.components.FotToastQueue
import com.fot.core.designsystem.components.FotTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5 D03: pure logic behind the shared components (phrase gate, toast queue, table sort, palette filter). */
class D03ComponentLogicTest {
    @Test
    fun confirmPhraseIsExactAndCaseSensitive() {
        assertTrue(FotConfirmPhrase.matches("anything", null))
        assertTrue(FotConfirmPhrase.matches("PROMOTE v3", "PROMOTE v3"))
        assertFalse(FotConfirmPhrase.matches("promote v3", "PROMOTE v3"))
        assertFalse(FotConfirmPhrase.matches("PROMOTE v3 ", "PROMOTE v3"))
        assertFalse(FotConfirmPhrase.matches(" PROMOTE v3", "PROMOTE v3"))
        assertFalse(FotConfirmPhrase.matches("", "PROMOTE v3"))
    }

    @Test
    fun toastQueueDropsOldestNonRiskOnOverflowAndKeepsRiskToasts() {
        val q = FotToastQueue(maxQueued = 2)
        val first = q.show("visible")
        val risk = q.show("risk breach", FotTone.DANGER, risk = true)
        q.show("a")
        q.show("b") // overflow: oldest waiting non-risk ("a") is dropped, never the risk toast
        assertEquals(first.id, q.visible?.id)
        assertEquals(listOf("risk breach", "b"), q.waiting.map { it.text })
        assertEquals(1, q.dropped)
        // All waiting are risk: overflow keeps them all.
        val r = FotToastQueue(maxQueued = 1)
        r.show("v")
        r.show("r1", risk = true)
        r.show("r2", risk = true)
        assertEquals(listOf("r1", "r2"), r.waiting.map { it.text })
        assertEquals(0, r.dropped)
        assertTrue(risk.risk)
    }

    @Test
    fun riskToastNeverTimesOutButCanBeDismissed() {
        val q = FotToastQueue()
        val risk = q.show("Risk engine blocked the ticket", risk = true)
        assertFalse(q.timeout(risk.id))
        assertEquals(risk.id, q.visible?.id)
        q.dismiss(risk.id)
        assertNull(q.visible)
        val info = q.show("Saved")
        assertTrue(q.timeout(info.id))
        assertNull(q.visible)
    }

    private data class R(val name: String, val value: Double?)

    private val cols = listOf(
        FotTableColumn<R>("name", "Name", sortKey = { it.name }, cell = { it.name }),
        FotTableColumn<R>("value", "Value", numeric = true, sortKey = { it.value }, cell = { it.value.toString() }),
        FotTableColumn<R>("note", "Note"),
    )

    @Test
    fun tableSortIsStableWithNullsLastInBothDirections() {
        val rows = listOf(R("a", 2.0), R("b", null), R("c", 1.0), R("d", 2.0), R("e", null))
        val asc = FotTableSorting.sort(rows, cols, FotTableSort("value", true)).map { it.name }
        assertEquals(listOf("c", "a", "d", "b", "e"), asc)
        val desc = FotTableSorting.sort(rows, cols, FotTableSort("value", false)).map { it.name }
        assertEquals(listOf("a", "d", "c", "b", "e"), desc)
        // Unsortable column or no sort: input order.
        assertEquals(rows, FotTableSorting.sort(rows, cols, FotTableSort("note")))
        assertEquals(rows, FotTableSorting.sort(rows, cols, null))
        assertTrue(cols[0].sortable)
        assertFalse(cols[2].sortable)
    }

    @Test
    fun headerTapCyclesDirection() {
        val s1 = FotTableSorting.next(null, "value")
        assertEquals(FotTableSort("value", true), s1)
        assertEquals(FotTableSort("value", false), FotTableSorting.next(s1, "value"))
        assertEquals(FotTableSort("name", true), FotTableSorting.next(s1, "name"))
    }

    @Test
    fun commandFilterRanksPrefixThenWordThenSubstring() {
        val items = listOf(
            FotCommandItem("1", "Open backtest lab", "Research"),
            FotCommandItem("2", "Backtest compare", "Research"),
            FotCommandItem("3", "Paper trading", "Execution"),
            FotCommandItem("4", "Settings"),
        )
        assertEquals(listOf("2", "1"), FotCommandFilter.filter(items, "back").map { it.id })
        assertEquals(listOf("1", "2"), FotCommandFilter.filter(items, "RESEARCH").map { it.id })
        assertEquals(items, FotCommandFilter.filter(items, "  "))
        assertTrue(FotCommandFilter.filter(items, "zzz").isEmpty())
        assertEquals(listOf("3"), FotCommandFilter.filter(items, "ading").map { it.id })
    }
}
