package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.evolution.ForwardTest
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.evolution.StrategyNode
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.v4.protocol.ResearchProtocol
import kotlin.math.abs

/** How far a version is, in the words of the owner. */
private fun label(state: PromotionState) = when (state) {
    PromotionState.DRAFT, PromotionState.CANDIDATE, PromotionState.BACKTESTED -> "Being recorded"
    PromotionState.WALK_FORWARD_VALIDATED -> "Passed its tests"
    PromotionState.OUT_OF_SAMPLE_VALIDATED -> "Confirmed once"
    PromotionState.PAPER_FORWARD_TESTED -> "Passed on new bars"
    PromotionState.HUMAN_APPROVAL -> "Approved by you"
    PromotionState.PROMOTED -> "Approved version"
    PromotionState.REJECTED -> "Rejected"
    PromotionState.QUARANTINED -> "Set aside"
}

/** Under a rule that passed every test: the way to an approved version. */
@Composable
internal fun CandidateStep(controller: AutonomousController, planId: String) {
    controller.revision
    if (ResearchProtocol.experiment(controller.experimentStore, planId)?.verdict != "ACCEPTED") return
    val rules = controller.rules
    val version = rules.versions.firstOrNull { it.parametersNew[StrategyEvolution.PLAN] == planId }
    Column(Modifier.fillMaxWidth().testTag("candidate_step"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        if (version != null) {
            FotKeyValueRow("Version ${version.strategyVersion}", label(version.state), mono = false)
            Text("Its next steps are in Strategy Lab.", style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted)
        } else FotButton("Make it a candidate", onClick = { rules.admit(planId) }, enabled = rules.working == null, size = FotButtonSize.SMALL, testTag = "candidate_admit")
        Work(rules, planId, "The rule is tested again to record its trades.")
    }
}

@Composable
private fun Work(rules: RuleVersions, id: String, text: String) {
    val colors = FotTheme.tokens.colors
    if (rules.working == id) {
        FotNotice(text, tone = colors.info)
        FotButton("Stop", onClick = rules::stop, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
    }
    rules.note?.takeIf { it.first == id }?.let { FotNotice(it.second, tone = colors.info, testTag = "rule_note") }
}

/** For every market with a candidate: the approved version, and the candidates that want its place. */
@Composable
internal fun RuleMarketsSection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val rules = controller.rules
    LaunchedEffect(rules) { rules.load() }
    val markets = rules.versions.groupBy { it.strategyId }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Rules by market",
        subtitle = "One version is approved for a market and bar length. A candidate takes its place only when it does better on bars that no research has read, and when you confirm it.") {
        rules.problem?.let { FotNotice(it, tone = FotTheme.tokens.colors.warning, testTag = "rules_problem") }
        if (markets.isEmpty()) FotEmptyState(null, "No candidate yet. A rule that passes every test of a research mission can become one.", compact = true)
        rules.budget?.let { Text(it.text(), Modifier.testTag("error_budget"), style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted) }
        markets.forEach { (market, versions) -> Market(controller, market, versions, runAction) }
    }
}

@Composable
private fun Market(controller: AutonomousController, market: String, versions: List<StrategyVersionRecord>, runAction: (() -> Unit) -> Unit) {
    val tokens = FotTheme.tokens
    val approved = controller.versionStore.activeVersionId(market)
    val ended = versions.filter { it.state == PromotionState.REJECTED || it.state == PromotionState.QUARANTINED || it.archived }
    var old by remember(market) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("rules_$market"), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        Text(market.removePrefix("rule.").uppercase().replace('.', ' '), style = tokens.type.label, color = tokens.colors.textSecondary)
        if (approved == null) Text("No approved version yet. Candidates are compared with a simple trend rule.", style = tokens.type.caption, color = tokens.colors.textMuted)
        (versions - ended.toSet()).sortedByDescending { if (it.versionId == approved) 99 else it.state.order }.forEach { Version(controller, it, it.versionId == approved, runAction) }
        if (ended.isNotEmpty()) QuantActionRow { FotFilterChip("Rejected (${ended.size})", old, { old = !old }, testTag = "rules_rejected") }
        if (old) ended.forEach { Version(controller, it, false, runAction) }
    }
}

