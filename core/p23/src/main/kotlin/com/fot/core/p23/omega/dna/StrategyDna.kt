package com.fot.core.p23.omega.dna

import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorNode
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleIntrospection
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.IndicatorDependency
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.Locale

/** What a gene does in a strategy. */
enum class GeneRole { /** Happens at one bar and starts a trade. */ TRIGGER, /** Holds for a while and allows a trade. */ STATE, /** Ends a trade before its stop, target or time. */ EXIT }

/** One number of a gene. Values lie on a grid, so that no two nearly equal strategies count as new ones. */
class GeneRange(val name: String, val min: Double, val max: Double, val step: Double, val start: Double) {
    val steps: Int get() = Math.round((max - min) / step).toInt()
    fun at(i: Int): Double = Math.round((min + i.coerceIn(0, steps) * step) * 1e6) / 1e6
    fun index(x: Double): Int = Math.round((x - min) / step).toInt()
    fun fits(x: Double): Boolean = x.isFinite() && x >= min - 1e-9 && x <= max + 1e-9 && Math.abs(at(index(x)) - x) < 1e-6
}

/**
 * The parts that a strategy can be made of. Each has a mirror for the short side, and each reads closed bars only. A part
 * says what it looks for, not that it earns anything.
 */
enum class GeneKind(val role: GeneRole, val label: String, val family: String, vararg val ranges: GeneRange, val reads: Set<FactorField> = emptySet()) {
    AVERAGE_CROSS(GeneRole.TRIGGER, "Two averages cross", "trend", GeneRange("fast", 5.0, 40.0, 1.0, 20.0), GeneRange("slow", 20.0, 200.0, 5.0, 50.0)),
    CHANNEL_BREAK(GeneRole.TRIGGER, "Close beyond the range of earlier bars", "breakout", GeneRange("bars", 10.0, 120.0, 5.0, 20.0)),
    STRUCTURE_BREAK(GeneRole.TRIGGER, "Close beyond a confirmed swing", "structure", GeneRange("side", 3.0, 10.0, 1.0, 5.0)),
    STRUCTURE_TURN(GeneRole.TRIGGER, "Close beyond a swing against the last break", "structure", GeneRange("side", 3.0, 10.0, 1.0, 5.0)),
    ORDER_BLOCK(GeneRole.TRIGGER, "First return to the last candle against a break", "structure", GeneRange("side", 3.0, 10.0, 1.0, 5.0)),
    LEVEL_TOUCH(GeneRole.TRIGGER, "Visit to a level that holds", "levels", GeneRange("side", 3.0, 10.0, 1.0, 5.0)),
    SWEEP(GeneRole.TRIGGER, "Bar beyond an earlier extreme that closes back inside", "liquidity", GeneRange("bars", 10.0, 120.0, 5.0, 20.0)),
    PRICE_GAP(GeneRole.TRIGGER, "Gap between the bars around a strong one", "imbalance", GeneRange("size", 0.0, 1.0, 0.1, 0.2)),
    RSI_TURN(GeneRole.TRIGGER, "RSI returns from an extreme", "reversion", GeneRange("period", 5.0, 30.0, 1.0, 14.0), GeneRange("level", 20.0, 40.0, 1.0, 30.0)),
    BAND_RETURN(GeneRole.TRIGGER, "Close returns into the Bollinger bands", "reversion", GeneRange("period", 10.0, 60.0, 5.0, 20.0), GeneRange("width", 1.5, 3.0, 0.1, 2.0)),
    MOMENTUM_CROSS(GeneRole.TRIGGER, "MACD crosses its signal", "trend", GeneRange("fast", 6.0, 20.0, 1.0, 12.0), GeneRange("slow", 21.0, 60.0, 1.0, 26.0)),
    /** The text of the gene is the formula. A long trade starts when it is far above its own mean, a short one far below. */
    FORMULA_EXTREME(GeneRole.TRIGGER, "A formula far from its mean", "formula", GeneRange("bars", 20.0, 120.0, 5.0, 60.0), GeneRange("score", 0.5, 3.0, 0.1, 1.5)),
    /** SMT divergence: one of two markets that usually move together makes a new low or high alone. */
    SMT_SPLIT(GeneRole.TRIGGER, "New extreme that the other market does not make", "other market", GeneRange("bars", 10.0, 120.0, 5.0, 20.0), reads = setOf(FactorField.OTHER_HIGH, FactorField.OTHER_LOW)),

