package com.fot.core.p23.quant

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class ProfileMode(val label: String) {
    ACTIVE_SESSION_DEVELOPING("Profile A - Active Session / Developing"),
    ADAPTIVE_COMPOSITE_REFERENCE("Profile B - Adaptive Composite / Reference"),
}

enum class VolumeDistributionMethod(val label: String) {
    TRADE_EVENTS("Actual trade events at price"),
    OHLCV_UNIFORM_RANGE("OHLCV approximation - uniform across bar range"),
}

data class ProfileConfig(
    val valueAreaPct: Double = 70.0,
    val bucketTicks: Int = 1,
    val hvnThreshold: Double = 1.5,
    val lvnThreshold: Double = 0.5,
    val maxTicksPerBar: Int = 80,
    val maxBuckets: Int = 480,
    val distribution: VolumeDistributionMethod = VolumeDistributionMethod.TRADE_EVENTS,
) {
    init {
        require(valueAreaPct > 0.0 && valueAreaPct < 100.0) { "valueAreaPct must be between 0 and 100" }
        require(bucketTicks >= 1) { "bucketTicks must be >= 1" }
        require(hvnThreshold > 1.0) { "hvnThreshold must be > 1.0" }
        require(lvnThreshold > 0.0 && lvnThreshold < 1.0) { "lvnThreshold must be between 0 and 1" }
        require(maxTicksPerBar >= 1 && maxBuckets >= 10)
    }
}

/**
 * Configurable session definition. DST transitions are resolved through [ZoneId], so a session
 * defined in local exchange/broker time keeps its local start and end across DST changes.
 */
data class SessionDefinition(
    val id: String,
    val name: String,
    val market: QuantMarketType,
    val zoneId: String,
    val startLocalMinute: Int,
    val endLocalMinute: Int,
    val allDay: Boolean = false,
    val weekdaysOnly: Boolean = false,
) {
    init {
        require(startLocalMinute in 0..1439) { "startLocalMinute out of range" }
        require(endLocalMinute in 0..1440) { "endLocalMinute out of range" }
        ZoneId.of(zoneId)
    }
}

data class SessionWindow(
    val sessionId: String,
    val sessionName: String,
    val startMs: Long,
    val endMs: Long,
    val localDate: String,
    val zoneId: String,
) {
    fun contains(timestampMs: Long): Boolean = timestampMs >= startMs && timestampMs < endMs
}

object SessionCalendar {
    val CRYPTO_UTC_24H = SessionDefinition("crypto-24h-utc", "Crypto 24h (UTC)", QuantMarketType.CRYPTO, "UTC", 0, 1440, allDay = true, weekdaysOnly = false)
    val FOREX_LONDON = SessionDefinition("forex-london", "London (Europe/London)", QuantMarketType.FOREX, "Europe/London", 8 * 60, 17 * 60, weekdaysOnly = true)
    val FOREX_NEW_YORK = SessionDefinition("forex-new-york", "New York (America/New_York)", QuantMarketType.FOREX, "America/New_York", 8 * 60, 17 * 60, weekdaysOnly = true)
    val FOREX_TOKYO = SessionDefinition("forex-tokyo", "Tokyo (Asia/Tokyo)", QuantMarketType.FOREX, "Asia/Tokyo", 9 * 60, 18 * 60, weekdaysOnly = true)
    val FOREX_SYDNEY = SessionDefinition("forex-sydney", "Sydney (Australia/Sydney)", QuantMarketType.FOREX, "Australia/Sydney", 7 * 60, 16 * 60, weekdaysOnly = true)

    fun defaultsFor(market: QuantMarketType): List<SessionDefinition> = when (market) {
        QuantMarketType.CRYPTO -> listOf(CRYPTO_UTC_24H)
        QuantMarketType.FOREX -> listOf(FOREX_LONDON, FOREX_NEW_YORK, FOREX_TOKYO, FOREX_SYDNEY)
    }

    private fun tradingDateAllowed(definition: SessionDefinition, date: java.time.LocalDate): Boolean {
        if (!definition.weekdaysOnly) return true
        return date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY
    }

    /** Session window anchored to a local date, resolving DST through the zone rules. */
    private fun windowForDate(definition: SessionDefinition, date: java.time.LocalDate): SessionWindow {
        val zone = ZoneId.of(definition.zoneId)
        if (definition.allDay) {
            val start = date.atStartOfDay(zone)
            val end = date.plusDays(1).atStartOfDay(zone)
            return SessionWindow(definition.id, definition.name, start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli(), date.toString(), definition.zoneId)
        }
        val startMin = definition.startLocalMinute
        val endMin = definition.endLocalMinute
        val start = ZonedDateTime.of(date, LocalTime.of(startMin / 60, startMin % 60), zone)
        val end = when {
            endMin == 1440 -> date.plusDays(1).atStartOfDay(zone)
            startMin < endMin -> ZonedDateTime.of(date, LocalTime.of(endMin / 60, endMin % 60), zone)
            else -> ZonedDateTime.of(date.plusDays(1), LocalTime.of(endMin / 60, endMin % 60), zone)
        }
        return SessionWindow(definition.id, definition.name, start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli(), date.toString(), definition.zoneId)
    }

    /** Returns the session window that contains [timestampMs], or null when outside the session. */
    fun windowAt(definition: SessionDefinition, timestampMs: Long): SessionWindow? {
        val zone = ZoneId.of(definition.zoneId)
        val localDate = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
        for (offset in listOf(0L, -1L)) {
            val date = localDate.plusDays(offset)
            if (!tradingDateAllowed(definition, date)) continue
            val w = windowForDate(definition, date)
            if (timestampMs >= w.startMs && timestampMs < w.endMs) return w
        }
        return null
    }

    /** Returns the session window containing [timestampMs]; if the market is closed, returns the most recent completed window. */
    fun latestWindowAtOrBefore(definition: SessionDefinition, timestampMs: Long): SessionWindow? {
        windowAt(definition, timestampMs)?.let { return it }
        val zone = ZoneId.of(definition.zoneId)
        var date = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
        for (attempt in 0..20) {
            if (tradingDateAllowed(definition, date)) {
                val w = windowForDate(definition, date)
                if (w.endMs <= timestampMs) return w
            }
            date = date.minusDays(1)
        }
        return null
    }

    /** Completed session windows ending at or before [nowMs], newest first. */
    fun completedWindowsBefore(definition: SessionDefinition, nowMs: Long, limit: Int): List<SessionWindow> {
        if (limit <= 0) return emptyList()
        val zone = ZoneId.of(definition.zoneId)
        var date = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val out = ArrayList<SessionWindow>()
        var guard = 0
        while (out.size < limit && guard < limit * 4 + 40) {
            if (tradingDateAllowed(definition, date)) {
                val w = windowForDate(definition, date)
                if (w.endMs <= nowMs && w.startMs < nowMs) out.add(w)
            }
            date = date.minusDays(1)
            guard++
        }
        return out
    }
}

