package com.fot.core.p23.qx.mission

import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchGoalTest {
    private fun parse(text: String, vararg known: String) = ResearchGoal.parse(text, known.toList())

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
