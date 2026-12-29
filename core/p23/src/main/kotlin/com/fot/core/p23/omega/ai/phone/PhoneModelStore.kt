package com.fot.core.p23.omega.ai.phone

import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.omega.ai.AiProvider
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.Serializable

/** A model file that FOT was built for. [sha256] proves that the owner has exactly this one. */
class KnownPhoneModel(val name: String, val file: String, val bytes: Long, val sha256: String, val page: String, val licence: String) {
    companion object {
        val LFM3 = KnownPhoneModel("LFM3-1.7B", "LFM3-1.7B_mixed_int4_ekv4096.litertlm", 1_441_693_696, "662dd1c3d844081ccfaaac8ee26daf477788f08aedbc7588d52465296064de64",
            "huggingface.co/litert-community/LFM3-1.7B-LiteRT", "LFM Open License v1.0 of Liquid AI")
        fun of(sha256: String): KnownPhoneModel? = listOf(LFM3).firstOrNull { it.sha256 == sha256 }
    }
}

/** The model file of this phone. */
@Serializable
data class PhoneModelFile(
    /** Name and content: another file under the same name is another model, with an exam of its own. */
    val id: String,
    val fileName: String,
    val bytes: Long,
    val sha256: String,
    val importedMs: Long,
    /** Tokens for question and answer together. */
    val context: Int,
    /** Why the graphics chip is not used, or empty. */
    val gpuProblem: String = "",
) {
    val ref: AiModelRef get() = AiModelRef(AiProvider.PHONE, id)
    val known: KnownPhoneModel? get() = KnownPhoneModel.of(sha256)
    /** The name of the known file with another content: a newer version, or damaged on the way. */
    val changed: Boolean get() = known == null && fileName == KnownPhoneModel.LFM3.file
}

sealed interface PhoneImport {
    class Done(val file: PhoneModelFile) : PhoneImport
    class Refused(val reason: String) : PhoneImport
}

/**
 * Keeps one model file that the owner imported. The file never comes from FOT or its repository. It is copied, because the
 * program that runs it needs a file of its own, and it is checked while it is copied. An import that fails leaves the
 * earlier model as it was.
 */
class PhoneModelStore(private val folder: File, private val nowMs: () -> Long, private val space: () -> Long = { folder.apply { mkdirs() }.usableSpace }) {
    private val importing = AtomicBoolean()
    private val state = P23JsonStore(File(folder, "model.json"), PhoneModelFile.serializer(), nowMs = nowMs)

    /** The model, or null when there is none or its file is not whole. */
    @Synchronized fun file(): PhoneModelFile? = (state.load() as? StoreLoadResult.Loaded)?.value?.takeIf { path(it).length() == it.bytes }

    fun path(model: PhoneModelFile): File = File(folder, model.id + END)

    /** Reads [open] to its end. [size] is what the source says, or null. [progress] gets the bytes until now. */
    fun import(name: String, size: Long?, open: () -> InputStream?, cancelled: () -> Boolean = { false }, progress: (Long) -> Unit = {}): PhoneImport {
        fun refused(reason: String) = PhoneImport.Refused(reason)
        val fileName = name.substringAfterLast('/').trim().take(120)
        if (!fileName.lowercase().endsWith(END)) return refused("Choose a file that ends with $END.")
        if (CHIP.containsMatchIn(fileName)) return refused("This file is made for the AI chip of one processor, and FOT runs a model on the graphics chip. Take the file ${KnownPhoneModel.LFM3.file}.")
        val context = CONTEXT.find(fileName)?.groupValues?.get(1)?.toIntOrNull() ?: LEAST
        if (context < LEAST) return refused("This file has room for $context tokens. Master AI needs $LEAST. Take the file ${KnownPhoneModel.LFM3.file}.")
        folder.mkdirs()
        val part = File(folder, PART)
        // One import at a time: the owner of the file name takes it, and the state stays readable meanwhile.
        if (!importing.compareAndSet(false, true)) return refused("Another import runs.")
        part.delete()
        try { return copy(fileName, context, part, size, open, cancelled, progress) } finally { part.delete(); importing.set(false) }
    }

