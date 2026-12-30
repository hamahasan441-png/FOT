package com.fot.core.p23.marketdata.catalog

/** Read a numeric field from records.csv without allocating a String for ordinary prices.
 * Use one correctly rounded division only when both integer operands are exactly
 * representable as doubles. Leave every other case, including old file syntax, to the
 * platform parser. The stored text and the precision of the resulting candle never change.
 */
internal object RecordDecimal {
    private val powers = DoubleArray(19).also { values ->
        values[0] = 1.0
        // 10^18 = 2^18 * 5^18. The odd part still fits in 53 bits.
        for (i in 1 until values.size) values[i] = values[i - 1] * 10
    }

    fun read(line: String, start: Int, end: Int): Double {
        if (end - start in 1..19 && line[start] in '0'..'9') {
            var n = 0L
            var point = -1
            var digits = 0
            var i = start
            while (i < end) {
                val ch = line[i]
                if (ch == '.' && point < 0) point = i
                else if (ch in '0'..'9' && digits < 18) {
                    n = 10 * n + (ch - '0')
                    digits++
                } else return line.substring(start, end).toDouble()
                i++
            }
            val exact = n.toDouble()
            if (point < 0) return exact
            if (exact.toLong() == n) return exact / powers[end - point - 1]
        }
        return line.substring(start, end).toDouble()
    }
}
