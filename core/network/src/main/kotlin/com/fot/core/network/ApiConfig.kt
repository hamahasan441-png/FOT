package com.fot.core.network

/**
 * Phase 2 network policy and timeouts. The only configured base URL is an RFC 2606 `.invalid`
 * placeholder: no backend endpoint exists until D13-08 is approved, so the app makes no calls.
 */
object ApiConfig {
    /** Placeholder only. `.invalid` is reserved and can never resolve. Do not replace without an approved D13-08 decision. */
    const val PLACEHOLDER_BASE_URL = "https://backend.not-configured.invalid/"

    const val CONTRACT_VERSION = "v1"
    const val CONNECT_TIMEOUT_SECONDS = 10L
    const val READ_TIMEOUT_SECONDS = 15L
    const val WRITE_TIMEOUT_SECONDS = 15L
    const val CALL_TIMEOUT_SECONDS = 30L

    /** Maximum attempts for safe/idempotent GET requests (first try + one retry). */
    const val MAX_SAFE_GET_ATTEMPTS = 2
    const val SAFE_RETRY_BASE_DELAY_MS = 250L

    val SAFE_METHODS: Set<String> = setOf("GET", "HEAD")

    fun isPlaceholder(baseUrl: String): Boolean = baseUrl == PLACEHOLDER_BASE_URL
}
