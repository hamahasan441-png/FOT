package com.fot.core.strategy.smc

import com.fot.core.model.Direction

/** ICT/SMC concepts supported by the deterministic detectors. */
enum class SmcKind(val label: String) {
    SWING_STRUCTURE("Swing structure (HH/HL/LH/LL)"),
    BOS("Break of structure"),
    CHOCH("Change of character"),
    MSS("Market structure shift"),
    LIQUIDITY_SWEEP("Liquidity sweep"),
    EQUAL_HIGHS_LOWS("Equal highs / lows"),
    FAIR_VALUE_GAP("Fair value gap"),
    INVERSION_FVG("Inversion fair value gap"),
    ORDER_BLOCK("Order block"),
    BREAKER_BLOCK("Breaker block"),
    MITIGATION_BLOCK("Mitigation block"),
    DISPLACEMENT("Displacement"),
    PREMIUM_DISCOUNT("Premium / discount"),
    DEALING_RANGE("Dealing range"),
    OTE("Optimal trade entry zone"),
    INDUCEMENT("Inducement"),
    SESSION_SETUP("Session setup"),
}

enum class ConfirmationStatus(val label: String) {
    PROVISIONAL("Provisional — not yet confirmed"),
    CONFIRMED("Confirmed by the rule"),
    INVALIDATED("Invalidated by the rule"),
}

data class PriceZone(val low: Double, val high: Double) {
    init {
        require(low <= high) { "PriceZone low must be <= high" }
    }

    val midpoint: Double get() = (low + high) / 2.0
    val width: Double get() = high - low
    fun contains(price: Double): Boolean = price in low..high
    fun overlaps(other: PriceZone): Boolean = low <= other.high && other.low <= high
}

/**
 * One ICT/SMC detection. Every record carries its precise rule id and text, confirmation status,
 * invalidation, evidence and an explicit honesty flag: these detectors are deterministic
 * heuristics on OHLC candles, not objective readings of institutional intent.
 */
data class SmcEvidence(
    val id: String,
    val kind: SmcKind,
    val label: String,
    val direction: Direction,
    val fromIndex: Int,
    val toIndex: Int,
    val zone: PriceZone,
    val priceLevels: List<Double>,
    val status: ConfirmationStatus,
    val invalidationPrice: Double?,
    val ruleId: String,
    val ruleText: String,
    val timeframeNote: String,
    val evidence: List<String>,
    val isHeuristic: Boolean = true,
    val subjective: Boolean = false,
)

/** The price came back to a zone for the first time at bar [touchIndex]. The zone was there from the close of bar [madeIndex] on. */
data class ZoneReturn(val kind: SmcKind, val bullish: Boolean, val fromIndex: Int, val madeIndex: Int, val touchIndex: Int, val zone: PriceZone)

data class SmcRule(
    val id: String,
    val kind: SmcKind,
    val name: String,
    val ruleText: String,
    val timeframeRequirement: String,
    val confirmation: String,
    val invalidation: String,
    val evidenceFields: List<String>,
)

/**
 * Complete registry of ICT/SMC detection rules. Every [SmcKind] has exactly one rule with
 * precise inputs, confirmation, invalidation and required evidence fields.
 */
object SmcRuleCatalog {
    private val standardEvidence = listOf(
        "ruleId",
        "candleIndexRange",
        "priceZone",
        "confirmationStatus",
        "invalidationPrice",
        "direction",
        "evidenceText",
    )

