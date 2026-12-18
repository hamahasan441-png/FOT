package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.Candle

/**
 * Columnar, primitive storage for imported records (bounded memory for million-row imports).
 * Absent values are stored as NaN internally and always surface as `null`; a stored NaN is never
 * a real value because the importer rejects non-finite input.
 */
class RecordTable(initialCapacity: Int = 1024) {
    var size: Int = 0
        private set
    private var t = LongArray(initialCapacity)
    private val cols = Array(COLUMN_COUNT) { DoubleArray(initialCapacity) }
    private var side = ByteArray(initialCapacity)

    fun add(r: DatasetRecord) {
        ensure(size + 1)
        t[size] = r.timestampMs
        val values = arrayOf(r.open, r.high, r.low, r.close, r.volume, r.bid, r.ask, r.price, r.size)
        for (i in 0 until COLUMN_COUNT) cols[i][size] = values[i] ?: Double.NaN
        side[size] = when (r.side) { "BUY" -> 1; "SELL" -> 2; "UNKNOWN" -> 3; else -> 0 }
        size++
    }

    fun timestamp(i: Int): Long = t[i]
    fun value(i: Int, column: Int): Double? = cols[column][i].takeUnless { it.isNaN() }
    fun sideAt(i: Int): String? = when (side[i].toInt()) { 1 -> "BUY"; 2 -> "SELL"; 3 -> "UNKNOWN"; else -> null }

    operator fun get(i: Int): DatasetRecord = DatasetRecord(
        timestampMs = t[i], open = value(i, OPEN), high = value(i, HIGH), low = value(i, LOW), close = value(i, CLOSE),
        volume = value(i, VOLUME), bid = value(i, BID), ask = value(i, ASK), price = value(i, PRICE), size = value(i, SIZE),
        side = sideAt(i),
    )

    fun toRecords(): List<DatasetRecord> = List(size) { get(it) }

    /** OHLC rows as candles. Absent volume becomes the documented placeholder; check `volumeAvailable`. */
    fun candles(): List<Candle> {
        val out = ArrayList<Candle>(size)
        for (i in 0 until size) {
            val o = cols[OPEN][i]
            if (o.isNaN()) continue
            val v = cols[VOLUME][i]
            out.add(Candle(t[i], o, cols[HIGH][i], cols[LOW][i], cols[CLOSE][i], if (v.isNaN()) com.fot.core.p23.marketdata.CandleProjection.VOLUME_ABSENT_PLACEHOLDER else v))
        }
        return out
    }

    private fun ensure(n: Int) {
        if (n <= t.size) return
        val cap = maxOf(n, t.size * 2)
        t = t.copyOf(cap)
        for (i in 0 until COLUMN_COUNT) cols[i] = cols[i].copyOf(cap)
        side = side.copyOf(cap)
    }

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
        const val COLUMN_COUNT = 9

        fun of(records: List<DatasetRecord>): RecordTable = RecordTable(maxOf(records.size, 1)).also { tbl -> records.forEach(tbl::add) }
    }
}
