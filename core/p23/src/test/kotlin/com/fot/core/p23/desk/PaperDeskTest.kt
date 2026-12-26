package com.fot.core.p23.desk

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.BookSyncState
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantProvenance
import com.fot.core.p23.quant.SourceKind
import com.fot.core.p23.quant.VolumeSemantics
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

/** Ten strategies on one paper account, with bars that arrive as the exchange finishes them. */
class PaperDeskTest {
    @get:Rule val tmp = TemporaryFolder()

    private val m15 = 15 * 60_000L
    private val day = AccountPoint.DAY_MS
    // A Monday, 00:00 UTC.
    private val monday = 1_797_811_200_000L
    private val warm = 400

    /** Finished bars of every market. The longer bars are made of those of 15 minutes, like on an exchange. */
    private inner class Exchange(days: Int, change: (market: String, atMs: Long, dice: Random) -> Double = { _, _, dice -> dice.nextGaussian() * 0.004 }) {
        private val end = monday + days * day
        private val all = HashMap<DeskSeries, List<Candle>>()
        val down = HashSet<String>()
        var now = monday
        private val quarter = MARKETS.withIndex().associate { (n, symbol) ->
            val dice = Random(100L + n)
            var price = 100.0
            val from = monday - warm * 16 * m15
            symbol to (0 until (end - from) / m15).map { i ->
                val at = from + i * m15
                val open = price
                price = open * (1 + change(symbol, at, dice))
                Candle(at, open, maxOf(open, price) * (1 + dice.nextDouble() * 0.001), minOf(open, price) * (1 - dice.nextDouble() * 0.001), price, 10.0)
            }
        }

        fun bars(s: DeskSeries): List<Candle> = all.getOrPut(s) {
            quarter.getValue(s.instrument.symbol).groupBy { Math.floorDiv(it.openTimeEpochMs, s.stepMs) }.toSortedMap().map { (n, part) ->
                Candle(n * s.stepMs, part.first().open, part.maxOf { it.high }, part.minOf { it.low }, part.last().close, part.sumOf { it.volume })
            }
        }

        /** Bars of the exchange have no gaps, so their place follows from their time. */
        fun closed(s: DeskSeries, sinceMs: Long = 0): List<Candle> = bars(s).let { all ->
            check(now <= end) { "The test ran out of bars" }
            fun place(ms: Long) = ((ms - all.first().openTimeEpochMs) / s.stepMs).toInt().coerceIn(0, all.size)
            all.subList(place(sinceMs), place(now)).toList()
        }

        fun fetch(s: DeskSeries, sinceMs: Long): ProviderResult<List<Candle>> =
            if (s.instrument.symbol in down) ProviderResult.Failure("OFFLINE", "No answer.") else ProviderResult.Success(closed(s, sinceMs))
    }

    private fun series(symbol: String, timeframe: Timeframe) = DeskSeries(Instrument(InstrumentId(symbol), symbol, symbol, AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false), timeframe)

