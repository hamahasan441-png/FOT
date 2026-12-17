package com.fot.services.gateway

import com.fot.core.p23.common.Hashing
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class GatewaySecurityConfig(
    val maxConcurrency: Int = 16,
    val queueCapacity: Int = 64,
    val requestsPerMinute: Int = 240,
    val burst: Int = 60,
    val requestTimeoutMs: Long = 15_000L,
    val allowUnauthenticatedLoopback: Boolean = false,
    val allowedOrigins: Set<String> = emptySet(),
    val allowedHosts: Set<String> = emptySet(),
) {
    init {
        require(maxConcurrency > 0) { "maxConcurrency must be positive" }
        require(queueCapacity > 0) { "queueCapacity must be positive" }
        require(requestsPerMinute > 0) { "requestsPerMinute must be positive" }
        require(burst > 0) { "burst must be positive" }
        require(requestTimeoutMs >= 100L) { "requestTimeoutMs must be at least 100 ms" }
    }
}

class GatewaySecurityException(message: String) : IllegalStateException(message)

/** Outbound URL validation for the gateway's OpenRouter client (SSRF fail-closed guard). */
object GatewaySsrfGuard {
    private val blockedHosts = setOf(
        "metadata.google.internal",
        "metadata",
        "instance-data",
        "169.254.169.254",
        "0.0.0.0",
    )

    fun validateBaseUrl(rawUrl: String, allowLoopbackHttp: Boolean = true, allowedHosts: Set<String> = emptySet()): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "Gateway upstream base URL is empty."
        val parsed = trimmed.toHttpUrlOrNull() ?: return "Gateway upstream base URL is not a valid HTTP(S) URL."
        if (!parsed.username.isEmpty() || !parsed.password.isEmpty()) return "Gateway upstream URL must not contain credentials."
        val host = parsed.host.lowercase()
        if (allowedHosts.isNotEmpty() && allowedHosts.none { it.trim().lowercase() == host }) {
            return "Gateway upstream host '$host' is not in the configured host allow-list."
        }
        val loopback = isLoopbackHost(host)
        if (parsed.scheme != "https") {
            if (!(allowLoopbackHttp && loopback && parsed.scheme == "http")) {
                return "Gateway upstream URL must use HTTPS (plain HTTP is allowed only for loopback tests)."
            }
        }
        if (host in blockedHosts) return "Gateway upstream host is blocked by SSRF policy."
        if (loopback && !allowLoopbackHttp) return "Loopback upstream host is blocked by SSRF policy."
        val literal = parseIpLiteral(host)
        if (literal != null) {
            if (loopback) {
                if (!allowLoopbackHttp) return "Loopback upstream address is blocked."
            } else if (!isPublicAddress(literal)) {
                return "Gateway upstream address is private, link-local or reserved (SSRF blocked)."
            }
            return null
        }
        if (loopback) return if (allowLoopbackHttp) null else "Loopback upstream host is blocked by SSRF policy."
        if (isPrivateHostname(host)) return "Gateway upstream hostname is local/private (SSRF blocked)."
        // DNS resolution check: if the host resolves to a private address, reject. Unknown hosts are
        // allowed to fail later as a normal network error; no request is sent to an internal target.
        val resolved = runCatching { InetAddress.getAllByName(host) }.getOrDefault(emptyArray())
        if (resolved.any { addr -> !loopback && !isPublicAddress(addr) }) {
            return "Gateway upstream hostname resolves to a private/link-local address (SSRF blocked)."
        }
        return null
    }

    fun validateOrThrow(rawUrl: String, allowLoopbackHttp: Boolean = true) {
        validateBaseUrl(rawUrl, allowLoopbackHttp)?.let { throw GatewaySecurityException(it) }
    }

    fun isLoopbackHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase()
        return h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1" || parseIpLiteral(h)?.isLoopbackAddress == true
    }

    private fun isPrivateHostname(host: String): Boolean =
        host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")

    private fun isPublicAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) return false
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            if (b0 == 10) return false
            if (b0 == 172 && b1 in 16..31) return false
            if (b0 == 192 && b1 == 168) return false
            if (b0 == 169 && b1 == 254) return false
            if (b0 == 100 && b1 in 64..127) return false
            if (b0 == 127 || b0 == 0) return false
        } else if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xff
            if ((b0 and 0xfe) == 0xfc) return false // unique local fc00::/7
            if (b0 == 0xfe && (bytes[1].toInt() and 0xc0) == 0x80) return false // link-local fe80::/10
        }
        return true
    }

    private fun parseIpLiteral(host: String): InetAddress? {
        val h = host.trim().trim('[', ']')
        val looksV4 = h.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))
        val looksV6 = h.contains(':')
        if (!looksV4 && !looksV6) return null
        return runCatching { InetAddress.getByName(h) }.getOrNull()
    }
}

