package com.fot.core.p23.qx.mission.levels

import com.fot.core.model.Candle
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** The order is part of the preregistered tie breaker. All rules are historical research only. */
@Serializable
enum class LevelRule(val title: String, val mechanism: String) {
    RECLAIM("Touch and close back", "A close beyond the near edge after the first touch rejects a move through the level."),
    SWEEP("Sweep and reclaim", "A failed excursion beyond the far edge can filter weak reclaims."),
    RETEST("Break and retest", "Two closes beyond the far edge and a failed retest within six bars favour continuation."),
    FORECAST("Pre-touch filter", "A calibrated bounce probability above the training frequency can avoid failed reclaims."),
    ALIGNED("M15 and H1 agreement", "Reclaims in the direction of both closed contexts may have less adverse drift."),
    RANGE("Range reversion", "A small H1 body and a rejection may identify range-bound sessions."),
    IMBALANCE("Three-bar gap", "A completed price gap in the rejection direction may reduce false reversals."),
    TREND("Independent H1 trend", "An hourly body of at least one M5 ATR sets direction without reference to a level."),
    ABSTAIN("No trade", "No exposure, no trading costs."),
    ;

    val id get() = "${LevelPlan.VERSION}/$name"
    val hypothesis get() = "$title • $mechanism Compared with RECLAIM on the same UTC days. Reject a superiority claim if the paired lower bound is not positive."
    companion object {
        val roster = entries.takeWhile { it != TREND }
    }
}

internal data class Decision(val id: String, val at: Long, val sign: Int, val atr: Double) {
    init { require(sign in listOf(-1, 1) && atr > 0.0 && atr.isFinite()) }
}

internal data class Signals(val decisions: List<Decision>, val rejected: Map<String, Int>)

internal object LevelRules {
    /** Check the decision clock, never the end or the label of an observation. */
    fun signals(rule: LevelRule, sample: LevelSample, test: UtcRange, model: LevelForecast): Signals {
        val ready = ArrayList<Decision>()
        val refused = linkedMapOf<String, Int>()
        fun reject(reason: String) { refused[reason] = (refused[reason] ?: 0) + 1 }
        if (rule == LevelRule.ABSTAIN) return Signals(emptyList(), emptyMap())
        val start = test.from + LevelEvents.PURGE
        val last = test.until - 14 * BAR
        if (rule == LevelRule.TREND) return Signals(sample.trend.filter { it.at in start..last }, emptyMap())
        val c = sample.bars
        for (row in sample.events) {
            val a = row.approach
            if (a.at !in start..last) continue
            val i = row.touch
            if (i == null || c[i].openTimeEpochMs + BAR > last) { reject("no eligible touch"); continue }
            val level = a.level
            val edge = a.atr * 0.10
            val reclaim = level.distance(c[i].close) > edge
            val at = when (rule) {
                LevelRule.RECLAIM -> i.takeIf { reclaim }
                LevelRule.SWEEP -> i.takeIf { reclaim && level.edge(c[i]) < -edge }
                LevelRule.RETEST -> retest(c, i, level, edge, last)
                LevelRule.FORECAST -> i.takeIf { reclaim && model.card.calibrated &&
                    model.predict(a)[LevelOutcome.BOUNCE.ordinal] > model.card.frequency[LevelOutcome.BOUNCE.ordinal] }
                LevelRule.ALIGNED -> i.takeIf { reclaim && a.m15 > 0 && a.h1 > 0 }
                LevelRule.RANGE -> i.takeIf { reclaim && abs(a.h1) <= 0.5 }
                LevelRule.IMBALANCE -> i.takeIf { reclaim && imbalanceAgrees(c, i, level) }
                else -> null
            }
            if (at == null) {
                reject(when {
                    rule == LevelRule.RETEST -> "no confirmed retest"
                    !reclaim -> "no close back beyond near edge"
                    rule == LevelRule.FORECAST && !model.card.calibrated -> "insufficient calibration history"
                    else -> "${rule.name} filter"
                })
            } else ready += Decision(a.id, c[at].openTimeEpochMs + BAR, if (rule == LevelRule.RETEST) -level.sign else level.sign, a.atr)
        }
        return Signals(ready.sortedWith(compareBy({ it.at }, { it.id })), refused)
    }

    private fun imbalanceAgrees(c: List<Candle>, i: Int, level: Level) = LevelEvents.imbalance(c, i) == level.sign

    private fun retest(c: List<Candle>, touch: Int, level: Level, edge: Double, last: Long): Int? {
        var count = 0
        var broken: Int? = null
        for (j in touch..minOf(touch + 17, c.lastIndex)) {
            val bar = c[j]
            if (bar.openTimeEpochMs + BAR > last || j > touch && bar.openTimeEpochMs != c[j - 1].openTimeEpochMs + BAR) return null
            val outside = level.distance(bar.close) < -edge
            if (broken == null) {
                if (j > touch + 11) return null
                count = if (outside) count + 1 else 0
                if (count == 2) broken = j
            } else {
                if (j > broken + 6) return null
                val near = level.distance(if (level.support) bar.high else bar.low)
                if (outside && near >= -edge) return j
            }
        }
        return null
    }
}
