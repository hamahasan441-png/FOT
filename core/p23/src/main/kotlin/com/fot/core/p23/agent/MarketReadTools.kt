package com.fot.core.p23.agent

import com.fot.core.autonomous.event.Assumptions
import com.fot.core.autonomous.event.Fidelity
import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.ReplayStrategySession
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.observer.ConfirmationState
import com.fot.core.autonomous.observer.FeedCapabilities
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.autonomous.observer.MarketObserver
import com.fot.core.autonomous.observer.ObservationCategory
import com.fot.core.autonomous.observer.ObserverRequest
import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.research.BinaryContractStudy
import com.fot.core.autonomous.research.BinaryTerms
import com.fot.core.autonomous.research.EvolutionReport
import com.fot.core.autonomous.research.EvolutionRequest
import com.fot.core.autonomous.research.EvolutionRules
import com.fot.core.autonomous.research.EvolvingWalkForward
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.indicators.DataRequirement
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.p23.qx.researcher.SchoolLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.factory.Artifact
import com.fot.core.p23.agent.factory.ArtifactKind
import com.fot.core.p23.agent.factory.ArtifactState
import com.fot.core.p23.agent.factory.NamedFormulas
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.RuleSheet
import com.fot.core.p23.quant.factor.FormulaOrigin
import com.fot.core.p23.quant.factor.FormulaSearch
import com.fot.core.p23.quant.factor.FormulaSearchResult
import com.fot.core.p23.quant.factor.FoundFormula
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelStudyOutcome
import com.fot.core.p23.quant.pattern.GroupResult
import com.fot.core.p23.quant.pattern.GroupTest
import com.fot.core.p23.quant.pattern.KnownPatternStudy
import com.fot.core.p23.quant.pattern.Likeness
import com.fot.core.p23.quant.pattern.PatternStudy
import com.fot.core.p23.quant.pattern.TellingResult
import com.fot.core.p23.quant.replay.QuoteFills
import com.fot.core.p23.quant.replay.TradeExecutionStudy
import com.fot.core.p23.quant.scenario.ForecastLedger
import com.fot.core.p23.quant.scenario.ScenarioDesk
import com.fot.core.p23.quant.scenario.ScenarioEstimate
import com.fot.core.p23.quant.scenario.ScenarioWords
import com.fot.core.p23.qx.EvolutionMemory
import com.fot.core.p23.qx.QxFormulaDiscovery
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.core.p23.qx.QxPatternResearch
import com.fot.core.p23.qx.QxMoveResearch
import com.fot.core.p23.quant.moves.MoveSettings
import com.fot.core.p23.quant.moves.MoveStudy
import com.fot.core.p23.quant.moves.MoveVerdict
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxReturnEvidence
import com.fot.core.p23.qx.QxShapeResearch
import com.fot.core.p23.qx.evolution.LevelAnswer
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StrategyDefinition
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Read-only market and research tools over the closed bars of the visible series. Each one calls an
 * engine that the app already uses. A request that the series cannot answer fails with a reason.
 */
