package com.fot.core.p23.v3

import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.quant.QuantMarketType
import java.util.Locale

enum class TemplateFitStatus { COMPATIBLE, INCOMPATIBLE, UNKNOWN }

/** Historical/OOS evidence supplied explicitly. Absent or small samples are never invented. */
data class HistoricalValidationEvidence(
    val templateId: String,
    val oosTrades: Int,
    val verdict: String,
    val coverage: Double = 1.0,
    val note: String = "",
)

data class ResolverContext(
    val market: QuantMarketType,
    val instrument: String,
    val timeframe: String,
    val session: String,
    val volatilityRegime: String = "UNKNOWN",
    val trendRegime: String = "UNKNOWN",
    val streamState: StreamState,
    val dataQuality: DataQualityState,
    val availableEngines: Set<String> = EngineVersions.implementedEngines,
    val userSelectedProfile: String? = null,
    val strategyConstraints: Map<String, String> = emptyMap(),
    val historicalEvidence: Map<String, HistoricalValidationEvidence> = emptyMap(),
)

data class ParameterRecommendation(
    val key: String,
    val currentValue: Double,
    val recommendedValue: Double,
    val min: Double,
    val max: Double,
    val reason: String,
    val bounded: Boolean = true,
)

data class TemplateRecommendation(
    val templateId: String,
    val name: String,
    val family: TemplateFamily,
    val fitStatus: TemplateFitStatus,
    val suitabilityScore: Double?,
    val dimensions: Map<String, Double>,
    val reasons: List<String>,
    val missingDependencies: List<String>,
    val dataLimitations: List<String>,
    val confidenceLimitations: List<String>,
    val parameterRecommendations: List<ParameterRecommendation>,
    val scoreLabel: String = "Template fit suitability score only; not probability of profit.",
)

data class TemplateResolutionReport(
    val contextSummary: List<String>,
    val recommendedTemplateId: String?,
    val recommendations: List<TemplateRecommendation>,
    val compatibleIds: List<String>,
    val incompatibleIds: List<String>,
    val unknownIds: List<String>,
    val missingDependencies: Map<String, List<String>>,
    val explicitConfirmationRequired: Boolean = true,
    val autoApplied: Boolean = false,
    val note: String = "Resolver never silently applies a template. Scores are evidence-based suitability only, not probability of profit. UNKNOWN means evidence is insufficient.",
)

/**
 * Context-aware, explainable template resolver. Hard incompatibilities (market, timeframe,
 * unavailable engine, risk block) are separated from evidence-based suitability. If historical/OOS
 * evidence is missing or too small the fit status is UNKNOWN and no template is recommended.
 */
class TemplateIntelligenceResolver {
    fun resolveFor(registry: UnifiedTemplateRegistry, context: ResolverContext): TemplateResolutionReport =
        resolve(registry.all(), context)

    fun resolve(templates: List<UnifiedTemplate>, context: ResolverContext): TemplateResolutionReport {
        val recommendations = templates.map { evaluate(it, context) }.sortedWith(
            compareByDescending<TemplateRecommendation> { it.fitStatus == TemplateFitStatus.COMPATIBLE }
                .thenByDescending { it.suitabilityScore ?: -1.0 }
                .thenBy { it.templateId },
        )
        val compatible = recommendations.filter { it.fitStatus == TemplateFitStatus.COMPATIBLE }
        val recommended = compatible.firstOrNull()?.templateId
        val missing = recommendations.mapNotNull { r -> r.missingDependencies.takeIf { it.isNotEmpty() }?.let { r.templateId to it } }.toMap()
        val summary = listOf(
            "Market=${context.market.name}",
            "Instrument=${context.instrument}",
            "Timeframe=${context.timeframe}",
            "Session=${context.session}",
            "TrendRegime=${context.trendRegime}",
            "VolatilityRegime=${context.volatilityRegime}",
            "StreamState=${context.streamState.name}",
            "DataQuality=${context.dataQuality.name}",
            "AvailableEngines=${context.availableEngines.size}",
            "HistoricalEvidence=${context.historicalEvidence.size} template record(s)",
        )
        return TemplateResolutionReport(
            contextSummary = summary,
            recommendedTemplateId = recommended,
            recommendations = recommendations,
            compatibleIds = compatible.map { it.templateId },
            incompatibleIds = recommendations.filter { it.fitStatus == TemplateFitStatus.INCOMPATIBLE }.map { it.templateId },
            unknownIds = recommendations.filter { it.fitStatus == TemplateFitStatus.UNKNOWN }.map { it.templateId },
            missingDependencies = missing,
            explicitConfirmationRequired = true,
            autoApplied = false,
        )
    }

