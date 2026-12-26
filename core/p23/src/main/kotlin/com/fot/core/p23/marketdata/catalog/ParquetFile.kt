package com.fot.core.p23.marketdata.catalog

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.io.Writer
import java.util.zip.GZIPInputStream

/**
 * Reads a flat Parquet file and writes its rows as CSV, so that the CSV importer checks every row as it checks any other
 * file. Only what flat tables of prices use is read: the physical types of numbers, text and time; PLAIN and dictionary
 * values; data pages of version 1 and 2; no compression, Snappy or Gzip. Everything else is refused with its name, never
 * guessed. Times become epoch milliseconds; a part of a millisecond is cut off.
 *
 * One page of each column is held at a time, in arrays of primitives, so a file of ticks with a single large row group
 * needs no more memory than a small one. Every length in the file is checked against what is left before it is used, so
 * a damaged or hostile file ends with [Refused] and not with a crash or a large allocation.
 */
object ParquetFile {
    class Refused(message: String) : IllegalArgumentException(message)

    /** What [toCsv] did. */
    data class Converted(val rows: Long, val columns: List<String>, val rowGroups: Int, val codecs: Set<String>, val subMillisecondCut: Boolean)

    private val MAGIC = byteArrayOf('P'.code.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), '1'.code.toByte())
    private const val MAX_FOOTER = 16 shl 20
    private const val MAX_PAGE = 64 shl 20
    private const val MAX_PAGE_VALUES = 1 shl 22
    private const val HEADER_WINDOW = 1 shl 14
    private const val JULIAN_EPOCH_DAY = 2_440_588L
    private const val DAY_MS = 86_400_000L

    fun isParquet(head: ByteArray): Boolean = head.size >= 4 && head.copyOf(4).contentEquals(MAGIC)

    private enum class Kind { BOOLEAN, INT32, INT64, INT96, FLOAT, DOUBLE, BYTE_ARRAY, FIXED }
    private enum class Time { NONE, MILLIS, MICROS, NANOS, DAYS }
    private class Column(val name: String, val kind: Kind, val optional: Boolean, val text: Boolean, val time: Time)

    /** Writes a header line and one line for each row to [out]. At most [maxRows] rows are read. */
    fun toCsv(file: File, out: Writer, maxRows: Long = Long.MAX_VALUE): Converted = try {
        RandomAccessFile(file, "r").use { raf -> convert(raf, out, maxRows) }
    } catch (_: EOFException) {
        throw Refused("The file ends too early. It may be cut off.")
    }

    private fun convert(raf: RandomAccessFile, out: Writer, maxRows: Long): Converted {
        val length = raf.length()
        if (length < 12) throw Refused("The file is too short to be Parquet.")
        val tail = ByteArray(8).also { raf.seek(length - 8); raf.readFully(it) }
        if (!tail.copyOfRange(4, 8).contentEquals(MAGIC)) throw Refused("The file does not end like a Parquet file. It may be cut off.")
        val footerLength = le32(tail, 0).toLong()
        if (footerLength <= 0 || footerLength > MAX_FOOTER || footerLength > length - 12) throw Refused("The description at the end of the file is damaged.")
        val footer = ByteArray(footerLength.toInt()).also { raf.seek(length - 8 - footerLength); raf.readFully(it) }
        val meta = Thrift(footer).struct()
        val schema = meta.list(2).map { it as? Map<*, *> ?: throw Refused("The description of the file is damaged.") }
        if (schema.size < 2) throw Refused("The file has no columns.")
        if (schema.drop(1).any { (it[5] as? Long ?: 0L) > 0 }) throw Refused("Nested columns cannot be read. Save the table flat, one value per column.")
        val columns = schema.drop(1).map(::column)
        val groups = meta.list(4).map { it as? Map<*, *> ?: throw Refused("The description of the file is damaged.") }
        val codecs = LinkedHashSet<String>()
        var rows = 0L
        var cut = false
        out.write(columns.joinToString(",") { quote(it.name) }); out.write("\n")
        for (group in groups) {
            if (rows >= maxRows) break
            val chunks = group.list(1).map { it as? Map<*, *> ?: throw Refused("The description of the file is damaged.") }
            if (chunks.size != columns.size) throw Refused("A row group has ${chunks.size} columns and the schema ${columns.size}.")
            val count = group[3] as? Long ?: throw Refused("A row group does not state its rows.")
            if (count < 0) throw Refused("A row group states a negative number of rows.")
            val readers = chunks.mapIndexed { i, chunk ->
                if (chunk[1] != null) throw Refused("The data of a column lies in another file.")
                ColumnReader(raf, length, columns[i], chunk.struct(3), count).also { codecs += codecName(it.codec) }
            }
            val take = minOf(count, maxRows - rows)
            for (r in 0 until take) {
                for ((i, reader) in readers.withIndex()) {
                    if (i > 0) out.write(",")
                    val at = reader.next()
                    reader.page.write(at, out)
                }
                out.write("\n")
            }
            rows += take
            cut = cut || readers.any { it.cut }
        }
        return Converted(rows, columns.map { it.name }, groups.size, codecs, cut)
    }

    private fun column(e: Map<*, *>): Column {
        val name = (e[4] as? ByteArray)?.decodeToString() ?: throw Refused("A column has no name.")
        if ((e[3] as? Long) == 2L) throw Refused("The column $name repeats values in a row, which a table of prices does not do.")
        val kind = when ((e[1] as? Long)?.toInt()) {
            0 -> Kind.BOOLEAN; 1 -> Kind.INT32; 2 -> Kind.INT64; 3 -> Kind.INT96; 4 -> Kind.FLOAT; 5 -> Kind.DOUBLE; 6 -> Kind.BYTE_ARRAY; 7 -> Kind.FIXED
            else -> throw Refused("The column $name has no known type.")
        }
        val logical = e[10] as? Map<*, *>
        val converted = (e[6] as? Long)?.toInt()
        if (logical?.get(5) != null || converted == 5) throw Refused("The column $name holds decimals of a fixed scale. Save prices as floating point numbers.")
        val time = when {
            kind == Kind.INT96 -> Time.NANOS
            logical?.get(8) is Map<*, *> -> (logical[8] as Map<*, *>).struct(2).let { u ->
                when { u.containsKey(1) -> Time.MILLIS; u.containsKey(2) -> Time.MICROS; u.containsKey(3) -> Time.NANOS; else -> throw Refused("The time unit of $name is not known.") }
            }
            logical?.get(6) != null || converted == 6 -> Time.DAYS
            converted == 9 -> Time.MILLIS
            converted == 10 -> Time.MICROS
            else -> Time.NONE
        }
        val text = kind == Kind.BYTE_ARRAY && (logical?.get(1) != null || converted == 0 || logical?.get(4) != null || converted == 4)
        if (kind == Kind.FIXED || kind == Kind.BYTE_ARRAY && !text) throw Refused("The column $name holds bytes that are no text and no number.")
        return Column(name, kind, (e[3] as? Long) == 1L, text, time)
    }

    private fun codecName(codec: Int) = when (codec) {
        0 -> "none"; 1 -> "Snappy"; 2 -> "Gzip"; 3 -> "LZO"; 4 -> "Brotli"; 5 -> "LZ4"; 6 -> "Zstandard"; 7 -> "LZ4"; else -> "codec $codec"
    }

    /** The values of one page: numbers as the bits of a long, text as strings, and whether each is there. */
    private class Page(val c: Column, val size: Int) {
        val bits: LongArray? = if (c.text) null else LongArray(size)
        val text: Array<String?>? = if (c.text) arrayOfNulls(size) else null
        val present = BooleanArray(size)

        fun copy(from: Page, i: Int, to: Int) {
            if (text != null) text[to] = from.text!![i] else bits!![to] = from.bits!![i]
            present[to] = true
        }

        fun write(i: Int, out: Writer) {
            if (!present[i]) return
            if (text != null) { out.write(quote(text[i]!!)); return }
            val v = bits!![i]
            out.write(when (c.kind) {
                Kind.FLOAT -> java.lang.Float.intBitsToFloat(v.toInt()).toString()
                Kind.DOUBLE -> java.lang.Double.longBitsToDouble(v).toString()
                Kind.BOOLEAN -> (v == 1L).toString()
                else -> v.toString()
            })
        }
    }

    /** Reads the pages of one column chunk one after the other. */
    private class ColumnReader(private val raf: RandomAccessFile, fileLength: Long, private val c: Column, m: Map<*, *>, private val rows: Long) {
        val codec = m.int(4)
        private var offset: Long
        private val end: Long
        private var dictionary: Page? = null
        private var consumed = 0L
        var page = Page(c, 0); private set
        private var at = 0
        var cut = false; private set

        init {
            if (codec !in 0..2) throw Refused("The column ${c.name} is compressed with ${codecName(codec)}. FOT reads files without compression, with Snappy or with Gzip.")
            val dictionaryAt = (m[11] as? Long)?.takeIf { it > 0 }
            offset = minOf(dictionaryAt ?: Long.MAX_VALUE, m[9] as? Long ?: throw Refused("A column does not say where its data begins."))
            val size = m[7] as? Long ?: throw Refused("A column does not state its size.")
            end = offset + size
            if (offset < 4 || size <= 0 || end > fileLength - 8) throw Refused("The column ${c.name} points outside of the file.")
        }

        /** The index in [page] of the next value. */
        fun next(): Int {
            while (at >= page.size) load()
            return at++
        }

        private fun load() {
            if (offset >= end || consumed >= rows) throw Refused("The column ${c.name} ends before all its values.")
            val header = header()
            val compressed = header.int(3)
            if (compressed < 0 || offset + compressed > end) throw Refused("A page of ${c.name} is longer than its column.")
            val raw = ByteArray(compressed).also { raf.seek(offset); raf.readFully(it) }
            offset += compressed
            val plainSize = header.int(2)
            if (plainSize < 0 || plainSize > MAX_PAGE) throw Refused("A page of ${c.name} is too large.")
            when (header.int(1)) {
                2 -> {
                    val n = header.struct(7).int(1)
                    if (n < 0 || n > MAX_PAGE_VALUES) throw Refused("The dictionary of ${c.name} is too large.")
                    val values = Values(inflate(raw, codec, plainSize), 0)
                    dictionary = Page(c, n).also { d -> for (i in 0 until n) store(d, i, values) }
                }
                0 -> {
                    val d = header.struct(5)
                    val n = count(d.int(1))
                    val bytes = inflate(raw, codec, plainSize)
                    var p = 0
                    val defined = if (c.optional) {
                        if (bytes.size < 4) throw Refused("A page of ${c.name} is damaged.")
                        val len = le32(bytes, 0)
                        if (len < 0 || 4 + len > bytes.size) throw Refused("A page of ${c.name} is damaged.")
                        Hybrid(bytes, 4, 4 + len, 1).take(n).also { p = 4 + len }
                    } else null
                    fill(n, defined, Values(bytes, p), d.int(2))
                }
                3 -> {
                    val d = header.struct(8)
                    val n = count(d.int(1))
                    val defLength = d.int(5)
                    if (d.int(6) != 0) throw Refused("The column ${c.name} repeats values in a row.")
                    if (defLength < 0 || defLength > raw.size) throw Refused("A page of ${c.name} is damaged.")
                    val defined = if (c.optional) Hybrid(raw, 0, defLength, 1).take(n) else null
                    val body = raw.copyOfRange(defLength, raw.size)
                    val values = if (d[7] as? Boolean ?: true) inflate(body, codec, plainSize - defLength) else body
                    fill(n, defined, Values(values, 0), d.int(4))
                }
                else -> Unit // Index pages carry no values.
            }
        }

        /** A page header has no stated length: it is read from a window that grows until the header fits. */
        private fun header(): Map<*, *> {
            var window = minOf(end - offset, HEADER_WINDOW.toLong()).toInt()
            while (true) {
                val buffer = ByteArray(window).also { raf.seek(offset); raf.readFully(it) }
                val t = Thrift(buffer)
                try {
                    val header = t.struct()
                    offset += t.position
                    return header
                } catch (e: Refused) {
                    if (window.toLong() >= end - offset || window >= MAX_FOOTER) throw e
                    window = minOf(end - offset, window * 4L).toInt()
                }
            }
        }

        private fun count(n: Int): Int {
            if (n < 0 || n > MAX_PAGE_VALUES || consumed + n > rows) throw Refused("A page of ${c.name} states more values than its row group.")
            consumed += n
            return n
        }

        private fun fill(n: Int, defined: IntArray?, v: Values, encoding: Int) {
            val out = Page(c, n)
            val present = defined?.count { it == 1 } ?: n
            when (encoding) {
                0 -> for (i in 0 until n) if (defined == null || defined[i] == 1) store(out, i, v)
                2, 8 -> if (present > 0) {
                    val d = dictionary ?: throw Refused("The column ${c.name} uses a dictionary that is missing.")
                    val width = v.byte()
                    if (width > 32) throw Refused("A page of ${c.name} is damaged.")
                    val idx = Hybrid(v.bytes, v.position, v.bytes.size, width).take(present)
                    var k = 0
                    for (i in 0 until n) if (defined == null || defined[i] == 1) {
                        val j = idx[k++]
                        if (j < 0 || j >= d.size) throw Refused("A value of ${c.name} points outside of its dictionary.")
                        out.copy(d, j, i)
                    }
                }
                else -> throw Refused("The column ${c.name} uses encoding $encoding. FOT reads PLAIN and dictionary values; save the file with the usual settings.")
            }
            page = out
            at = 0
        }

        /** Reads one PLAIN value; times become epoch milliseconds. */
        private fun store(out: Page, i: Int, v: Values) {
            out.present[i] = true
            if (c.text) { out.text!![i] = v.text(); return }
            val bits = out.bits!!
            bits[i] = when (c.kind) {
                Kind.INT32 -> time(v.long(4).toInt().toLong())
                Kind.INT64 -> time(v.long(8))
                Kind.INT96 -> {
                    val nanos = v.long(8)
                    val day = v.long(4)
                    if (nanos % 1_000_000L != 0L) cut = true
                    (day - JULIAN_EPOCH_DAY) * DAY_MS + Math.floorDiv(nanos, 1_000_000L)
                }
                Kind.FLOAT -> v.long(4)
                Kind.DOUBLE -> v.long(8)
                Kind.BOOLEAN -> v.bit()
                else -> throw Refused("The column ${c.name} cannot be read.")
            }
        }

        private fun time(x: Long): Long = when (c.time) {
            Time.NONE, Time.MILLIS -> x
            Time.MICROS -> { if (x % 1_000L != 0L) cut = true; Math.floorDiv(x, 1_000L) }
            Time.NANOS -> { if (x % 1_000_000L != 0L) cut = true; Math.floorDiv(x, 1_000_000L) }
            Time.DAYS -> x * DAY_MS
        }
    }

    private fun quote(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun inflate(raw: ByteArray, codec: Int, size: Int): ByteArray = when (codec) {
        0 -> raw
        1 -> snappy(raw, size)
        2 -> try {
            GZIPInputStream(ByteArrayInputStream(raw)).use { input ->
                val out = ByteArrayOutputStream(size.coerceIn(0, MAX_PAGE))
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_PAGE) throw Refused("A page is too large.")
                }
                out.toByteArray()
            }
        } catch (_: IOException) {
            throw Refused("A Gzip page is damaged.")
        }
        else -> throw Refused("Unknown compression.")
    }

    /** Snappy, as format_description.txt of the Snappy project describes it. */
    internal fun snappy(input: ByteArray, expected: Int): ByteArray {
        var p = 0
        var length = 0L
        var shift = 0
        while (true) {
            if (p >= input.size || shift > 28) throw Refused("A Snappy block is damaged.")
            val b = input[p++].toInt() and 0xFF
            length = length or ((b and 0x7F).toLong() shl shift)
            if (b < 0x80) break
            shift += 7
        }
        if (length > MAX_PAGE || expected in 0 until length) throw Refused("A Snappy block is larger than its page.")
        val out = ByteArray(length.toInt())
        var o = 0
        while (p < input.size) {
            val tag = input[p++].toInt() and 0xFF
            if (tag and 3 == 0) {
                var len = (tag ushr 2) + 1
                if (len > 60) {
                    val extra = len - 60
                    if (p + extra > input.size) throw Refused("A Snappy block is damaged.")
                    var x = 0L
                    for (i in 0 until extra) x = x or ((input[p + i].toLong() and 0xFF) shl (8 * i))
                    if (x + 1 > Int.MAX_VALUE) throw Refused("A Snappy block is damaged.")
                    len = (x + 1).toInt()
                    p += extra
                }
                if (p + len > input.size || o + len > out.size) throw Refused("A Snappy block is damaged.")
                System.arraycopy(input, p, out, o, len); p += len; o += len
            } else {
                val len: Int
                val offset: Int
                when (tag and 3) {
                    1 -> {
                        if (p >= input.size) throw Refused("A Snappy block is damaged.")
                        len = 4 + ((tag ushr 2) and 7)
                        offset = ((tag ushr 5) shl 8) or (input[p++].toInt() and 0xFF)
                    }
                    2 -> {
                        if (p + 2 > input.size) throw Refused("A Snappy block is damaged.")
                        len = (tag ushr 2) + 1
                        offset = (input[p].toInt() and 0xFF) or ((input[p + 1].toInt() and 0xFF) shl 8)
                        p += 2
                    }
                    else -> {
                        if (p + 4 > input.size) throw Refused("A Snappy block is damaged.")
                        len = (tag ushr 2) + 1
                        offset = le32(input, p)
                        p += 4
                    }
                }
                if (offset <= 0 || offset > o || o + len > out.size) throw Refused("A Snappy block is damaged.")
                for (i in 0 until len) out[o + i] = out[o - offset + i]
                o += len
            }
        }
        if (o != out.size) throw Refused("A Snappy block is shorter than it says.")
        return out
    }

    private fun le32(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

    private fun Map<*, *>.int(id: Int): Int = (this[id] as? Long)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: throw Refused("The file lacks a field that it needs ($id).")
    private fun Map<*, *>.struct(id: Int): Map<*, *> = this[id] as? Map<*, *> ?: throw Refused("The file lacks a part that it needs ($id).")
    private fun Map<*, *>.list(id: Int): List<*> = this[id] as? List<*> ?: throw Refused("The file lacks a list that it needs ($id).")

    /** Values of one page, read one after the other. */
    private class Values(val bytes: ByteArray, var position: Int) {
        private var bits = 0

        fun byte(): Int { if (position >= bytes.size) throw Refused("A page ends too early."); return bytes[position++].toInt() and 0xFF }
        private fun need(n: Int) { if (n < 0 || position + n > bytes.size) throw Refused("A page ends too early.") }
        fun long(n: Int): Long { need(n); var x = 0L; for (i in 0 until n) x = x or ((bytes[position + i].toLong() and 0xFF) shl (8 * i)); position += n; return x }
        fun text(): String { val len = long(4).toInt(); need(len); return bytes.decodeToString(position, position + len).also { position += len } }

        /** PLAIN booleans are packed eight to a byte, the first in the lowest bit. */
        fun bit(): Long {
            val at = position + bits / 8
            if (at >= bytes.size) throw Refused("A page ends too early.")
            return ((bytes[at].toInt() shr (bits++ % 8)) and 1).toLong()
        }
    }

    /** The mix of runs and bit-packed groups that Parquet uses for levels and dictionary indices. */
    private class Hybrid(private val b: ByteArray, private var p: Int, private val end: Int, private val width: Int) {
        fun take(n: Int): IntArray {
            val out = IntArray(n)
            var k = 0
            val bytesOfValue = (width + 7) / 8
            while (k < n) {
                if (p >= end) throw Refused("A page ends before its values.")
                var header = 0L
                var shift = 0
                while (true) {
                    if (p >= end || shift > 35) throw Refused("A page is damaged.")
                    val x = b[p++].toInt() and 0xFF
                    header = header or ((x and 0x7F).toLong() shl shift)
                    if (x < 0x80) break
                    shift += 7
                }
                if (header and 1L == 0L) {
                    val count = header ushr 1
                    if (p + bytesOfValue > end) throw Refused("A page is damaged.")
                    var v = 0
                    for (i in 0 until bytesOfValue) v = v or ((b[p + i].toInt() and 0xFF) shl (8 * i))
                    p += bytesOfValue
                    repeat(minOf(count, (n - k).toLong()).toInt()) { out[k++] = v }
                } else {
                    val groups = header ushr 1
                    val bytes = groups * width
                    if (p + bytes > end) throw Refused("A page is damaged.")
                    val values = (groups * 8).toInt()
                    for (i in 0 until values) {
                        if (k >= n) break
                        var v = 0
                        for (bit in 0 until width) {
                            val at = i * width + bit
                            if ((b[p + at / 8].toInt() shr (at % 8)) and 1 == 1) v = v or (1 shl bit)
                        }
                        out[k++] = v
                    }
                    p += bytes.toInt()
                }
            }
            return out
        }
    }

    /** The compact protocol of Thrift, read into maps by field id, lists, numbers, booleans and bytes. */
    private class Thrift(private val b: ByteArray, var position: Int = 0) {
        private var depth = 0

        private fun byte(): Int { if (position >= b.size) throw Refused("The description of the file is damaged."); return b[position++].toInt() and 0xFF }
        private fun varint(): Long {
            var x = 0L
            var shift = 0
            while (true) {
                val v = byte()
                x = x or ((v and 0x7F).toLong() shl shift)
                if (v < 0x80) return x
                shift += 7
                if (shift > 63) throw Refused("The description of the file is damaged.")
            }
        }
        private fun zigzag(): Long { val v = varint(); return (v ushr 1) xor -(v and 1) }

        fun struct(): Map<Int, Any?> {
            if (++depth > 32) throw Refused("The description of the file is nested too deep.")
            val out = HashMap<Int, Any?>()
            var id = 0
            while (true) {
                val h = byte()
                if (h == 0) break
                val type = h and 0x0F
                val delta = h ushr 4
                id = if (delta != 0) id + delta else zigzag().toInt()
                out[id] = when (type) { 1 -> true; 2 -> false; else -> value(type) }
            }
            depth--
            return out
        }

        private fun value(type: Int): Any? = when (type) {
            1, 2 -> byte() == 1
            3 -> byte().toByte().toLong()
            4, 5, 6 -> zigzag()
            7 -> {
                if (position + 8 > b.size) throw Refused("The description of the file is damaged.")
                var x = 0L
                for (i in 0 until 8) x = x or ((b[position + i].toLong() and 0xFF) shl (8 * i))
                position += 8
                java.lang.Double.longBitsToDouble(x)
            }
            8 -> {
                val n = varint()
                if (n < 0 || n > b.size - position) throw Refused("The description of the file is damaged.")
                b.copyOfRange(position, position + n.toInt()).also { position += n.toInt() }
            }
            9, 10 -> {
                val h = byte()
                val size = (h ushr 4).let { if (it == 15) varint() else it.toLong() }
                if (size < 0 || size > b.size - position) throw Refused("The description of the file is damaged.")
                List(size.toInt()) { value(h and 0x0F) }
            }
            11 -> {
                val size = varint()
                if (size < 0 || size > b.size - position) throw Refused("The description of the file is damaged.")
                if (size == 0L) emptyMap<Any?, Any?>() else { val kv = byte(); (0 until size).associate { value(kv ushr 4) to value(kv and 0x0F) } }
            }
            12 -> struct()
            else -> throw Refused("The description of the file is damaged.")
        }
    }
}
