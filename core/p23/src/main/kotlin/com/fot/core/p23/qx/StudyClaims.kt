package com.fot.core.p23.qx

import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerResult

/** Stores the results of one statistical study on catalog data as T2 claims. */
internal class StudyClaims(
    private val ledger: KnowledgeLedger,
    private val runId: String,
    private val actor: String,
    private val datasetIds: List<String>,
    private val symbol: String,
    private val context: ClaimEvidenceContext,
    private val signalsTried: Int,
    private val limitations: List<String>,
) {
    /** 1 when the claim is stored. */
    fun add(statement: String, category: ResearchMemoryCategory, subject: KnowledgeSubject, about: String = ""): Int {
        val draft = ClaimDraft(runId = runId, statement = statement, category = category, datasetIds = datasetIds, synthetic = false, licenceUnknown = false,
            symbol = symbol, timeframe = context.timeframe, strategyVersion = about, evidenceContext = context, subject = subject, limitations = limitations)
        return if (ledger.record(draft, KnowledgeTier.T2_STATISTICAL_DISCOVERY, listOf(runId, "signals-tried:$signalsTried"), actor) is LedgerResult.Accepted) 1 else 0
    }
}
