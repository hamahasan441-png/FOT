package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.ExpectedClosureRule
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.RawQuote
import org.tukaani.xz.LZMAInputStream
import java.io.File
import java.io.IOException
import java.io.Writer
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.ZoneOffset

/** What one record of a BI5 file is. [spanName] is the period that one file covers. */
internal enum class Bi5Kind(val minutes: Int, val label: String, val recordBytes: Int) {
    TICK(0, "ticks", 20), MINUTE(1, "one-minute candles", 24), HOUR(60, "one-hour candles", 24), DAY(1_440, "daily candles", 24)
}

/** A BI5 file states no date and no symbol. Both come from its folders: `XAUUSD/2024/00/31/BID_candles_min_1.bi5`. */
internal class Bi5File(val file: File, val name: String, val symbol: String, val kind: Bi5Kind, val ask: Boolean, val startMs: Long, val endMs: Long) {
    companion object {
        // Dukascopy's current daily export uses a zero-based month and a day in the filename.
        private val DAILY_TICKS = Regex("""(?:.*/)?([^/]+)/(\d{4})/(\d{2})/(\d{2})_ticks\.bi5""", RegexOption.IGNORE_CASE)
        private val PATH = Regex("(?:.*/)?([^/]+)/(\\d{4})/(?:(\\d{2})/)?(?:(\\d{2})/)?(?:(\\d{2})h_ticks|(BID|ASK)_candles_(min|hour|day)_1)\\.bi5", RegexOption.IGNORE_CASE)

        /** Null when the folders do not state one symbol and one real date. The first month is 00. */
        fun of(root: File, name: String): Bi5File? {
            DAILY_TICKS.matchEntire(name)?.let { daily ->
                val (symbol, year, month, day) = daily.destructured
                val date = runCatching { LocalDate.of(year.toInt(), month.toInt() + 1, day.toInt()) }.getOrNull() ?: return null
                return Bi5File(File(root, name), name, symbol.uppercase(), Bi5Kind.TICK, false, millis(date), millis(date.plusDays(1)))
            }
            val (symbol, year, month, day, hour, side, unit) = PATH.matchEntire(name)?.destructured ?: return null
            val kind = when (unit.lowercase()) { "" -> Bi5Kind.TICK; "min" -> Bi5Kind.MINUTE; "hour" -> Bi5Kind.HOUR; else -> Bi5Kind.DAY }
            if (month.isEmpty() != (kind == Bi5Kind.DAY) || day.isEmpty() != (kind == Bi5Kind.DAY || kind == Bi5Kind.HOUR)) return null
            val date = runCatching { LocalDate.of(year.toInt(), if (month.isEmpty()) 1 else month.toInt() + 1, if (day.isEmpty()) 1 else day.toInt()) }.getOrNull() ?: return null
            if (hour.isNotEmpty() && hour.toInt() > 23) return null
            val start = millis(date) + (hour.toIntOrNull() ?: 0) * HOUR_MS
            val end = when (kind) {
                Bi5Kind.TICK -> start + HOUR_MS
                Bi5Kind.MINUTE -> millis(date.plusDays(1))
                Bi5Kind.HOUR -> millis(date.plusMonths(1))
                Bi5Kind.DAY -> millis(date.plusYears(1))
            }
            return Bi5File(File(root, name), name, symbol.uppercase(), kind, side.equals("ASK", ignoreCase = true), start, end)
        }

        private fun millis(date: LocalDate) = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        private const val HOUR_MS = 3_600_000L
    }
}

/**
 * Builds bars from Dukascopy BI5 files (LZMA, big-endian records) and writes them as CSV for
 * [CsvDatasetImporter], which does every further check. One file at a time is unpacked in memory.
 */
internal object Bi5Bars {
    internal fun scaleFor(instrument: String): Int? {
        val wanted = instrument.uppercase().filter { it.isLetterOrDigit() }
        return PRICE_SCALE[wanted] ?: PRICE_SCALE.filterKeys { symbol ->
            CLASS_MARKS.any { symbol.startsWith(wanted + it) }
        }.values.distinct().singleOrNull()
    }

