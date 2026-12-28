package com.fot.core.p23.qx.researcher

import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.GeneKind.*
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.QuestionRule

/** A school names the inspiration. Only the displayed measurement, never the whole theory, is tested. */
class SchoolStudy internal constructor(
    id: String, val school: String, val measure: String, val trigger: Gene, val filter: GeneKind,
) {
    val factorId = "school1_$id"
    val group = "school.v1.$id"
    val expression by lazy { trigger.formula.takeIf { it.isNotEmpty() }?.let(FactorExpression::parse) }
    val title = "$school · $measure"

    /** Compute fingerprints and requirements once for the whole queue, including the native swing triggers. */
    val keyed: Map<String, QuestionRule> by lazy { rules.associateBy { it.recipe.configurationKey() } }
    private val inputs by lazy { keyed.mapValues { it.value.recipe.reads } }
    fun eligible(fields: Set<FactorField>): Map<String, QuestionRule> {
        if (!fields.containsAll(OHLC)) return emptyMap()
        return keyed.filterKeys { fields.containsAll(inputs.getValue(it)) }
    }

    private companion object {
        val OHLC = setOf(FactorField.OPEN, FactorField.HIGH, FactorField.LOW, FactorField.CLOSE)
    }

    /** Two predeclared directions and a matched control without the filter. No post-test sign choice. */
    val rules: List<QuestionRule> by lazy {
        listOf(false, true).flatMap { filtered ->
            val states = if (filtered) listOf(Gene(filter)) else emptyList()
            listOf(Sides.LONG, Sides.SHORT).map { side ->
                val dna = StrategyDna(side, trigger, states)
                val entry = if (expression == null) measure else
                    "the 60-bar score of $measure crosses " + if (side == Sides.LONG) "above +1.5" else "below -1.5"
                val condition = states.singleOrNull()?.let { " with ${it.text()}" }.orEmpty()
                QuestionRule("$title · ${side.label}$condition", QxStrategyRecipe.of(dna,
                    "$school proxy. ${side.label} when $entry$condition. Test whether the move covers round-trip costs.",
                    "The pattern may be noise, the entry may be late or its apparent gain may disappear after costs."))
            }
        }
    }
}

/** Fixed IDs are persisted in mission history. Change the version if a measurement or its controls change. */
object SchoolLibrary {
    private const val RANGE = "mean(high-low,20)"
    private const val FLOW = "(2*bought-volume)"
    private const val BODY = "(close-open)"
    private const val RET = "delta(log(close),1)"
    private const val WICK = "(2*close-high-low)"
    private const val MID = "(high+low)/2"
    private const val FLOOR = "delay(ts_min(low,20),1)"
    private const val CEILING = "delay(ts_max(high,20),1)"

    private fun study(id: String, school: String, measure: String, formula: String, filter: GeneKind) =
        SchoolStudy(id, school, measure, Gene(FORMULA_EXTREME, formula = formula), filter)

