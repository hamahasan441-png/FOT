package com.fot.core.p23.quant

import java.math.BigDecimal

/** Ten dedicated institutional workspaces (separate from the ten existing QuantDestination values). */
enum class InstitutionalWorkspace(val label: String, val tag: String) {
    TRADING_FOCUS("Trading Focus", "focus"),
    FOOTPRINT("Footprint", "footprint"),
    ORDER_FLOW("Order Flow", "orderflow"),
    VOLUME_PROFILE("Volume Profile", "profile"),
    BIG_TRADE("Big Trade", "bigtrade"),
    LIQUIDITY("Liquidity", "liquidity"),
    MASTER_TRADER("Master Trader", "master"),
    STRATEGY_RESEARCH("Strategy Research", "research"),
    REPLAY("Replay", "replay"),
    PAPER_TRADING("Paper Trading", "paper"),
    ;

    /** V5 N01: the target destination this workspace resolves to (surface institutional-terminal#<tag>). */
    val destination: com.fot.core.model.FotDestination?
        get() = com.fot.core.model.FotDestinations.forInstitutionalWorkspaceTag(tag)
}

/** Per-overlay display settings; persisted and resettable without touching existing chart templates. */
data class InstitutionalOverlayStyle(
    val layerId: String,
    val label: String,
    val enabled: Boolean,
    val opacity: Float = 1f,
    val colorHex: String = "#D4AF37",
    val thicknessDp: Float = 1.5f,
    val settings: Map<String, String> = emptyMap(),
    val presetId: String = "default",
) {
    init {
        require(opacity in 0f..1f) { "Overlay opacity must be in 0..1" }
        require(thicknessDp > 0f) { "Overlay thickness must be > 0" }
    }
}

data class InstitutionalTemplate(
    val id: String,
    val name: String,
    val market: QuantMarketType,
    val profilePreset: String,
    val description: String,
    val sessionDefinition: SessionDefinition,
    val profileConfig: ProfileConfig,
    val adaptiveConfig: AdaptiveProfileConfig,
    val footprintSettings: FootprintSettings,
    val expectedBigTradeMode: BigTradeMode,
    val overlays: List<InstitutionalOverlayStyle>,
    val defaultWorkspace: InstitutionalWorkspace,
    val largeTradeThresholdPercentile: Double,
    val riskPolicy: String,
    val executionMode: String = "RESEARCH_AND_PAPER_ONLY",
    val notes: List<String>,
)

object InstitutionalTemplates {
    const val FAMILY_NAME = "Adaptive Dual-HVN + Big Trade Pro"

    fun defaultOverlays(market: QuantMarketType): List<InstitutionalOverlayStyle> = listOf(
        InstitutionalOverlayStyle("candles", "Candles / OHLC", true, 1f, "#E6EDF3", 1.2f, mapOf("chartTypes" to "CANDLE,OHLC,LINE,AREA,HEIKIN_ASHI")),
        InstitutionalOverlayStyle("volume_bars", "Volume bars", true, 0.75f, "#8B98A5", 1.0f, mapOf("position" to "bottom", "heightPct" to "18")),
        InstitutionalOverlayStyle("footprint", "Footprint clusters", market == QuantMarketType.CRYPTO, 0.85f, "#D4AF37", 1.0f, mapOf("imbalanceRatio" to if (market == QuantMarketType.CRYPTO) "4.0" else "3.0", "mode" to "COMBINED")),
        InstitutionalOverlayStyle("dual_hvn", "Dual HVN (POC/VAH/VAL/HVN/LVN)", true, 0.8f, "#D4AF37", 1.5f, mapOf("profileA" to "ACTIVE_SESSION_DEVELOPING", "profileB" to "ADAPTIVE_COMPOSITE_REFERENCE")),
        InstitutionalOverlayStyle("big_trade", "Big Trade markers", true, 0.9f, "#F59E0B", 2.0f, mapOf("mode" to if (market == QuantMarketType.CRYPTO) "VERIFIED_TRADE_MODE" else "FOREX_PROXY_MODE")),
        InstitutionalOverlayStyle("liquidity_heatmap", "Liquidity heatmap", false, 0.55f, "#3B82F6", 1.0f, mapOf("requiresCapturedBookEvents" to "true")),
        InstitutionalOverlayStyle("market_structure", "Market structure", true, 0.9f, "#94A3B8", 1.2f, mapOf("structures" to "HH,HL,LH,LL,BOS,CHoCH,MSS")),
        // V5 C02: CVD and delta moved to their own panes with independent axes; cvd_vwap now draws VWAP only.
        InstitutionalOverlayStyle("cvd_vwap", "VWAP", true, 0.8f, "#22C55E", 1.2f, mapOf("cvdReset" to "SESSION_UTC")),
        InstitutionalOverlayStyle("delta_pane", "Delta histogram pane", false, 0.85f, "#22C55E", 1.0f, mapOf("pane" to "separate")),
        InstitutionalOverlayStyle("cvd_pane", "CVD pane", true, 0.9f, "#22C55E", 1.4f, mapOf("pane" to "separate", "cvdReset" to "SESSION_UTC")),
        InstitutionalOverlayStyle("poc_value", "POC / VAH / VAL", true, 0.85f, "#D4AF37", 1.4f, mapOf("showLabels" to "true", "labelSide" to "right")),
        InstitutionalOverlayStyle("session_levels", "Session levels", true, 0.6f, "#64748B", 1.0f, mapOf("levels" to "HIGH,LOW,OPEN,MID")),
        InstitutionalOverlayStyle("drawings", "Custom drawing tools", true, 1f, "#E6EDF3", 1.5f, mapOf("tools" to "TRENDLINE,RAY,HORIZONTAL,VERTICAL,RECTANGLE,FIBONACCI")),
    )