    sealed interface Outcome {
        class Written(val volume: DatasetVolumeSemantics, val averageSpread: Double?, val notes: List<String>) : Outcome
        class Refused(val code: String, val message: String) : Outcome
    }

    /**
     * [closed] says when the market does not trade; a file that is missing then is not missed. Files with ticks also give
     * their bid and ask, unchanged, to the archive that [quotes] opens for the price scale of the symbol.
     */
    fun write(all: List<Bi5File>, instrument: String, timeframe: Timeframe, closed: ExpectedClosureRule?, out: Writer, quotes: ((Int) -> QuoteArchive.Writer)? = null): Outcome {
        val symbol = all.map { it.symbol }.distinct().singleOrNull() ?: return Outcome.Refused("BI5_MIXED", "The ZIP holds files of more than one symbol: ${all.map { it.symbol }.distinct().take(5).joinToString()}. Import each symbol on its own.")
        val wanted = instrument.uppercase().filter { it.isLetterOrDigit() }
        if (symbol != wanted && CLASS_MARKS.none { symbol.startsWith(wanted + it) }) return Outcome.Refused("BI5_SYMBOL", "The files are for $symbol, not for $instrument.")
        val scale = PRICE_SCALE[symbol] ?: return Outcome.Refused("BI5_PRICE_SCALE", "BI5 files hold whole numbers, and FOT does not know the price scale of $symbol. Export this symbol as CSV.")
        val kind = all.map { it.kind }.distinct().singleOrNull() ?: return Outcome.Refused("BI5_MIXED", "The ZIP holds ${all.map { it.kind.label }.distinct().joinToString(" and ")}. Import each kind on its own.")
        if (kind.minutes > timeframe.minutes) return Outcome.Refused("BI5_TIMEFRAME", "The files hold ${kind.label}. ${timeframe.label} bars cannot be built from them.")
        if (kind == Bi5Kind.TICK && all.any { it.endMs - it.startMs != all.first().endMs - all.first().startMs })
            return Outcome.Refused("BI5_MIXED", "Import daily and hourly tick archives separately. Their timestamps start at different boundaries.")
        val ask = all.all { it.ask }
        val files = all.filter { it.ask == ask }.sortedBy { it.startMs }
        files.zipWithNext().firstOrNull { (a, b) -> b.startMs < a.endMs }?.let { (a, b) -> return Outcome.Refused("BI5_MIXED", "${a.name} and ${b.name} cover the same time.") }

        val bars = BarWriter(files, timeframe.minutes * 60_000L, scale.toDouble(), closed, out)
        val unitMs = kind.minutes * 60_000L
        val archive = if (kind == Bi5Kind.TICK) quotes?.invoke(scale) else null
        val quote = RawQuote()
        var counted = 0L
        var spreads = 0L
        var invalid = 0L
        var still = 0L
        var empty = 0
        out.write("timestamp,open,high,low,close,volume\n")
        for (f in files) {
            if (archive != null) {
                for (hour in f.startMs until f.endMs step HOUR_MS) archive.covers(hour)
            }
            if (f.file.length() == 0L) { empty++; continue }
            var last = -1L
            val problem = records(f) { r ->
                val at = r.int(0) * (if (kind == Bi5Kind.TICK) 1L else 1_000L)
                if (at < last || (at == last && kind != Bi5Kind.TICK) || f.startMs + at >= f.endMs || (unitMs > 0L && at % unitMs != 0L)) return@records false
                last = at
                if (kind == Bi5Kind.TICK) {
                    val a = r.int(4)
                    val b = r.int(8)
                    quote.set(f.startMs + at, b, a, r.float(12), r.float(16))
                    if (!quote.valid()) invalid++
                    else {
                        bars.add(f.startMs + at, b, b, b, b, 1.0)
                        archive?.add(quote)
                        counted++
                        spreads += a - b
                    }
                } else {
                    val o = r.int(4); val c = r.int(8); val l = r.int(12); val h = r.int(16)
                    val v = r.float(20).toDouble()
                    if (l <= 0L || h < maxOf(o, c) || l > minOf(o, c) || !v.isFinite() || v < 0.0) invalid++
                    else if (v == 0.0) still++
                    else bars.add(f.startMs + at, o, h, l, c, v)
                }
                true
            }
            if (problem) return Outcome.Refused("BI5_DAMAGED", "${f.name} is not a complete BI5 file. Load it again or take it out of the ZIP.")
        }
        bars.finish()
        if (bars.written == 0L) return Outcome.Refused("BI5_EMPTY", "The files hold no price for a whole ${timeframe.label} bar.")
        val spread = if (counted > 0) BigDecimal(spreads / scale.toDouble() / counted).round(MathContext(4)) else null
        return Outcome.Written(
            if (kind == Bi5Kind.TICK) DatasetVolumeSemantics.TICK_COUNT else DatasetVolumeSemantics.QUOTED,
            spread?.toDouble(),
            buildList {
                add("Built from ${files.size} BI5 file(s) with ${kind.label}, ${if (ask) "ask" else "bid"} prices.")
                if (spread != null) add("The spread was ${spread.stripTrailingZeros().toPlainString()} on average over $counted quotes.")
                if (all.size > files.size) add("${all.size - files.size} file(s) with ask prices were not used.")
                if (invalid > 0) add("$invalid record(s) with an impossible price or size were left out.")
                if (still > 0) add("$still candle(s) without a quote were left out: the source fills them with the last price.")
                if (bars.cut > 0) add("${bars.cut} bar(s) at the start or end were left out, because the files do not cover them whole.")
                if (bars.missingHours > 0) add("Files for ${bars.missingHours} hour(s) outside the weekend are missing.")
                if (empty > 0) add("$empty file(s) are empty.")
            },
        )
    }

