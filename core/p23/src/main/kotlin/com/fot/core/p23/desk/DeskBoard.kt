package com.fot.core.p23.desk

import com.fot.core.autonomous.stats.AnytimeEvidence
import com.fot.core.autonomous.stats.StatMath
import java.util.Locale
import kotlin.math.sqrt

/** What the finished trades of a slot prove. */
enum class DeskVerdict { TOO_EARLY, UNKNOWN, EARNS, LOSES }

/** The result of one slot, judged as one of all slots that the desk ever had. */
class SlotScore(val slot: DeskSlot, val evidence: DeskEvidence, private val tried: Int) {
    private val r = evidence.rMultiples
    private val level = DeskBoard.level(slot.id.drop(1).toIntOrNull() ?: tried)
    private val limit = AnytimeEvidence.limit(level)

    val verdict: DeskVerdict = when {
        !evidence.enough -> DeskVerdict.TOO_EARLY
        AnytimeEvidence.above(r) >= limit -> DeskVerdict.EARNS
        AnytimeEvidence.below(r) >= limit -> DeskVerdict.LOSES
        else -> DeskVerdict.UNKNOWN
    }

    /** The mean that the best of all tried rules shows by luck after so many trades, when none of them is worth anything. */
    val luck: Double? = if (r.size < 2) null else sqrt(StatMath.variance(r.toDoubleArray()) / r.size) * DeskBoard.best(tried)

    /** About how many trades it takes to know, when the mean stays as it is. */
    val needed: Int? = if (verdict == DeskVerdict.UNKNOWN) AnytimeEvidence.needed(r, level)?.takeIf { it > r.size } else null

    val text: String get() {
        val among = if (tried == 1) "" else " among the $tried strategies that this desk tried"
        return when (verdict) {
            DeskVerdict.TOO_EARLY -> "Too early to say. It needs at least ${DeskEvidence.ENOUGH} trades."
            DeskVerdict.EARNS -> "It earns more than luck explains$among."
            DeskVerdict.LOSES -> "It loses more than luck explains$among."
            DeskVerdict.UNKNOWN -> "I don't know. This can be luck" + (if (tried > 1 && luck != null) ": the best of $tried useless strategies shows about ${signed(luck)} R after so many trades." else ".") +
                (needed?.let { if (it <= MOST) " If the average stays, it takes about ${round(it)} trades to know." else " The average is so close to zero that no useful number of trades would tell." }.orEmpty())
        }
    }

    companion object {
        private const val MOST = 5_000
        /** Two digits, because it is an estimate. */
        private fun round(n: Int): Int { var unit = 1; while (n / unit >= 100) unit *= 10; return (n + unit / 2) / unit * unit }
        internal fun signed(x: Double) = String.format(Locale.ROOT, "%+.2f", x)
    }
}

/**
 * The slots of the desk next to each other. The best of many strategies looks good by luck alone, so each slot gets a part
 * of one limit: that any useless strategy is ever said to earn, or any good one to lose, has a chance of about 5 % each for
 * the whole life of the desk. A slot that is gone keeps its part, else one could try until something looks good. This holds
 * also when the markets move together, because no two slots are added up.
 */
class DeskBoard(slots: List<DeskSlot>, trades: List<DeskTrade>, started: Int) {
    private val byslot = trades.groupBy { it.slotId }
    /** Every strategy that ever had a slot. */
    val tried = maxOf(started, slots.size)
    val scores: List<SlotScore> = slots.map { SlotScore(it, DeskEvidence(byslot[it.id].orEmpty()), tried) }

    /** One sentence about all slots, or null when there are none. */
    val summary: String? get() {
        if (scores.isEmpty()) return null
        val good = scores.filter { it.verdict == DeskVerdict.EARNS }
        val ahead = scores.count { (it.evidence.meanR ?: 0.0) > 0 }
        return (if (good.isEmpty()) "No strategy is proven yet." else "Proven to earn on paper: ${good.joinToString { "${it.slot.number}. ${it.slot.name}" }}.") +
            if (ahead > good.size && ahead > 1) " $ahead slots are above zero, but markets move together, so that is not $ahead proofs." else ""
    }

    companion object {
        private const val ERROR = 0.05

        /** How often slot [number], from 1, may be called good by luck. The first ten share a half of [ERROR], the next ten a sixth, then a twelfth; all together never spend more than [ERROR]. */
        fun level(number: Int): Double = ((number - 1) / PaperDesk.SLOTS).let { ERROR / PaperDesk.SLOTS / ((it + 1.0) * (it + 2.0)) }

        /** The expected largest of [n] standard normal values (Blom 1958). */
        fun best(n: Int): Double = StatMath.normalQuantile((n - 0.375) / (n + 0.25))
    }
}
