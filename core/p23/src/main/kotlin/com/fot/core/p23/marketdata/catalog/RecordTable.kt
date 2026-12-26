package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import com.fot.core.p23.marketdata.CandleProjection
import com.fot.core.p23.marketdata.CandleReader

/**
 * Columnar, primitive storage for imported records (bounded memory for million-row imports).
 * A column takes memory only once a row has a value for it, so an OHLCV import does not pay for the
 * quote and trade columns. Absent values are stored as NaN internally and always surface as `null`; a stored NaN is never
 * a real value because the importer rejects non-finite input.
 */
class RecordTable(initialCapacity: Int = 1024) {
    var size: Int = 0
        private set
    private var t = LongArray(initialCapacity)
    private val cols = arrayOfNulls<DoubleArray>(STORED_COLUMNS)
    private var side: ByteArray? = null
    private var avail: LongArray? = null
    private var missingOpen = false

    /** True when at least one row states an availability time. */
    val hasAvailability: Boolean get() = avail != null

    /** True when at least one row has a turnover or a taker buy volume. */
    val hasTradeDetail: Boolean get() = cols[TURNOVER] != null || cols[TAKER_BUY_VOLUME] != null

    /** True when at least one row states something about a perpetual future. */
    val hasFutures: Boolean get() = FUTURES.any { cols[it] != null }

    /** True when at least one row has a bar of another market beside it. */
    val hasOther: Boolean get() = cols[OTHER_CLOSE] != null

    /** Heap bytes held by the allocated columns. */
    val allocatedBytes: Long get() =
        t.size * (8L + cols.count { it != null } * 8L + (if (side != null) 1L else 0L) + (if (avail != null) 8L else 0L))

    /** Heap bytes the table holds once one more row is added. */
    fun bytesForNextRow(): Long = if (size < t.size) allocatedBytes else allocatedBytes / t.size * grown(size + 1)

    fun add(r: DatasetRecord) {
        ensure(size + 1)
        t[size] = r.timestampMs
        put(OPEN, r.open); put(HIGH, r.high); put(LOW, r.low); put(CLOSE, r.close); put(VOLUME, r.volume)
        put(BID, r.bid); put(ASK, r.ask); put(PRICE, r.price); put(SIZE, r.size)
        put(TURNOVER, r.turnover); put(TAKER_BUY_VOLUME, r.takerBuyVolume)
        r.futures?.let { f ->
            put(FUNDING_INSIDE, f.fundingInside); put(FUNDING_AT_CLOSE, f.fundingAtClose); put(FUNDING_RATE, f.fundingRate)
            put(OPEN_INTEREST, f.openInterest); put(LONG_SHORT, f.longShort); put(TOP_LONG_SHORT, f.topLongShort)
        }
        r.other?.let { o -> put(OTHER_HIGH, o.high); put(OTHER_LOW, o.low); put(OTHER_CLOSE, o.close) }
        if (r.open == null) missingOpen = true
        val s: Byte = when (r.side) { "BUY" -> 1; "SELL" -> 2; "UNKNOWN" -> 3; else -> 0 }
        if (s != NO_SIDE) (side ?: ByteArray(t.size).also { side = it })[size] = s
        val available = r.availableAtMs
        if (available != null) (avail ?: LongArray(t.size) { NO_AVAILABILITY }.also { avail = it })[size] = available
        size++
    }

    /** Takes the newest row out again. */
    fun removeLast() {
        size--
        for (c in cols) if (c != null) c[size] = Double.NaN
        side?.let { it[size] = 0 }
        avail?.let { it[size] = NO_AVAILABILITY }
    }

    private fun put(column: Int, value: Double?) {
        if (value == null) return
        (cols[column] ?: DoubleArray(t.size) { Double.NaN }.also { cols[column] = it })[size] = value
    }

    private fun raw(i: Int, column: Int): Double {
        val c = cols[column] ?: return Double.NaN
        return c[i]
    }

    fun timestamp(i: Int): Long = t[i]
    fun value(i: Int, column: Int): Double? = raw(i, column).takeUnless { it.isNaN() }
    fun sideAt(i: Int): String? {
        val s = side ?: return null
        return when (s[i].toInt()) { 1 -> "BUY"; 2 -> "SELL"; 3 -> "UNKNOWN"; else -> null }
    }
    fun availableAt(i: Int): Long? {
        val a = avail ?: return null
        return a[i].takeUnless { it == NO_AVAILABILITY }
    }

    /** What row [i] states about a perpetual future, or null when it states nothing. */
    fun futuresAt(i: Int): FuturesState? = if (hasFutures) DatasetFuturesDetail.state { value(i, FUTURES.first + it) } else null

    /** The bar of the other market beside row [i], or null. */
    fun otherAt(i: Int): OtherBar? = if (hasOther) DatasetOther.bar { value(i, OTHERS.first + it) } else null

