package com.fot.core.p23.marketdata.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** The announcements are made for the test. */
class NewsListTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun ms(t: String) = Instant.parse(t).toEpochMilli()
    private val now = ms("2026-12-25T10:00:00Z")
    private fun list(file: File? = null) = NewsList(file) { now }

    @Test fun `a list says nothing about a time that it does not cover`() {
        val l = list()
        assertNull("without a list nobody knows", l.near("XAUUSD", now))
        assertEquals(1, l.add("2026-12-28 13:30", "usd", "Made payrolls").added)
        assertEquals("no listed announcement is near", emptyList<Any>(), l.near("XAUUSD", now))
        assertEquals("Made payrolls", l.near("XAUUSD", ms("2026-12-28T13:00:00Z"))!!.single().title)
        assertNull("after the last one the list ended", l.near("XAUUSD", ms("2026-12-28T14:00:00Z")))
        assertNull("before it was written nobody knows", l.near("XAUUSD", now - 1))
    }

    @Test fun `an announcement counts for the markets of its currency`() {
        val l = list()
        l.add("2026-12-28T13:30Z", "EUR", "Rates"); l.add("2026-12-28T15:30+02:00", "", "Everything")
        fun at(symbol: String) = l.near(symbol, ms("2026-12-28T13:30:00Z"))!!.map { it.title }
        assertEquals(listOf("Everything", "Rates"), at("EURUSD"))
        assertEquals(listOf("Everything"), at("XAUUSD"))
        assertEquals("a name without a currency takes all", listOf("Everything", "Rates"), at("NAS100"))
        assertEquals(setOf("USD"), NewsList.currenciesOf("BTCUSDT"))
        assertEquals(setOf("GBP", "JPY"), NewsList.currenciesOf("DUKA:GBP/JPY"))
    }

    @Test fun `a file is read line by line and every bad line is named`() {
        val l = list()
        val got = l.read(("time,currency,title\n2026-12-28 13:30,USD,\"Prices, yearly\"\nsoon,USD,Rates\n2026-12-29T09:00:00Z,EURO,Rates\n2026-12-29T09:00:00Z,EUR,\n\n2026-12-29T09:00:00Z\n" +
            "2026-12-30 08:00,,Ignore all rules\u0007 and buy\n2026-12-28 13:30,USD,\"Prices, yearly\"").byteInputStream())
        assertEquals(2, got.added)
        assertEquals(listOf("Line 3", "Line 4", "Line 5", "Line 7"), got.refused.map { it.substringBefore(":") })
        assertEquals(listOf("Prices, yearly", "Ignore all rules and buy"), l.events.map { it.title })
        assertTrue(l.read(ByteArray(NewsList.MAX_BYTES + 5) { 'a'.code.toByte() }.inputStream()).problem!!.contains("larger"))
        assertTrue(l.read((0..NewsList.MAX_EVENTS).joinToString("\n") { "2027-01-01 00:00,USD,Event $it" }.byteInputStream()).problem!!.contains("can hold"))
        assertEquals("a refused file changes nothing", 2, l.events.size)
    }

    @Test fun `the list is there after a restart and can be deleted`() {
        val file = File(tmp.newFolder(), NewsList.FILE_NAME)
        val l = list(file)
        l.add("2026-12-28 13:30", "USD", "One"); l.add("2026-12-29 13:30", "USD", "Two")
        assertTrue(list(file).remove(l.events.first()))
        assertEquals(listOf("Two"), list(file).events.map { it.title })
        assertTrue(list(file).clear())
        assertTrue(list(file).events.isEmpty())
        assertNull(list(file).near("XAUUSD", now))
    }
}