@Composable
private fun Version(controller: AutonomousController, v: StrategyVersionRecord, approved: Boolean, runAction: (() -> Unit) -> Unit) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val rules = controller.rules
    var ask by remember(v.versionId) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("rule_version_${v.strategyVersion}"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(v.name.substringAfter(": "), Modifier.weight(1f), style = tokens.type.body, color = colors.textPrimary)
            FotBadge(if (v.state == PromotionState.PROMOTED && !approved) "Earlier version" else label(v.state), stateTone(v.state))
        }
        if (v.state.order in 1..6) FotMeter(v.state.order / 7f)
        v.rejectionOrQuarantineReason?.let { Text(it, style = tokens.type.caption, color = colors.textMuted) }
        rules.tests.lastOrNull { it.versionId == v.versionId }?.let { Forward(it) }
        if (approved) StrategyReviewNotice(controller, v.versionId, runAction)
        Work(rules, v.versionId, "The version is tested on new bars.")
        VersionActions(controller, v, runAction) {
            if (StrategyEvolution.testable(v)) {
                FotButton("Test on new bars", onClick = { rules.test(v.versionId) }, enabled = rules.working == null, size = FotButtonSize.SMALL, testTag = "rule_test_${v.strategyVersion}")
                FotButton("Trade on paper", onClick = { if (controller.paperProblem(v) == null && controller.paperSessionToEnd() != null) ask = true else runAction { controller.paperReset(v) } },
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "rule_paper_${v.strategyVersion}")
            }
        }
        if (ask) {
            FotNotice("This market already has a paper session with trades. Starting a new one deletes it. Record its result to Learning first if you want to keep it.", tone = colors.warning, testTag = "rule_paper_ask")
            QuantActionRow {
                FotButton("End it and start", onClick = { ask = false; runAction { controller.paperReset(v) } }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "rule_paper_yes")
                FotButton("Keep it", onClick = { ask = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            }
        }
    }
}

@Composable
private fun Forward(t: ForwardTest) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val opponent = if (t.opponentId.isEmpty()) "Simple trend rule" else "Approved version"
    Column(Modifier.fillMaxWidth().testTag("forward_test"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Text("${t.outcome.label} on new bars, ${KnowledgePack.day(t.fromMs)} to ${KnowledgePack.day(t.toMs)}, ${t.trades} trades", style = tokens.type.label, color = when (t.outcome) {
            ForwardOutcome.BETTER -> colors.positive
            ForwardOutcome.WORSE -> colors.negative
            ForwardOutcome.UNDECIDED -> colors.textSecondary
        })
        ReturnBars(listOf("Rule" to t.returnPct, opponent to t.opponentPct, "Holding" to t.holdPct))
        val range = "${percent(t.differenceLow)} to ${percent(t.differenceHigh)}"
        Text("Difference to the ${opponent.lowercase()} in a window: ${percent(t.difference)} ($range)", style = tokens.type.caption, color = colors.textSecondary)
        RangeBar(t.difference, t.differenceLow, t.differenceHigh, maxOf(abs(t.differenceLow), abs(t.differenceHigh), 1e-9), "Difference ${percent(t.difference)}, $range")
        Text("Paper engine on the same bars: ${percent(t.paper.returnPct)}, ${t.paper.trades} trades, ${t.paper.refused} refused by the risk limits. Test ${t.look} on these bars" +
            if (t.look > 1) ", so the range is wider than in the first one." else ".", style = tokens.type.caption, color = colors.textMuted)
        t.luck?.let { Text(it, Modifier.testTag("forward_luck"), style = tokens.type.caption, color = colors.textMuted) }
        MarketChangeRows(t.market)
    }
}

// ---- Memory: where the rules come from

/** Every rule of this phone with the rule it came from, what it is made of, and what became of it. */
@Composable
internal fun RuleFamilySection(controller: AutonomousController) {
    val rules = controller.rules
    LaunchedEffect(rules) { rules.load() }
    val all = rules.family.orEmpty()
    val markets = all.map { "${it.symbol} ${it.timeframe.label}" }.distinct()
    var market by remember { mutableStateOf<String?>(null) }
    var factors by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(LIMIT) }
    var open by remember { mutableStateOf<String?>(null) }
    val shown = all.filter { "${it.symbol} ${it.timeframe.label}" == (market ?: markets.lastOrNull()) }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Rules and where they come from",
        subtitle = "Every rule that was tested on this phone, also the ones that failed. A rule stands under the one it was changed from.") {
        rules.problem?.let { FotNotice(it, tone = FotTheme.tokens.colors.warning) }
        if (all.isEmpty()) { FotEmptyState(null, "No rule was tested yet. Start a research mission.", compact = true); return@FotPanelSection }
        QuantActionRow {
            markets.forEach { m -> FotFilterChip(m, m == (market ?: markets.last()), { market = m; limit = LIMIT; open = null }, testTag = "family_market") }
            FotFilterChip("Factors", factors, { factors = !factors }, testTag = "family_factors")
        }
        if (factors) Factors(shown) else {
            Count(shown)
            val tree = tree(shown)
            tree.take(limit).forEach { (depth, node) -> Node(node, depth, shown.firstOrNull { it.planId == node.parentPlanId }, open == node.planId) { open = if (open == node.planId) null else node.planId } }
            if (tree.size > limit) FotButton("Show more (${tree.size - limit})", onClick = { limit += LIMIT }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
        }
    }
}

private const val LIMIT = 20

private fun passed(n: StrategyNode) = n.experiment?.verdict == "ACCEPTED"

/** Each rule after the one it was changed from, with its distance from the first one. */
private fun tree(nodes: List<StrategyNode>): List<Pair<Int, StrategyNode>> {
    val here = nodes.mapTo(HashSet()) { it.planId }
    val children = nodes.groupBy { n -> n.parentPlanId?.takeIf { it in here && it != n.planId } }
    val out = ArrayList<Pair<Int, StrategyNode>>()
    fun add(n: StrategyNode, depth: Int) { out += depth to n; if (depth < 50) children[n.planId].orEmpty().forEach { add(it, depth + 1) } }
    children[null].orEmpty().forEach { add(it, 0) }
    return out
}