data class ProfileBucket(
    val priceLow: BigDecimal,
    val priceHigh: BigDecimal,
    val mid: BigDecimal,
    val volume: BigDecimal,
    val buyVolume: BigDecimal,
    val sellVolume: BigDecimal,
    val delta: BigDecimal,
    val tradeCount: Int,
    val approximation: Boolean,
)

data class ProfileMigration(
    val previousPoc: BigDecimal?,
    val previousVah: BigDecimal?,
    val previousVal: BigDecimal?,
    val pocShift: BigDecimal?,
    val vahShift: BigDecimal?,
    val valShift: BigDecimal?,
    val direction: String,
    val valueState: ValueState,
    val note: String,
)

enum class ValueState(val label: String) {
    ACCEPTED_ABOVE("Accepted above prior value"),
    ACCEPTED_BELOW("Accepted below prior value"),
    REJECTED_ABOVE("Rejected above prior value"),
    REJECTED_BELOW("Rejected below prior value"),
    INSIDE_VALUE("Inside prior value"),
    UNKNOWN("Unknown (no previous profile or close)"),
}

data class ValueAreaLevels(
    val poc: BigDecimal?,
    val vah: BigDecimal?,
    val valLevel: BigDecimal?,
    val hvn: List<BigDecimal>,
    val lvn: List<BigDecimal>,
)

data class ProfileSelectionAudit(
    val version: Long,
    val timestampMs: Long,
    val previousSelectionId: String?,
    val proposedSelectionId: String?,
    val selectedSelectionId: String?,
    val selectionReason: String,
    val stabilityScore: Double,
    val confidence: Double,
    val transition: TransitionState,
    val inputsFingerprint: String,
    val rule: String,
    val locked: Boolean,
    val manualOverride: Boolean,
)

enum class TransitionState(val label: String) {
    STABLE("Stable"),
    SWITCHED("Switched"),
    COOLDOWN("Cooldown - switch suppressed"),
    LOCKED("User lock"),
    MANUAL_OVERRIDE("Manual override"),
    INSUFFICIENT_DATA("Insufficient data"),
    NO_CHANGE("No change"),
}

data class VolumeProfile(
    val profileId: String,
    val mode: ProfileMode,
    val symbol: String,
    val sessionId: String?,
    val sessionName: String?,
    val windowId: String,
    val windowLabel: String,
    val windowStartMs: Long,
    val windowEndMs: Long,
    val computedAtMs: Long,
    val buckets: List<ProfileBucket>,
    val poc: BigDecimal?,
    val vah: BigDecimal?,
    val valLevel: BigDecimal?,
    val hvn: List<BigDecimal>,
    val lvn: List<BigDecimal>,
    val totalVolume: BigDecimal,
    val sessionHigh: BigDecimal?,
    val sessionLow: BigDecimal?,
    val valueAreaPct: Double,
    val developing: Boolean,
    val approximation: Boolean,
    val approximationNote: String?,
    val selectionReason: String,
    val stabilityScore: Double,
    val confidence: Double,
    val previousSelectionId: String?,
    val proposedSelectionId: String?,
    val transition: TransitionState,
    val locked: Boolean,
    val manualOverride: Boolean,
    val version: Long,
    val audit: List<ProfileSelectionAudit>,
    val migration: ProfileMigration,
    val provenance: List<QuantProvenance>,
    val warnings: List<String>,
    val config: ProfileConfig,
) {
    val isEmpty: Boolean get() = buckets.isEmpty()
}

data class ProfileCandidate(
    val profile: VolumeProfile,
    val kind: WindowKind,
    val barCount: Int,
    val hasSufficientData: Boolean,
    val score: Double,
    val stabilityScore: Double,
    val confidence: Double,
)

enum class WindowKind(val label: String) {
    CURRENT_SESSION("Current session"),
    PRIOR_SESSION("Prior session"),
    ROLLING("Rolling window"),
    COMPOSITE("Composite sessions"),
    FIXED_RANGE("Fixed reference range"),
    VOLATILITY_ADJUSTED("Volatility-adjusted window"),
    REGIME_BASED("Regime-based window"),
}

data class HysteresisConfig(
    val minObservations: Int = 3,
    val minStabilityScore: Double = 0.55,
    val switchMargin: Double = 0.08,
    val cooldownMs: Long = 60_000L,
    val minBarsInCurrentSelection: Int = 3,
    val challengeWinsRequired: Int = 2,
) {
    init {
        require(minObservations >= 1)
        require(minStabilityScore in 0.0..1.0)
        require(switchMargin >= 0.0)
        require(cooldownMs >= 0L)
        require(minBarsInCurrentSelection >= 1)
        require(challengeWinsRequired >= 1)
    }
}

data class AdaptiveProfileConfig(
    val profile: ProfileConfig = ProfileConfig(),
    val priorSessionsCount: Int = 3,
    val rollingWindowMs: Long = 6 * 60 * 60 * 1000L,
    val compositeSessionCount: Int = 5,
    val fixedStartMs: Long? = null,
    val fixedEndMs: Long? = null,
    val volatilityReferenceBps: Double = 25.0,
    val volatilityWindowBars: Int = 20,
    val hysteresis: HysteresisConfig = HysteresisConfig(),
    val userLockWindowId: String? = null,
    val manualOverrideWindowId: String? = null,
    val regime: String = "NORMAL",
    val minBarsPerCandidate: Int = 3,
    val maxCandidateSessionsLookback: Int = 12,
)

data class ProfileWindowSpec(
    val windowId: String,
    val label: String,
    val kind: WindowKind,
    val startMs: Long,
    val endMs: Long,
)

data class AdaptiveSelectionState(
    val selectedWindow: ProfileWindowSpec?,
    val selectedCandidateKind: WindowKind?,
    val selectionVersion: Long,
    val observations: Int,
    val barsObservedInCurrent: Int,
    val consecutiveChallengerWins: Int,
    val lastSwitchMs: Long?,
    val locked: Boolean,
    val manualOverride: Boolean,
    val audit: List<ProfileSelectionAudit>,
)

data class AdaptiveProfileResult(
    val profile: VolumeProfile?,
    val candidates: List<ProfileCandidate>,
    val state: AdaptiveSelectionState,
    val auditEntry: ProfileSelectionAudit,
    val warnings: List<String>,
    val computedAtMs: Long,
)

data class ConfluenceConfig(
    val pocProximityTicks: Int = 4,
    val overlapToleranceTicks: Int = 2,
    val minConfluenceScore: Double = 0.60,
    val weights: ConfluenceWeights = ConfluenceWeights(),
)

data class ConfluenceWeights(
    val pocProximity: Double = 0.20,
    val hvnOverlap: Double = 0.20,
    val lvnAlignment: Double = 0.10,
    val valueAreaOverlap: Double = 0.25,
    val profileDivergence: Double = 0.15,
    val migrationAgreement: Double = 0.10,
) {
    init {
        require(pocProximity >= 0.0 && hvnOverlap >= 0.0 && lvnAlignment >= 0.0 && valueAreaOverlap >= 0.0 && profileDivergence >= 0.0 && migrationAgreement >= 0.0)
    }
    val total: Double get() = pocProximity + hvnOverlap + lvnAlignment + valueAreaOverlap + profileDivergence + migrationAgreement
}