    TREND_SIDE(GeneRole.STATE, "Close on the side of an average", "trend", GeneRange("period", 20.0, 200.0, 5.0, 100.0)),
    TREND_STRONG(GeneRole.STATE, "ADX above a value", "regime", GeneRange("level", 15.0, 40.0, 1.0, 22.0)),
    TREND_WEAK(GeneRole.STATE, "ADX below a value", "regime", GeneRange("level", 15.0, 40.0, 1.0, 22.0)),
    VOLATILITY_HIGH(GeneRole.STATE, "Volatility in the upper part of its range", "regime", GeneRange("percent", 40.0, 90.0, 5.0, 60.0)),
    VOLATILITY_LOW(GeneRole.STATE, "Volatility in the lower part of its range", "regime", GeneRange("percent", 10.0, 60.0, 5.0, 40.0)),
    VOLUME_HIGH(GeneRole.STATE, "Volume above its mean", "volume", GeneRange("times", 1.0, 3.0, 0.1, 1.3), GeneRange("bars", 10.0, 60.0, 5.0, 20.0), reads = setOf(FactorField.VOLUME)),
    DELTA_SIDE(GeneRole.STATE, "Buyers or sellers took more", "order flow", GeneRange("bars", 1.0, 20.0, 1.0, 3.0), reads = setOf(FactorField.VOLUME, FactorField.BOUGHT)),
    /** Accounts of small traders, as the exchange states them. A long trade needs an unusual number of them on the short side. */
    CROWD_AGAINST(GeneRole.STATE, "More accounts than usual hold the other side", "positions", GeneRange("score", 0.5, 2.5, 0.1, 1.0), GeneRange("bars", 20.0, 120.0, 5.0, 60.0), reads = setOf(FactorField.LONG_SHORT)),
    /** Both moves are measured in the usual range of a bar. */
    OTHER_AHEAD(GeneRole.STATE, "The other market moved further", "other market", GeneRange("bars", 5.0, 60.0, 5.0, 20.0), reads = setOf(FactorField.OTHER_HIGH, FactorField.OTHER_LOW, FactorField.OTHER_CLOSE)),
    HOURS(GeneRole.STATE, "Hours of the day, UTC", "session", GeneRange("from", 0.0, 23.0, 1.0, 7.0), GeneRange("hours", 2.0, 16.0, 1.0, 9.0)),

    AVERAGE_LOST(GeneRole.EXIT, "Close on the other side of an average", "trend", GeneRange("period", 10.0, 100.0, 5.0, 50.0)),
    RSI_MIDDLE(GeneRole.EXIT, "RSI crosses its middle", "reversion", GeneRange("period", 5.0, 30.0, 1.0, 14.0)),
    CHANNEL_LOST(GeneRole.EXIT, "Close beyond the other end of a range", "breakout", GeneRange("bars", 5.0, 60.0, 5.0, 10.0)),
    ;

    val start: List<Double> get() = ranges.map { it.start }