    /** Buys on every bar that closes above [above]. */
    private fun buyer(id: String, stopPct: Double = 1.0, above: Double = 1.0): StrategyDefinition {
        val built = StrategyBuilder.create(id, "Always in", StrategyCategory.TREND_FOLLOWING).description("Test rule.").version("1.0.0").createdAt(monday)
            .assetClasses(AssetClass.CRYPTO).timeframeFilter(PaperDesk.TIMEFRAMES.toSet())
            .entry(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(above)))
            .exit(RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(0.0001)))
            .stop(StopRule.Percent(stopPct)).target(TargetRule.RiskReward(2.0)).risk(RiskRequirements(maxRiskPerTradePercent = 1.0, minRiskReward = 1.5))
            .regimeAssumption("None.").weakness("Test only.").build(monday)
        return (built as BuildResult.Success).strategy
    }

    private val costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.01, commissionPct = 0.0)
    private fun plan(kind: SlotKind, rule: StrategyDefinition, on: DeskSeries) = SlotPlan(kind, rule.name, rule, on, costs, versionId = "${rule.id}@${rule.version}".takeIf { kind == SlotKind.CONTENDER })
    private fun PaperDesk.put(ex: Exchange, kind: SlotKind, rule: StrategyDefinition, on: DeskSeries) = add(plan(kind, rule, on), ex.closed(on).takeLast(warm), ex.now)
    private fun PaperDesk.round(ex: Exchange) = round(ex.now, ex::fetch)
    private fun DeskTrade.result() = copy(entryDelayMs = 0)

    private fun PaperDesk.fill(ex: Exchange) {
        for ((n, symbol) in MARKETS.withIndex()) {
            assertNull(put(ex, SlotKind.CONTENDER, buyer("c$n", 0.8 + n / 10.0), series(symbol, if (n % 2 == 0) Timeframe.M15 else Timeframe.H1)))
            assertNull(put(ex, SlotKind.OBSERVER, buyer("o$n", 1.5), series(symbol, if (n % 2 == 0) Timeframe.H4 else Timeframe.M15)))
        }
    }

    @Test fun `a desk that was off makes the trades it would have made`() {
        val ex = Exchange(days = 12)
        val always = PaperDesk(tmp.newFolder("always"), keepBars = 700, maxBars = 900).apply { fill(ex) }
        val folder = tmp.newFolder("sometimes")
        var sometimes = PaperDesk(folder, keepBars = 1_000, maxBars = 1_500).apply { fill(ex) }
        val dice = Random(5)
        var next = 30
        for (i in 1..12 * 24) {
            ex.now = monday + i * 4 * m15
            always.round(ex)
            if (i == next || i == 12 * 24) {
                // The app was gone in between.
                sometimes = PaperDesk(folder, keepBars = 1_000, maxBars = 1_500)
                sometimes.round(ex)
                assertNull(sometimes.warning)
                next += 1 + dice.nextInt(150)
            }
        }
        assertTrue("${always.trades().size}", always.trades().size > 150)
        assertEquals(always.trades().map { it.result() }.sortedBy { it.id }, sometimes.trades().map { it.result() }.sortedBy { it.id })
        assertEquals(always.equity(), sometimes.equity(), 1e-6)
        assertEquals(always.state.account, sometimes.state.account)
        assertTrue("some trades met a limit", always.state.account.size > 1 && always.trades().any { it.kind == SlotKind.OBSERVER })
        assertTrue("late orders are known", sometimes.trades().any { it.entryDelayMs > day / 2 } && always.trades().all { it.entryDelayMs < 4 * m15 })
        assertTrue("the account is the sum of its trades", kotlin.math.abs(PaperDesk.START + always.trades().sumOf { it.netPnl } + always.state.slots.sumOf { it.session.position?.realizedNet() ?: 0.0 } - always.equity()) < 500)
    }

    @Test fun `extra observers make room first, and the trend rule of the same market last`() {
        val ex = Exchange(days = 12).apply { now = monday + 6 * day }
        val desk = PaperDesk(null)
        for (o in DeskObservers.ALL) assertNull(desk.put(ex, SlotKind.OBSERVER, o.rule, series(o.symbol, o.timeframe)))
        val gone = ArrayList<DeskSlot>()
        while (true) { val next = DeskObservers.leaves(desk.state.slots, "SOLUSDT") ?: break; gone += next; repeat(2) { desk.remove(next.id) } }
        assertEquals(PaperDesk.SLOTS, gone.size)
        val trend = DeskObservers.ALL.first().rule.id
        assertEquals(List(5) { false } + List(5) { true }, gone.map { it.strategy.id == trend })
        assertEquals("SOLUSDT", gone.last().series.instrument.symbol)
        assertNull(desk.put(ex, SlotKind.CONTENDER, buyer("c"), series("BTCUSDT", Timeframe.H1)))
        assertNull("a contender never makes room", DeskObservers.leaves(desk.state.slots, "SOLUSDT"))
    }

    @Test fun `shorter candles say whether the stop or the target came first`() {
        val ex = Exchange(days = 20) { _, _, dice -> dice.nextGaussian() * 0.008 }
        val on = series("BTCUSDT", Timeframe.H4)
        val quarters = series("BTCUSDT", Timeframe.M15)
        fun inside(bar: Candle) = ex.bars(quarters).filter { it.openTimeEpochMs in bar.openTimeEpochMs until bar.openTimeEpochMs + on.stepMs }
        fun desk(minutes: (Candle) -> List<Candle>?, everyBars: Int): PaperDesk {
            ex.now = monday
            val desk = PaperDesk(null).apply { put(ex, SlotKind.CONTENDER, buyer("a", 1.0), on); put(ex, SlotKind.OBSERVER, buyer("b", 1.0), on) }
            while (ex.now < monday + 20 * day) { ex.now = minOf(ex.now + everyBars * on.stepMs, monday + 20 * day); desk.round(ex.now, ex::fetch) { s, bar -> assertEquals(on, s); minutes(bar) } }
            return desk
        }
        val asked = ArrayList<Long>()
        val desk = desk({ asked += it.openTimeEpochMs; inside(it) }, 1)
        val told = desk.trades().filter { it.insideBar == InsideBar.MINUTES }
        assertTrue("$told", told.count { it.exitReason == "TAKE_PROFIT" } > 2 && told.count { it.exitReason == "STOP_LOSS" } > 2)
        assertEquals("both slots of a market share one question", asked.size, asked.toSet().size)
        // The first quarter of an hour that touched a price of the trade is the end of it.
        for (t in told) {
            val stop = t.entryPrice * 0.99
            val target = t.entryPrice * 1.02
            val first = ex.bars(quarters).first { it.openTimeEpochMs >= t.entryTimeMs && (it.low <= stop || it.high >= target) }
            assertEquals(t.toString(), if (first.low <= stop) "STOP_LOSS" else "TAKE_PROFIT", t.exitReason)
        }
        assertEquals("a pause changes nothing", desk.trades().map { it.result() }, desk(::inside, 1_000).trades().map { it.result() })

        // Without them the stop counts, and the trade says so.
        val blind = desk({ null }, 1).trades().filter { it.insideBar != null }
        assertTrue(blind.isNotEmpty() && blind.all { it.insideBar == InsideBar.WORST_CASE && it.exitReason == "STOP_LOSS" })
        val broken = desk({ error("no network") }, 1).trades().filter { it.insideBar != null }
        assertEquals(blind, broken)
    }

    @Test fun `an order pays the spread that was measured when it was filled`() {
        val ex = Exchange(days = 4)
        val folder = tmp.newFolder()
        val on = series("PAXGUSDT", Timeframe.M15)
        val desk = PaperDesk(folder).apply { put(ex, SlotKind.CONTENDER, buyer("a", 1.0), on) }
        ex.now = monday + day
        desk.round(ex)
        assertTrue("never measured", desk.trades().isNotEmpty() && desk.trades().all { it.spreadPct == null })
        while (desk.state.slots.single().session.pendingEntry == null) { ex.now += m15; desk.round(ex) }
        desk.spreads.add(mapOf("PAXGUSDT" to MeasuredSpread(ex.now + 3_000, 0.4)))
        ex.now += m15
        desk.round(ex)
        val open = desk.state.slots.single().session.position!!
        val raw = ex.bars(on).single { it.openTimeEpochMs == open.entryTimeMs }.open
        assertEquals(0.4, desk.state.slots.single().entrySpreadPct!!, 0.0)
        assertEquals("half of the spread and the slippage", raw * 1.002 * 1.0001, open.entryPrice, 1e-9)

        // One value says nothing about other times. Many give a typical one.
        assertNull(desk.spreads.at("PAXGUSDT", monday))
        desk.spreads.add(mapOf("XRPUSDT" to MeasuredSpread(1, Double.NaN)))
        for (i in 1..30) desk.spreads.add(mapOf("PAXGUSDT" to MeasuredSpread(monday - i * day, i / 100.0)))
        assertEquals(0.16, PaperDesk(folder).spreads.at("PAXGUSDT", monday + 10 * day)!!, 1e-9)
        assertEquals(0.4, desk.spreads.at("PAXGUSDT", open.entryTimeMs)!!, 0.0)
        assertNull(desk.spreads.at("XRPUSDT", 1))
        while (desk.trades().none { it.entryTimeMs == open.entryTimeMs }) { ex.now += m15; desk.round(ex) }
        assertEquals(0.4, desk.trades().single { it.entryTimeMs == open.entryTimeMs }.spreadPct!!, 0.0)
        // The usual spread changes while a trade is open. The trade keeps what it paid.
        while (desk.state.slots.single().session.position == null) { ex.now += m15; desk.round(ex) }
        val later = desk.state.slots.single().session.position!!.entryTimeMs
        assertEquals(0.16, desk.state.slots.single().entrySpreadPct!!, 1e-9)
        for (i in 31..90) desk.spreads.add(mapOf("PAXGUSDT" to MeasuredSpread(monday - i * day, 3.0)))
        while (desk.trades().none { it.entryTimeMs == later }) { ex.now += m15; desk.round(ex) }
        assertEquals(0.16, desk.trades().single { it.entryTimeMs == later }.spreadPct!!, 1e-9)
        assertEquals("a restart goes on with the open trade", emptyMap<String, String>(), PaperDesk(folder).apply { round(ex) }.broken)
    }

    @Test fun `the spread of a book counts for the whole order`() {
        fun book(bids: List<Pair<String, String>>, asks: List<Pair<String, String>>) = BookSnapshot("X", "v", "f", 1, bids.map { BookLevel(it.first.toBigDecimal(), it.second.toBigDecimal()) }, asks.map { BookLevel(it.first.toBigDecimal(), it.second.toBigDecimal()) },
            1, BookSyncState.SYNCHRONIZED, isCompleteSnapshot = true, provenance = QuantProvenance("f", "v", "f", SourceKind.EXCHANGE_BOOK_STREAM, isSynthetic = false, volumeSemantics = VolumeSemantics.UNKNOWN, capturedAtMs = 1, quality = QuantDataQuality.GOOD, licenseLabel = "test"))
        val b = book(listOf("99" to "1", "98" to "100"), listOf("101" to "1", "102" to "100"))
        assertEquals("the best price is enough", 2.0, DeskSpreads.measure(b, 90.0)!!, 1e-9)
        assertTrue("it is not", DeskSpreads.measure(b, 5_000.0)!! > 3.9)
        assertNull("too thin", DeskSpreads.measure(b, 50_000.0))
        assertNull(DeskSpreads.measure(book(emptyList(), listOf("101" to "1")), 10.0))
    }

    @Test fun `the best of many useless strategies is not called good`() {
        val ex = Exchange(days = 1)
        val desk = PaperDesk(null)
        for (n in 1..10) desk.put(ex, SlotKind.OBSERVER, buyer("rule $n", 1.0), series(MARKETS[n % MARKETS.size], Timeframe.H1))
        val slots = desk.state.slots
        assertEquals("No strategy is proven yet.", desk.board().summary)
        assertTrue(desk.board().scores.all { it.verdict == DeskVerdict.TOO_EARLY && it.luck == null })
        assertNull(DeskBoard(emptyList(), emptyList(), 0).summary)

        fun trades(slot: DeskSlot, count: Int, r: (Int) -> Double) = List(count) { i ->
            DeskTrade("${slot.id}-$i", slot.id, slot.kind, null, "x", "1", slot.name, "BTCUSDT", Timeframe.H1, com.fot.core.model.Direction.LONG, i * day, i * day + 1, 100.0, 101.0, 1.0, r(i), 0.0, r(i), "TAKE_PROFIT", "", com.fot.core.autonomous.paper.PaperTradingEngine.ENGINE_VERSION)
        }
        // 300 desks of ten rules that win 1 R or lose 1 R by a coin, looked at after every 20 trades.
        val dice = Random(11)
        var good = 0
        var bad = 0
        var naive = 0
        val lead = ArrayList<Double>()
        repeat(300) {
            val all = slots.map { s -> trades(s, 400) { if (dice.nextBoolean()) 1.0 else -1.0 } }
            val looks = (40..400 step 20).map { n -> DeskBoard(slots, all.flatMap { it.take(n) }, 10).scores }
            if (looks.any { l -> l.any { it.verdict == DeskVerdict.EARNS } }) good++
            if (looks.any { l -> l.any { it.verdict == DeskVerdict.LOSES } }) bad++
            if (looks.any { l -> l.any { s -> s.evidence.rMultiples.let { it.average() * kotlin.math.sqrt(it.size.toDouble()) > 1.645 } } }) naive++
            val first = DeskBoard(slots, all.flatMap { it.take(30) }, 10).scores
            lead += first.maxOf { it.evidence.meanR!! }
            assertTrue(first.all { it.verdict != DeskVerdict.TOO_EARLY })
        }
        assertTrue("$good and $bad of 300 desks were wrong, with the usual test $naive", good <= 15 && bad <= 15 && naive > 200)
        val told = DeskBoard(slots, slots.flatMap { s -> trades(s, 30) { if (it % 2 == 0) 1.0 else -1.0 } }, 10).scores.first()
        assertEquals("the luck that is named is the luck there is", lead.average(), told.luck!!, 0.02)
        assertTrue(told.text, told.text.startsWith("I don't know. This can be luck: the best of 10 useless strategies shows about +0.2") && told.verdict == DeskVerdict.UNKNOWN)

        // A real edge is found, and sooner when fewer were tried.
        fun edge(count: Int) = trades(slots[0], count) { if (it % 20 < 13) 1.0 else -1.0 }
        fun score(count: Int, tried: Int = 10) = DeskBoard(slots.take(1), edge(count), tried).scores.single()
        val needed = (30..1_000).first { score(it).verdict == DeskVerdict.EARNS }
        assertTrue("$needed", needed in 100..220)
        assertEquals("the forecast of it was about right", needed.toDouble(), score(60).needed!!.toDouble(), 0.4 * needed)
        assertEquals("Proven to earn on paper: 1. Always in.", DeskBoard(slots.take(1), edge(400), 10).summary)
        assertTrue(DeskBoard(slots.take(1), edge(400).map { it.copy(rMultiple = -it.rMultiple) }, 10).scores.single().verdict == DeskVerdict.LOSES)
        // Slots that are gone count as tries, so the thirtieth strategy needs more.
        val late = slots[0].copy(id = "s30")
        assertTrue((30..1_000).first { n -> DeskBoard(listOf(late), edge(n).map { it.copy(slotId = "s30") }, 30).scores.single().verdict == DeskVerdict.EARNS } > needed)
        assertEquals(0.05, (1..100_000).sumOf { DeskBoard.level(it) }, 1e-5)

        val ahead = DeskBoard(slots, slots.flatMap { s -> trades(s, 40) { if (it % 20 < 11) 1.0 else -1.0 } }, 10).summary!!
        assertEquals("No strategy is proven yet. 10 slots are above zero, but markets move together, so that is not 10 proofs.", ahead)
    }

    private fun com.fot.core.autonomous.paper.PaperOpenPosition.realizedNet() = realizedGross - commission

    @Test fun `the losses of all slots stop every slot until the next day and week`() {
        // Every market falls all the time, so every trade is a loss.
        val ex = Exchange(days = 15) { _, at, dice -> if (at < monday) dice.nextGaussian() * 0.001 else -0.002 + dice.nextGaussian() * 0.0005 }
        val desk = PaperDesk(null).apply { for ((n, symbol) in MARKETS.withIndex()) for (k in 0..1) put(ex, SlotKind.CONTENDER, buyer("c$n$k", 0.5 + k / 10.0), series(symbol, Timeframe.M15)) }
        assertEquals(10, desk.state.slots.size)
        ex.now = monday + 4 * day
        desk.round(ex)
        val trades = desk.trades()
        fun lost(from: Long, days: Int) = trades.filter { it.entryTimeMs in from until from + days * day }.sumOf { -it.netPnl } / PaperDesk.START * 100
        for (d in 0..1) assertTrue("day $d: ${lost(monday + d * day, 1)}", lost(monday + d * day, 1) in 1.95..2.6)
        assertTrue("the week: ${lost(monday, 7)}", lost(monday, 7) in 4.95..5.6)
        val lastOfWeek = trades.maxOf { it.entryTimeMs }
        ex.now = monday + 7 * day
        desk.round(ex)
        assertEquals("nothing more in this week", lastOfWeek, desk.trades().maxOf { it.entryTimeMs })

        // The next week trades again until the account is 10 % under its highest value. Then only the owner starts it again.
        ex.now = monday + 14 * day
        desk.round(ex)
        assertTrue(desk.trades().maxOf { it.entryTimeMs } > monday + 7 * day)
        assertTrue("${desk.state.account.last().drawdownPct}", desk.state.account.last().drawdownPct in 7.0..11.0)
        val before = desk.trades().size
        desk.startNewPeak(ex.now)
        assertEquals(0.0, desk.state.account.last().drawdownPct, 0.0)
        ex.now = monday + 15 * day
        desk.round(ex)
        assertTrue(desk.trades().size > before && desk.trades().drop(before).all { it.entryTimeMs >= monday + 14 * day })
    }

    @Test fun `a limit that was reached stays reached`() {
        var p = AccountPoint(monday + m15, 100_000.0)
        p = p.next(monday + 2 * m15, 97_900.0, 10.0)
        p = p.next(monday + 3 * m15, 100_500.0, 10.0)
        assertEquals(-2.1, p.riskAt(p.timeMs).dailyPnlPct, 1e-9)
        assertEquals("a new day", 0.0, p.riskAt(monday + day).dailyPnlPct, 0.0)
        assertEquals("the same week", -2.1, p.riskAt(monday + day).weeklyPnlPct!!, 1e-9)
        assertEquals("a new week", 0.0, p.riskAt(monday + 7 * day).weeklyPnlPct!!, 0.0)
        assertEquals("a new peak", 0.0, p.drawdownPct, 0.0)
        // A bar that ends at midnight belongs to the day before, an order at midnight to the new one.
        p = p.next(monday + day, 98_000.0, 10.0)
        assertEquals(100_000.0, p.dayStart, 0.0)
        assertEquals(0.0, p.riskAt(monday + day).dailyPnlPct, 0.0)
        p = p.next(monday + day + m15, 97_000.0, 10.0)
        assertEquals(98_000.0, p.dayStart, 0.0)
        p = p.next(monday + 2 * day, 90_000.0, 10.0).next(monday + 3 * day, 120_000.0, 10.0)
        assertTrue("only the owner ends the largest loss", p.drawdownPct >= 10.0)
    }

    @Test fun `a stopped desk makes no entry and its open trades keep their stop`() {
        val ex = Exchange(days = 6)
        val desk = PaperDesk(tmp.newFolder()).apply { put(ex, SlotKind.CONTENDER, buyer("a", 1.0), series("BTCUSDT", Timeframe.M15)) }
        ex.now = monday + day
        desk.round(ex)
        while (desk.state.slots.single().session.position == null) { ex.now += m15; desk.round(ex) }
        val stopped = ex.now + 60_000
        desk.stop(stopped)
        assertNull("nothing to wake up for", desk.nextBarMs())
        val open = desk.state.slots.single().session.position!!
        val before = desk.trades().size
        ex.now = monday + 4 * day
        assertEquals(0, desk.round(ex).bars)
        desk.start(ex.now + 1)
        ex.now = monday + 5 * day
        desk.round(ex)
        val after = desk.trades().drop(before)
        assertEquals(open.entryTimeMs, after.first().entryTimeMs)
        assertTrue("it ended while the desk was stopped", after.first().exitTimeMs < monday + 4 * day)
        assertTrue(after.size > 1 && after.drop(1).all { it.entryTimeMs > monday + 4 * day })
        assertEquals(ex.now + m15, desk.nextBarMs())
    }

    @Test fun `trades of two engines are never added together`() {
        val ex = Exchange(days = 6)
        val folder = tmp.newFolder()
        val old = PaperDesk(folder, engineVersion = 1).apply { put(ex, SlotKind.CONTENDER, buyer("a", 1.0), series("ETHUSDT", Timeframe.M15)) }
        ex.now = monday + 2 * day
        old.round(ex)
        while (old.state.slots.single().session.position == null) { ex.now += m15; old.round(ex) }
        val n = old.trades().size
        val new = PaperDesk(folder, engineVersion = 2)
        ex.now = monday + 6 * day
        new.round(ex)
        val later = new.trades().drop(n)
        assertTrue("the trade that was open began with the old engine", later.first().mixed)
        assertTrue(later.size > 1 && later.drop(1).none { it.mixed } && later.all { it.engineVersion == 2 })
        val evidence = DeskEvidence(new.trades(), engineVersion = 2)
        assertEquals(later.size - 1, evidence.trades.size)
        assertEquals(n + 1, evidence.leftOut)
    }

    @Test fun `the owner ends a slot`() {
        val ex = Exchange(days = 3)
        val desk = PaperDesk(tmp.newFolder())
        val on = series("SOLUSDT", Timeframe.M15)
        desk.put(ex, SlotKind.CONTENDER, buyer("a", 1.0), on)
        assertNotNull("the same rule on the same bars", desk.obstacle(plan(SlotKind.OBSERVER, buyer("a", 1.0), on)))
        assertNotNull("too short", desk.obstacle(plan(SlotKind.OBSERVER, buyer("b", 1.0), series("SOLUSDT", Timeframe.M5))))
        ex.now = monday + day
        desk.round(ex)
        while (desk.state.slots.single().session.position == null) { ex.now += m15; desk.round(ex) }
        val slot = desk.state.slots.single()
        val before = desk.equity()
        desk.remove(slot.id)
        assertNotNull(desk.state.slots.single().ending)
        ex.now += m15
        val round = desk.round(ex)
        assertEquals(PaperTradingEngine.OWNER_EXIT, round.trades.single().exitReason)
        assertTrue("it is free again", desk.state.slots.isEmpty() && desk.freeSlot() == 1)
        assertEquals("what it earned stays in the account", before, desk.equity(), 60.0)
        assertEquals(desk.equity(), PaperDesk.START + desk.state.endedPnl, 1e-6)
        assertTrue(DeskEvidence(round.trades).trades.isEmpty())

        // A version that is no longer in use ends too, and an observer has none.
        desk.put(ex, SlotKind.CONTENDER, buyer("c", 1.0, above = 1e9), on)
        desk.put(ex, SlotKind.OBSERVER, buyer("d", 1.0, above = 1e9), on)
        desk.endContenders { it == "c@1.0.0" }
        assertEquals(2, desk.state.slots.size)
        desk.endContenders { false }
        assertEquals(SlotKind.OBSERVER, desk.state.slots.single().kind)
    }

    @Test fun `a lost market, lost bars and a cut line do not end the desk`() {
        val ex = Exchange(days = 8)
        val folder = tmp.newFolder()
        val twin = PaperDesk(tmp.newFolder())
        val desk = PaperDesk(folder)
        for (d in listOf(desk, twin)) { d.put(ex, SlotKind.CONTENDER, buyer("a", 1.0), series("BTCUSDT", Timeframe.M15)); d.put(ex, SlotKind.OBSERVER, buyer("b", 1.0), series("XRPUSDT", Timeframe.M15)) }
        ex.now = monday + 2 * day
        twin.round(ex)
        ex.down += "XRPUSDT"
        desk.round(ex)
        assertEquals("No answer.", desk.problems.values.single())
        assertTrue("the other market goes on", desk.trades().all { it.symbol == "BTCUSDT" } && desk.trades().size > 3)
        assertEquals(DeskSeries::class, desk.problems.keys.single()::class)
        ex.down.clear()
        ex.now = monday + 3 * day
        desk.round(ex)
        twin.round(ex)
        assertTrue(desk.problems.isEmpty())
        assertEquals(twin.trades().filter { it.symbol == "BTCUSDT" }.size, desk.trades().filter { it.symbol == "BTCUSDT" }.size)

        // The bars are gone and the last trade was cut while it was written.
        File(folder, "bars").listFiles()!!.forEach { it.delete() }
        val log = File(folder, "trades.jsonl")
        val lines = log.readLines()
        log.writeText(lines.dropLast(1).joinToString("") { it + "\n" } + lines.last().take(40))
        val again = PaperDesk(folder)
        assertEquals(lines.size - 1, again.trades().size)
        ex.now = monday + 8 * day
        assertTrue(again.nextBarMs()!! < ex.now)
        ex.down += listOf("BTCUSDT", "XRPUSDT")
        again.round(ex)
        assertEquals("without its bars a session waits", 2, again.broken.size)
        ex.down.clear()
        again.round(ex)
        assertTrue(again.broken.toString(), again.broken.isEmpty())
        desk.round(ex)
        assertEquals(desk.trades().drop(lines.size).map { it.result() }, again.trades().drop(lines.size - 1).map { it.result() })
        assertEquals(desk.equity(), again.equity(), 1e-6)

        ex.now += 1
        val tooLong = again.round(ex.now + day, { _, _ -> ProviderResult.Failure(LiveSources.TOO_MANY_BARS, "") })
        assertEquals(0, tooLong.bars)
        assertTrue(again.problems.values.all { "too long" in it })
        assertFalse(again.state.stopped)
    }

    /** Live bars come from one market, so such a rule would hold a slot and never trade. */
    @Test fun `a rule that needs what live bars do not have gets no slot`() {
        val ex = Exchange(1)
        val desk = PaperDesk(null)
        val on = series("BTCUSDT", Timeframe.M15)
        fun rule(need: MarketDataNeed) = buyer("needs").copy(requiredMarketData = setOf(MarketDataNeed.OHLC, need))
        val why = desk.put(ex, SlotKind.CONTENDER, rule(MarketDataNeed.OTHER_MARKET), on)
        assertTrue("$why", why!!.contains("needs another market beside this one") && desk.state.slots.isEmpty())
        assertTrue(desk.put(ex, SlotKind.CONTENDER, rule(MarketDataNeed.FUNDING), on)!!.contains("funding"))
        assertNull("volume of the exchange is there", desk.put(ex, SlotKind.CONTENDER, rule(MarketDataNeed.VOLUME), on))
    }

    private companion object { val MARKETS = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT", "PAXGUSDT") }
}