    private fun evaluate(t: UnifiedTemplate, ctx: ResolverContext): TemplateRecommendation {
        val reasons = ArrayList<String>()
        val missingDeps = ArrayList<String>()
        val dataLimitations = ArrayList<String>()
        val confidenceLimitations = ArrayList<String>()
        val dims = LinkedHashMap<String, Double>()

        // 1. Market compatibility (hard).
        val marketOk = ctx.market in t.marketCompatibility
        if (marketOk) {
            reasons.add("Market ${ctx.market.name} is in template market compatibility.")
            dims["marketCompatibility"] = 1.0
        } else {
            reasons.add("INCOMPATIBLE: template supports ${t.marketCompatibility.joinToString { it.name }}, not ${ctx.market.name}.")
            dims["marketCompatibility"] = 0.0
        }

        // 2. Timeframe compatibility (hard).
        val timeframeOk = t.timeframeCompatibility.any { it.equals("ALL", true) || it.equals(ctx.timeframe, true) }
        if (timeframeOk) {
            reasons.add("Timeframe ${ctx.timeframe} is compatible.")
            dims["timeframeCompatibility"] = 1.0
        } else {
            reasons.add("INCOMPATIBLE: timeframe ${ctx.timeframe} is not in template compatibility ${t.timeframeCompatibility.joinToString()}.")
            dims["timeframeCompatibility"] = 0.0
        }

        // 3. Engine availability (hard).
        t.engineDependencies.forEach { dep ->
            val token = dep.substringBefore(" (").trim()
            val available = ctx.availableEngines.any { e -> e.equals(token, true) || dep.contains(e, true) }
            if (!available) missingDeps.add(dep)
        }
        val enginesOk = missingDeps.isEmpty()
        dims["engineAvailability"] = if (enginesOk) 1.0 else (t.engineDependencies.size - missingDeps.size).toDouble() / t.engineDependencies.size.coerceAtLeast(1)
        if (enginesOk) reasons.add("All ${t.engineDependencies.size} required engines are available.") else reasons.add("INCOMPATIBLE: missing engine dependencies: ${missingDeps.joinToString()}.")

        // 4. Risk constraints (hard block when explicitly BLOCKED).
        val riskBlocked = ctx.strategyConstraints["riskPolicy"]?.uppercase()?.contains("BLOCK") == true ||
            ctx.strategyConstraints["riskStatus"]?.uppercase() == "BLOCKED"
        val riskDim = when {
            riskBlocked -> 0.0
            ctx.strategyConstraints.isEmpty() -> 0.7
            else -> 1.0
        }
        dims["riskCompatibility"] = riskDim
        if (riskBlocked) {
            reasons.add("INCOMPATIBLE: Risk constraints are BLOCKED; resolver cannot override Risk Engine.")
        } else if (ctx.strategyConstraints.isEmpty()) {
            confidenceLimitations.add("No strategy/risk constraints supplied; risk compatibility not verified (0.7 placeholder dimension, not approval).")
        } else {
            reasons.add("Template risk constraints are research/paper only and do not conflict with supplied risk constraints.")
        }

        // 5. Data compatibility (soft limitation, or UNKNOWN when data unavailable).
        val synthetic = ctx.streamState == StreamState.SYNTHETIC
        val dataDim = when (ctx.streamState) {
            StreamState.LIVE, StreamState.HISTORICAL -> 1.0
            StreamState.SYNTHETIC -> 0.6
            StreamState.DEGRADED, StreamState.STALE -> 0.35
            StreamState.UNAVAILABLE, StreamState.NOT_CONFIGURED, StreamState.BLOCKED -> 0.0
        }
        dims["dataCompatibility"] = dataDim
        if (synthetic) dataLimitations.add("SYNTHETIC fixture stream: research/replay mechanics only; never live market data.")
        if (ctx.streamState == StreamState.STALE) dataLimitations.add("Stream is STALE; new decisions should wait for fresh data.")
        if (ctx.streamState in setOf(StreamState.UNAVAILABLE, StreamState.NOT_CONFIGURED, StreamState.BLOCKED)) {
            dataLimitations.add("StreamState=${ctx.streamState.name}; template evaluation lacks usable data.")
        }
        val needsTrades = t.dataRequirements.any { it.contains("trade", true) && !it.contains("bar", true) } ||
            t.family in setOf(TemplateFamily.FOOTPRINT, TemplateFamily.BIG_TRADE, TemplateFamily.LIQUIDITY) ||
            t.institutionalTemplate != null
        if (needsTrades && synthetic) {
            dataLimitations.add(
                if (t.family == TemplateFamily.BIG_TRADE || t.strategyConfiguration["expectedBigTradeMode"] == "FOREX_PROXY_MODE") {
                    "No genuine trade stream: FOREX proxy mode is tick/bar volume only; Crypto Big Trade is UNAVAILABLE without verified trade events."
                } else {
                    "No genuine trade events: Footprint/Order Flow fall back to clearly labelled OHLCV approximation or UNAVAILABLE; bid/ask aggressor volume is not fabricated."
                },
            )
        }
        if (t.dataRequirements.any { it.contains("book", true) }) {
            dataLimitations.add("No captured synchronized order-book snapshots supplied: DOM/heatmap remain UNAVAILABLE and are never reconstructed from candles.")
        }
        if (ctx.market == QuantMarketType.FOREX && t.family in setOf(TemplateFamily.VOLUME_PROFILE, TemplateFamily.ORDER_FLOW, TemplateFamily.BIG_TRADE)) {
            dataLimitations.add("Forex tick/bar volume is provider volume, not centralized global Forex volume.")
        }

        // 6. Regime compatibility (heuristic, explicitly labelled).
        val trend = ctx.trendRegime.uppercase()
        val vol = ctx.volatilityRegime.uppercase()
        val regimeDim = when {
            trend == "UNKNOWN" -> 0.5
            trend.contains("TREND") && t.family in setOf(TemplateFamily.STRATEGY, TemplateFamily.VOLUME_PROFILE, TemplateFamily.ORDER_FLOW, TemplateFamily.FOREX, TemplateFamily.CRYPTO, TemplateFamily.RESEARCH_BACKTEST) -> 0.85
            trend.contains("RANGE") && t.family in setOf(TemplateFamily.MARKET_STRUCTURE, TemplateFamily.VOLUME_PROFILE, TemplateFamily.LIQUIDITY, TemplateFamily.CROSS_MARKET) -> 0.8
            t.family == TemplateFamily.CHART -> 1.0
            else -> 0.65
        }
        val volDim = when {
            vol == "UNKNOWN" -> 0.5
            vol.contains("HIGH") && t.family in setOf(TemplateFamily.BIG_TRADE, TemplateFamily.FOOTPRINT, TemplateFamily.VOLUME_PROFILE) -> 0.75
            else -> 0.85
        }
        dims["regimeCompatibility"] = (regimeDim + volDim) / 2.0
        if (trend == "UNKNOWN" || vol == "UNKNOWN") {
            confidenceLimitations.add("Trend and/or volatility regime is UNKNOWN; regime compatibility is a low-confidence heuristic, not a market forecast.")
        } else {
            reasons.add("Regime context trend=$trend, volatility=$vol evaluated with deterministic family rules.")
        }

        // 7. User-selected profile alignment.
        val selectedProfile = ctx.userSelectedProfile?.takeIf { it.isNotBlank() }
        val preset = t.strategyConfiguration["profilePreset"] ?: t.strategyConfiguration["profileFamily"]
        val profileDim = when {
            selectedProfile == null -> 0.75
            preset != null && (preset.equals(selectedProfile, true) || t.strategyConfiguration.values.any { it.equals(selectedProfile, true) }) -> 1.0
            t.family == TemplateFamily.CHART -> 1.0
            else -> 0.5
        }
        dims["userProfileAlignment"] = profileDim
        if (selectedProfile != null && preset != null && !preset.equals(selectedProfile, true) && t.family != TemplateFamily.CHART) {
            reasons.add("User-selected profile '$selectedProfile' differs from template preset '$preset'.")
        }

        // 8. Parameter stability/validation.
        val paramProblems = t.parameterSchema.count { p ->
            val v = p.defaultValue
            v != null && ((p.min != null && v < p.min) || (p.max != null && v > p.max))
        }
        val paramDim = if (paramProblems == 0) {
            if (t.parameterSchema.isEmpty()) 0.8 else 1.0
        } else 0.3
        dims["parameterStability"] = paramDim
        if (paramProblems > 0) reasons.add("Parameter validation flagged $paramProblems out-of-range default(s).")

        val paramRecs = recommendParameters(t, ctx)

        // 9-10. Historical validation coverage and OOS evidence.
        val evidence = ctx.historicalEvidence[t.id]
        val evidenceSufficient = evidence != null && evidence.oosTrades >= 10 && evidence.coverage > 0.0 &&
            evidence.verdict.uppercase() in setOf("PASS", "RESEARCH_SUPPORTED_OOS")
        val hardOk = marketOk && timeframeOk && enginesOk && !riskBlocked
        val dataUsable = ctx.streamState !in setOf(StreamState.UNAVAILABLE, StreamState.NOT_CONFIGURED, StreamState.BLOCKED)

        var historicalDim = 0.0
        var oosDim = 0.0
        var suitability: Double? = null
        val fit: TemplateFitStatus
        if (!hardOk) {
            fit = TemplateFitStatus.INCOMPATIBLE
            if (evidence != null) {
                historicalDim = evidence.coverage.coerceIn(0.0, 1.0)
                oosDim = if (evidence.oosTrades >= 10) 1.0 else evidence.oosTrades / 10.0
            }
        } else if (!dataUsable) {
            fit = TemplateFitStatus.UNKNOWN
            confidenceLimitations.add("Data stream ${ctx.streamState.name}: template suitability UNKNOWN.")
        } else if (evidence == null) {
            fit = TemplateFitStatus.UNKNOWN
            confidenceLimitations.add("No historical/OOS validation evidence supplied for this template: suitability UNKNOWN; no recommendation.")
        } else {
            historicalDim = evidence.coverage.coerceIn(0.0, 1.0)
            oosDim = (evidence.oosTrades / 20.0).coerceIn(0.0, 1.0)
            if (!evidenceSufficient) {
                fit = TemplateFitStatus.UNKNOWN
                confidenceLimitations.add(
                    "Historical/OOS evidence insufficient (verdict=${evidence.verdict}, OOS trades=${evidence.oosTrades}, coverage=${"%.2f".format(Locale.ROOT, evidence.coverage)}; requires >=10 OOS trades and PASS/RESEARCH_SUPPORTED_OOS): suitability UNKNOWN.",
                )
            } else {
                fit = TemplateFitStatus.COMPATIBLE
                reasons.add("Historical OOS evidence accepted: verdict=${evidence.verdict}, OOS trades=${evidence.oosTrades}, coverage=${"%.2f".format(Locale.ROOT, evidence.coverage)}. ${evidence.note}".trim())
            }
        }
        dims["historicalCoverage"] = historicalDim
        dims["outOfSampleEvidence"] = oosDim

        if (fit == TemplateFitStatus.COMPATIBLE || evidenceSufficient) {
            val weights = linkedMapOf(
                "marketCompatibility" to 0.10,
                "timeframeCompatibility" to 0.08,
                "engineAvailability" to 0.12,
                "riskCompatibility" to 0.14,
                "dataCompatibility" to 0.12,
                "regimeCompatibility" to 0.10,
                "userProfileAlignment" to 0.06,
                "parameterStability" to 0.08,
                "historicalCoverage" to 0.10,
                "outOfSampleEvidence" to 0.10,
            )
            suitability = weights.entries.sumOf { (k, w) -> w * (dims[k] ?: 0.0) }.coerceIn(0.0, 1.0)
        }
        confidenceLimitations.add("Suitability score is deterministic and uncalibrated; it is not a probability of profit, expected return or live-readiness claim.")
        if (evidence == null) confidenceLimitations.add("Uncalibrated profile/model confidence, if shown elsewhere, is not treated as a calibrated probability.")

        return TemplateRecommendation(
            templateId = t.id,
            name = t.name,
            family = t.family,
            fitStatus = fit,
            suitabilityScore = suitability,
            dimensions = dims,
            reasons = reasons,
            missingDependencies = missingDeps,
            dataLimitations = dataLimitations.distinct(),
            confidenceLimitations = confidenceLimitations.distinct(),
            parameterRecommendations = paramRecs,
        )
    }

