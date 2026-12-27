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
        assertEquals(0, gap.track().finished)
        assertTrue(gap.clear() && gap.all().isEmpty())
    }

    @Test fun `the reader publishes the newest request and tells each signal once`() {
        val jobs = ArrayList<Runnable>()
        val told = ArrayList<String>()
        var shown: SnrzReport? = null
        val reader = SnrzReader({ SnrzLedger(null) }, { r, _ -> shown = r }, { told += it.id }, { throw AssertionError(it) }, Executor { jobs += it })
        fun work() { while (jobs.isNotEmpty()) jobs.removeAt(0).run() }
        reader.ask(SnrzRequest(input(one.closedMs - 300_000L), live = true))
        reader.ask(SnrzRequest(input(one.closedMs), live = true))
        assertEquals("One job reads them all.", 1, jobs.size)
        work()
        assertEquals(one.closedMs, shown!!.asOfMs)
        assertEquals(1, told.count { it == one.id })
        var again: List<SnrzSignal>? = null
        reader.watch(SnrzRequest(input(one.closedMs), live = true)) { again = it }
        work()
        assertNotNull(again)
        assertTrue("The chart told it already.", again!!.isEmpty())
        // A replay reads the past and saves nothing.
        val past = SnrzReader({ SnrzLedger(null) }, { _, saved -> assertTrue(saved.isEmpty()) }, { throw AssertionError("A replay has no new signal.") }, worker = { it.run() })
        past.ask(SnrzRequest(input(one.closedMs), live = false))
    }
}
