package com.fot.core.p23.qx

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskEvaluation
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.DataQualityValidator

/**
 * Initial opt-in QX analysis adapter. Reuses the existing canonical quality validator,
 * dataset fingerprint, structure engine and deterministic risk engine.
 *
 * Only a closed, bounded candle prefix is read. No LLM, provider request, order route,
 * strategy promotion, or claim of calibrated success probability exists here.
 */
object QxAnalysisEngine {
    const val VERSION = "fot-qx-analysis/4"
    const val MAX_VISIBLE_BARS = 4096
    const val MAX_INPUT_BARS = 8192
    private const val MIN_VISIBLE_BARS = 6

    fun analyze(request: QxAnalysisRequest): QxAnalysisReport {
        val r = request
        val step = r.timeframe.minutes * 60_000L
        var fingerprint: String? = null
        var count = 0
        var lastClosed: Long? = null
        var quality: DataQualityState? = null
        val outputs = mutableListOf<QxRoleResult>()
        fun record(id: String, status: QxRoleStatus, method: String, evidence: List<String>,
                   direction: Direction = Direction.NEUTRAL, limits: List<String> = emptyList()) {
            outputs.add(QxRoleResult(id, status, method, r.asOfMs, fingerprint, evidence, direction, limits))
        }
        fun finish(verdict: QxVerdict, reasons: List<String>, risk: RiskEvaluation? = null): QxAnalysisReport {
            val masterStatus = when (verdict) {
                QxVerdict.NO_DATA -> QxRoleStatus.BLOCKED
                QxVerdict.WAIT -> QxRoleStatus.DEGRADED
                else -> QxRoleStatus.AVAILABLE
            }
            record(QxBrainRegistry.MASTER, masterStatus, VERSION, reasons,
                limits = listOf("Deterministic analysis only. Candidate is not an order or calibrated probability."))
            return QxAnalysisReport(r.runId, r.symbol, r.timeframe, r.asOfMs, r.source, fingerprint,
                count, lastClosed, quality, outputs.toList(), verdict, reasons, risk)
        }
        fun noData(reason: String): QxAnalysisReport {
            record(QxBrainRegistry.DATA, QxRoleStatus.BLOCKED, "DataQualityValidator+qx/1", listOf(reason))
            for (id in listOf(QxBrainRegistry.PRICE_ACTION, QxBrainRegistry.STRUCTURE, QxBrainRegistry.RISK) +
                if (r.extendedMarketEvidence) QxMarketEvidence.roleIds else emptyList()) {
                record(id, QxRoleStatus.UNAVAILABLE, VERSION, listOf("Blocked by data integrity gate."))
            }
            return finish(QxVerdict.NO_DATA, listOf(reason))
        }

        if (r.runId.isBlank() || r.symbol.isBlank() || r.asOfMs < step ||
            r.source.sourceId.isBlank() || r.source.venue.isBlank() || r.source.licenceLabel.isBlank()) {
            return noData("Missing run, instrument, time or source metadata.")
        }
        if (r.source.kind == QxSourceKind.UNVERIFIED_LIVE) {
            return noData("Live provider verification is outside this initial QX adapter.")
        }
        if (r.candles.size > MAX_INPUT_BARS) return noData("Input exceeds the bounded analysis window.")
        // Exclude the open bar and any future observations without sorting or repairing the prefix.
        // Subtraction is safe after the asOf check; adding step is safe on the filtered bars.
        val visible = r.candles.filter { it.openTimeEpochMs <= r.asOfMs - step }
        count = visible.size
        if (count < MIN_VISIBLE_BARS) return noData("Insufficient closed candles.")
        if (count > MAX_VISIBLE_BARS) return noData("Closed window exceeds $MAX_VISIBLE_BARS bars; select a smaller analysis window.")
        if (visible.any { it.openTimeEpochMs <= 0L } ||
            visible.zipWithNext().any { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs != step })
            return noData("Closed bars are missing, duplicated or off cadence. No exchange calendar supplied.")
        val synthetic = r.source.kind == QxSourceKind.SYNTHETIC_DEMO
        // Candle.volume is non-null, but an absent-volume source must not hash an invented value.
        val closed = if (r.source.volumeAvailable) visible.toList() else visible.map { it.copy(volume = 0.0) }
        fingerprint = DatasetFingerprint.v2(closed, r.timeframe.minutes, r.source.volumeAvailable)
        if (r.expectedVisibleFingerprint != null && r.expectedVisibleFingerprint != fingerprint) {
            return noData("Closed-prefix fingerprint mismatch.")
        }
        val checked = DataQualityValidator.validateSeries(closed, r.timeframe, nowMs = r.asOfMs, isSynthetic = synthetic)
        quality = checked.quality
        lastClosed = closed.last().openTimeEpochMs + step
        // Do not repair gaps, duplicates, invalid OHLC or disconnected/delayed series into a PASS.
        // Session-aware gap exceptions require a later verified calendar adapter.
        if (quality != DataQualityState.VALID && quality != DataQualityState.SYNTHETIC) {
            return noData("Data quality ${checked.quality.name}: " + checked.issues.take(5).joinToString("; "))
        }
        record(QxBrainRegistry.DATA, QxRoleStatus.AVAILABLE, "DataQualityValidator+fp2",
            listOf("closedBars=$count", "quality=${checked.quality.name}", "source=${r.source.kind.name}"),
            limits = listOf("Source metadata is declared, not independently verified.", "OHLC does not establish true order flow."))

        val last = closed.last()
        val price = when {
            last.close > last.open -> Direction.LONG
            last.close < last.open -> Direction.SHORT
            else -> Direction.NEUTRAL
        }
        record(QxBrainRegistry.PRICE_ACTION, QxRoleStatus.AVAILABLE, "closed-candle-body/1",
            listOf("open=${last.open}", "close=${last.close}", "high=${last.high}", "low=${last.low}"), price,
            listOf("Candle body is a descriptive observation, not an independently validated forecast."))

        val structure = StructureAnalyzer.analyze(closed)
        val bias = when (structure.bias) {
            "BULLISH" -> Direction.LONG
            "BEARISH" -> Direction.SHORT
            else -> Direction.NEUTRAL
        }
        val structureAvailable = structure.swings.count { it.isHigh } >= 2 &&
            structure.swings.count { !it.isHigh } >= 2
        record(QxBrainRegistry.STRUCTURE,
            if (structureAvailable) QxRoleStatus.AVAILABLE else QxRoleStatus.UNAVAILABLE,
            "StructureAnalyzer/legacy", listOf("bias=${structure.bias}", "confirmedSwings=${structure.swings.size}",
                "events=${structure.events.size}"), if (structureAvailable) bias else Direction.NEUTRAL,
            listOf("Structure and candle body share the same source; do not count them as independent evidence."))

        if (r.extendedMarketEvidence) {
            outputs.addAll(QxMarketEvidence.analyze(r, closed, structure, fingerprint))
        }

        val plan = r.hypotheticalPlan
        if (plan == null) {
            record(QxBrainRegistry.RISK, QxRoleStatus.UNAVAILABLE, RiskEngine.POLICY_VERSION, listOf("No hypothetical trade supplied."))
            return finish(QxVerdict.RESEARCH_ONLY, listOf("Observations only; no hypothetical plan or order permission."))
        }
        if (plan.symbol != r.symbol || plan.direction == Direction.NEUTRAL) {
            record(QxBrainRegistry.RISK, QxRoleStatus.BLOCKED, RiskEngine.POLICY_VERSION, listOf("Plan does not match the requested instrument or direction."))
            return finish(QxVerdict.WAIT, listOf("Invalid hypothetical plan."))
        }
        val risk = RiskEngine.evaluate(plan.copy(
            feedStatus = if (synthetic) "SYNTHETIC" else "HISTORICAL",
            // Never elevate caller-declared stale data into a fresh state.
            dataFresh = plan.dataFresh && !checked.stale && !checked.delayed,
        ))
        record(QxBrainRegistry.RISK, if (risk.state == RiskState.PASS) QxRoleStatus.AVAILABLE else QxRoleStatus.BLOCKED,
            risk.policyVersion, listOf("risk=${risk.state.name}") + risk.reasons + risk.warnings)
        if (risk.state != RiskState.PASS || !risk.deterministic) {
            return finish(QxVerdict.WAIT, listOf("Deterministic risk is not exact PASS."), risk)
        }
        if (!structureAvailable || price == Direction.NEUTRAL || bias == Direction.NEUTRAL ||
            price != bias || plan.direction != price) {
            return finish(QxVerdict.WAIT, listOf("Price, confirmed structure and hypothetical plan do not agree or are unavailable."), risk)
        }
        if (r.extendedMarketEvidence && outputs.any { it.roleId == "B06" &&
                it.evidence.any { field -> field.startsWith("MTF_DIVERGENCE_") } }) {
            return finish(QxVerdict.WAIT, listOf("Closed higher-timeframe evidence conflicts with the base trend."), risk)
        }
        if (r.extendedMarketEvidence && outputs.any { it.roleId in QxMarketEvidence.roleIds &&
                it.status == QxRoleStatus.AVAILABLE && it.direction != Direction.NEUTRAL && it.direction != price }) {
            return finish(QxVerdict.WAIT, listOf("Extended market evidence contradicts the hypothetical direction."), risk)
        }
        return finish(if (price == Direction.LONG) QxVerdict.BUY_CANDIDATE else QxVerdict.SELL_CANDIDATE,
            listOf("Descriptive closed-bar observations agree with the hypothetical plan; risk review PASS.",
                "Unvalidated research candidate only; no order permission or forecast probability."), risk)
    }
}
