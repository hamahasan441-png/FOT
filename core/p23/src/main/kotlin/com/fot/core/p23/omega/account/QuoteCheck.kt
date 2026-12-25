package com.fot.core.p23.omega.account

import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.p23.quant.replay.QuoteFills
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** Says what the saved bid and ask do to the trades of a tested rule. It compares how orders are filled, and it judges no rule. */
object QuoteCheck {
    fun lines(a: QuoteFills.Answer.Ready): List<String> = buildList {
        val trades = a.study.event.size
        if (trades == 0) {
            add("The rule made no trade between ${day(a.fromMs)} and ${day(a.toMs)}, the days with saved bid and ask.")
            return@buildList
        }
        add("${signed(a.quoteNetPct)} at the real bid and ask, ${signed(a.barNetPct)} with the costs that the test assumes. Both have the same signals.")
        when {
            trades < StatPolicy.DEFAULT.minTrades -> add("There are only $trades trades, so this shows what these trades cost and not more.")
            a.barNetPct > 0 && a.quoteNetPct <= 0 -> add("At real prices the profit of these days is gone, so the assumed costs are too low.")
            a.quoteNetPct < a.barNetPct -> add("Real prices were more expensive than the test assumes.")
            else -> add("Real prices were not more expensive than the test assumes.")
        }
        gap("entry", a.study.entryGapPct)?.let(::add)
        gap("exit", a.study.exitGapPct)?.let(::add)
        if (a.study.otherExits > 0) add("${a.study.otherExits} trades ended for another reason than in the test.")
        add("$trades trades from ${day(a.fromMs)} to ${day(a.toMs)}, filled with ${String.format(Locale.ROOT, "%,d", a.quotes)} saved quotes of ${a.source}. These days can also be training bars, so this checks the filling and not the rule.")
        add("An order needs a quarter of a second to arrive. How much the best price would have held is not known, so the slippage of the test stays an assumption.")
    }

    private fun gap(what: String, x: List<Double>): String? {
        val mean = if (x.isEmpty()) return null else x.average()
        return "An $what was ${String.format(Locale.ROOT, "%.4f", abs(mean))} % of the price ${if (mean > 0) "worse" else "better"} on average, over ${x.size} trades."
    }

    private fun signed(x: Double) = String.format(Locale.ROOT, "%+.2f %%", x)
    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
}
