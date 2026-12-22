package com.fot.feature.autonomous

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.p23.qx.QxEvidenceQuery
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.qx.QxDatasetInput
import com.fot.core.p23.qx.QxHistoricalInput
import com.fot.core.p23.qx.QxAnalysisEngine
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.QxMasterAuditState
import com.fot.core.p23.qx.QxAnalysisRequest
import com.fot.core.p23.qx.QxBrainRegistry
import com.fot.core.p23.qx.QxSource
import com.fot.core.p23.qx.QxSourceKind
import com.fot.core.p23.qx.QxWiring
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opt-in read-only preview in the existing V4 intelligence surface. No new route or order control. */
@Composable
internal fun QxAnalysisPreviewPanel(controller: AutonomousController, onFactorTest: (com.fot.core.p23.qx.QxFactorTest) -> Unit) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var running by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<QxSnapshotStudy?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var parentInfo by remember { mutableStateOf<String?>(null) }
    val selection = controller.selectedDataset as? DatasetSource.Catalog
    FotPanelSection("FOT QX · Evidence Preview", trailing = "RESEARCH ONLY") {
        val registry = QxBrainRegistry.all()
        FotKeyValueRow("Logical roles", registry.size.toString())
        FotKeyValueRow("Core adapters", registry.count { it.wiring == QxWiring.CORE_ADAPTER }.toString() + " / " + registry.size)
        FotNotice("QX evidence: up to 4,096 closed bars per window. Chart demo/replay or an explicitly selected historical catalog dataset. Historical previews stop at the earliest QX plan reservation for that catalog ID. No live-feed verification, AI calls, execution or forecast probability.", tone = colors.info)
        FotButton(
            text = if (running) "Analyzing..." else "Analyze visible chart",
            onClick = {
                if (!running) {
                    running = true
                    snapshot = null
                    error = null
                    parentInfo = null
                    scope.launch {
                        try {
                            // Capture the active chart/replay prefix on the UI thread, not the underlying full history.
                            val series = controller.activeSeries()
                            val bars = series.candles.takeLast(QxAnalysisEngine.MAX_VISIBLE_BARS).toList()
                            val step = series.timeframe.minutes * 60_000L
                            val open = bars.lastOrNull()?.openTimeEpochMs ?: 0L
                            val cutoff = if (open in 1L..(Long.MAX_VALUE - step)) open + step else 0L
                            val request = QxAnalysisRequest(
                                runId = "qx-preview-${series.symbol}-${series.timeframe.name}-$cutoff",
                                symbol = series.symbol,
                                timeframe = series.timeframe,
                                asOfMs = cutoff,
                                source = QxSource(
                                    sourceId = series.feedId,
                                    venue = if (series.isSynthetic) "demo" else "unverified chart",
                                    kind = if (series.isSynthetic) QxSourceKind.SYNTHETIC_DEMO else QxSourceKind.UNVERIFIED_LIVE,
                                    licenceLabel = if (series.isSynthetic) "SYNTHETIC" else "UNKNOWN",
                                ),
                                candles = bars,
                                extendedMarketEvidence = true,
                            )
                            snapshot = withContext(Dispatchers.Default) { QxSnapshotStudy.inspect(request) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "QX analysis failed. No decision or order was generated."
                        } finally {
                            running = false
                        }
                    }
                }
            },
            enabled = !running,
            loading = running,
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            modifier = Modifier.fillMaxWidth().testTag("qx_preview_action"),
            testTag = "qx_analyze_visible_chart",
        )
        FotKeyValueRow("Selected catalog dataset", selection?.datasetId ?: "Select one in Research & Data", mono = false)
        FotButton(
            text = "Analyze selected historical dataset",
            onClick = {
                val selected = selection
                if (!running && selected != null) {
                    running = true
                    snapshot = null
                    error = null
                    parentInfo = null
                    scope.launch {
                        try {
                            // Capture the exact selection before dispatch; never resolve a different source.
                            val prepared = withContext(Dispatchers.IO) {
                                val resolver = DatasetSourceResolver(controller.datasetCatalog?.let { CatalogSeriesProvider(it) })
                                when (val resolved = resolver.resolve(selected)) {
                                    is DatasetResolveResult.Unavailable -> QxDatasetInput.Unavailable(resolved.code + ": " + resolved.message)
                                    is DatasetResolveResult.Resolved -> {
                                        val cutoff = controller.qxDevelopmentLimit(selected.datasetId)
                                            ?: return@withContext QxDatasetInput.Unavailable("Cannot verify frozen research history.")
                                        val series = resolved.dataset.series
                                        val last = series.candles.lastOrNull()?.openTimeEpochMs
                                            ?: return@withContext QxDatasetInput.Unavailable("Dataset is empty.")
                                        val end = last + series.timeframe.minutes * 60_000L
                                        QxHistoricalInput.prepare(selected, resolved.dataset, minOf(end, cutoff))
                                    }
                                }
                            }
                            when (prepared) {
                                is QxDatasetInput.Unavailable -> error = prepared.reason
                                is QxDatasetInput.Ready -> {
                                    parentInfo = "Parent fp " + prepared.parentFingerprint.take(20) +
                                        " · " + prepared.analysedBars + " / " + prepared.parentBars + " bars"
                                    snapshot = withContext(Dispatchers.Default) { QxSnapshotStudy.inspect(prepared) }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "Historical analysis failed; no synthetic fallback was used."
                        } finally {
                            running = false
                        }
                    }
                }
            },
            enabled = !running && selection != null,
            loading = running,
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            modifier = Modifier.fillMaxWidth(),
            testTag = "qx_analyze_catalog",
        )
        error?.let { FotNotice(it, tone = colors.warning) }
        parentInfo?.let { FotKeyValueRow("Catalog provenance", it, mono = false) }
        QxFactorLibrary(snapshot)
        FactorMarketPanel(selection?.datasetId, onFactorTest, controller::compareFactors)
        LevelStudyPanel(selection?.datasetId, onFactorTest, controller::studyLevels)
        snapshot?.let { study ->
            val audited = study.review
            val result = audited.report
            FotKeyValueRow("Analysis snapshot", "${result.symbol} ${result.timeframe.label} · UTC ms ${result.asOfMs}", mono = false)
            FotKeyValueRow("Source / quality", "${result.source.kind.name} / ${result.quality?.name ?: "UNAVAILABLE"}", mono = false)
            FotKeyValueRow("Closed bars", result.visibleBars.toString())
            FotKeyValueRow("Master decision", audited.effectiveVerdict.name)
            FotKeyValueRow("Evidence audit", audited.state.name)
            FotKeyValueRow("Requested roles available", "${audited.availableRoles.size} / ${audited.expectedRoles.size}")
            FotKeyValueRow("Unwired roles", audited.notWiredRoles.size.toString())
            FotKeyValueRow("Directional evidence groups", audited.directionalEvidenceGroups.toString())
            FotNotice("Shared OHLC observations are not independent votes. A consistent audit is not a forecast or provider certification.", tone = colors.info)
            audited.issues.forEach { FotNotice(it, tone = colors.warning) }
            if (audited.state == QxMasterAuditState.REJECTED) return@let
            FotKeyValueRow("Visible fingerprint", result.visibleFingerprint?.take(20) ?: "Unavailable")
            var question by remember(audited) { mutableStateOf("") }
            var topic by remember(audited) { mutableStateOf("why") }
            FotTextField(question, { question = it.take(80) }, "Local topic or role ID", enabled = !running)
            FotNotice("Ask about this snapshot only · why / بۆچی · levels / ئاستەکان · trend / ئاڕاستە · risk / مەترسی · flow / دەڵتا · data / داتا · support sweeps / سویپی سەپۆرت", tone = colors.info)
            FotButton("Inspect evidence", onClick = { topic = question.trim() }, enabled = question.isNotBlank() && !running,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_evidence_query")
            FotButton(if (topic == "all") "Show decision" else "Show all evidence",
                onClick = { topic = if (topic == "all") "why" else "all" }, enabled = !running,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
            val answer = remember(audited, topic) { QxEvidenceQuery.ask(audited, topic) }
            FotKeyValueRow("Snapshot topic", topic, mono = false)
            if (study.bars.isNotEmpty()) QxSupportSweepPanel(study, answer.supportSweepStudy)
            answer.notes.forEach { FotNotice(it, tone = colors.warning) }
            answer.roles.forEach { role ->
                FotKeyValueRow(role.roleId + " " + (QxBrainRegistry.get(role.roleId)?.name ?: "Unknown"),
                    "${role.status.name} · ${role.direction.name}", mono = false)
                role.evidence.forEach { FotNotice(it, tone = colors.info) }
                role.limitations.firstOrNull()?.let { FotNotice(it, tone = colors.info) }
            }
            result.reasons.forEach { FotNotice(it, tone = colors.info) }
        }
    }
}
