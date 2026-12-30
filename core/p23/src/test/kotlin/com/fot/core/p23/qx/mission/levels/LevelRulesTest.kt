package com.fot.core.p23.qx.mission.levels

import com.fot.core.model.Candle
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import kotlin.math.sin

class LevelRulesTest {
    private fun ts(date: String) = Instant.parse(date + "T00:00:00Z").toEpochMilli()

    @Test fun eightOuterAndFourInnerTestsWithAnExposedMonth() {
        val window = CalendarTiming.lastComplete(ts("2026-12-29"))
        assertEquals(UtcRange(ts("2021-12-01"), ts("2026-12-01")), window)
        val schedule = CalendarTiming().schedule(window)
        assertEquals(ts("2025-12-01"), schedule.reserve.from)
        assertEquals(8, schedule.folds.size)
        val first = schedule.folds.first()
        assertEquals(ts("2022-12-01"), first.fit.until)
        assertEquals(4, first.checks.size)
        assertEquals(UtcRange(ts("2023-12-01"), ts("2024-03-01")), first.test)
        assertEquals(91L, (first.test.until - first.test.from) / 86_400_000)
        assertTrue(schedule.folds.zipWithNext().all { (left, right) -> left.test.until == right.test.from })
        assertEquals(schedule.folds.last().test.until, schedule.reserve.from)
        val reason = LevelRequest.exposureNote("XAU/USD", schedule.reserve)!!
        assertTrue(reason, "2026-01-01" in reason && "2027-01-01" in reason && "No reliable edge" in reason)
        assertNull(LevelRequest.exposureNote("XAGUSD", schedule.reserve))
        assertNull(LevelRequest.exposureNote("XAUUSD", UtcRange(ts("2026-01-01"), ts("2027-01-01"))))
        assertNotNull(CalendarTiming().problem(window.copy(from = window.from + BAR)))
    }

    @Test fun ownerCommandsDoNotChangeMarkets() {
        listOf("Study XAUUSD M5 support and resistance", "لەسەر گۆڵد XAUUSD بە M5 بپشکنە ئایا پێش گەیشتنی نرخ بە زۆنی پشتگیری یان بەرگری دەتوانین گەڕانەوە یان شکاندن پێشبینی بکەین. دواتر بپشکنە چاوەڕوانی پشتڕاستکردنەوە دوای خەرجییەکان سوودی هەیە یان نا.").forEach {
            assertTrue(it, LevelRequest.suggested(ResearchGoal.parse(it)))
        }
        assertFalse(LevelRequest.suggested(ResearchGoal.parse("Study XAGUSD M5 levels")))
        assertFalse(LevelRequest.suggested(ResearchGoal.parse("Study XAUUSD M15 support")))
    }

    @Test fun mirroredOutcomesAreCensoredAcrossHolesAndIncludeTheTouchBar() {
        for (support in listOf(true, false)) {
            val level = Level(LevelSource.ASIA, support, 100.0, 0, 0)
            val a = Approach(0, BAR, level, 1.0, 0.3, 0.0, 0.0, 0.0, 0)
            fun case(vararg d: Double, hole: Int = 0): Observed {
                val bars = (listOf(0.3) + d.toList()).mapIndexed { i, distance ->
                    val close = 100.0 + distance * level.sign
                    val wick = if (distance == 0.3) close else 100.0
                    Candle((if (hole > 0 && i >= hole) i + 1 else i) * BAR, close, maxOf(close, wick), minOf(close, wick), close, 1.0)
                }
                return LevelEvents.label(bars, a)
            }
            assertEquals(LevelOutcome.BOUNCE, case(0.75).outcome)
            assertEquals(LevelOutcome.BREAK, case(-0.2, -0.15).outcome)
            assertEquals(LevelOutcome.BOUNCE, case(-0.2, -0.10, 0.75).outcome)
            assertEquals(LevelOutcome.NO_TOUCH, case(*DoubleArray(6) { 0.3 }).outcome)
            assertEquals(6, case(*DoubleArray(5) { 0.3 }, 0.75).touch)
            assertEquals(LevelOutcome.UNRESOLVED, case(*DoubleArray(12), 0.8).outcome)
            assertEquals(LevelOutcome.BOUNCE, case(*DoubleArray(11), 0.8).outcome)
            assertEquals("truncated", case(*DoubleArray(11)).censored)
            assertEquals("missing bar", case(0.0, 0.75, hole = 2).censored)
        }
    }

