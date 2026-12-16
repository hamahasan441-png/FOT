package com.fot.core.common

/** Error categories shown to the user. Never put raw secrets or response bodies in messages. */
enum class ErrorCategory(val label: String) {
    OFFLINE("Offline"),
    TIMEOUT("Timed out"),
    NETWORK("Network error"),
    TLS("Secure connection failed"),
    RATE_LIMITED("Rate limited"),
    UNAUTHORIZED("Not authorised"),
    NOT_FOUND("Not found"),
    VALIDATION("Invalid request"),
    SERVER("Service error"),
    PARSE("Unreadable response"),
    NOT_CONFIGURED("Not configured"),
    BLOCKED_BY_POLICY("Blocked by policy"),
    CANCELLED("Cancelled"),
    UNKNOWN("Unknown error"),
}

/**
 * Typed, user-safe error. [message] must not contain credentials, tokens or raw provider payloads.
 */
data class FotError(
    val code: String,
    val message: String,
    val category: ErrorCategory,
    val retryable: Boolean = false,
    val correlationId: String? = null,
) {
    val userMessage: String
        get() = buildString {
            append(message)
            correlationId?.let { append(" · ref ").append(it) }
        }

    companion object {
        fun notConfigured(detail: String): FotError = FotError(
            code = "NOT_CONFIGURED",
            message = detail,
            category = ErrorCategory.NOT_CONFIGURED,
            retryable = false,
        )

        fun offline(detail: String = "No network connection. Stored data stays available."): FotError = FotError(
            code = "OFFLINE",
            message = detail,
            category = ErrorCategory.OFFLINE,
            retryable = true,
        )

        fun policyBlocked(detail: String): FotError = FotError(
            code = "BLOCKED_BY_POLICY",
            message = detail,
            category = ErrorCategory.BLOCKED_BY_POLICY,
            retryable = false,
        )
    }
}
