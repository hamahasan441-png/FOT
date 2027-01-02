package com.fot.core.p23.marketdata.quotes

import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.QuoteTick
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import com.fot.core.p23.storage.filesBelow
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
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** One day of quotes in one file. Times are open: [firstMs] and [lastMs] are the times of quotes. */
@Serializable
data class QuoteChunk(
    val day: Long, val quotes: Int, val firstMs: Long, val lastMs: Long, val bytes: Long, val sha256: String,
    /** Hours of the day, 0 to 23, that the source covered. */
    val hours: Set<Int>,
    /** Input files verified for this day. Null for older manifests which recorded only a global set. */
    val sourceSha256: Set<String>? = null,
)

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

    internal fun verifiedSources(chunk: QuoteChunk): Set<String> =
        chunk.sourceSha256 ?: sourceSha256.takeIf { it.size == 1 }.orEmpty()

    internal fun sameFeed(other: QuoteManifest) = instrument == other.instrument && source == other.source &&
        venue == other.venue && licence == other.licence && synthetic == other.synthetic && scale == other.scale

    internal fun ticksPerPoint(tickSize: BigDecimal): Long {
        require(scale > 0 && tickSize.signum() > 0)
        return try {
            BigDecimal.ONE.divide(tickSize.multiply(BigDecimal(scale))).longValueExact()
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Use the feed's price step of 1/$scale, or a whole subdivision.")
        }
    }
}

/** One quote: whole numbers of the price scale, and sizes as the source gives them. */
class RawQuote(var atMs: Long = 0, var bid: Long = 0, var ask: Long = 0, var bidSize: Float = 0f, var askSize: Float = 0f) {
    internal fun valid() = bid > 0 && ask >= bid && bidSize.isFinite() && bidSize >= 0f && askSize.isFinite() && askSize >= 0f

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
    // More than one importer can point to the same app directory. Publish and charge storage
    // under one lock, and let a resumed import retire its old writer before reusing a .part.
    private val writes = locks[root.canonicalPath.hashCode() and 31]
    private fun home(instrument: String, source: String) = File(root, name(instrument) + "/" + name(source)).canonicalFile
    private fun store(dir: File) = P23JsonStore(File(dir, "manifest.json"), QuoteManifest.serializer())

    private fun current(dir: File): QuoteManifest? = synchronized(writes) {
        val loaded = store(dir).load() as? StoreLoadResult.Loaded ?: return@synchronized null
        // A backup may predate the last completed day. Never replay it as the whole archive.
        loaded.value.takeIf { m -> !loaded.recoveredFromBackup && valid(m) && home(m.instrument, m.source) == dir }
    }

    private fun valid(m: QuoteManifest): Boolean =
        m.scale > 0 && usable(m.instrument) && usable(m.source) && m.chunks.isNotEmpty() &&
            m.chunks.zipWithNext().all { (a, b) -> a.day < b.day } &&
            m.chunks.all { c ->
                c.firstMs <= c.lastMs && Math.floorDiv(c.firstMs, DAY_MS) == c.day &&
                    Math.floorDiv(c.lastMs, DAY_MS) == c.day && c.quotes > 0 && c.bytes > 0 &&
                    c.sha256.length == 64 && c.hours.all { it in 0..23 } && m.sourceSha256.containsAll(c.sourceSha256.orEmpty())
            }

    fun all(): List<QuoteManifest> = root.listFiles().orEmpty().filter { it.isDirectory }
        .flatMap { it.listFiles().orEmpty().toList() }.filter { it.isDirectory }
        .mapNotNull { current(it.canonicalFile) }.sortedWith(compareBy({ it.instrument }, { it.source }))

    fun manifest(instrument: String, source: String): QuoteManifest? = current(home(instrument, source))
        ?.takeIf { it.instrument == instrument && it.source == source }

