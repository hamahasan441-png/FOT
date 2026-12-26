package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.Factor
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.RecordTable

/** Several imported datasets on one time axis, or the reason why there is no such panel. */
sealed interface FactorMarket {
    class Ready(
        val panel: FactorPanel,
        val datasetIds: List<String>,
        /** Open time of every bar of the axis. */
        val openTimes: LongArray,
        val barMs: Long,
    ) : FactorMarket {
        fun blockReason(factor: Factor): String? = factor.expression.missing(panel.fields)?.let { "Requires $it in every dataset." }
    }

    data class Unavailable(val reason: String) : FactorMarket

    companion object {
        const val MAX_INSTRUMENTS = 30
        const val MAX_BARS = 2_048

        /**
         * The dataset [primaryId] and one dataset for every other instrument of the same kind and
         * timeframe. [developmentLimit] gives the first time that research on a dataset must not
         * read, or null when that cannot be checked. The panel ends before all of these times and
         * begins at [fromMs] at the earliest.
         * A bar that a source does not have stays missing; no price is carried forward.
         */
        fun load(catalog: FileDatasetCatalog, primaryId: String, maxBars: Int = MAX_BARS, fromMs: Long? = null, developmentLimit: (String) -> Long?): FactorMarket {
            val primary = catalog.get(primaryId) ?: return Unavailable("The selected dataset is not in the catalog.")
            val timeframe = primary.resolution.timeframe ?: return Unavailable("The selected dataset has no bars.")
            blocked(primary)?.let { return Unavailable(it) }
            val barMs = timeframe.minutes * 60_000L
            val chosen = listOf(primary) + peers(catalog, primary).take(MAX_INSTRUMENTS - 1)
            if (chosen.size < FactorLibrary.MIN_PANEL) return Unavailable(
                "Needs at least ${FactorLibrary.MIN_PANEL} instruments of the same kind with ${timeframe.label} bars in the same period. The catalog has ${chosen.size}.")
            var end = primary.timeRangeUtc.lastEventMs + barMs
            for (m in chosen) end = minOf(end, developmentLimit(m.datasetId) ?: return Unavailable("Cannot verify frozen research history."))
            val lastOpen = end - barMs
            val firstOpen = maxOf(lastOpen - (maxBars - 1) * barMs, fromMs ?: Long.MIN_VALUE)
            val tables = chosen.map { m ->
                val table = catalog.records(m.datasetId, firstOpen, lastOpen) ?: return Unavailable("The records of ${m.instrument} cannot be read.")
                for (i in 1 until table.size) if (table.timestamp(i) <= table.timestamp(i - 1)) return Unavailable("The bars of ${m.instrument} are not in time order.")
                table
            }
            val times = tables.flatMapTo(java.util.TreeSet<Long>()) { t -> List(t.size) { t.timestamp(it) } }.toLongArray()
            if (times.isEmpty()) return Unavailable("No bars before the start of the reserved data.")
            fun column(read: (RecordTable, Int) -> Double?) = tables.map { table ->
                val row = DoubleArray(times.size) { Double.NaN }
                var at = 0
                for (i in 0 until table.size) {
                    while (times[at] < table.timestamp(i)) at++
                    read(table, i)?.let { row[at] = it }
                }
                row
            }
            val columns = buildMap {
                put(FactorField.OPEN, column { t, i -> t.value(i, RecordTable.OPEN) })
                put(FactorField.HIGH, column { t, i -> t.value(i, RecordTable.HIGH) })
                put(FactorField.LOW, column { t, i -> t.value(i, RecordTable.LOW) })
                put(FactorField.CLOSE, column { t, i -> t.value(i, RecordTable.CLOSE) })
                val given = chosen.map(::fields).reduce { a, b -> a intersect b }
                if (FactorField.VOLUME in given) put(FactorField.VOLUME, column { t, i -> t.value(i, RecordTable.VOLUME) })
                if (FactorField.VWAP in given) put(FactorField.VWAP, column { t, i ->
                    val volume = t.value(i, RecordTable.VOLUME)
                    val turnover = t.value(i, RecordTable.TURNOVER)
                    if (volume == null || turnover == null || volume <= 0.0) null else turnover / volume
                })
                if (FactorField.BOUGHT in given) put(FactorField.BOUGHT, column { t, i -> t.value(i, RecordTable.TAKER_BUY_VOLUME) })
                for ((field, at) in FUTURES + OTHERS) if (field in given) put(field, column { t, i -> t.value(i, at) })
            }
            return Ready(FactorPanel(chosen.map { it.instrument }, times.size, columns), chosen.map { it.datasetId }, times, barMs)
        }

        /** One dataset for every other instrument of the same kind and timeframe, the ones that share most time with [primary] first. */
        internal fun peers(catalog: FileDatasetCatalog, primary: DatasetManifest): List<DatasetManifest> = catalog.list().filter {
            it.resolution.timeframe == primary.resolution.timeframe && it.assetClass == primary.assetClass && it.instrumentType == primary.instrumentType &&
                !it.instrument.equals(primary.instrument, true) && blocked(it) == null && overlap(it, primary) > 0
        }.groupBy { it.instrument.uppercase() }.toSortedMap().values
            .map { same -> same.sortedWith(compareByDescending<DatasetManifest> { overlap(it, primary) }.thenBy { it.other != null }.thenBy { it.datasetId }).first() }
            .sortedWith(compareByDescending<DatasetManifest> { overlap(it, primary) }.thenBy { it.instrument })

        /** What a formula can read from the bars of [m]. */
        internal fun fields(m: DatasetManifest): Set<FactorField> = buildSet {
            add(FactorField.OPEN); add(FactorField.HIGH); add(FactorField.LOW); add(FactorField.CLOSE)
            m.futuresDetail?.let { f ->
                if (FactorPanel.enough(f.rowsWithFundingRate, m.recordCount)) add(FactorField.FUNDING)
                if (FactorPanel.enough(f.rowsWithOpenInterest, m.recordCount)) add(FactorField.OPEN_INTEREST)
                if (FactorPanel.enough(f.rowsWithLongShort, m.recordCount)) add(FactorField.LONG_SHORT)
                if (FactorPanel.enough(f.rowsWithTopLongShort, m.recordCount)) add(FactorField.TOP_LONG_SHORT)
            }
            m.other?.let { if (FactorPanel.enough(it.bars, m.recordCount)) addAll(OTHERS.keys) }
            if (!m.capabilities.hasVolume || m.volumeSemantics != DatasetVolumeSemantics.EXCHANGE) return@buildSet
            add(FactorField.VOLUME)
            val detail = m.tradeDetail ?: return@buildSet
            if (FactorPanel.enough(detail.rowsWithTurnover, m.recordCount)) add(FactorField.VWAP)
            if (FactorPanel.enough(detail.rowsWithTakerBuyVolume, m.recordCount)) add(FactorField.BOUGHT)
        }

        private val FUTURES = mapOf(FactorField.FUNDING to RecordTable.FUNDING_RATE, FactorField.OPEN_INTEREST to RecordTable.OPEN_INTEREST,
            FactorField.LONG_SHORT to RecordTable.LONG_SHORT, FactorField.TOP_LONG_SHORT to RecordTable.TOP_LONG_SHORT)
        private val OTHERS = mapOf(FactorField.OTHER_HIGH to RecordTable.OTHER_HIGH, FactorField.OTHER_LOW to RecordTable.OTHER_LOW, FactorField.OTHER_CLOSE to RecordTable.OTHER_CLOSE)

        /** Why a dataset is not evidence about a market, or null. */
        internal fun blocked(m: DatasetManifest): String? = when {
            m.isSynthetic -> "Synthetic data cannot be compared as market data."
            m.licence == DatasetLicence.UNKNOWN -> "The dataset has no declared licence."
            (m.availability?.maxLagMs ?: 0L) > 0L -> "The bars of this dataset were published after their close."
            else -> null
        }

        private fun overlap(a: DatasetManifest, b: DatasetManifest): Long =
            minOf(a.timeRangeUtc.lastEventMs, b.timeRangeUtc.lastEventMs) - maxOf(a.timeRangeUtc.firstEventMs, b.timeRangeUtc.firstEventMs)
    }
}
