package com.fot.core.p23.marketdata.quotes

import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.QuoteTick
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** One day of quotes in one file. Times are open: [firstMs] and [lastMs] are the times of quotes. */
@Serializable
data class QuoteChunk(val day: Long, val quotes: Int, val firstMs: Long, val lastMs: Long, val bytes: Long, val sha256: String, /** Hours of the day, 0 to 23, that the source covered. */ val hours: Set<Int>)

/** Where quotes come from. Prices are whole numbers of 1 / [scale]. The source files are named by their checksums. */
@Serializable
data class QuoteManifest(
    val instrument: String,
    val source: String,
    val venue: String,
    val scale: Int,
    val licence: String,
    val synthetic: Boolean,
    val sourceSha256: Set<String> = emptySet(),
    val chunks: List<QuoteChunk> = emptyList(),
) {
    val quotes: Long get() = chunks.sumOf { it.quotes.toLong() }
    val bytes: Long get() = chunks.sumOf { it.bytes }
}

/** One quote: whole numbers of the price scale, and sizes as the source gives them. */
class RawQuote(var atMs: Long = 0, var bid: Long = 0, var ask: Long = 0, var bidSize: Float = 0f, var askSize: Float = 0f) {
    /** One object is filled again for every tick, because an hour can hold tens of thousands. */
    fun set(atMs: Long, bid: Long, ask: Long, askSize: Float, bidSize: Float): RawQuote {
        this.atMs = atMs; this.bid = bid; this.ask = ask; this.askSize = askSize; this.bidSize = bidSize
        return this
    }
}

sealed interface QuoteSave {
    data class Saved(val manifest: QuoteManifest, val newDays: Int, val keptDays: Int) : QuoteSave
    data class Refused(val code: String, val message: String) : QuoteSave
}

/**
 * Bid and ask as the source gave them, one compressed file for each day. A day is written to a second file, checked and
 * then moved, and it counts only once the manifest names it. So an interrupted import leaves whole days and nothing else.
 * Days that are there are never changed: other numbers for the same day are refused.
 */
class QuoteArchive(private val root: File, private val maxBytes: Long = 2L * 1_024 * 1_024 * 1_024) {
    private fun home(instrument: String, source: String) = File(root, name(instrument) + "/" + name(source))
    private fun store(dir: File) = P23JsonStore(File(dir, "manifest.json"), QuoteManifest.serializer())

    fun all(): List<QuoteManifest> = root.listFiles().orEmpty().filter { it.isDirectory }.flatMap { it.listFiles().orEmpty().toList() }.filter { it.isDirectory }
        .mapNotNull { (store(it).load() as? StoreLoadResult.Loaded)?.value }.sortedWith(compareBy({ it.instrument }, { it.source }))

    fun manifest(instrument: String, source: String): QuoteManifest? = (store(home(instrument, source)).load() as? StoreLoadResult.Loaded)?.value

    /** Opens an import. Quotes must come in the order of their time. [head] has no chunks. */
    @Synchronized fun open(head: QuoteManifest, cancelled: () -> Boolean = { false }): Writer {
        require(head.scale > 0 && head.chunks.isEmpty()) { "The scale must be positive." }
        val dir = home(head.instrument, head.source)
        dir.mkdirs()
        dir.listFiles().orEmpty().filter { it.name.endsWith(PART) }.forEach { it.delete() }
        return Writer(dir, head, cancelled)
    }