data class ProfileConfluence(
    val hasConfluence: Boolean,
    val totalScore: Double,
    val pocProximityTicks: Double?,
    val pocProximityScore: Double,
    val hvnOverlapPct: Double,
    val lvnAlignmentScore: Double,
    val valueAreaOverlapPct: Double,
    val divergencePct: Double,
    val migrationAgreementScore: Double,
    val structuralConfluence: Boolean,
    val structuralBias: String,
    val parameters: Map<String, String>,
    val notes: List<String>,
)

object VolumeProfileEngine {
    private const val APPROX_NOTE = "OHLCV volume profile approximation: bar volume spread across bar range; not trade-by-trade volume. Forex volume may be broker tick volume."

    fun developingProfile(
        bars: List<QuantBar>,
        trades: List<TradeEvent>,
        sessionDefinition: SessionDefinition,
        config: ProfileConfig,
        nowMs: Long,
        symbol: String,
        previous: VolumeProfile? = null,
        version: Long = 1L,
        distributionOverride: VolumeDistributionMethod? = null,
    ): VolumeProfile {
        val window = SessionCalendar.windowAt(sessionDefinition, nowMs)
            ?: SessionCalendar.latestWindowAtOrBefore(sessionDefinition, nowMs)
        val start = window?.startMs ?: (nowMs - 24 * 60 * 60 * 1000L)
        val end = window?.endMs ?: nowMs
        val distribution = distributionOverride ?: if (trades.isNotEmpty()) config.distribution else if (config.distribution == VolumeDistributionMethod.TRADE_EVENTS) VolumeDistributionMethod.OHLCV_UNIFORM_RANGE else config.distribution
        val profile = buildProfile(
            mode = ProfileMode.ACTIVE_SESSION_DEVELOPING, symbol = symbol, sessionId = sessionDefinition.id,
            sessionName = sessionDefinition.name, windowId = "profileA-${sessionDefinition.id}-${window?.localDate ?: nowMs}",
            windowLabel = "Active session ${sessionDefinition.name}", windowStartMs = start, windowEndMs = end,
            bars = bars, trades = trades, config = config, distribution = distribution, nowMs = nowMs,
            pointInTimeWindowEnd = nowMs, version = version, selectionReason = "Active session window (${sessionDefinition.name})",
        )
        val migration = computeMigration(previous, profile, bars, nowMs)
        return profile.copy(developing = window?.contains(nowMs) == true, migration = migration, audit = listOf(
            ProfileSelectionAudit(
                version = version, timestampMs = nowMs, previousSelectionId = previous?.profileId, proposedSelectionId = profile.profileId,
                selectedSelectionId = profile.profileId, selectionReason = profile.selectionReason,
                stabilityScore = profile.stabilityScore, confidence = profile.confidence, transition = TransitionState.STABLE,
                inputsFingerprint = QuantMath.stableId("fpA", symbol, start, end, bars.size, trades.size, nowMs),
                rule = "Profile A is always the active/latest session; developing POC/VAH/VAL update point-in-time with no future bars.",
                locked = false, manualOverride = false,
            ),
        ))
    }

    fun referenceProfileForWindow(
        bars: List<QuantBar>,
        trades: List<TradeEvent>,
        window: ProfileWindowSpec,
        symbol: String,
        config: ProfileConfig,
        nowMs: Long,
        version: Long = 1L,
        distributionOverride: VolumeDistributionMethod? = null,
        sessionId: String? = null,
        sessionName: String? = null,
        /** Smallest price step of these bars and trades, when the caller has it already. */
        priceIncrement: BigDecimal? = null,
    ): VolumeProfile {
        val distribution = distributionOverride ?: if (trades.isNotEmpty()) config.distribution else if (config.distribution == VolumeDistributionMethod.TRADE_EVENTS) VolumeDistributionMethod.OHLCV_UNIFORM_RANGE else config.distribution
        return buildProfile(
            mode = ProfileMode.ADAPTIVE_COMPOSITE_REFERENCE, symbol = symbol, sessionId = sessionId, sessionName = sessionName,
            windowId = window.windowId, windowLabel = window.label, windowStartMs = window.startMs, windowEndMs = window.endMs,
            bars = bars, trades = trades, config = config, distribution = distribution, nowMs = nowMs,
            pointInTimeWindowEnd = min(window.endMs, nowMs), version = version,
            selectionReason = "Reference candidate: ${window.kind.label}", knownPriceIncrement = priceIncrement,
        )
    }