    /** Puts prices in time order into bars. Only the first and the last bar can lack a part of their time. */
    private class BarWriter(files: List<Bi5File>, private val barMs: Long, private val scale: Double, private val closed: ExpectedClosureRule?, private val out: Writer) {
        private val from = files.first().startMs
        private val until = files.last().endMs
        val missingHours = files.zipWithNext().sumOf { (a, b) -> openHours(a.endMs, b.startMs) }
        var written = 0L; private set
        var cut = 0; private set
        private var start = Long.MIN_VALUE
        private var o = 0L; private var h = 0L; private var l = 0L; private var c = 0L; private var v = 0.0

        fun add(time: Long, open: Long, high: Long, low: Long, close: Long, volume: Double) {
            if (time - start >= barMs || start == Long.MIN_VALUE) {
                finish()
                start = Math.floorDiv(time, barMs) * barMs
                o = open; h = high; l = low; v = 0.0
            }
            if (high > h) h = high
            if (low < l) l = low
            c = close
            v += volume
        }

        fun finish() {
            if (start == Long.MIN_VALUE) return
            if (openHours(start, from) > 0 || openHours(until, start + barMs) > 0) { cut++; return }
            out.write("$start,${o / scale},${h / scale},${l / scale},${c / scale},$v\n")
            written++
        }

        private fun openHours(fromMs: Long, untilMs: Long): Long {
            if (untilMs <= fromMs) return 0L
            val hours = (untilMs - fromMs) / HOUR_MS
            return hours - (closed?.closedBars(fromMs, HOUR_MS, hours) ?: 0L)
        }
    }

    private class Record(private val bytes: ByteArray) {
        var at = 0
        /** An unsigned 32-bit number, the highest byte first. */
        fun int(offset: Int): Long {
            val p = at + offset
            return ((bytes[p].toLong() and 0xff) shl 24) or ((bytes[p + 1].toLong() and 0xff) shl 16) or ((bytes[p + 2].toLong() and 0xff) shl 8) or (bytes[p + 3].toLong() and 0xff)
        }
        fun float(offset: Int): Float = Float.fromBits(int(offset).toInt())
    }

