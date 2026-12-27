package com.fot.core.p23.omega.snrz

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.MadeMarkets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executor

class SnrzLedgerTest {
    @get:Rule val folder = TemporaryFolder()

    private val bars = MadeMarkets.walk(9_000, 7, Timeframe.M5)
    private fun input(until: Long, all: List<Candle> = bars) = SnrzInput.of("TESTUSD", "made", false, listOf(MadeMarkets.series(all, Timeframe.M5)), until)
    /** A signal with some life in front of it. */
    private val one = SnrzEngine.read(input(Long.MAX_VALUE))!!.signals.first { it.end != null && it.endedMs!! > it.closedMs + 5 * 300_000L }

    private fun request(until: Long, live: Boolean = true) = SnrzRequest("TESTUSD", "made", false, listOf(MadeMarkets.series(bars, Timeframe.M5)), until, live)

    @Test fun `a small bar waits for the large one that ends with it`() {
        val hour = 3_600_000L
        val end = bars.first { it.openTimeEpochMs % hour == 0L }.openTimeEpochMs + 100 * hour
        val small = MadeMarkets.series(bars.filter { it.openTimeEpochMs < end }, Timeframe.M5)
        val large = SnrzInput.build(bars, SnrzFrame.M5, SnrzFrame.H1)
        fun at(until: Long, now: Long) = SnrzRequest.settled(listOf(small, MadeMarkets.series(large.filter { it.openTimeEpochMs < until }, Timeframe.H1)), now)
        assertEquals("The large bar is not there yet.", end - 1, at(end - hour, end + 5_000))
        assertEquals("Now it is.", end + 5_000, at(end, end + 5_000))
        assertEquals("The market gives none.", end + 60_000, at(end - hour, end + 60_000))
    }

    @Test fun `a signal is told once and only when it is new`() {
        val file = File(folder.root, "snrz.json")
        val then = SnrzEngine.read(input(one.closedMs))!!
        val book = SnrzLedger(file) { 1L }
        assertEquals(listOf(one.id), book.offer(then).map { it.id }.filter { it == one.id })
        assertTrue("The same bar again.", book.offer(then).isEmpty())
        assertTrue("After a restart.", SnrzLedger(file).offer(then).isEmpty())
        val late = SnrzEngine.read(input(one.closedMs + SnrzLedger.lateMs(one.route) + 300_000L))!!
        assertFalse("Nobody could trade it any more.", SnrzLedger(null).offer(late).any { it.id == one.id })
        assertFalse("Demo prices give no signal to tell.", SnrzLedger(null).offer(SnrzReport("T", "made", true, then.asOfMs, then.frames, then.routes)).any())
    }

    @Test fun `what a live phone wrote stays while its bars move on`() {
        val file = File(folder.root, "snrz.json")
        val sizes = SnrzRoute.wanted().associateWith { t -> SnrzFrame.of(t)!!.let { if (it == SnrzFrame.M5) bars else SnrzInput.build(bars, SnrzFrame.M5, it) } }
        /** Each size has only its newest bars, as in the app. */
        fun seen(until: Long) = SnrzRequest("TESTUSD", "made", false, sizes.map { (t, list) ->
            MadeMarkets.series(list.filter { it.openTimeEpochMs + t.minutes * 60_000L <= until }.takeLast(300), t) }, until, live = true)
        val written = LinkedHashMap<String, SnrzSignal>()
        val told = ArrayList<String>()
        for (k in 4_000 until 9_000 step 25) {
            val input = seen(bars[k].openTimeEpochMs).input()
            val book = SnrzLedger(file) { 9L }
            book.settle(input)
            told += book.offer(SnrzEngine.read(input)!!).map { it.id }
            val now = book.all()
            assertTrue("Nothing is lost.", now.map { it.id }.containsAll(written.keys))
            for (s in now) written.put(s.id, s)?.let { old ->
                assertEquals("Its prices never change.", old.copy(firstMs = null, end = null, endedMs = null, result = null), s.copy(firstMs = null, end = null, endedMs = null, result = null))
                if (old.end != null) assertEquals("A finished one is closed for good.", old, s)
            }
        }
        assertTrue("There is something to keep: ${written.size}", written.size > 20 && told.isNotEmpty())
        assertEquals(told.distinct(), told)
        for (route in SnrzRoute.entries) SnrzLedger(file).all().filter { it.route == route }.sortedBy { it.closedMs }.zipWithNext { a, b -> assertTrue("One plan at a time.", b.closedMs >= a.endedMs!!) }
        // The chart shows them although its bars begin much later.
        val end = seen(bars.last().openTimeEpochMs).input()
        val view = SnrzEngine.read(end)!!.routes.getValue(SnrzRoute.H1_M5)
        val kept = SnrzLedger(file).all()
        val shown = SnrzMarks.signals(view, kept)
        assertTrue(kept.filter { it.route == SnrzRoute.H1_M5 }.all { it in shown } && shown.first().closedMs < end.bars.getValue(SnrzFrame.M5).first().openTimeEpochMs)
    }

