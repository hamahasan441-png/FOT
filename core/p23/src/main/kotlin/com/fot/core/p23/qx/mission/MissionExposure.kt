package com.fot.core.p23.qx.mission

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.ChartDataset
import com.fot.core.p23.marketdata.catalog.researchSymbol
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Minimum local record of prior historical access. No prices, prompts, outcomes or forecasts.
 * Intervals are UTC [from, until). A different filename, source or timeframe does not reset
 * blindness. Matching prices also count under a different ticker. This is deliberately separate
 * from the scope of fills, which always stays on the exact authorized feed.
 */
@Serializable
internal data class PriceAccess(
    val instrument: String, val other: String, val fingerprint: String, val from: Long, val until: Long,
    val kind: String, val mission: String = "", val reservation: String = "", val result: String = "",
) {
    fun matches(symbol: String, content: String?) =
        symbol == instrument || other.isNotEmpty() && symbol == other || content != null && fingerprint == content

    fun intersects(a: Long, b: Long) = from < b && a < until

    fun valid() = kind in setOf(CHART, DEVELOPMENT, FINAL, OWNER) && instrument.isNotBlank() &&
        instrument == researchSymbol(instrument) && other == researchSymbol(other) && from < until &&
        (kind != FINAL || mission.isNotBlank() && reservation.length == 64 && (result.isEmpty() || result.length == 64))

    companion object {
        const val CHART = "imported chart"
        const val DEVELOPMENT = "earlier development"
        const val FINAL = "final access"
        const val OWNER = "reported by owner"

        fun saved(m: ResearchMission): List<PriceAccess> {
            val d = m.data ?: return emptyList()
            if (m.levelRun?.plan?.synthetic == true) return emptyList()
            val step = d.timeframe.minutes * 60_000L
            val base = PriceAccess(researchSymbol(d.instrument), researchSymbol(d.other), d.fingerprint,
                d.fromMs, d.developmentToMs + step, DEVELOPMENT, m.id)
            return buildList {
                if (d.developmentBars > 0) add(base)
                if (m.levelRequest?.priorView == true) add(base.copy(until = d.lastMs + step, kind = OWNER))
                m.holdout?.let { use ->
                    val seal = m.levelRun?.finalChoice?.seal ?: m.selectedRule?.planId.orEmpty()
                    val key = Hashing.sha256("${m.id}/${use.candidate}/${use.fromMs}/${use.toMs}/${d.fingerprint}/$seal")
                    val result = if (use.outcome == HoldoutOutcome.OPENED) ""
                        else Hashing.sha256(Json.encodeToString(HoldoutUse.serializer(), use) + "/" + m.levelRun?.final?.receipt?.sha256.orEmpty())
                    add(base.copy(from = use.fromMs, until = use.toMs + step, kind = FINAL, reservation = key, result = result))
                }
            }
        }
    }
}

@Serializable
private data class PriceHistory(val entries: List<PriceAccess> = emptyList()) {
    fun combine(more: List<PriceAccess>): PriceHistory {
        if (more.isEmpty()) return this
        val rows = entries.toMutableList()
        for (next in more) {
            check(next.valid()) { "Invalid price history." }
            if (next.kind == PriceAccess.FINAL) {
                val i = rows.indexOfFirst { it.kind == next.kind && it.mission == next.mission }
                if (i < 0) rows += next
                else {
                    val old = rows[i]
                    check(old.copy(result = "") == next.copy(result = "") &&
                        (old.result.isEmpty() || next.result.isEmpty() || old.result == next.result)) { "Conflicting final reservation." }
                    if (next.result.isNotEmpty()) rows[i] = next
                }
            } else {
                val same = rows.filter { x -> x.kind == next.kind && x.mission == next.mission &&
                    x.instrument == next.instrument && x.other == next.other && x.fingerprint == next.fingerprint &&
                    x.from <= next.until && next.from <= x.until }
                if (same.size == 1 && same.first().from <= next.from && same.first().until >= next.until) continue
                rows.removeAll(same.toSet())
                rows += next.copy(from = minOf(next.from, same.minOfOrNull { it.from } ?: next.from),
                    until = maxOf(next.until, same.maxOfOrNull { it.until } ?: next.until))
            }
        }
        check(rows.size <= 32_768) { "Local price-access history is at capacity. New research is paused." }
        return PriceHistory(rows)
    }
}