    inner class Writer internal constructor(private val dir: File, private val head: QuoteManifest, private val cancelled: () -> Boolean) : Closeable {
        private val store = store(dir)
        private var day = Long.MIN_VALUE
        private var out: ChunkWriter? = null
        private var last = Long.MIN_VALUE
        private val hours = sortedSetOf<Int>()
        private var newDays = 0
        private var keptDays = 0
        private var refused: QuoteSave.Refused? = null
        private var known: QuoteManifest = when (val got = store.load()) {
            is StoreLoadResult.Loaded -> got.value
            is StoreLoadResult.Empty -> head
            is StoreLoadResult.Corrupt -> head.also { refused = QuoteSave.Refused("QUOTES_DAMAGED", "The list of saved quotes for ${head.instrument} is damaged. Delete these quotes and import them again.") }
        }

        init {
            if (refused == null && (known.scale != head.scale || known.synthetic != head.synthetic || known.venue != head.venue))
                refused = QuoteSave.Refused("QUOTES_DIFFER", "The saved quotes of ${head.instrument} have another price scale or venue.")
        }

        /** The source covered this hour, also when it held no quote. */
        fun covers(hourStartMs: Long) { if (refused == null) { enter(Math.floorDiv(hourStartMs, DAY_MS)); hours += (Math.floorMod(hourStartMs, DAY_MS) / HOUR_MS).toInt() } }

        /** False when nothing more is taken. [finish] says why. */
        fun add(q: RawQuote): Boolean {
            if (refused != null) return false
            if (q.atMs < last || q.bid <= 0 || q.ask < q.bid) return stop("QUOTES_INVALID", "The quotes are not in the order of their time, or a price is impossible.")
            enter(Math.floorDiv(q.atMs, DAY_MS))
            if (refused != null) return false
            last = q.atMs
            (out ?: ChunkWriter(File(dir, "$day$PART"), day * DAY_MS, head.scale).also { out = it }).add(q)
            return true
        }

        private fun stop(code: String, text: String): Boolean { refused = QuoteSave.Refused(code, text); return false }

        private fun enter(d: Long) {
            if (d == day) return
            endDay()
            if (d < day) { stop("QUOTES_INVALID", "The days are not in order."); return }
            day = d
        }

        private fun endDay() {
            val w = out
            val covered = hours.toSet()
            out = null
            hours.clear()
            if (w == null || refused != null) { w?.abort(); return }
            if (cancelled()) { w.abort(); stop("CANCELLED", "The import was stopped. The days that were finished are saved."); return }
            val chunk = w.finish(day, covered)
            val before = known.chunks.firstOrNull { it.day == day }
            when {
                before != null && before.sha256 == chunk.sha256 -> { w.file.delete(); keptDays++ }
                before != null -> { w.file.delete(); stop("QUOTES_DIFFER", "Other quotes are saved for the same day. Nothing was changed. Delete the saved ones first if the new ones are right.") }
                known.bytes + chunk.bytes + others() > maxBytes -> { w.file.delete(); stop("QUOTES_FULL", "The limit for saved quotes is reached. The days before are saved.") }
                else -> {
                    Files.move(w.file.toPath(), File(dir, "$day$DONE").toPath(), StandardCopyOption.REPLACE_EXISTING)
                    val next = known.copy(chunks = (known.chunks + chunk).sortedBy { it.day }, sourceSha256 = known.sourceSha256 + head.sourceSha256)
                    if (store.save(next)) { known = next; newDays++ } else stop("STORAGE_ERROR", store.lastSaveWarning ?: "The quotes could not be saved.")
                }
            }
        }

        private fun others() = root.walkTopDown().filter { it.isFile && it.name.endsWith(DONE) && it.parentFile != dir }.sumOf { it.length() }

        fun finish(): QuoteSave {
            try { endDay() } catch (_: IOException) { stop("STORAGE_ERROR", "The phone could not save the quotes. Free some space and try again.") }
            return refused ?: QuoteSave.Saved(known, newDays, keptDays)
        }

        override fun close() { out?.abort(); out = null }
    }

    /** Reads quotes from [fromMs] until before [toMs]. Each day is checked before its first quote is given out. */
    fun read(m: QuoteManifest, fromMs: Long, toMs: Long, each: (RawQuote) -> Boolean) {
        val q = RawQuote()
        for (c in m.chunks) {
            if (c.lastMs < fromMs || c.firstMs >= toMs) continue
            val file = File(home(m.instrument, m.source), "${c.day}$DONE")
            if (!intact(file, c)) throw IOException("The quotes of ${m.instrument} on day ${c.day} are damaged or missing.")
            file.inputStream().buffered().use { raw -> if (!chunk(raw, m.scale, q) { if (q.atMs < fromMs) true else if (q.atMs >= toMs) false else each(q) } && q.atMs >= toMs) return }
        }
    }

    /** The same quotes for the event engine. The price step must be the one of the source or a whole part of it. */
    fun ticks(m: QuoteManifest, spec: InstrumentSpec, fromMs: Long, toMs: Long): Sequence<QuoteTick> = sequence {
        var number = 0L
        for (c in m.chunks) {
            if (c.lastMs < fromMs || c.firstMs >= toMs) continue
            val day = ArrayList<QuoteTick>(c.quotes)
            read(m.copy(chunks = listOf(c)), fromMs, toMs) { q ->
                day += QuoteTick(q.atMs * 1_000, ++number, spec.ticks(q.bid.toDouble() / m.scale), 0, spec.ticks(q.ask.toDouble() / m.scale), 0)
                true
            }
            yieldAll(day)
        }
    }

