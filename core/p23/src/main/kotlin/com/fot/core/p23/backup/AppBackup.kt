package com.fot.core.p23.backup

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.fetch.BoundedZipExtractor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One stored file of a backup. */
@Serializable
data class BackupFile(val path: String, val bytes: Long, val sha256: String)

/** The list that ends every backup file. A file without it was cut off and is refused. */
@Serializable
data class BackupManifest(
    val format: Int,
    val app: String,
    val versionCode: Int,
    val versionName: String,
    val createdAtMs: Long,
    val priceHistory: Boolean,
    val files: List<BackupFile>,
) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

sealed interface BackupResult {
    /** [leftOut] names files that hold a text like an AI key and were not written. */
    data class Done(val manifest: BackupManifest, val leftOut: List<String> = emptyList()) : BackupResult
    data class Refused(val message: String) : BackupResult
    /** The file needs its password. [wrong] when one was given that does not open it. */
    data class Locked(val wrong: Boolean) : BackupResult
}

/** What happened to a restore when the app started. */
enum class RestoreOutcome { NONE, RESTORED, FAILED }

/**
 * One file with everything the app stored in [root] (`files/` on the phone), and the way back.
 *
 * The AI key, the identity of this installation and the record of AI spending are kept outside [root], so a
 * backup never holds them. A file with a text like an AI key, for example one that was typed into the chat,
 * is left out as well. With a password the whole file is locked ([BackupLock]).
 *
 * A restore never writes into data that is in use. The file is checked and unpacked next to it ([prepare]),
 * the owner agrees ([agree]), and the app exchanges the folders when it starts again, before anything reads
 * them ([finish]). What was there before is kept until the owner deletes it ([deleteEarlier]) or goes back
 * to it ([goBack]).
 */
