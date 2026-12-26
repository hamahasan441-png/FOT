package com.fot.core.common

/**
 * Privacy-aware redaction for logs and diagnostics.
 * Any value that looks like a credential is replaced before it leaves the logging boundary.
 */
object LogRedactor {
    private val bearer = Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+")
    private val assignment = Regex("(?i)\\b(api[_-]?key|access[_-]?token|refresh[_-]?token|token|secret|password|authorization)\\b\\s*[:=]\\s*(\"[^\"]*\"|'[^']*'|[^\\s,;]+)")
    private val jwt = Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b")
    private val pem = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----")
    private val skToken = Regex("\\bsk-[A-Za-z0-9_-]{8,}\\b")
    private val googleKey = Regex("\\bAIza[A-Za-z0-9_-]{35}")
    private val email = Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")

    fun redact(input: String): String {
        var out = pem.replace(input, "[REDACTED_PRIVATE_KEY]")
        out = bearer.replace(out, "Bearer [REDACTED]")
        out = assignment.replace(out) { m -> "${m.groupValues[1]}=[REDACTED]" }
        out = jwt.replace(out, "[REDACTED_JWT]")
        out = skToken.replace(out, "[REDACTED_KEY]")
        out = googleKey.replace(out, "[REDACTED_KEY]")
        out = email.replace(out, "[REDACTED_EMAIL]")
        return out
    }
}

/** Wrapper that never prints its value. Use for in-memory secrets only; never serialise. */
class Secret<out T>(private val value: T) {
    fun reveal(): T = value
    override fun toString(): String = "Secret([REDACTED])"
    override fun equals(other: Any?): Boolean = other is Secret<*> && other.value == value
    override fun hashCode(): Int = value?.hashCode() ?: 0
}
