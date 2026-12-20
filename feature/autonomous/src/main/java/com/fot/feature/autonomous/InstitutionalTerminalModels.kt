package com.fot.feature.autonomous

import com.fot.core.p23.quant.AblationReport
import com.fot.core.p23.quant.InstitutionalBacktestReport
import com.fot.core.p23.quant.InstitutionalPerformanceReport
import com.fot.core.p23.quant.InstitutionalWalkForwardReport

data class InstitutionalResearchBundle(
    val ablation: AblationReport,
    val walkForward: InstitutionalWalkForwardReport,
    val adaptiveBacktest: InstitutionalBacktestReport,
    val performance: InstitutionalPerformanceReport,
    val datasetNotes: List<String>,
    val computedAtMs: Long,
)

data class InstitutionalPaperTicket(
    val id: String,
    val symbol: String,
    val side: String,
    val entryPrice: String,
    val stopPrice: String,
    val targetPrice: String,
    val quantity: String,
    val decisionId: String,
    val openedAtMs: Long,
    val status: String = "PAPER REQUEST LOGGED (SIMULATED; existing paper engine handles execution)",
    val brokerSent: Boolean = false,
)
