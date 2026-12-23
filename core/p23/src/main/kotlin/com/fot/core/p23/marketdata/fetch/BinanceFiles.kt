package com.fot.core.p23.marketdata.fetch

import com.fot.core.p23.common.Hashing
import java.io.File
import java.security.MessageDigest

internal sealed interface Fetched {
    data class Ok(val sha256: String) : Fetched
    data class Bad(val code: String, val message: String) : Fetched
}

/**
 * ZIP files of the public Binance archive. Each one is checked against the SHA-256 file published next to it,
 * and a file that is already here and matches is not loaded again.
 */
internal class BinanceFiles(
    private val workDir: File,
    transport: DownloadTransport,
    private val nowMs: () -> Long,
    private val sleep: (Long) -> Unit,
    private val limiter: FeedRateLimiter = FeedRateLimiter(maxRequests = 5, windowMs = 1_000L),
    private val retry: FeedRetryPolicy = FeedRetryPolicy(maxAttempts = 4),
) {
    private val downloader = ResumableDownloader(transport)

    fun zip(name: String) = File(workDir, "$name.zip")

    /** Gets `[folder]/[name].zip`. */
    fun fetch(folder: String, name: String, cancelled: () -> Boolean): Fetched {
        val url = "$folder/$name.zip"
        val checksumFile = File(workDir, "$name.zip.CHECKSUM")
        (download(DownloadSpec("$url.CHECKSUM", checksumFile, maxBytes = MAX_CHECKSUM_BYTES), cancelled) as? DownloadOutcome.Failure)?.let { return Fetched.Bad(it.code, it.message) }
        val match = CHECKSUM_LINE.matchEntire(checksumFile.readText(Charsets.UTF_8).trim())
        if (match == null || match.groupValues[2] != "$name.zip") return Fetched.Bad(CHECKSUM_FORMAT, "The checksum file is not readable.")
        val expected = match.groupValues[1].lowercase()
        val zip = zip(name)
        if (zip.isFile && sha256(zip) == expected) return Fetched.Ok(expected)
        return when (val got = download(DownloadSpec(url, zip, expected, MAX_ARCHIVE_BYTES), cancelled)) {
            is DownloadOutcome.Failure -> Fetched.Bad(got.code, got.message)
            is DownloadOutcome.Success -> Fetched.Ok(expected)
        }
    }

    /** One transfer within the request rate, repeated with growing pauses while the failure can pass. */
    private fun download(spec: DownloadSpec, cancelled: () -> Boolean): DownloadOutcome {
        var attempt = 0
        while (true) {
            while (true) {
                if (cancelled()) return CANCELLED_OUTCOME
                when (val slot = limiter.tryAcquire(nowMs())) {
                    RateLimitDecision.Allowed -> break
                    is RateLimitDecision.Wait -> if (!pause(slot.retryAfterMs, cancelled)) return CANCELLED_OUTCOME
                }
            }
            val outcome = downloader.download(spec, cancelled)
            if (outcome !is DownloadOutcome.Failure || !canPass(outcome.code)) return outcome
            when (val next = retry.onFailure(++attempt, nowMs(), outcome.retryAfterMs)) {
                is RetryDecision.GiveUp -> return outcome
                is RetryDecision.Retry -> if (next.delayMs > MAX_PAUSE_MS) return outcome else if (!pause(next.delayMs, cancelled)) return CANCELLED_OUTCOME
            }
        }
    }

    private fun canPass(code: String): Boolean =
        code == ResumableDownloader.NETWORK_ERROR || code == ResumableDownloader.INTERRUPTED || code == "HTTP_429" || code.startsWith("HTTP_5")

    /** Sleeps in short steps; false when the owner cancelled meanwhile. */
    private fun pause(ms: Long, cancelled: () -> Boolean): Boolean {
        var left = ms
        while (left > 0L) {
            if (cancelled()) return false
            val step = minOf(left, 200L)
            sleep(step)
            left -= step
        }
        return !cancelled()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return Hashing.hex(digest.digest())
    }

    companion object {
        const val CHECKSUM_FORMAT = "CHECKSUM_FORMAT"
        private const val MAX_CHECKSUM_BYTES = 1_024L
        private const val MAX_ARCHIVE_BYTES = 64L * 1024 * 1024
        private const val MAX_PAUSE_MS = 120_000L
        private val CHECKSUM_LINE = Regex("^([0-9a-fA-F]{64})\\s+\\*?(\\S+)$")
        private val CANCELLED_OUTCOME = DownloadOutcome.Failure(ResumableDownloader.CANCELLED, "Cancelled.", resumable = true)
    }
}
