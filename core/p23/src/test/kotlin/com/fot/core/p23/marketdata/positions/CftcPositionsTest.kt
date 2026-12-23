package com.fot.core.p23.marketdata.positions

import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class CftcPositionsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun at(text: String) = Instant.parse(text).toEpochMilli()

    /** Reports of Tuesdays from 3 September 2024 on that come out on Friday. [late] moves a publication. */
    private fun answer(weeks: Int, late: Map<Int, String> = emptyMap()) = (0 until weeks).joinToString(",", "[", "]") { i ->
        val day = LocalDate.of(2024, 9, 3).plusWeeks(i.toLong())
        """{"published":"${late[i] ?: "${day.plusDays(3)}T20:30:10.974Z"}","day":"${day}T00:00:00.000","open_contracts":"1000","longs":"${400 + i}","shorts":"300"}"""
    }

    private val requests = ArrayList<String>()
    private var now = at("2025-10-01T00:00:00Z")
    private var reply: () -> FetchResponse = { ok(answer(56)) }
    private fun ok(text: String) = FetchResponse(200, null, null, null, text.byteInputStream())
    private fun source(file: File? = null) = CftcPositions(file, { DownloadTransport { requests += it.url; reply() } }, { now })
    private fun CftcPositions.known(symbol: String, asOf: Long = now) = (read(symbol, asOf) as PositionAnswer.Known).reading
    private fun CftcPositions.reason(symbol: String, asOf: Long = now) = (read(symbol, asOf) as PositionAnswer.None).reason

    @Test fun aSymbolHasItsMarketOrNone() {
        mapOf("XAUUSD" to PositionMarket.GOLD, "OANDA:XAU/USD" to PositionMarket.GOLD, "XAUUSDm" to PositionMarket.GOLD, "PAXGUSDT" to PositionMarket.GOLD, "EURUSD" to PositionMarket.EURO, "EURUSDT" to PositionMarket.EURO,
            "USDJPY" to PositionMarket.YEN, "BTCUSDT" to PositionMarket.BITCOIN, "ETHUSDC" to PositionMarket.ETHER, "BTC" to PositionMarket.BITCOIN, "SPX500USD" to PositionMarket.SP500, "NAS100" to PositionMarket.NASDAQ)
            .forEach { (symbol, market) -> assertEquals(symbol, market, PositionMarket.of(symbol)) }
        listOf("EURGBP", "XAUEUR", "BTCEUR", "ETHBTC", "SPXUSDT", "DOGEUSDT", "", "USD", "T").forEach { assertNull(it, PositionMarket.of(it)) }
        assertTrue(PositionMarket.YEN.inverse && !PositionMarket.EURO.inverse)
    }

    @Test fun nothingIsAskedWhileItIsOff() {
        val s = source()
        assertTrue((s.read("XAUUSD") as PositionAnswer.None).off)
        assertEquals(emptyList<String>(), requests)
        s.setEnabled(true)
        assertTrue(s.reason("EURGBP").contains("no market"))
        assertEquals(emptyList<String>(), requests)
        s.known("XAUUSD")
        assertTrue(requests.single(), requests.single().startsWith("https://publicreporting.cftc.gov/resource/72hh-3qpy.json?") && "088691" in requests.single() && "m_money_positions_long_all" in requests.single())
        s.known("US500")
        assertTrue("the plus of the code is no space: ${requests.last()}", "gpe5-46if" in requests.last() && "13874%2B" in requests.last())
    }

    @Test fun aChartGetsOnlyWhatWasPublicAtItsEnd() {
        // The report of 17 December comes three weeks late, and the next two after it.
        reply = { ok(answer(56, mapOf(15 to "2025-01-06T20:30:00Z", 16 to "2025-01-08T20:30:00Z", 17 to "2025-01-10T20:30:00Z"))) }
        val s = source().apply { setEnabled(true) }
        assertEquals("2024-12-10", s.known("XAUUSD", at("2024-12-20T21:00:00Z")).report.day)
        val waiting = s.known("XAUUSD", at("2025-01-06T20:29:59Z"))
        assertEquals("2024-12-10", waiting.report.day)
        assertTrue("it says that nothing newer came", waiting.old)
        assertEquals("2024-12-17", s.known("XAUUSD", at("2025-01-06T20:30:00Z")).report.day)
        assertEquals("the day of the count is not the day it was known", "2024-09-03", s.known("XAUUSD", at("2024-09-12T00:00:00Z")).report.day)
        assertTrue(s.reason("XAUUSD", at("2024-09-04T00:00:00Z")).contains("before the end of this chart"))
        assertEquals("one request serves every time", 1, requests.size)
    }

    @Test fun theRankComparesWithThePastYearOnly() {
        val s = source().apply { setEnabled(true) }
        val r = s.known("XAUUSD")
        assertEquals("2025-09-23", r.report.day)
        assertEquals(0.155, r.net, 1e-12)
        assertEquals(0.154, r.before!!.net, 1e-12)
        assertEquals(52, r.compared)
        assertEquals("the funds were never longer", 1.0, r.rank!!, 0.0)
        assertFalse(r.old)
        assertNull("too few reports for a rank", s.known("XAUUSD", at("2024-10-20T00:00:00Z")).rank)
    }

    /** Since 16 December 2026 the positions of a Monday come on Wednesday and those of a Wednesday on Friday. */
    @Test fun twoReportsInAWeekAreRead() {
        now = at("2026-12-23T05:00:00Z")
        val rows = listOf("2026-12-01" to "2026-12-04", "2026-12-08" to "2026-12-11", "2026-12-14" to "2026-12-16", "2026-12-16" to "2026-12-18")
        reply = { ok(rows.joinToString(",", "[", "]") { (day, out) -> """{"published":"${out}T20:30:09.885Z","day":"${day}T00:00:00.000","open_contracts":"1000","longs":"400","shorts":"300"}""" }) }
        val s = source().apply { setEnabled(true) }
        assertEquals("2026-12-14", s.known("XAUUSD", at("2026-12-17T12:00:00Z")).report.day)
        assertEquals("2026-12-16", s.known("XAUUSD").report.day)
        assertFalse(s.known("XAUUSD").old)
    }

    @Test fun aNewRequestIsMadeOnlyWhenAReportIsDueAndTheFileSurvives() {
        val file = File(temp.root, "positions.json")
        source(file).apply { setEnabled(true) }.known("XAUUSD")
        val again = source(file)
        assertTrue(again.state.enabled)
        again.known("XAUUSD")
        assertEquals(1, requests.size)
        now = at("2025-10-04T20:31:00Z")
        reply = { ok(answer(57)) }
        assertEquals("2025-09-30", again.known("XAUUSD").report.day)
        assertEquals(2, requests.size)
        // Nothing new can be there a day later. After that the service is asked every six hours, not with every question.
        now = at("2025-10-05T03:00:00Z")
        again.known("XAUUSD")
        assertEquals(2, requests.size)
        now = at("2025-10-06T00:00:00Z")
        again.known("XAUUSD"); again.known("XAUUSD")
        assertEquals(3, requests.size)
        now += 7 * 3_600_000L
        again.known("XAUUSD")
        assertEquals(4, requests.size)
    }

    @Test(timeout = 20_000) fun theSwitchDoesNotWaitForTheService() {
        val asked = CountDownLatch(1)
        val answered = CountDownLatch(1)
        reply = { asked.countDown(); answered.await(); ok(answer(56)) }
        val s = source().apply { setEnabled(true) }
        val question = thread { s.read("XAUUSD") }
        asked.await()
        s.setEnabled(false)
        answered.countDown()
        question.join()
        assertFalse("the late answer does not switch it on again", s.state.enabled)
        assertEquals(1, s.state.markets.size)
    }

    @Test fun aFailureHasAReasonAPauseAndKeepsTheOldReport() {
        reply = { throw IOException("offline") }
        val s = source().apply { setEnabled(true) }
        assertTrue(s.reason("XAUUSD").contains("could not be reached"))
        assertTrue("the reason stays during the pause", s.reason("XAUUSD").contains("could not be reached"))
        assertEquals(1, requests.size)
        now += 11 * 60_000L
        reply = { ok(answer(56)) }
        s.known("XAUUSD")
        now = at("2025-10-20T00:00:00Z")
        reply = { FetchResponse(503, null, null, null, "".byteInputStream()) }
        assertTrue(s.known("XAUUSD").old)
    }

    @Test fun anAnswerThatCannotBeRightIsRefused() {
        val good = answer(30)
        assertEquals(30, CftcPositions.parse(good, now)!!.size)
        for ((name, bad) in mapOf(
            "no list" to """{"error":true}""", "empty" to "[]", "cut off" to good.dropLast(20), "more longs than contracts" to good.replaceFirst("\"longs\":\"400\"", "\"longs\":\"4000\""),
            "no contracts" to good.replaceFirst("\"open_contracts\":\"1000\"", "\"open_contracts\":\"0\""), "negative" to good.replaceFirst("\"shorts\":\"300\"", "\"shorts\":\"-3\""),
            "published before the count" to good.replaceFirst("2024-09-06T20", "2024-08-06T20"), "a day twice" to good.replaceFirst("2024-09-10T00", "2024-09-03T00"),
            "published in the future" to good.replaceFirst("2024-09-06T20", "2034-09-06T20"),
        )) assertNull(name, CftcPositions.parse(bad, now))
    }
}
