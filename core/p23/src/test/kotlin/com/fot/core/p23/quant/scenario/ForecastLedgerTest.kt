package com.fot.core.p23.quant.scenario

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ForecastLedgerTest {
    @get:Rule val temp = TemporaryFolder()
    private val start = 1_700_000_000_000L / HOUR * HOUR
    private val bars = walk(4_000, 21, start)
    private var now = 0L

    private fun series(count: Int, synthetic: Boolean = false, dataset: String? = null) =
        MarketSeries("COINUSDT", Timeframe.H1, bars.take(count), feedId = "live", isSynthetic = synthetic, datasetId = dataset)

    /** [part] of the bar that runs after [count] closed ones is over. */
    private fun at(count: Int, part: Double = 0.0) { now = bars[count].openTimeEpochMs + (part * HOUR).toLong() }
    private fun desk(file: File? = temp.newFile().also { it.delete() }) = ScenarioDesk(ForecastLedger(file) { now }) { now }
    private fun guess(up: Double, down: Double, author: String = "Master AI") = ScenarioEstimate(author, up, down, "a test")

    @Test
    fun aForecastIsFiledOnceAnsweredByItsBarsAndKept() {
        val file = File(temp.newFolder(), "forecasts.json")
        val desk = desk(file)
        at(3_000)
        val a = desk.ask(series(3_000), 10, guess(0.5, 0.2))
        assertTrue(a.filed)
        assertEquals("RECORDED", a.estimate)
        assertEquals(listOf("FOT", "Master AI"), desk.ledger.all().map { it.author })
        val again = desk.ask(series(3_000), 10, guess(0.9, 0.05))
        assertTrue("a second try cannot improve the first", again.estimate!!.startsWith("NOT_RECORDED"))
        assertEquals(0.5, desk.ledger.all().last().said.up, 1e-9)

        assertEquals("nothing is over yet", 0, desk.ledger.settle("COINUSDT", "1H", "live", bars.take(3_001)) + desk.ledger.due().size)
        at(3_010)
        assertEquals(2, desk.ledger.due().size)
        assertEquals("another feed is another market", 0, desk.ledger.settle("COINUSDT", "1H", "other", bars.take(3_010)))
        assertEquals(2, desk.ledger.settle("COINUSDT", "1H", "live", bars.take(3_010)))
        val expected = a.reading.question.answer(bars.subList(3_000, 3_010))!!.outcome
        val read = ForecastLedger(file) { now }.all()
        assertEquals(listOf(expected, expected), read.map { it.outcome })
        assertTrue(read.none { it.open })
        assertEquals("an answer stays", 0, ForecastLedger(file) { now }.settle("COINUSDT", "1H", "live", bars.take(3_500)))
    }

    @Test
    fun onlyWhatNobodyCanKnowIsRecorded() {
        val desk = desk()
        at(3_000)
        assertTrue("Demo" in desk.ask(series(3_000, synthetic = true), 10).notFiled)
        assertTrue(desk.ask(series(3_000, dataset = "mine"), 10).notFiled.isNotEmpty())
        at(3_005)
        val replay = desk.ask(series(3_000), 10, guess(0.4, 0.4))
        assertTrue(replay.notFiled.isNotEmpty() && replay.estimate!!.startsWith("NOT_RECORDED"))
        assertTrue(desk.ledger.all().isEmpty())
        // A part of the running bar is seen. The model reads closed bars only and may still file.
        at(3_000, 0.295)
        val late = desk.ask(series(3_000), 10, guess(0.4, 0.4))
        assertTrue(late.filed)
        assertTrue(late.estimate!!, "at least 30 bars" in late.estimate!!)
        assertEquals("RECORDED", desk.ask(series(3_000), 30, guess(0.4, 0.4)).estimate)
        assertEquals(1, desk.ledger.all().count { it.author == "Master AI" })
    }

    @Test
    fun aLongerHistoryIsReadButNeverPastTheChart() {
        val desk = desk()
        at(3_900)
        val short = series(3_000).copy(candles = bars.subList(2_500, 3_000))
        assertThrows(IllegalStateException::class.java) { desk.ask(short, 24) }
        val a = desk.ask(short, 24, history = { _, _ -> bars.take(3_900) })
        assertEquals(3_000, a.bars)
        assertEquals(bars[2_999].openTimeEpochMs, a.reading.lastBarMs)
    }

    @Test
    fun aChangedPastHasNoAnswer() {
        val desk = desk()
        at(3_000)
        desk.ask(series(3_000), 5)
        at(3_005)
        desk.ledger.settle("COINUSDT", "1H", "live", bars.take(3_005).map { it.copy(close = it.close * 1.001) })
        assertNull(desk.ledger.all().single().outcome)
        assertFalse(desk.ledger.all().single().open)
        assertEquals(1, desk.ledger.tracks().single().unclear)
    }

    @Test
    fun forecastsOfOneTimeAreOneCase() {
        val ledger = ForecastLedger(null) { now }
        val good = ScenarioChances(0.7, 0.15, 0.15)
        val even = ScenarioChances(0.34, 0.33, 0.33)
        // Ten markets at once rise 40 times in a row. The author said so each time, a second one said the opposite.
        for (k in 0 until 40) {
            val from = k * 6
            now = from * HOUR + HOUR
            for (m in 0 until 10) {
                val r = reading(from * HOUR, even)
                assertNotNull(ledger.file("good", "M$m", "1H", "live", HOUR, r, good, ""))
                assertNotNull(ledger.file("bad", "M$m", "1H", "live", HOUR, r, ScenarioChances(0.1, 0.8, 0.1), ""))
            }
            now = (from + 6) * HOUR
            val up = listOf(Candle(from * HOUR, 100.0, 100.0, 100.0, 100.0, 1.0), Candle(from * HOUR + HOUR, 100.0, if (k % 8 == 0) 101.0 else 111.0, if (k % 8 == 0) 89.0 else 99.0, 100.0, 1.0))
            for (m in 0 until 10) assertEquals(2, ledger.settle("M$m", "1H", "live", up))
        }
        val tracks = ledger.tracks().associateBy { it.author }
        assertEquals(400, tracks.getValue("good").settled)
        assertEquals("ten markets of one hour are one case", 40, tracks.getValue("good").stretches)
        assertEquals("better than the usual chances", tracks.getValue("good").verdict)
        assertEquals("worse than the usual chances", tracks.getValue("bad").verdict)
        assertTrue(tracks.getValue("bad").againstModel < 0)
    }

    @Test
    fun aDamagedRecordIsSaidAndFollowedMarketsStay() {
        val file = File(temp.newFolder(), "forecasts.json")
        val a = ForecastLedger(file) { now }
        assertTrue(a.follow(FollowedMarket("COINUSDT", "1H", 24)))
        assertTrue(a.follow(FollowedMarket("COINUSDT", "1H", 12)))
        assertEquals(listOf(FollowedMarket("COINUSDT", "1H", 12)), ForecastLedger(file) { now }.followed())
        assertTrue(a.unfollow("COINUSDT", "1H"))
        file.parentFile!!.listFiles()!!.forEach { it.writeText("{") }
        val b = ForecastLedger(file) { now }
        assertTrue(b.all().isEmpty())
        assertTrue(b.problem!!.contains("could not be read"))
    }

    private fun reading(at: Long, usual: ScenarioChances) = ScenarioReading(ScenarioQuestion(100.0, 110.0, 90.0, 5), at, usual, usual, emptyMap(), emptyMap(), ScenarioModel.check(emptyList(), 0))
}
