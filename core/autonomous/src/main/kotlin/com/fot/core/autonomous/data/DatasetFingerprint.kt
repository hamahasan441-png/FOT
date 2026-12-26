package com.fot.core.autonomous.data

import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import java.security.MessageDigest

/**
 * The single dataset fingerprint (V5 H01).
 *
 * **v2 algorithm** (`fp2:` prefix + lowercase SHA-256 hex) over UTF-8 text:
 * ```
 * FOT-DSFP-2\n
 * tf=<timeframe minutes | NA>\n
 * then one line per candle, in the given order:
 * <openTimeEpochMs>,<o>,<h>,<l>,<c>,<v | NA>\n
 * ```
 * A bar of a perpetual carries six more values at the end of its line, each `NA` when it is not known: the funding paid
 * inside it and at its close, the newest rate, the open interest and the two ratios of long to short. They change what
 * a backtest gives. A bar with another market beside it goes on with `,other` and the high, low and close of that market.
 *
 * Each price and volume is written as the 16-digit lowercase hex of
 * `java.lang.Double.doubleToLongBits(x)` after normalising `-0.0` to `0.0`. The fingerprint
 * therefore does not depend on how a runtime formats doubles (JDK versions and ART differ). Volume is
 * written as `NA` when the source has no volume, so a volume-less dataset never hashes as if it
 * carried real zeros.
 *
 * The pre-V5 algorithms remain available as [legacyV1BacktestLab] and [legacyV1VectorBt], so
 * fingerprints stored by earlier versions still verify through [matches].
 */
object DatasetFingerprint {
    const val V2_PREFIX = "fp2:"
    private const val HEADER = "FOT-DSFP-2\n"

    fun v2(candles: List<Candle>, timeframeMinutes: Int?, volumeAvailable: Boolean = true): String {
        val h = hasher(timeframeMinutes)
        val row = arrayOfNulls<Double>(5)
        for (c in candles) {
            row[0] = c.open; row[1] = c.high; row[2] = c.low; row[3] = c.close
            row[4] = if (volumeAvailable) c.volume else null
            h.add(c.openTimeEpochMs, row, c.futures, c.other)
        }
        return h.finish()
    }

    /**
     * Incremental v2 hasher for streaming imports. With [extraColumns] null each row must be
     * `o,h,l,c,v` and the result equals [v2] over the same candles. With extra columns (quotes,
     * trades) a `cols=` header line names every column and each row carries one value per column;
     * a null value is written as `NA`.
     */
    fun hasher(timeframeMinutes: Int?, extraColumns: List<String>? = null): Hasher = Hasher(timeframeMinutes, extraColumns)

    class Hasher internal constructor(timeframeMinutes: Int?, columns: List<String>?) {
        private val md = MessageDigest.getInstance("SHA-256")
        private val sb = StringBuilder(160)
        private var finished = false

        init {
            sb.append(HEADER).append("tf=").append(timeframeMinutes?.toString() ?: "NA").append('\n')
            if (columns != null) sb.append("cols=").append(columns.joinToString(",")).append('\n')
            md.update(sb.toString().toByteArray(Charsets.UTF_8))
        }

        fun add(timestampMs: Long, values: Array<Double?>, futures: FuturesState? = null, other: OtherBar? = null) {
            check(!finished) { "hasher already finished" }
            sb.setLength(0)
            sb.append(timestampMs)
            for (v in values) put(v)
            futures?.run { put(fundingInside); put(fundingAtClose); put(fundingRate); put(openInterest); put(longShort); put(topLongShort) }
            other?.run { sb.append(",other"); put(high); put(low); put(close) }
            sb.append('\n')
            md.update(sb.toString().toByteArray(Charsets.UTF_8))
        }

        private fun put(value: Double?) {
            sb.append(',')
            if (value == null) sb.append("NA") else bits(sb, value)
        }

        fun finish(): String {
            finished = true
            return V2_PREFIX + hex(md.digest())
        }
    }

    /** Pre-V5 `BacktestLabEngine.fingerprintCandles` (no timeframe, `;` separator). */
    fun legacyV1BacktestLab(candles: List<Candle>): String {
        val sb = StringBuilder(candles.size * 24)
        for (c in candles) {
            sb.append(c.openTimeEpochMs).append(',').append(c.open).append(',').append(c.high).append(',')
                .append(c.low).append(',').append(c.close).append(',').append(c.volume).append(';')
        }
        return sha256(sb.toString())
    }

    /** Pre-V5 `VectorBtAdapter.datasetFingerprint` (`tf=` prefix, newline separator). */
    fun legacyV1VectorBt(candles: List<Candle>, timeframeMinutes: Int): String {
        val sb = StringBuilder()
        sb.append("tf=").append(timeframeMinutes).append('\n')
        candles.forEach { c ->
            sb.append(c.openTimeEpochMs).append(',').append(c.open).append(',').append(c.high).append(',')
                .append(c.low).append(',').append(c.close).append(',').append(c.volume).append('\n')
        }
        return sha256(sb.toString())
    }

    /** True when [stored] is the v2 fingerprint or either legacy v1 fingerprint of these candles. */
    fun matches(stored: String, candles: List<Candle>, timeframeMinutes: Int?, volumeAvailable: Boolean = true): Boolean {
        if (stored.startsWith(V2_PREFIX)) return stored == v2(candles, timeframeMinutes, volumeAvailable)
        if (stored == legacyV1BacktestLab(candles)) return true
        return timeframeMinutes != null && stored == legacyV1VectorBt(candles, timeframeMinutes)
    }

    internal fun bits(sb: StringBuilder, x: Double) {
        val v = if (x == 0.0) 0.0 else x
        val s = java.lang.Long.toHexString(java.lang.Double.doubleToLongBits(v))
        for (i in s.length until 16) sb.append('0')
        sb.append(s)
    }

    private fun sha256(text: String): String = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    internal fun hex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xff
            out[i * 2] = digits[b ushr 4]
            out[i * 2 + 1] = digits[b and 0x0f]
        }
        return String(out)
    }
}