    fun catalog(): List<InstitutionalTemplate> = listOf(
        crypto("full", "Crypto Full Order Flow", "Balanced", ProfileConfig(), AdaptiveProfileConfig(), BigDecimal("3.5"), "Full trade-event footprint requires genuine venue trades; Big Trade VERIFIED_TRADE_MODE requires provider aggressor flags."),
        crypto("conservative", "Crypto Conservative", "Conservative", ProfileConfig(valueAreaPct = 75.0, hvnThreshold = 1.8, lvnThreshold = 0.4), AdaptiveProfileConfig(hysteresis = HysteresisConfig(minObservations = 5, minStabilityScore = 0.65, switchMargin = 0.12, cooldownMs = 180_000L, minBarsInCurrentSelection = 5, challengeWinsRequired = 3), priorSessionsCount = 4), BigDecimal("4.5"), "Conservative crypto template: larger switch margin/cooldown and stricter Big Trade percentile."),
        forex("full", "Forex Full Session", "Balanced", ProfileConfig(), AdaptiveProfileConfig(), BigDecimal("4.0"), "Forex session definitions use broker/exchange local time with DST handling. No centralized Forex volume claim; Big Trade is FOREX_PROXY_MODE without trade-level sides."),
        forex("proxy", "Forex Proxy Mode", "Proxy", ProfileConfig(valueAreaPct = 70.0), AdaptiveProfileConfig(hysteresis = HysteresisConfig(minObservations = 4, minStabilityScore = 0.6, switchMargin = 0.10, cooldownMs = 120_000L)), BigDecimal("4.5"), "FOREX_PROXY_MODE explicitly labels broker tick/bar-volume proxies; DOM/heatmap require captured book snapshots which Forex providers generally do not supply."),
        balanced("balanced", "Cross-Market Balanced", "Balanced", QuantMarketType.CRYPTO, ProfileConfig(), AdaptiveProfileConfig(), FootprintSettingsLibrary.forMarket(QuantMarketType.CRYPTO, BigDecimal("0.5"))),
        research("research", "Research Ablation Suite", "Research", ProfileConfig(valueAreaPct = 70.0), AdaptiveProfileConfig(hysteresis = HysteresisConfig(minObservations = 4, minStabilityScore = 0.6, switchMargin = 0.08, cooldownMs = 60_000L)), BigDecimal("4.0"), "Research template for walk-forward, out-of-sample and A-G ablation comparisons; reports INCONCLUSIVE unless evidence exists."),
    )

    private fun crypto(idSuffix: String, label: String, preset: String, profile: ProfileConfig, adaptive: AdaptiveProfileConfig, ratio: BigDecimal, note: String): InstitutionalTemplate {
        val tick = BigDecimal("0.5")
        val settings = FootprintSettingsLibrary.forMarket(QuantMarketType.CRYPTO, tick).copy(imbalanceRatio = ratio)
        return InstitutionalTemplate(
            id = "adaptive-dual-hvn-big-trade-pro-crypto-$idSuffix",
            name = "$FAMILY_NAME - Crypto $label", market = QuantMarketType.CRYPTO, profilePreset = preset,
            description = "Crypto template with Profile A Active Session / Developing and Profile B Adaptive Composite / Adaptive Reference.",
            sessionDefinition = SessionCalendar.CRYPTO_UTC_24H,
            profileConfig = profile, adaptiveConfig = adaptive.copy(profile = profile), footprintSettings = settings,
            expectedBigTradeMode = BigTradeMode.VERIFIED_TRADE_MODE,
            overlays = defaultOverlays(QuantMarketType.CRYPTO).map { if (it.layerId == "footprint") it.copy(enabled = true) else it },
            defaultWorkspace = InstitutionalWorkspace.TRADING_FOCUS, largeTradeThresholdPercentile = 99.0,
            riskPolicy = "Deterministic Risk Engine final veto; UNKNOWN/BLOCKED veto paper entries; research/paper only.",
            notes = listOf(note, "Overlay visibility, opacity, colour, thickness, settings and presets are persisted per workspace; reset restores template defaults."),
        )
    }