    val studies = listOf(
        study("displacement", "ICT", "body beyond the previous range", "(max(close-delay(high,1),0)-max(delay(low,1)-close,0))/$RANGE", VOLUME_HIGH),
        SchoolStudy("block", "Smart Money Concepts", "first return to a broken structure", Gene(ORDER_BLOCK), DELTA_SIDE),
        study("spring", "Wyckoff", "failed auction against aggressive flow",
            "if(and(low<$FLOOR,and(close>$FLOOR,$FLOW<0)),1,if(and(high>$CEILING,and(close<$CEILING,$FLOW>0)),-1,0))", VOLUME_HIGH),
        study("effort", "Wyckoff", "effort without price progress", "-1*$FLOW/mean(volume,20)/(1+abs($BODY)/$RANGE)", TREND_WEAK),
        study("swings", "Dow Theory", "joint drift of highs and lows", "(delta(ts_max(high,10),10)+delta(ts_min(low,10),10))/$RANGE", TREND_STRONG),
        study("tail", "Price Action", "rejection relative to body", "($WICK-$BODY)/($RANGE+abs($BODY))", VOLATILITY_HIGH),
        study("path", "Price Action", "path efficiency into a close", "delta(close,12)/sum(abs(delta(close,1)),12)", VOLUME_HIGH),
        study("zones", "Supply and Demand", "response at prior extremes", "$WICK/($RANGE+min(abs(low-$FLOOR),abs(high-$CEILING)))", VOLUME_HIGH),
        study("absorb", "Order Flow", "price resilience versus delta", "delta(close,3)/$RANGE-sum($FLOW,3)/mean(volume,20)", TREND_WEAK),
        study("exhaust", "Order Flow", "change in aggressive participation", "delta(sum($FLOW,3)/sum(volume,3),3)", VOLATILITY_HIGH),
        study("ignition", "Order Flow", "delta acceleration with range expansion", "delta($FLOW,1)*(high-low)/($RANGE*mean(volume,20))", TREND_SIDE),
        study("accept", "Auction Market Theory", "time beyond earlier value", "mean(sign(close-delay(mean(close,20),5)),5)", VOLUME_HIGH),
        study("reject", "Auction Market Theory", "return from outside prior value", "(max($FLOOR-low,0)-max(high-$CEILING,0)+$WICK)/$RANGE", TREND_WEAK),
        study("migration", "Volume Profile", "volume weighted centre migration", "delta(sum(vwap*volume,12)/sum(volume,12),6)/$RANGE", TREND_SIDE),
        study("thin", "Volume Profile", "large move on thin volume", "$BODY/$RANGE*mean(volume,30)/(volume+mean(volume,5))", TREND_STRONG),
        study("time", "Market Profile", "time near the old midpoint", "(close-delay(mean(close,24),6))/$RANGE*sum(abs(close-delay(mean(close,24),6))<$RANGE,6)", VOLATILITY_LOW),
        study("balance", "Market Profile", "distance from median value", "(quantile(close,24,0.5)-close)/$RANGE", TREND_WEAK),
        study("spread", "Volume Spread Analysis", "close location under heavy turnover", "$WICK*volume/($RANGE*mean(volume,30))", TREND_SIDE),
        study("dryup", "Volume Spread Analysis", "pullback with declining volume", "-1*delta(close,4)/$RANGE*max(0,1-mean(volume,4)/mean(volume,30))", TREND_SIDE),
        study("impact", "Market Microstructure", "signed impact per unit volume", "mean($RET/volume,4)*mean(volume,30)", VOLATILITY_LOW),
        study("lambda", "Market Microstructure", "lagged flow impact slope", "cov($RET,$FLOW,30)/pow(std($FLOW,30),2)*$FLOW", TREND_STRONG),
        study("tape", "Tape Reading", "persistence of taker imbalance", "sum(sign($FLOW),8)*abs(sum($FLOW,8))/sum(volume,8)", TREND_SIDE),
        study("burst", "Tape Reading", "unusual aggressor burst", "$FLOW/mean(volume,20)*ts_rank(volume,40)", VOLATILITY_HIGH),
        study("resid", "Quantitative Trading", "linear fit residual reversal", "-1*resi(log(close),30)/std($RET,30)", TREND_WEAK),
        study("skew", "Quantitative Trading", "asymmetric tail reversal", "-1*skew($RET,40)*std($RET,10)", VOLATILITY_HIGH),
        study("spreadpair", "Statistical Arbitrage", "reversion of a paired log spread", "mean(log(close/other_close),40)-log(close/other_close)", TREND_WEAK),
        study("vwap", "Mean Reversion", "return to traded value", "(sum(volume*vwap,20)/sum(volume,20)-close)/$RANGE", TREND_WEAK),
        study("stretch", "Mean Reversion", "extreme displacement from median", "(quantile(close,40,0.5)-close)/std(close,40)", VOLATILITY_HIGH),
        study("speed", "Momentum", "acceleration over two legs", "delta(delta(close,6),6)/$RANGE", TREND_STRONG),
        study("follow", "Momentum", "persistence of strong closes", "decay($WICK/$RANGE,8)", TREND_SIDE),
        study("smooth", "Trend Following", "smoothed trend separation", "(gwma(close,8)-gwma(close,32))/$RANGE", TREND_STRONG),
        study("transition", "Trend Following", "change in trend quality", "delta(rsqr(close,16),5)*slope(close,16)/$RANGE", VOLUME_HIGH),
        study("squeeze", "Volatility Trading", "break after compression", "$BODY/$RANGE*delay(std($RET,40)/std($RET,6),1)", VOLUME_HIGH),
        study("shock", "Volatility Trading", "direction of volatility expansion", "delta(std($RET,6),3)*sign(delta(close,3))", TREND_SIDE),
        study("leader", "Intermarket Analysis", "one-bar lead of a paired market", "corr($RET,delay(delta(log(other_close),1),1),40)*delta(log(other_close),1)", TREND_SIDE),
        study("legs", "Elliott Wave", "impulse after a shorter corrective leg", "(delta(close,3)-delay(delta(close,5),3)+delay(delta(close,8),8))/$RANGE", TREND_STRONG),
        study("abcd", "Harmonic Patterns", "equal outer legs with opposing middle leg", "-1*delta(close,5)*max(0,-1*sign(delta(close,5)*delay(delta(close,5),5)))/($RANGE+abs(delta(close,5)-delay(delta(close,5),10)))", TREND_WEAK),
        study("angle", "Gann Theory", "price per bar in range units", "slope($MID,9)/delay($RANGE,9)", VOLATILITY_LOW),
        study("fib", "Fibonacci", "bounce near a 61.8 percent retracement", "$BODY/($RANGE+abs(close-($FLOOR+if(delta(close,20)>0,0.382,0.618)*($CEILING-$FLOOR))))", TREND_SIDE),
        SchoolStudy("fractal", "Fractal Analysis", "break of a confirmed swing", Gene(STRUCTURE_BREAK), VOLUME_HIGH),
        study("nested", "Fractal Analysis", "agreement across three scales", "sign(delta(close,3))+sign(delta(close,9))+sign(delta(close,27))", VOLATILITY_LOW),
        study("cycle", "Market Cycles", "phase recurrence at a 12-bar lag", "corr($RET,delay($RET,12),60)*delay($RET,11)", TREND_WEAK),
        study("panic", "Behavioral Finance", "reversal after crowded extremes", "-1*sum($RET,3)*ts_rank(sum(volume,3),40)", TREND_WEAK),
        study("trap", "Behavioral Finance", "trapped breakout proxy", "(max(delay(close,1)-close,0)*-1*(delay(close,1)>delay($CEILING,1))+max(close-delay(close,1),0)*(delay(close,1)<delay($FLOOR,1)))/$RANGE", VOLUME_HIGH),
        study("memory", "Adaptive Markets", "recent return persistence", "corr($RET,delay($RET,1),32)*sum($RET,3)", VOLATILITY_LOW),
        study("switch", "Adaptive Markets", "trend or fade by path efficiency", "if(abs(delta(close,12))>0.5*sum(abs(delta(close,1)),12),delta(close,6),-1*delta(close,3))/$RANGE", DELTA_SIDE),
        study("range", "Systematic Trading", "close relative to prior channel", "(2*close-$FLOOR-$CEILING)/($CEILING-$FLOOR)", VOLUME_HIGH),
        study("gap", "Systematic Trading", "opening gap fade", "(delay(close,1)-open)/$RANGE", VOLATILITY_HIGH),
        study("regress", "Machine Learning", "rolling least squares next return estimate", "mean($RET,60)+cov($RET,delay($RET,1),60)/pow(std(delay($RET,1),60),2)*($RET-mean(delay($RET,1),60))", TREND_STRONG),
        study("classify", "Machine Learning", "conditional direction frequency by last body", "sum(sign($RET)*(delay($BODY,1)>0),50)/sum(delay($BODY,1)>0,50)*(0<$BODY)+sum(sign($RET)*(delay($BODY,1)<=0),50)/sum(delay($BODY,1)<=0,50)*($BODY<=0)", TREND_WEAK),
    )
    const val ALL = "All schools"
    val schools = studies.groupBy { it.school }
    val factors = studies.filter { it.trigger.formula.isNotEmpty() }.associateBy { it.factorId }
    val byGroup = studies.associateBy { it.group }
    private val ids = studies.associateBy { it.factorId }
    private val reference = Regex("""\bschool1_[a-z0-9_]+\b""", RegexOption.IGNORE_CASE)

    /** Only an explicit ID changes an owner's search. Ordinary words like "trend" keep their old meaning. */
    fun requested(text: String) = reference.findAll(text).mapNotNull { ids[it.value.lowercase()] }.distinct().toList()
}
