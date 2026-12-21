package com.fot.feature.autonomous

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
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
import com.fot.core.p23.qx.QxAnalysisEngine
import com.fot.core.p23.qx.QxAnalysisReport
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
internal fun QxAnalysisPreviewPanel(controller: AutonomousController) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<QxAnalysisReport?>(null) }
    var error by remember { mutableStateOf(false) }
    FotPanelSection("FOT QX · Evidence Preview", trailing = "RESEARCH ONLY") {
        val registry = QxBrainRegistry.all()
        FotKeyValueRow("Logical roles", registry.size.toString())
        FotKeyValueRow("Core adapters", registry.count { it.wiring == QxWiring.CORE_ADAPTER }.toString() + " / " + registry.size)
        FotNotice("Initial QX slice. Uses up to 4,096 visible chart bars; demo/replay analysis only. No live-feed verification, AI calls, trade execution or success probability.", tone = colors.info)
        FotButton(
            text = if (running) "Analyzing..." else "Analyze visible chart",
            onClick = {
                if (!running) {
                    running = true
                    report = null
                    error = false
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
                            )
                            report = withContext(Dispatchers.Default) { QxAnalysisEngine.analyze(request) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = true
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
        if (error) FotNotice("QX analysis failed. No decision or order was generated.", tone = colors.warning)
        report?.let { result ->
            FotKeyValueRow("Analysis snapshot", "${result.symbol} ${result.timeframe.label} · UTC ms ${result.asOfMs}", mono = false)
            FotKeyValueRow("Source / quality", "${result.source.kind.name} / ${result.quality?.name ?: "UNAVAILABLE"}", mono = false)
            FotKeyValueRow("Closed bars", result.visibleBars.toString())
            FotKeyValueRow("Decision", result.verdict.name)
            FotKeyValueRow("Visible fingerprint", result.visibleFingerprint?.take(20) ?: "Unavailable")
            result.results.forEach { role ->
                FotKeyValueRow(role.roleId + " " + (QxBrainRegistry.get(role.roleId)?.name ?: "Unknown"),
                    "${role.status.name} · ${role.direction.name}", mono = false)
            }
            result.reasons.forEach { FotNotice(it, tone = colors.info) }
        }
    }
}