/** An index of exposure only. The mission remains the sole authority for the verdict.
 * Lost or stale index data blocks fresh claims. A restore unions both installation histories. */
internal class MissionExposure(private val folder: File) {
    private val file = File(folder, "price-access.json")
    private val started = File(folder, ".price-access")
    private val store get() = P23JsonStore(file, PriceHistory.serializer())

    private fun read(): PriceHistory {
        check(File(folder, "quarantine").listFiles()?.none { it.name.startsWith(file.name) } != false)
        val loaded = store.load()
        if (loaded is StoreLoadResult.Empty && !started.exists() && !loaded.hadFiles) return PriceHistory()
        check(loaded is StoreLoadResult.Loaded && !loaded.recoveredFromBackup && loaded.value.entries.all { it.valid() }) {
            "Price-access history unavailable. Restore the original records before evaluating new data."
        }
        return loaded.value
    }

    private fun write(old: PriceHistory, entries: List<PriceAccess>) {
        val next = old.combine(entries)
        if (old == next) return
        check(folder.isDirectory || folder.mkdirs() || folder.isDirectory)
        check(store.save(next)) { "Cannot record prior price use. Check available storage." }
        check(started.isFile || started.createNewFile() || started.isFile)
    }

    fun records(): List<PriceAccess>? = synchronized(gate) { runCatching { read().entries }.getOrNull() }

    fun viewed(chart: ChartDataset, fingerprint: String, other: String) = synchronized(gate) {
        if (chart.series.isSynthetic || chart.series.candles.isEmpty()) return@synchronized
        val bars = chart.series.candles
        val event = PriceAccess(researchSymbol(chart.instrument.symbol), researchSymbol(other), fingerprint,
            bars.first().openTimeEpochMs, bars.last().openTimeEpochMs + chart.series.timeframe.minutes * 60_000L, PriceAccess.CHART)
        write(read(), listOf(event))
    }

    /** Synchronizes with chart exposure and the final-entry gate across controller instances. */
    fun protect(next: ResearchMission, previous: ResearchMission?, save: () -> Unit) = synchronized(gate) {
        if (next.holdout == null && previous?.holdout == null && next.levelRequest?.priorView != true) {
            save()
            return@synchronized
        }
        val old = read()
        val additions = PriceAccess.saved(next)
        val admission = additions.singleOrNull { it.kind == PriceAccess.FINAL }
        val prior = old.entries.singleOrNull { it.kind == PriceAccess.FINAL && it.mission == next.id }
        if (previous?.holdout != null || prior != null) {
            check(previous?.holdout != null) { "Final access was already reserved. This older checkpoint cannot repeat it." }
            check(admission != null && (prior == null || prior.reservation == admission.reservation &&
                (prior.result.isEmpty() || prior.result == admission.result))) { "A recorded final evaluation cannot be rolled back." }
            val use = previous.holdout
            check(use.candidate == next.holdout?.candidate && use.instrument == next.holdout.instrument &&
                use.fromMs == next.holdout.fromMs && use.toMs == next.holdout.toMs &&
                (use.outcome == HoldoutOutcome.OPENED || use == next.holdout)) { "The original final reservation is immutable." }
        } else if (admission != null) {
            check(old.entries.none { it.matches(admission.instrument, admission.fingerprint) &&
                it.intersects(admission.from, admission.until) }) { "This interval was already read. The final test stays closed." }
        }
        // The admission is durable before the engine may read. After any failed write the
        // earlier record still prevents choosing a different winner on these bars.
        write(old, additions)
        save()
    }

    companion object {
        private val gate = Any()

        /** Called before the backup's directory swap while both copies are still intact.
         * Merges older v1 installations too. Never copies user text, model output or fill details. */
        fun preserve(current: File, incoming: File): Boolean = synchronized(gate) {
            runCatching {
                val dst = MissionExposure(incoming)
                val old = dst.read()
                val rows = MissionExposure(current).read().entries +
                    checkNotNull(MissionStore(current).all()).flatMap(PriceAccess::saved) +
                    checkNotNull(MissionStore(incoming).all()).flatMap(PriceAccess::saved)
                dst.write(old, rows)
            }.isSuccess
        }
    }
}
