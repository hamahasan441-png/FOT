package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotPanelSection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.marketdata.RoutedResult

private fun p23StatusTone(status: IntegrationStatus): FotTone = when (status) {
    IntegrationStatus.CONNECTED, IntegrationStatus.VERIFIED -> FotTone.BULL
    IntegrationStatus.CONFIGURED, IntegrationStatus.IMPLEMENTED -> FotTone.INFO
    IntegrationStatus.NOT_CONFIGURED, IntegrationStatus.NOT_TESTED -> FotTone.WARNING
    IntegrationStatus.UNAVAILABLE, IntegrationStatus.BLOCKED -> FotTone.DANGER
    IntegrationStatus.ACCEPTED_LIMITATION -> FotTone.NEUTRAL
}

/**
 * Research & Data destination (P2.3). Shows provider/data-quality status, gateway configuration
 * (gateway URL persisted; optional gateway token in memory only; OpenRouter key server-side only),
 * budget usage, AI model capability status, agent activity, Research Run Cards, research memory,
 * hypothesis queue and Master Trader reports. All external providers are shown honestly using
 * their status labels; no real-money or broker path exists in this UI.
 */
@Composable
internal fun ResearchDataDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val facade = controller.p23Facade
    val dataset = runCatching { facade.validateSeries(controller.activeSeries()) }.getOrNull()
    var gatewayUrl by remember { mutableStateOf(facade.config.gatewayBaseUrl) }
    var gatewayToken by remember { mutableStateOf("") }
    val budget = facade.budgetUsage()
    val models = facade.modelCapabilitiesSnapshot()
    val warnings = controller.loadWarnings()
    val report = controller.latestMasterReport

    Column(
        modifier = Modifier.fillMaxWidth().testTag("p23_research_data"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FotNoticeStrip(
            text = "P2.3 integration status is evidence-based. External AI and external market-data providers stay NOT CONFIGURED, NOT TESTED or BLOCKED until real configuration and connection evidence exist. Simulated research and paper trading only; no real-money execution.",
            tone = FotTone.INFO,
            modifier = Modifier.testTag("p23_honesty_strip"),
        )

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Integration status",
            subtitle = "Distinct states: IMPLEMENTED, CONFIGURED, CONNECTED, VERIFIED, UNAVAILABLE, NOT CONFIGURED, NOT TESTED, BLOCKED. A configuration value alone never marks a provider CONNECTED.",) {
            facade.statuses().forEach { evidence ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("p23_status_${evidence.component}")) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FotBadge(text = evidence.status.label, tone = p23StatusTone(evidence.status))
                        Text(evidence.component, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    }
                    Text(evidence.detail, color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                    evidence.evidenceRef?.let { ref ->
                        Text("Evidence: $ref${if (evidence.liveEvidence) " (live evidence)" else " (no live evidence)"}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    }
                }
            }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Market data sources and quality",
            subtitle = "One canonical data model; providers are never merged or switched silently. Synthetic demo fixture is not market data.",) {
            if (dataset != null) {
                FotKeyValueRow("Active chart series", "${dataset.symbol} · ${dataset.timeframe.label} · ${dataset.candles.size} bars")
                FotKeyValueRow("Provider / feed", "${dataset.providerId} / ${dataset.feedId}")
                FotKeyValueRow("Data quality", dataset.quality.label)
                FotKeyValueRow("Synthetic", dataset.isSynthetic.toString())
                FotKeyValueRow("Provenance", "${dataset.provenance.sourceRef} · ${dataset.provenance.licenseLabel}")
                if (dataset.qualityReport.issues.isNotEmpty()) {
                    FotBulletList(dataset.qualityReport.issues.take(5), color = colors.warning)
                }
            } else {
                FotEmptyState(null, "No active chart series available.", compact = true)
            }
            QuantActionRow {
                QuantActionButton("Use synthetic demo", "p23_select_synthetic", runAction) {
                    controller.selectP23DataSource(controller.activeSeries().symbol, controller.activeSeries().timeframe, "synthetic-demo-fixture")
                }
                QuantActionButton("Request Dukascopy data", "p23_select_dukascopy", runAction) {
                    controller.selectP23DataSource(controller.activeSeries().symbol, controller.activeSeries().timeframe, "dukascopy")
                }
                QuantActionButton("Request Bitfinex data", "p23_select_bitfinex", runAction) {
                    val series = controller.activeSeries()
                    val crypto = if (com.fot.core.model.InstrumentClassifier.classify(series.symbol) == com.fot.core.model.AssetClass.CRYPTO) series.symbol else "BTCUSD"
                    controller.selectP23DataSource(crypto, series.timeframe, "bitfinex")
                }
                QuantActionButton("Compare providers", "p23_compare_providers", runAction) {
                    controller.compareP23Providers("EURUSD", controller.activeSeries().timeframe, listOf("synthetic-demo-fixture", "dukascopy", "bitfinex"))
                }
            }
            val providers = facade.providerHealthSnapshot()
            providers.forEach { p ->
                Text(
                    "• ${p.providerId}: ${p.status.label} — ${p.detail.take(180)}",
                    color = if (p.status == IntegrationStatus.CONNECTED) colors.positive else colors.textSecondary,
                    style = FotTheme.tokens.type.caption,
                )
            }
        }

        LiveDataSection(controller)
        ArchiveDownloadSection(controller)
        DatasetImportSection(controller, runAction)

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "OpenRouter AI gateway",
            subtitle = "OpenRouter key stays server-side in the gateway environment and is never sent to the app. The app stores only the gateway URL; an optional gateway token is held in memory only and is never persisted.",) {
            FotKeyValueRow("Gateway status", facade.statusLabel("ai.gateway"))
            FotKeyValueRow("OpenRouter status", facade.statusLabel("ai.openrouter"))
            FotKeyValueRow("Gateway URL", facade.config.gatewayBaseUrl.ifBlank { "NOT CONFIGURED" })
            FotKeyValueRow("Gateway token in memory", if (facade.gatewayTokenHeldInMemory) "HELD IN MEMORY (not persisted)" else "none")
            FotTextField(
                value = gatewayUrl,
                onValueChange = { gatewayUrl = it },
                label = "Gateway base URL (HTTPS required; loopback HTTP only for local tests)",
                placeholder = "Gateway base URL (HTTPS for remote hosts)",
                supportingText = "Only the URL is persisted. Never paste a provider key in the gateway fields. For direct research use QX Settings.",
                testTag = "p23_gateway_url_input",
            )
            FotTextField(
                value = gatewayToken,
                onValueChange = { gatewayToken = it },
                label = "Optional gateway bearer token (memory only, cleared on save/restart)",
                supportingText = "Sent only to the configured FOT gateway; never written to disk or logs.",
                testTag = "p23_gateway_token_input",
            )
            QuantActionRow {
                QuantActionButton("Save gateway", "p23_configure_gateway", runAction, FotButtonVariant.PRIMARY) {
                    val problem = controller.configureP23Gateway(gatewayUrl, gatewayToken)
                    if (problem == null) gatewayToken = ""
                }
                QuantActionButton("Clear gateway", "p23_clear_gateway", runAction) {
                    gatewayUrl = ""
                    gatewayToken = ""
                    controller.configureP23Gateway("", null)
                }
                QuantActionButton("Refresh gateway health", "p23_refresh_health", runAction) { controller.refreshP23GatewayHealth() }
                QuantActionButton("Refresh model registry", "p23_refresh_models", runAction) { controller.refreshP23Models() }
            }
            FotKeyValueRow("Budget requests", "${budget.requestsInWindow}/${budget.maxRequests} in window (remaining ${budget.remainingRequests})")
            FotKeyValueRow("Budget cost", "\$${"%.6f".format(budget.costUsdInWindow)} / \$${"%.6f".format(budget.maxCostUsd)} (remaining \$${"%.6f".format(budget.remainingCostUsd)})")
            FotKeyValueRow("Recorded token cost", "\$${"%.6f".format(facade.tokenCostMonitor.totalCostUsd())} across ${facade.tokenCostMonitor.entries().size} request(s)")
            FotKeyValueRow("Audit entries", facade.aiAuditSink.entries().size.toString())
            if (models.isEmpty()) {
                FotEmptyState(null, "Model capability registry is empty (NOT CONFIGURED). No model IDs are hardcoded; discovery happens dynamically through the gateway.", compact = true)
            } else {
                Text("Discovered models (${models.size})", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                models.take(8).forEach { m ->
                    val tools = if (m.supportsTools) "tools" else "no-tools"
                    val structured = if (m.supportsStructuredOutputs) "structured" else "no-structured"
                    val deny = if (m.endpointSupportsDataCollectionDeny == true) "deny verified" else "deny unverified"
                    val zdr = if (m.endpointSupportsZdr == true) "zdr verified" else "zdr unverified"
                    val price = if (m.promptPricePerToken != null) "\$${"%.8f".format(m.promptPricePerToken)}/token prompt" else "price unknown"
                    Text("• ${m.modelId} · $tools · $structured · $deny · $zdr · $price", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                }
            }
            facade.latestGatewayHealth?.let { h ->
                Text("Last gateway health: ${h.gateway} · OpenRouter=${h.openRouterStatus} · models=${h.modelsCached} · ${h.detail.take(180)}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
            facade.gatewayLastError?.let { err -> Text("Gateway error: ${err.take(180)}", color = colors.negative, style = FotTheme.tokens.type.caption) }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Paper trading enablement",
            subtitle = "User retains control. Disabling only blocks new simulated paper requests; the deterministic Risk Engine veto always applies and no real order exists.",) {
            FotKeyValueRow("Simulated paper requests", if (facade.config.paperTradingEnabled) "ENABLED (simulated only)" else "DISABLED by user")
            QuantActionRow {
                QuantActionButton("Enable simulated paper", "p23_paper_enable", runAction) { controller.setP23PaperTradingEnabled(true) }
                QuantActionButton("Disable simulated paper", "p23_paper_disable", runAction) { controller.setP23PaperTradingEnabled(false) }
            }
            facade.toolBackend.paperPositionSummary().let { Text(it, color = colors.textSecondary, style = FotTheme.tokens.type.caption) }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Autonomous Master Trader",
            subtitle = "Observe → validate data → structure/regime → typed tools → hypotheses → experiment → independent critic → separate confidences → deterministic Risk Engine → simulated decision → Run Card → research memory.",) {
            QuantActionRow {
                QuantActionButton("Run Master Trader cycle", "p23_run_master_cycle", runAction, FotButtonVariant.PRIMARY) { controller.runMasterCycle() }
            }
            if (report == null) {
                FotEmptyState(null, "No Master Trader cycle has run in this session yet.", compact = true)
            } else {
                FotKeyValueRow("Cycle / status", "${report.cycleId} · ${report.status}")
                FotKeyValueRow("Simulated decision", report.action.name)
                FotKeyValueRow("Reason", report.actionReason)
                FotKeyValueRow("Regime / data quality", "${report.regime} · ${report.dataQuality.label}")
                FotKeyValueRow("Hypothesis", report.hypothesisId ?: "none")
                FotKeyValueRow("Research question", report.researchQuestion)
                FotKeyValueRow("Experiment verdict", report.experimentVerdict ?: "not run")
                FotKeyValueRow("Critic verdict", report.criticVerdict ?: "not run")
                Text("Critic: ${report.criticSummary.take(280)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                FotKeyValueRow("Risk Engine state", report.risk.state.name)
                if (report.risk.reasons.isNotEmpty()) FotBulletList(report.risk.reasons.take(5), color = if (report.risk.state.name == "PASS") colors.textSecondary else colors.negative)
                Text("Confidence dimensions (kept separate, never merged)", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                FotKeyValueRow("Model confidence", report.confidence.modelConfidence?.toString() ?: "NOT CONFIGURED / none")
                FotKeyValueRow("Model confidence note", report.confidence.modelConfidenceNote)
                FotKeyValueRow("Pattern detection confidence", report.confidence.patternDetectionConfidence?.let { "%.3f".format(it) } ?: "not available")
                FotKeyValueRow("Setup quality", report.confidence.setupQuality?.let { "%.3f".format(it) } ?: "not available")
                FotKeyValueRow("Estimated probability", report.confidence.estimatedProbability?.let { "%.3f".format(it) } ?: "not calibrated / none")
                FotKeyValueRow("Data quality score", report.confidence.dataQuality?.let { "%.2f".format(it) } ?: "unavailable")
                FotKeyValueRow("Risk status", report.confidence.riskStatus.name)
                FotKeyValueRow("Combined score", report.confidence.combinedScore?.toString() ?: "intentionally not produced")
                if (report.confidence.uncertaintyNotes.isNotEmpty()) FotBulletList(report.confidence.uncertaintyNotes.take(4), color = colors.warning)
                if (report.toolsInvoked.isNotEmpty()) {
                    val toolsLine = report.toolsInvoked.joinToString(", ")
                    Text("Tools: $toolsLine", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
                FotKeyValueRow("Memory outcome", report.memoryOutcome)
                if (report.newHypothesisSuggestions.isNotEmpty()) {
                    Text("Next research questions", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    FotBulletList(report.newHypothesisSuggestions.take(3))
                }
                if (report.warnings.isNotEmpty()) FotBulletList(report.warnings.take(5), color = colors.warning)
                val card = report.runCard
                FotKeyValueRow("Run card", "${card.runId} · ${card.status} · hash ${card.cardHash.take(12)} · verified=${RunCardBuilder.verify(card)}")
                FotKeyValueRow("Run card model identity", card.modelIdentity)
                FotKeyValueRow("Run card synthetic research", card.syntheticResearchOnly.toString())
            }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Research Run Cards",
            subtitle = "Immutable, hash-verified records of every research execution (dataset fingerprint, versions, costs, metrics, reproducibility).",) {
            val cards = facade.runCards()
            if (cards.isEmpty()) FotEmptyState(null, "No stored Run Cards yet.", compact = true)
            // V5 N04: a card opened from the command palette is listed first and marked.
            val focused = controller.focusedRunCardId?.let { id -> cards.firstOrNull { it.runId == id } }
            if (focused != null) Text("Opened from the command palette", color = colors.accent, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("run_card_focused"))
            (listOfNotNull(focused) + cards.takeLast(5).reversed().filter { it.runId != focused?.runId }).forEach { c ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("${c.runId} · ${c.status} · ${c.instrument} ${c.timeframe}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    Text("Strategy ${c.strategyVersion} · dataset ${c.datasetFingerprint.take(12)} · data ${c.dataSourceIdentity}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                    Text("Engine ${c.engineVersion} · model ${c.modelIdentity} · synthetic research only=${c.syntheticResearchOnly}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                    Text("Reproducibility: ${c.reproducibilityInfo.take(180)} · hash verified=${RunCardBuilder.verify(c)}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
            }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Research memory",
            subtitle = "Verified findings require a stored completed Run Card and evidence references. Rejected hypotheses, inconclusive experiments and untested assumptions stay distinct.",) {
            val counts = facade.memoryCounts()
            counts.forEach { (category, count) -> FotKeyValueRow(category.label, count.toString()) }
            val entries = facade.researchMemory()
            if (entries.isEmpty()) FotEmptyState(null, "No research memory recorded yet.", compact = true)
            entries.takeLast(5).reversed().forEach { e ->
                Text("• [${e.category.label}] ${e.statement.take(180)} (run ${e.runId}; evidence=${e.evidenceRefs.size})", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Hypothesis queue",
            subtitle = "Pre-registered questions from the existing Hypothesis Engine. VectorBT results are not trusted promotion evidence until parity and point-in-time tests pass.",) {
            val queue = runCatching { controller.orchestrator.hypothesisQueue() }.getOrDefault(emptyList())
            if (queue.isEmpty()) FotEmptyState(null, "Hypothesis queue is empty. Seed hypotheses from the AI Intelligence destination.", compact = true)
            queue.take(5).forEach { h ->
                Text("• ${h.id} · ${h.researchQuestion.take(160)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            }
        }

        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Integrity and warnings",
            subtitle = "Embedded Integrity Guardian: atomic writes, backups, quarantine of corrupt files, hash verification and human-authorized rollback (phrase RESTORE VERIFIED BACKUP).",) {
            val assessment = facade.integrityGuardian.assessSeparateGuardian()
            FotKeyValueRow("Separate Guardian service justified", assessment.separateGuardianServiceJustified.toString())
            FotBulletList(assessment.distributedControls.take(8))
            FotBulletList(assessment.notClaimed.take(3), color = colors.warning)
            FotKeyValueRow("Load / persistence warnings", warnings.size.toString())
            if (warnings.isEmpty()) FotEmptyState(null, "No warnings in this session.", compact = true) else FotBulletList(warnings.take(6), color = colors.warning)
        }
    }
}