/** How many of the rules are left after each step. */
@Composable
private fun Count(nodes: List<StrategyNode>) {
    val steps = listOf(
        "Tested" to nodes.count { it.experiment != null },
        "Passed every test" to nodes.count(::passed),
        "Confirmed on new bars" to nodes.count { it.holdout == HoldoutOutcome.CONFIRMED || (it.version?.state?.order ?: 0) >= PromotionState.OUT_OF_SAMPLE_VALIDATED.order },
        "Approved" to nodes.count { it.version?.state == PromotionState.PROMOTED },
    )
    val most = steps.first().second.coerceAtLeast(1)
    steps.forEach { (name, n) ->
        FotKeyValueRow(name, n.toString())
        FotMeter(n / most.toFloat())
    }
}

@Composable
private fun Node(n: StrategyNode, depth: Int, parent: StrategyNode?, open: Boolean, toggle: () -> Unit) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val indent = tokens.space.space4
    val (word, tone) = when {
        n.version?.state == PromotionState.PROMOTED -> "Approved" to FotTone.BULL
        n.version?.state == PromotionState.REJECTED -> "Failed on new bars" to FotTone.DANGER
        n.holdout == HoldoutOutcome.NOT_CONFIRMED -> "Not confirmed" to FotTone.DANGER
        n.version != null -> label(n.version!!.state) to stateTone(n.version!!.state)
        n.holdout == HoldoutOutcome.CONFIRMED -> "Confirmed" to FotTone.BULL
        passed(n) -> "Passed" to FotTone.INFO
        n.experiment?.verdict == "REJECTED" -> "Rejected" to FotTone.DANGER
        n.experiment != null -> "Undecided" to FotTone.WARNING
        else -> "Not tested" to FotTone.NEUTRAL
    }
    Column(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Show its parts", onClick = toggle).drawBehind {
            // One line for each rule above this one.
            repeat(minOf(depth, MAX_DEPTH)) { i -> ((i + 0.5f) * indent.toPx()).let { x -> drawLine(colors.borderControl, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()) } }
        }.padding(start = indent * minOf(depth, MAX_DEPTH)).padding(vertical = tokens.space.space1).testTag("family_rule"),
        verticalArrangement = Arrangement.spacedBy(tokens.space.space1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(n.recipe.summary(), Modifier.weight(1f), style = tokens.type.body, color = colors.textPrimary)
            FotBadge(word, tone)
        }
        // Which parts the change touched.
        val changed = parent?.let { p -> n.parts.filter { it !in p.parts }.map { it.first }.distinct() }.orEmpty()
        Text(listOfNotNull(KnowledgePack.day(n.createdAtMs), n.origin, changed.takeIf { it.isNotEmpty() }?.joinToString(prefix = "changed: ") { it.lowercase() }).joinToString(" · "), style = tokens.type.caption, color = colors.textMuted)
        if (open) {
            n.parts.forEach { (name, text) -> FotKeyValueRow(name, text, mono = false) }
            n.experiment?.metrics?.let { m ->
                FotKeyValueRow("Trades in the test windows", m["oos.trades"]?.toInt()?.toString() ?: "None")
                m["oos.expectancyR"]?.let { FotKeyValueRow("Mean result of a trade", "%.2f R".format(java.util.Locale.ROOT, it)) }
            }
            Text("Idea: ${n.recipe.hypothesis}", style = tokens.type.caption, color = colors.textSecondary)
            Text("Other explanation: ${n.recipe.alternative}", style = tokens.type.caption, color = colors.textSecondary)
            FotKeyValueRow("Plan", n.planId.take(16))
        }
    }
}

private const val MAX_DEPTH = 6

/** Which formulas the rules use, what they read, and how often a rule with them passed. */
@Composable
private fun Factors(nodes: List<StrategyNode>) {
    val tokens = FotTheme.tokens
    val used = nodes.filter { it.recipe.formula.isNotBlank() }.groupBy { runCatching { it.recipe.expression().text }.getOrDefault(it.recipe.formula) }.entries.sortedByDescending { it.value.size }
    if (used.isEmpty()) FotEmptyState(null, "No rule of this market uses a formula yet.", compact = true)
    used.forEach { (text, of) ->
        Column(Modifier.fillMaxWidth().testTag("family_factor"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
            Text(FactorLibrary.find(of.first().recipe.formula.trim())?.id ?: text, style = tokens.type.body, color = tokens.colors.textPrimary)
            runCatching { of.first().recipe.expression() }.getOrNull()?.let { e ->
                Text("$text · reads ${e.fields.joinToString { it.name.lowercase() }}, ${e.lookback} bars back", style = tokens.type.caption, color = tokens.colors.textMuted)
            }
            val ok = of.count(::passed)
            FotKeyValueRow("Rules that passed", "$ok of ${of.size}")
            FotMeter(ok / of.size.toFloat(), tone = if (ok > 0) FotTone.BULL else FotTone.NEUTRAL)
        }
    }
}
