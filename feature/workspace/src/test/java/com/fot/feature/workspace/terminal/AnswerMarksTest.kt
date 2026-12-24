package com.fot.feature.workspace.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.fot.core.autonomous.live.FoundPlace
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.autonomous.live.ResearchRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerMarksTest {
    private val gold = LiveMarket("XAUUSD", "5m", "gold-1")
    private fun mark(number: Int, time: Long, price: Double = 100.0, market: LiveMarket = gold, drawing: String = "") =
        AnswerMark(number, FoundPlace(market, ResearchRole.LEVELS, "Support", time, price, 1_000L, drawing))

    @Test fun marksStandOnlyOnThePricesTheyWereFoundIn() {
        val m = AnswerMarks()
        m.show(7, listOf(mark(1, 10), mark(2, 20, market = gold.copy(datasetId = "gold-2")), mark(3, 30, market = gold.copy(timeframe = "1H")), mark(4, 40, market = gold.copy(synthetic = true))))
        assertEquals(listOf(1), m.of(gold, null, emptySet()).map { it.number })
        assertEquals("an empty name of a dataset is no match either", 0, m.of(gold.copy(datasetId = ""), null, emptySet()).size)
    }

    @Test fun anEarlierChartShowsNothingThatNeededALaterBar() {
        val m = AnswerMarks().apply { show(7, listOf(mark(1, 10))) }
        assertEquals("the bar is there, but nobody knew the level yet", 0, m.of(gold, 999L, emptySet()).size)
        assertEquals(1, m.of(gold, 1_000L, emptySet()).size)
    }

    @Test fun aMarkGoesWithItsDrawingAndOnePlaceHasOneMark() {
        val m = AnswerMarks().apply { show(7, listOf(mark(1, 10, drawing = "ai_1"), mark(2, 20), mark(3, 20))) }
        assertEquals(listOf(1, 2), m.of(gold, null, setOf("ai_1")).map { it.number })
        assertEquals("the owner removed the drawing", listOf(2), m.of(gold, null, emptySet()).map { it.number })
    }

    @Test fun aNewAnswerBringsItsMarksAndATapOpensItsSource() {
        val m = AnswerMarks()
        var opened = 0L to 0
        m.openSource = { answer, number -> opened = answer to number }
        m.show(7, listOf(mark(1, 10)))
        m.shown = false
        m.show(9, listOf(mark(2, 20)))
        assertTrue("new marks are not hidden", m.shown)
        m.open(m.of(gold, null, emptySet()).single())
        assertEquals(9L to 2, opened)
        assertEquals(2, m.chosen)
        m.clear()
        assertEquals(0, m.of(gold, null, emptySet()).size)
    }

    @Test fun aFingerFindsTheNearestMark() {
        val boxes = listOf(MarkBox(mark(1, 10), Rect(100f, 100f, 120f, 120f)), MarkBox(mark(2, 20), Rect(130f, 100f, 150f, 120f)))
        assertEquals(1, boxes.at(Offset(110f, 110f), 48f)?.number)
        assertEquals("between both, the nearer one", 2, boxes.at(Offset(127f, 110f), 48f)?.number)
        assertEquals("beside a small mark is still on it", 1, boxes.at(Offset(90f, 95f), 48f)?.number)
        assertNull(boxes.at(Offset(60f, 110f), 48f))
    }
}