    @Test fun `an open signal gets the end that the bars after it give, however they arrive`() {
        val file = File(folder.root, "snrz.json")
        SnrzLedger(file) { 1L }.offer(SnrzEngine.read(input(one.closedMs))!!)
        for (until in listOf(one.closedMs + 600_000L, one.endedMs!! - 300_000L)) {
            SnrzLedger(file).settle(input(until))
            assertEquals(one.asOf(until).firstMs, SnrzLedger(file).all().first { it.id == one.id }.firstMs)
        }
        SnrzLedger(file).settle(input(one.endedMs!! + 3_000_000L))
        val s = SnrzLedger(file).all().first { it.id == one.id }
        assertEquals(listOf(one.end, one.endedMs, one.result, one.firstMs), listOf(s.end, s.endedMs, s.result, s.firstMs))
        // The bars right after a signal are missing: its end stays unknown and is not counted.
        val gap = SnrzLedger(null) { 5L }.also { it.offer(SnrzEngine.read(input(one.closedMs))!!) }
        gap.settle(input(Long.MAX_VALUE, bars.filter { it.openTimeEpochMs > one.closedMs + 86_400_000L }))
        assertEquals(SnrzEnd.LOST, gap.all().first { it.id == one.id }.end)
        assertEquals(0, SnrzTrack.of(gap.all().filter { it.alertedMs != null }).finished)
        assertTrue(gap.clear() && gap.all().isEmpty())
    }

    @Test fun `the reader publishes the newest request and tells each signal once`() {
        val jobs = ArrayList<Runnable>()
        val told = ArrayList<String>()
        var shown: SnrzReport? = null
        val reader = SnrzReader({ SnrzLedger(null) }, { r, _ -> shown = r }, { told += it.id }, { throw AssertionError(it) }, Executor { jobs += it })
        fun work() { while (jobs.isNotEmpty()) jobs.removeAt(0).run() }
        reader.ask(request(one.closedMs - 300_000L))
        reader.ask(request(one.closedMs))
        assertEquals("One job reads them all.", 1, jobs.size)
        work()
        assertEquals(one.closedMs, shown!!.asOfMs)
        assertEquals(1, told.count { it == one.id })
        var again: List<SnrzSignal>? = null
        reader.watch(request(one.closedMs)) { again = it }
        work()
        assertNotNull(again)
        assertTrue("The chart told it already.", again!!.isEmpty())
        // A replay reads the past and saves nothing.
        val past = SnrzReader({ SnrzLedger(null) }, { _, saved -> assertTrue(saved.isEmpty()) }, { throw AssertionError("A replay has no new signal.") }, worker = { it.run() })
        past.ask(request(one.closedMs, live = false))
    }
}
