package com.fot.core.p23.marketdata.catalog

import com.fot.core.p23.common.Hashing
import kotlinx.serialization.Serializable
import java.nio.Buffer
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * When the records of a dataset could be known (Phase 03 point-in-time repair). Present only when
 * the source supplied at least one availability time.
 */
@Serializable
data class DatasetAvailability(
    val rowsWithAvailability: Long,
    /** Rows whose source states no availability time. Unknown, never assumed to be on time. */
    val rowsUnknown: Long,
    /**
     * Largest delay between the moment a record was complete (the close of a bar, the time of an
     * event) and the moment it was available. Zero when every stated record was on time.
     */
    val maxLagMs: Long,
    /** Hash over the availability of every row, in row order. Part of the dataset identity. */
    val fingerprint: String,
) {
    companion object {
        const val FINGERPRINT_PREFIX = "av1:"

        /**
         * Summarises [table], or returns null when no row states an availability time. [barMs] is the
         * bar length for OHLC data (a bar is complete at open + [barMs]) and 0 for events.
         */
        fun of(table: RecordTable, barMs: Long): DatasetAvailability? {
            if (!table.hasAvailability) return null
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteBuffer.allocate(8 * 1024)
            var stated = 0L
            var maxLag = 0L
            for (i in 0 until table.size) {
                val available = table.availableAt(i)
                if (available != null) {
                    stated++
                    maxLag = maxOf(maxLag, available - (table.timestamp(i) + barMs))
                }
                buffer.putLong(available ?: Long.MIN_VALUE)
                if (!buffer.hasRemaining()) {
                    digest.update(buffer.array())
                    // Buffer, not ByteBuffer: the covariant override is missing before Android 9.
                    (buffer as Buffer).clear()
                }
            }
            digest.update(buffer.array(), 0, buffer.position())
            return DatasetAvailability(stated, table.size - stated, maxLag, FINGERPRINT_PREFIX + Hashing.hex(digest.digest()))
        }
    }
}

/** One provenance fact that differs between a stored dataset and a later import of the same content. */
data class ProvenanceDifference(val field: String, val stored: String, val offered: String)