    private fun copy(fileName: String, context: Int, part: File, size: Long?, open: () -> InputStream?, cancelled: () -> Boolean, progress: (Long) -> Unit): PhoneImport {
        fun refused(reason: String) = PhoneImport.Refused(reason)
        if (size != null && 2 * size + SPARE > space()) return refused("The phone has too little free space. The model takes ${gigabytes(size)} GB, and about as much again to work fast.")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val input = open() ?: return refused("The file cannot be opened.")
            input.use { from ->
                java.io.FileOutputStream(part).use { to ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        if (cancelled()) return refused("The import was stopped.")
                        val n = fill(from, buffer)
                        if (n == 0) break
                        // The first bytes name the format. A web page that was saved under this name does not have them.
                        if (bytes == 0L && (n < MAGIC.length || String(buffer, 0, MAGIC.length, Charsets.ISO_8859_1) != MAGIC)) return refused("This is not a model file of LiteRT-LM. Perhaps a page was saved instead of the file.")
                        sha.update(buffer, 0, n)
                        to.write(buffer, 0, n)
                        bytes += n
                        progress(bytes)
                    }
                    to.fd.sync()
                }
            }
            if (bytes == 0L) return refused("The file is empty.")
            if (size != null && size != bytes) return refused("The file is not whole: $bytes of $size bytes came.")
            val hash = sha.digest().joinToString("") { "%02x".format(it) }
            val known = KnownPhoneModel.of(hash)
            if (known == null && fileName == KnownPhoneModel.LFM3.file && bytes < KnownPhoneModel.LFM3.bytes * 9 / 10) return refused("The download of this file did not finish: ${gigabytes(bytes)} of ${gigabytes(KnownPhoneModel.LFM3.bytes)} GB came. Load it again.")
            val base = fileName.dropLast(END.length).replace(Regex("[^A-Za-z0-9._-]"), "-").trimStart('.', '_', '-').take(60).ifEmpty { "model" }
            val model = PhoneModelFile(if (known != null) known.file.removeSuffix(END) else "$base-${hash.take(8)}", fileName, bytes, hash, nowMs(), minOf(context, MOST))
            return if (keep(part, model)) PhoneImport.Done(model) else refused("The file cannot be stored.")
        } catch (e: IOException) {
            return refused(if (space() < SPARE) "The phone has too little free space." else "The file cannot be read to its end.")
        } catch (e: SecurityException) {
            return refused("Android did not let FOT read this file.")
        }
    }

    @Synchronized private fun keep(part: File, model: PhoneModelFile): Boolean {
        val place = path(model)
        place.delete()
        if (!part.renameTo(place)) return false
        if (!state.save(model)) { place.delete(); return false }
        folder.listFiles().orEmpty().filter { it.name.endsWith(END) && it != place }.forEach { it.delete() }
        return true
    }

    /** Deletes what an import left behind when Android ended the app in the middle of it. */
    fun clean() { if (!importing.get()) File(folder, PART).delete() }

    val bytes: Long get() = folder.listFiles().orEmpty().sumOf { it.length() }

    /** Fills [buffer] as far as the source goes, because one read may bring only a few bytes. */
    private fun fill(from: InputStream, buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size) { val more = from.read(buffer, n, buffer.size - n); if (more < 0) break; n += more }
        return n
    }

    /** Remembers why the graphics chip failed, so the next request does not try it again. Empty lets it try. */
    @Synchronized fun gpuProblem(reason: String): PhoneModelFile? = file()?.copy(gpuProblem = reason.take(300))?.also { state.save(it) }

    /** False when something of the model is still there. */
    @Synchronized fun delete(): Boolean {
        folder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        return folder.listFiles().orEmpty().isEmpty()
    }

    companion object {
        const val END = ".litertlm"
        private const val PART = "incoming.part"
        private const val MAGIC = "LITERTLM"
        private const val LEAST = 4_096
        private const val MOST = 8_192
        /** Stays free for the rest of the phone. The library also keeps the model once more, in the form of the graphics chip. */
        private const val SPARE = 500_000_000L
        private val CHIP = Regex("Qualcomm|Google_Tensor|MediaTek|_(SM|MT)[0-9]{4}", RegexOption.IGNORE_CASE)
        private val CONTEXT = Regex("ekv([0-9]{3,6})")

        fun gigabytes(bytes: Long): String = "%.1f".format(java.util.Locale.ROOT, bytes / 1e9)
    }
}
