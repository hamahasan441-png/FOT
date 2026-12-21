package com.fot.feature.autonomous

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.designsystem.components.*
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.*
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ResearchDossier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Explicit opt-in development research. No final-holdout or live-order control. */
@Composable
internal fun QxFrozenResearchPanel(controller: AutonomousController) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var expanded by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var idea by remember { mutableStateOf(QxResearchIdea.ATR_STOP_COMPARISON) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var reserved by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf("") }
    var spread by remember { mutableStateOf("") }
    var slippage by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf("") }
    var planId by remember { mutableStateOf("") }
    var ids by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var dossier by remember { mutableStateOf<ResearchDossier?>(null) }
    var cancellation by remember { mutableStateOf<OptimizationCancellation?>(null) }
    DisposableEffect(Unit) { onDispose { cancellation?.cancel() } }
    val selected = controller.selectedDataset as? DatasetSource.Catalog
    var model by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var aiDraft by remember { mutableStateOf<QxAiDraft?>(null) }
    FotPanelSection("QX · Frozen research", trailing = "DEVELOPMENT ONLY") {
        FotButton(if (expanded) "Hide research controls" else "Open research controls", onClick = {
            expanded = !expanded
            if (expanded) scope.launch { ids = withContext(Dispatchers.IO) { controller.qxFrozenPlanIds() } }
        }, enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
        if (expanded) {
            FotNotice("Choose a historical catalog dataset in Research & Data. Freeze explicit UTC epoch-millisecond bounds and assumed costs. The reserved range is excluded, not certified unseen. No profit guarantee.", tone = colors.info)
            FotKeyValueRow("Dataset", selected?.datasetId ?: "No catalog selection", mono = false)
            QxResearchIdea.entries.forEach { option ->
                FotButton((if (aiDraft == null && idea == option) "Selected: " else "") + option.name, onClick = { idea = option; aiDraft = null },
                    enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotNotice("Optional AI discovery sends the instrument, timeframe and your research question to the configured AI gateway; no candles are sent. Drafts are untested.", tone = colors.info)
            FotTextField(model, { model = it; aiDraft = null }, "Exact AI model ID", enabled = !running)
            FotTextField(goal, { goal = it; aiDraft = null }, "Research question (8–1000 characters)", enabled = !running)
            FotButton("Generate AI strategy draft", onClick = {
                val selection = selected
                if (!running && selection != null) {
                    val m = model.trim()
                    val g = goal.trim()
                    running = true
                    aiDraft = null
                    status = "Requesting an advisory strategy recipe."
                    scope.launch {
                        try {
                            when (val result = withContext(Dispatchers.IO) { controller.proposeQxDraft(selection, m, g) }) {
                                is QxDiscoveryResult.Proposed -> { aiDraft = result.draft; status = "Draft received; freeze before testing." }
                                is QxDiscoveryResult.Blocked -> status = result.reason
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "AI proposal failed; no draft accepted." }
                        finally { running = false }
                    }
                }
            }, enabled = !running && selected != null && model.isNotBlank() && goal.trim().length in 8..1000,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_generate_ai_recipe")
            aiDraft?.let { draft ->
                FotKeyValueRow("AI candidate", draft.recipe.family.name)
                FotKeyValueRow("Model", draft.modelId, mono = false)
                FotKeyValueRow("Parameters", "EMA ${draft.recipe.fastPeriod}/${draft.recipe.slowPeriod}; RSI ${draft.recipe.rsiPeriod}/${draft.recipe.rsiThreshold}; ATR ${draft.recipe.atrMultiple}; target ${draft.recipe.targetR}R", mono = false)
                FotNotice(draft.recipe.hypothesis, tone = colors.info)
                FotNotice("Alternative: " + draft.recipe.alternative, tone = colors.warning)
                FotButton("Discard AI draft", onClick = { aiDraft = null }, enabled = !running,
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotTextField(from, { from = it }, "Development start (UTC ms)", enabled = !running)
            FotTextField(to, { to = it }, "Last development bar open (UTC ms)", enabled = !running)
            FotTextField(reserved, { reserved = it }, "Reserved start (UTC ms)", enabled = !running)
            FotTextField(tick, { tick = it }, "Tick size", enabled = !running)
            FotTextField(spread, { spread = it }, "Spread (ticks)", enabled = !running)
            FotTextField(slippage, { slippage = it }, "Slippage (%)", enabled = !running)
            FotTextField(fee, { fee = it }, "Commission per trade", enabled = !running)
            FotButton("Freeze and save research plan", onClick = {
                val selection = selected
                if (!running && selection != null) {
                    val chosen = idea
                    val chosenDraft = aiDraft
                    val f = from.toLongOrNull()
                    val t = to.toLongOrNull()
                    val h = reserved.toLongOrNull()
                    val ts = tick.toDoubleOrNull()
                    val sp = spread.toDoubleOrNull()
                    val sl = slippage.toDoubleOrNull()
                    val cm = fee.toDoubleOrNull()
                    if (chosenDraft != null && chosenDraft.datasetId != selection.datasetId) {
                        status = "AI draft belongs to another dataset; discard or regenerate."
                    } else if (f == null || t == null || h == null || ts == null || sp == null || sl == null || cm == null) {
                        status = "Enter all bounds and cost assumptions."
                    } else {
                        running = true
                        dossier = null
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    val manifest = checkNotNull(controller.datasetCatalog?.get(selection.datasetId)) { "Catalog dataset unavailable." }
                                    controller.freezeQxPlan(QxResearchRequest(
                                        selection.copy(fromMs = f, toMs = t), chosen, manifest.assetClass,
                                        ExecutionCosts(tickSize = ts, spreadTicks = sp, slippagePct = sl, commissionPerTrade = cm),
                                        h, System.currentTimeMillis(), aiDraft = chosenDraft))
                                }
                                when (result) {
                                    is QxPlanResult.Saved -> { planId = result.plan.specHash; status = "Frozen plan saved." }
                                    is QxPlanResult.Blocked -> status = result.reason
                                    is QxPlanResult.Ready -> status = "Unexpected plan state."
                                }
                                ids = withContext(Dispatchers.IO) { controller.qxFrozenPlanIds() }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { status = e.message ?: "Plan preparation failed." }
                            finally { running = false }
                        }
                    }
                }
            }, enabled = !running && selected != null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL,
                testTag = "qx_freeze_research_plan")
            FotKeyValueRow("Saved plans", ids.size.toString())
            FotNotice("Select a saved plan ID. Existing protocol steps are recomputed and verified on resume; exact-step continuation is not implemented.", tone = colors.info)
            ids.take(10).forEach { id ->
                FotButton("Plan " + id.take(12), onClick = { planId = id }, enabled = !running,
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotTextField(planId, { planId = it }, "Frozen plan ID", enabled = !running)
            FotButton(if (running) "Working..." else "Run / verify and resume", onClick = {
                if (!running && planId.isNotBlank()) {
                    val id = planId
                    running = true
                    status = "Running frozen development protocol."
                    dossier = null
                    val token = OptimizationCancellation()
                    cancellation = token
                    scope.launch {
                        try {
                            dossier = withContext(Dispatchers.Default) { controller.runQxFrozenPlan(id, ProtocolRunOptions(cancellation = token)) }
                            status = "Protocol returned: " + dossier?.status?.name
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { status = e.message ?: "Protocol failed." }
                        finally { running = false; cancellation = null }
                    }
                }
            }, enabled = !running && planId.isNotBlank(), loading = running,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.fillMaxWidth(),
                testTag = "qx_run_frozen_plan")
            if (cancellation != null) FotButton("Request pause at next step boundary", onClick = {
                cancellation?.cancel()
                status = "Pause requested; current step may still be running."
            }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_pause_research")
            if (status.isNotBlank()) FotNotice(status, tone = colors.info)
            dossier?.let { d ->
                FotKeyValueRow("Run", d.runId)
                FotKeyValueRow("Status", d.status.name)
                FotKeyValueRow("Recorded steps", d.steps.size.toString() + " / 15")
                d.steps.forEach { step -> FotKeyValueRow("${step.step}. ${step.name}", step.status.name, mono = false) }
                d.stopReasons.forEach { FotNotice(it, tone = colors.warning) }
                FotNotice("Development evidence only. No final holdout certification or auto-promotion.", tone = colors.info)
            }
        }
    }
}
