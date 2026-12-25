package com.fot.core.p23

import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.events.BasisRisk
import com.fot.core.p23.marketdata.events.ContractBars
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.FlowScope
import com.fot.core.p23.marketdata.events.FuturesRolls
import com.fot.core.p23.marketdata.events.InstrumentKind
import com.fot.core.p23.marketdata.events.RollRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All contracts and prices are made for the test. */
class ContractsTest {
    private val day = 86_400_000L
    private val hour = 3_600_000L
    private fun spec(id: String, expiryDay: Long?, root: String = "GC", venue: String = "COMEX", kind: InstrumentKind = InstrumentKind.FUTURE) =
        ContractSpec(id, root, venue, kind, 0.1, 100.0, "USD", 1.0, 1.0, expiryMs = expiryDay?.times(day), source = "made for a test", readAtMs = 1)

    /** Six bars a day. The volume of a day is [volume] in total. */
    private fun bars(days: LongRange, base: Double, volume: (Long) -> Double) = days.flatMap { d -> (0 until 6).map { h ->
        val p = base + d * 0.5 + h * 0.1
        Candle(d * day + h * 4 * hour, p, p + 1, p - 1, p, volume(d) / 6)
    } }

    private val near = ContractBars(spec("GCG7", 60), bars(1L..58L, 2_000.0) { if (it < 40) 900.0 else 100.0 })
    private val far = ContractBars(spec("GCJ7", 120), bars(1L..100L, 2_010.0) { if (it < 40) 100.0 else 900.0 })

    @Test fun `it rolls on the day after the next contract was busier`() {
        val s = FuturesRolls.join(listOf(far, near), 4 * hour)
        val roll = s.rolls.single()
        assertEquals(41 * day, roll.atMs)
        assertEquals("GCG7" to "GCJ7", roll.from to roll.to)
        assertEquals(10.0, roll.gap!!, 1e-9)
        assertTrue(s.bars.zip(s.contracts).all { (b, c) -> c == if (b.openTimeEpochMs < 41 * day) "GCG7" else "GCJ7" })
        assertTrue("the traded prices stay", s.bars.all { b -> b in near.bars || b in far.bars })
        assertTrue(s.canJoin)
        val i = s.bars.indexOfFirst { it.openTimeEpochMs == 41 * day }
        assertEquals("the jump is gone", 0.0, s.joined[i].close - s.joined[i - 1].close - (0.5 - 0.5), 1e-9)
        assertEquals("bars before the roll stay as they were", s.bars.take(i), s.joined.take(i))
    }

    @Test fun `without busier days it rolls before the expiry`() {
        val s = FuturesRolls.join(listOf(near, far), 4 * hour, RollRule(daysBeforeExpiry = 5, busierDays = 0))
        assertEquals(55 * day, s.rolls.single().atMs)
    }

    @Test fun `bars that come later change nothing before them`() {
        val whole = FuturesRolls.join(listOf(near, far), 4 * hour)
        for (d in 5L..90L) for (cut in listOf(d * day, d * day + 9 * hour)) {
            fun upTo(c: ContractBars) = ContractBars(c.contract, c.bars.filter { it.openTimeEpochMs + 4 * hour <= cut })
            val part = FuturesRolls.join(listOf(upTo(near), upTo(far)), 4 * hour)
            assertEquals(whole.bars.take(part.bars.size), part.bars)
            assertEquals(whole.joined.take(part.bars.size), part.joined)
            assertEquals(whole.rolls.filter { it.atMs <= (part.bars.last().openTimeEpochMs) }, part.rolls)
        }
    }

    @Test fun `contracts without a common bar cannot be joined`() {
        val s = FuturesRolls.join(listOf(ContractBars(near.contract, near.bars.filter { it.openTimeEpochMs < 41 * day }), ContractBars(far.contract, far.bars.filter { it.openTimeEpochMs >= 41 * day })), 4 * hour)
        assertNull(s.rolls.single().gap)
        assertFalse(s.canJoin)
    }

    @Test fun `gold futures never give the order flow of spot gold`() {
        val gold = spec("XAUUSD", null, "XAUUSD", "Dukascopy", InstrumentKind.CFD)
        assertNotNull(FlowScope.problem(gold, near.contract))
        assertNotNull("not even the next contract", FlowScope.problem(near.contract, far.contract))
        assertNotNull("nor the same name at another venue", FlowScope.problem(gold, gold.copy(venue = "Another bank")))
        assertNull(FlowScope.problem(near.contract, near.contract))
    }

    @Test fun `a contract with impossible values is refused`() {
        assertEquals(emptyList<String>(), near.contract.problems())
        assertEquals(10.0, near.contract.tickValue, 1e-9)
        assertTrue(spec("GCX", null).problems().single().contains("expiry"))
        assertEquals(3, near.contract.copy(tickSize = 0.0, multiplier = Double.NaN, minLots = 5.0, maxLots = 1.0).problems().size)
    }

    @Test fun `the risk between two markets is measured, and too few bars say nothing`() {
        val same = BasisRisk.of(near.bars, near.bars)
        assertEquals(1.0, same.correlation!!, 1e-9)
        assertEquals(0.0, same.worstGapPct!!, 1e-9)
        assertNull(BasisRisk.of(near.bars.take(10), far.bars).correlation)
    }
}
