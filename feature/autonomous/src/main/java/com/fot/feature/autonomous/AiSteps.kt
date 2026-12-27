package com.fot.feature.autonomous

import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.charts.activity.StepState
import com.fot.core.p23.agent.loop.AgentEvidence
import com.fot.core.p23.agent.loop.AgentMarket
import com.fot.core.p23.agent.loop.AgentRequest
import com.fot.core.p23.agent.loop.AgentRunner
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.agent.loop.RequestState
import com.fot.core.p23.qx.mission.MissionEnding
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchMission

/**
 * The work of Master AI as steps for the chart and for the list of a task. Every step is a request or a call that FOT
 * recorded; what a model only talks about is no step.
 */
internal object AiSteps {
    /** What a call does in plain words. [detail] names the argument that says it more exactly. */
    class Words(val kind: ActivityKind, val text: String, val detail: String = "")

    val tools: Map<String, Words> = mapOf(
        "GetMarketSnapshot" to Words(ActivityKind.READ, "Reads the market now"),
        "GetHistoricalCandles" to Words(ActivityKind.READ, "Reads earlier bars"),
        "CompareTimeframes" to Words(ActivityKind.READ, "Compares bar sizes", "timeframes"),
        "CalculateIndicator" to Words(ActivityKind.READ, "Calculates", "indicator"),
        "CalculateFactor" to Words(ActivityKind.READ, "Calculates", "formula"),
        "InspectVolatility" to Words(ActivityKind.READ, "Measures how much the price moves"),
        "GetMarketStructure" to Words(ActivityKind.LEVELS, "Looks for highs, lows and breaks"),
        "ReadEngines" to Words(ActivityKind.LEVELS, "Reads all 24 engines"),
        "ReadSnrz" to Words(ActivityKind.LEVELS, "Reads the zones and signals of SNRZ"),
        "InspectLiquidity" to Words(ActivityKind.LEVELS, "Looks for liquidity"),
        "ForecastLevel" to Words(ActivityKind.LEVELS, "Reads what the level model says"),
        "ForecastScenarios" to Words(ActivityKind.LEVELS, "Weighs what may come next"),
        "StudyPriceLevels" to Words(ActivityKind.RESEARCH, "Tests support and resistance on the history"),
        "StudyPatterns" to Words(ActivityKind.PATTERNS, "Searches patterns and tests them"),
        "GetOrderBook" to Words(ActivityKind.FLOW, "Reads the order book"),
        "InspectOrderFlow" to Words(ActivityKind.FLOW, "Reads the single trades"),
        "InspectSpread" to Words(ActivityKind.FLOW, "Reads the spread"),
        "InspectPositioning" to Words(ActivityKind.FLOW, "Reads the positions of large traders"),
        "FindFactors" to Words(ActivityKind.KNOWLEDGE, "Looks for a formula", "query"),
        "GetAvailableIndicators" to Words(ActivityKind.KNOWLEDGE, "Looks at the list of indicators"),
        "SearchKnowledge" to Words(ActivityKind.KNOWLEDGE, "Searches the memory", "query"),
        "InspectLearningHistory" to Words(ActivityKind.KNOWLEDGE, "Reads earlier results"),
        "CompareTemplates" to Words(ActivityKind.KNOWLEDGE, "Compares chart templates"),
        "ScanMarkets" to Words(ActivityKind.READ, "Looks in several markets for", "condition"),
        "SearchFormulas" to Words(ActivityKind.RESEARCH, "Searches for new formulas"),
        "StudyFormula" to Words(ActivityKind.RESEARCH, "Tests a formula", "formula"),
        "StudyMoves" to Words(ActivityKind.RESEARCH, "Studies what comes before large moves"),
        "EvaluateHypothesis" to Words(ActivityKind.RESEARCH, "Tests a stored idea"),
        "RunBacktest" to Words(ActivityKind.RESEARCH, "Tests a strategy on the history", "strategyId"),
        "TestRules" to Words(ActivityKind.RESEARCH, "Tests rules on the history", "trigger"),
        "ReadMission" to Words(ActivityKind.KNOWLEDGE, "Reads a research mission"),
        "CompareMissions" to Words(ActivityKind.KNOWLEDGE, "Compares two research missions"),
        "CreateMission" to Words(ActivityKind.SAVE, "Writes down a mission for you", "idea"),
        "SuggestDownload" to Words(ActivityKind.SAVE, "Fills a download for you", "asset"),
        "ListData" to Words(ActivityKind.READ, "Looks at the stored data"),
        "RunWalkForward" to Words(ActivityKind.RESEARCH, "Tests a strategy on bars that it did not see", "strategyId"),
        "RunEvolvingWalkForward" to Words(ActivityKind.RESEARCH, "Changes a strategy after each test and tests it on later bars", "strategyId"),
        "StudyBinaryContract" to Words(ActivityKind.RESEARCH, "Counts a strategy as binary contracts", "strategyId"),
        "RunReplay" to Words(ActivityKind.RESEARCH, "Follows a strategy bar by bar", "strategyId"),
        "SimulateExecution" to Words(ActivityKind.RESEARCH, "Simulates the orders of a strategy", "strategyId"),
        "RunVectorBTResearch" to Words(ActivityKind.RESEARCH, "Runs research on a computer"),
        "InspectRiskPolicy" to Words(ActivityKind.RISK, "Reads the risk limits"),
        "InspectPortfolio" to Words(ActivityKind.RISK, "Reads the risk of the simulated account"),
        "InspectPaperPosition" to Words(ActivityKind.RISK, "Reads the simulated position"),
        "RequestPaperEntry" to Words(ActivityKind.RISK, "Asks the risk rules for a simulated entry"),
        "RequestPaperExit" to Words(ActivityKind.RISK, "Asks to close the simulated position"),
        "RequestPaperCancellation" to Words(ActivityKind.RISK, "Asks to cancel the simulated order"),
        "DrawOnChart" to Words(ActivityKind.DRAW, "Draws", "kind"),
        "RemoveDrawing" to Words(ActivityKind.DRAW, "Removes its drawing"),
        "OpenChart" to Words(ActivityKind.OPEN, "Opens", "market"),
        "ShowOnChart" to Words(ActivityKind.SHOW, "Changes what the chart shows"),
        "UndoChart" to Words(ActivityKind.SHOW, "Takes back its last change of the chart"),
        "SaveFormula" to Words(ActivityKind.SAVE, "Stores a formula", "name"),
        "ProposeTemplateDraft" to Words(ActivityKind.SAVE, "Stores a chart template", "name"),
    )

