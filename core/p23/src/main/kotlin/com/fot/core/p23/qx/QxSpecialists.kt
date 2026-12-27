package com.fot.core.p23.qx

import com.fot.core.p23.qx.mission.MissionTopic

/** What stands behind a role today. */
enum class SpecialistState(val label: String) {
    WORKING("Works"),
    NONE("No engine yet"),
}

/**
 * The code that does the work of one role. [engines] are full class names, [tools] are names of the typed tools.
 * [limit] says what is missing, or is empty.
 */
class SpecialistWork(val roleId: String, val state: SpecialistState, val engines: List<String>, val tools: List<String> = emptyList(), val limit: String = "")

/** A capability of the instruction for FOT and the roles that carry it. No capability has a role of its own. */
class Capability(val name: String, val roles: List<String>)

/**
 * Which engines and tools the 67 roles use. A role is no process that runs: Master AI and the missions call
 * the engines of the roles that a task needs. [QxBrainSpec.wiring] is something else; it says which roles
 * take part in the analysis of the visible chart. `QxSpecialistsTest` checks every name in this list.
 */
object QxSpecialists {
    private const val CORE = "com.fot.core."
    private const val AUTO = CORE + "autonomous."
    private const val P23 = CORE + "p23."
    private const val QX = P23 + "qx."
    private const val EXEC = AUTO + "execution."
    private const val STATS = AUTO + "stats."
    private const val LEVEL = P23 + "quant.level.LevelStudy"
    private const val STRUCTURE = AUTO + "observer.StructureAnalyzer"
    private const val TIMING = P23 + "quant.factor.TimingStudy"
    private const val SEARCH = P23 + "quant.factor.FormulaSearch"
    private const val MISSION = QX + "mission.MissionRunner"
    private const val PROTOCOL = P23 + "v4.protocol.ResearchProtocol"
    private const val RISK = AUTO + "ai.RiskEngine"
    private const val EVIDENCE = QX + "QxMarketEvidence"
    private const val TAPE = P23 + "marketdata.live.TradeTape"
    private const val LIVE_TRADES = "Live crypto markets only."
    private val FLOW = listOf("InspectOrderFlow")

    private fun works(id: String, vararg engines: String, tools: List<String> = emptyList(), limit: String = "") = SpecialistWork(id, SpecialistState.WORKING, engines.toList(), tools, limit)
    private fun none(id: String, limit: String) = SpecialistWork(id, SpecialistState.NONE, emptyList(), limit = limit)