    /** Opens an import. Quotes must come in the order of their time. [head] has no chunks. */
    fun open(head: QuoteManifest, cancelled: () -> Boolean = { false }): Writer = synchronized(writes) {
        require(head.scale > 0 && head.chunks.isEmpty()) { "The scale must be positive." }
        val dir = home(head.instrument, head.source)
        dir.mkdirs()
        val writer = Writer(dir, head, cancelled)
        val old = writes.active[dir]
        if (writer.ready && old != null && !old.matches(head)) writer.refuseDifferent()
        if (writer.ready) {
            old?.close()
            dir.listFiles().orEmpty().filter { it.name.endsWith(PART) }.forEach { it.delete() }
            writes.active[dir] = writer
        }
        writer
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
        private var saved: QuoteSave.Saved? = null
        private var known: QuoteManifest = head

        internal val ready get() = refused == null && saved == null
        internal fun matches(m: QuoteManifest) = head.sameFeed(m)
        internal fun refuseDifferent() = stop("QUOTES_DIFFER", "The saved quotes have another instrument, source, licence, price scale or venue.")
        private fun damaged() = stop("QUOTES_DAMAGED", "The saved quotes or their manifest are damaged. Restore a verified copy before importing.")

        init {
            when (val got = store.load()) {
                is StoreLoadResult.Loaded -> when {
                    got.recoveredFromBackup || !valid(got.value) -> damaged()
                    !matches(got.value) -> refuseDifferent()
                    else -> known = got.value
                }
                is StoreLoadResult.Empty -> if (got.hadFiles || File(dir, "quarantine").exists()) damaged()
                is StoreLoadResult.Corrupt -> damaged()
            }
        }

        /** The source covered this hour, also when it held no quote. */
        fun covers(hourStartMs: Long) = synchronized(writes) {
            if (ready) {
                enter(Math.floorDiv(hourStartMs, DAY_MS))
                if (ready) hours += (Math.floorMod(hourStartMs, DAY_MS) / HOUR_MS).toInt()
            }
        }

        /** False when nothing more is taken. [finish] says why. */
        fun add(q: RawQuote): Boolean = synchronized(writes) {
            if (!ready) return false
            if (q.atMs < last || !q.valid()) return stop("QUOTES_INVALID", "The quotes have invalid times, prices or sizes.")
            enter(Math.floorDiv(q.atMs, DAY_MS))
            if (!ready) return false
            last = q.atMs
            try {
                (out ?: ChunkWriter(File(dir, "$day$PART"), day * DAY_MS, head.scale).also { out = it }).add(q)
                true
            } catch (_: IOException) {
                storageError()
            }
        }

        private fun storageError() = stop("STORAGE_ERROR", "The phone could not save the quotes. Free some space and try again.")
        private fun stop(code: String, text: String): Boolean { refused = QuoteSave.Refused(code, text); return false }

        private fun enter(d: Long) {
            if (d == day) return
            if (d < day) { stop("QUOTES_INVALID", "The days are not in order."); return }
            endDay()
            day = d
        }

        private fun endDay() {
            val w = out
            val covered = hours.toSet()
            out = null
            hours.clear()
            if (w == null) return
            try {
                if (!ready) return
                if (cancelled()) { stop("CANCELLED", "The import was stopped. The days that were finished are saved."); return }
                if (writes.active[dir] !== this) return
                val chunk = w.finish(day, covered)
                val before = known.chunks.firstOrNull { it.day == day }
                val file = File(dir, "$day$DONE")
                if (known.chunks.isNotEmpty() && current(dir) != known ||
                    known.chunks.isEmpty() && (store.file.exists() || File(dir, "quarantine").exists())) {
                    damaged()
                    return
                }
                if (known.chunks.isEmpty() && dir.listFiles().orEmpty().any { it.name.endsWith(DONE) && it != file }) {
                    damaged()
                    return
                }
                if (before != null && before.sha256 != chunk.sha256) {
                    stop("QUOTES_DIFFER", "Other quotes are saved for the same day. The saved day was kept.")
                    return
                }
                // A crash after the move may leave an unlisted day. Adopt only an exact match.
                if (before != null || file.exists()) {
                    if (!intact(file, before ?: chunk)) { damaged(); return }
                }
                if (before == null) {
                    if (known.bytes + chunk.bytes + others() > maxBytes) {
                        stop("QUOTES_FULL", "The limit for saved quotes is reached. The days before are saved.")
                        return
                    }
                    if (!file.exists()) Files.move(w.file.toPath(), file.toPath())
                }
                // A ZIP may agree on one day and conflict on another. Credit its checksum only
                // to days that matched. A multi-source legacy archive needs replay to prove lineage.
                val days = known.chunks.map { prior ->
                    val sources = known.verifiedSources(prior)
                    when {
                        prior == before -> prior.copy(sourceSha256 = sources + head.sourceSha256)
                        prior.sourceSha256 == null -> prior.copy(sourceSha256 = sources)
                        else -> prior
                    }
                }
                val next = known.copy(
                    chunks = if (before == null) (days + chunk.copy(sourceSha256 = head.sourceSha256)).sortedBy { it.day } else days,
                    sourceSha256 = known.sourceSha256 + head.sourceSha256,
                )
                if (next != known && !store.save(next)) {
                    stop("STORAGE_ERROR", store.lastSaveWarning ?: "The quotes could not be saved.")
                    return
                }
                known = next
                if (before == null) newDays++ else keptDays++
            } catch (_: IOException) {
                storageError()
            } finally {
                w.abort()
            }
        }

        private fun others() = root.filesBelow().filter { it.name.endsWith(DONE) && it.parentFile.canonicalFile != dir }.sumOf { it.length() }

        fun finish(): QuoteSave = synchronized(writes) {
            endDay()
            if (ready) saved = QuoteSave.Saved(known, newDays, keptDays)
            close()
            refused ?: checkNotNull(saved)
        }

        override fun close() = synchronized(writes) {
            if (ready) stop("QUOTES_CLOSED", "The quote writer was closed or replaced by another import.")
            out?.abort()
            out = null
            if (writes.active[dir] === this) writes.active.remove(dir)
            Unit
        }
    }