    /** Days whose file is missing or was changed. */
    fun damaged(m: QuoteManifest): List<Long> = m.chunks.filter { !intact(File(home(m.instrument, m.source), "${it.day}$DONE"), it) }.map { it.day }

    @Synchronized fun delete(instrument: String, source: String): Boolean = home(instrument, source).deleteRecursively()

    private fun intact(file: File, c: QuoteChunk) = file.isFile && file.length() == c.bytes && file.inputStream().use(::sha256) == c.sha256

    private class ChunkWriter(val file: File, private val baseMs: Long, scale: Int) {
        private val raw = FileOutputStream(file)
        private val digest = MessageDigest.getInstance("SHA-256")
        private val counted = object : OutputStream() {
            override fun write(b: Int) { raw.write(b); digest.update(b.toByte()) }
            override fun write(b: ByteArray, off: Int, len: Int) { raw.write(b, off, len); digest.update(b, off, len) }
        }
        private val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        private val out: DataOutputStream
        private var count = 0
        private var firstMs = 0L
        private var at = baseMs
        private var bid = 0L

        init {
            DataOutputStream(counted).apply { writeInt(MAGIC); writeInt(scale); writeLong(baseMs); flush() }
            out = DataOutputStream(DeflaterOutputStream(counted, deflater, 1 shl 16).buffered(1 shl 16))
        }

        fun add(q: RawQuote) {
            if (count == 0) firstMs = q.atMs
            out.writeByte(1)
            number(q.atMs - at); number(zigzag(q.bid - bid)); number(q.ask - q.bid)
            out.writeInt(q.bidSize.toRawBits()); out.writeInt(q.askSize.toRawBits())
            at = q.atMs; bid = q.bid
            count++
        }

        fun finish(day: Long, hours: Set<Int>): QuoteChunk {
            out.writeByte(0); out.writeInt(count)
            out.flush(); out.close(); deflater.end()
            // The bytes must be on the storage before the manifest names them.
            FileOutputStream(file, true).use { it.fd.sync() }
            return QuoteChunk(day, count, firstMs, at, file.length(), Hashing.hex(digest.digest()), hours)
        }

        fun abort() { runCatching { raw.close() }; deflater.end(); file.delete() }

        private fun number(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { out.writeByte(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; out.writeByte(x.toInt()) }
    }

    /** False when [each] did not want more. */
    private fun chunk(input: InputStream, scale: Int, q: RawQuote, each: () -> Boolean): Boolean {
        val head = DataInputStream(input)
        if (head.readInt() != MAGIC || head.readInt() != scale) throw IOException("Another format of quotes.")
        var at = head.readLong()
        var bid = 0L
        var count = 0
        val data = DataInputStream(InflaterInputStream(head).buffered(1 shl 16))
        fun number(): Long { var v = 0L; var s = 0; while (true) { val b = data.readByte().toInt(); v = v or ((b and 0x7f).toLong() shl s); if (b and 0x80 == 0) return v; s += 7; if (s > 63) throw IOException("A damaged number.") } }
        while (data.readByte().toInt() == 1) {
            at += number()
            val z = number(); bid += (z ushr 1) xor -(z and 1)
            q.atMs = at; q.bid = bid; q.ask = bid + number()
            q.bidSize = Float.fromBits(data.readInt()); q.askSize = Float.fromBits(data.readInt())
            count++
            if (!each()) return false
        }
        if (data.readInt() != count) throw IOException("The number of quotes is wrong.")
        return true
    }

    companion object {
        private const val MAGIC = 0x46_51_54_31
        private const val DAY_MS = 86_400_000L
        private const val HOUR_MS = 3_600_000L
        private const val PART = ".part"
        private const val DONE = ".quotes"
        private fun zigzag(v: Long) = (v shl 1) xor (v shr 63)
        private fun name(text: String) = text.uppercase().filter { it.isLetterOrDigit() || it == '-' }.also { require(it.length in 1..60) { "The name of the market or source cannot be used." } }
        private fun sha256(input: InputStream): String {
            val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 16)
            while (true) { val n = input.read(b); if (n < 0) break; d.update(b, 0, n) }
            return Hashing.hex(d.digest())
        }
    }
}
