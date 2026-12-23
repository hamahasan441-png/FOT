package com.fot.core.p23.v3

import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.quant.AdaptiveProfileResult
import com.fot.core.p23.quant.ProfileConfluence
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.VolumeProfile
import java.math.BigDecimal
import java.util.Locale

/**
 * Every Profile A/B level carries price, source data, calculation window, timestamp, profile
 * version, quality status, confidence semantics and invalidation/expiry rule.
 */
data class ProfileLevelMetadata(
    val price: BigDecimal,
    val kind: String,
    val label: String,
    val profileTag: String,
    val sourceData: String,
    val windowId: String,
    val windowLabel: String,
    val windowStartMs: Long,
    val windowEndMs: Long,
    val computedAtMs: Long,
    val profileVersion: Long,
    val quality: QuantDataQuality,
    val confidence: Double,
    val confidenceSemantics: String = "Uncalibrated profile stability/data confidence; not probability of profit.",
    val invalidationRule: String,
)

data class DualProfileComparison(
    val status: String,
    val confluenceScore: Double?,
    val divergenceNotes: List<String>,
    val confluence: ProfileConfluence?,
    val hysteresisTransition: String?,
    val selectedWindowId: String?,
)

data class ProfileABSnapshot(
    val stepIndex: Int,
    val asOfMs: Long,
    val profileA: VolumeProfile?,
    val profileB: VolumeProfile?,
    val adaptive: AdaptiveProfileResult?,
    val comparison: DualProfileComparison,
    val levelsA: List<ProfileLevelMetadata>,
    val levelsB: List<ProfileLevelMetadata>,
    val dataQuality: QuantDataQuality,
    val streamState: StreamState,
    val warnings: List<String>,
) {
    val allLevels: List<ProfileLevelMetadata> get() = levelsA + levelsB
}

/**
 * Unified Profile A (Active Session / Developing) + Profile B (Adaptive Composite / Reference)
 * interface. It reuses the existing VolumeProfileEngine calculations in InstitutionalReplayEngine
 * and does not create a second profile engine or chart renderer.
 */
object ProfileABIntelligence {
    const val CONFIDENCE_SEMANTICS = "Uncalibrated profile stability/data confidence; not probability of profit."

    fun evaluate(dataset: InstitutionalReplayDataset, step: ReplayStepReport): ProfileABSnapshot {
        val a = step.profileA
        val b = step.profileB
        val confluence = step.confluence
        val notes = ArrayList<String>()
        if (a == null || b == null) {
            notes.add("Profile A or Profile B is unavailable at this point-in-time step; comparison is UNKNOWN.")
        } else if (confluence == null) {
            notes.add("Confluence was not computed; comparison is UNKNOWN.")
        } else {
            notes.addAll(confluence.notes)
            if (confluence.divergencePct > 0.0) {
                notes.add("Value-area divergence between Profile A and B is ${"%.1f".format(Locale.ROOT, confluence.divergencePct)}%.")
            }
        }
        val status = when {
            a == null || b == null || confluence == null -> "UNKNOWN"
            confluence.hasConfluence -> "CONFLUENT"
            else -> "DIVERGENT"
        }
        val transition = step.adaptiveProfile?.auditEntry?.transition?.name
        val adaptive = step.adaptiveProfile
        val comparison = DualProfileComparison(
            status = status,
            confluenceScore = confluence?.totalScore,
            divergenceNotes = notes.distinct(),
            confluence = confluence,
            hysteresisTransition = transition,
            selectedWindowId = adaptive?.state?.selectedWindow?.windowId,
        )
        val quality = when {
            a == null || b == null -> QuantDataQuality.UNKNOWN
            a.approximation || b.approximation -> QuantDataQuality.DEGRADED
            else -> QuantDataQuality.GOOD
        }
        val canonical = LegacyMarketDataBridge.fromMarketSeries(dataset.series, step.asOfMs)
        val stream = StreamStateResolver.fromDataset(canonical)
        val warnings = (step.dataModeNotes + (adaptive?.warnings ?: emptyList())).distinct()
        return ProfileABSnapshot(
            stepIndex = step.index,
            asOfMs = step.asOfMs,
            profileA = a,
            profileB = b,
            adaptive = adaptive,
            comparison = comparison,
            levelsA = levels(a, "A"),
            levelsB = levels(b, "B"),
            dataQuality = quality,
            streamState = stream,
            warnings = warnings,
        )
    }

    fun levels(profile: VolumeProfile?, tag: String): List<ProfileLevelMetadata> {
        if (profile == null) return emptyList()
        val quality = if (profile.approximation) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD
        val source = profile.provenance.map { "${it.providerId}/${it.feedId}" }.distinct().joinToString(", ")
            .ifBlank { if (profile.approximation) "OHLCV bars (labelled approximation)" else "trade events" }
        val windowText = "${profile.windowLabel} (${profile.windowId})"
        val invalidation = "Recalculated point-in-time on each closed bar; superseded when profile window ${profile.windowId} rolls/resets or selection changes (profile v${profile.version})."
        fun make(price: BigDecimal, kind: String): ProfileLevelMetadata = ProfileLevelMetadata(
            price = price,
            kind = kind,
            label = "$tag $kind",
            profileTag = tag,
            sourceData = "$source; window=$windowText; distribution=${if (profile.approximation) "OHLCV_UNIFORM_RANGE_APPROXIMATION" else "TRADE_EVENTS"}",
            windowId = profile.windowId,
            windowLabel = profile.windowLabel,
            windowStartMs = profile.windowStartMs,
            windowEndMs = profile.windowEndMs,
            computedAtMs = profile.computedAtMs,
            profileVersion = profile.version,
            quality = quality,
            confidence = profile.confidence,
            confidenceSemantics = CONFIDENCE_SEMANTICS,
            invalidationRule = invalidation,
        )
        val out = ArrayList<ProfileLevelMetadata>()
        profile.poc?.let { out.add(make(it, "POC")) }
        profile.vah?.let { out.add(make(it, "VAH")) }
        profile.valLevel?.let { out.add(make(it, "VAL")) }
        profile.hvn.take(3).forEach { out.add(make(it, "HVN")) }
        profile.lvn.take(3).forEach { out.add(make(it, "LVN")) }
        return out
    }
}