    companion object {
        fun of(role: GeneRole): List<GeneKind> = entries.filter { it.role == role }
        /** Parts that a market without [fields] cannot use. */
        fun usable(fields: Set<FactorField>): List<GeneKind> = entries.filter { fields.containsAll(it.reads) }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Gene(val kind: GeneKind, val values: List<Double> = kind.start, @EncodeDefault(EncodeDefault.Mode.NEVER) val formula: String = "") {
    fun errors(): List<String> = buildList {
        if (values.size != kind.ranges.size) { add("${kind.label} needs ${kind.ranges.size} numbers."); return@buildList }
        kind.ranges.forEachIndexed { i, r -> if (!r.fits(values[i])) add("${kind.label}: ${r.name} must be ${plain(r.min)} to ${plain(r.max)} in steps of ${plain(r.step)}.") }
        if (kind == GeneKind.AVERAGE_CROSS && values[0] >= values[1]) add("The fast average must be shorter than the slow one.")
        if (kind == GeneKind.FORMULA_EXTREME) {
            if (formula.length !in 1..MAX_FORMULA) add("The formula must have 1 to $MAX_FORMULA characters.")
            else try {
                val e = FactorExpression.parse(formula)
                if (e.crossSectional) add("The formula compares several instruments.")
                if (e.lookback > MAX_REACH) add("The formula reaches back more than $MAX_REACH bars.")
                if (isEmpty()) FactorExpression.parse(score())
            } catch (e: FactorSyntaxException) { add("Invalid formula: ${e.message}") }
        } else if (formula.isNotEmpty()) add("${kind.label} has no formula.")
    }

    val reads: Set<FactorField> get() = if (kind == GeneKind.FORMULA_EXTREME) FactorExpression.parse(formula).fields else kind.reads

    private fun score() = FormulaIndicator.scoreText(FactorExpression.parse(formula).text, values[0].toInt())

    /** The condition for a long trade, or its mirror for a short one. */
    fun rule(long: Boolean): RuleExpr {
        val v = values
        fun ind(id: String, line: String, vararg p: Pair<String, Double>, offset: Int = 0) = Rules.indicator(id, line, *p, offset = offset)
        fun num(x: Double) = Operand.Constant(x)
        fun cond(a: Operand, up: RuleOperator, down: RuleOperator, b: Operand, other: Operand = b) = RuleExpr.Condition(a, if (long) up else down, if (long) b else other)
        val close = Operand.Close
        return when (kind) {
            GeneKind.AVERAGE_CROSS -> cond(ind("ema", "ema", "period" to v[0]), RuleOperator.CROSSES_ABOVE, RuleOperator.CROSSES_BELOW, ind("ema", "ema", "period" to v[1]))
            GeneKind.CHANNEL_BREAK -> cond(close, RuleOperator.GT, RuleOperator.LT, ind("donchian", "upper", "period" to v[0], offset = 1), ind("donchian", "lower", "period" to v[0], offset = 1))
            GeneKind.STRUCTURE_BREAK -> cond(close, RuleOperator.GT, RuleOperator.LT, ind("swing_levels", "resistance", "side" to v[0], offset = 1), ind("swing_levels", "support", "side" to v[0], offset = 1))
            GeneKind.STRUCTURE_TURN -> RuleExpr.Condition(ind("structure_shift", if (long) "turned_up" else "turned_down", "side" to v[0]), RuleOperator.GT, num(0.5))
            GeneKind.ORDER_BLOCK -> RuleExpr.Condition(ind("order_block", if (long) "rising" else "falling", "side" to v[0]), RuleOperator.GT, num(0.5))
            GeneKind.LEVEL_TOUCH -> RuleExpr.Condition(ind("level_visit", if (long) "support" else "resistance", "side" to v[0]), RuleOperator.GT, num(0.5))
            GeneKind.SWEEP -> {
                val edge = ind("donchian", if (long) "lower" else "upper", "period" to v[0], offset = 1)
                Rules.all(RuleExpr.Condition(if (long) Operand.Low else Operand.High, if (long) RuleOperator.LT else RuleOperator.GT, edge), RuleExpr.Condition(close, if (long) RuleOperator.GT else RuleOperator.LT, edge))
            }
            // The gap of three bars, compared with the usual range of a bar.
            GeneKind.PRICE_GAP -> RuleExpr.Condition(Operand.Formula(if (long) "(low - delay(high, 2)) / mean(high - low, 20)" else "(delay(low, 2) - high) / mean(high - low, 20)"), RuleOperator.GT, num(v[0]))
            GeneKind.RSI_TURN -> cond(ind("rsi", "rsi", "period" to v[0]), RuleOperator.CROSSES_ABOVE, RuleOperator.CROSSES_BELOW, num(v[1]), num(100 - v[1]))
            GeneKind.BAND_RETURN -> cond(close, RuleOperator.CROSSES_ABOVE, RuleOperator.CROSSES_BELOW, ind("bollinger", "lower", "period" to v[0], "multiplier" to v[1]), ind("bollinger", "upper", "period" to v[0], "multiplier" to v[1]))
            GeneKind.MOMENTUM_CROSS -> cond(ind("macd", "macd", "fast" to v[0], "slow" to v[1]), RuleOperator.CROSSES_ABOVE, RuleOperator.CROSSES_BELOW, ind("macd", "signal", "fast" to v[0], "slow" to v[1]))
            GeneKind.FORMULA_EXTREME -> cond(Operand.Formula(score()), RuleOperator.CROSSES_ABOVE, RuleOperator.CROSSES_BELOW, num(v[1]), num(-v[1]))
            GeneKind.SMT_SPLIT -> {
                val n = v[0].toInt()
                Rules.all(RuleExpr.Condition(if (long) Operand.Low else Operand.High, if (long) RuleOperator.LT else RuleOperator.GT, ind("donchian", if (long) "lower" else "upper", "period" to v[0], offset = 1)),
                    RuleExpr.Condition(Operand.Formula(if (long) "other_low - delay(ts_min(other_low, $n), 1)" else "delay(ts_max(other_high, $n), 1) - other_high"), RuleOperator.GTE, num(0.0)))
            }
            GeneKind.TREND_SIDE -> cond(close, RuleOperator.GT, RuleOperator.LT, ind("ema", "ema", "period" to v[0]))
            GeneKind.TREND_STRONG -> RuleExpr.Condition(ind("adx", "adx", "period" to 14.0), RuleOperator.GT, num(v[0]))
            GeneKind.TREND_WEAK -> RuleExpr.Condition(ind("adx", "adx", "period" to 14.0), RuleOperator.LT, num(v[0]))
            GeneKind.VOLATILITY_HIGH -> RuleExpr.Condition(ind("volatility_percentile", "percentile"), RuleOperator.GT, num(v[0]))
            GeneKind.VOLATILITY_LOW -> RuleExpr.Condition(ind("volatility_percentile", "percentile"), RuleOperator.LT, num(v[0]))
            GeneKind.VOLUME_HIGH -> RuleExpr.Condition(Operand.Formula("volume / mean(volume, ${v[1].toInt()})"), RuleOperator.GT, num(v[0]))
            GeneKind.DELTA_SIDE -> cond(Operand.Formula("mean(2 * bought - volume, ${v[0].toInt()})"), RuleOperator.GT, RuleOperator.LT, num(0.0))
            GeneKind.CROWD_AGAINST -> cond(Operand.Formula(FormulaIndicator.scoreText("log(long_short)", v[1].toInt())), RuleOperator.LT, RuleOperator.GT, num(-v[0]), num(v[0]))
            GeneKind.OTHER_AHEAD -> v[0].toInt().let { n ->
                cond(Operand.Formula("delta(other_close, $n) / mean(other_high - other_low, $n) - delta(close, $n) / mean(high - low, $n)"), RuleOperator.GT, RuleOperator.LT, num(0.0))
            }
            GeneKind.HOURS -> {
                val hour = ind("session_clock", "hour")
                val end = v[0] + v[1]
                val after = RuleExpr.Condition(hour, RuleOperator.GTE, num(v[0]))
                if (end <= 24) Rules.all(after, RuleExpr.Condition(hour, RuleOperator.LT, num(end))) else Rules.any(after, RuleExpr.Condition(hour, RuleOperator.LT, num(end - 24)))
            }
            GeneKind.AVERAGE_LOST -> cond(close, RuleOperator.LT, RuleOperator.GT, ind("ema", "ema", "period" to v[0]))
            GeneKind.RSI_MIDDLE -> cond(ind("rsi", "rsi", "period" to v[0]), RuleOperator.CROSSES_ABOVE, RuleOperator.CROSSES_BELOW, num(50.0))
            GeneKind.CHANNEL_LOST -> cond(close, RuleOperator.LT, RuleOperator.GT, ind("donchian", "lower", "period" to v[0], offset = 1), ind("donchian", "upper", "period" to v[0], offset = 1))
        }
    }

    fun text(): String = kind.label + (if (formula.isEmpty()) "" else ": $formula") + if (values.isEmpty()) "" else kind.ranges.indices.joinToString(", ", " (", ")") { "${kind.ranges[it].name} ${plain(values[it])}" }

    companion object {
        const val MAX_FORMULA = 300
        const val MAX_REACH = 120
        internal fun plain(x: Double): String = if (x == Math.rint(x)) x.toLong().toString() else String.format(Locale.ROOT, "%.4f", x).trimEnd('0')
    }
}

@Serializable
enum class Sides(val label: String) { LONG("Buy only"), SHORT("Sell short only"), BOTH("Buy and sell short") }

/**
 * A whole strategy as data: when it looks, what starts a trade, where the trade ends. It holds no code. The size of a
 * trade is no part of it: the share of the account at risk belongs to the risk rules, and neither a search nor a model
 * can change it.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class StrategyDna(
    val sides: Sides,
    val trigger: Gene,
    /** Every one of them must hold at the bar of the trigger. */
    val states: List<Gene> = emptyList(),
    /** Null when only the stop, the target and the time end a trade. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val exit: Gene? = null,
    /** Bars whose extreme holds the stop, or 0 for a stop at [stopAtr] times the ATR. */
    val structureBars: Int = 0,
    val stopAtr: Double = STOP.start,
    val targetR: Double = TARGET.start,
    val maxBars: Int = HOLD.start.toInt(),
    /**
     * The opposite claim: sell where the rule buys and buy where it sells, with the same stop, target and exit. It is a
     * separate strategy and a separate trial, so its test is corrected like every other.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val against: Boolean = false,
) {
    val genes: List<Gene> get() = listOf(trigger) + states + listOfNotNull(exit)
    val reads: Set<FactorField> get() = genes.flatMapTo(LinkedHashSet()) { it.reads }

    /** Numbers and conditions that were chosen. More of them fit chance better, so of two equal strategies the simpler one is kept. */
    val complexity: Int get() = genes.size + genes.sumOf { it.values.size } + (if (trigger.formula.isEmpty()) 0 else nodes(FactorExpression.parse(trigger.formula).root) / 3) + (if (structureBars > 0) 1 else 0) + (if (sides == Sides.BOTH) 0 else 1) + (if (against) 1 else 0)

    fun errors(): List<String> = buildList {
        if (trigger.kind.role != GeneRole.TRIGGER) add("${trigger.kind.label} cannot start a trade.")
        if (states.size > MAX_STATES) add("At most $MAX_STATES states are allowed.")
        states.forEach { if (it.kind.role != GeneRole.STATE) add("${it.kind.label} is no state.") }
        if (states.map { it.kind }.distinct().size != states.size) add("A state is there twice.")
        if (states.any { it.kind == GeneKind.TREND_STRONG } && states.any { it.kind == GeneKind.TREND_WEAK }) add("The trend cannot be strong and weak.")
        if (states.any { it.kind == GeneKind.VOLATILITY_HIGH } && states.any { it.kind == GeneKind.VOLATILITY_LOW }) add("The volatility cannot be high and low.")
        exit?.let { if (it.kind.role != GeneRole.EXIT) add("${it.kind.label} does not end a trade.") }
        fun grid(what: String, r: GeneRange, x: Double) { if (!r.fits(x)) add("$what must be ${Gene.plain(r.min)} to ${Gene.plain(r.max)} in steps of ${Gene.plain(r.step)}.") }
        if (structureBars != 0) {
            grid("The bars of the stop", STRUCTURE, structureBars.toDouble())
            // One value for what is not used, so that no strategy exists under two names.
            if (stopAtr != STOP.start) add("A stop behind the structure has no ATR multiple.")
        } else grid("The stop", STOP, stopAtr)
        grid("The target", TARGET, targetR)
        grid("The longest time in a trade", HOLD, maxBars.toDouble())
        genes.forEach { addAll(it.errors()) }
    }

    /** The same text for the same strategy, whatever the order of its states. */
    fun key(): String = listOf(sides.name, trigger.key(), states.map { it.key() }.sorted().joinToString("+"), exit?.key() ?: "-", structureBars, Gene.plain(stopAtr), Gene.plain(targetR), maxBars).joinToString("|") + if (against) "|against" else ""
    private fun Gene.key() = kind.name + values.joinToString(",", "(", ")") { Gene.plain(it) } + if (formula.isEmpty()) "" else FactorExpression.parse(formula).orderFingerprint

    fun entry(long: Boolean): RuleExpr = if (states.isEmpty()) trigger.rule(long) else Rules.all(listOf(trigger.rule(long)) + states.map { it.rule(long) })
    fun exit(long: Boolean): RuleExpr = exit?.rule(long) ?: Rules.NEVER

    /** Every indicator that the rules read, once. */
    fun dependencies(): List<IndicatorDependency> = listOf(true, false).filter { if (it) sides != Sides.SHORT else sides != Sides.LONG }
        .flatMap { RuleIntrospection.indicatorValues(entry(it)) + RuleIntrospection.indicatorValues(exit(it)) }
        .groupBy { it.indicatorId to it.params }.map { (k, all) -> IndicatorDependency(k.first, all.map { it.outputKey }.distinct(), k.second) }

    val stop: StopRule get() = if (structureBars > 0) StopRule.Structure(structureBars) else StopRule.AtrMultiple(stopAtr, 14)

    /** [base] with these rules. A search and the final test use the same definition. */
    fun rules(base: StrategyDefinition): StrategyDefinition {
        // The opposite claim trades the signals of one side with the position of the other.
        val long = if (against) sides != Sides.LONG else sides != Sides.SHORT
        val short = if (against) sides != Sides.SHORT else sides != Sides.LONG
        val buys = !against
        return base.copy(
            category = when (trigger.kind.family) {
                "trend" -> StrategyCategory.TREND_FOLLOWING; "breakout" -> StrategyCategory.BREAKOUT_RANGE; "reversion" -> StrategyCategory.MEAN_REVERSION
                "formula" -> StrategyCategory.STATISTICAL; else -> StrategyCategory.MARKET_STRUCTURE
            },
            requiredMarketData = setOf(MarketDataNeed.OHLC) + MarketDataNeed.of(reads), indicatorDependencies = dependencies(),
            entryRules = if (long) entry(buys) else Rules.NEVER, exitRules = if (long) exit(buys) else Rules.NEVER, invalidationRules = null,
            shortEntryRules = if (short) entry(!buys) else null, shortExitRules = if (short) exit(!buys) else null, shortInvalidationRules = null,
            stopRule = stop, targetRule = TargetRule.RiskReward(targetR), parameters = emptyList(), regimeFilters = emptyList(),
        )
    }

    /** The parts of the strategy in plain words, for the owner. */
    fun sheet(): List<Pair<String, String>> = buildList {
        add("Direction" to if (against) "${sides.label}, the opposite of the trigger: a buy signal sells and a sell signal buys" else sides.label)
        add("Trigger" to trigger.text())
        add("Entry" to "Market order at the open of the next bar")
        fun part(name: String, which: (Gene) -> Boolean) { states.filter(which).takeIf { it.isNotEmpty() }?.let { add(name to it.joinToString("; ") { g -> g.text() }) } }
        part("Market state") { it.kind.family == "regime" || it.kind.family == "trend" }
        part("Filters") { it.kind.family != "regime" && it.kind.family != "trend" && it.kind != GeneKind.HOURS }
        part("Time of day") { it.kind == GeneKind.HOURS }
        add("Stop" to if (structureBars > 0) "Behind the last $structureBars bars" else "${Gene.plain(stopAtr)} x ATR(14)")
        add("Target" to "${Gene.plain(targetR)} times the risk")
        add("Exit" to (exit?.text() ?: "Stop, target or time only"))
        add("Longest time" to "$maxBars bars")
        add("Size" to "Fixed by the risk rules, not by the strategy")
        add("Needs" to (listOf("prices") + reads.mapNotNull { it.need }).joinToString())
        add("Complexity" to "$complexity")
    }

    fun summary(): String = (if (against) "Opposite of " else "") + "${sides.label}: ${trigger.text()}" + states.joinToString("") { ", ${it.text()}" } + (exit?.let { ". Exit: ${it.text()}" } ?: "") +
        ". Stop " + (if (structureBars > 0) "behind the last $structureBars bars" else "${Gene.plain(stopAtr)} ATR") + ", target ${Gene.plain(targetR)} R, at most $maxBars bars"

    companion object {
        const val MAX_STATES = 4
        val STOP = GeneRange("stop", 0.8, 3.0, 0.1, 1.5)
        val TARGET = GeneRange("target", 1.5, 3.0, 0.5, 2.0)
        val HOLD = GeneRange("bars", 4.0, 60.0, 4.0, 40.0)
        val STRUCTURE = GeneRange("bars", 5.0, 60.0, 5.0, 10.0)
        private fun nodes(n: FactorNode): Int = 1 + when (n) {
            is FactorNode.Binary -> nodes(n.left) + nodes(n.right)
            is FactorNode.Call -> n.inputs.sumOf(::nodes)
            else -> 0
        }
    }
}
