package com.fot.core.network

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotError
import com.fot.core.network.contract.ApiErrorEnvelope
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Maps HTTP responses and transport exceptions to typed [FotError] values. Raw response bodies
 * are never copied into user-facing messages; only a short, validated server error message from
 * the standard envelope is used.
 */
class ApiErrorMapper(private val json: Json = FotJson) {

    fun fromHttp(
        statusCode: Int,
        errorBody: String?,
        retryAfterSeconds: Long? = null,
        correlationIdHeader: String? = null,
    ): FotError {
        val envelope = parseEnvelope(errorBody)
        val category = when (statusCode) {
            400, 409, 422 -> ErrorCategory.VALIDATION
            401 -> ErrorCategory.UNAUTHORIZED
            403 -> ErrorCategory.BLOCKED_BY_POLICY
            404 -> ErrorCategory.NOT_FOUND
            408, 504 -> ErrorCategory.TIMEOUT
            429 -> ErrorCategory.RATE_LIMITED
            in 500..599 -> ErrorCategory.SERVER
            else -> ErrorCategory.UNKNOWN
        }
        val retryable = envelope?.retryable ?: (statusCode == 408 || statusCode == 429 || statusCode in 500..599)
        val code = envelope?.code?.takeIf { CODE_REGEX.matches(it) } ?: "HTTP_$statusCode"
        val serverMessage = envelope?.message?.takeIf { isSafeMessage(it) }
        val message = when {
            serverMessage != null -> serverMessage
            retryAfterSeconds != null -> "${genericMessage(category)} Retry after ${retryAfterSeconds.coerceIn(1, 3600)}s."
            else -> genericMessage(category)
        }
        val correlationId = envelope?.correlationId?.takeIf { CORRELATION_REGEX.matches(it) }
            ?: correlationIdHeader?.takeIf { CORRELATION_REGEX.matches(it) }
        return FotError(
            code = if (code == "HTTP_429" && category == ErrorCategory.RATE_LIMITED) "RATE_LIMITED" else code,
            message = message,
            category = category,
            retryable = retryable,
            correlationId = correlationId,
        )
    }

    fun fromThrowable(throwable: Throwable): FotError = when (throwable) {
        is CancellationException -> throw throwable
        is CleartextBlockedException -> FotError(
            code = "TLS_REQUIRED",
            message = "Secure connection required: cleartext HTTP is blocked.",
            category = ErrorCategory.TLS,
            retryable = false,
        )
        is SSLException -> FotError(
            code = "TLS_HANDSHAKE_FAILED",
            message = "Secure connection could not be verified.",
            category = ErrorCategory.TLS,
            retryable = false,
        )
        is SocketTimeoutException, is java.io.InterruptedIOException -> FotError(
            code = "TIMEOUT",
            message = "The request timed out. Check your connection and retry.",
            category = ErrorCategory.TIMEOUT,
            retryable = true,
        )
        is UnknownHostException -> FotError(
            code = "OFFLINE",
            message = "Service is unreachable. Cached data stays available.",
            category = ErrorCategory.OFFLINE,
            retryable = true,
        )
        is ConnectException -> FotError(
            code = "NETWORK_UNREACHABLE",
            message = "Could not connect. Check your connection and retry.",
            category = ErrorCategory.NETWORK,
            retryable = true,
        )
        is SerializationException -> FotError(
            code = "PARSE_ERROR",
            message = "The service returned an unreadable response.",
            category = ErrorCategory.PARSE,
            retryable = false,
        )
        is java.io.IOException -> FotError(
            code = "NETWORK_ERROR",
            message = "Network error. Check your connection and retry.",
            category = ErrorCategory.NETWORK,
            retryable = true,
        )
        else -> FotError(
            code = "UNKNOWN_ERROR",
            message = "Something went wrong. Retry or check diagnostics.",
            category = ErrorCategory.UNKNOWN,
            retryable = false,
        )
    }

    private fun parseEnvelope(body: String?): com.fot.core.network.contract.ApiErrorBody? {
        if (body.isNullOrBlank() || body.length > MAX_ENVELOPE_CHARS) return null
        return runCatching { json.decodeFromString(ApiErrorEnvelope.serializer(), body).error }.getOrNull()
    }

    private fun isSafeMessage(message: String): Boolean {
        val trimmed = message.trim()
        if (trimmed.isEmpty() || trimmed.length > 200) return false
        if (trimmed.any { it.code < 0x20 && it != '\n' && it != '\t' }) return false
        if (trimmed.contains("<") || trimmed.contains(">")) return false
        if (trimmed.contains("-----BEGIN", ignoreCase = true)) return false
        return true
    }

    private fun genericMessage(category: ErrorCategory): String = when (category) {
        ErrorCategory.VALIDATION -> "The request was not valid."
        ErrorCategory.UNAUTHORIZED -> "This installation is not authorised. Registration may be revoked."
        ErrorCategory.BLOCKED_BY_POLICY -> "The request was blocked by policy."
        ErrorCategory.NOT_FOUND -> "The requested item was not found."
        ErrorCategory.TIMEOUT -> "The request timed out. Check your connection and retry."
        ErrorCategory.RATE_LIMITED -> "Too many requests. Wait a moment before retrying."
        ErrorCategory.SERVER -> "The service is temporarily unavailable."
        else -> "The request failed."
    }

    private companion object {
        const val MAX_ENVELOPE_CHARS = 4096
        val CODE_REGEX = Regex("^[A-Z0-9_]{3,48}$")
        val CORRELATION_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")
    }
}
