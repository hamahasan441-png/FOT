package com.fot.core.p23.qx.mission

import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.researchSymbol
import com.fot.core.p23.qx.QxFrozenPlanStore

/** Which bars of an instrument any research of this phone has read. Bars after them are an independent test. */
class SeenData(private val catalog: DatasetCatalog, private val memory: ResearchMemoryStore, private val plans: QxFrozenPlanStore, private val missions: MissionStore) {
    /** The first open time that no claim, plan or mission has read, 0 when nothing was read, or null when that cannot be checked. */
    fun until(instrument: String, datasetId: String = "", exceptMission: String = ""): Long? {
        if (memory.lastLoadWarning != null) return null
        val name = researchSymbol(instrument)
        val fingerprint = datasetId.takeIf { it.isNotEmpty() }?.let { catalog.get(it)?.fingerprint }
        // Research on two markets side by side has read both.
        val same = catalog.list().filter { it.fingerprint == fingerprint || researchSymbol(it.instrument) == name ||
            researchSymbol(it.other?.instrument.orEmpty()) == name }.mapTo(HashSet()) { it.datasetId } + datasetId
        val claims = memory.all().filter { researchSymbol(it.symbol) == name || it.datasetFingerprint == fingerprint || it.datasetIds.any(same::contains) }.mapNotNull { it.evidenceContext?.dataToMs }
        // The reserved time is after the last bar of a plan, but it can be later than the next bar.
        val frozen = (plans.all() ?: return null).filter { it.request.selection.datasetId in same || it.datasetFingerprint == fingerprint || it.request.aiDraft?.symbol?.let(::researchSymbol) == name }.mapNotNull { p ->
            val last = p.request.selection.toMs ?: return@mapNotNull null
            p.request.aiDraft?.let { last + it.timeframe.minutes * 60_000L } ?: p.request.reservedFromMs
        }
        val tried = (missions.all() ?: return null).filter { it.id != exceptMission && it.data != null && (it.data.datasetId in same || it.data.fingerprint == fingerprint ||
            researchSymbol(it.data.instrument) == name || researchSymbol(it.data.other) == name) }
            .map { maxOf(it.data!!.developmentToMs, it.holdout?.toMs ?: 0L).let { last -> if (last == 0L) 0L else last + it.data.timeframe.minutes * 60_000L } }
        val access = (missions.exposure.records() ?: return null).filter {
            (it.mission.isEmpty() || it.mission != exceptMission || it.kind == PriceAccess.FINAL) &&
                it.matches(name, fingerprint)
        }.map { it.until }
        return (claims + frozen + tried + access).maxOrNull() ?: 0L
    }
}