    @Test fun embargoCountsObservedBarsAcrossAWeekendInBothDirections() {
        val bars = List(200) { i ->
            val closed = if (i < 100) 0 else 576
            Candle((i + closed) * BAR, 5.0, 6.0, 4.0, 5.0, 1.0)
        }
        val s = LevelEvents.sample(bars)
        assertEquals(38, LevelEvents.PURGE_BARS)
        assertEquals(bars[117].openTimeEpochMs + BAR, s.after(bars[80].openTimeEpochMs))
        assertEquals(bars[82].openTimeEpochMs, s.before(bars[120].openTimeEpochMs))
        assertEquals(Long.MAX_VALUE, s.after(bars[190].openTimeEpochMs))
        assertEquals(Long.MIN_VALUE, s.before(bars[30].openTimeEpochMs))
    }

    @Test fun noPartialContextAndNoGapBackdating() {
        val c = List(12) { i -> Candle(i * BAR, i + 10.0, i + 10.5, i + 9.5, i + 10.0, 1.0) }
        assertNull(LevelEvents.completed(c, 1, 3))
        assertEquals(12.0, LevelEvents.completed(c, 2, 3)!!.close, 0.0)
        assertNull(LevelEvents.completed(c, 10, 12))
        assertEquals(21.0, LevelEvents.completed(c, 11, 12)!!.close, 0.0)
        assertNull(LevelEvents.completed(c.drop(1), 10, 12))
        assertEquals(0, LevelEvents.imbalance(c, 1))
        assertEquals(1, LevelEvents.imbalance(c, 2))
        assertEquals(-1, LevelEvents.imbalance(c.reversed().mapIndexed { i, b -> b.copy(openTimeEpochMs = i * BAR) }, 2))
    }

    @Test fun theFutureChangesNeitherFeaturesNorAnEarlierDecision() {
        fun price(i: Int) = 100.0 + sin(i * 0.08) * 3 + sin(i * 0.37) + sin(i * 0.002)
        val bars = List(12000) { i ->
            val x = price(i)
            val prev = price(i - 1)
            Candle(BAR * i, prev, maxOf(x, prev) + 0.015, minOf(x, prev) - 0.015, x, 20.0)
        }
        val truncated = LevelEvents.sample(bars.take(9000))
        val moved = LevelEvents.sample(bars.mapIndexed { i, b -> if (i < 9000) b else b.copy(high = 400.0, close = 200.0) })
        assertTrue(truncated.events.isNotEmpty())
        assertEquals(truncated.events.map { it.approach }, moved.events.map { it.approach }.filter { it.at <= 9000 * BAR })
        val train = UtcRange(0, BAR * 5000)
        val test = UtcRange(BAR * 5000, BAR * 9000)
        val left = LevelForecast.fit(truncated, train)
        val right = LevelForecast.fit(moved, train)
        assertEquals(left.card, right.card)
        assertEquals(left.snapshot(), right.snapshot())
        assertEquals(64, left.card.fitHash.length)
        val restored = LevelForecast.restore(left.card, left.snapshot())
        for (row in truncated.events) assertEquals(left.predict(row.approach), restored.predict(row.approach))
        assertThrows(IllegalArgumentException::class.java) {
            LevelForecast.restore(left.card.copy(fitHash = "changed"), left.snapshot())
        }
        for (rule in LevelRule.entries) {
            assertEquals(rule.name, LevelRules.signals(rule, truncated, test, left), LevelRules.signals(rule, moved, test, right))
        }
    }
}