    /**
     * Adaptive Profile B selection with hysteresis, user lock, manual override, point-in-time
     * windows and versioned audit. Only bars/trades closed at or before [nowMs] are visible.
     */
    fun adaptiveReference(
        bars: List<QuantBar>,
        trades: List<TradeEvent>,
        sessionDefinition: SessionDefinition,
        symbol: String,
        config: AdaptiveProfileConfig,
        nowMs: Long,
        previousState: AdaptiveSelectionState? = null,
        distributionOverride: VolumeDistributionMethod? = null,
    ): AdaptiveProfileResult {
        val visibleBars = bars.filter { it.closeTimeMs <= nowMs }.sortedBy { it.openTimeMs }
        val visibleTrades = trades.filter { it.timestampMs <= nowMs }.sortedBy { it.timestampMs }
        val distribution = distributionOverride ?: if (visibleTrades.isNotEmpty()) config.profile.distribution else if (config.profile.distribution == VolumeDistributionMethod.TRADE_EVENTS) VolumeDistributionMethod.OHLCV_UNIFORM_RANGE else config.profile.distribution
        val warnings = ArrayList<String>()
        val specs = candidateWindows(visibleBars, nowMs, sessionDefinition, config).toMutableList()
        val prevState = previousState
        val nextVersion = (prevState?.selectionVersion ?: 0L) + 1L

        // Ensure previous selection is always evaluated so hysteresis can keep it.
        prevState?.selectedWindow?.let { prev ->
            if (specs.none { it.windowId == prev.windowId }) specs.add(prev)
        }
        // Manual override or user lock may reference a fixed window id from available history if not pre-generated.
        val manualId = config.manualOverrideWindowId ?: config.userLockWindowId
        if (manualId != null && specs.none { it.windowId == manualId }) {
            specs.add(0, ProfileWindowSpec(manualId, "Pinned window $manualId", WindowKind.FIXED_RANGE, minOf(nowMs, visibleBars.maxOfOrNull { it.openTimeMs } ?: nowMs) - 24 * 60 * 60 * 1000L, nowMs))
        }

        // Every candidate sees the same bars, so the price step is read once, not once per window.
        val priceIncrement = inferTickSize(visibleBars.filter { it.hasRealVolume }, visibleTrades)
        val candidates = specs.map { spec ->
            val profile = referenceProfileForWindow(
                bars = visibleBars, trades = visibleTrades, window = spec, symbol = symbol, config = config.profile,
                nowMs = nowMs, version = nextVersion, distributionOverride = distribution,
                sessionId = sessionDefinition.id, sessionName = sessionDefinition.name, priceIncrement = priceIncrement,
            )
            val barsInWindow = visibleBars.count { it.openTimeMs >= spec.startMs && it.closeTimeMs <= min(spec.endMs, nowMs) }
            val enough = barsInWindow >= config.minBarsPerCandidate && profile.buckets.isNotEmpty()
            val stability = profile.stabilityScore
            val confidence = profile.confidence
            val kindBonus = when (spec.kind) {
                WindowKind.COMPOSITE -> 0.04
                WindowKind.ROLLING -> 0.03
                WindowKind.VOLATILITY_ADJUSTED -> 0.02
                WindowKind.REGIME_BASED -> 0.02
                WindowKind.PRIOR_SESSION -> 0.01
                else -> 0.0
            }
            ProfileCandidate(
                profile = profile, kind = spec.kind, barCount = barsInWindow, hasSufficientData = enough,
                score = if (enough) (0.6 * stability + 0.4 * confidence + kindBonus).coerceIn(0.0, 1.0) else 0.0,
                stabilityScore = stability, confidence = confidence,
            )
        }.sortedWith(compareByDescending<ProfileCandidate> { it.score }.thenBy { it.profile.windowId })

        val eligible = candidates.filter { it.hasSufficientData }
        val previousId = prevState?.selectedWindow?.windowId
        val bestChallenger = eligible.firstOrNull()
        val observations = (prevState?.observations ?: 0) + 1
        val hysteresis = config.hysteresis
        var transition: TransitionState
        var selected: ProfileCandidate?
        var reason: String
        var challengedWins = prevState?.consecutiveChallengerWins ?: 0
        var barsInCurrent = (prevState?.barsObservedInCurrent ?: 0) + 1
        var lastSwitchMs = prevState?.lastSwitchMs
        var locked = false
        var manual = false

        val manualCandidate = config.manualOverrideWindowId?.let { id -> candidates.firstOrNull { it.profile.windowId == id } }
        val lockCandidate = config.userLockWindowId?.let { id -> candidates.firstOrNull { it.profile.windowId == id } }
        when {
            config.manualOverrideWindowId != null && manualCandidate != null -> {
                selected = manualCandidate; manual = true; transition = TransitionState.MANUAL_OVERRIDE
                reason = "Manual override selected window ${manualCandidate.profile.windowId}; no future data used."
            }
            config.userLockWindowId != null && lockCandidate != null -> {
                selected = lockCandidate; locked = true; transition = TransitionState.LOCKED
                reason = "User lock holds window ${lockCandidate.profile.windowId}; adaptive switching disabled."
            }
            eligible.isEmpty() -> {
                selected = null
                transition = TransitionState.INSUFFICIENT_DATA
                reason = "No candidate window has enough point-in-time data (min bars ${config.minBarsPerCandidate})."
            }
            prevState?.selectedWindow == null || previousId == null -> {
                selected = bestChallenger
                transition = if (bestChallenger != null) TransitionState.STABLE else TransitionState.INSUFFICIENT_DATA
                reason = if (bestChallenger != null) "Initial selection: highest stability/confidence candidate (${bestChallenger.profile.windowId}, score ${fmt(bestChallenger.score)})." else "No eligible candidate."
                barsInCurrent = 0
            }
            else -> {
                val current = candidates.firstOrNull { it.profile.windowId == previousId }
                val currentEligible = current?.hasSufficientData == true
                val challenger = bestChallenger?.takeIf { it.profile.windowId != previousId }
                val withinCooldown = lastSwitchMs != null && nowMs - lastSwitchMs < hysteresis.cooldownMs
                val challengerBeats = challenger != null && current != null &&
                    challenger.stabilityScore >= hysteresis.minStabilityScore &&
                    challenger.score >= current.score + hysteresis.switchMargin &&
                    observations >= hysteresis.minObservations
                if (challengerBeats) challengedWins++ else if (challenger == null) challengedWins = 0
                if (!currentEligible && challenger != null) {
                    selected = challenger; transition = TransitionState.SWITCHED
                    reason = "Previous window lost data sufficiency; switched to ${challenger.profile.windowId}."
                    challengedWins = 0; barsInCurrent = 0; lastSwitchMs = nowMs
                } else if (challengerBeats && challengedWins >= hysteresis.challengeWinsRequired) {
                    if (withinCooldown || barsInCurrent < hysteresis.minBarsInCurrentSelection) {
                        selected = current; transition = TransitionState.COOLDOWN
                        val cw = challenger!!.profile.windowId
                        reason = "Challenger $cw passed score margin but switch suppressed by cooldown/min bars in current selection."
                    } else {
                        selected = challenger; transition = TransitionState.SWITCHED
                        val ch = challenger!!; val cu = current!!
                        reason = "Switched to ${ch.profile.windowId}: score ${fmt(ch.score)} exceeded current ${fmt(cu.score)} by >= margin ${hysteresis.switchMargin} for $challengedWins observation(s); stability ${fmt(ch.stabilityScore)}."
                        challengedWins = 0; barsInCurrent = 0; lastSwitchMs = nowMs
                    }
                } else {
                    selected = current
                    transition = if (challenger != null && challengerBeats) TransitionState.NO_CHANGE else TransitionState.STABLE
                    reason = if (challenger != null && challengerBeats) {
                        "Challenger ${challenger.profile.windowId} winning streak $challengedWins/${hysteresis.challengeWinsRequired}; holding $previousId (hysteresis)."
                    } else {
                        "Holding $previousId; challenger did not beat current score by margin ${hysteresis.switchMargin} or stability < ${hysteresis.minStabilityScore}."
                    }
                }
            }
        }

        val selectedProfile = selected?.profile?.copy(
            selectionReason = reason,
            previousSelectionId = previousId,
            proposedSelectionId = bestChallenger?.profile?.windowId,
            transition = transition,
            locked = locked,
            manualOverride = manual,
            version = nextVersion,
            developing = false,
        )
        val auditEntry = ProfileSelectionAudit(
            version = nextVersion, timestampMs = nowMs, previousSelectionId = previousId,
            proposedSelectionId = bestChallenger?.profile?.windowId,
            selectedSelectionId = selectedProfile?.windowId,
            selectionReason = reason,
            stabilityScore = selected?.stabilityScore ?: 0.0,
            confidence = selected?.confidence ?: 0.0,
            transition = transition, inputsFingerprint = QuantMath.stableId("fpB", symbol, nowMs, visibleBars.size, visibleTrades.size, specString(config)),
            rule = "Point-in-time candidates; hysteresis requires minObservations=${hysteresis.minObservations}, stability>=${hysteresis.minStabilityScore}, score margin>=${hysteresis.switchMargin}, cooldownMs=${hysteresis.cooldownMs}, ${hysteresis.challengeWinsRequired} consecutive wins; lock/override respected.",
            locked = locked, manualOverride = manual,
        )
        val finalProfile = selectedProfile?.copy(audit = (prevState?.audit ?: emptyList()).takeLast(79) + auditEntry)
        val state = AdaptiveSelectionState(
            selectedWindow = selected?.let { ProfileWindowSpec(it.profile.windowId, it.profile.windowLabel, it.kind, it.profile.windowStartMs, it.profile.windowEndMs) },
            selectedCandidateKind = selected?.kind,
            selectionVersion = nextVersion, observations = observations,
            barsObservedInCurrent = barsInCurrent, consecutiveChallengerWins = challengedWins,
            lastSwitchMs = lastSwitchMs, locked = locked, manualOverride = manual,
            audit = (prevState?.audit ?: emptyList()).takeLast(79) + auditEntry,
        )
        if (distribution == VolumeDistributionMethod.OHLCV_UNIFORM_RANGE) warnings.add("Profile B candidates use OHLCV volume-distribution approximation.")
        if (eligible.isEmpty()) warnings.add("Insufficient point-in-time bars for all reference windows; Profile B is INSUFFICIENT_DATA.")
        return AdaptiveProfileResult(profile = finalProfile, candidates = candidates, state = state, auditEntry = auditEntry, warnings = warnings, computedAtMs = nowMs)
    }

