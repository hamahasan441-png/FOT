package com.fot.feature.autonomous

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.designsystem.components.*
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.*
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ResearchDossier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Explicit opt-in development research. No final-holdout or live-order control. */
@Composable
internal fun QxFrozenResearchPanel(controller: AutonomousController, factorTest: QxFactorTest?, onOpenChart: () -> Unit) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var expanded by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var idea by remember { mutableStateOf(QxResearchIdea.ATR_STOP_COMPARISON) }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    var reserved by remember { mutableStateOf("") }
    var tick by rememberSaveable { mutableStateOf("") }
    var spread by rememberSaveable { mutableStateOf("") }
    var slippage by rememberSaveable { mutableStateOf("") }
    var fee by rememberSaveable { mutableStateOf("") }
    var holding by rememberSaveable { mutableStateOf("") }
    var planId by remember { mutableStateOf("") }
    var ids by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var dossier by remember { mutableStateOf<ResearchDossier?>(null) }
    var cancellation by remember { mutableStateOf<OptimizationCancellation?>(null) }
    DisposableEffect(Unit) { onDispose { cancellation?.cancel() } }
    val selected = controller.selectedDataset as? DatasetSource.Catalog
    var model by remember { mutableStateOf(controller.chat.settings.model) }
    var goal by rememberSaveable { mutableStateOf("") }
    var publicCatalog by remember { mutableStateOf<QxPublicCatalogSnapshot?>(null) }
    var catalogFilter by rememberSaveable { mutableStateOf("") }
    var catalogMessage by remember { mutableStateOf("") }
    val catalogClient = remember { QxPublicModelCatalog() }
    var aiDraft by remember(selected) { mutableStateOf<QxAiDraft?>(null) }
    var batchId by remember { mutableStateOf("") }
    var batchIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var batch by remember { mutableStateOf<QxDiscoveryBatch?>(null) }
    var attemptLimit by rememberSaveable { mutableStateOf("3") }
    LaunchedEffect(factorTest) {
        if (factorTest == null || factorTest.draft.datasetId != selected?.datasetId) return@LaunchedEffect
        expanded = true
        aiDraft = factorTest.draft
        from = factorTest.fromMs.toString()
        to = factorTest.toMs.toString()
        reserved = factorTest.reservedFromMs.toString()
        status = "Recipe ready. The compared range is filled in; only later bars can give an independent check."
        ids = withContext(Dispatchers.IO) { controller.qxFrozenPlanIds() }
        batchIds = withContext(Dispatchers.IO) { controller.qxBatchIds() }
    }
    FotPanelSection("QX · Frozen research", trailing = "DEVELOPMENT ONLY") {
        FotButton(if (expanded) "Hide research controls" else "Open research controls", onClick = {
            expanded = !expanded
            if (expanded) scope.launch {
                ids = withContext(Dispatchers.IO) { controller.qxFrozenPlanIds() }
                batchIds = withContext(Dispatchers.IO) { controller.qxBatchIds() }
            }
        }, enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
        if (expanded) {
            FotNotice("Choose a historical catalog dataset in Research & Data. Freeze explicit UTC epoch-millisecond bounds and assumed costs. Saving a plan locks its reserved range against later QX development on this catalog ID. Prior access and other app views are not covered. No profit guarantee.", tone = colors.info)
            FotKeyValueRow("Dataset", selected?.datasetId ?: "No catalog selection", mono = false)
            QxResearchIdea.entries.forEach { option ->
                FotButton((if (aiDraft == null && idea == option) "Selected: " else "") + option.name, onClick = { idea = option; aiDraft = null },
                    enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotNotice("Optional AI discovery sends the instrument, timeframe and your research question to the configured AI gateway; no candles are sent. Drafts are untested.", tone = colors.info)
            FotNotice("Public OpenRouter model metadata only. Refresh sends no credentials, research question or market data. Choose the gateway or review a separate direct request below. The public catalog cannot confirm access or prices for your account.", tone = colors.info)
            FotButton("Refresh public model catalog", onClick = {
                if (!running) {
                    running = true
                    publicCatalog = null
                    catalogMessage = "Fetching public metadata."
                    scope.launch {
                        try {
                            when (val result = withContext(Dispatchers.IO) { catalogClient.fetch() }) {
                                is RemoteCallResult.Success -> {
                                    publicCatalog = result.value
                                    catalogMessage = "Public catalog loaded."
                                }
                                is RemoteCallResult.Failure -> catalogMessage = result.message
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { catalogMessage = "Catalog unavailable." }
                        finally { running = false }
                    }
                }
            }, enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL,
                testTag = "qx_refresh_public_models")
            if (catalogMessage.isNotBlank()) FotNotice(catalogMessage, tone = colors.info)
            publicCatalog?.let { catalog ->
                FotKeyValueRow("Public models", catalog.models.size.toString())
                FotKeyValueRow("Fetched UTC ms", catalog.fetchedAtMs.toString())
                FotTextField(catalogFilter, { catalogFilter = it.take(100) }, "Filter model name or ID", enabled = !running)
                val matches = catalog.models.filter {
                    it.id.contains(catalogFilter, ignoreCase = true) || it.name.contains(catalogFilter, ignoreCase = true)
                }
                FotKeyValueRow("Matching models", "${matches.size} (showing up to 8)", mono = false)
                matches.take(8).forEach { record ->
                    FotKeyValueRow(record.name, record.id, mono = false)
                    FotKeyValueRow("Context tokens", if (record.contextLength > 0) record.contextLength.toString() else "Unknown")
                    FotKeyValueRow("Listed USD/token (input/output)", "${record.promptPricePerToken ?: "Unknown"} / ${record.completionPricePerToken ?: "Unknown"}", mono = false)
                    FotKeyValueRow("Structured output advertised",
                        if ("structured_outputs" in record.supportedParameters) "Yes (metadata only)" else "Not advertised", mono = false)
                    FotButton("Select exact model", onClick = { model = record.id; aiDraft = null },
                        enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
                }
            }
            FotTextField(model, { model = it; aiDraft = null }, "Exact AI model ID", enabled = !running)
            FotTextField(goal, { goal = it; aiDraft = null }, "Research question (8–1000 characters)", enabled = !running)
            key(selected, model, goal) {
                QxDirectResearch(controller, selected, model, goal, running,
                    setRunning = { running = it }, setDraft = { aiDraft = it; status = "" })
            }
            FotButton("Generate via gateway", onClick = {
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
                if (draft.comparedSignals > 0) {
                    FotKeyValueRow("Study candidate", "Chosen from ${draft.comparedSignals} compared signals", mono = false)
                } else {
                    FotKeyValueRow("AI candidate", draft.recipe.family.name)
                    FotKeyValueRow("Model", draft.modelId, mono = false)
                }
                FotKeyValueRow("Parameters", draft.recipe.summary(), mono = false)
                FotNotice(draft.recipe.hypothesis, tone = colors.info)
                FotNotice("Alternative: " + draft.recipe.alternative, tone = colors.warning)
                FotButton("Discard draft", onClick = { aiDraft = null }, enabled = !running,
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotTextField(from, { from = it }, "Development start (UTC ms)", enabled = !running)
            FotTextField(to, { to = it }, "Last development bar open (UTC ms)", enabled = !running)
            FotTextField(reserved, { reserved = it }, "Reserved start (UTC ms)", enabled = !running)
            FotTextField(holding, { holding = it.take(3) }, "Time exit in bars (1–60, empty = 60)", enabled = !running)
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
                    val horizon = holding.toIntOrNull()
                    val invalidHorizon = holding.isNotBlank() && (horizon == null || horizon !in 1..60)
                    if (chosenDraft != null && chosenDraft.datasetId != selection.datasetId) {
                        status = "AI draft belongs to another dataset; discard or regenerate."
                    } else if (invalidHorizon) {
                        status = "Time exit must be 1–60 bars."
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
                                        h, System.currentTimeMillis(), aiDraft = chosenDraft, maxHoldingBars = horizon,
                                        design = com.fot.core.p23.qx.QxResearchBridge.CURRENT_DESIGN))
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
                FotButton("Plan " + id.take(12), onClick = { planId = id; dossier = null }, enabled = !running,
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotTextField(planId, { planId = it; dossier = null }, "Frozen plan ID", enabled = !running)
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
            FotNotice("Gateway-only autonomous batch: reuse the bounds and costs above. Up to 3 AI requests, including rejected or duplicate proposals. Prior recipe parameters and development outcome labels from this and matching earlier batches may be sent to the configured model; no raw candles. COMPLETE means the protocol ended, not that the strategy passed. No final-holdout access or automatic promotion.", tone = colors.info)
            FotTextField(attemptLimit, { attemptLimit = it }, "Maximum AI attempts (1–3)", enabled = !running)
            FotButton("Freeze autonomous batch", onClick = {
                val selection = selected
                val f = from.toLongOrNull()
                val t = to.toLongOrNull()
                val h = reserved.toLongOrNull()
                val ts = tick.toDoubleOrNull()
                val sp = spread.toDoubleOrNull()
                val sl = slippage.toDoubleOrNull()
                val cm = fee.toDoubleOrNull()
                val horizon = holding.toIntOrNull()
                val invalidHorizon = holding.isNotBlank() && (horizon == null || horizon !in 1..60)
                val limit = attemptLimit.toIntOrNull()
                val m = model.trim()
                val q = goal.trim()
                val chosen = idea
                if (invalidHorizon || selection == null || f == null || t == null || h == null || ts == null ||
                    sp == null || sl == null || cm == null || limit == null || limit !in 1..3 ||
                    m.isBlank() || q.length !in 8..600) {
                    status = "Select dataset, bounds, costs, model, research question (8–600 characters) and 1–3 attempts."
                } else if (!running) {
                    running = true
                    batch = null
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                val manifest = checkNotNull(controller.datasetCatalog?.get(selection.datasetId))
                                controller.createQxBatch(QxResearchRequest(selection.copy(fromMs = f, toMs = t),
                                    chosen, manifest.assetClass, ExecutionCosts(tickSize = ts, spreadTicks = sp,
                                        slippagePct = sl, commissionPerTrade = cm), h, System.currentTimeMillis(), maxHoldingBars = horizon,
                                        design = com.fot.core.p23.qx.QxResearchBridge.CURRENT_DESIGN),
                                    m, q, limit)
                            }
                            when (result) {
                                is QxBatchResult.Saved -> { batch = result.batch; batchId = result.batch.id; status = result.note }
                                is QxBatchResult.Blocked -> status = result.reason
                            }
                            batchIds = withContext(Dispatchers.IO) { controller.qxBatchIds() }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "Batch preparation failed." }
                        finally { running = false }
                    }
                }
            }, enabled = !running && selected != null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL,
                testTag = "qx_freeze_batch")
            FotKeyValueRow("Saved discovery batches", batchIds.size.toString())
            batchIds.take(10).forEach { id ->
                FotButton("Batch " + id.take(12), onClick = { batchId = id; batch = null },
                    enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            }
            FotTextField(batchId, { batchId = it; batch = null }, "Batch ID", enabled = !running)
            FotButton("Load batch journal", onClick = {
                val id = batchId
                running = true
                scope.launch {
                    try {
                        when (val result = withContext(Dispatchers.IO) { controller.loadQxBatch(id) }) {
                            is QxBatchResult.Saved -> { batch = result.batch; status = result.note }
                            is QxBatchResult.Blocked -> { batch = null; status = result.reason }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status = "Journal load failed." }
                    finally { running = false }
                }
            }, enabled = !running && batchId.isNotBlank(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            batch?.let { b ->
                FotKeyValueRow("Frozen model", b.model, mono = false)
                FotKeyValueRow("Attempts", "${b.attempts.size} / ${b.maxAttempts}")
                FotKeyValueRow("Batch status", if (b.finished) "FINISHED" else "RESUMABLE")
                b.attempts.forEach { a ->
                    FotKeyValueRow("Attempt ${a.index}", a.state.name)
                    a.draft?.let { FotKeyValueRow("Recipe", it.recipe.family.name + " " + it.recipe.configurationKey().take(12)) }
                    a.dossierId?.let { FotKeyValueRow("Dossier", it) }
                    a.outcomeLabels.forEach { label ->
                        FotKeyValueRow(label.substringBefore('='), label.substringAfter('='), mono = false)
                    }
                    a.planId?.let { frozen ->
                        FotButton("Select plan for verification", onClick = {
                            planId = frozen
                            dossier = null
                            status = "Selected attempt " + a.index + ". Run the frozen plan to verify."
                        }, enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
                    }
                    a.duplicateOfBatchId?.let { FotKeyValueRow("Duplicate of", it.take(12) + " / attempt " + a.duplicateOfAttempt) }
                    if (a.reason.isNotBlank()) FotNotice(a.reason, tone = colors.info)
                }
            }
            FotButton("Run / resume autonomous batch", onClick = {
                val id = batchId
                val token = OptimizationCancellation()
                cancellation = token
                running = true
                status = "Running bounded discovery; journal saved between actions."
                scope.launch {
                    try {
                        when (val result = withContext(Dispatchers.IO) { controller.runQxBatch(id, token) }) {
                            is QxBatchResult.Saved -> { batch = result.batch; status = result.note }
                            is QxBatchResult.Blocked -> { batch = null; status = result.reason }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status = "Batch interrupted; reload journal." }
                    finally { running = false; cancellation = null }
                }
            }, enabled = !running && batch?.id == batchId && batch?.finished == false,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_run_batch")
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
                FotKeyValueRow("Frozen specification", d.specHash.take(16))
                FotNotice(d.summary, tone = colors.info)
                d.verdicts.forEach { verdict ->
                    FotKeyValueRow(verdict.name, verdict.outcome, mono = false)
                    if (verdict.outcome != "PASS" && verdict.reason.isNotBlank())
                        FotNotice(verdict.reason.take(400), tone = colors.warning)
                }
                d.stopReasons.forEach { FotNotice(it, tone = colors.warning) }
                d.downgradeReasons.forEach { FotNotice(it, tone = colors.warning) }
                RunReplaySection(controller, d.specHash, onOpenChart)
                CandidateStep(controller, d.specHash)
                FotNotice("Development evidence only. No final holdout certification or auto-promotion.", tone = colors.info)
            }
        }
    }
}