internal class MarketReadTools(
    private val series: MarketSeries,
    private val nowMs: Long,
    /** First time that research on a dataset must not read; null when that cannot be checked. */
    private val developmentLimit: (String) -> Long?,
    private val levelForecast: (MarketSeries) -> LevelAnswer = { LevelAnswer.None("No level model is connected.") },
    /** Positions of large traders that were public at a time, or now when the time is null. */
    private val positions: (String, Long?) -> PositionAnswer = { _, _ -> PositionAnswer.None("No positions report is connected.") },
    /** Counts everything that a research tool tries; null when the session stores nothing. */
    private val trials: TrialRegistry? = null,
    /** A formula that was stored on this phone, or one line of a stored indicator, by its name. */
    private val stored: (String) -> FactorExpression? = { null },
    /** Keeps what a study found, also when it failed. Gives the number of new entries. */
    private val keep: (EvolutionReport, MarketSeries) -> Int = { _, _ -> 0 },
    private val scenarios: ScenarioDesk? = null,
    /** Closed bars of the same market, also those that the chart does not hold. */
    private val history: (MarketSeries, Int) -> List<Candle> = { s, _ -> s.candles },
    /** Bid and ask that were saved with an import; null when this session keeps none. */
    private val quotes: QuoteFills? = null,
) {
    companion object {
        val names = setOf(
            "GetMarketStructure", "InspectLiquidity", "InspectVolatility", "CompareTimeframes", "CalculateIndicator",
            "CalculateFactor", "RunBacktest", "RunWalkForward", "RunReplay", "StudyPriceLevels", "ForecastLevel", "ForecastScenarios",
            "StudyFormula", "SearchFormulas", "InspectPositioning", "StudyPatterns", "SimulateExecution",
            "RunEvolvingWalkForward", "StudyBinaryContract", TEST_RULES, STUDY_MOVES,
        )
        const val TEST_RULES = "TestRules"
        const val STUDY_MOVES = "StudyMoves"
        const val SCORE_BARS = 60
        private const val DAY_MS = 86_400_000L
        private const val MAX_NOW = 12
        private const val MAX_SAID = 4

        fun findFactors(input: Map<String, String>, stored: List<Artifact> = emptyList()): Map<String, String> {
            val words = input["query"].orEmpty().lowercase().split(' ').filter { it.isNotBlank() }
            val limit = input["limit"]?.toInt() ?: 20
            val found = FactorLibrary.all().filter { f -> words.all { it in f.id || it in f.expression.text } }
            val own = stored.filter { a -> a.kind != ArtifactKind.WORKFLOW && a.state == ArtifactState.READY && words.all { it in a.id || it in a.formula || it in a.purpose.lowercase() } }.take(limit)
            val studies = if (words.isEmpty()) emptyList() else SchoolLibrary.studies.filter { s ->
                val text = "${s.title} ${s.factorId} ${s.trigger.formula}".lowercase()
                words.all { it in text }
            }
            val school = if (studies.isEmpty()) emptyMap() else mapOf("schoolStudies" to studies.take(limit).joinToString("\n") { s ->
                val formula = if (s.expression == null) "" else ", formula=${s.factorId} (${s.trigger.formula})"
                "${s.title} (study ID ${s.factorId}): TestRules trigger=${s.trigger.kind}$formula, sides=LONG or SHORT, optional states=${s.filter}. Research proxy only."
            })
            return school + (if (own.isEmpty()) emptyMap() else mapOf("storedHere" to own.joinToString("\n") { "${it.id} = ${it.formula} (${it.purpose})" })) + mapOf("matches" to (found.size + studies.size).toString(), "librarySize" to "${FactorLibrary.all().size} names for ${FactorLibrary.signals.size} different signals",
                "factors" to found.take(limit).joinToString("\n") { "${it.id} = ${it.expression.text}" })
        }
    }

    private val step = series.timeframe.minutes * 60_000L

    /** A synthetic series does not follow the clock, so all of its bars are closed. */
    private val closed: List<Candle> =
        if (series.isSynthetic) series.candles else series.candles.dropLastWhile { it.openTimeEpochMs + step > nowMs }

    private val base: Map<String, String>
        get() = mapOf("symbol" to series.symbol, "timeframe" to series.timeframe.label, "synthetic" to series.isSynthetic.toString())

    /**
     * Counts [tried] before its result leaves this class, so a formula or strategy that somebody picks here meets
     * the same correction as one from a panel. A result that cannot be counted is not shown.
     */
    private fun counted(family: String, hypothesis: String, tried: Collection<String>, data: MarketSeries): Map<String, String> {
        val registry = trials ?: return mapOf("trials" to "Not stored: this session keeps no research. The result cannot support a later test.")
        if (tried.isEmpty()) return mapOf("trials" to "0 new")
        val scope = ToolExecutionScope.current() ?: error("Research needs an active tool execution scope.")
        val count = scope.mutate { registry.recordAll(family, hypothesis, tried, QxResearchBridge.market(data)) }
        if (!count.verified) error("The result is withheld because its trials could not be counted: ${count.reason}")
        return mapOf("trials" to "${count.trials} counted for these prices, this call included. A later test corrects for all of them.")
    }

    private fun countedRecipes(family: QxRecipeFamily, tried: Collection<String>, data: MarketSeries) =
        counted(QxRecipeCompiler.strategyId(family), QxResearchBridge.hypothesisId(series.datasetId ?: "chart:${series.feedId}:${series.symbol}:${series.timeframe.label}", family), tried, data)

    /** The result of a ready strategy can lead to the choice of any strategy, so it counts for all families. */
    private fun countedStrategies(strategies: List<StrategyDefinition>, data: MarketSeries) =
        counted(TrialRegistry.ANY, "tools", strategies.map(ResearchProtocol::trialHash), data)

    private fun window(maxBars: Int): List<Candle> = closed.takeLast(maxBars).ifEmpty { error("The visible series has no closed bar.") }

    private fun span(bars: List<Candle>) = mapOf("bars" to bars.size.toString(), "asOfMs" to (bars.last().openTimeEpochMs + step).toString())

    fun run(call: AgentToolCall): Map<String, String> {
        val input = call.input
        input["symbol"]?.let { if (!it.equals(series.symbol, true)) error("The visible chart shows ${series.symbol}, not $it.") }
        input["timeframe"]?.let { if (it != series.timeframe.label) error("The visible chart shows ${series.timeframe.label} bars, not $it.") }
        return base + when (call.toolName) {
            "GetMarketStructure" -> structure()
            "InspectLiquidity" -> liquidity()
            "InspectVolatility" -> volatility()
            "CompareTimeframes" -> timeframes(input.getValue("timeframes").split(","))
            "CalculateIndicator" -> indicator(input.getValue("indicator").lowercase(), input["params"])
            "CalculateFactor" -> factor(input.getValue("formula").trim())
            "RunBacktest" -> backtest(strategy(input), costs(input), input["maxBars"]?.toInt() ?: 5_000)
            TEST_RULES -> rules(input)
            "RunWalkForward" -> walkForward(strategy(input), costs(input))
            "RunEvolvingWalkForward" -> evolving(strategy(input), costs(input), input["window"] ?: WindowMode.ROLLING.name)
            "StudyBinaryContract" -> binary(strategy(input), BinaryTerms(input.getValue("expiryBars").toInt(), input.getValue("payoutPct").toDouble(), input["refundPct"]?.toDouble() ?: 0.0))
            "RunReplay" -> replay(strategy(input), costs(input), input["bars"]?.toInt() ?: 500)
            "StudyPriceLevels" -> levels(costs(input))
            "StudyPatterns" -> (input["shapeBars"]?.toInt() ?: 24).let { size ->
                if (input["find"] == "NAMED") named(size, if ("slippagePct" in input) costs(input) else error("NAMED needs slippagePct, because its answer depends on the costs."))
                else patterns(size, Likeness.valueOf(input["compare"] ?: Likeness.SHAPE.name), input["find"] ?: "REPEATING")
            }
            "SimulateExecution" -> execution(strategy(input), costs(input), input["delayMs"]?.toLong() ?: 250)
            STUDY_MOVES -> moves(input)
            "ForecastLevel" -> forecast()
            "ForecastScenarios" -> scenarios(input, call.requestedBy)
            "InspectPositioning" -> positioning()
            "StudyFormula" -> formula { study ->
                val expression = readable(input.getValue("formula"))
                if (expression.lookback > TimingStudy.MAX_LOOKBACK) error("The formula reaches back more than ${TimingStudy.MAX_LOOKBACK} bars.")
                FormulaSearchResult(listOfNotNull(study.examine(expression)?.let { FoundFormula(it, FormulaOrigin.WRITTEN, emptyList()) }), listOf(expression.signalFingerprint), 0, false)
            }
            "SearchFormulas" -> formula { FormulaSearch(it).run(input["limit"]?.toInt() ?: 100) }
            else -> error("Tool ${call.toolName} is not a market tool.")
        }
    }

    /** Says where something is on the chart, and keeps the place for the evidence. [bars] are the bars that were read. */
    private fun found(text: String, timeMs: Long, price: Double, bars: List<Candle>) {
        val probe = ResearchProbe.current() ?: return
        probe.emit(ResearchEventKind.PATTERN_DETECTED, fromMs = timeMs, toMs = timeMs, price = price, text = text)
        probe.place(text, timeMs, price, bars.last().openTimeEpochMs + step)
    }

    private fun structure(): Map<String, String> {
        val bars = window(2_000)
        val a = StructureAnalyzer.analyze(bars)
        fun at(index: Int) = bars[index].openTimeEpochMs + step
        // The swings that the answer is about, at their own bars.
        a.swings.takeLast(MAX_SAID).forEach { s -> found(if (s.isHigh) "Swing high" else "Swing low", bars[s.index].openTimeEpochMs, s.price, bars) }
        fun swing(high: Boolean) = a.swings.lastOrNull { it.isHigh == high }?.let { "${it.price}; confirmedAtMs=${at(it.confirmedAtIndex)}" } ?: "none"
        return span(bars) + mapOf("bias" to a.bias, "confirmedSwings" to a.swings.size.toString(),
            "lastSwingHigh" to swing(true), "lastSwingLow" to swing(false),
            "lastEvent" to (a.events.lastOrNull()?.let { "${it.type} ${it.direction.name}; level=${it.level}; atMs=${at(it.index)}" } ?: "none"),
            "note" to "Rule-based reading of confirmed swings, not a forecast.")
    }

    private fun liquidity(): Map<String, String> {
        val bars = window(2_000)
        val report = MarketObserver(historyLimit = 1).observe(ObserverRequest(symbol = series.symbol, timeframe = series.timeframe, candles = bars,
            feedCapabilities = FeedCapabilities(feedId = series.feedId, feedLabel = series.feedLabel, genuineVolume = false,
                providerNote = "Closed bars only; no trades or order book."),
            feedStatus = if (series.isSynthetic) FeedStatus.SYNTHETIC else FeedStatus.HISTORICAL, nowEpochMs = bars.last().openTimeEpochMs + step))
        val found = report.observations.filter { it.category == ObservationCategory.LIQUIDITY && it.confirmationState == ConfirmationState.CONFIRMED }
        val last = bars.last().close
        val swings = StructureAnalyzer.detectSwings(bars)
        swings.filter { it.isHigh && it.price > last }.minByOrNull { it.price }?.let { found("Nearest high above", bars[it.index].openTimeEpochMs, it.price, bars) }
        swings.filter { !it.isHigh && it.price < last }.maxByOrNull { it.price }?.let { found("Nearest low below", bars[it.index].openTimeEpochMs, it.price, bars) }
        return span(bars) + mapOf(
            "highAbove" to (swings.filter { it.isHigh && it.price > last }.minOfOrNull { it.price }?.toString() ?: "none"),
            "lowBelow" to (swings.filter { !it.isHigh && it.price < last }.maxOfOrNull { it.price }?.toString() ?: "none"),
            "observations" to found.size.toString(),
            "detail" to found.take(5).joinToString("\n") { "${it.ruleId}: ${it.polarity.name}; ${it.confirmationDetail}; invalid when ${it.invalidationCondition}" }.ifBlank { "none" },
            "note" to "Confirmed swing levels and closes. Resting orders are not visible in bars.")
    }

    private fun volatility(): Map<String, String> {
        val bars = window(2_000)
        fun last(id: String, params: Map<String, Double> = emptyMap()) =
            IndicatorRegistry.compute(id, IndicatorInput(bars, params))?.outputs?.firstOrNull()?.values?.lastOrNull()
        val atr = last("atr", mapOf("period" to 14.0)) ?: error("Not enough closed bars for a 14-bar ATR.")
        val returns = QxReturnEvidence.measure(bars)
        return span(bars) + mapOf("atr14" to atr.toString(), "atrPctOfPrice" to (100 * atr / bars.last().close).toString(),
            "volatilityPercentile" to (last("volatility_percentile")?.toString() ?: "undefined"),
            "ewmaReturnVolatility" to (returns?.sigma?.toString() ?: "undefined"),
            "lastReturnRobustZ" to (returns?.robustZ?.toString() ?: "undefined"))
    }

    private fun timeframes(labels: List<String>): Map<String, String> {
        if (labels.size > 4) error("At most four timeframes can be compared.")
        val bars = window(5_000)
        fun read(frame: Timeframe, x: List<Candle>, missing: Int) = "bias=${StructureAnalyzer.analyze(x).bias}; " +
            "regime=${if (x.isEmpty()) "UNKNOWN" else AdxEmaRegimeModel.classify(x, x.lastIndex).name}; closedBars=${x.size}; " +
            "barsWithGaps=$missing; asOfMs=${x.lastOrNull()?.let { it.openTimeEpochMs + frame.minutes * 60_000L } ?: "none"}"
        return span(bars) + (series.timeframe.label to read(series.timeframe, bars, 0)) + labels.map { it.trim() }.distinct().associateWith { label ->
            val target = Timeframe.entries.firstOrNull { it.label == label } ?: error("Unknown timeframe '$label'.")
            if (target.minutes <= series.timeframe.minutes || target.minutes % series.timeframe.minutes != 0)
                error("$label bars cannot be built from ${series.timeframe.label} bars.")
            val period = target.minutes * 60_000L
            // The first bucket can lack its start; the aggregator leaves out the one that is still open.
            val whole = bars.dropWhile { it.openTimeEpochMs % period != 0L }
            val counts = whole.groupingBy { it.openTimeEpochMs / period }.eachCount()
            val higher = TimeframeAggregator.aggregate(whole, series.timeframe, target)
            read(target, higher, higher.count { counts.getValue(it.openTimeEpochMs / period) < target.minutes / series.timeframe.minutes })
        }
    }

    private fun indicator(id: String, params: String?): Map<String, String> {
        val meta = IndicatorRegistry.get(id)?.metadata ?: error("Indicator '$id' is not in the registry.")
        if (DataRequirement.BENCHMARK in meta.dataRequirements) error("Indicator '$id' needs a second instrument.")
        val usesVolume = DataRequirement.VOLUME in meta.dataRequirements
        if (usesVolume && !series.volumeAvailable) error("Indicator '$id' needs volume, which this series does not have.")
        if (DataRequirement.BUY_VOLUME in meta.dataRequirements && FactorField.BOUGHT !in series.formulaFields)
            error("Indicator '$id' needs ${FactorField.BOUGHT.need}, which this series does not have.")
        val values = params?.split(",")?.filter { it.isNotBlank() }?.associate { part ->
            val key = part.substringBefore("=").trim()
            if (meta.params.none { it.key == key }) error("Indicator '$id' has no parameter '$key'.")
            key to (part.substringAfter("=", "").trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: error("Parameter '$key' needs a number."))
        }.orEmpty()
        val bars = window(5_000)
        val result = IndicatorRegistry.compute(id, IndicatorInput(bars, values)) ?: error("Indicator computation failed.")
        val first = result.outputs.firstOrNull() ?: error("Indicator returned no series.")
        return span(bars) + mapOf("indicator" to id, "outputKey" to first.key, "lastValue" to (first.values.lastOrNull()?.toString() ?: "null"),
            "outputs" to result.outputs.joinToString("; ") { "${it.key}=${it.values.lastOrNull() ?: "undefined"}" },
            "params" to result.params.entries.joinToString(",") { "${it.key}=${it.value}" },
            "warmUpNulls" to first.values.takeWhile { it == null }.size.toString()) +
            if (usesVolume) mapOf("volumeSemantics" to series.volumeSemantics) else emptyMap()
    }

    /** A formula that the chart can compute. */
    private fun readable(formula: String): FactorExpression {
        val expression = NamedFormulas(stored).read(formula)
        if (expression.crossSectional) error("The formula compares several instruments. The chart shows one.")
        expression.missing(series.formulaFields)?.let { error("The formula needs $it, which this series does not have.") }
        return expression
    }

    private fun formula(search: (TimingStudy) -> FormulaSearchResult): Map<String, String> {
        val data = researchSeries(20_000)
        val study = TimingStudy.of(data, series.hasTradedVolume)
            ?: return span(data.candles) + mapOf("status" to "INSUFFICIENT_DATA", "answer" to "The study needs ${TimingStudy.MIN_BARS} closed bars, and ${data.candles.size} may be read.")
        val result = search(study)
        val count = countedRecipes(QxFormulaDiscovery.FAMILY, result.tried, data)
        fun number(x: Double) = String.format(java.util.Locale.ROOT, "%+.3f", x)
        return span(data.candles) + count + mapOf("status" to "OK", "answer" to QxFormulaDiscovery.answer(result), "formulasTried" to result.tried.size.toString(),
            "found" to result.found.joinToString("\n") { f ->
                val r = f.result
                (if (r.holds(result.found.size)) "HELD in both parts of the data: " else "NOT HELD in both parts of the data: ") + QxFormulaDiscovery.line(r) + " With one simpler cause taken out: " + r.heldEqual.joinToString { "${it.name.lowercase()} ${number(it.left.mean)}" } +
                    // Said in full, because "too few periods" alone reads as if the whole study had failed.
                    ". In regimes: " + r.regimes.joinToString { "${it.name.lowercase().replace('_', ' ')} ${number(it.ic.mean)}" }.ifBlank { "not measured one by one" } +
                    ". Decay in the first part: " + r.decay.withIndex().joinToString { (k, x) -> "bars ${k * TimingStudy.HORIZON + 1}-${(k + 1) * TimingStudy.HORIZON} ${number(x.mean)}" } + "."
            }.ifBlank { "none" },
            "note" to "Rank correlation of the 60-bar score with the move of the next ${TimingStudy.HORIZON} bars. No costs and no backtest.")
    }

    private fun factor(formula: String): Map<String, String> {
        val expression = readable(formula)
        val bars = window(2_000)
        val values = FactorEngine.evaluate(expression, FactorPanel.of(series.symbol, bars, tradedVolume = series.hasTradedVolume)).single()
        val last = values.last()
        val recent = values.takeLast(SCORE_BARS)
        val mean = recent.average()
        val deviation = sqrt(recent.sumOf { (it - mean) * (it - mean) } / (recent.size - 1).coerceAtLeast(1))
        val score = ((last - mean) / deviation).takeIf { recent.size == SCORE_BARS && it.isFinite() }
        return span(bars) + mapOf("factor" to (FactorLibrary.find(formula)?.id ?: formula.takeIf { it in SchoolLibrary.factors || stored(it) != null } ?: "formula"), "formula" to expression.text,
            "lastValue" to if (last.isFinite()) last.toString() else "undefined",
            "scoreOver${SCORE_BARS}Bars" to (score?.toString() ?: "undefined"),
            "undefinedBars" to values.count { !it.isFinite() }.toString(),
            "note" to "The value describes the closed bars. It is not a forecast.")
    }

    private fun strategy(input: Map<String, String>): StrategyDefinition {
        val id = input.getValue("strategyId")
        val baseline = ResearchStrategyFactory.baseTrend()
        val found = if (id == baseline.id) baseline else StrategyCatalog.byId(id)
            ?: error("Unknown strategy '$id'. Known: ${(listOf(baseline.id) + StrategyCatalog.examples().map { it.id }).distinct().joinToString()}.")
        if (series.timeframe !in found.supportedTimeframes) error("Strategy '$id' does not support ${series.timeframe.label} bars.")
        if (MarketDataNeed.VOLUME in found.requiredMarketData && !series.volumeAvailable) error("Strategy '$id' needs volume, which this series does not have.")
        return found
    }

    private fun costs(input: Map<String, String>) = ExecutionCosts(
        slippagePct = input.getValue("slippagePct").toDouble(),
        commissionPct = input["commissionPct"]?.toDouble()
            ?: LiveSources.assumedFeePct(series.feedId),
    )

    /** Closed bars before a reserved holdout of the same dataset. */
    fun researchSeries(maxBars: Int): MarketSeries {
        val limit = series.datasetId?.let { developmentLimit(it) ?: error("Cannot verify frozen research history.") } ?: Long.MAX_VALUE
        val from = closed.takeWhile { it.openTimeEpochMs + step <= limit }.takeLast(maxBars)
        if (from.isEmpty()) error("All closed bars belong to a reserved holdout.")
        val offset = series.candles.indexOfFirst { it.openTimeEpochMs == from.first().openTimeEpochMs }
        return series.copy(candles = from, regimeByIndex = series.regimeByIndex?.subList(offset, offset + from.size))
    }

    /** A strategy that the caller wrote from the fixed parts. Everything that is wrong with it is said before a bar is read. */
    private fun rules(input: Map<String, String>): Map<String, String> {
        val dna = RuleSheet.read(input.getValue("sides"), input.getValue("trigger"), input["states"], input["exit"], input["formula"]?.let { readable(it.trim()).text },
            input["stopAtr"]?.toDouble(), input["structureBars"]?.toInt(), input["targetR"]?.toDouble(), input["holdBars"]?.toInt(), input["against"].toBoolean())
        dna.reads.firstOrNull { it !in series.formulaFields }?.let { error("The strategy needs ${it.need}, which this series does not have.") }
        val sheet = mapOf("rules" to dna.sheet().joinToString("\n") { "${it.first}: ${it.second}" })
        if (input["checkOnly"].toBoolean()) return sheet + mapOf("status" to "VALID", "note" to "The strategy can be tested. Nothing was run and nothing was counted.")
        val strategy = dna.rules(ResearchStrategyFactory.baseTrend().copy(id = "tool.dna." + Hashing.sha256(dna.key()).take(12), name = "Rules of Master AI", supportedTimeframes = setOf(series.timeframe)))
        return backtest(strategy, costs(input), input["maxBars"]?.toInt() ?: 5_000, PositionManagement(maxBarsInTrade = dna.maxBars), DnaBench.WARM_UP) + sheet
    }

    private fun backtest(strategy: StrategyDefinition, costs: ExecutionCosts, maxBars: Int, management: PositionManagement = PositionManagement(), warmUp: Int = 50): Map<String, String> {
        val data = researchSeries(maxBars)
        if (data.candles.size <= warmUp) error("The test needs more than $warmUp closed bars, and ${data.candles.size} may be read.")
        val report = BacktestLabEngine.run(BacktestLabRequest(strategy, data, costs = costs, warmUpBars = warmUp, positionManagement = management, generatedAtEpochMs = nowMs))
        val m = report.metrics ?: error("The backtest did not finish: ${report.errors.joinToString("; ").ifBlank { report.status }}")
        return span(data.candles) + countedStrategies(listOf(strategy), data) + mapOf("strategy" to "${strategy.id}@${strategy.version}", "status" to report.status, "runId" to report.runId,
            "dataFingerprint" to report.reproducibility?.dataFingerprint.orEmpty(), "trades" to report.trades.size.toString(),
            "netReturnPct" to m.netReturnPct.toString(), "maxDrawdownPct" to m.maxDrawdownPct.toString(),
            "profitFactor" to (m.profitFactor?.toString() ?: "undefined"), "expectancyR" to (m.expectancyR?.toString() ?: "undefined"),
            "slippagePct" to costs.slippagePct.toString(), "commissionPct" to costs.commissionPct.toString(),
            "note" to "In-sample result on one series. It cannot support a promotion.")
    }

    private fun levels(costs: ExecutionCosts): Map<String, String> {
        val data = researchSeries(5_000)
        val study = when (val outcome = LevelStudy.run(data, costs, series.hasTradedVolume)) {
            is LevelStudyOutcome.Unavailable -> return span(data.candles) + mapOf("status" to "INSUFFICIENT_DATA", "answer" to outcome.reason)
            is LevelStudyOutcome.Done -> outcome.result
        }
        return span(data.candles) + countedRecipes(QxLevelResearch.FAMILY, study.tried, data) + mapOf("status" to "OK", "answer" to QxLevelResearch.answer(study), "visits" to study.tests.size.toString(),
            "hypothesesTried" to study.tried.size.toString(), "heldFeatures" to study.held.joinToString(" ") { QxLevelResearch.line(it) }.ifBlank { "none" },
            "model" to QxLevelResearch.modelLine(study), "costsNeed" to "${QxLevelResearch.percent(study.costShare)} more reversals than chance",
            "note" to "Chance follows from the distance between the close and the level. This run is no backtest.")
    }

    private fun patterns(size: Int, likeness: Likeness, find: String): Map<String, String> {
        val data = researchSeries(PatternStudy.MAX_BARS)
        val study = PatternStudy.of(data, series.hasTradedVolume)
            ?: return span(data.candles) + mapOf("status" to "INSUFFICIENT_DATA", "answer" to "The study needs ${TimingStudy.MIN_BARS} closed bars, and ${data.candles.size} may be read.")
        val scope = ToolExecutionScope.current()
        when (find) {
            "GROUPS" -> return groups(study.groups(size) { scope?.requireActive(); false }, data)
            "TELLING" -> return telling(study.telling(size, QxShapeResearch.COMPARED) { scope?.requireActive(); false }, data)
        }
        val r = study.run(size, likeness) { scope?.requireActive(); false }
        // Whoever sees a pattern can build any strategy on it, so it counts for all families.
        val count = countedPatterns(r.tried, data)
        fun at(bar: Int) = (data.candles[bar].openTimeEpochMs + step).toString()
        val held = r.shapes.filter { it.holds(r.shapes.size) }
        val similarHolds = r.similar?.holds(1) == true
        return span(data.candles) + count + mapOf("status" to "OK",
            "answer" to QxShapeResearch.similarLine(similarHolds) + " " + QxShapeResearch.shapesLine(size, r.shapes.size, held.size),
            "similarTimesTest" to (r.similar?.let { "correlation earlier part ${number(it.first.mean)}, later part ${number(it.later.mean)}, chance ${number(it.shiftedP)}; ${if (similarHolds) "HELD" else "NOT HELD"}" } ?: "too few comparisons"),
            "similarToNow" to r.now.joinToString("\n") { "asOfMs=${at(it.at)} likeness ${number(it.likeness)} later move ${number(it.laterMove)} average ranges" }.ifBlank { "none" },
            "shapes" to r.shapes.joinToString("\n") { x -> (if (x.holds(r.shapes.size)) "HELD: " else "NOT HELD: ") + "first seen like this asOfMs=${at(x.seenAt)}, earlier part ${x.firstCount} times edge ${number(x.firstEdge)}, later part ${x.laterCount} times edge ${number(x.laterEdge)}, chance ${number(x.shiftedP)}, last seen asOfMs=${x.places.lastOrNull()?.let(::at) ?: "never"}" }.ifBlank { "none" },
            "unusual" to (r.strangeness?.let { "${(it * 100).roundToInt()} percent of the last 1000 windows had a closer earlier match than the last one" } ?: "unknown"),
            "volatilityChanges" to r.shifts.joinToString("\n") { "changedAtMs=${at(it.at)} firstKnownAtMs=${at(it.knownAt)} moves ${"%.2f".format(java.util.Locale.ROOT, it.ratio)} times as large" }.ifBlank { "none" },
            "note" to "Moves are those of the next ${PatternStudy.HORIZON} bars, in average ranges, against the mean of all bars. No costs and no backtest. Between a change and the bar that first showed it nobody could know it.")
    }

    private fun named(size: Int, costs: ExecutionCosts): Map<String, String> {
        val data = researchSeries(PatternStudy.MAX_BARS)
        val scope = ToolExecutionScope.current()
        val r = KnownPatternStudy.run(data, size, costs) { scope?.requireActive(); false }
            ?: return span(data.candles) + mapOf("status" to "INSUFFICIENT_DATA", "answer" to QxPatternResearch.tooShort(data.candles.size))
        fun at(bar: Int) = data.candles[bar].openTimeEpochMs + step
        val held = r.held.toSet()
        val now = r.now.takeLast(MAX_NOW).map { it.event }
        // A pattern stands at its last corner.
        now.forEach { e -> e.points.lastOrNull()?.let { found(e.kind.label, data.candles[it.bar].openTimeEpochMs, it.price, data.candles) } }
        return span(data.candles) + counted(TrialRegistry.ANY, QxPatternResearch.HYPOTHESIS, QxPatternResearch.hashes(r), data) + mapOf("status" to "OK", "answer" to QxPatternResearch.answer(r),
            "patterns" to r.tested.joinToString("\n") { (if (it in held) "HELD: " else "NOT HELD: ") + QxPatternResearch.line(it) + " Chance ${number(it.shiftedP)}, known ${it.delay} bars after the last corner." }.ifBlank { "none" },
            "tooRare" to r.results.filterNot { it.enough }.joinToString { it.kind.label }.ifBlank { "none" },
            // The corners are times of bars, so a drawing can use them as they are.
            "now" to now.joinToString("\n") { e -> "${e.kind.label}, claims that the price ${if (e.up) "rises" else "falls"}, knownAtMs=${at(e.knownAt)}, corners " + e.points.joinToString { "${data.candles[it.bar].openTimeEpochMs} at ${it.price}" } }.ifBlank { "none" },
            "rules" to now.map { it.kind }.distinct().joinToString("\n") { "${it.label}: ${it.rule}" }.ifBlank { "none" },
            "note" to "Right means that the price went ${KnownPatternStudy.TARGET.toInt()} average ranges in the direction of the pattern before it went as far against it, from the open after the close that completed the pattern. A pattern that did not hold is no reason for a trade.")
    }

    /** What came before large moves of the visible series, against ordinary ones at the same hour. Stops before a reserved holdout. */
    private fun moves(input: Map<String, String>): Map<String, String> {
        val data = researchSeries(QxMoveResearch.MAX_BARS)
        val base = MoveSettings.forTimeframe(data.timeframe)
        val settings = base.copy(horizon = input["horizonBars"]?.toInt() ?: base.horizon, eventShare = input["largestPct"]?.toDouble()?.div(100) ?: base.eventShare)
        settings.problem()?.let { error(it) }
        val scope = ToolExecutionScope.current()
        val r = MoveStudy.run(data.candles, data.timeframe, FactorField.VOLUME in data.formulaFields, settings) { scope?.requireActive(); false }
            ?: return span(data.candles) + mapOf("status" to "INSUFFICIENT_DATA", "answer" to "The study needs ${MoveStudy.MIN_BARS} closed bars before a reserved holdout, and ${data.candles.size} may be read.")
        // The newest large moves are shown where they happened, once their move is over.
        r.events(later = true).takeLast(MAX_SAID).forEach { e -> found("Large move ${if (e.up) "up" else "down"} within ${settings.horizon} bars", e.timeMs, data.candles[e.index].close, data.candles.subList(0, minOf(data.candles.size, e.index + settings.horizon + 1))) }
        return span(data.candles) + counted(TrialRegistry.ANY, QxMoveResearch.HYPOTHESIS, QxMoveResearch.hashes(r), data) + mapOf("status" to "OK", "answer" to QxMoveResearch.answer(r),
            "conditions" to r.conditions.filter { it.verdict != MoveVerdict.TOO_FEW }.joinToString("\n") { "${it.verdict.name}: " + QxMoveResearch.line(it) }.ifBlank { "none" },
            "tooFew" to r.conditions.filter { it.verdict == MoveVerdict.TOO_FEW }.joinToString { "${it.feature.label} (${it.family.label.lowercase()})" }.ifBlank { "none" },
            "note" to (QxMoveResearch.LIMITS + "The earlier half finds and the later half confirms. A condition that held is no rule to trade: test one with TestRules or a mission.").joinToString(" "))
    }

    private fun number(x: Double) = String.format(java.util.Locale.ROOT, "%+.3f", x)

    private fun countedPatterns(tried: List<String>, data: MarketSeries) = counted(TrialRegistry.ANY, QxPatternResearch.HYPOTHESIS, tried.map { Hashing.sha256(it) }, data)

    private fun groups(r: GroupResult, data: MarketSeries): Map<String, String> {
        fun test(t: GroupTest) = t.score?.let { "correlation earlier part ${number(it.first.mean)}, later part ${number(it.later.mean)}, chance ${number(it.shiftedP)}; " + if (r.holds(t)) "HELD" + it.explainedBy?.let { name -> ", but it says no more than this: $name" }.orEmpty() else "NOT HELD" } ?: "too few comparisons"
        fun words(state: String) = state.lowercase().replace('_', ' ')
        val held = r.tests.filter(r::holds).maxByOrNull { it.score!!.later.mean }
        return span(data.candles) + countedPatterns(r.tried, data) + mapOf("status" to "OK",
            "answer" to QxShapeResearch.groupsLine(held != null),
            "groupTest" to test(r.plain), "groupAndStateTest" to test(r.byState), "groupAndStrengthTest" to test(r.byStrength),
            "now" to (r.now?.let { "group ${it + 1}, market state ${words(r.byState.now)}, moves ${words(r.byStrength.now)}" + held?.expected?.let { e -> ", mean later move there ${number(e)}" }.orEmpty() } ?: "none"),
            "groups" to r.groups.mapIndexed { i, g -> "group ${i + 1} (${g.center.joinToString(" ") { "%.1f".format(java.util.Locale.ROOT, it * 10) }}): earlier part ${g.firstCount} times edge ${number(g.firstEdge)}, later part ${g.laterCount} times edge ${number(g.laterEdge)}" }.joinToString("\n"),
            "note" to "The groups come from the shapes of the earlier part alone. Numbers in brackets draw the mean shape, oldest first. Moves are those of the next ${PatternStudy.HORIZON} bars, in average ranges. No costs and no backtest.")
    }

    private fun telling(r: TellingResult, data: MarketSeries): Map<String, String> {
        val held = r.shapes.filter { it.holds(r.shapes.size) }
        return span(data.candles) + countedPatterns(r.tried, data) + mapOf("status" to "OK",
            "answer" to QxShapeResearch.tellingLine(r.compared, r.shapes.size, held.size),
            "shapes" to r.shapes.joinToString("\n") { x -> (if (x.holds(r.shapes.size)) "HELD: " else "NOT HELD: ") + "taken from asOfMs=${data.candles[x.seenAt].openTimeEpochMs + step}, earlier part ${x.firstCount} times edge ${number(x.firstEdge)}, later part ${x.laterCount} times edge ${number(x.laterEdge)}, chance ${number(x.shiftedP)}" }.ifBlank { "none" },
            "note" to "The edges of the earlier part look good because they were chosen for it. Only the later part tests them. Moves are those of the next ${PatternStudy.HORIZON} bars, in average ranges. No costs and no backtest.")
    }

    /** The same signals filled by both engines: at the saved bid and ask when they cover the bars, else on the bars alone. */
    private fun execution(strategy: StrategyDefinition, costs: ExecutionCosts, delayMs: Long): Map<String, String> {
        val data = researchSeries(5_000)
        val scope = ToolExecutionScope.current()
        val onQuotes = quotes?.run(strategy, data, costs, delayMs) { scope?.requireActive(); false }
        val ready = onQuotes as? QuoteFills.Answer.Ready
        val r = ready?.study ?: run {
            // The grid is the last written decimal of the prices, so every bar stays exact.
            val digits = data.candles.maxOf { c -> maxOf(java.math.BigDecimal.valueOf(c.open).stripTrailingZeros().scale(), java.math.BigDecimal.valueOf(c.close).stripTrailingZeros().scale()) }.coerceIn(0, 8)
            val spec = InstrumentSpec(data.symbol, java.math.BigDecimal.ONE.movePointLeft(digits), java.math.BigDecimal("0.00001"), costs.commissionPct, costs.commissionPct)
            TradeExecutionStudy.run(strategy, data, spec, Assumptions(Fidelity.BARS, orderLatencyUs = delayMs * 1000, reportLatencyUs = delayMs * 1000, dataLatencyUs = delayMs * 1000, slippagePct = costs.slippagePct), costs) { scope?.requireActive(); false }
        }
        fun percent(x: Double) = String.format(java.util.Locale.ROOT, "%.3f", x)
        fun gap(x: List<Double>) = if (x.isEmpty()) "no pair" else "${percent(x.average())} percent worse on average, ${x.size} pairs"
        val source = if (ready != null) mapOf("quotes" to "${ready.quotes} saved quotes over ${ready.bars} bars, fromMs=${ready.fromMs}, toMs=${ready.toMs}. Both engines traded these bars only.")
            else mapOf("quotes" to ((onQuotes as? QuoteFills.Answer.Unavailable)?.reason ?: "No bid and ask are saved."))
        return span(data.candles) + countedStrategies(listOf(strategy), data) + mapOf("strategy" to "${strategy.id}@${strategy.version}", "status" to "OK", "delayMs" to delayMs.toString(), "fidelity" to r.run.assumptions.fidelity.text) + source + mapOf(
            "candleTrades" to r.candle.size.toString(), "candleNetPct" to percent(r.candleNet / TradeExecutionStudy.EQUITY * 100),
            "eventTrades" to r.event.size.toString(), "eventNetPct" to percent(ready?.quoteNetPct ?: (r.eventNet / TradeExecutionStudy.EQUITY * 100)),
            "entries" to gap(r.entryGapPct), "exits" to gap(r.exitGapPct), "otherReasonForExit" to r.otherExits.toString(),
            "barsWithUnknownOrder" to r.run.unclearBars.toString(), "slippagePct" to costs.slippagePct.toString(), "commissionPct" to costs.commissionPct.toString(),
            "note" to "A simulation on ${if (ready != null) "saved quotes" else "bars"}. It shows how much the result depends on the filling of orders, not what an exchange would do. No order was sent." +
                if (data.candles.any { it.futures?.funded == true }) " Both results are after the funding that the bars state." else "")
    }

    private fun forecast(): Map<String, String> {
        val data = series.copy(candles = window(5_000))
        return span(data.candles) + when (val a = levelForecast(data)) {
            is LevelAnswer.None -> mapOf("status" to "NO_FORECAST", "reason" to a.reason)
            is LevelAnswer.Open -> mapOf("status" to "OK", "level" to a.level.toString(), "side" to if (a.support) "support" else "resistance", "barsAgo" to a.barsAgo.toString(),
                "reversalProbability" to a.probability.toString(), "chance" to a.chance.toString(), "modelVersion" to a.model.number.toString(), "modelId" to a.model.id,
                "testedVisits" to a.test.visits.toString(), "logLoss" to a.test.lossModel.toString(), "logLossChance" to a.test.lossChance.toString(), "logLossAverage" to a.test.lossAverage.toString(),
                "note" to "Probability that the price moves ${LevelStudy.TARGET_ATR} average ranges away from the level before it moves as far through it. No costs, no trade signal.")
        }
    }

    private fun scenarios(input: Map<String, String>, by: String): Map<String, String> {
        val desk = scenarios ?: error("No record of forecasts is connected.")
        val up = input["upChance"]?.toDouble()
        val down = input["downChance"]?.toDouble()
        if ((up == null) != (down == null)) error("An own estimate needs upChance and downChance.")
        val estimate = if (up == null) null else ScenarioEstimate(by, up / 100, down!! / 100, input["reason"].orEmpty())
        if (estimate != null && by.isBlank() || by == ForecastLedger.FOT) error("An own estimate needs the name of its author.")
        val scope = ToolExecutionScope.current()
        val a = desk.ask(series, input.getValue("ahead").toInt(), estimate, history) { write -> scope?.mutate(write) ?: write() }
        return mapOf("bars" to a.bars.toString(), "asOfMs" to (a.reading.lastBarMs + step).toString()) + ScenarioWords.facts(a, desk.ledger.tracks())
    }

    /** Demo bars have no real date, so they get the newest report. */
    private fun positioning(): Map<String, String> = when (val a = positions(series.symbol, if (series.isSynthetic) null else window(1).last().openTimeEpochMs + step)) {
        is PositionAnswer.None -> mapOf("status" to "NO_REPORT", "reason" to a.reason)
        is PositionAnswer.Known -> a.reading.run {
            mapOf("status" to if (old) "OLD_REPORT" else "OK", "futures" to market.label, "holders" to market.holders, "countedOn" to report.day, "publishedAtMs" to report.publishedAtMs.toString(),
                "longContracts" to report.longs.toString(), "shortContracts" to report.shorts.toString(), "openContracts" to report.openInterest.toString(),
                "netShareOfOpen" to net.toString(), "netShareReportBefore" to (before?.net?.toString() ?: "unknown"),
                "shareOfPastYearBelow" to (rank?.toString() ?: "undefined"), "pastReports" to compared.toString(),
                "note" to (if (market.inverse) "The contract is the second currency of the pair, so a net long is a bet on a lower ${series.symbol}. " else "") + "It describes who holds futures. It gives no signal.")
        }
    }

    /** The state after the last bar. A backtest closes an open position there; a replay keeps it open. */
    private fun replay(strategy: StrategyDefinition, costs: ExecutionCosts, bars: Int): Map<String, String> {
        val data = researchSeries(bars)
        val session = ReplayStrategySession(strategy, data.candles, data.symbol, data.timeframe.label, data.timeframe,
            ExecutionConfig(costs = costs, strategyId = strategy.id, strategyVersion = strategy.version),
            feedLabel = data.feedLabel, dataIsSynthetic = data.isSynthetic)
        session.seekToEnd()
        val s = session.snapshot()
        if (s.errors.isNotEmpty()) error("The replay did not finish: ${s.errors.joinToString("; ")}")
        val signal = s.signalAtCurrentBar
        return span(data.candles) + countedStrategies(listOf(strategy), data) + mapOf("strategy" to "${strategy.id}@${strategy.version}", "status" to s.status.name,
            "entrySignal" to when { signal?.longEntry == true -> "LONG"; signal?.shortEntry == true -> "SHORT"; else -> "none" },
            "openPosition" to (s.openPosition?.let { "${it.direction.name}; entry=${it.entryPrice}; stop=${it.currentStopPrice}; target=${it.targetPrice}; enteredAtMs=${it.entryTimeMs}" } ?: "none"),
            "closedTrades" to s.trades.size.toString(), "equity" to s.currentEquity.toString(),
            "lastEvents" to s.timeline.takeLast(5).joinToString("\n") { "${it.timeMs} ${it.category}: ${it.detail}" }.ifBlank { "none" },
            "slippagePct" to costs.slippagePct.toString(), "commissionPct" to costs.commissionPct.toString(),
            "note" to "Simulated state of one strategy. An order decided on the last bar would fill at the next open.")
    }

    private fun walkForward(strategy: StrategyDefinition, costs: ExecutionCosts): Map<String, String> {
        val data = researchSeries(5_000)
        val baseline = ResearchStrategyFactory.baseTrend()
        val variants = listOf(WalkForwardVariant("baseline", baseline)) +
            if (strategy.id == baseline.id) emptyList() else listOf(WalkForwardVariant("candidate", strategy))
        val report = WalkForwardOptimizer.run(WalkForwardOptimizationRequest(variants, data, WalkForwardConfig(inSampleBars = 300, testBars = 100,
            trainValidationRatios = listOf(0.7), monteCarloRuns = 50), costs = costs, generatedAtEpochMs = nowMs))
        report.lookAheadViolation?.let { error("Look-ahead detected: $it") }
        val best = report.ratioReports.firstOrNull()
        return span(data.candles) + countedStrategies(variants.map { it.definition }, data) + mapOf("strategy" to "${strategy.id}@${strategy.version}", "variants" to report.variantLabels.joinToString(),
            "verdict" to report.overallVerdict.name, "reasons" to report.verdictReasons.joinToString("; ").take(600),
            "windows" to (best?.windowCount ?: 0).toString(), "testedWindows" to (best?.evaluatedTestWindows ?: 0).toString(),
            "testTrades" to (best?.totalTestTrades ?: 0).toString(),
            "compoundedTestReturnPct" to (best?.compoundedTestReturnPct?.toString() ?: "undefined"),
            "slippagePct" to costs.slippagePct.toString(), "commissionPct" to costs.commissionPct.toString(), "isolation" to report.testIsolationProof.take(300),
            "note" to "Exploratory. A decision needs a plan saved in Frozen research.")
    }

    /** The strategy may change between the tests, by rules that are fixed here before the first one. */
    private fun evolving(strategy: StrategyDefinition, costs: ExecutionCosts, window: String): Map<String, String> {
        val data = researchSeries(5_000)
        val scope = ToolExecutionScope.current()
        val report = EvolvingWalkForward.run(EvolutionRequest(strategy, data, EvolutionRules(mode = WindowMode.valueOf(window)), costs, generatedAtEpochMs = nowMs,
            interrupted = { scope?.authorizeMutation() == false }))
        report.lookAheadViolation?.let { error("Look-ahead detected: $it") }
        scope?.requireActive()
        val counted = countedStrategies(report.tested, data)
        val kept = if (scope == null) 0 else scope.mutate { keep(report, data) }
        return span(data.candles) + counted + mapOf("strategy" to "${strategy.id}@${strategy.version}", "verdict" to report.verdict.name,
            "reasons" to report.reasons.joinToString(" ").take(1_200), "windows" to report.windows.size.toString(),
            "rules" to report.rules.let { "${it.mode.name.lowercase()} windows; ${it.inSampleBars} bars for training and the check, then ${it.testBars} bars of test; at most ${it.changesPerWindow} changes before a test; a change must win in training and in the check" },
            "versions" to EvolutionMemory.versions(report).joinToString("\n").ifEmpty { "V1 only" },
            "refused" to EvolutionMemory.refused(report).joinToString("\n").ifEmpty { "none" },
            "testTrades" to report.windows.sumOf { it.trades.size }.toString(), "compoundedTestReturnPct" to report.compoundedPct.toString(),
            "unchangedStrategyPct" to report.unchangedPct.toString(), "changesByLotPct" to report.byLotPct.toString(),
            "stored" to if (kept > 0) "The answer is in the research memory." else "Not stored: only imported data has a place in the research memory, and the same study is stored once.",
            "slippagePct" to costs.slippagePct.toString(), "commissionPct" to costs.commissionPct.toString(),
            "note" to "What failed in a finished test chose the next changes. They are observations, not proven causes. A decision needs a plan saved in Frozen research.")
    }

    /** Counts the signals of a strategy as up/down contracts. Payout and refund come from the caller. */
    private fun binary(strategy: StrategyDefinition, terms: BinaryTerms): Map<String, String> {
        if (terms.expiryBars * step > DAY_MS) error("A contract may last one day at most. ${terms.expiryBars} bars of ${series.timeframe.label} are longer.")
        val data = researchSeries(5_000)
        val r = BinaryContractStudy.run(strategy, data, terms)
        r.lookAheadViolation?.let { error("Look-ahead detected: $it") }
        return span(data.candles) + countedStrategies(listOf(strategy), data) + mapOf("strategy" to "${strategy.id}@${strategy.version}", "verdict" to r.verdict.name, "meaning" to r.verdict.label,
            "contracts" to r.contracts.size.toString(), "wonShare" to r.wonShare.toString(), "neededShare" to terms.breakEven.toString(), "meanResultPctOfPremium" to r.meanPct.toString(),
            "chanceWithoutAnEdge" to r.pAbove.toString(), "wonShareFirstHalf" to r.firstHalfShare.toString(), "wonShareSecondHalf" to r.secondHalfShare.toString(),
            "ties" to "${r.ties} (counted as lost)", "leftOut" to "${r.withoutPrice} without a price at the entry or the expiry, ${r.whileOpen} while a contract was open",
            "note" to "The payout was given with the request and is no price of a broker. The bars are not the quotes of a binary platform. Simulated only; no binary account can be connected.")
    }
}

/** What an imported dataset and a live feed call volume that the venue executed. */
private val EXCHANGE_VOLUME = setOf(DatasetVolumeSemantics.EXCHANGE.label, com.fot.core.marketdata.VolumeSemantics.CENTRALIZED_EXCHANGE.label)

internal val MarketSeries.hasTradedVolume: Boolean get() = volumeAvailable && !isSynthetic && volumeSemantics in EXCHANGE_VOLUME

/** What a formula can read from the bars of this series. */
internal val MarketSeries.formulaFields: Set<FactorField> get() = FactorPanel.fields(candles, hasTradedVolume)
