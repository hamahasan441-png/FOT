package com.fot.core.p23

import com.fot.core.p23.marketdata.events.DepthSnapshot
import com.fot.core.p23.marketdata.events.DepthUpdate
import com.fot.core.p23.marketdata.live.LiveBook
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantProvenance
import com.fot.core.p23.quant.SourceKind
import com.fot.core.p23.quant.VolumeSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.TreeMap
import kotlin.random.Random

/** The procedure is the one of `web-socket-streams.md` of the exchange. The books are made for the test. */
class LiveBookTest {
    private val from = QuantProvenance("test", "Test venue", "test", SourceKind.SYNTHETIC_FIXTURE, true, VolumeSemantics.UNKNOWN, 0, QuantDataQuality.GOOD, "made for a test")
    private fun book() = LiveBook("TESTUSD", "Test venue", "test", BigDecimal("0.01"), BigDecimal("0.001"))
    private fun levels(vararg l: Pair<String, String>) = l.map { BookLevel(BigDecimal(it.first), BigDecimal(it.second)) }
    private fun update(first: Long, last: Long, bids: List<BookLevel> = emptyList(), asks: List<BookLevel> = emptyList()) = DepthUpdate(testHead(1_000 + last, last), first, bids, asks)
    private fun snapshot(number: Long) = DepthSnapshot(testHead(1_000 + number, number), levels("100" to "1", "99.99" to "2"), levels("100.01" to "3", "100.02" to "4"))

    @Test fun `updates wait for the snapshot, and old ones are dropped`() {
        val b = book()
        assertFalse(b.needsSnapshot)
        b.update(update(100, 105, bids = levels("100" to "9")))
        b.update(update(106, 110, bids = levels("100" to "5")))
        assertTrue(b.needsSnapshot)
        assertFalse("a snapshot from before the first update leaves a hole", b.snapshot(snapshot(98)))
        assertFalse(b.ready)
        assertTrue(b.snapshot(snapshot(105)))
        val read = b.read(10, from)!!
        assertEquals(BigDecimal("5"), read.bids.first().size)
        assertEquals(BigDecimal("100"), read.bids.first().price)
        assertEquals(1L, b.updates)
    }

    @Test fun `a hole empties the book until the next snapshot`() {
        val b = book()
        b.snapshot(snapshot(10))
        b.update(update(11, 12, asks = levels("100.01" to "0")))
        assertEquals(100.02, b.bestAsk!!, 0.0)
        b.update(update(15, 16))
        assertFalse(b.ready)
        assertNull(b.read(10, from))
        assertNull(b.bestBid)
        assertEquals(1, b.holes)
        assertTrue(b.needsSnapshot)
        assertTrue(b.snapshot(snapshot(20)))
        assertTrue(b.ready)
    }

    @Test fun `a lost connection makes the book unknown`() {
        val b = book()
        b.snapshot(snapshot(10))
        b.lost()
        assertNull(b.read(5, from))
        assertFalse(b.needsSnapshot)
    }

    @Test fun `a crossed book is not shown`() {
        val b = book()
        b.snapshot(snapshot(10))
        b.update(update(11, 11, bids = levels("100.05" to "1")))
        assertNull(b.read(5, from))
    }

    @Test fun `it equals a book that saw every change, with any snapshot in between`() {
        val random = Random(11)
        repeat(40) {
            val truth = TreeMap<Int, Int>()
            for (p in 90..110) if (p != 100) truth[p] = random.nextInt(1, 50)
            val b = book()
            val at = random.nextInt(1, 60).toLong()
            fun side(low: Boolean) = truth.entries.filter { it.key < 100 == low && it.key != 100 }.sortedBy { if (low) -it.key else it.key }.map { BookLevel(BigDecimal(it.key), BigDecimal(it.value)) }
            var taken: DepthSnapshot? = null
            for (n in 1L..120L) {
                val price = (90..110).filter { it != 100 }.random(random)
                val size = if (random.nextInt(3) == 0) 0 else random.nextInt(1, 50)
                if (size == 0) truth.remove(price) else truth[price] = size
                val change = listOf(BookLevel(BigDecimal(price), BigDecimal(size)))
                b.update(if (price < 100) update(n, n, bids = change) else update(n, n, asks = change))
                if (n == at) taken = DepthSnapshot(testHead(2_000, n), side(true), side(false))
                // The answer with the snapshot arrives some updates later.
                if (n == at + 25) assertTrue(b.snapshot(taken!!))
            }
            val read = b.read(100, from)
            if (truth.headMap(100).isEmpty() || truth.tailMap(101).isEmpty()) return@repeat
            assertEquals(side(true), read!!.bids.map { BookLevel(it.price.setScale(0), it.size.setScale(0)) })
            assertEquals(side(false), read.asks.map { BookLevel(it.price.setScale(0), it.size.setScale(0)) })
        }
    }
}
