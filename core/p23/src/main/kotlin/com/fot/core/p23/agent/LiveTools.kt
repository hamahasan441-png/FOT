package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.live.ResearchRole

/** Says which part of Master AI runs a tool, and on which bars. */
internal object LiveTools {
    /** The longest time that one tool may wait for the eye of the owner. It also stays under a third of the limit of the tool. */
    const val MAX_HOLD_MS = 12_000L

    fun role(tool: String): ResearchRole = when (tool) {
        "GetMarketStructure", "CompareTimeframes", "GetMarketSnapshot", EngineReadTool.NAME, SnrzReadTool.NAME -> ResearchRole.STRUCTURE
        "StudyPriceLevels", "ForecastLevel" -> ResearchRole.LEVELS
        "InspectLiquidity", "InspectSpread", "GetOrderBook", "InspectOrderFlow", "InspectPositioning" -> ResearchRole.LIQUIDITY
        "StudyPatterns", "ScanMarkets" -> ResearchRole.PATTERNS
        "StudyMoves" -> ResearchRole.STRUCTURE
        "CalculateIndicator", "CalculateFactor", "FindFactors", "StudyFormula", "SearchFormulas", "SaveFormula" -> ResearchRole.MATH
        "InspectVolatility", "ForecastScenarios", "SimulateExecution", "InspectRiskPolicy", "InspectPortfolio", "InspectPaperPosition" -> ResearchRole.RISK
        "RunBacktest", MarketReadTools.TEST_RULES, "RunWalkForward", "RunEvolvingWalkForward", "StudyBinaryContract", "RunReplay", "EvaluateHypothesis" -> ResearchRole.VALIDATION
        else -> ResearchRole.MASTER_AI
    }

    /** GetMarketStructure becomes "Get market structure". */
    fun words(tool: String): String = tool.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().replaceFirstChar(Char::uppercase)

    fun <T> shown(call: AgentToolCall, series: MarketSeries?, work: () -> T): T {
        if (ResearchProbe.current() == null) return work()
        return ResearchProbe.role(role(call.toolName)) {
            val run = {
                val last = series?.candles?.lastOrNull()?.openTimeEpochMs
                ResearchProbe.current()!!.emit(ResearchEventKind.STAGE_STARTED, call.toolName, series?.candles?.firstOrNull()?.openTimeEpochMs, last, text = words(call.toolName))
                var how = "failed"
                try { work().also { how = "done" } } finally {
                    ResearchProbe.current()!!.emit(ResearchEventKind.STAGE_COMPLETED, call.toolName, toMs = last, text = "${words(call.toolName)}: $how")
                }
            }
            series?.let { ResearchProbe.market(it.live, run) } ?: run()
        }
    }
}
