package com.fot.core.p23.marketdata.catalog

import com.fot.core.p23.common.Hashing
import kotlinx.serialization.Serializable
import java.nio.Buffer
import java.nio.ByteBuffer
import java.security.MessageDigest

/** What a source states about the trades inside its bars. Present only when at least one bar has it. */
@Serializable
data class DatasetTradeDetail(
    /** Bars with the traded value in the quote currency. Value divided by volume is the bar's VWAP. */
    val rowsWithTurnover: Long,
    /** Bars with the volume bought by the side that took liquidity. */
    val rowsWithTakerBuyVolume: Long,
    /** Values left out because they contradict the bar: a VWAP outside low..high, or more bought than traded. */
    val valuesDropped: Long,
    /** Hash over both columns in row order. Part of the dataset identity. */
    val fingerprint: String,
) {
    companion object {
        const val FINGERPRINT_PREFIX = "td1:"

        /** Rounded turnover of a bar with little volume can miss the range slightly. */
        private const val RANGE_TOLERANCE = 1e-3

        fun turnoverFits(turnover: Double, volume: Double, low: Double, high: Double): Boolean =
            if (volume == 0.0) turnover == 0.0
            else turnover / volume in low * (1 - RANGE_TOLERANCE)..high * (1 + RANGE_TOLERANCE)

        fun boughtFits(bought: Double, volume: Double): Boolean = bought in 0.0..volume * (1 + 1e-9)

        fun of(table: RecordTable, dropped: Long): DatasetTradeDetail? {
            if (!table.hasTradeDetail) return null
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteBuffer.allocate(16 * 512)
            var turnover = 0L
            var bought = 0L
            for (i in 0 until table.size) {
                val value = table.value(i, RecordTable.TURNOVER)
                val taker = table.value(i, RecordTable.TAKER_BUY_VOLUME)
                if (value != null) turnover++
                if (taker != null) bought++
                buffer.putDouble(value ?: Double.NaN).putDouble(taker ?: Double.NaN)
                if (!buffer.hasRemaining()) {
                    digest.update(buffer.array())
                    (buffer as Buffer).clear()
                }
            }
            digest.update(buffer.array(), 0, buffer.position())
            return DatasetTradeDetail(turnover, bought, dropped, FINGERPRINT_PREFIX + Hashing.hex(digest.digest()))
        }
    }
}