class AppBackup(
    private val root: File,
    private val versionCode: Int,
    private val versionName: String,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val freeBytes: () -> Long = { root.usableSpace },
) {
    private val work = File(root, WORK)
    private val fresh = File(work, "new")
    private val earlier = File(work, "earlier")
    private val agreed = File(work, "agreed")
    private val begun = File(work, "begun")

    /** Bytes of the stored data, and of the price history apart from it. */
    fun sizes(): Pair<Long, Long> {
        val (prices, data) = list(true).partition { isPrice(it) }
        fun bytes(paths: List<String>) = paths.sumOf { File(root, it).length() }
        return bytes(data) to bytes(prices)
    }

    private fun list(priceHistory: Boolean): List<String> = ROOTS.flatMap { top ->
        File(root, top).walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.filter { belongs(it) && (priceHistory || !isPrice(it)) }
    }.sorted()

    /** Writes the backup to [out] and closes it. Only [password] opens it again, when there is one. */
    fun write(out: OutputStream, priceHistory: Boolean, password: CharArray? = null): BackupResult = try {
        val written = ArrayList<BackupFile>()
        val leftOut = ArrayList<String>()
        ZipOutputStream((if (password == null) out else BackupLock.lock(out, password)).buffered()).use { zip ->
            for (path in list(priceHistory)) {
                val file = File(root, path)
                if (file.length() > WHOLE_BYTES) {
                    written += large(file, path, zip) ?: return BackupResult.Refused("${file.name} changed while it was read. Nothing is lost; make the backup again.")
                    continue
                }
                // Gone since the list was made: the app replaced or removed it, which is not an error.
                val bytes = whole(file) ?: if (file.exists()) return BackupResult.Refused("${file.name} kept changing while it was read. Make the backup again.") else continue
                if (KEY.containsMatchIn(String(bytes, Charsets.ISO_8859_1))) { leftOut += path; continue }
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
                written += BackupFile(path, bytes.size.toLong(), Hashing.sha256(bytes))
            }
            // Such a file could not be restored, so nobody should rely on it.
            if (written.none { it.path.startsWith("$DATA/") }) return BackupResult.Refused(if (priceHistory) "There is nothing to save yet." else "There is nothing to save yet except price history.")
            val manifest = BackupManifest(FORMAT, APP, versionCode, versionName, nowMs(), priceHistory, written)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(json.encodeToString(BackupManifest.serializer(), manifest).toByteArray())
            zip.closeEntry()
            BackupResult.Done(manifest, leftOut)
        }
    } catch (e: IOException) {
        BackupResult.Refused("The backup could not be written: ${e.message ?: e.javaClass.simpleName}")
    }

    /** Reads a small file that the running app may replace or extend at this moment. */
    private fun whole(file: File): ByteArray? {
        repeat(TRIES) {
            val before = file.length() to file.lastModified()
            // A store that copies over a file removes it for a moment, so a missing file is looked for again.
            val bytes = try { file.readBytes() } catch (_: FileNotFoundException) { null }
            if (bytes != null && before == file.length() to file.lastModified() && bytes.size.toLong() == before.first) return bytes
            Thread.sleep(PAUSE_MS)
        }
        return null
    }

    private fun large(file: File, path: String, zip: ZipOutputStream): BackupFile? {
        val before = file.length() to file.lastModified()
        zip.putNextEntry(ZipEntry(path))
        val (size, hash) = file.inputStream().use { copy(it, zip, Long.MAX_VALUE) }
        zip.closeEntry()
        return if (before == file.length() to file.lastModified() && size == before.first) BackupFile(path, size, hash) else null
    }

    /** Reads a backup to its end and compares every byte with the list in it. Nothing is stored. */
    fun check(input: InputStream, password: CharArray? = null): BackupResult = read(input, null, password)

    /** Checks a backup and unpacks it next to the data of the app, which stays as it is. */
    fun prepare(input: InputStream, password: CharArray? = null): BackupResult {
        cancel()
        val result = read(input, fresh, password)
        if (result !is BackupResult.Done) cancel()
        return result
    }

    private fun read(input: InputStream, into: File?, password: CharArray?): BackupResult = input.buffered().use { file ->
        try {
            if (!BackupLock.isLocked(file)) read(file, into)
            else if (password == null) BackupResult.Locked(wrong = false)
            else read(BackupLock.open(file, password), into)
        } catch (_: BackupLock.WrongPassword) {
            BackupResult.Locked(wrong = true)
        } catch (_: IOException) {
            DAMAGED
        }
    }

    private fun read(input: InputStream, into: File?): BackupResult {
        val found = LinkedHashMap<String, BackupFile>()
        var manifest: BackupManifest? = null
        // With a target the storage of the phone sets the limit, so a made-up file cannot fill it.
        var left = if (into == null) MAX_BYTES else minOf(MAX_BYTES, freeBytes() - KEEP_FREE_BYTES)
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (manifest != null || found.size >= MAX_FILES) return NOT_OURS
                    if (name == MANIFEST) {
                        val text = ByteArrayOutputStream().also { copy(zip, it, MAX_MANIFEST_BYTES) }.toString("UTF-8")
                        manifest = json.decodeFromString(BackupManifest.serializer(), text)
                        continue
                    }
                    if (BoundedZipExtractor.safeRelativePath(name) == null || !belongs(name) || name in found) return NOT_OURS
                    val target = into?.let { File(it, name) }
                    target?.parentFile?.mkdirs()
                    val (size, hash) = if (target == null) copy(zip, null, left) else FileOutputStream(target).use { out -> copy(zip, out, left).also { out.fd.sync() } }
                    left -= size
                    found[name] = BackupFile(name, size, hash)
                }
                // The archive ends before its file does, and only the last piece of a locked file proves that nothing is missing.
                copy(input, null, MAX_BYTES)
            }
        } catch (_: TooLarge) {
            return BackupResult.Refused(if (into == null) "The file is larger than a backup can be." else "This phone has not enough free storage for the backup.")
        } catch (e: BackupLock.WrongPassword) {
            throw e
        } catch (_: IOException) {
            return DAMAGED
        } catch (_: IllegalArgumentException) {
            return NOT_OURS
        }
        val m = manifest ?: return if (found.isEmpty()) NOT_OURS else BackupResult.Refused("The end of the file is missing. It was cut off when it was written or copied.")
        return when {
            m.app != APP -> NOT_OURS
            m.format > FORMAT -> BackupResult.Refused("The backup is from a newer FOT (${m.versionName}). Update the app first.")
            m.files.size != found.size || m.files.associateBy { it.path } != found -> BackupResult.Refused("The content of the file is not what was written. It is damaged or was changed.")
            m.files.none { it.path.startsWith("$DATA/") } -> BackupResult.Refused("The backup is empty.")
            else -> BackupResult.Done(m)
        }
    }

    /** The owner agreed: the next start of the app takes the prepared data. */
    fun agree(): Boolean = File(fresh, DATA).isDirectory && mark(TAKE)

    /** Forgets a prepared backup. The data before the last restore stays. */
    fun cancel() { agreed.delete(); fresh.deleteRecursively() }

    /** Bytes of the data from before the last restore, or null when there is none. */
    fun earlierBytes(): Long? = earlier.takeIf { File(it, DATA).isDirectory }?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() }

    fun deleteEarlier() { earlier.deleteRecursively() }

    /** The next start of the app takes the data from before the last restore, and keeps the present data in its place. */
    fun goBack(): Boolean {
        cancel()
        return File(earlier, DATA).isDirectory && mark(BACK)
    }

    private fun mark(what: String): Boolean = try {
        FileOutputStream(agreed).use { it.write(what.toByteArray()); it.fd.sync() }
        true
    } catch (_: IOException) {
        agreed.delete()
        false
    }

    /**
     * Exchanges the folders after the owner agreed. Call it when the app starts, before anything opens a stored
     * file. Every step is one rename and can follow an earlier try that ended at any point.
     */
    fun finish(): RestoreOutcome {
        if (!agreed.exists()) {
            begun.delete()
            fresh.deleteRecursively()
            return RestoreOutcome.NONE
        }
        val back = agreed.readText() == BACK
        if (!begun.exists()) {
            if (back) {
                if (!fresh.exists() && !earlier.renameTo(fresh)) return ended(RestoreOutcome.FAILED)
            } else {
                if (!File(fresh, DATA).isDirectory) return ended(RestoreOutcome.FAILED)
                // An invalid incoming history must leave the working and rollback copies intact.
                // Repeat this idempotent check at exchange for interrupted older installs.
                if (!joinExposure(File(root, DATA), File(fresh, DATA))) return ended(RestoreOutcome.FAILED)
                if (earlier.exists() && !earlier.deleteRecursively()) return ended(RestoreOutcome.FAILED)
            }
            if (!begun.createNewFile()) return ended(RestoreOutcome.FAILED)
        }
        earlier.mkdirs()
        // The preferences come second and are not worth losing the rest for.
        val done = exchange(DATA).also { if (it) exchange(PREFERENCES) }
        if (!done && back) {
            earlier.deleteRecursively()
            fresh.renameTo(earlier)
        }
        return ended(if (done) RestoreOutcome.RESTORED else RestoreOutcome.FAILED)
    }

    private fun ended(outcome: RestoreOutcome): RestoreOutcome {
        agreed.delete()
        begun.delete()
        fresh.deleteRecursively()
        return outcome
    }

    private fun joinExposure(now: File, next: File): Boolean {
        val folder = "p2.2/qx-missions"
        return com.fot.core.p23.qx.mission.MissionExposure.preserve(File(now, folder), File(next, folder))
    }

    private fun exchange(top: String): Boolean {
        val next = File(fresh, top)
        val now = File(root, top)
        val before = File(earlier, top)
        if (next.exists()) {
            if (top == DATA && now.exists() && !before.exists()) {
                // A rollback must not turn a consumed reserve into a new selection opportunity.
                if (!joinExposure(now, next)) return false
            }
            if (now.exists() && !before.exists() && !now.renameTo(before)) return false
            if (!next.renameTo(now)) {
                before.renameTo(now)
                return false
            }
        }
        // What the backup does not bring stays: price history that it was made without, and the SDK that is only downloaded.
        KEPT.filter { it.startsWith("$top/") }.forEach { path ->
            val old = File(earlier, path)
            val new = File(root, path)
            if (old.exists() && !new.exists()) { new.parentFile?.mkdirs(); old.renameTo(new) }
        }
        return true
    }

    private class TooLarge : IOException()

    companion object {
        const val FORMAT = 1
        const val APP = "com.fot.app"
        const val MANIFEST = "fot-backup.json"
        private const val DATA = "fot"
        private const val PREFERENCES = "datastore"
        /** Bars of the datasets, and bid and ask of imported ticks. */
        private val PRICES = listOf("fot/datasets/", "fot/quotes/")
        private fun isPrice(path: String) = PRICES.any { path.startsWith(it) }
        private const val WORK = "fot-restore"
        private const val TAKE = "take"
        private const val BACK = "back"
        private val ROOTS = listOf(DATA, PREFERENCES)
        private val KEPT = listOf("fot/datasets", "fot/quotes", "fot/p2.2/jforex")
        /** Downloads that can be made again, and folders that are in use only while something runs. */
        private val NOT_SAVED = listOf("fot/p2.2/jforex/", "fot/archive-download/", "fot/researcher-download/", "fot/dataset-import/")
        /** The usual forms of a key of an AI provider. */
        private val KEY = Regex("\\b(sk-[A-Za-z0-9_-]{16,}|AIza[A-Za-z0-9_-]{35})")
        private const val TRIES = 5
        private const val PAUSE_MS = 50L
        private const val WHOLE_BYTES = 16L * 1024 * 1024
        private const val MAX_FILES = 100_000
        private const val MAX_BYTES = 8L * 1024 * 1024 * 1024
        private const val MAX_MANIFEST_BYTES = 64L * 1024 * 1024
        private const val KEEP_FREE_BYTES = 200L * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val NOT_OURS = BackupResult.Refused("This is no backup of FOT.")
        private val DAMAGED = BackupResult.Refused("The file is damaged or could not be read to its end.")

        /** Whether a path is part of a backup, both when it is written and when it is read. */
        internal fun belongs(path: String): Boolean =
            ROOTS.any { path.startsWith("$it/") } && NOT_SAVED.none { path.startsWith(it) } &&
                path.split('/').none { it in setOf(".run.lock", ".create.lock") || it.startsWith(".staging") || it.endsWith(".tmp") || ".tmp-" in it || it.endsWith(".part") }

        /** Copies to [out], or only counts, and stops above [limit] bytes. */
        private fun copy(input: InputStream, out: OutputStream?, limit: Long): Pair<Long, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            var size = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                size += n
                if (size > limit) throw TooLarge()
                digest.update(buffer, 0, n)
                out?.write(buffer, 0, n)
            }
            return size to Hashing.hex(digest.digest())
        }
    }
}
