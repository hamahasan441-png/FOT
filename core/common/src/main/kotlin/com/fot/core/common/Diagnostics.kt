package com.fot.core.common

/** Log levels for structured diagnostics. */
enum class FotLogLevel { DEBUG, INFO, WARN, ERROR }

/** A single structured, already-redacted diagnostic event. Never holds credentials or raw payloads. */
data class FotLogEvent(
    val timestampEpochMs: Long,
    val level: FotLogLevel,
    val tag: String,
    val message: String,
    val fields: Map<String, String> = emptyMap(),
    val correlationId: String? = null,
)

/** Destination for diagnostic events. Implementations must not forward events to an unapproved third party. */
fun interface DiagnosticsSink {
    fun record(event: FotLogEvent)
}

/** Bounded in-memory sink used for local diagnostics and tests. */
class InMemoryDiagnosticsSink(private val maxEvents: Int = 200) : DiagnosticsSink {
    private val events = ArrayDeque<FotLogEvent>()

    override fun record(event: FotLogEvent) {
        synchronized(events) {
            if (events.size >= maxEvents) events.removeFirst()
            events.addLast(event)
        }
    }

    fun events(): List<FotLogEvent> = synchronized(events) { events.toList() }

    fun clear() = synchronized(events) { events.clear() }
}

/**
 * Structured logger with mandatory redaction. Message and every field value pass through
 * [LogRedactor] before reaching the sink. Correlation IDs are opaque request references.
 */
class StructuredLogger(
    private val sink: DiagnosticsSink,
    private val clock: FotClock = SystemClock,
    private val minLevel: FotLogLevel = FotLogLevel.DEBUG,
) {
    fun log(
        level: FotLogLevel,
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
        correlationId: String? = null,
    ) {
        if (level.ordinal < minLevel.ordinal) return
        val safeFields = fields.mapValues { (key, value) -> LogRedactor.redact(value).take(240) }
        sink.record(
            FotLogEvent(
                timestampEpochMs = clock.nowEpochMs(),
                level = level,
                tag = tag,
                message = LogRedactor.redact(message).take(480),
                fields = safeFields,
                correlationId = correlationId?.let { LogRedactor.redact(it).take(64) },
            ),
        )
    }

    fun debug(tag: String, message: String, fields: Map<String, String> = emptyMap(), correlationId: String? = null) =
        log(FotLogLevel.DEBUG, tag, message, fields, correlationId)

    fun info(tag: String, message: String, fields: Map<String, String> = emptyMap(), correlationId: String? = null) =
        log(FotLogLevel.INFO, tag, message, fields, correlationId)

    fun warn(tag: String, message: String, fields: Map<String, String> = emptyMap(), correlationId: String? = null) =
        log(FotLogLevel.WARN, tag, message, fields, correlationId)

    fun error(tag: String, message: String, fields: Map<String, String> = emptyMap(), correlationId: String? = null) =
        log(FotLogLevel.ERROR, tag, message, fields, correlationId)
}

/**
 * Crash / non-fatal reporting abstraction. No third-party crash SDK is approved in Phase 2
 * (D13-16 telemetry provider UNDECIDED), so the default implementation records nothing off-device.
 */
interface CrashReporter {
    fun recordNonFatal(throwable: Throwable, context: Map<String, String> = emptyMap())
}

/** Default Phase 2 crash reporter: drops reports after redaction-safe metadata extraction. Never sends off-device. */
class LocalOnlyCrashReporter(private val sink: DiagnosticsSink, private val clock: FotClock = SystemClock) : CrashReporter {
    override fun recordNonFatal(throwable: Throwable, context: Map<String, String>) {
        sink.record(
            FotLogEvent(
                timestampEpochMs = clock.nowEpochMs(),
                level = FotLogLevel.ERROR,
                tag = "crash",
                message = "Non-fatal: ${throwable.javaClass.simpleName}: ${LogRedactor.redact(throwable.message ?: "")}",
                fields = context.mapValues { (_, v) -> LogRedactor.redact(v).take(160) },
            ),
        )
    }
}

object NoopCrashReporter : CrashReporter {
    override fun recordNonFatal(throwable: Throwable, context: Map<String, String>) = Unit
}

/** Health state vocabulary. UNKNOWN and NOT_CONFIGURED never render as healthy. */
enum class ServiceState(val label: String) {
    AVAILABLE("Available"),
    DEGRADED("Degraded"),
    UNAVAILABLE("Unavailable"),
    NOT_CONFIGURED("Not configured"),
    UNKNOWN("Unknown"),
}

/** Health of one dependency (backend, feed, AI route, risk engine, broker). */
data class ServiceHealth(
    val service: String,
    val state: ServiceState,
    val detail: String,
    val observedAtEpochMs: Long,
    val correlationId: String? = null,
)

/** Device connectivity snapshot. Validated means the OS reports internet capability, not a FOT backend check. */
data class NetworkHealthState(
    val online: Boolean,
    val validated: Boolean,
    val metered: Boolean? = null,
    val observedAtEpochMs: Long = 0L,
) {
    val label: String
        get() = when {
            !online -> "Offline"
            !validated -> "Connected · unvalidated"
            else -> "Online"
        }
}

/** Aggregated Phase 2 diagnostics snapshot for Settings / support surfaces. */
data class DiagnosticsSnapshot(
    val appVersion: String,
    val backendState: ServiceState,
    val network: NetworkHealthState,
    val outboxPending: Int,
    val outboxFailed: Int,
    val registeredBackend: String,
    val recentEvents: List<FotLogEvent> = emptyList(),
)