    private fun verify(m: QuoteManifest): File {
        val dir = home(m.instrument, m.source)
        val actual = current(dir)
        if (actual == null || !actual.sameFeed(m) || !actual.sourceSha256.containsAll(m.sourceSha256) ||
            !valid(m) || (actual.chunks != m.chunks && !actual.chunks.toHashSet().containsAll(m.chunks)))
            throw IOException("The quote manifest changed or is damaged.")
        return dir
    }

    /** Reads [fromMs, toMs). False stops the whole stream, including later days. */
    fun read(m: QuoteManifest, fromMs: Long, toMs: Long, each: (RawQuote) -> Boolean) {
        val dir = verify(m)
        for (c in m.chunks) {
            if (c.lastMs < fromMs || c.firstMs >= toMs) continue
            if (!readDay(dir, m, c, fromMs, toMs, each)) return
        }
    }

    private fun readDay(dir: File, m: QuoteManifest, c: QuoteChunk, fromMs: Long, toMs: Long, each: (RawQuote) -> Boolean): Boolean {
        val q = RawQuote()
        return File(dir, "${c.day}$DONE").inputStream().use { raw ->
            if (raw.channel.size() != c.bytes || sha256(raw) != c.sha256)
                throw IOException("The quotes of ${m.instrument} on day ${c.day} are damaged.")
            raw.channel.position(0)
            chunk(raw.buffered(), m.scale, c, q) {
                if (q.atMs < fromMs) true else if (q.atMs >= toMs) false else each(q)
            }
        }
    }