    fun candidateWindows(
        visibleBars: List<QuantBar>,
        nowMs: Long,
        sessionDefinition: SessionDefinition,
        config: AdaptiveProfileConfig,
    ): List<ProfileWindowSpec> {
        val out = ArrayList<ProfileWindowSpec>()
        val completed = SessionCalendar.completedWindowsBefore(sessionDefinition, nowMs, min(config.maxCandidateSessionsLookback, max(config.priorSessionsCount, config.compositeSessionCount)))
        for ((idx, w) in completed.take(config.priorSessionsCount).withIndex()) {
            out.add(ProfileWindowSpec("prior-${w.sessionId}-${w.localDate}", "Prior session ${w.localDate}", WindowKind.PRIOR_SESSION, w.startMs, w.endMs))
        }
        if (visibleBars.isNotEmpty() && config.rollingWindowMs > 0) {
            val lastClose = visibleBars.last().closeTimeMs
            val rollingStart = maxOf(visibleBars.first().openTimeMs, lastClose - config.rollingWindowMs)
            out.add(ProfileWindowSpec("rolling-$rollingStart-$lastClose", "Rolling ${config.rollingWindowMs / 60000L}m", WindowKind.ROLLING, rollingStart, lastClose))
        }
        if (completed.size >= 2) {
            val n = min(config.compositeSessionCount, completed.size)
            val compositeWindows = completed.take(n)
            out.add(
                ProfileWindowSpec(
                    "composite-$n-${compositeWindows.first().localDate}",
                    "Composite last $n sessions",
                    WindowKind.COMPOSITE,
                    compositeWindows.minOf { it.startMs },
                    compositeWindows.maxOf { it.endMs },
                ),
            )
        }
        if (config.fixedStartMs != null && config.fixedEndMs != null && config.fixedStartMs < config.fixedEndMs && config.fixedStartMs < nowMs) {
            out.add(ProfileWindowSpec("fixed-${config.fixedStartMs}-${config.fixedEndMs}", "Fixed reference range", WindowKind.FIXED_RANGE, config.fixedStartMs, min(config.fixedEndMs, nowMs)))
        }
        if (visibleBars.size >= config.volatilityWindowBars + 2) {
            val recent = visibleBars.takeLast(config.volatilityWindowBars)
            val returns = recent.map { b -> if (b.open > BigDecimal.ZERO) b.close.subtract(b.open).abs().divide(b.open, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else 0.0 }
            val avgBps = returns.average()
            val ratio = (avgBps / config.volatilityReferenceBps.coerceAtLeast(0.0001)).coerceIn(0.5, 3.0)
            val baseMs = config.rollingWindowMs.coerceAtLeast(60_000L)
            val adjustedMs = (baseMs / ratio).toLong().coerceAtLeast(60_000L)
            val end = visibleBars.last().closeTimeMs
            out.add(ProfileWindowSpec("voladj-$adjustedMs-${end / 60000L}", "Volatility-adjusted ${adjustedMs / 60000L}m (ratio ${"%.2f".format(Locale.ROOT, ratio)})", WindowKind.VOLATILITY_ADJUSTED, max(visibleBars.first().openTimeMs, end - adjustedMs), end))
        }
        if (completed.isNotEmpty()) {
            val regime = config.regime.uppercase()
            val sessions = when {
                regime.contains("TREND") -> max(1, config.compositeSessionCount / 2)
                regime.contains("RANGE") || regime.contains("VOLATILE") -> config.compositeSessionCount
                else -> config.priorSessionsCount.coerceAtLeast(1)
            }
            val chosen = completed.take(sessions.coerceIn(1, completed.size))
            out.add(
                ProfileWindowSpec(
                    "regime-${regime.lowercase()}-${chosen.size}-${chosen.first().localDate}",
                    "Regime ($regime) last ${chosen.size} session(s)", WindowKind.REGIME_BASED,
                    chosen.minOf { it.startMs }, chosen.maxOf { it.endMs },
                ),
            )
        }
        return out
    }

    private fun buildProfile(
        mode: ProfileMode,
        symbol: String,
        sessionId: String?,
        sessionName: String?,
        windowId: String,
        windowLabel: String,
        windowStartMs: Long,
        windowEndMs: Long,
        bars: List<QuantBar>,
        trades: List<TradeEvent>,
        config: ProfileConfig,
        distribution: VolumeDistributionMethod,
        nowMs: Long,
        pointInTimeWindowEnd: Long,
        version: Long,
        selectionReason: String,
        knownPriceIncrement: BigDecimal? = null,
    ): VolumeProfile {
        val volumeAbsentBars = bars.count { !it.hasRealVolume }
        @Suppress("NAME_SHADOWING")
        val bars = if (volumeAbsentBars == 0) bars else bars.filter { it.hasRealVolume }
        val effectiveEnd = min(min(windowEndMs, pointInTimeWindowEnd), nowMs)
        val bucketSize = config.bucketTicks.toLong().let { tickCount ->
            // Bucket width is derived from bar price granularity when buckets are constructed; tick size is passed via provenance-free price step.
            BigDecimal.ONE
        }
        // Derive tick size from price decimals: trade/bar prices are quantized by instrument spec; bucket width uses the smallest positive
        // price increment observed if no explicit tick is supplied. ProfileConfig.bucketTicks scales that increment.
        val priceIncrement = knownPriceIncrement ?: inferTickSize(bars, trades)
        val warnings = LinkedHashSet<String>()
        if (volumeAbsentBars > 0) warnings.add(VOLUME_ABSENT_WARNING)
        val approximation = distribution == VolumeDistributionMethod.OHLCV_UNIFORM_RANGE
        val bucketsMap = java.util.TreeMap<BigDecimal, MutableBucket>()
        val visibleTrades = trades.filter { it.timestampMs in windowStartMs until effectiveEnd }
        val visibleBars = bars.filter { it.openTimeMs >= windowStartMs && it.closeTimeMs <= effectiveEnd && it.closeTimeMs <= nowMs }
        val unclosedExcluded = bars.count { it.openTimeMs >= windowStartMs && it.openTimeMs < effectiveEnd && it.closeTimeMs > effectiveEnd }
        if (unclosedExcluded > 0) warnings.add("$unclosedExcluded unclosed bar(s) at/beyond evaluation time excluded (no intrabar lookahead).")
        var total = BigDecimal.ZERO
        if (distribution == VolumeDistributionMethod.TRADE_EVENTS && visibleTrades.isNotEmpty()) {
            val width = priceIncrement.multiply(BigDecimal(config.bucketTicks))
            for (t in visibleTrades) {
                val low = QuantMath.floorToTick(t.price, width)
                val b = bucketsMap.getOrPut(low) { MutableBucket(low, low.add(width)) }
                b.volume = b.volume.add(t.quantity)
                b.tradeCount++
                when (t.aggressorSide) {
                    AggressorSide.BUY -> { b.buyVolume = b.buyVolume.add(t.quantity); b.delta = b.delta.add(t.quantity) }
                    AggressorSide.SELL -> { b.sellVolume = b.sellVolume.add(t.quantity); b.delta = b.delta.subtract(t.quantity) }
                    AggressorSide.UNKNOWN -> Unit
                }
                total = total.add(t.quantity)
            }
        } else {
            if (distribution == VolumeDistributionMethod.TRADE_EVENTS && trades.isNotEmpty() && visibleTrades.isEmpty()) warnings.add("Trade events exist but none fall inside the point-in-time window; falling back to no data.")
            if (visibleBars.isEmpty()) warnings.add("No closed bars/trades inside the point-in-time window.")
            val width = priceIncrement.multiply(BigDecimal(config.bucketTicks))
            for (bar in visibleBars) {
                if (bar.volume <= BigDecimal.ZERO) continue
                val lowTick = QuantMath.floorToTick(bar.low, width)
                val highTick = QuantMath.floorToTick(bar.high, width)
                val steps = highTick.subtract(lowTick).divide(width, 0, RoundingMode.HALF_UP).toInt().coerceAtLeast(0)
                val cappedSteps = steps.coerceAtMost(config.maxTicksPerBar - 1)
                val actualWidth = if (steps > cappedSteps) highTick.subtract(lowTick) else width.multiply(BigDecimal(cappedSteps + 1))
                val per = if (steps > cappedSteps) {
                    warnings.add("Bar range exceeds maxTicksPerBar=${config.maxTicksPerBar}; volume distributed over capped range (approximation).")
                    bar.volume.divide(BigDecimal(cappedSteps + 1), QuantMath.MC)
                } else {
                    bar.volume.divide(BigDecimal(cappedSteps + 1), QuantMath.MC)
                }
                for (i in 0..cappedSteps) {
                    val low = if (steps > cappedSteps) lowTick.add(actualWidth.multiply(BigDecimal(i)).divide(BigDecimal(cappedSteps + 1), QuantMath.MC)) else lowTick.add(width.multiply(BigDecimal(i)))
                    val high = if (steps > cappedSteps) low.add(actualWidth.divide(BigDecimal(cappedSteps + 1), QuantMath.MC)) else low.add(width)
                    val key = low
                    val b = bucketsMap.getOrPut(key) { MutableBucket(low, high) }
                    b.volume = b.volume.add(per)
                    b.tradeCount += 1
                }
                total = total.add(bar.volume)
            }
        }
        if (bucketsMap.size > config.maxBuckets) warnings.add("Profile has ${bucketsMap.size} buckets, exceeding maxBuckets=${config.maxBuckets}; truncated for display/bounds. POC/VA calculations use all buckets.")
        val totalBuckets = bucketsMap.values.toList()
        val avgVol = if (totalBuckets.isEmpty()) BigDecimal.ZERO else total.divide(BigDecimal(totalBuckets.size), QuantMath.MC)
        val levels = computeValueArea(totalBuckets, config, avgVol)
        val buckets = totalBuckets.takeLast(config.maxBuckets).map { b ->
            ProfileBucket(
                priceLow = b.low, priceHigh = b.high, mid = b.low.add(b.high).divide(BigDecimal(2), QuantMath.MC),
                volume = b.volume, buyVolume = b.buyVolume, sellVolume = b.sellVolume, delta = b.delta,
                tradeCount = b.tradeCount, approximation = approximation,
            )
        }
        val stability = computeStability(levels, totalBuckets)
        val dataFactor = (visibleBars.size + visibleTrades.size).toDouble().let { n -> (n / 30.0).coerceIn(0.0, 1.0) }
        val qualityFactor = if (approximation) 0.75 else 1.0
        val confidence = (0.5 * stability + 0.5 * dataFactor) * qualityFactor
        val provenance = (visibleBars.map { it.provenance } + visibleTrades.map { it.provenance }).distinctBy { "${it.providerId}|${it.feedId}" }
        val sessionHigh = visibleBars.maxOfOrNull { it.high } ?: visibleTrades.maxOfOrNull { it.price }
        val sessionLow = visibleBars.minOfOrNull { it.low } ?: visibleTrades.minOfOrNull { it.price }
        val id = QuantMath.stableId("prof", mode.name, symbol, windowId, effectiveEnd, version, total.stripTrailingZeros().toPlainString(), levels.poc ?: "")
        val locked = false
        return VolumeProfile(
            profileId = id, mode = mode, symbol = symbol, sessionId = sessionId, sessionName = sessionName,
            windowId = windowId, windowLabel = windowLabel, windowStartMs = windowStartMs, windowEndMs = windowEndMs,
            computedAtMs = nowMs, buckets = buckets, poc = levels.poc, vah = levels.vah, valLevel = levels.valLevel,
            hvn = levels.hvn, lvn = levels.lvn, totalVolume = total, sessionHigh = sessionHigh, sessionLow = sessionLow,
            valueAreaPct = config.valueAreaPct, developing = mode == ProfileMode.ACTIVE_SESSION_DEVELOPING,
            approximation = approximation, approximationNote = if (approximation) APPROX_NOTE else null,
            selectionReason = selectionReason, stabilityScore = stability, confidence = confidence,
            previousSelectionId = null, proposedSelectionId = null, transition = TransitionState.STABLE,
            locked = locked, manualOverride = false, version = version, audit = emptyList(),
            migration = ProfileMigration(null, null, null, null, null, null, "UNKNOWN", ValueState.UNKNOWN, "No previous profile for comparison."),
            provenance = provenance, warnings = warnings.toList(), config = config,
        )
    }

    private data class MutableBucket(val low: BigDecimal, val high: BigDecimal) {
        var volume: BigDecimal = BigDecimal.ZERO
        var buyVolume: BigDecimal = BigDecimal.ZERO
        var sellVolume: BigDecimal = BigDecimal.ZERO
        var delta: BigDecimal = BigDecimal.ZERO
        var tradeCount: Int = 0
    }

    private fun inferTickSize(bars: List<QuantBar>, trades: List<TradeEvent>): BigDecimal {
        val samples = ArrayList<BigDecimal>()
        trades.forEach { samples.add(it.price) }
        bars.forEach { samples.add(it.high); samples.add(it.low); samples.add(it.close); samples.add(it.open) }
        var minIncrement: BigDecimal? = null
        val sortedUnique = samples.map { it.stripTrailingZeros() }.distinct().sorted()
        for (i in 1 until sortedUnique.size) {
            val diff = sortedUnique[i].subtract(sortedUnique[i - 1]).abs()
            if (diff > BigDecimal.ZERO && (minIncrement == null || diff < minIncrement)) minIncrement = diff
        }
        return minIncrement ?: BigDecimal("0.0001")
    }

    private data class Levels(val poc: BigDecimal?, val vah: BigDecimal?, val valLevel: BigDecimal?, val hvn: List<BigDecimal>, val lvn: List<BigDecimal>)

    private fun computeValueArea(buckets: List<MutableBucket>, config: ProfileConfig, avgVol: BigDecimal): Levels {
        if (buckets.isEmpty()) return Levels(null, null, null, emptyList(), emptyList())
        // POC: highest volume, tie broken by lower price for determinism.
        val pocIdx = buckets.indices.maxWithOrNull(compareBy<Int> { buckets[it].volume }.thenByDescending { buckets[it].low }) ?: 0
        val total = buckets.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
        val target = total.multiply(BigDecimal.valueOf(config.valueAreaPct / 100.0), QuantMath.MC)
        var lo = pocIdx; var hi = pocIdx
        var acc = buckets[pocIdx].volume
        while (acc < target && (lo > 0 || hi < buckets.lastIndex)) {
            val up = if (hi < buckets.lastIndex) buckets[hi + 1].volume else null
            val down = if (lo > 0) buckets[lo - 1].volume else null
            when {
                up == null && down == null -> break
                up == null -> { lo--; acc = acc.add(buckets[lo].volume) }
                down == null -> { hi++; acc = acc.add(buckets[hi].volume) }
                up >= down -> { hi++; acc = acc.add(buckets[hi].volume) }
                else -> { lo--; acc = acc.add(buckets[lo].volume) }
            }
        }
        val vah = buckets[hi].high
        val valLevel = buckets[lo].low
        val hvn = ArrayList<BigDecimal>()
        val lvn = ArrayList<BigDecimal>()
        for (i in buckets.indices) {
            val v = buckets[i].volume
            val prev = if (i > 0) buckets[i - 1].volume else null
            val next = if (i < buckets.lastIndex) buckets[i + 1].volume else null
            val peak = (prev == null || v >= prev) && (next == null || v >= next)
            val valley = (prev == null || v <= prev) && (next == null || v <= next)
            if (peak && avgVol > BigDecimal.ZERO && v.toDouble() >= avgVol.toDouble() * config.hvnThreshold) hvn.add(buckets[i].low.add(buckets[i].high).divide(BigDecimal(2), QuantMath.MC))
            if (valley && avgVol > BigDecimal.ZERO && v.toDouble() <= avgVol.toDouble() * config.lvnThreshold) lvn.add(buckets[i].low.add(buckets[i].high).divide(BigDecimal(2), QuantMath.MC))
        }
        return Levels(buckets[pocIdx].low.add(buckets[pocIdx].high).divide(BigDecimal(2), QuantMath.MC), vah, valLevel, hvn, lvn)
    }

    private fun computeStability(levels: Levels, buckets: List<MutableBucket>): Double {
        if (buckets.isEmpty() || levels.poc == null) return 0.0
        // Stability from concentration around POC and value-area share of total volume.
        val total = buckets.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
        val pocBucket = buckets.firstOrNull { levels.poc >= it.low && levels.poc <= it.high }
        if (total <= BigDecimal.ZERO || pocBucket == null) return 0.0
        val topShare = pocBucket.volume.divide(total, QuantMath.MC).toDouble()
        val inValue = buckets.filter { it.low >= (levels.valLevel ?: it.low) && it.high <= (levels.vah ?: it.high) }.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
        val valueShare = inValue.divide(total, QuantMath.MC).toDouble()
        // Normalize: high POC share (>= 15%) and value share (>= 60%) indicate a stable distribution.
        val pocScore = (topShare / 0.15).coerceIn(0.0, 1.0)
        val valueScore = (valueShare / 0.60).coerceIn(0.0, 1.0)
        return (0.45 * pocScore + 0.55 * valueScore).coerceIn(0.0, 1.0)
    }

    fun computeMigration(previous: VolumeProfile?, current: VolumeProfile, bars: List<QuantBar>, nowMs: Long): ProfileMigration {
        val pp = previous?.poc; val pvah = previous?.vah; val pval = previous?.valLevel
        if (previous == null || pp == null || pvah == null || pval == null || current.poc == null) {
            return ProfileMigration(pp, pvah, pval, null, null, null, "UNKNOWN", ValueState.UNKNOWN, "No previous profile for migration comparison.")
        }
        val close = bars.filter { it.closeTimeMs <= nowMs }.maxByOrNull { it.closeTimeMs }?.close
        val pocShift = current.poc.subtract(pp)
        val vahShift = current.vah?.subtract(pvah)
        val valShift = current.valLevel?.subtract(pval)
        val direction = when { pocShift > BigDecimal.ZERO -> "UP"; pocShift < BigDecimal.ZERO -> "DOWN"; else -> "FLAT" }
        val valueState = when {
            close == null -> ValueState.UNKNOWN
            close > pvah && current.valLevel != null && current.valLevel >= pvah -> ValueState.ACCEPTED_ABOVE
            close < pval && current.vah != null && current.vah <= pval -> ValueState.ACCEPTED_BELOW
            close > pvah -> ValueState.REJECTED_ABOVE
            close < pval -> ValueState.REJECTED_BELOW
            close >= pval && close <= pvah -> ValueState.INSIDE_VALUE
            else -> ValueState.UNKNOWN
        }
        val note = when (valueState) {
            ValueState.ACCEPTED_ABOVE -> "Price closed above prior VAH and developing value migrated above prior VAH: value acceptance higher (descriptive)."
            ValueState.ACCEPTED_BELOW -> "Price closed below prior VAL and developing value migrated below prior VAL: value acceptance lower (descriptive)."
            ValueState.REJECTED_ABOVE -> "Price closed above prior VAH but developing value has not fully migrated: potential rejection (unconfirmed)."
            ValueState.REJECTED_BELOW -> "Price closed below prior VAL but developing value has not fully migrated: potential rejection (unconfirmed)."
            ValueState.INSIDE_VALUE -> "Price remains inside the prior value area."
            ValueState.UNKNOWN -> "No closed price available."
        }
        return ProfileMigration(pp, pvah, pval, pocShift, vahShift, valShift, direction, valueState, note)
    }

    fun computeConfluence(a: VolumeProfile, b: VolumeProfile, config: ConfluenceConfig, tickSize: BigDecimal, structureDirection: Int = 0): ProfileConfluence {
        require(tickSize > BigDecimal.ZERO)
        val notes = ArrayList<String>()
        if (a.isEmpty || b.isEmpty || a.poc == null || b.poc == null) {
            return ProfileConfluence(false, 0.0, null, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false, "UNKNOWN", parameters(config, tickSize), listOf("One or both profiles are empty; confluence cannot be computed."))
        }
        val pocDiff = a.poc.subtract(b.poc).abs()
        val pocTicks = pocDiff.divide(tickSize, QuantMath.MC).toDouble()
        val pocScore = (1.0 - (pocTicks / config.pocProximityTicks.coerceAtLeast(1))).coerceIn(0.0, 1.0)
        val hvnOverlap = overlapScore(a.hvn, b.hvn, tickSize, config.overlapToleranceTicks)
        val lvnAlignment = overlapScore(a.lvn, b.lvn, tickSize, config.overlapToleranceTicks)
        val valueOverlapPct = rangeOverlapPct(a.valLevel, a.vah, b.valLevel, b.vah)
        val widths = listOfNotNull(a.valLevel?.let { l -> a.vah?.subtract(l)?.abs() }, b.valLevel?.let { l -> b.vah?.subtract(l)?.abs() })
        val avgValWidth = if (widths.isEmpty()) null else widths.reduce { x, y -> x.add(y) }.divide(BigDecimal(widths.size), QuantMath.MC)
        val divergencePct = if (avgValWidth != null && avgValWidth > BigDecimal.ZERO) pocDiff.divide(avgValWidth, QuantMath.MC).multiply(BigDecimal(100)).toDouble().coerceIn(0.0, 100.0) else 100.0
        val divergenceScore = (1.0 - divergencePct / 100.0).coerceIn(0.0, 1.0)
        val migrationAgreement = when {
            a.migration.direction == "UNKNOWN" || b.migration.direction == "UNKNOWN" -> 0.5
            a.migration.direction == b.migration.direction -> 1.0
            a.migration.direction == "FLAT" || b.migration.direction == "FLAT" -> 0.6
            else -> 0.0
        }
        val biasA = valueBias(a)
        val biasB = valueBias(b)
        val structuralConfluence = biasA == biasB && (structureDirection == 0 || (structureDirection > 0 && biasA == "BULLISH") || (structureDirection < 0 && biasA == "BEARISH"))
        val w = config.weights
        val totalWeight = w.total.takeIf { it > 0.0 } ?: 1.0
        val score = ((pocScore * w.pocProximity + (hvnOverlap / 100.0) * w.hvnOverlap + lvnAlignment * w.lvnAlignment +
            (valueOverlapPct / 100.0) * w.valueAreaOverlap + divergenceScore * w.profileDivergence + migrationAgreement * w.migrationAgreement) / totalWeight).coerceIn(0.0, 1.0)
        val has = score >= config.minConfluenceScore && pocTicks <= config.pocProximityTicks && valueOverlapPct >= 40.0
        if (!has) notes.add("Confluence threshold not met (score ${fmt(score)} < ${config.minConfluenceScore}, POC distance ${fmt(pocTicks)} ticks, value overlap ${fmt(valueOverlapPct)}%).")
        return ProfileConfluence(
            hasConfluence = has, totalScore = score, pocProximityTicks = pocTicks, pocProximityScore = pocScore,
            hvnOverlapPct = hvnOverlap, lvnAlignmentScore = lvnAlignment, valueAreaOverlapPct = valueOverlapPct,
            divergencePct = divergencePct, migrationAgreementScore = migrationAgreement,
            structuralConfluence = structuralConfluence,
            structuralBias = if (biasA == biasB) biasA else "MIXED",
            parameters = parameters(config, tickSize), notes = notes,
        )
    }

    fun valueBias(profile: VolumeProfile, referencePrice: BigDecimal? = null): String {
        val price = referencePrice
        if (price != null && profile.poc != null) {
            val vah = profile.vah; val valLevel = profile.valLevel
            return when {
                vah != null && price > vah && price >= profile.poc -> "BULLISH"
                valLevel != null && price < valLevel && price <= profile.poc -> "BEARISH"
                else -> "NEUTRAL"
            }
        }
        val direction = profile.migration.direction
        return when {
            profile.migration.valueState == ValueState.ACCEPTED_ABOVE || direction == "UP" -> "BULLISH"
            profile.migration.valueState == ValueState.ACCEPTED_BELOW || direction == "DOWN" -> "BEARISH"
            else -> "NEUTRAL"
        }
    }

    private fun overlapScore(a: List<BigDecimal>, b: List<BigDecimal>, tick: BigDecimal, toleranceTicks: Int): Double {
        if (a.isEmpty() && b.isEmpty()) return 0.5
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val tol = tick.multiply(BigDecimal(toleranceTicks.coerceAtLeast(0)))
        val matches = a.count { x -> b.any { y -> x.subtract(y).abs() <= tol } }
        val union = a.size + b.size - matches
        return if (union <= 0) 0.0 else matches.toDouble() / union
    }

    private fun rangeOverlapPct(aLow: BigDecimal?, aHigh: BigDecimal?, bLow: BigDecimal?, bHigh: BigDecimal?): Double {
        if (aLow == null || aHigh == null || bLow == null || bHigh == null) return 0.0
        val lo = QuantMath.max(aLow, bLow); val hi = QuantMath.min(aHigh, bHigh)
        val overlap = if (hi > lo) hi.subtract(lo) else BigDecimal.ZERO
        val unionHi = QuantMath.max(aHigh, bHigh); val unionLo = QuantMath.min(aLow, bLow)
        val union = unionHi.subtract(unionLo)
        return if (union <= BigDecimal.ZERO) 0.0 else overlap.divide(union, QuantMath.MC).multiply(BigDecimal(100)).toDouble().coerceIn(0.0, 100.0)
    }

    private fun parameters(config: ConfluenceConfig, tickSize: BigDecimal): Map<String, String> = mapOf(
        "pocProximityTicks" to config.pocProximityTicks.toString(),
        "overlapToleranceTicks" to config.overlapToleranceTicks.toString(),
        "minConfluenceScore" to config.minConfluenceScore.toString(),
        "tickSize" to tickSize.toPlainString(),
        "weights" to "poc=${config.weights.pocProximity},hvn=${config.weights.hvnOverlap},lvn=${config.weights.lvnAlignment},va=${config.weights.valueAreaOverlap},div=${config.weights.profileDivergence},mig=${config.weights.migrationAgreement}",
    )

    private fun specString(config: AdaptiveProfileConfig): String = "${config.priorSessionsCount}|${config.rollingWindowMs}|${config.compositeSessionCount}|${config.regime}|${config.hysteresis}"
    private fun fmt(d: Double): String = "%.3f".format(Locale.ROOT, d)
}