    /** Bounded, explainable parameter proposals only; never silently applied. */
    private fun recommendParameters(t: UnifiedTemplate, ctx: ResolverContext): List<ParameterRecommendation> {
        val out = ArrayList<ParameterRecommendation>()
        val vol = ctx.volatilityRegime.uppercase()
        val trend = ctx.trendRegime.uppercase()
        t.parameterSchema.forEach { p ->
            val current = p.defaultValue ?: return@forEach
            val min = p.min ?: return@forEach
            val max = p.max ?: return@forEach
            if (min > max) return@forEach
            when {
                p.key == "valueAreaPct" -> {
                    val raw = when {
                        vol.contains("HIGH") -> current - 2.0
                        trend.contains("RANGE") || vol.contains("LOW") -> current + 2.0
                        else -> current
                    }
                    val rec = raw.coerceIn(min, max)
                    out.add(ParameterRecommendation(p.key, current, rec, min, max, "Bounded value-area context adjustment (volatility=$vol, trend=$trend); requires manual confirmation."))
                }
                p.key == "imbalanceRatio" -> {
                    val raw = if (ctx.market == QuantMarketType.CRYPTO) maxOf(current, 3.5) else minOf(current, 3.0)
                    val rec = raw.coerceIn(min, max)
                    out.add(ParameterRecommendation(p.key, current, rec, min, max, "Market-specific bounded imbalance threshold; proxy/OHLCV approximation limits still apply."))
                }
                p.key == "largeTradeThresholdPercentile" -> {
                    val raw = if (vol.contains("HIGH")) current - 0.5 else current
                    val rec = raw.coerceIn(min, max)
                    out.add(ParameterRecommendation(p.key, current, rec, min, max, "Bounded adaptive threshold proposal; no trade-size or participant identity is invented."))
                }
                p.key.endsWith(".period") && p.valueType == "INTEGER" && vol.contains("HIGH") -> {
                    val rec = (current * 0.8).coerceIn(min, max)
                    out.add(ParameterRecommendation(p.key, current, rec, min, max, "Higher volatility: shorter bounded indicator period proposal; manual review required."))
                }
            }
        }
        return out
    }
}
