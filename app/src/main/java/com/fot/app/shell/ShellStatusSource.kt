package com.fot.app.shell

import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.common.noted
import com.fot.core.designsystem.components.FotProvenance
import com.fot.core.designsystem.components.FotRiskState
import com.fot.core.designsystem.components.FotTone
import com.fot.core.marketdata.DataSourceKind
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.model.shell.ShellDataQuality
import com.fot.core.model.shell.ShellDataSource
import com.fot.core.model.shell.ShellFeedMode
import com.fot.core.model.shell.ShellPaperSession
import com.fot.core.model.shell.ShellProvenance
import com.fot.core.model.shell.ShellRiskState
import com.fot.core.model.shell.ShellStatus
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.workspace.terminal.TerminalController

/**
 * V5 N02: builds the read-only [ShellStatus] from the existing controllers (prompt §6.2). It never
 * writes to them. Any failure gives [ShellStatus.UNKNOWN], so the badge shows UNKNOWN rather than
 * disappearing (prompt §14). Only the shell bars read [status], so a status change recomposes the
 * bars and not the chart (prompt §11).
 */
class ShellStatusSource(
    private val terminal: TerminalController,
    private val autonomous: AutonomousController,
) {
    val status: State<ShellStatus> = derivedStateOf { runCatching { compute() }.noted("Status line").getOrDefault(ShellStatus.UNKNOWN) }

    /** Where the orders of the owner go, and whether something is open. */
    val mode: String get() = autonomous.orders.badge

    fun compute(): ShellStatus {
        autonomous.revision // dependency: paper session and risk change through controller actions
        val state = terminal.state
        val pane = state.activePane()
        val snap = terminal.snapshotFor(pane)
        val quality = snap.quality
        val source = when {
            snap.isSynthetic || quality?.isSynthetic == true -> ShellDataSource.SYNTHETIC
            quality == null -> ShellDataSource.UNKNOWN
            quality.sourceKind == DataSourceKind.LIVE_LICENSED -> ShellDataSource.LIVE
            quality.sourceKind == DataSourceKind.DELAYED_LICENSED -> ShellDataSource.DELAYED
            quality.sourceKind == DataSourceKind.SYNTHETIC_DEMO -> ShellDataSource.SYNTHETIC
            else -> ShellDataSource.UNKNOWN
        }
        val feedMode = when {
            state.replayAsOfMs != null -> ShellFeedMode.REPLAY
            source == ShellDataSource.SYNTHETIC -> ShellFeedMode.DEMO
            snap.connectionState == MarketConnectionState.CONNECTED -> ShellFeedMode.STREAMING
            else -> ShellFeedMode.NOT_CONNECTED
        }
        val dataQuality = when {
            quality == null -> ShellDataQuality.UNKNOWN
            quality.hasBlockingIssues || quality.missingCount > 0 || quality.gaps.isNotEmpty() -> ShellDataQuality.DEGRADED
            else -> ShellDataQuality.GOOD
        }
        val paper = autonomous.paperEngine
        val paperSnapshot = paper?.snapshot()
        val paperSession = when {
            paper == null -> ShellPaperSession.IDLE
            paperSnapshot?.paused == true -> ShellPaperSession.PAUSED
            else -> ShellPaperSession.RUNNING
        }
        // The last Risk Engine verdict of the simulated session; nothing evaluated yet is UNKNOWN.
        val risk = when (paperSnapshot?.decisions?.lastOrNull()?.riskStatus) {
            RiskState.PASS -> ShellRiskState.PASS
            RiskState.WARNING -> ShellRiskState.WARNING
            RiskState.BLOCKED -> ShellRiskState.BLOCKED
            RiskState.UNKNOWN, null -> ShellRiskState.UNKNOWN
        }
        return ShellStatus(
            dataSource = source,
            dataQuality = dataQuality,
            feedMode = feedMode,
            riskState = risk,
            paperSession = paperSession,
            jobs = if (autonomous.missionRunning) 1 else 0,
            instrument = pane.instrumentId,
            timeframe = pane.timeframeLabel,
            sourceLabel = quality?.sourceKind?.label ?: snap.sourceLabel,
            liveVerified = quality?.liveLabelAllowed == true && snap.connectionState == MarketConnectionState.CONNECTED && !snap.isSynthetic,
        )
    }
}

/** Design-system rendering of the shell model. */
object ShellPresentation {
    fun provenance(p: ShellProvenance): FotProvenance = when (p) {
        ShellProvenance.LIVE -> FotProvenance.LIVE
        ShellProvenance.DELAYED -> FotProvenance.DELAYED
        ShellProvenance.HISTORICAL -> FotProvenance.HISTORICAL
        ShellProvenance.SYNTHETIC -> FotProvenance.SYNTHETIC
        ShellProvenance.FIXTURE -> FotProvenance.FIXTURE
        ShellProvenance.UNKNOWN -> FotProvenance.UNKNOWN
    }

    fun risk(r: ShellRiskState): FotRiskState = when (r) {
        ShellRiskState.PASS -> FotRiskState.PASS
        ShellRiskState.WARNING -> FotRiskState.WARNING
        ShellRiskState.BLOCKED -> FotRiskState.BLOCKED
        ShellRiskState.UNKNOWN -> FotRiskState.UNKNOWN
    }

    fun dataTone(s: ShellStatus): FotTone = when {
        s.dataQuality == ShellDataQuality.DEGRADED -> FotTone.DANGER
        s.provenance == ShellProvenance.LIVE -> FotTone.BULL
        s.provenance == ShellProvenance.UNKNOWN -> FotTone.UNKNOWN
        else -> FotTone.WARNING
    }
}
