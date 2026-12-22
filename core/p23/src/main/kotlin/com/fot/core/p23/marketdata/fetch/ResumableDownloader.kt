package com.fot.core.p23.marketdata.fetch

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** One owner-requested dataset download. Only HTTPS targets are permitted. */
data class DownloadSpec(
    val url: String,
    val destination: File,
    val expectedSha256: String? = null,
    val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_BYTES: Long = 2L * 1024 * 1024 * 1024
    }
}

sealed interface DownloadOutcome {
    data class Success(
        val file: File,
        val bytes: Long,
        val sha256: String,
        /** Bytes already on disk when the server resumed with HTTP 206; 0 for a fresh transfer. */
        val resumedFrom: Long,
    ) : DownloadOutcome

    /** [resumable] is true when the partial file was kept for a later retry. */
    data class Failure(
        val code: String,
        val message: String,
        val resumable: Boolean = false,
        /** Wait the server asked for with `Retry-After`, when it sent one in seconds. */
        val retryAfterMs: Long? = null,
    ) : DownloadOutcome
}

/** One outbound fetch request. */
data class FetchRequest(val url: String, val headers: Map<String, String> = emptyMap())

/** Response header subset needed for resume and integrity checks. The caller closes it. */
class FetchResponse(
    val status: Int,
    val contentRange: String?,
    val etag: String?,
    val lastModified: String?,
    val body: InputStream,
    /** Bytes this response announces; null when the server does not say. */
    val contentLength: Long? = null,
    val retryAfter: String? = null,
) : Closeable {
    override fun close() {
        runCatching { body.close() }
    }
}

/** Network seam: production uses OkHttp, unit tests use an in-memory fake. */
fun interface DownloadTransport {
    fun execute(request: FetchRequest): FetchResponse
}

/**
 * Production transport. Rejects anything that is not HTTPS, follows no redirects, disables
 * automatic retries and asks for an identity body so byte offsets and SHA-256 stay exact.
 */
class OkHttpDownloadTransport(client: OkHttpClient? = null) : DownloadTransport {
    private val http: OkHttpClient = (client ?: OkHttpClient()).newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override fun execute(request: FetchRequest): FetchResponse {
        val url = request.url.toHttpUrlOrNull()
        require(url != null && url.isHttps) { "Only HTTPS download targets are permitted." }
        require(url.username.isEmpty() && url.password.isEmpty()) { "Download URL must not contain credentials." }
        val builder = Request.Builder().url(url).get()
            .header("Accept-Encoding", "identity")
            .header("Cache-Control", "no-store")
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        val response = http.newCall(builder.build()).execute()
        // InputStream.nullInputStream() needs Android 13; an empty array works on every version.
        val body = response.body?.byteStream() ?: ByteArrayInputStream(ByteArray(0))
        return FetchResponse(
            response.code, response.header("Content-Range"), response.header("ETag"), response.header("Last-Modified"), body,
            contentLength = response.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it >= 0L }, retryAfter = response.header("Retry-After"),
        )
    }
}

/**
 * Resumable, checksum-verified HTTPS download (Phase 04).
 *
 * - Writes to `<destination>.part` and only moves the completed, verified file into place.
 * - Keeps `<destination>.part.state.json` with the URL and the strong validator so an interrupted
 *   transfer resumes with `Range` + `If-Range`. A server that ignores the range (HTTP 200) restarts
 *   cleanly; HTTP 416 discards the partial file and retries once from zero.
 * - Resumes only when a changed remote file would be noticed: with a validator from the server or an
 *   expected SHA-256. Otherwise the transfer starts again, so two file versions are never joined.
 * - Accepts a file only when it has every byte the server announced.
 * - Bounds the total size (`maxBytes`) and checks SHA-256 before the file is accepted.
 * - Cancellation keeps the partial file so the next call can resume.
 * - Never follows redirects and never logs or stores URL credentials.
 */
class ResumableDownloader(private val transport: DownloadTransport) {
    fun download(spec: DownloadSpec, cancelled: () -> Boolean = { false }): DownloadOutcome {
        val parsed = spec.url.toHttpUrlOrNull()
            ?: return DownloadOutcome.Failure(INVALID_URL, "Download URL is not a valid HTTPS address.")
        if (!parsed.isHttps) return DownloadOutcome.Failure(INSECURE_URL, "Only HTTPS download targets are permitted.")
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return DownloadOutcome.Failure(INVALID_URL, "Download URL must not contain credentials.")
        }
        if (parsed.host.isBlank()) return DownloadOutcome.Failure(INVALID_URL, "Download URL has no host.")
        if (spec.maxBytes < 1L) return DownloadOutcome.Failure(INVALID_LIMITS, "Byte limit must be positive.")
        val expected = spec.expectedSha256?.trim()?.lowercase()
        if (expected != null && !SHA256_PATTERN.matches(expected)) {
            return DownloadOutcome.Failure(INVALID_CHECKSUM, "Expected SHA-256 must be 64 hexadecimal characters.")
        }
        val url = parsed.newBuilder().fragment(null).build().toString()
        val destination = spec.destination
        if (destination.isDirectory) return DownloadOutcome.Failure(STORAGE_ERROR, "Destination is a folder.")
        val parent = destination.parentFile ?: File(".")
        if (!parent.exists() && !parent.mkdirs()) return DownloadOutcome.Failure(STORAGE_ERROR, "Could not create the destination folder.")
        val part = File(parent, destination.name + PART_SUFFIX)
        val stateFile = File(parent, destination.name + STATE_SUFFIX)

