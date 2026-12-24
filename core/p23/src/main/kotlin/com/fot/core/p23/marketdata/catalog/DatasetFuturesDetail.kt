package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.FuturesState
import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * What a source states about the perpetual future behind its bars. Present only when at least one bar has it. The
 * fingerprint of the dataset covers the values, because they change the result of a backtest.
 */
@Serializable
data class DatasetFuturesDetail(
    /** Bars that say which funding was paid in them, also when it was none. */
    val rowsWithFunding: Long,
    /** Bars after the first payment, so that there is a newest rate. */
    val rowsWithFundingRate: Long,
    val rowsWithOpenInterest: Long,
    /** Bars with the long accounts against the short ones. */
    val rowsWithLongShort: Long,
    /** Bars with the long positions of the largest traders against their short ones. */
    val rowsWithTopLongShort: Long,
    /** Values left out because they cannot be true. */
    val valuesDropped: Long,
) {
    companion object {
        /** The names of the values in a file, in the order of [RecordTable.FUTURES]. */
        val COLUMNS = listOf("funding_inside", "funding_at_close", "funding_rate", "open_interest", "long_short", "top_long_short")

        /**
         * False for a value that cannot be true: a payment of more than the whole position, or a size or a ratio that is
         * not positive. A zero stands there when the source had no value.
         */
        fun fits(column: Int, value: Double): Boolean = if (COLUMNS[column].startsWith("funding")) abs(value) <= 1.0 else value > 0.0

        fun state(value: (Int) -> Double?): FuturesState? = List(COLUMNS.size, value).let { v -> if (v.all { it == null }) null else FuturesState(v[0], v[1], v[2], v[3], v[4], v[5]) }

        fun of(table: RecordTable, dropped: Long): DatasetFuturesDetail? {
            if (!table.hasFutures) return null
            fun rows(vararg columns: Int): Long = (0 until table.size).count { i -> columns.all { table.value(i, it) != null } }.toLong()
            return DatasetFuturesDetail(rows(RecordTable.FUNDING_INSIDE, RecordTable.FUNDING_AT_CLOSE), rows(RecordTable.FUNDING_RATE), rows(RecordTable.OPEN_INTEREST),
                rows(RecordTable.LONG_SHORT), rows(RecordTable.TOP_LONG_SHORT), dropped)
        }
    }
}