    fun repeatId(number: Int) = "repeat-$number"
    fun missionId(id: String) = "mission-$id"
    fun questionId(id: Long) = "question-$id"

    /** A tool that has no words here is shown with its name. */
    fun call(tool: String, args: Map<String, String>): Pair<ActivityKind, String> {
        val w = tools[tool] ?: return ActivityKind.THINK to "Uses $tool"
        val more = args[w.detail].orEmpty().replace(Regex("\\s+"), " ").trim()
        return w.kind to when {
            tool == "OpenChart" -> listOf("Opens", more.ifEmpty { "the chart" }, args["barSize"].orEmpty()).filter { it.isNotEmpty() }.joinToString(" ").take(MOST)
            tool == "DrawOnChart" -> "Draws: ${args["label"].orEmpty().ifBlank { more.lowercase().replace('_', ' ') }}".take(MOST)
            more.isEmpty() -> w.text
            // One word needs its object, as in "Calculates rsi".
            ' ' !in w.text -> "${w.text} $more".take(MOST)
            else -> "${w.text}: $more".take(MOST)
        }
    }

    fun step(e: AgentEvidence): ActivityStep = call(e.tool, e.args).let { (kind, text) ->
        ActivityStep(e.id, kind, text, when (e.state) { EvidenceState.STARTED -> StepState.RUNS; EvidenceState.OK -> StepState.DONE; EvidenceState.FAILED, EvidenceState.INTERRUPTED -> StepState.FAILED })
    }

    fun step(r: AgentRequest): ActivityStep = ActivityStep(
        "R${r.number}", ActivityKind.THINK, when (r.purpose) { AgentRunner.NEXT_STEP -> "Thinks about the next step"; AgentRunner.REVIEW -> "Checks its answer again"; else -> r.purpose },
        when (r.state) { RequestState.SENT -> StepState.RUNS; RequestState.ANSWERED -> StepState.DONE; RequestState.UNREADABLE, RequestState.FAILED, RequestState.LOST -> StepState.FAILED },
    )

