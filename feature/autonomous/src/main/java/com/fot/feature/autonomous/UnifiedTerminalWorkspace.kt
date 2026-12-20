package com.fot.feature.autonomous

import com.fot.core.p23.quant.InstitutionalWorkspace

/**
 * V5 N03: the workspaces of the one Unified Terminal (`05 §2` rows 2–9 plus the three institutional
 * workspaces that later packages move to their groups: Master Trader → W05, Strategy Research → W02,
 * Paper Trading → W07).
 *
 * [institutional] is the analytics workspace the institutional surface shows for the entry. It is null
 * for Advanced Chart, which renders the existing multi-pane chart terminal over the same
 * `TerminalController`; there is still only one chart engine and one chart state owner.
 *
 * Dual HVN uses the Volume Profile analytics data (Profile A/B HVN and their overlap) and shows only
 * the dual-HVN section of it; it is not a second engine.
 */
enum class UnifiedTerminalWorkspace(val label: String, val tag: String, val institutional: InstitutionalWorkspace?) {
    TRADING_FOCUS("Trading Focus", "focus", InstitutionalWorkspace.TRADING_FOCUS),
    ADVANCED_CHART("Advanced Chart", "advanced", null),
    FOOTPRINT("Footprint", "footprint", InstitutionalWorkspace.FOOTPRINT),
    ORDER_FLOW("Order Flow", "orderflow", InstitutionalWorkspace.ORDER_FLOW),
    VOLUME_PROFILE("Volume Profile", "profile", InstitutionalWorkspace.VOLUME_PROFILE),
    DUAL_HVN("Dual HVN", "dualhvn", InstitutionalWorkspace.VOLUME_PROFILE),
    BIG_TRADE("Big Trade", "bigtrade", InstitutionalWorkspace.BIG_TRADE),
    LIQUIDITY("Liquidity", "liquidity", InstitutionalWorkspace.LIQUIDITY),
    REPLAY("Replay", "replay", InstitutionalWorkspace.REPLAY),
    MASTER_TRADER("Master Trader", "master", InstitutionalWorkspace.MASTER_TRADER),
    STRATEGY_RESEARCH("Strategy Research", "research", InstitutionalWorkspace.STRATEGY_RESEARCH),
    PAPER_TRADING("Paper Trading", "paper", InstitutionalWorkspace.PAPER_TRADING),
    ;

    companion object {
        /** A fresh install (and a v1 file, which had no unified key) opens the chart terminal, as before N03. */
        val DEFAULT: UnifiedTerminalWorkspace = ADVANCED_CHART

        fun byName(name: String?): UnifiedTerminalWorkspace? = entries.firstOrNull { it.name == name }
        fun byTag(tag: String?): UnifiedTerminalWorkspace? = entries.firstOrNull { it.tag == tag }

        /** The unified entry for an institutional workspace (Volume Profile, not Dual HVN). */
        fun forInstitutional(ws: InstitutionalWorkspace): UnifiedTerminalWorkspace =
            entries.first { it.institutional == ws }
    }
}
