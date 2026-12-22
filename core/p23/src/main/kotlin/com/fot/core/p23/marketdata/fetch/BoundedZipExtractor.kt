package com.fot.core.p23.marketdata.fetch

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Hard limits for one archive extraction (Phase 04 bounded ZIP extraction). */
data class ZipLimits(
    val maxEntries: Int = 1_000,
    val maxEntryBytes: Long = 256L * 1024 * 1024,
    val maxTotalBytes: Long = 2L * 1024 * 1024 * 1024,
    val maxCompressionRatio: Int = 200,
)

sealed interface ZipExtractionOutcome {
    /** [files] are extracted file paths relative to the destination, using `/` separators. */
    data class Extracted(val files: List<String>, val bytes: Long) : ZipExtractionOutcome
    /** Nothing extracted by this call is kept; [code] and [message] say why. */
    data class Rejected(val code: String, val message: String) : ZipExtractionOutcome
}

/**
 * Bounded ZIP extraction for owner-supplied archives (Phase 04).
 *
 * Refuses absolute paths, drive letters, backslashes, NUL bytes, `.` / `..` segments and any entry
 * whose canonical target leaves the destination folder (including through an existing symlink).
 * Enforces entry count, per-entry size, total uncompressed size and compression-ratio limits while
 * streaming, so a zip bomb stops before it fills the disk. Directory entries are skipped, never
 * created as links; every extracted file is a plain regular file. On any rejection all files
 * written by this call are deleted.
 */
object BoundedZipExtractor {
    fun extract(zipFile: File, destinationDir: File, limits: ZipLimits = ZipLimits()): ZipExtractionOutcome =
        zipFile.inputStream().use { extract(it, destinationDir, limits) }

    fun extract(zip: InputStream, destinationDir: File, limits: ZipLimits = ZipLimits()): ZipExtractionOutcome {
        if (limits.maxEntries < 1 || limits.maxEntryBytes < 1L || limits.maxTotalBytes < 1L || limits.maxCompressionRatio < 1) {
            return ZipExtractionOutcome.Rejected("INVALID_LIMITS", "ZIP limits must be positive.")
        }
        val root: File = try {
            if (!destinationDir.exists() && !destinationDir.mkdirs()) {
                return ZipExtractionOutcome.Rejected("STORAGE_ERROR", "Could not create the extraction folder.")
            }
            destinationDir.canonicalFile
        } catch (_: Exception) {
            return ZipExtractionOutcome.Rejected("STORAGE_ERROR", "Could not resolve the extraction folder.")
        }
        val written = ArrayList<File>()
        val relativeNames = ArrayList<String>()
        var totalBytes = 0L
        var entryCount = 0
        fun reject(code: String, message: String): ZipExtractionOutcome {
            written.forEach { runCatching { it.delete() } }
            return ZipExtractionOutcome.Rejected(code, message)
        }
        try {
            // Reject non-ZIP input explicitly: ZipInputStream returns no entries for arbitrary bytes
            // without throwing, which would look like an empty archive.
            val pushback = java.io.PushbackInputStream(zip, 4)
            val magic = ByteArray(4)
            var magicCount = 0
            while (magicCount < 4) {
                val read = pushback.read(magic, magicCount, 4 - magicCount)
                if (read < 0) break
                magicCount += read
            }
            if (magicCount < 2 || magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
                return ZipExtractionOutcome.Rejected("ZIP_INVALID", "Archive is not a readable ZIP file.")
            }
            pushback.unread(magic, 0, magicCount)
            ZipInputStream(pushback).use { stream ->
                while (true) {
                    val entry: ZipEntry = stream.nextEntry ?: break
                    entryCount++
                    if (entryCount > limits.maxEntries) return reject("TOO_MANY_ENTRIES", "Archive has more than ${limits.maxEntries} entries.")
                    val raw = entry.name
                    val directory = entry.isDirectory || raw.endsWith("/")
                    val normalized = if (directory) raw.trimEnd('/') else raw
                    val relative = safeRelativePath(normalized)
                        ?: return reject("PATH_TRAVERSAL", "Archive entry name is not a safe relative path: '${raw.take(80)}'.")
                    if (directory) continue
                    if (entry.size > limits.maxEntryBytes) {
                        return reject("ENTRY_TOO_LARGE", "Archive entry '$relative' declares ${entry.size} bytes; limit is ${limits.maxEntryBytes} bytes.")
                    }
                    val compressed = entry.compressedSize
                    if (entry.size > 0L && compressed > 0L && entry.size / compressed > limits.maxCompressionRatio.toLong()) {
                        return reject("COMPRESSION_RATIO", "Archive entry '$relative' exceeds the compression ratio limit.")
                    }
                    val target = File(root, relative)
                    val canonical = try {
                        target.canonicalFile
                    } catch (_: Exception) {
                        return reject("PATH_TRAVERSAL", "Archive entry '$relative' resolves outside the extraction folder.")
                    }
                    val rootPrefix = root.path + File.separator
                    if (!canonical.path.startsWith(rootPrefix)) {
                        return reject("PATH_TRAVERSAL", "Archive entry '$relative' resolves outside the extraction folder.")
                    }
                    if (canonical.isDirectory) return reject("PATH_CONFLICT", "Archive entry '$relative' conflicts with an existing folder.")
                    val parent = canonical.parentFile
                    if (parent != null && !parent.exists() && !parent.mkdirs()) return reject("STORAGE_ERROR", "Could not create a folder for '$relative'.")
                    // Check again after creating parents: a symlink introduced in the destination must not redirect the write.
                    if (!canonical.canonicalFile.path.startsWith(rootPrefix)) {
                        return reject("PATH_TRAVERSAL", "Archive entry '$relative' resolves outside the extraction folder.")
                    }
                    var entryBytes = 0L
                    // Register the target before writing so a rejection mid-entry deletes the partial file.
                    written.add(canonical)
                    relativeNames.add(relative)
                    FileOutputStream(canonical, false).use { out ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            entryBytes += read
                            if (entryBytes > limits.maxEntryBytes) {
                                return reject("ENTRY_TOO_LARGE", "Archive entry '$relative' exceeds ${limits.maxEntryBytes} bytes.")
                            }
                            if (totalBytes + entryBytes > limits.maxTotalBytes) {
                                return reject("TOTAL_TOO_LARGE", "Archive exceeds the ${limits.maxTotalBytes}-byte uncompressed limit.")
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    totalBytes += entryBytes
                    stream.closeEntry()
                }
            }
        } catch (_: ZipException) {
            return reject("ZIP_INVALID", "Archive is not a readable ZIP file.")
        } catch (_: Exception) {
            return reject("ZIP_READ_ERROR", "Archive could not be read.")
        }
        return ZipExtractionOutcome.Extracted(relativeNames.toList(), totalBytes)
    }

    /** Returns a `/`-separated relative path, or null for absolute, drive, backslash, NUL or dot-segment names. */
    internal fun safeRelativePath(name: String): String? {
        if (name.isEmpty() || name.length > 512) return null
        if (name.indexOf('\u0000') >= 0) return null
        if (name.startsWith("/") || name.contains('\\')) return null
        if (name.length >= 2 && name[1] == ':') return null
        val segments = name.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return name
    }
}
