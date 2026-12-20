package com.fot.core.p23.qx

import kotlinx.serialization.Serializable

@Serializable
enum class QxDomain { MASTER, MARKET, FLOW, QUANT, RESEARCH, VALIDATION, RISK, MEMORY, SYSTEM }

@Serializable
enum class QxExecution { DETERMINISTIC, AI_ASSISTED }

@Serializable
enum class QxWiring { CORE_ADAPTER, NOT_WIRED_TO_QX }

@Serializable
data class QxBrainSpec(
    val id: String,
    val name: String,
    val domain: QxDomain,
    val execution: QxExecution,
    val wiring: QxWiring,
    val requiredEvidenceRoles: List<String>,
)

/** Stable logical role IDs. CORE_ADAPTER describes source wiring only, not device/provider certification. */
object QxBrainRegistry {
    const val SCHEMA_VERSION = 1
    const val MASTER = "B00"
    const val PRICE_ACTION = "B01"
    const val STRUCTURE = "B02"
    const val RISK = "B56"
    const val DATA = "B64"

    private val catalog = listOf(
        QxBrainSpec("B00", "Master Brain", QxDomain.MASTER, QxExecution.AI_ASSISTED, QxWiring.CORE_ADAPTER, listOf("B64", "B56")),
        QxBrainSpec("B01", "Price Action", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.CORE_ADAPTER, listOf("B64")),
        QxBrainSpec("B02", "Market Structure", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.CORE_ADAPTER, listOf("B64")),
        QxBrainSpec("B03", "Support & Resistance", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B04", "Supply & Demand", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B05", "Liquidity Sweep", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B06", "Multi-Timeframe", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B07", "Regime & Transition", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B08", "Volatility Forecast", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B09", "Temporal & Session", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B10", "Macro & News", QxDomain.MARKET, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B11", "Sentiment & Positioning", QxDomain.MARKET, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B12", "Cross-Market & Lead-Lag", QxDomain.MARKET, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B13", "Footprint", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B14", "Delta & CVD", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B15", "Big Trade", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B16", "Dual HVN", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B17", "Volume Profile & Auction", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B18", "Order Book Reconstruction", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B19", "Absorption & Iceberg Hypotheses", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B20", "Exhaustion & Auction Failure", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B21", "Imbalance", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B22", "Microstructure & Flow Reconstruction", QxDomain.FLOW, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B23", "Statistical Evidence", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B24", "Bayesian & Uncertainty", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B25", "Causal Discovery", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B26", "Counterfactual", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B27", "Predictive & Sequential Decision", QxDomain.QUANT, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B28", "Feature Attribution", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B29", "Anomaly & Change Point", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B30", "Symbolic Regression & Formula Creator", QxDomain.QUANT, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B31", "Information Gain & Adaptive Sampling", QxDomain.QUANT, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B32", "Hypothesis Generator", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B33", "Strategy Creator", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B34", "Indicator & Feature Creator", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B35", "Template Creator", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B36", "Optimization", QxDomain.RESEARCH, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B37", "Strategy Evolution", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B38", "Strategy Composition", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B39", "Strategy Transfer", QxDomain.RESEARCH, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B40", "Experiment Planner & Scheduler", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B41", "Discovery Director", QxDomain.RESEARCH, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B42", "Backtest", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B43", "Walk-Forward & Embargo", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B44", "Purged Cross-Validation", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B45", "Overfitting, PBO & Deflated Sharpe", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B46", "Monte Carlo & Stress", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B47", "Falsification & Research Red-Team", QxDomain.VALIDATION, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B48", "Holdout Guardian", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B49", "Probability Calibration", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B50", "Reproducibility & Evidence", QxDomain.VALIDATION, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B51", "Position Sizing", QxDomain.RISK, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B52", "Execution Simulation & Market Impact", QxDomain.RISK, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B53", "Costs, Slippage & Execution Alpha Decay", QxDomain.RISK, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B54", "Drawdown & Tail Risk", QxDomain.RISK, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B55", "Portfolio Risk & Optimization", QxDomain.RISK, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B56", "Risk Guardian", QxDomain.RISK, QxExecution.DETERMINISTIC, QxWiring.CORE_ADAPTER, listOf("B64")),
        QxBrainSpec("B57", "Strategy DNA", QxDomain.MEMORY, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B58", "Negative Knowledge", QxDomain.MEMORY, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B59", "Market DNA & Temporal Memory", QxDomain.MEMORY, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B60", "Experiment & Decision Memory", QxDomain.MEMORY, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B61", "Adaptive Learning & Degradation", QxDomain.MEMORY, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B62", "Provider Intelligence", QxDomain.SYSTEM, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B63", "Model Intelligence", QxDomain.SYSTEM, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B64", "Data Integrity", QxDomain.SYSTEM, QxExecution.DETERMINISTIC, QxWiring.CORE_ADAPTER, listOf()),
        QxBrainSpec("B65", "Resource & Checkpoint Management", QxDomain.SYSTEM, QxExecution.DETERMINISTIC, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
        QxBrainSpec("B66", "Meta Intelligence", QxDomain.SYSTEM, QxExecution.AI_ASSISTED, QxWiring.NOT_WIRED_TO_QX, listOf("B64")),
    )
    private val byId = catalog.associateBy { it.id }

    init {
        check(catalog.size == 67 && byId.size == 67)
        check(catalog.map { it.name }.toSet().size == catalog.size)
        check(catalog.map { it.id } == (0..66).map { "B" + it.toString().padStart(2, '0') })
        val visited = mutableSetOf<String>()
        val visiting = mutableSetOf<String>()
        fun visit(id: String) {
            if (id in visited) return
            check(visiting.add(id)) { "Cyclic QX evidence dependency: $id" }
            val spec = checkNotNull(byId[id]) { "Unknown QX evidence role: $id" }
            spec.requiredEvidenceRoles.forEach(::visit)
            visiting.remove(id)
            visited.add(id)
        }
        catalog.forEach { visit(it.id) }
    }

    fun all(): List<QxBrainSpec> = catalog.map { it.copy(requiredEvidenceRoles = it.requiredEvidenceRoles.toList()) }
    fun get(id: String): QxBrainSpec? = byId[id]?.let { it.copy(requiredEvidenceRoles = it.requiredEvidenceRoles.toList()) }

    /** Evidence dependencies, not a 67-role execution broadcast. */
    fun requiredClosure(ids: Set<String>): List<QxBrainSpec> {
        val ordered = linkedSetOf<String>()
        fun add(id: String) {
            if (id in ordered) return
            val spec = requireNotNull(byId[id]) { "Unknown QX role: $id" }
            spec.requiredEvidenceRoles.forEach(::add)
            ordered.add(id)
        }
        ids.sorted().forEach(::add)
        return ordered.map { checkNotNull(get(it)) }
    }
}