    /** Hands every record to [read]. True when the file cannot be read to its end or [read] refuses a record. */
    private inline fun records(f: Bi5File, read: (Record) -> Boolean): Boolean {
        val size = f.kind.recordBytes
        val buffer = ByteArray(size * 4_096)
        val record = Record(buffer)
        var total = 0L
        try {
            f.file.inputStream().buffered().use { raw ->
                LZMAInputStream(raw, MAX_DECODER_KB).use { input ->
                    while (true) {
                        var filled = 0
                        while (filled < buffer.size) {
                            val n = input.read(buffer, filled, buffer.size - filled)
                            if (n < 0) break
                            filled += n
                        }
                        total += filled
                        if (filled % size != 0 || total > MAX_UNPACKED_BYTES) return true
                        for (p in 0 until filled step size) {
                            record.at = p
                            if (!read(record)) return true
                        }
                        if (filled < buffer.size) return false
                    }
                }
            }
        } catch (_: IOException) {
            return true
        }
        @Suppress("UNREACHABLE_CODE")
        return false
    }

    private const val HOUR_MS = 3_600_000L
    /** Memory that one file may ask the decoder for. */
    private const val MAX_DECODER_KB = 64 * 1_024
    /** The busiest hours hold some hundred thousand ticks of 20 bytes. */
    private const val MAX_UNPACKED_BYTES = 128L * 1_024 * 1_024
    /** Marks that the source puts between the name and the currency of an index or a commodity: `USA500IDXUSD`. */
    private val CLASS_MARKS = listOf("IDX", "CMD")

    /**
     * Whole numbers per price unit. Checked against the instrument list of dukascopy-node 1.40.0 (MIT).
     * A symbol that is not here is refused: a wrong scale would shift every price by a power of ten.
     */
    private val PRICE_SCALE: Map<String, Int> = buildMap {
        fun scale(value: Int, symbols: String) = symbols.split(' ').forEach { put(it, value) }
        scale(100_000, "AUDCAD AUDCHF AUDNZD AUDSGD AUDUSD CADCHF CADHKD CHFSGD EURAUD EURCAD EURCHF EURDKK EURGBP EURHKD EURNOK EURNZD EURPLN EURSEK EURSGD EURTRY EURUSD")
        scale(100_000, "GBPAUD GBPCAD GBPCHF GBPNZD GBPUSD HKDJPY NZDCAD NZDCHF NZDUSD USDCAD USDCHF USDCNH USDDKK USDHKD USDILS USDMXN USDNOK USDPLN USDRON USDSEK USDSGD USDTRY USDZAR")
        scale(10_000, "EURCZK USDCZK USDTHB COPPERCMDUSD GASCMDUSD")
        scale(1_000, "AUDJPY CADJPY CHFJPY EURJPY GBPJPY NZDJPY SGDJPY TRYJPY USDJPY ZARJPY EURHUF USDHUF")
        scale(1_000, "XAUUSD XAGUSD XPDCMDUSD XPTCMDUSD BRENTCMDUSD LIGHTCMDUSD DIESELCMDUSD ADAUSD")
        scale(1_000, "USA30IDXUSD USA500IDXUSD USATECHIDXUSD USSC2000IDXUSD DOLLARIDXUSD DEUIDXEUR EUSIDXEUR FRAIDXEUR GBRIDXGBP ESPIDXEUR ITAIDXEUR NLDIDXEUR CHEIDXCHF JPNIDXJPY HKGIDXHKD CHIIDXUSD AUSIDXAUD INDIDXUSD SGDIDXSGD PLNIDXPLN")
        scale(100, "VOLIDXUSD USDAED USDSAR")
        for (coin in listOf("BTC", "ETH", "LTC", "BCH")) for (money in listOf("USD", "EUR", "CHF", "GBP")) put(coin + money, 10)
    }
}