    /** The requests of a task, each followed by the calls that it asked for. New ones always come at the end. */
    fun of(task: AgentTask): List<ActivityStep> {
        val calls = task.evidence.groupBy { it.request }
        val asked = task.requests.map { it.number }.toSet()
        return task.evidence.filter { it.request !in asked }.map(::step) + task.requests.flatMap { r -> listOf(step(r)) + calls[r.number].orEmpty().map(::step) }
    }

    fun activity(task: AgentTask, shown: AgentMarket?): ChartActivity {
        val (end, words) = when (task.state) {
            AgentTaskState.READY, AgentTaskState.RUNNING -> null to ""
            AgentTaskState.DONE -> ActivityEnd.DONE to "Master AI has an answer"
            AgentTaskState.ASKS -> ActivityEnd.ASKS to "Master AI has a question for you"
            AgentTaskState.PAUSED -> ActivityEnd.STOPPED to "Master AI waits"
            AgentTaskState.STOPPED -> ActivityEnd.STOPPED to "Master AI stopped without an answer"
            AgentTaskState.CANCELLED -> ActivityEnd.STOPPED to "You ended the task"
        }
        return ChartActivity(task.id, of(task), end, onThisChart = shown == null || same(task.market, shown), market = task.market.label, ending = words)
    }

    fun activity(repeat: MasterAiTasks.Repeat, shown: AgentMarket?): ChartActivity {
        val steps = repeat.results.map(::step)
        val failed = steps.count { it.state == StepState.FAILED }
        // The step that runs now has no result yet.
        val next = repeat.of.steps.getOrNull(steps.size)?.takeIf { !repeat.finished }?.let { s -> call(s.tool, s.args).let { (kind, text) -> ActivityStep("E${steps.size + 1}", kind, text, StepState.RUNS) } }
        return ChartActivity(repeatId(repeat.number), steps + listOfNotNull(next), if (repeat.finished) ActivityEnd.DONE else null, onThisChart = shown == null || shown.label == repeat.market, market = repeat.market,
            ending = if (failed == 0) "The stored steps are done" else "$failed of ${steps.size} stored steps failed")
    }

    fun activity(mission: ResearchMission, running: Boolean, shown: AgentMarket?): ChartActivity {
        val done = mission.log.mapIndexed { i, entry -> ActivityStep("M${i + 1}", kind(entry.step), entry.step.label, StepState.DONE) }
        val next = mission.nextStep?.takeIf { running }?.let { ActivityStep("M${done.size + 1}", kind(it), it.label, StepState.RUNS) }
        val (end, words) = when {
            running -> null to ""
            mission.state == MissionState.COMPLETE -> ActivityEnd.DONE to if (mission.ending == MissionEnding.INCONCLUSIVE) "The research is done and leaves the question open" else "The research is complete"
            mission.state == MissionState.NEEDS_ANSWER || mission.state == MissionState.NEEDS_DATA -> ActivityEnd.ASKS to "The research needs you"
            else -> ActivityEnd.STOPPED to "The research waits"
        }
        return ChartActivity(missionId(mission.id), done + listOfNotNull(next), end, onThisChart = mission.data?.datasetId.let { it != null && it == shown?.datasetId },
            market = mission.data?.let { "${it.instrument} ${it.timeframe.label}" }.orEmpty(), ending = words)
    }

    private fun kind(step: MissionStep): ActivityKind = when (step) {
        MissionStep.GOAL, MissionStep.CANDIDATES, MissionStep.CRITIQUE, MissionStep.REPORT -> ActivityKind.THINK
        MissionStep.DATA, MissionStep.QUALITY, MissionStep.BEHAVIOUR -> ActivityKind.READ
        MissionStep.KNOWLEDGE -> ActivityKind.KNOWLEDGE
        MissionStep.STUDY, MissionStep.SEARCH, MissionStep.TEST, MissionStep.REFINE, MissionStep.HOLDOUT -> ActivityKind.RESEARCH
        MissionStep.RESERVE, MissionStep.BASELINE, MissionStep.LEARN -> ActivityKind.SAVE
    }

    /** A feed can have another name after a restart, and the time of a replay moves. The bars stay the same ones. */
    private fun same(a: AgentMarket, b: AgentMarket) = a.symbol == b.symbol && a.timeframe == b.timeframe && a.datasetId == b.datasetId

    private const val MOST = 64
}
