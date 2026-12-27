package com.fot.core.p23.qx.mission

import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchGoalTest {
    private fun parse(text: String, vararg known: String) = ResearchGoal.parse(text, known.toList())

    @Test fun fiveYearResearchPreservesTheQuotedCurrency() {
        for (text in listOf("توێژینەوەی قووڵ لەسەر BTC/USD پێنج ساڵ یەک کاتژمێری", "Deep research BTC/USD five years 1H", "Deep research BTC/USD ٥ ساڵ ١H")) {
            val goal = parse(text, "BTCUSDT")
            assertTrue(text, goal.deepResearch)
            assertEquals(1825, goal.days)
            assertEquals(Timeframe.H1, goal.timeframe)
            assertTrue(goal.matches("venue:BTCUSD"))
            assertFalse(goal.matches("BTCUSDT"))
            assertFalse(goal.matches("BTC/USDC"))
            assertFalse(goal.matches("BTCUSD-PERP"))
        }
        assertTrue(parse("Research Bitcoin").matches("BTCUSDT"))
        assertTrue(parse("Research BTC").matches("BTCUSD"))
        assertFalse(parse("Study ETHUSD").matches("ETHUSDT"))
    }

    @Test fun readsTheExampleOfTheSpecification() {
        val g = parse("Research one year of Gold M5 data, discover why support levels break or reverse, and develop a robust strategy.")
        assertEquals("gold", g.market)
        assertEquals(Timeframe.M5, g.timeframe)
        assertEquals(365, g.days)
        assertEquals(listOf(MissionTopic.LEVELS), g.topics)
        for (name in listOf("XAUUSD", "XAU/USD", "OANDA:XAUUSD", "XAUUSD.r", "GOLD")) assertTrue(name, g.matches(name))
        for (name in listOf("XAGUSD", "BTCUSDT", "GOLDMINERS", "EURUSD")) assertFalse(name, g.matches(name))
    }

    @Test fun readsSorani() {
        val g = parse("یەک ساڵ داتای زێڕی ٥ خولەکی بکۆڵەرەوە: بۆچی ئاستی پشتگیری دەشکێت؟")
        assertEquals(listOf("XAU", "GOLD"), g.symbols)
        assertEquals(Timeframe.M5, g.timeframe)
        assertEquals(365, g.days)
        assertEquals(listOf(MissionTopic.LEVELS), g.topics)
    }

    @Test fun readsPatternsIndicatorsAndTheChart() {
        val g = parse("Study one year of XAUUSD M5 data, discover why support levels sometimes break and sometimes reverse, identify unknown patterns, create a new indicator and strategy, validate them, and display the evidence on my chart.")
        assertEquals("XAUUSD" to Timeframe.M5, g.market to g.timeframe)
        assertEquals(365, g.days)
        assertEquals(setOf(MissionTopic.LEVELS, MissionTopic.PATTERNS, MissionTopic.FACTORS), g.topics.toSet())
        assertTrue(g.onChart)
        assertEquals(listOf(MissionTopic.PATTERNS), parse("Does a double top on BTCUSDT 1h mean anything?").topics)
        val k = parse("نموونەی نەناسراو لە زێڕ بدۆزەرەوە، ئیندیکەیتەرێک دروست بکە و بەڵگەکان لەسەر چارت پیشان بدە")
        assertEquals(setOf(MissionTopic.PATTERNS, MissionTopic.FACTORS), k.topics.toSet())
        assertTrue(k.onChart)
        for (forExample in listOf("بۆ نموونە", "وەک نموونە", "وەکو نموونە")) {
            val example = parse("$forExample ڕەوتی زێڕ")
            assertEquals("for example is no pattern", listOf(MissionTopic.TREND), example.topics)
            assertFalse(example.onChart)
        }
        assertFalse("a chart pattern is no wish for the chart", parse("Which chart patterns work on XAUUSD?").onChart)
    }

    @Test fun readsSymbolsTimeframesAndPeriods() {
        assertEquals(listOf("BTCUSDT"), parse("Trend rules for BTC/USDT, 15 minute bars, last 6 months").symbols)
        assertEquals(Timeframe.M15, parse("Trend rules for BTC/USDT, 15 minute bars, last 6 months").timeframe)
        assertEquals(180, parse("Trend rules for BTC/USDT, 15 minute bars, last 6 months").days)
        assertEquals(Timeframe.H4, parse("eurusd 4h mean reversion").timeframe)
        assertEquals(listOf(MissionTopic.REVERSION), parse("eurusd 4h mean reversion").topics)
        assertEquals(listOf("EURUSD"), parse("eurusd 4h mean reversion").symbols)
        assertEquals(Timeframe.D1, parse("daily bars of GER40").timeframe)
        assertEquals(listOf("COIN"), parse("Study COIN on H1", "COIN").symbols)
        assertEquals("a named symbol is exact", false, parse("Study XAUUSD").matches("XAUEUR"))
    }

    @Test fun guessesNothing() {
        val g = parse("Find something near the top that works well")
        assertEquals(emptyList<String>(), g.symbols)
        assertNull(g.timeframe)
        assertNull(g.days)
        assertEquals(MissionTopic.entries, g.topics)
        assertEquals("an ordinary word is no coin", emptyList<String>(), parse("Buy near support and link it to a dot").symbols)
        assertEquals("a pattern is no metal", listOf("EURUSD"), parse("golden cross on EURUSD").symbols)
        assertEquals(emptyList<String>(), parse("a golden cross").symbols)
        assertNull("6m is no timeframe of FOT", parse("gold 6m").timeframe)
    }
}