        var existing = 0L
        var ifRange: String? = null
        if (part.isFile && part.length() > 0L) {
            val state = readState(stateFile, url)
            if (state == null || (state.ifRange == null && expected == null)) {
                // Without matching state, or without any way to notice a changed file, the partial cannot be trusted.
                part.delete()
                stateFile.delete()
            } else {
                existing = part.length()
                ifRange = state.ifRange
                if (existing > spec.maxBytes) {
                    cleanup(part, stateFile)
                    return DownloadOutcome.Failure(TOO_LARGE, "Partial file already exceeds the ${spec.maxBytes}-byte limit.")
                }
            }
        } else {
            part.delete()
            stateFile.delete()
        }

        var resumedFrom = 0L
        var retriedFresh = false
        while (true) {
            val headers = if (existing > 0L) buildMap {
                put("Range", "bytes=$existing-")
                ifRange?.let { put("If-Range", it) }
            } else emptyMap()
            val response = try {
                transport.execute(FetchRequest(url, headers))
            } catch (e: Exception) {
                return DownloadOutcome.Failure(NETWORK_ERROR, "Network request failed: ${e.javaClass.simpleName}.", resumable = existing > 0L)
            }
            try {
                val status = response.status
                if (status == 416 && existing > 0L && !retriedFresh) {
                    cleanup(part, stateFile)
                    existing = 0L
                    ifRange = null
                    retriedFresh = true
                    continue
                }
                val append: Boolean
                val announced: Long?
                if (status == 206) {
                    val range = parseContentRange(response.contentRange)
                    if (existing <= 0L || range == null || range.start != existing) {
                        cleanup(part, stateFile)
                        return DownloadOutcome.Failure(RANGE_MISMATCH, "Server answered a different byte range than requested; partial file discarded.")
                    }
                    if (range.total != null && range.total > spec.maxBytes) {
                        cleanup(part, stateFile)
                        return DownloadOutcome.Failure(TOO_LARGE, "Remote file is ${range.total} bytes; limit is ${spec.maxBytes} bytes.")
                    }
                    append = true
                    announced = range.total
                    resumedFrom = existing
                } else if (status == 200) {
                    append = false
                    announced = response.contentLength
                    if (announced != null && announced > spec.maxBytes) {
                        cleanup(part, stateFile)
                        return DownloadOutcome.Failure(TOO_LARGE, "Remote file is $announced bytes; limit is ${spec.maxBytes} bytes.")
                    }
                    // Remove the old bytes before the new validator is saved. A crash in between must not
                    // leave bytes of the old file next to the validator of the new one.
                    if (part.exists() && !part.delete()) return DownloadOutcome.Failure(STORAGE_ERROR, "Could not discard the outdated partial file.")
                    existing = 0L
                } else {
                    val wait = response.retryAfter?.trim()?.toLongOrNull()?.takeIf { it in 0..86_400L }?.times(1_000L)
                    return DownloadOutcome.Failure("HTTP_$status", "Server answered HTTP $status; redirects are not followed.", resumable = existing > 0L, retryAfterMs = wait)
                }
                val validator = strongEtag(response.etag) ?: response.lastModified?.takeIf { it.isNotBlank() }
                if (!writeState(stateFile, ResumeState(url, validator))) {
                    return DownloadOutcome.Failure(STORAGE_ERROR, "Could not save resume state.", resumable = false)
                }
                val digest = MessageDigest.getInstance("SHA-256")
                if (append && !feedFile(part, digest)) {
                    return DownloadOutcome.Failure(STORAGE_ERROR, "Could not read the partial file for resume.", resumable = false)
                }
                val started = if (append) existing else 0L
                var written = 0L
                var stopRequested = false
                var tooLarge = false
                var interrupted: IOException? = null
                try {
                    FileOutputStream(part, append).use { out ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            if (cancelled()) {
                                stopRequested = true
                                break
                            }
                            val read = response.body.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            if (started + written + read > spec.maxBytes) {
                                tooLarge = true
                                break
                            }
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            written += read
                        }
                        out.flush()
                    }
                } catch (e: IOException) {
                    interrupted = e
                }
                if (tooLarge) {
                    cleanup(part, stateFile)
                    return DownloadOutcome.Failure(TOO_LARGE, "Download exceeds the ${spec.maxBytes}-byte limit; partial file discarded.")
                }
                if (stopRequested) {
                    return DownloadOutcome.Failure(CANCELLED, "Download cancelled; partial file kept for resume.", resumable = true)
                }
                if (interrupted != null) {
                    return DownloadOutcome.Failure(INTERRUPTED, "Download interrupted: ${interrupted.javaClass.simpleName}; partial file kept for resume.", resumable = true)
                }
                val total = started + written
                if (announced != null && total < announced) {
                    return DownloadOutcome.Failure(INTERRUPTED, "Download ended after $total of $announced bytes; partial file kept for resume.", resumable = true)
                }
                if (announced != null && total > announced) {
                    cleanup(part, stateFile)
                    return DownloadOutcome.Failure(LENGTH_MISMATCH, "Server sent $total bytes but announced $announced; partial file discarded.")
                }
                val sha256 = hex(digest.digest())
                if (expected != null && expected != sha256) {
                    cleanup(part, stateFile)
                    return DownloadOutcome.Failure(CHECKSUM_MISMATCH, "SHA-256 mismatch: expected ${expected.take(16)}..., got ${sha256.take(16)}...", resumable = false)
                }
                if (!replace(part, destination)) {
                    return DownloadOutcome.Failure(STORAGE_ERROR, "Could not move the completed file into place.", resumable = true)
                }
                stateFile.delete()
                return DownloadOutcome.Success(destination, total, sha256, resumedFrom)
            } catch (e: IOException) {
                return DownloadOutcome.Failure(STORAGE_ERROR, "Local storage error: ${e.javaClass.simpleName}.", resumable = existing > 0L)
            } finally {
                response.close()
            }
        }
    }

    private data class ByteRange(val start: Long, val end: Long, val total: Long?)

    private fun parseContentRange(header: String?): ByteRange? {
        val match = header?.trim()?.let { CONTENT_RANGE_PATTERN.matchEntire(it) } ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
        if (end < start) return null
        if (total != null && end >= total) return null
        return ByteRange(start, end, total)
    }

    /** Only a strong ETag can be used with If-Range; weak validators are ignored. */
    private fun strongEtag(etag: String?): String? =
        etag?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("W/", ignoreCase = true) }

    private fun feedFile(file: File, digest: MessageDigest): Boolean = try {
        FileInputStream(file).use { stream ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        true
    } catch (_: IOException) {
        false
    }

    private fun cleanup(part: File, stateFile: File) {
        runCatching { part.delete() }
        runCatching { stateFile.delete() }
    }

    @Serializable
    private data class ResumeState(val url: String, val ifRange: String? = null)

    private fun readState(file: File, url: String): ResumeState? {
        if (!file.isFile || file.length() > 4096L) return null
        return try {
            val state = json.decodeFromString(ResumeState.serializer(), file.readText(Charsets.UTF_8))
            state.takeIf { it.url == url }
        } catch (_: Exception) {
            null
        }
    }

    private fun writeState(file: File, state: ResumeState): Boolean = try {
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.encodeToString(ResumeState.serializer(), state), Charsets.UTF_8)
        replace(temp, file)
    } catch (_: Exception) {
        false
    }

    private fun replace(source: File, target: File): Boolean {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return true
        } catch (_: AtomicMoveNotSupportedException) {
            // Fall through to a replace move.
        } catch (_: LinkageError) {
            // Old Android runtime without java.nio.file: use the rename fallback below.
        } catch (_: Exception) {
            // Fall through to a replace move.
        }
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return true
        } catch (_: LinkageError) {
            // Fall through to the rename fallback below.
        } catch (_: Exception) {
            // Fall through to the rename fallback below.
        }
        return source.renameTo(target)
    }

    private fun hex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0f]
        }
        return String(out)
    }

    companion object {
        const val INVALID_URL = "INVALID_URL"
        const val INSECURE_URL = "INSECURE_URL"
        const val INVALID_LIMITS = "INVALID_LIMITS"
        const val INVALID_CHECKSUM = "INVALID_CHECKSUM"
        const val NETWORK_ERROR = "NETWORK_ERROR"
        const val INTERRUPTED = "INTERRUPTED"
        const val CANCELLED = "CANCELLED"
        const val RANGE_MISMATCH = "RANGE_MISMATCH"
        const val TOO_LARGE = "TOO_LARGE"
        const val CHECKSUM_MISMATCH = "CHECKSUM_MISMATCH"
        const val LENGTH_MISMATCH = "LENGTH_MISMATCH"
        const val STORAGE_ERROR = "STORAGE_ERROR"
        const val PART_SUFFIX = ".part"
        const val STATE_SUFFIX = ".part.state.json"
        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
        private val CONTENT_RANGE_PATTERN = Regex("^bytes (\\d+)-(\\d+)/(\\d+|\\*)$")
        private val json = Json { ignoreUnknownKeys = true }
    }
}