/** Constant-memory token bucket limiter keyed by an opaque client identity (never a raw token). */
class GatewayRateLimiter(
    private val requestsPerMinute: Int,
    private val burst: Int,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private data class Bucket(var tokens: Double, var lastRefillMs: Long, var lastSeenMs: Long)
    private val buckets = ConcurrentHashMap<String, Bucket>()
    private val cleanups = AtomicLong(0L)
    private val maxBuckets = 4_096

    @Synchronized
    fun tryAcquire(key: String): Boolean {
        val now = clock()
        if (buckets.size > maxBuckets || now - cleanups.get() > 60_000L) {
            buckets.entries.removeIf { now - it.value.lastSeenMs > 600_000L }
            cleanups.set(now)
        }
        val ratePerMs = requestsPerMinute / 60_000.0
        val bucket = buckets.getOrPut(key) { Bucket(burst.toDouble(), now, now) }
        val elapsed = (now - bucket.lastRefillMs).coerceAtLeast(0L)
        bucket.tokens = (bucket.tokens + elapsed * ratePerMs).coerceAtMost(burst.toDouble())
        bucket.lastRefillMs = now
        bucket.lastSeenMs = now
        if (bucket.tokens < 1.0) return false
        bucket.tokens -= 1.0
        return true
    }
}

object SecretRedactor {
    fun redact(text: String, secrets: List<String?> = emptyList()): String {
        var out = text
        secrets.filterNotNull().filter { it.length >= 4 }.forEach { secret ->
            out = out.replace(secret, "[REDACTED]")
        }
        out = out.replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/-]+=*"), "Bearer [REDACTED]")
        out = out.replace(Regex("\\bsk-[A-Za-z0-9_-]{8,}"), "[REDACTED]")
        out = out.replace(Regex("(?i)(api[_-]?key|token|secret|password)=([^&\\s]+)"), "$1=[REDACTED]")
        return out
    }

    fun opaqueClientKey(authorization: String?, remoteAddress: String?): String {
        val source = authorization?.takeIf { it.isNotBlank() } ?: remoteAddress.orEmpty()
        return Hashing.sha256("gateway-client|$source").take(16)
    }
}

data class GatewayAccessEntry(
    val traceId: String,
    val method: String,
    val path: String,
    val status: Int,
    val outcome: String,
    val durationMs: Long,
    val clientKey: String,
    val atMs: Long,
)

/** Validates startup configuration so a remote bind can never start without authentication. */
object GatewayStartupGuard {
    fun validate(host: String, token: String?, security: GatewaySecurityConfig): Boolean {
        val bindHost = host.trim().trim('[', ']')
        val loopback = GatewaySsrfGuard.isLoopbackHost(bindHost) || runCatching { InetAddress.getByName(bindHost).isLoopbackAddress }.getOrDefault(false)
        val hasToken = !token.isNullOrBlank()
        if (!loopback && !hasToken) {
            throw GatewaySecurityException("Remote gateway bind requires FOT_GATEWAY_TOKEN; refusing to start without authentication.")
        }
        if (!hasToken && !security.allowUnauthenticatedLoopback) {
            throw GatewaySecurityException("Gateway auth token is required; set FOT_GATEWAY_TOKEN (loopback-only unauthenticated mode needs explicit opt-in).")
        }
        return loopback
    }
}

fun safeHostHeader(hostHeader: String?): String? {
    if (hostHeader.isNullOrBlank()) return null
    val parsed = runCatching { URI("http://$hostHeader").host }.getOrNull() ?: return null
    return parsed.lowercase()
}
