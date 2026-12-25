package com.fot.core.p23

import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.events.ConnectionStatus
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.FeedChecks
import com.fot.core.p23.marketdata.events.FeedFlag
import com.fot.core.p23.marketdata.events.FeedGate
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.marketdata.events.SentimentSnapshot
import com.fot.core.p23.marketdata.events.Trade
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.TradeClassificationMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import kotlin.random.Random

internal fun testHead(at: Long, number: Long?, received: Long = at + 20, id: String = "TESTUSD") =
    EventHead("test", "Test venue", id, at, received, number, DataProvenance("test", "test", id, "fixture", "made for a test", received))

internal fun testTrade(number: Long, at: Long = 1_000L + number, price: String = "100", size: String = "1", taker: AggressorSide = AggressorSide.BUY) =
    Trade(testHead(at, number), "$number", BigDecimal(price), BigDecimal(size), taker, TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG)

class FeedGateTest {
    private fun numbers(events: List<com.fot.core.p23.marketdata.events.FeedEvent>) = events.map { it.head.sequence!! }

    @Test fun `an early event waits for the missing one, and nothing comes twice`() {
        val gate = FeedGate()
        assertEquals(listOf(1L), numbers(gate.offer(testTrade(1), 0)))
        assertEquals(emptyList<Long>(), numbers(gate.offer(testTrade(3), 10)))
        assertEquals(emptyList<Long>(), numbers(gate.offer(testTrade(3), 11)))
        val out = gate.offer(testTrade(2), 20)
        assertEquals(listOf(2L, 3L), numbers(out))
        assertTrue(out.all { it.head.flags.isEmpty() })
        assertEquals(emptyList<Long>(), numbers(gate.offer(testTrade(2), 30)))
        assertEquals(2L, gate.duplicates)
        assertEquals(0L, gate.holes)
    }

    @Test fun `a hole that is not filled in time is named and never filled in`() {
        val gate = FeedGate(holdMs = 500)
        gate.offer(testTrade(1), 0)
        gate.offer(testTrade(5), 100)
        assertEquals(emptyList<Long>(), numbers(gate.due(599)))
        val out = gate.due(600)
        assertEquals(listOf(5L), numbers(out))
        assertTrue(FeedFlag.GAP_BEFORE in out.single().head.flags)
        assertEquals(1L, gate.holes)
        assertEquals(3L, gate.missing)
        // The missing ones come too late. They would break the order, so they are not used.
        assertEquals(emptyList<Long>(), numbers(gate.offer(testTrade(3), 700)))
    }

    @Test fun `the waiting room is bounded`() {
        val gate = FeedGate(room = 10, holdMs = 1_000_000)
        gate.offer(testTrade(1), 0)
        val out = (3L..60L).flatMap { gate.offer(testTrade(it), 1) }
        assertTrue(gate.waiting <= 10)
        assertEquals((3L..60L).toList(), numbers(out))
        assertEquals(1, out.count { FeedFlag.GAP_BEFORE in it.head.flags })
    }

    @Test fun `events that were mixed up within the room come out in order`() {
        val random = Random(7)
        repeat(50) {
            val gate = FeedGate(room = 64, holdMs = 1_000_000)
            val sent = (1L..500L).toList().chunked(20).flatMap { it.shuffled(random) }
            val first = sent.indexOf(1L)
            val out = gate.offer(testTrade(1), 0) + sent.filterIndexed { i, _ -> i != first }.flatMap { gate.offer(testTrade(it), 0) }
            assertEquals((1L..500L).toList(), numbers(out))
            assertEquals(0L, gate.holes)
        }
    }

    @Test fun `a time that goes back is flagged, and a restart begins anywhere`() {
        val gate = FeedGate()
        gate.offer(testTrade(1, at = 5_000), 0)
        assertTrue(FeedFlag.OUT_OF_ORDER in gate.offer(testTrade(2, at = 4_000), 0).single().head.flags)
        gate.restart()
        assertFalse(FeedFlag.GAP_BEFORE in gate.offer(testTrade(900, at = 6_000), 0).single().head.flags)
    }

    @Test fun `impossible values and clocks are flagged and never repaired`() {
        val crossed = Quote(testHead(1_000, 1), BigDecimal("101"), BigDecimal("100"))
        val checked = FeedChecks.check(crossed) as Quote
        assertTrue(FeedFlag.INVALID in checked.head.flags)
        assertFalse(checked.head.usable)
        assertEquals(BigDecimal("101"), checked.bid)
        assertTrue(FeedFlag.CLOCK_SKEW in FeedChecks.check(testTrade(1, at = 100_000).let { it.with(it.head.copy(receivedMs = 1_000)) }).head.flags)
        assertTrue(FeedChecks.check(testTrade(1)).head.flags.isEmpty())
        assertTrue(FeedFlag.INVALID in FeedChecks.check(SentimentSnapshot(testHead(1_000, null), 1_000, 80.0, 40.0)).head.flags)
        assertTrue(FeedChecks.check(ConnectionStatus(testHead(1_000, null, id = ""), ProviderConnectionState.CONNECTED, "")).head.flags.isEmpty())
    }

    @Test fun `sentiment can be used only when it was public and here`() {
        assertEquals(9_000L, SentimentSnapshot(testHead(1_000, null, received = 2_000), 9_000, 60.0, 40.0).knownMs)
        assertEquals(12_000L, SentimentSnapshot(testHead(1_000, null, received = 12_000), 9_000, 60.0, 40.0).knownMs)
    }
}
