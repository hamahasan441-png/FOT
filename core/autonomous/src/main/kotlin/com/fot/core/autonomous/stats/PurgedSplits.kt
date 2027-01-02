package com.fot.core.autonomous.stats

import com.fot.core.autonomous.execution.FoldPlan
import kotlinx.serialization.Serializable

@Serializable
data class PurgeEmbargo(
    /** Bars removed from the end of each in-sample slice that precedes a later slice (label horizon). */
    val purgeBars: Int,
    /** Additional gap between the validation slice and the test slice. */
    val embargoBars: Int,
    /** True when the holding period was known; otherwise purging cannot be guaranteed. */
    val holdingPeriodKnown: Boolean,
)

/** A fold after purge and embargo; [usable] is false when a slice became too small. */
data class PurgedFold(val original: FoldPlan, val purged: FoldPlan, val usable: Boolean, val reason: String?)

/**
 * Purging and embargo — López de Prado, M. (2018), Advances in Financial Machine Learning, §7.4.
 *
 * In a forward walk-forward fold (train → validation → test) a sample whose outcome horizon
 * reaches into the next slice leaks that slice's information. Purge removes the last `h` bars
 * (h = max holding period) of the train slice and of the validation slice; embargo removes a
 * further `e` bars before the test slice. Indices stay inclusive; the test slice is never changed.
 */
object PurgedSplits {
    const val METHOD = "PURGE_EMBARGO"

    fun forHolding(maxHoldingBars: Int?, policy: StatPolicy = StatPolicy.DEFAULT): PurgeEmbargo =
        if (maxHoldingBars == null || maxHoldingBars < 0) PurgeEmbargo(0, 0, holdingPeriodKnown = false)
        else PurgeEmbargo(maxHoldingBars, policy.embargoBars(maxHoldingBars), holdingPeriodKnown = true)

    fun apply(fold: FoldPlan, rule: PurgeEmbargo, policy: StatPolicy = StatPolicy.DEFAULT): PurgedFold {
        val trainEnd = fold.trainEnd - rule.purgeBars
        val validationEnd = fold.validationEnd - rule.purgeBars - rule.embargoBars
        val purged = fold.copy(trainEnd = trainEnd, validationEnd = validationEnd)
        val trainLen = trainEnd - fold.trainStart + 1
        val validationLen = validationEnd - fold.validationStart + 1
        val reason = when {
            rule.purgeBars == 0 && rule.embargoBars == 0 -> null
            trainLen < policy.minPurgedSliceBars -> "Train slice has $trainLen bars after purge (< ${policy.minPurgedSliceBars})."
            validationLen < 1 -> "Validation slice is empty after purge and embargo (holding period longer than the slice)."
            else -> null
        }
        return PurgedFold(fold, purged, reason == null, reason)
    }

    /** A fold of [com.fot.core.autonomous.execution.WalkForwardPlanner.fixedRule], which has its gap already. */
    fun fixedRule(fold: FoldPlan, policy: StatPolicy = StatPolicy.DEFAULT): PurgedFold {
        val bars = fold.trainEnd - fold.trainStart + 1
        val reason = if (bars < policy.minPurgedSliceBars) "Only $bars bars lie before the window and its gap (< ${policy.minPurgedSliceBars})." else null
        return PurgedFold(fold, fold, reason == null, reason)
    }

    fun verdict(folds: List<PurgedFold>, rule: PurgeEmbargo, policy: StatPolicy = StatPolicy.DEFAULT): StatVerdict {
        val usable = folds.count { it.usable }
        return when {
            !rule.holdingPeriodKnown -> StatVerdict.inconclusive(METHOD, policy, folds.size, "Max holding period unknown (no time exit configured); purge cannot be guaranteed.")
            usable < policy.minFolds -> StatVerdict.inconclusive(METHOD, policy, usable, "Only $usable folds remain usable after purge ${rule.purgeBars} and embargo ${rule.embargoBars} (< ${policy.minFolds}).", usable.toDouble())
            else -> StatVerdict(METHOD, StatOutcome.PASS, usable.toDouble(), policy.version, usable, "Purge ${rule.purgeBars} and embargo ${rule.embargoBars} bars applied to $usable folds.")
        }
    }
}
