package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.factor.FactorMarket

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

/** The bars of one imported dataset that a study may read. */
internal sealed interface StudyBars {
    data class Unavailable(val reason: String) : StudyBars
    class Ready(val manifest: DatasetManifest, val series: MarketSeries, val tradedVolume: Boolean) : StudyBars

    companion object {
        /** The last [maxBars] bars before the reserved data of the dataset. */
        fun load(catalog: FileDatasetCatalog, datasetId: String, maxBars: Int, developmentLimit: (String) -> Long?): StudyBars {
            val manifest = catalog.get(datasetId) ?: return Unavailable("The selected dataset is not in the catalog.")
            val timeframe = manifest.resolution.timeframe ?: return Unavailable("The selected dataset has no bars.")
            FactorMarket.blocked(manifest)?.let { return Unavailable(it) }
            val limit = developmentLimit(datasetId) ?: return Unavailable("Cannot verify frozen research history.")
            val end = minOf(manifest.timeRangeUtc.lastEventMs, if (limit == Long.MAX_VALUE) limit else limit - timeframe.minutes * 60_000L)
            val loaded = CatalogSeriesProvider(catalog).loadRange(datasetId, null, end) as? CatalogLoad.Found ?: return Unavailable("The records of the dataset cannot be read.")
            return Ready(manifest, loaded.series.copy(candles = loaded.series.candles.takeLast(maxBars)),
                manifest.capabilities.hasVolume && manifest.volumeSemantics == DatasetVolumeSemantics.EXCHANGE)
        }
    }
}