    val all: List<SpecialistWork> = listOf(
        works("B00", QX + "QxMasterCoordinator", QX + "chat.ChatRouter", P23 + "agent.loop.AgentRunner", MISSION),
        works("B01", QX + "QxAnalysisEngine", tools = listOf("ReadEngines", "GetMarketSnapshot", "GetHistoricalCandles")),
        works("B02", STRUCTURE, tools = listOf("GetMarketStructure")),
        works("B03", CORE + "indicators.SwingLevels", LEVEL, tools = listOf("StudyPriceLevels", "ForecastLevel", "ReadSnrz")),
        works("B04", EVIDENCE),
        works("B05", EVIDENCE, AUTO + "observer.MarketObserver", tools = listOf("InspectLiquidity")),
        works("B06", AUTO + "observer.TimeframeAggregator", tools = listOf("CompareTimeframes")),
        works("B07", AUTO + "regime.AdxEmaRegimeModel", AUTO + "regime.RegimeTransitions", tools = listOf("InspectVolatility")),
        works("B08", QX + "QxReturnEvidence", tools = listOf("InspectVolatility")),
        works("B09", EVIDENCE, P23 + "marketdata.MarketSessions"),
        none("B10", "Needs a news source."),
        works("B11", P23 + "marketdata.positions.CftcPositions", tools = listOf("InspectPositioning"), limit = "Futures positions only, no news and no survey. They gave no signal in the test."),
        works("B12", P23 + "quant.factor.CrossSectionalStudy", limit = "Compares markets with each other. It measures no lead of one market over another."),
        works("B13", P23 + "quant.FootprintEngine", TAPE, tools = FLOW, limit = LIVE_TRADES),
        works("B14", P23 + "quant.OrderFlowAnalytics", TAPE, tools = FLOW, limit = "$LIVE_TRADES The price followed strong delta no more often than chance."),
        works("B15", P23 + "quant.BigTradeEngine", TAPE, tools = FLOW, limit = "$LIVE_TRADES The price followed big trades no more often than chance."),
        works("B16", P23 + "quant.VolumeProfileEngine", TAPE, tools = FLOW, limit = "Exact for the loaded trades of a live crypto market, estimated from candles everywhere else."),
        works("B17", CORE + "indicators.VolumeProfileCalculator", tools = listOf("CalculateIndicator"), limit = "Estimated from bars, not from single trades."),
        works("B18", P23 + "quant.DomAnalyticsEngine", P23 + "quant.LiquidityHeatmapEngine", TAPE, tools = listOf("GetOrderBook"), limit = "Live crypto markets only. It looks at the best 100 prices every few seconds and does not see each single order."),
        works("B19", P23 + "quant.OrderFlowAnalytics", TAPE, tools = FLOW, limit = "$LIVE_TRADES The price turned after absorption no more often than chance. A hidden order cannot be proved."),
        works("B20", P23 + "quant.OrderFlowAnalytics", limit = "On real candles the price turned after such bars no more often than chance. It describes a bar and gives no signal."),
        works("B21", P23 + "quant.FootprintEngine", TAPE, tools = FLOW, limit = "$LIVE_TRADES The price followed stacked imbalances no more often than chance."),
        works("B22", P23 + "quant.DomAnalyticsEngine", P23 + "quant.TimeSalesFeed", TAPE, tools = listOf("InspectSpread", "InspectOrderFlow"), limit = "$LIVE_TRADES It cannot tell a cancelled order from a traded one."),
        works("B23", TIMING, STATS + "BlockBootstrap", EXEC + "MatchedReturns", tools = listOf("StudyFormula")),
        works("B24", STATS + "BlockBootstrap", QX + "evolution.ForwardVerdict", P23 + "quant.scenario.ScenarioModel", tools = listOf("ForecastScenarios"), limit = "Ranges come from resampling. There is no full Bayesian model."),
        works("B25", TIMING, tools = listOf("StudyFormula"), limit = "Holds four simpler causes equal. A correlation in the past is no proof of a cause."),
        works("B26", EXEC + "RuleParts", EXEC + "RandomEntryTest"),
        works("B27", QX + "evolution.LevelModels", tools = listOf("ForecastLevel"), limit = "Predicts visited levels only."),
        works("B28", LEVEL, EXEC + "RuleParts", tools = listOf("StudyPriceLevels")),
        works("B29", QX + "QxReturnEvidence", P23 + "quant.MarketChanges", P23 + "quant.pattern.PatternStudy", P23 + "quant.pattern.KnownPatternStudy", P23 + "quant.moves.MoveStudy", tools = listOf("StudyPatterns", "StudyMoves"), limit = "No pattern with a name told the next move in 13 real markets together. It names a change only at the bar that first showed it."),
        works("B30", SEARCH, tools = listOf("SearchFormulas")),
        works("B31", QX + "mission.ResearchRecord", limit = "Chooses the order of the tests, not single bars."),
        works("B32", QX + "QxAiDiscovery", LEVEL, SEARCH, tools = listOf("EvaluateHypothesis")),
        works("B33", QX + "QxAiDiscovery", QX + "QxRecipeCompiler"),
        works("B34", SEARCH, CORE + "indicators.factor.FactorExpression", tools = listOf("SearchFormulas", "FindFactors", "CalculateFactor")),
        works("B35", AUTO + "template.TemplateIntelligenceEngine", tools = listOf("CompareTemplates", "ProposeTemplateDraft")),
        works("B36", EXEC + "WalkForwardOptimizer", tools = listOf("RunWalkForward")),
        works("B37", QX + "evolution.StrategyEvolution", CORE + "p23.omega.dna.DnaSearch", AUTO + "research.EvolvingWalkForward", MISSION, tools = listOf("TestRules", "RunEvolvingWalkForward", "CreateMission")),
        works("B38", QX + "QxLevelResearch", SEARCH, limit = "Joins a level rule with a filter, and formulas with each other."),
        works("B39", QX + "mission.EarlierResearch"),
        works("B40", MISSION, QX + "QxDiscoveryLoop"),
        works("B41", MISSION),
        works("B42", EXEC + "BacktestLabEngine", tools = listOf("RunBacktest", "TestRules", "RunReplay")),
        works("B43", EXEC + "WalkForwardOptimizer", STATS + "PurgeEmbargo", tools = listOf("RunWalkForward")),
        works("B44", STATS + "PurgedSplits"),
        works("B45", STATS + "DeflatedSharpe", STATS + "Cscv", STATS + "TrialRegistry"),
        works("B46", EXEC + "MonteCarloEngine", STATS + "CostStress"),
        works("B47", AUTO + "ai.AdversarialCriticEngine", PROTOCOL),
        works("B48", QX + "mission.SeenData", QX + "QxFrozenPlanStore"),
        works("B49", LEVEL, P23 + "v4.CalibrationGate", P23 + "quant.scenario.ForecastLedger", tools = listOf("StudyPriceLevels", "ForecastScenarios")),
        works("B50", AUTO + "research.ImmutableExperimentStore", QX + "QxResearchBridge"),
        works("B51", RISK, tools = listOf("InspectRiskPolicy")),
        works("B52", EXEC + "SharedExecutionEngine", AUTO + "event.EventEngine", tools = listOf("SimulateExecution"), limit = "Simulates fills from bars, and from single trades in research. Market impact is not modelled."),
        works("B53", STATS + "CostStress", EXEC + "ExecutionCosts"),
        works("B54", RISK, EXEC + "MonteCarloEngine", tools = listOf("InspectRiskPolicy")),
        works("B55", P23 + "risk.PortfolioRisk", tools = listOf("InspectPortfolio"), limit = "Live markets only. It describes the common risk and limits nothing."),
        works("B56", RISK, tools = listOf("InspectRiskPolicy")),
        works("B57", CORE + "p23.omega.dna.StrategyDna", CORE + "strategy.dsl.RuleText", AUTO + "evolution.StrategyVersionStore"),
        works("B58", P23 + "agent.knowledge.KnowledgeLedger", tools = listOf("SearchKnowledge")),
        works("B59", P23 + "quant.MarketChanges", P23 + "quant.pattern.PatternStudy", P23 + "quant.pattern.KnownPatternStudy", P23 + "agent.ResearchMemoryStore", tools = listOf("SearchKnowledge", "StudyPatterns")),
        works("B60", AUTO + "research.ImmutableExperimentStore", P23 + "agent.ResearchMemoryStore", tools = listOf("InspectLearningHistory", "SearchKnowledge", "ReadMission", "CompareMissions")),
        works("B61", AUTO + "evolution.DegradationMonitor", QX + "evolution.LevelModels"),
        works("B62", P23 + "marketdata.MarketDataRouter", P23 + "ai.ProviderHealthMonitor"),
        works("B63", QX + "QxPublicModelCatalog", P23 + "ai.ModelRouter"),
        works("B64", P23 + "marketdata.DataQualityValidator", tools = listOf("ListData", "GetHistoricalCandles")),
        works("B65", QX + "mission.MissionStore", QX + "QxBudgetLedger"),
        works("B66", QX + "mission.ResearchRecord"),
    )