    /** Preserve integer prices, including whole subdivisions of the source's smallest price step. */
    fun ticks(m: QuoteManifest, spec: InstrumentSpec, fromMs: Long, toMs: Long): Sequence<QuoteTick> = sequence {
        require(plain(spec.symbol) == plain(m.instrument)) { "The instrument does not match these quotes." }
        val multiplier = m.ticksPerPoint(spec.tickSize)
        val dir = verify(m)
        var number = 0L
        for (c in m.chunks) {
            if (c.lastMs < fromMs || c.firstMs >= toMs) continue
            val day = ArrayList<QuoteTick>(minOf(c.quotes, 65_536))
            readDay(dir, m, c, fromMs, toMs) { q ->
                day += QuoteTick(Math.multiplyExact(q.atMs, 1_000L), ++number,
                    Math.multiplyExact(q.bid, multiplier), 0, Math.multiplyExact(q.ask, multiplier), 0)
                true
            }
            yieldAll(day)
        }
    }

    /** Days whose file is missing or was changed. */
    fun damaged(m: QuoteManifest): List<Long> = m.chunks.filter { !intact(File(home(m.instrument, m.source), "${it.day}$DONE"), it) }.map { it.day }

    fun delete(instrument: String, source: String): Boolean = synchronized(writes) {
        val dir = home(instrument, source)
        if (manifest(instrument, source) == null) return false
        writes.active[dir]?.close()
        dir.deleteRecursively()
    }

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
            try {
                DataOutputStream(counted).apply { writeInt(MAGIC); writeInt(scale); writeLong(baseMs); flush() }
                out = DataOutputStream(DeflaterOutputStream(counted, deflater, 1 shl 16).buffered(1 shl 16))
            } catch (e: IOException) {
                abort()
                throw e
            }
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
            // The digest wrapper deliberately leaves the underlying descriptor open for sync.
            raw.use {
                out.use { stream -> stream.writeByte(0); stream.writeInt(count) }
                it.fd.sync()
            }
            return QuoteChunk(day, count, firstMs, at, file.length(), Hashing.hex(digest.digest()), hours)
        }

        fun abort() { runCatching { raw.close() }; deflater.end(); file.delete() }

        private fun number(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { out.writeByte(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; out.writeByte(x.toInt()) }
    }

    /** False when [each] did not want more. */
    private fun chunk(input: InputStream, scale: Int, expected: QuoteChunk, q: RawQuote, each: () -> Boolean): Boolean {
        val head = DataInputStream(input)
        if (head.readInt() != MAGIC || head.readInt() != scale) throw IOException("Another format of quotes.")
        var at = head.readLong()
        if (at != expected.day * DAY_MS) throw IOException("Another day of quotes.")
        var bid = 0L
        var count = 0
        DataInputStream(InflaterInputStream(head).buffered(1 shl 16)).use { data ->
            fun number(): Long {
                var value = 0L
                var shift = 0
                while (true) {
                    val b = data.readUnsignedByte()
                    if (shift == 63 && b > 1) throw IOException("A damaged number.")
                    value = value or ((b and 0x7f).toLong() shl shift)
                    if (b < 128) return value
                    shift += 7
                }
            }
            while (true) {
                val marker = data.readUnsignedByte()
                if (marker == 0) break
                if (marker != 1 || ++count > expected.quotes) throw IOException("Invalid quote record.")
                val delta = number()
                if (delta !in 0 until DAY_MS) throw IOException("Invalid quote time.")
                at += delta
                val z = number()
                bid += (z ushr 1) xor -(z and 1)
                q.atMs = at; q.bid = bid; q.ask = bid + number()
                q.bidSize = Float.fromBits(data.readInt()); q.askSize = Float.fromBits(data.readInt())
                if (count == 1 && at != expected.firstMs || at > expected.lastMs || !q.valid())
                    throw IOException("Invalid quote time, price or size.")
                if (!each()) return false
            }
            if (data.readInt() != count || count != expected.quotes || at != expected.lastMs || data.read() != -1)
                throw IOException("The quote count or end time is wrong.")
        }
        return true
    }

    private class WriteGroup {
        val active = mutableMapOf<File, Writer>()
    }

    companion object {
        private val locks = Array(32) { WriteGroup() }
        private fun plain(text: String) = text.uppercase().filter { it.isLetterOrDigit() }
        private fun usable(text: String) = text.uppercase().count { it.isLetterOrDigit() || it == '-' } in 1..60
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