    val rules: List<SmcRule> = listOf(
        SmcRule(
            id = "SMC-R01",
            kind = SmcKind.SWING_STRUCTURE,
            name = "Swing structure classification",
            ruleText = "A pivot high is a bar whose high is strictly greater than the highs of the N bars on each side (N=2 by default); a pivot low is symmetric on lows. Consecutive pivot highs are labelled HH when higher than the previous pivot high, otherwise LH; consecutive pivot lows are labelled HL when higher than the previous pivot low, otherwise LL.",
            timeframeRequirement = "Any timeframe; pivots require N confirmed bars on the right (no lookahead before confirmation).",
            confirmation = "Confirmed at the Nth bar after the pivot bar.",
            invalidation = "A close beyond the opposite most recent pivot (recorded as invalidationPrice when available).",
            evidenceFields = standardEvidence + listOf("pivotIndex", "pivotPrice", "previousPivotPrice"),
        ),
        SmcRule(
            id = "SMC-R02",
            kind = SmcKind.BOS,
            name = "Break of structure",
            ruleText = "A close above the most recent confirmed swing high (bullish) or below the most recent confirmed swing low (bearish) that occurs in the same direction as the prevailing structure trend; the first structural break sets the initial trend and is reported as BOS.",
            timeframeRequirement = "Any timeframe; break close must occur at least N+1 bars after the swing pivot so the pivot was confirmed first.",
            confirmation = "Confirmed by the candle close beyond the swing level.",
            invalidation = "Most recent opposite swing (swing low for bullish BOS, swing high for bearish BOS).",
            evidenceFields = standardEvidence + listOf("brokenSwingIndex", "brokenSwingPrice", "breakClose"),
        ),
        SmcRule(
            id = "SMC-R03",
            kind = SmcKind.CHOCH,
            name = "Change of character",
            ruleText = "A close beyond the most recent confirmed opposite swing level that occurs against the prevailing structure trend (a bearish close break of the last swing low after a bullish trend, or the symmetric bullish case after a bearish trend), after at least one BOS in the prior trend.",
            timeframeRequirement = "Any timeframe; evaluated only after a prior confirmed BOS.",
            confirmation = "Confirmed by the candle close beyond the swing level.",
            invalidation = "The broken swing level itself is the structural reference; invalidationPrice records the opposite most recent swing.",
            evidenceFields = standardEvidence + listOf("priorTrend", "brokenSwingIndex", "brokenSwingPrice", "breakClose"),
        ),
        SmcRule(
            id = "SMC-R04",
            kind = SmcKind.MSS,
            name = "Market structure shift",
            ruleText = "A BOS or CHoCH break bar whose body |close-open| is at least 1.0 x ATR(14) computed from bars before the break bar. Body size is a deterministic displacement proxy; it does not prove institutional activity.",
            timeframeRequirement = "Any timeframe with at least 15 bars for ATR(14).",
            confirmation = "Confirmed by the break bar close with body >= 1.0 x prior ATR(14).",
            invalidation = "Most recent opposite swing at the break.",
            evidenceFields = standardEvidence + listOf("body", "atr14", "breakClose"),
        ),
        SmcRule(
            id = "SMC-R05",
            kind = SmcKind.LIQUIDITY_SWEEP,
            name = "Liquidity sweep (wick rejection)",
            ruleText = "For each confirmed swing high, scan the following bars up to 100 bars ahead: the first bar whose high exceeds the swing high but whose close is back below the swing high is a buy-side sweep (SHORT direction, invalidation at the sweep high). The symmetric rule applies to swing lows (sell-side sweep, LONG direction). Scanning stops if a bar closes beyond the swing first.",
            timeframeRequirement = "Any timeframe; swing must be confirmed before the sweep bar.",
            confirmation = "Confirmed at the sweep bar close back inside the prior level.",
            invalidation = "Sweep bar extreme (high for highs, low for lows).",
            evidenceFields = standardEvidence + listOf("sweptSwingIndex", "sweptSwingPrice", "sweepExtreme", "closeBackInside"),
        ),
        SmcRule(
            id = "SMC-R06",
            kind = SmcKind.EQUAL_HIGHS_LOWS,
            name = "Equal highs / equal lows",
            ruleText = "Two consecutive confirmed swing highs (or two consecutive confirmed swing lows) whose prices differ by at most 5 basis points of their average form an equal-highs (or equal-lows) liquidity pool. Status is CONFIRMED as a structural observation of a resting liquidity reference; it is not a trade signal.",
            timeframeRequirement = "Any timeframe with at least two same-side confirmed pivots.",
            confirmation = "Confirmed when the second pivot is confirmed.",
            invalidation = "A close beyond the pool (no automatic invalidation is recorded; null).",
            evidenceFields = standardEvidence + listOf("firstPivotIndex", "firstPivotPrice", "secondPivotIndex", "secondPivotPrice", "tolerance"),
        ),
        SmcRule(
            id = "SMC-R07",
            kind = SmcKind.FAIR_VALUE_GAP,
            name = "Fair value gap",
            ruleText = "Bullish FVG: low[i] > high[i-2] over three consecutive bars; zone = [high[i-2], low[i]]. Bearish FVG: high[i] < low[i-2]; zone = [high[i], low[i-2]]. Status is PROVISIONAL while untouched, CONFIRMED when price later trades into the zone and does not close through it, and INVALIDATED when a later close is beyond the far side of the zone. Later touches are evaluated on up to 100 subsequent bars.",
            timeframeRequirement = "Any timeframe; three consecutive bars.",
            confirmation = "CONFIRMED only after a later bar touches the zone and holds it; otherwise PROVISIONAL.",
            invalidation = "Close beyond the far side of the gap (below zone low for bullish, above zone high for bearish).",
            evidenceFields = standardEvidence + listOf("gapLow", "gapHigh", "touchIndex", "invalidationIndex"),
        ),
        SmcRule(
            id = "SMC-R08",
            kind = SmcKind.INVERSION_FVG,
            name = "Inversion fair value gap",
            ruleText = "A fair value gap that is later closed through (bullish FVG closed below its low, or bearish FVG closed above its high) becomes an inversion FVG in the opposite direction: the same zone is kept, direction is flipped, status is CONFIRMED at the violating close and invalidation is the opposite side of the original gap.",
            timeframeRequirement = "Any timeframe; requires a prior FVG and a later close beyond its far side.",
            confirmation = "Confirmed at the close that invalidates the original FVG.",
            invalidation = "Opposite side of the original gap zone.",
            evidenceFields = standardEvidence + listOf("originalFvgIndex", "invalidationClose"),
        ),
        SmcRule(
            id = "SMC-R09",
            kind = SmcKind.ORDER_BLOCK,
            name = "Order block (last opposite candle before displacement)",
            ruleText = "A displacement bar has |close-open| >= 1.5 x prior ATR(14). A bullish order block is the last bearish candle within the 10 bars before a bullish displacement bar; its zone is that candle's full high-low range. A bearish order block is the last bullish candle before a bearish displacement bar. Status is PROVISIONAL if untouched, CONFIRMED when price later trades into the zone without closing through it, and INVALIDATED when a later close is through the far side. Later bars are evaluated up to 100 bars ahead.",
            timeframeRequirement = "Any timeframe with at least 15 bars for ATR(14).",
            confirmation = "CONFIRMED only after a later touch that holds the zone.",
            invalidation = "Zone low for bullish, zone high for bearish.",
            evidenceFields = standardEvidence + listOf("blockCandleIndex", "blockHigh", "blockLow", "displacementIndex", "displacementBody", "atr14"),
        ),
        SmcRule(
            id = "SMC-R10",
            kind = SmcKind.BREAKER_BLOCK,
            name = "Breaker block",
            ruleText = "An order block that was invalidated by a close through its far side is reclassified as a breaker block when price later closes back beyond the opposite side of the zone (for an invalidated bullish block: later close above zone high -> bullish breaker; for an invalidated bearish block: later close below zone low -> bearish breaker). Status is CONFIRMED at the reclaim close; invalidation is the zone side behind the reclaim.",
            timeframeRequirement = "Any timeframe; requires an invalidated order block and a later reclaim close.",
            confirmation = "Confirmed at the reclaim close.",
            invalidation = "Zone low for a bullish breaker, zone high for a bearish breaker.",
            evidenceFields = standardEvidence + listOf("blockCandleIndex", "invalidationIndex", "reclaimIndex"),
        ),
        SmcRule(
            id = "SMC-R11",
            kind = SmcKind.MITIGATION_BLOCK,
            name = "Mitigation block",
            ruleText = "An invalidated order block that is later retested and rejected from the same side (for an invalidated bullish block: a later bar trades into the zone with high >= zone low and closes below zone low -> bearish mitigation block; symmetric for an invalidated bearish block: low <= zone high and close above zone high -> bullish mitigation block). Status is CONFIRMED at the rejection close.",
            timeframeRequirement = "Any timeframe; requires an invalidated order block and a later retest.",
            confirmation = "Confirmed at the rejection close after the retest.",
            invalidation = "Zone high for a bearish mitigation block, zone low for a bullish mitigation block.",
            evidenceFields = standardEvidence + listOf("blockCandleIndex", "invalidationIndex", "retestIndex", "rejectionClose"),
        ),
        SmcRule(
            id = "SMC-R12",
            kind = SmcKind.DISPLACEMENT,
            name = "Displacement bar",
            ruleText = "A candle whose body |close-open| is at least 1.5 x ATR(14) of the prior 14 bars (ATR computed before the bar). Direction is the candle direction; zone is the body range; status CONFIRMED at the bar close; invalidation is the bar low (bullish) or bar high (bearish).",
            timeframeRequirement = "Any timeframe with at least 15 bars.",
            confirmation = "Confirmed at the bar close.",
            invalidation = "Bar low for bullish displacement, bar high for bearish displacement.",
            evidenceFields = standardEvidence + listOf("body", "atr14", "ratio"),
        ),
        SmcRule(
            id = "SMC-R13",
            kind = SmcKind.PREMIUM_DISCOUNT,
            name = "Premium / discount context",
            ruleText = "Over the last min(60, n) closed bars, equilibrium = (range high + range low) / 2. The latest close above equilibrium is PREMIUM (SHORT bias, invalidation at range high); below equilibrium is DISCOUNT (LONG bias, invalidation at range low). Context only; no trade is implied.",
            timeframeRequirement = "Any timeframe with at least 10 bars.",
            confirmation = "Confirmed at the latest close relative to the range equilibrium.",
            invalidation = "Range high for premium, range low for discount.",
            evidenceFields = standardEvidence + listOf("rangeHigh", "rangeLow", "equilibrium", "latestClose"),
        ),
        SmcRule(
            id = "SMC-R14",
            kind = SmcKind.DEALING_RANGE,
            name = "Dealing range",
            ruleText = "The highest high and lowest low over the last min(60, n) closed bars (at least 10 bars) define the dealing range; status CONFIRMED at the last bar close; no direction is implied.",
            timeframeRequirement = "Any timeframe with at least 10 bars.",
            confirmation = "Confirmed over the closed lookback window.",
            invalidation = "A close outside the range is not treated as invalidation; the range simply updates.",
            evidenceFields = standardEvidence + listOf("rangeHigh", "rangeLow", "highIndex", "lowIndex", "lookbackBars"),
        ),
        SmcRule(
            id = "SMC-R15",
            kind = SmcKind.OTE,
            name = "Optimal trade entry zone",
            ruleText = "Using the dealing range: if the latest close is in the upper half, the bullish OTE zone is [rangeHigh - 0.79 * range, rangeHigh - 0.62 * range] (62%–79% retracement) and an OTE is reported (LONG, PROVISIONAL, invalidation range low) when the latest bar high/low overlaps that zone. If the latest close is in the lower half, the bearish OTE zone is [rangeLow + 0.62 * range, rangeLow + 0.79 * range] and an OTE is reported (SHORT, PROVISIONAL, invalidation range high) when the latest bar overlaps it.",
            timeframeRequirement = "Any timeframe with at least 10 bars.",
            confirmation = "PROVISIONAL only; requires a separate structure/confirmation signal before any trade use.",
            invalidation = "Dealing range low for bullish OTE, dealing range high for bearish OTE.",
            evidenceFields = standardEvidence + listOf("rangeHigh", "rangeLow", "oteLow", "oteHigh", "latestClose"),
        ),
        SmcRule(
            id = "SMC-R16",
            kind = SmcKind.INDUCEMENT,
            name = "Inducement (minor liquidity before major liquidity)",
            ruleText = "With a 5-bar pivot lookback for major swings and a 1-bar pivot lookback for minor swings: a minor swing high after the most recent major swing low and before the most recent major swing high, priced below that major swing high and not yet exceeded, is flagged as upside inducement (invalidation = major swing high). A minor swing low above the most recent major swing low and below the most recent major swing high is flagged as downside inducement (invalidation = major swing low). PROVISIONAL; heuristic only.",
            timeframeRequirement = "Any timeframe with at least 11 bars.",
            confirmation = "PROVISIONAL; only becomes meaningful if price later targets the major level.",
            invalidation = "Major swing high (upside inducement) or major swing low (downside inducement).",
            evidenceFields = standardEvidence + listOf("minorIndex", "minorPrice", "majorIndex", "majorPrice"),
        ),
        SmcRule(
            id = "SMC-R17",
            kind = SmcKind.SESSION_SETUP,
            name = "Session range setup",
            ruleText = "Bars are grouped into UTC sessions by open time: ASIA 00–06, LONDON 07–11, LONDON_NY_OVERLAP 12–15, NEW_YORK 16–20, LATE 21–23. Each consecutive group of at least two bars with the same session label forms a session range (high/low); status CONFIRMED when the group is complete. Only the last four groups are reported. Sessions are synthetic context derived from UTC hours; no exchange calendar or holiday data is available.",
            timeframeRequirement = "Any timeframe; intraday timeframes are most meaningful.",
            confirmation = "Confirmed at the last bar of the session group.",
            invalidation = "No automatic invalidation; the range is descriptive.",
            evidenceFields = standardEvidence + listOf("session", "sessionHigh", "sessionLow", "barCount"),
        ),
    )

    fun ruleById(id: String): SmcRule? = rules.firstOrNull { it.id == id }

    fun forKind(kind: SmcKind): SmcRule =
        rules.firstOrNull { it.kind == kind } ?: error("No SMC rule registered for $kind")
}