    private val byRole = all.associateBy { it.roleId }
    fun of(roleId: String): SpecialistWork = byRole.getValue(roleId)

    val capabilities: List<Capability> = listOf(
        Capability("Algorithm DNA", listOf("B57", "B63")), Capability("Factor DNA", listOf("B34", "B57")), Capability("Strategy DNA", listOf("B57")),
        Capability("Algorithm Fusion", listOf("B30", "B38")), Capability("Algorithm Evolution", listOf("B37", "B61")), Capability("Mathematical Reasoning", listOf("B23", "B30")),
        Capability("Symbolic Discovery", listOf("B30")), Capability("Feature Discovery", listOf("B34", "B28")), Capability("Predictive Intelligence", listOf("B27")),
        Capability("Causal Hypothesis Research", listOf("B25")), Capability("Counterfactual Analysis", listOf("B26")), Capability("Market World Modeling", listOf("B07", "B08", "B59")),
        Capability("Meta-Learning", listOf("B66", "B31")), Capability("Transfer Learning", listOf("B39")), Capability("Continual Learning", listOf("B27", "B61")),
        Capability("Adaptive Intelligence", listOf("B61", "B29")), Capability("Regime Intelligence", listOf("B07")), Capability("Adversarial Research", listOf("B47")),
        Capability("Uncertainty Intelligence", listOf("B24", "B49")), Capability("Evidence Arbitration", listOf("B00", "B58")), Capability("Self-Criticism", listOf("B47", "B45")),
        Capability("Research Planning", listOf("B40", "B41")), Capability("Negative Knowledge", listOf("B58")), Capability("Scientific Discovery", listOf("B41", "B32", "B50")),
    )

    /** The roles that a mission about [topics] uses, and no others. */
    fun forMission(topics: Collection<MissionTopic>, aiProposals: Boolean): List<String> = buildSet {
        addAll(listOf("B00", "B07", "B40", "B41", "B58", "B60", "B64", "B65"))
        for (t in topics) addAll(when (t) {
            MissionTopic.LEVELS -> listOf("B03", "B27", "B28", "B49")
            MissionTopic.FACTORS -> listOf("B12", "B25", "B30", "B34")
            MissionTopic.TREND, MissionTopic.REVERSION -> listOf("B33")
            MissionTopic.PATTERNS -> listOf("B29", "B59")
            MissionTopic.STRATEGIES -> listOf("B33", "B37", "B57")
            MissionTopic.MOVES -> listOf("B08", "B09", "B23", "B29")
        })
        if (aiProposals) addAll(listOf("B32", "B33"))
        addAll(listOf("B26", "B31", "B39", "B42", "B43", "B44", "B45", "B46", "B47", "B48", "B50", "B52", "B53"))
    }.sorted()
}
