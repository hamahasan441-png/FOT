package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotTone
import com.fot.core.p23.omega.found.FoundEngine
import com.fot.core.p23.omega.found.FoundEngines
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.qx.campaign.Campaign
import com.fot.core.p23.qx.campaign.CampaignState
import com.fot.core.p23.qx.campaign.HypothesisState
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The short texts about a campaign and its engines. They only repeat what is stored. */
internal object CampaignWords {
    const val ONE_VOICE = "All found engines share one voice, so ten that are alike cannot make a Buy or Sell alone."
    const val TO_PASS = "To pass, a rule must earn more than its costs, beat luck among all rules that were tried, and hold on data that no rule has seen."

    fun night(c: Campaign): String = if (c.nights.isEmpty()) "before the first night" else "night ${c.nights.size} of ${c.permission.nights}"
    fun title(c: Campaign): String = if (c.over) "Autopilot, ended after ${plural(c.nights.size, "night")}" else "Autopilot, ${night(c)}"
    /** One line for the chart. */
    fun strip(c: Campaign, tested: Int): String = when (c.state) {
        CampaignState.PAUSED -> "Autopilot is paused by you"
        CampaignState.NEEDS_YOU -> "Autopilot needs you"
        CampaignState.ENDED -> "Autopilot has ended"
        CampaignState.RUNNING -> if (c.testing != null) "Autopilot tests rule ${(tested + 1).coerceAtMost(c.permission.rules)} of ${c.permission.rules} \u00b7 ${night(c).replaceFirstChar(Char::uppercase)}" else "Autopilot, ${night(c)}"
    }

    fun money(usd: BigDecimal): String = "$" + usd.setScale(2, RoundingMode.UP).toPlainString()
    fun plural(n: Int, word: String): String = if (n == 1) "1 $word" else "$n ${word}s"
    fun pct(x: Double, sign: Boolean = true): String = String.format(Locale.ROOT, if (sign) "%+.3f %%" else "%.3f %%", x)
    fun share(x: Double): String = String.format(Locale.ROOT, if (x < 0.01) "%.2f %%" else "%.0f %%", x * 100)
    fun day(ms: Long): String = DAY.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun clock(ms: Long): String = CLOCK.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    fun tone(s: CampaignState): FotTone = when (s) { CampaignState.RUNNING -> FotTone.INFO; CampaignState.PAUSED, CampaignState.NEEDS_YOU -> FotTone.WARNING; CampaignState.ENDED -> FotTone.NEUTRAL }
    fun tone(s: HypothesisState): FotTone = when (s) { HypothesisState.PASSED -> FotTone.BULL; HypothesisState.FAILED -> FotTone.BEAR; HypothesisState.UNCLEAR -> FotTone.WARNING; HypothesisState.TESTING -> FotTone.INFO; HypothesisState.WAITS -> FotTone.NEUTRAL }
    fun tone(s: FoundStage): FotTone = when (s) { FoundStage.VOICE -> FotTone.BULL; FoundStage.YOUR_WORD -> FotTone.WARNING; FoundStage.MUTED, FoundStage.REFUSED -> FotTone.BEAR; else -> FotTone.INFO }

    /** How long the silent watch may still take. It promises nothing: more cases do not make an engine good. */
    fun wait(e: FoundEngine, p: FoundEngines.Progress?): String? = when {
        p == null || e.stage == FoundStage.MUTED || e.stage == FoundStage.REFUSED || e.stage == FoundStage.DRAFT -> null
        else -> "${p.cases} of ${p.need} new cases for the next look." + (p.untilMs?.let { " At the pace of its past that is around ${day(it)}." } ?: "") + " One look is often not enough, so a proof can take many months."
    }

    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
}