    private fun forex(idSuffix: String, label: String, preset: String, profile: ProfileConfig, adaptive: AdaptiveProfileConfig, percentile: BigDecimal, note: String): InstitutionalTemplate {
        val tick = BigDecimal("0.00001")
        val settings = FootprintSettingsLibrary.forMarket(QuantMarketType.FOREX, tick)
        return InstitutionalTemplate(
            id = "adaptive-dual-hvn-big-trade-pro-forex-$idSuffix",
            name = "$FAMILY_NAME - Forex $label", market = QuantMarketType.FOREX, profilePreset = preset,
            description = "Forex template with DST-aware session definitions, Profile A/B and explicit proxy limits for tick volume.",
            sessionDefinition = SessionCalendar.FOREX_LONDON,
            profileConfig = profile, adaptiveConfig = adaptive.copy(profile = profile), footprintSettings = settings,
            expectedBigTradeMode = BigTradeMode.FOREX_PROXY_MODE,
            overlays = defaultOverlays(QuantMarketType.FOREX).map {
                when (it.layerId) {
                    "footprint" -> it.copy(enabled = false, settings = it.settings + ("note" to "Genuine Bid x Ask footprint requires trade events; Forex tick data does not provide verified aggressor flow."))
                    "big_trade" -> it.copy(settings = it.settings + ("mode" to "FOREX_PROXY_MODE"))
                    else -> it
                }
            },
            defaultWorkspace = InstitutionalWorkspace.TRADING_FOCUS, largeTradeThresholdPercentile = percentile.toDouble(),
            riskPolicy = "Deterministic Risk Engine final veto; UNKNOWN/BLOCKED veto paper entries; research/paper only.",
            notes = listOf(note, "Forex tick volume is not centralized global Forex volume. DOM/heatmap stay unavailable unless a genuine authorized book feed is connected."),
        )
    }

    private fun balanced(idSuffix: String, label: String, preset: String, market: QuantMarketType, profile: ProfileConfig, adaptive: AdaptiveProfileConfig, settings: FootprintSettings): InstitutionalTemplate =
        InstitutionalTemplate(
            id = "adaptive-dual-hvn-big-trade-pro-balanced-$idSuffix",
            name = "$FAMILY_NAME - $label", market = market, profilePreset = preset,
            description = "Balanced Crypto/Forex research template with Profile A/B, restrained overlays and paper-only execution.",
            sessionDefinition = if (market == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON,
            profileConfig = profile, adaptiveConfig = adaptive.copy(profile = profile), footprintSettings = settings,
            expectedBigTradeMode = if (market == QuantMarketType.CRYPTO) BigTradeMode.VERIFIED_TRADE_MODE else BigTradeMode.FOREX_PROXY_MODE,
            overlays = defaultOverlays(market), defaultWorkspace = InstitutionalWorkspace.TRADING_FOCUS,
            largeTradeThresholdPercentile = 99.0, riskPolicy = "Deterministic Risk Engine final veto; research/paper only.",
            notes = listOf("Balanced preset: default profile/confluence thresholds with hysteresis.", "Cross-market: Crypto and Forex data are never silently merged; provider switches are explicit."),
        )

    private fun research(idSuffix: String, label: String, preset: String, profile: ProfileConfig, adaptive: AdaptiveProfileConfig, percentile: BigDecimal, note: String): InstitutionalTemplate =
        InstitutionalTemplate(
            id = "adaptive-dual-hvn-big-trade-pro-research-$idSuffix",
            name = "$FAMILY_NAME - $label", market = QuantMarketType.CRYPTO, profilePreset = preset,
            description = "Research template for replay, walk-forward and A-G ablation with honest INCONCLUSIVE handling.",
            sessionDefinition = SessionCalendar.CRYPTO_UTC_24H, profileConfig = profile, adaptiveConfig = adaptive.copy(profile = profile),
            footprintSettings = FootprintSettingsLibrary.forMarket(QuantMarketType.CRYPTO, BigDecimal("0.5")),
            expectedBigTradeMode = BigTradeMode.VERIFIED_TRADE_MODE,
            overlays = defaultOverlays(QuantMarketType.CRYPTO), defaultWorkspace = InstitutionalWorkspace.STRATEGY_RESEARCH,
            largeTradeThresholdPercentile = percentile.toDouble(), riskPolicy = "Deterministic Risk Engine final veto; research only.",
            notes = listOf(note, "Ablation variants A-G are compared on the same series and shared execution costs; verdict INCONCLUSIVE unless evidence exists."),
        )

    fun defaultFor(market: QuantMarketType): InstitutionalTemplate =
        catalog().first { it.market == market && it.id.endsWith("full") }

    fun byId(id: String): InstitutionalTemplate? = catalog().firstOrNull { it.id == id }

    /** Safe merge: applies a template to a copy without mutating persisted user templates or overriding custom overlays. */
    fun applyToOverlays(template: InstitutionalTemplate, current: List<InstitutionalOverlayStyle>?): List<InstitutionalOverlayStyle> {
        val existing = current?.associateBy { it.layerId } ?: emptyMap()
        return template.overlays.map { preset ->
            val user = existing[preset.layerId]
            if (user != null) preset.copy(
                enabled = user.enabled, opacity = user.opacity, colorHex = user.colorHex,
                thicknessDp = user.thicknessDp, settings = user.settings + preset.settings, presetId = user.presetId,
            ) else preset
        }
    }
}