    operator fun get(i: Int): DatasetRecord = DatasetRecord(
        timestampMs = t[i], open = value(i, OPEN), high = value(i, HIGH), low = value(i, LOW), close = value(i, CLOSE),
        volume = value(i, VOLUME), bid = value(i, BID), ask = value(i, ASK), price = value(i, PRICE), size = value(i, SIZE),
        side = sideAt(i), availableAtMs = availableAt(i),
        turnover = value(i, TURNOVER), takerBuyVolume = value(i, TAKER_BUY_VOLUME), futures = futuresAt(i), other = otherAt(i),
    )

    fun toRecords(): List<DatasetRecord> = List(size) { get(it) }

    /** True when rows [a] and [b] hold identical values in every column (same rule as [DatasetRecord] equality). */
    fun sameValues(a: Int, b: Int): Boolean {
        side?.let { if (it[a] != it[b]) return false }
        avail?.let { if (it[a] != it[b]) return false }
        for (column in cols) {
            if (column == null) continue
            val x = column[a]
            val y = column[b]
            if (x.isNaN() && y.isNaN()) continue
            if (x.toRawBits() != y.toRawBits()) return false
        }
        return true
    }

    /**
     * Allocation-free candle view matching [candles]: rows without an open price are skipped and an
     * absent volume becomes the documented placeholder. Lets the quality validator scan a large
     * import without building a `List<Candle>`.
     */
    fun candleReader(): CandleReader {
        val self = this
        val rows: IntArray? = if (!missingOpen) null else {
            var count = 0
            for (i in 0 until size) if (!raw(i, OPEN).isNaN()) count++
            val picked = IntArray(count)
            var k = 0
            for (i in 0 until size) if (!raw(i, OPEN).isNaN()) picked[k++] = i
            picked
        }
        return object : CandleReader {
            override val size: Int = rows?.size ?: self.size
            private fun row(i: Int): Int = rows?.get(i) ?: i
            override fun timestampAt(i: Int): Long = self.t[row(i)]
            override fun openAt(i: Int): Double = self.raw(row(i), OPEN)
            override fun highAt(i: Int): Double = self.raw(row(i), HIGH)
            override fun lowAt(i: Int): Double = self.raw(row(i), LOW)
            override fun closeAt(i: Int): Double = self.raw(row(i), CLOSE)
            override fun volumeAt(i: Int): Double {
                val v = self.raw(row(i), VOLUME)
                return if (v.isNaN()) CandleProjection.VOLUME_ABSENT_PLACEHOLDER else v
            }
        }
    }

    /** OHLC rows as candles. Absent volume becomes the documented placeholder; check `volumeAvailable`. */
    fun candles(): List<Candle> {
        val out = ArrayList<Candle>(size)
        var state: FuturesState? = null
        for (i in 0 until size) {
            val o = raw(i, OPEN)
            if (o.isNaN()) continue
            // Most bars state the same as the one before, so they share it.
            futuresAt(i).let { if (it != state) state = it }
            val v = raw(i, VOLUME)
            out.add(Candle(t[i], o, raw(i, HIGH), raw(i, LOW), raw(i, CLOSE), if (v.isNaN()) com.fot.core.p23.marketdata.CandleProjection.VOLUME_ABSENT_PLACEHOLDER else v,
                value(i, TURNOVER), value(i, TAKER_BUY_VOLUME), state, otherAt(i)))
        }
        return out
    }

    private fun ensure(n: Int) {
        if (n <= t.size) return
        val old = t.size
        val cap = grown(n)
        t = t.copyOf(cap)
        for (i in cols.indices) cols[i] = cols[i]?.copyOf(cap)?.also { it.fill(Double.NaN, old, cap) }
        side = side?.copyOf(cap)
        avail = avail?.copyOf(cap)?.also { it.fill(NO_AVAILABILITY, old, cap) }
    }

    /** Capacity after growing to hold [n] rows: half again, so a large table does not double its heap. */
    private fun grown(n: Int): Int = maxOf(n, t.size + (t.size shr 1))

    companion object {
        const val OPEN = 0
        const val HIGH = 1
        const val LOW = 2
        const val CLOSE = 3
        const val VOLUME = 4
        const val BID = 5
        const val ASK = 6
        const val PRICE = 7
        const val SIZE = 8
        /** The columns that the price fingerprint covers. */
        const val COLUMN_COUNT = 9
        const val TURNOVER = 9
        const val TAKER_BUY_VOLUME = 10
        const val FUNDING_INSIDE = 11
        const val FUNDING_AT_CLOSE = 12
        const val FUNDING_RATE = 13
        const val OPEN_INTEREST = 14
        const val LONG_SHORT = 15
        const val TOP_LONG_SHORT = 16
        /** The columns of a perpetual future. */
        val FUTURES = FUNDING_INSIDE..TOP_LONG_SHORT
        const val OTHER_HIGH = 17
        const val OTHER_LOW = 18
        const val OTHER_CLOSE = 19
        /** The columns of the market beside this one. */
        val OTHERS = OTHER_HIGH..OTHER_CLOSE
        private const val STORED_COLUMNS = 20
        private const val NO_AVAILABILITY = Long.MIN_VALUE
        private const val NO_SIDE: Byte = 0

        fun of(records: List<DatasetRecord>): RecordTable = RecordTable(maxOf(records.size, 1)).also { tbl -> records.forEach(tbl::add) }
    }
}
