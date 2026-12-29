package com.fot.core.p23.agent

import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.fetch.BinanceMarket
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneRole
import com.fot.core.p23.omega.dna.RuleSheet
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.mission.MissionBudget
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Serializable
enum class ToolPermission {
    MARKET_DATA_READ,
    MARKET_DATA_HISTORICAL,
    INDICATOR_READ,
    STRUCTURE_READ,
    RESEARCH_EXECUTE,
    VECTORBT_RESEARCH,
    PAPER_READ,
    PAPER_REQUEST,
    RISK_READ,
    TEMPLATE_PROPOSE,
    TEMPLATE_READ,
    CHART_PROPOSE,
    LEARNING_READ,
    /** Store a formula or a list of steps under a name. */
    ARTIFACT_WRITE,
}

@Serializable
enum class ToolInputType { STRING, INTEGER, NUMBER, BOOLEAN, STRING_LIST }

@Serializable
data class ToolInputField(
    val name: String,
    val type: ToolInputType,
    val required: Boolean = false,
    val allowedValues: List<String> = emptyList(),
    val minNumber: Double? = null,
    val maxNumber: Double? = null,
    val maxLength: Int = 512,
)

@Serializable
data class ToolResourceLimits(
    val maxInputBytes: Int = 8_192,
    val maxBars: Int = 5_000,
    val maxRecords: Int = 500,
    /** Applies to UTF-8 bytes after canonical JSON escaping, independently of the field count. */
    val maxOutputBytes: Int = 512 * 1_024,
)

@Serializable
data class ToolDescriptor(
    val name: String,
    val description: String,
    val requiredPermission: ToolPermission,
    val inputFields: List<ToolInputField>,
    val outputDescription: String,
    val validationRules: List<String>,
    val timeoutMs: Long,
    val resourceLimits: ToolResourceLimits,
    val auditRequired: Boolean = true,
    val failureBehavior: String,
    val supportedDataSources: List<String>,
    val simulationOnly: Boolean = true,
    val sideEffect: String = "NONE",
    /** Only side-effect-free tools are eligible for automatic retry. */
    val idempotent: Boolean = sideEffect == "NONE",
    val maxRetries: Int = 0,
)

@Serializable
data class AgentToolCall(
    val toolName: String,
    val agentId: String,
    val input: Map<String, String> = emptyMap(),
    val requestedBars: Int = 0,
    val requestedAtMs: Long = 0L,
    /** Who chose the call when it was not the owner. It is shown and gives no permission. */
    val requestedBy: String = "",
    /** Host-supplied correlation. It is not a field in a tool schema and grants no permission. */
    val taskId: String = "",
)

@Serializable
data class ToolAuditEntry(
    val auditId: String,
    val toolName: String,
    val agentId: String,
    val requiredPermission: String?,
    val outcome: String,
    val inputHash: String,
    val durationMs: Long,
    val atMs: Long,
    val detail: String,
    val simulationOnly: Boolean = true,
    val traceId: String = "",
    val attempt: Int = 1,
    val errorCategory: String = "",
)

sealed interface ToolResult {
    val toolName: String
    val agentId: String
    val auditId: String
    val traceId: String

    data class Success(
        override val toolName: String,
        override val agentId: String,
        override val auditId: String,
        val output: Map<String, String>,
        val simulationOnly: Boolean = true,
        val sideEffect: String = "NONE",
        override val traceId: String = "",
        val attempts: Int = 1,
    ) : ToolResult

    data class Failure(
        override val toolName: String,
        override val agentId: String,
        override val auditId: String,
        val code: String,
        val message: String,
        val retryable: Boolean = false,
        override val traceId: String = "",
        val category: String = "TOOL",
    ) : ToolResult
}

data class ToolExecutionContext(
    val permissions: Set<ToolPermission>,
    val maxBars: Int? = null,
    val nowMs: Long = 0L,
    val dataSources: Set<String> = emptySet(),
    val cancellation: ToolCancellation? = null,
    val traceId: String? = null,
    /** Specialist allowlist is enforced by default; legacy/custom test fixtures must opt out explicitly. */
    val enforceAgentAllowlist: Boolean = true,
    /** The chart as the caller saw it. Without it a tool reads the chart that is visible when it runs. */
    val series: com.fot.core.autonomous.execution.MarketSeries? = null,
)

enum class ToolCapabilityState { AVAILABLE, CONFIGURED, NOT_CONFIGURED, UNSUPPORTED, DISABLED, DEGRADED, FAILED }

data class ToolCapabilityReport(
    val name: String,
    val registered: Boolean,
    val executorConnected: Boolean,
    val state: ToolCapabilityState,
    val detail: String,
    val requiredPermission: String,
    val sideEffect: String,
    val idempotent: Boolean,
    val timeoutMs: Long,
    val auditRequired: Boolean,
    val supportedDataSources: List<String>,
    val inputFieldsCount: Int,
    val simulationOnly: Boolean,
    val failureBehavior: String,
)

fun interface ToolExecutor {
    fun execute(call: AgentToolCall, descriptor: ToolDescriptor): Map<String, String>
}

/** Cooperative cancellation token shared by the caller and the executing tool. */
class ToolCancellation {
    private val cancelled = AtomicBoolean(false)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    val isCancelled: Boolean get() = cancelled.get()

    fun cancel() {
        if (cancelled.compareAndSet(false, true)) {
            listeners.forEach { listener -> runCatching { listener() } }
            listeners.clear()
        }
    }

    fun onCancel(listener: () -> Unit) {
        if (isCancelled) {
            runCatching { listener() }
        } else {
            listeners.add(listener)
            if (isCancelled && listeners.remove(listener)) runCatching { listener() }
        }
    }
}

/** Result of bounded canonical JSON encoding of a tool input map. The payload is never retained. */
internal sealed interface BoundedInputEncoding {
    data class Accepted(val byteCount: Int, val sha256Hex: String) : BoundedInputEncoding
    data class Exceeded(val limit: Int, val bytesAccepted: Int, val bytesAttempted: Int) : BoundedInputEncoding
    data class Invalid(val reason: String) : BoundedInputEncoding
}

/**
 * Streaming canonical JSON writer for `Map<String, String>` tool input with a hard UTF-8 byte
 * limit. Keys are sorted; the emitted bytes match `Json.encodeToString(MapSerializer(String, String),
 * sortedMap)` byte for byte for accepted inputs. Bytes are counted as they are produced into a
 * fixed 1 KiB buffer and folded into SHA-256; nothing proportional to the payload is allocated and
 * encoding aborts at the first byte that would exceed [encodeSortedStringMap]'s `maxBytes`.
 *
 * Malformed UTF-16 (unpaired surrogates) is replaced explicitly by `?` (0x3F), matching the JVM
 * UTF-8 `CharsetEncoder` REPLACE behavior used by the previous String-based path.
 */
internal object BoundedCanonicalJson {
    private const val BUFFER_SIZE = 1_024
    private val HEX = "0123456789abcdef".toCharArray()

    fun encodeSortedStringMap(input: Map<String, String>, maxBytes: Int): BoundedInputEncoding {
        if (maxBytes < 0) return BoundedInputEncoding.Exceeded(maxBytes, 0, 1)
        val sortedKeys = try {
            input.keys.sorted()
        } catch (error: Exception) {
            return BoundedInputEncoding.Invalid("input keys could not be ordered: ${error.javaClass.simpleName}")
        }
        val sink = BoundedDigestSink(maxBytes)
        return try {
            sink.ascii('{')
            var first = true
            for (key in sortedKeys) {
                if (!first) sink.ascii(',')
                first = false
                sink.quoted(key)
                sink.ascii(':')
                sink.quoted(input.getValue(key))
            }
            sink.ascii('}')
            BoundedInputEncoding.Accepted(sink.byteCount, sink.digestHex())
        } catch (limit: InputLimitExceeded) {
            BoundedInputEncoding.Exceeded(maxBytes, sink.byteCount, sink.byteCount + 1)
        } catch (error: Exception) {
            BoundedInputEncoding.Invalid("canonical encoding failed: ${error.javaClass.simpleName}")
        } finally {
            sink.clear()
        }
    }

    private class InputLimitExceeded : RuntimeException(null, null, false, false)

    private class BoundedDigestSink(private val limit: Int) {
        private val digest = MessageDigest.getInstance("SHA-256")
        private val buffer = ByteArray(BUFFER_SIZE)
        private var buffered = 0
        var byteCount: Int = 0
            private set

        fun byte(value: Int) {
            if (byteCount >= limit) throw InputLimitExceeded()
            byteCount++
            buffer[buffered++] = value.toByte()
            if (buffered == BUFFER_SIZE) flushBuffer()
        }

        fun ascii(c: Char) = byte(c.code)

        fun quoted(value: String) {
            ascii('"')
            var i = 0
            val n = value.length
            while (i < n) {
                val c = value[i]
                when {
                    c == '"' -> { ascii('\\'); ascii('"') }
                    c == '\\' -> { ascii('\\'); ascii('\\') }
                    c == '\b' -> { ascii('\\'); ascii('b') }
                    c == '\u000C' -> { ascii('\\'); ascii('f') }
                    c == '\n' -> { ascii('\\'); ascii('n') }
                    c == '\r' -> { ascii('\\'); ascii('r') }
                    c == '\t' -> { ascii('\\'); ascii('t') }
                    c < ' ' -> {
                        ascii('\\'); ascii('u'); ascii('0'); ascii('0')
                        ascii(HEX[(c.code shr 4) and 0xF]); ascii(HEX[c.code and 0xF])
                    }
                    c.isHighSurrogate() -> {
                        if (i + 1 < n && value[i + 1].isLowSurrogate()) {
                            utf8(Character.toCodePoint(c, value[i + 1]))
                            i++
                        } else {
                            ascii('?') // explicit replacement for an unpaired high surrogate
                        }
                    }
                    c.isLowSurrogate() -> ascii('?') // explicit replacement for an unpaired low surrogate
                    else -> utf8(c.code)
                }
                i++
            }
            ascii('"')
        }

        private fun utf8(codePoint: Int) {
            when {
                codePoint < 0x80 -> byte(codePoint)
                codePoint < 0x800 -> {
                    byte(0xC0 or (codePoint shr 6))
                    byte(0x80 or (codePoint and 0x3F))
                }
                codePoint < 0x10000 -> {
                    byte(0xE0 or (codePoint shr 12))
                    byte(0x80 or ((codePoint shr 6) and 0x3F))
                    byte(0x80 or (codePoint and 0x3F))
                }
                else -> {
                    byte(0xF0 or (codePoint shr 18))
                    byte(0x80 or ((codePoint shr 12) and 0x3F))
                    byte(0x80 or ((codePoint shr 6) and 0x3F))
                    byte(0x80 or (codePoint and 0x3F))
                }
            }
        }

        fun flushBuffer() {
            if (buffered > 0) {
                digest.update(buffer, 0, buffered)
                buffered = 0
            }
        }

        fun digestHex(): String {
            flushBuffer()
            val bytes = digest.digest()
            val chars = CharArray(bytes.size * 2)
            var index = 0
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                chars[index++] = HEX[v ushr 4]
                chars[index++] = HEX[v and 0x0F]
            }
            return String(chars)
        }

        fun clear() {
            buffer.fill(0)
            buffered = 0
        }
    }
}

class ToolCancelledException(message: String = "Tool execution was cancelled.") : RuntimeException(message)

/** Thrown by an executor to request a bounded retry. Retries occur only for idempotent tools. */
class ToolRetryableException(message: String) : RuntimeException(message)

/**
 * Scope visible to the executing tool on its worker thread. Tools must call [requireActive] before
 * returning and [mutate] before any state change so a late result never commits after timeout or
 * cancellation. [authorizeMutation] is the non-throwing variant.
 */
class ToolExecutionScope internal constructor(
    val cancellation: ToolCancellation,
    val sideEffect: String,
    val traceId: String,
    val series: com.fot.core.autonomous.execution.MarketSeries? = null,
) {
    fun requireActive() {
        if (cancellation.isCancelled || Thread.currentThread().isInterrupted) throw ToolCancelledException()
    }

    fun authorizeMutation(): Boolean = !cancellation.isCancelled && !Thread.currentThread().isInterrupted

    fun <T> mutate(block: () -> T): T {
        requireActive()
        return block()
    }

    companion object {
        private val current = ThreadLocal<ToolExecutionScope?>()
        fun current(): ToolExecutionScope? = current.get()
        internal fun <T> withScope(scope: ToolExecutionScope, block: () -> T): T {
            val previous = current.get()
            current.set(scope)
            return try {
                block()
            } finally {
                if (previous == null) current.remove() else current.set(previous)
            }
        }
    }
}

@Serializable
data class ToolRuntimeStats(
    val invoked: Long,
    val succeeded: Long,
    val failed: Long,
    val timedOut: Long,
    val cancelled: Long,
    val saturated: Long,
    val retried: Long,
    val active: Int,
    val pooledThreads: Int,
    val queued: Int,
    val maxObservedDurationMs: Long,
)

/**
 * Typed, permission-checked, bounded tool registry. Only registered tools can execute; unknown
 * names, missing permissions, invalid inputs, resource-limit breaches and timeouts fail closed.
 * There is no shell, SQL, code-execution or unrestricted file tool in the registry.
 */
class AgentToolRegistry(
    private val registry: List<ToolDescriptor> = AgentToolCatalog.all,
    maxConcurrency: Int = 4,
    queueCapacity: Int = 64,
) : AutoCloseable {
    private val byName: Map<String, ToolDescriptor> = registry.associateBy { it.name }
    private val audit = ArrayList<ToolAuditEntry>()
    private val workerIds = AtomicInteger(1)
    private val traceSequence = AtomicLong(1L)
    private val invoked = AtomicLong(0L)
    private val succeeded = AtomicLong(0L)
    private val failed = AtomicLong(0L)
    private val timedOut = AtomicLong(0L)
    private val cancelled = AtomicLong(0L)
    private val saturated = AtomicLong(0L)
    private val retried = AtomicLong(0L)
    private val maxObservedDurationMs = AtomicLong(0L)

    /**
     * Tool bodies currently executing on a worker. Counted here rather than read from
     * [ThreadPoolExecutor.getActiveCount], which also counts a pre-started worker whose thread has
     * not yet run (its lock state starts at -1), so an idle registry could report active work.
     */
    private val executing = AtomicInteger(0)

    /** Bounded worker pool: a fixed thread count plus a bounded queue, never an unbounded cache. */
    private val pool = ThreadPoolExecutor(
        maxConcurrency,
        maxConcurrency,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(queueCapacity),
        ThreadFactory { runnable ->
            Thread(runnable, "fot-tool-${workerIds.getAndIncrement()}").apply { isDaemon = true }
        },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply { prestartAllCoreThreads() }

    init {
        require(maxConcurrency > 0) { "Tool registry concurrency must be positive." }
        require(queueCapacity > 0) { "Tool registry queue capacity must be positive." }
        require(byName.size == registry.size) { "Duplicate tool names are not allowed." }
        require(registry.none { it.name.isBlank() }) { "Tool names must not be blank." }
        require(registry.all { it.timeoutMs > 0L && it.resourceLimits.maxInputBytes > 0 }) { "Tool timeouts and limits must be positive." }
        require(registry.all { it.maxRetries >= 0 }) { "Tool retries must be non-negative." }
    }

    fun tools(): List<ToolDescriptor> = registry

    fun descriptor(name: String): ToolDescriptor? = byName[name]

    fun toolsForPermissions(permissions: Set<ToolPermission>): List<ToolDescriptor> =
        registry.filter { it.requiredPermission in permissions }

    /**
     * Truthful capability report: a registered tool is not reported AVAILABLE unless an executor
     * is actually connected and the data/source is configured. No fabricated connected status.
     */
    fun capabilityReport(
        executorConnected: Set<String>,
        disabled: Set<String> = emptySet(),
        failed: Map<String, String> = emptyMap(),
        degraded: Map<String, String> = emptyMap(),
        overrides: Map<String, ToolCapabilityState> = emptyMap(),
        overrideDetails: Map<String, String> = emptyMap(),
    ): List<ToolCapabilityReport> = registry.map { d ->
        val connected = d.name in executorConnected
        val state = when {
            d.name in disabled -> ToolCapabilityState.DISABLED
            failed.containsKey(d.name) -> ToolCapabilityState.FAILED
            overrides.containsKey(d.name) -> overrides.getValue(d.name)
            !connected -> ToolCapabilityState.NOT_CONFIGURED
            degraded.containsKey(d.name) -> ToolCapabilityState.DEGRADED
            else -> ToolCapabilityState.AVAILABLE
        }
        val detail = when (state) {
            ToolCapabilityState.AVAILABLE -> "Executor connected in this runtime; permissions/input validation/timeouts/audit enforced."
            ToolCapabilityState.CONFIGURED -> "Configured; not exercised in this runtime."
            ToolCapabilityState.NOT_CONFIGURED -> overrideDetails[d.name] ?: "Executor or external data source not configured in this runtime; calls fail closed."
            ToolCapabilityState.UNSUPPORTED -> overrideDetails[d.name] ?: "Capability not supported for the selected source."
            ToolCapabilityState.DISABLED -> "Disabled by configuration."
            ToolCapabilityState.DEGRADED -> degraded[d.name] ?: "Executor connected with honest degraded/proxy mode."
            ToolCapabilityState.FAILED -> failed[d.name] ?: "Last execution failed."
        }
        ToolCapabilityReport(
            name = d.name, registered = true, executorConnected = connected, state = state, detail = detail,
            requiredPermission = d.requiredPermission.name, sideEffect = d.sideEffect, idempotent = d.idempotent,
            timeoutMs = d.timeoutMs, auditRequired = d.auditRequired, supportedDataSources = d.supportedDataSources,
            inputFieldsCount = d.inputFields.size, simulationOnly = d.simulationOnly, failureBehavior = d.failureBehavior,
        )
    }

    @Synchronized
    fun auditLog(): List<ToolAuditEntry> = audit.toList()

    fun metrics(): ToolRuntimeStats = ToolRuntimeStats(
        invoked = invoked.get(),
        succeeded = succeeded.get(),
        failed = failed.get(),
        timedOut = timedOut.get(),
        cancelled = cancelled.get(),
        saturated = saturated.get(),
        retried = retried.get(),
        active = executing.get(),
        pooledThreads = pool.poolSize,
        queued = pool.queue.size,
        maxObservedDurationMs = maxObservedDurationMs.get(),
    )

    override fun close() {
        pool.shutdownNow()
        runCatching { pool.awaitTermination(250L, TimeUnit.MILLISECONDS) }
    }

    fun invoke(call: AgentToolCall, context: ToolExecutionContext, executor: ToolExecutor): ToolResult {
        val descriptor = byName[call.toolName]
        val at = context.nowMs.takeIf { it > 0L } ?: call.requestedAtMs
        val traceSeq = traceSequence.getAndIncrement()
        // Bounded sentinel hash until canonical input encoding succeeds. Rejected and oversized
        // payloads never allocate or hash an unbounded intermediate JSON String.
        var inputHash = Hashing.sha256("INPUT_NOT_ENCODED").take(24)
        var traceId = context.traceId?.takeIf { it.isNotBlank() }
            ?: "tr-${Hashing.sha256("${call.agentId}|${call.toolName}|$inputHash|$at|$traceSeq").take(12)}"
        invoked.incrementAndGet()
        fun fail(code: String, message: String, durationMs: Long = 0L, category: String = "TOOL", retryable: Boolean = false, attempt: Int = 1): ToolResult.Failure {
            val safeMessage = redact(message)
            val auditId = record(call, descriptor, descriptor?.requiredPermission?.name, code, inputHash, durationMs, at, safeMessage, traceId, attempt, category)
            failed.incrementAndGet()
            return ToolResult.Failure(call.toolName, call.agentId, auditId, code, safeMessage, retryable, traceId, category)
        }
        if (descriptor == null) return fail("UNKNOWN_TOOL", "Tool '${call.toolName}' is not registered. LLMs cannot call unregistered capabilities.", category = "VALIDATION")
        if (context.cancellation?.isCancelled == true) {
            cancelled.incrementAndGet()
            return fail("CANCELLED", "Tool ${descriptor.name} was cancelled before execution.", category = "CANCELLATION")
        }
        if (context.enforceAgentAllowlist) {
            val skill = AgentSkills.byId(call.agentId)
                ?: return fail("UNKNOWN_SPECIALIST", "Agent '${call.agentId}' is not a registered specialist.", category = "AUTHORIZATION")
            if (call.toolName !in skill.toolNames) {
                return fail("TOOL_NOT_ALLOWED_FOR_SPECIALIST", "Specialist '${call.agentId}' is not allowed to call '${call.toolName}'.", category = "AUTHORIZATION")
            }
            val excessPermissions = context.permissions - skill.permissions
            if (skill.permissions.intersect(setOf(descriptor.requiredPermission)).isEmpty()) {
                return fail("PERMISSION_DENIED", "Agent '${call.agentId}' lacks ${descriptor.requiredPermission.name} for ${descriptor.name}.", category = "AUTHORIZATION")
            }
            if (excessPermissions.isNotEmpty() && descriptor.requiredPermission !in skill.permissions) {
                return fail("PERMISSION_DENIED", "Agent '${call.agentId}' requested permission outside its specialist contract.", category = "AUTHORIZATION")
            }
        }
        if (descriptor.requiredPermission !in context.permissions) {
            return fail("PERMISSION_DENIED", "Agent '${call.agentId}' lacks ${descriptor.requiredPermission.name} for ${descriptor.name}.", category = "AUTHORIZATION")
        }
        val validationError = ToolSchema.problem(descriptor, call.input)
        if (validationError != null) return fail("INVALID_INPUT", validationError, category = "VALIDATION")
        val effectiveMaxBars = minOf(descriptor.resourceLimits.maxBars, context.maxBars ?: descriptor.resourceLimits.maxBars)
        if (call.requestedBars < 0 || call.requestedBars > effectiveMaxBars) {
            return fail("RESOURCE_LIMIT_BARS", "Requested ${call.requestedBars} bars exceeds limit $effectiveMaxBars.", category = "RESOURCE_LIMIT")
        }
        if (context.dataSources.isNotEmpty() && descriptor.supportedDataSources.isNotEmpty() && context.dataSources.intersect(descriptor.supportedDataSources.toSet()).isEmpty()) {
            return fail("UNSUPPORTED_DATA_SOURCE", "Tool ${descriptor.name} does not support the selected data sources.", category = "VALIDATION")
        }
        if (context.cancellation?.isCancelled == true) {
            cancelled.incrementAndGet()
            return fail("CANCELLED", "Tool ${descriptor.name} was cancelled before execution.", category = "CANCELLATION")
        }
        // Bounded canonical JSON encoding: UTF-8 bytes are counted as they stream into a fixed
        // buffer + SHA-256 digest; no full serialized String/ByteArray is ever allocated.
        when (val encoded = BoundedCanonicalJson.encodeSortedStringMap(call.input, descriptor.resourceLimits.maxInputBytes)) {
            is BoundedInputEncoding.Exceeded -> {
                inputHash = Hashing.sha256("RESOURCE_LIMIT_INPUT").take(24)
                return fail("RESOURCE_LIMIT_INPUT", "Tool input exceeds ${descriptor.resourceLimits.maxInputBytes} bytes.", category = "RESOURCE_LIMIT")
            }
            is BoundedInputEncoding.Invalid -> {
                inputHash = Hashing.sha256("UNSERIALIZABLE_INPUT").take(24)
                return fail("INVALID_INPUT", "Tool input could not be serialized safely.", category = "VALIDATION")
            }
            is BoundedInputEncoding.Accepted -> {
                inputHash = encoded.sha256Hex.take(24)
                if (context.traceId.isNullOrBlank()) {
                    traceId = "tr-${Hashing.sha256("${call.agentId}|${call.toolName}|$inputHash|$at|$traceSeq").take(12)}"
                }
            }
        }

        val cancellation = context.cancellation ?: ToolCancellation()
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(descriptor.timeoutMs)
        val started = System.nanoTime()
        val safe = descriptor.idempotent && descriptor.sideEffect == "NONE"
        val maxAttempts = 1 + if (safe) descriptor.maxRetries.coerceIn(0, 5) else 0
        var attempt = 1
        while (true) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (attempt > 1 && remainingNanos <= 0L) {
                timedOut.incrementAndGet()
                val duration = elapsedMs(started)
                return fail("TIMEOUT", "Tool ${descriptor.name} exceeded bounded timeout ${descriptor.timeoutMs} ms; output discarded.", duration, "TIMEOUT", safe, attempt)
            }
            if (cancellation.isCancelled) {
                cancelled.incrementAndGet()
                return fail("CANCELLED", "Tool ${descriptor.name} was cancelled; output discarded.", elapsedMs(started), "CANCELLATION", false, attempt)
            }
            val scope = ToolExecutionScope(cancellation, descriptor.sideEffect, traceId, context.series)
            val probe = ResearchProbe.current()
            val future: Future<Map<String, String>> = try {
                pool.submit<Map<String, String>> {
                    executing.incrementAndGet()
                    try {
                        ToolExecutionScope.withScope(scope) {
                            ResearchProbe.carry(probe, minOf(descriptor.timeoutMs / 3, LiveTools.MAX_HOLD_MS), { !cancellation.isCancelled }) { LiveTools.shown(call, context.series) { executor.execute(call, descriptor) } }
                        }
                    } finally {
                        executing.decrementAndGet()
                    }
                }
            } catch (rejected: RejectedExecutionException) {
                saturated.incrementAndGet()
                return fail("SATURATED", "Tool ${descriptor.name} rejected: bounded tool executor is saturated.", elapsedMs(started), "SATURATION", safe, attempt)
            }
            val outcome = awaitOutcome(future, cancellation, deadlineNanos)
            when (outcome) {
                is AwaitOutcome.Completed -> {
                    val durationMs = elapsedMs(started)
                    val output = outcome.value
                    if (cancellation.isCancelled) {
                        cancelled.incrementAndGet()
                        return fail("CANCELLED", "Tool ${descriptor.name} was cancelled; output discarded.", durationMs, "CANCELLATION", false, attempt)
                    }
                    if (output.size > descriptor.resourceLimits.maxRecords) {
                        return fail("RESOURCE_LIMIT_OUTPUT", "Tool output exceeded ${descriptor.resourceLimits.maxRecords} records.", durationMs, "RESOURCE_LIMIT", false, attempt)
                    }
                    if (BoundedCanonicalJson.encodeSortedStringMap(output, descriptor.resourceLimits.maxOutputBytes) !is BoundedInputEncoding.Accepted) {
                        return fail("RESOURCE_LIMIT_OUTPUT", "Tool output exceeded ${descriptor.resourceLimits.maxOutputBytes} bytes or could not be encoded.", durationMs, "RESOURCE_LIMIT", false, attempt)
                    }
                    val auditId = record(call, descriptor, descriptor.requiredPermission.name, "SUCCESS", inputHash, durationMs, at, "sideEffect=${descriptor.sideEffect}; attempts=$attempt", traceId, attempt, "")
                    succeeded.incrementAndGet()
                    return ToolResult.Success(descriptor.name, call.agentId, auditId, output, descriptor.simulationOnly, descriptor.sideEffect, traceId, attempt)
                }
                is AwaitOutcome.TimedOut -> {
                    // Signal cooperative cancellation before interrupting so a late executor can never
                    // commit a mutation after the timeout result was returned.
                    cancellation.cancel()
                    future.cancel(true)
                    timedOut.incrementAndGet()
                    return fail("TIMEOUT", "Tool ${descriptor.name} exceeded bounded timeout ${descriptor.timeoutMs} ms; output discarded.", elapsedMs(started), "TIMEOUT", safe, attempt)
                }
                is AwaitOutcome.Cancelled -> {
                    future.cancel(true)
                    cancelled.incrementAndGet()
                    return fail("CANCELLED", "Tool ${descriptor.name} was cancelled; output discarded.", elapsedMs(started), "CANCELLATION", false, attempt)
                }
                is AwaitOutcome.Failed -> {
                    val error = outcome.error
                    val root = (error as? ExecutionException)?.cause ?: error
                    val durationMs = elapsedMs(started)
                    if (root is ToolCancelledException || cancellation.isCancelled) {
                        cancelled.incrementAndGet()
                        return fail("CANCELLED", "Tool ${descriptor.name} was cancelled: ${root.message ?: "cancelled"}", durationMs, "CANCELLATION", false, attempt)
                    }
                    val retryable = descriptor.idempotent && descriptor.sideEffect == "NONE" && root is ToolRetryableException
                    if (retryable && attempt < maxAttempts && deadlineNanos > System.nanoTime()) {
                        retried.incrementAndGet()
                        attempt += 1
                        // Bounded exponential backoff with trace-derived jitter shares the original deadline.
                        val cap = 10L shl (attempt - 2)
                        val jitter = Math.floorMod((traceId.hashCode() xor attempt).toLong(), cap / 2 + 1)
                        val waitMs = minOf(cap / 2 + jitter, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()).coerceAtLeast(0L))
                        if (waitMs > 0L) {
                            try {
                                Thread.sleep(waitMs)
                            } catch (interrupted: InterruptedException) {
                                Thread.currentThread().interrupt()
                                cancelled.incrementAndGet()
                                return fail("CANCELLED", "Tool ${descriptor.name} retry wait was interrupted.", elapsedMs(started), "CANCELLATION", false, attempt)
                            }
                        }
                        continue
                    }
                    if (root is ToolRetryableException || root is IOException) {
                        return fail("TOOL_ERROR", "Tool ${descriptor.name} failed transiently: ${root.javaClass.simpleName}: ${root.message ?: "unknown error"}", durationMs, "TRANSIENT", retryable && attempt < maxAttempts, attempt)
                    }
                    return fail("TOOL_ERROR", "Tool ${descriptor.name} failed: ${root.javaClass.simpleName}: ${root.message ?: "unknown error"}", durationMs, "TOOL", false, attempt)
                }
            }
        }
    }

    private sealed interface AwaitOutcome {
        data class Completed(val value: Map<String, String>) : AwaitOutcome
        data object TimedOut : AwaitOutcome
        data object Cancelled : AwaitOutcome
        data class Failed(val error: Throwable) : AwaitOutcome
    }

    private fun awaitOutcome(future: Future<Map<String, String>>, cancellation: ToolCancellation, deadlineNanos: Long): AwaitOutcome {
        while (true) {
            if (cancellation.isCancelled) return AwaitOutcome.Cancelled
            if (future.isDone) {
                return try {
                    AwaitOutcome.Completed(future.get())
                } catch (error: Throwable) {
                    AwaitOutcome.Failed(error)
                }
            }
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0L) return AwaitOutcome.TimedOut
            val sliceMs = maxOf(1L, minOf(10L, TimeUnit.NANOSECONDS.toMillis(remainingNanos)))
            try {
                return AwaitOutcome.Completed(future.get(sliceMs, TimeUnit.MILLISECONDS))
            } catch (timeout: TimeoutException) {
                // Poll again to observe cooperative cancellation while waiting.
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                future.cancel(true)
                cancellation.cancel()
                return AwaitOutcome.Cancelled
            } catch (error: Throwable) {
                return AwaitOutcome.Failed(error)
            }
        }
    }

    private fun elapsedMs(startedNanos: Long): Long = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(0L)

    private fun redact(message: String): String = message
        .replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/-]+=*"), "Bearer [REDACTED]")
        .replace(Regex("\\b(sk|api|key|token)[-_][A-Za-z0-9_-]{8,}"), "[REDACTED]")
        .take(1_000)

    @Synchronized
    private fun record(call: AgentToolCall, descriptor: ToolDescriptor?, permission: String?, result: String, inputHash: String, durationMs: Long, atMs: Long, detail: String, traceId: String, attempt: Int, errorCategory: String): String {
        maxObservedDurationMs.accumulateAndGet(durationMs) { current, next -> maxOf(current, next) }
        val auditId = "ta-${audit.size + 1}-${Hashing.sha256("${call.agentId}|${call.toolName}|$inputHash|$result|$atMs|$traceId").take(8)}"
        audit.add(ToolAuditEntry(auditId, call.toolName, call.agentId, permission, result, inputHash, durationMs, atMs, detail, true, traceId, attempt, errorCategory))
        if (audit.size > 1_000) audit.removeAt(0)
        return auditId
    }

}

/** One input schema at registration, workflow validation and execution. */
internal object ToolSchema {
    fun problem(descriptor: ToolDescriptor, input: Map<String, String>): String? {
        val fields = descriptor.inputFields.associateBy { it.name }
        val unknown = input.keys.filter { it !in fields }
        if (unknown.isNotEmpty()) return "Unknown input field(s): ${unknown.joinToString()}."
        for (field in descriptor.inputFields) {
            val value = input[field.name]
            if (value == null) {
                if (field.required) return "Missing required field '${field.name}'."
                continue
            }
            if (value.length > field.maxLength) return "Field '${field.name}' exceeds maxLength ${field.maxLength}."
            if (field.allowedValues.isNotEmpty() && value !in field.allowedValues) return "Field '${field.name}' must be one of ${field.allowedValues.joinToString()}."
            when (field.type) {
                ToolInputType.STRING -> Unit
                ToolInputType.INTEGER -> {
                    val n = value.toLongOrNull() ?: return "Field '${field.name}' must be an integer."
                    if (field.minNumber != null && n < field.minNumber) return "Field '${field.name}' is below minimum ${field.minNumber}."
                    if (field.maxNumber != null && n > field.maxNumber) return "Field '${field.name}' is above maximum ${field.maxNumber}."
                }
                ToolInputType.NUMBER -> {
                    val n = value.toDoubleOrNull() ?: return "Field '${field.name}' must be a number."
                    if (!n.isFinite()) return "Field '${field.name}' must be finite."
                    if (field.minNumber != null && n < field.minNumber) return "Field '${field.name}' is below minimum ${field.minNumber}."
                    if (field.maxNumber != null && n > field.maxNumber) return "Field '${field.name}' is above maximum ${field.maxNumber}."
                }
                ToolInputType.BOOLEAN -> if (value != "true" && value != "false") return "Field '${field.name}' must be true or false."
                ToolInputType.STRING_LIST -> if (value.split(",").any { it.isBlank() }) return "Field '${field.name}' must be a comma-separated list without blank items."
            }
        }
        return null
    }
}

object AgentToolCatalog {
    /** FOT fills these fields itself. They are never the choice of a model or of a stored step. */
    val FILLED = setOf("symbol", "timeframe", "slippagePct", "commissionPct", ChartControlTools.OWN_NAMES, ChartControlTools.AS_OF)
    private const val HIST = "historical"
    private const val SYNTH = "synthetic-demo"
    private const val BITFINEX = "bitfinex-public"
    private const val DUKA = "dukascopy"
    private val allSources = listOf(SYNTH, HIST, BITFINEX, DUKA)

    private fun stringField(name: String, required: Boolean = false, allowed: List<String> = emptyList(), maxLength: Int = 512) =
        ToolInputField(name, ToolInputType.STRING, required, allowedValues = allowed, maxLength = maxLength)

    private fun intField(name: String, required: Boolean = false, min: Double? = null, max: Double? = null) =
        ToolInputField(name, ToolInputType.INTEGER, required, minNumber = min, maxNumber = max)

    private fun numField(name: String, required: Boolean = false, min: Double? = null, max: Double? = null) =
        ToolInputField(name, ToolInputType.NUMBER, required, minNumber = min, maxNumber = max)

    private fun boolField(name: String) = ToolInputField(name, ToolInputType.BOOLEAN)
    private fun listField(name: String, required: Boolean = false) = ToolInputField(name, ToolInputType.STRING_LIST, required)

    private val symbol = stringField("symbol", required = true, maxLength = 24)
    private val timeframe = stringField("timeframe", required = true, allowed = listOf("1m", "5m", "15m", "30m", "1H", "4H", "1D"))
    private val limit = intField("limit", min = 1.0, max = 5000.0)
    /** Research runs need an explicit cost; there is no free execution by default. */
    private val slippage = numField("slippagePct", required = true, min = 0.0001, max = 5.0)
    /** Percent of the traded value per fill. Without it a live exchange series pays the fee assumed for that exchange. */
    private val commission = numField("commissionPct", min = 0.0, max = 5.0)

    val all: List<ToolDescriptor> = listOf(
        ToolDescriptor("GetMarketSnapshot", "Read the latest canonical snapshot for an instrument.", ToolPermission.MARKET_DATA_READ, listOf(symbol, timeframe), "Canonical snapshot metadata, bid/ask/spread, quality state, provenance.", listOf("symbol and timeframe required", "returns quality state; unknown never valid"), 3_000, ToolResourceLimits(maxBars = 1), failureBehavior = "Typed failure; no data fabricated.", supportedDataSources = allSources),
        ToolDescriptor("GetHistoricalCandles", "Read bounded historical candles from the routed canonical provider.", ToolPermission.MARKET_DATA_HISTORICAL, listOf(symbol, timeframe, limit), "Candles plus provenance, quality report and source-switch record.", listOf("limit 1..5000", "explicit provider selection required for external feeds"), 8_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "NOT_CONFIGURED/quality failure returned; no silent provider switch.", supportedDataSources = allSources),
        ToolDescriptor("GetMarketStructure", "Read causal swing/BOS/CHoCH structure from the shared observer.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe), "Structure analysis with confirmed swings and events.", listOf("point-in-time only", "subjective interpretations labelled"), 5_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return insufficient-data evidence.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("GetAvailableIndicators", "List indicators supported by FOT's indicator registry.", ToolPermission.INDICATOR_READ, emptyList(), "Available indicator ids and parameters.", listOf("read-only registry query"), 1_000, ToolResourceLimits(), failureBehavior = "Return registry error.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("CalculateIndicator", "Calculate one registered indicator on the closed bars of the visible series.", ToolPermission.INDICATOR_READ, listOf(symbol, timeframe, stringField("indicator", required = true, maxLength = 40), stringField("params", maxLength = 256)), "Indicator values with warm-up state.", listOf("indicator must exist in registry", "no arbitrary expressions"), 5_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return invalid indicator error.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("FindFactors", "Search by factor ID, formula, research school or measurement. School studies include TestRules inputs.", ToolPermission.INDICATOR_READ, listOf(stringField("query", maxLength = 80), intField("limit", min = 1.0, max = 50.0)), "Matching factor IDs with their formulas.", listOf("read-only library query"), 2_000, ToolResourceLimits(), failureBehavior = "Return an empty list.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("CalculateFactor", "Calculate one library factor or formula on the closed bars of the visible series.", ToolPermission.INDICATOR_READ, listOf(symbol, timeframe, stringField("formula", required = true, maxLength = 400)), "Last value, 60-bar score and undefined bars.", listOf("typed formula language only", "one instrument", "volume formulas need exchange-reported volume"), 5_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return the reason why the formula cannot be computed.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectLiquidity", "Read observer liquidity/swing-pool evidence.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe), "Liquidity observations with confirmation and invalidation.", listOf("point-in-time observer evidence only"), 4_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return missing evidence warnings.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectVolatility", "Read volatility metrics and regime evidence.", ToolPermission.INDICATOR_READ, listOf(symbol, timeframe), "ATR/realized volatility and percentile evidence.", listOf("computed from visible candles only"), 4_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return insufficient data.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("CompareTimeframes", "Compare aligned higher timeframe context.", ToolPermission.MARKET_DATA_READ, listOf(symbol, listField("timeframes", required = true)), "Aligned multi-timeframe summary; never merges feeds.", listOf("timeframes must be valid labels", "look-ahead guarded"), 8_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return missing timeframe error.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectSpread", "Read bid/ask spread when the provider supplies it.", ToolPermission.MARKET_DATA_READ, listOf(symbol), "Best bid and ask, the spread and its source, or NOT_CONFIGURED.", listOf("never fabricate bid/ask", "only for the live market on the chart"), 15_000, ToolResourceLimits(maxBars = 1), failureBehavior = "Return NOT_CONFIGURED if bid/ask unsupported.", supportedDataSources = allSources),
        ToolDescriptor("GetOrderBook", "Read a complete order book snapshot when supported.", ToolPermission.MARKET_DATA_READ, listOf(symbol, intField("depth", min = 1.0, max = 100.0)), "Complete depth snapshot with sequence/quality or NOT_CONFIGURED.", listOf("the best 100 prices on each side", "only for the live market on the chart"), 15_000, ToolResourceLimits(maxRecords = 100), failureBehavior = "Return NOT_CONFIGURED for OTC Forex or unsupported feeds.", supportedDataSources = listOf(BITFINEX, SYNTH, HIST)),
        ToolDescriptor("InspectOrderFlow", "Read the single trades of the live market on the chart: who took the price, big trades, imbalances and the volume at every price.", ToolPermission.MARKET_DATA_READ, listOf(symbol), "Volume bought and sold, delta of the last bars, big trades, stacked imbalances, absorption and the prices with the most volume.", listOf("exchange trades with their side only", "finished bars with all their trades only", "a description, no signal"), 60_000, ToolResourceLimits(maxBars = 60), failureBehavior = "Return NO_TRADES with the reason.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("ReadEngines", "Read all 24 engines of FOT for the chart in one call: market state, order flow, liquidity, tested chances, execution and research. They give buy, sell, wait or no trade with reasons, conflicts and what is unknown.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe, intField(ChartControlTools.AS_OF, min = 0.0)), "The answer, its reasons, what would make it wrong, the facts and one line for each engine.", listOf("closed bars only, in a replay none after its time", "fixed rules, no fitted weight", "missing data are named and never guessed"), 45_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Name every engine without an answer and the reason.", supportedDataSources = allSources),
        ToolDescriptor("ReadSnrz", "Read SNRZ for the market on the chart: valid supports and resistances, inversions, gaps and PO2 zones on six pairs of bar sizes, with every signal that runs, its entry, stop and two targets.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe, intField(ChartControlTools.AS_OF, min = 0.0)), "The signals that run, what each pair waits for, the nearest zones of each bar size and how the signals on these bars went.", listOf("closed bars only, in a replay none after its time", "fixed rules of docs/SNRZ.md", "not proven, and it says so"), 45_000, ToolResourceLimits(maxBars = 30_000), failureBehavior = "Name every pair without enough bars.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("TestRules", "Test a whole strategy that you write from fixed parts, after costs, on the bars that research may read. Write a part with its numbers in order, for example AVERAGE_CROSS(20, 50); without numbers it takes the usual ones. The short side is the mirror. against=true tests the opposite claim: it sells where the rule buys and buys where it sells; it is a trial of its own. trigger, one of: ${RuleSheet.parts(GeneRole.TRIGGER)}. FORMULA_EXTREME also needs formula. states, up to ${StrategyDna.MAX_STATES} that must hold too: ${RuleSheet.parts(GeneRole.STATE)}. exit, one or none: ${RuleSheet.parts(GeneRole.EXIT)}. Stop: stopAtr in ATR, or structureBars behind so many bars. checkOnly reads the rules back without a test.", ToolPermission.RESEARCH_EXECUTE,
            listOf(symbol, timeframe, stringField("sides", required = true, allowed = Sides.entries.map { it.name }), stringField("trigger", required = true, maxLength = 80), listField("states"), stringField("exit", maxLength = 80), stringField("formula", maxLength = Gene.MAX_FORMULA),
                numField("stopAtr", min = StrategyDna.STOP.min, max = StrategyDna.STOP.max), intField("structureBars", min = StrategyDna.STRUCTURE.min, max = StrategyDna.STRUCTURE.max), numField("targetR", min = StrategyDna.TARGET.min, max = StrategyDna.TARGET.max), intField("holdBars", min = StrategyDna.HOLD.min, max = StrategyDna.HOLD.max),
                boolField("checkOnly"), boolField("against"), slippage, commission, intField("maxBars", min = 300.0, max = 5000.0)),
            "The rules in words, trades, result after costs, largest fall and how many tries were counted.", listOf("fixed parts only, no code", "closed bars before every reserved holdout", "orders fill at the next open", "every test is counted for later tests"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Say which part is wrong and what is allowed.", supportedDataSources = allSources),
        ToolDescriptor("ListData", "List the datasets that are stored on this phone, with their market, days, quality and licence of use for missions.", ToolPermission.MARKET_DATA_READ, listOf(boolField(ChartControlTools.OWN_NAMES)), "One line for each dataset.", listOf("read-only", "names only when the owner allowed them"), 5_000, ToolResourceLimits(maxRecords = 20), failureBehavior = "Return the reason.", supportedDataSources = allSources),
        ToolDescriptor("CreateMission", "Write down a research mission for the owner: one dataset, exact days, an idea in words and limits. A mission freezes a baseline, searches strategies, tests rules and keeps the last bars untouched. It does not start: the owner starts it with one tap.", ToolPermission.ARTIFACT_WRITE,
            listOf(stringField("dataset", maxLength = 120), stringField("from", maxLength = 24), stringField("to", maxLength = 24), stringField("idea", maxLength = 1_000), intField("rules", min = 1.0, max = 12.0), intField("minutes", min = 1.0, max = 600.0), intField("tries", min = 0.0, max = MissionBudget.MAX_SEARCH.toDouble())),
            "The ID of the mission that waits for the owner.", listOf("the dataset on the chart when none is named", "days like 2024-01-31", "never starts by itself and never uses an AI model", "cannot change a test, a cost or the reserved bars", "at most ${ResearchTools.MAX_WAITING} wait at a time"), 10_000, ToolResourceLimits(), failureBehavior = "Return the reason why it was not written down.", supportedDataSources = allSources, sideEffect = "PROPOSAL_ONLY"),
        ToolDescriptor("ReadMission", "Read what a research mission of this phone did and found: baseline, rules with verdicts and reasons, untouched bars. Without an ID it lists the newest missions.", ToolPermission.LEARNING_READ, listOf(stringField("mission", maxLength = 40)), "State, conclusion, baseline, rules and steps.", listOf("read-only", "a stored result is not run again"), 5_000, ToolResourceLimits(maxRecords = 20), failureBehavior = "Return the reason.", supportedDataSources = allSources),
        ToolDescriptor("CompareMissions", "Compare two research missions and say first whether they can be compared at all.", ToolPermission.LEARNING_READ, listOf(stringField("first", required = true, maxLength = 40), stringField("second", required = true, maxLength = 40)), "Both conclusions, baselines, numbers of tries and best rules side by side.", listOf("read-only", "names different bars, days and costs"), 5_000, ToolResourceLimits(maxRecords = 20), failureBehavior = "Return the reason.", supportedDataSources = allSources),
        ToolDescriptor("SuggestDownload", "Fill the form of a download of historical bars from the public Binance archive: asset like BTCUSDT, whole months like 2024-01. The owner reads the terms, accepts them and starts it.", ToolPermission.ARTIFACT_WRITE,
            listOf(stringField("asset", required = true, maxLength = 20), stringField("barSize", required = true, allowed = timeframe.allowedValues), stringField("from", required = true, maxLength = 7), stringField("to", required = true, maxLength = 7), stringField("market", allowed = BinanceMarket.entries.map { it.name }), boolField("positions")),
            "The download that waits for the owner.", listOf("whole months that are over", "never accepts terms and never loads anything"), 5_000, ToolResourceLimits(), failureBehavior = "Return the reason.", supportedDataSources = allSources, sideEffect = "PROPOSAL_ONLY"),
        ToolDescriptor("RunBacktest", "Run the canonical shared FOT execution engine backtest.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", required = true, maxLength = 64), slippage, commission, intField("maxBars", min = 30.0, max = 5000.0)), "Backtest report id, metrics, reproducibility hash.", listOf("shared execution kernel only", "point-in-time candles", "no future bars"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed FAILED/INSUFFICIENT_DATA.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunVectorBTResearch", "Run the isolated VectorBT research worker on a supported configuration.", ToolPermission.VECTORBT_RESEARCH, listOf(symbol, timeframe, stringField("strategyId", maxLength = 64)), "Run manifest, metrics, artifacts; parity status separate.", listOf("worker must be configured", "unsupported features return UNSUPPORTED", "never trusted for promotion without parity"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return NOT_CONFIGURED/UNSUPPORTED/FAILED.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunWalkForward", "Run the existing walk-forward optimizer.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", required = true, maxLength = 64), slippage, commission), "Walk-forward verdict and isolation proof.", listOf("frozen validation, isolated test window"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunEvolvingWalkForward", "Walk forward with a strategy that may change between the tests. Train and check, freeze, test, look at the losing trades of the finished test, change, train again. The same windows also run with the strategy that never changes and with changes by lot.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", required = true, maxLength = 64), slippage, commission, stringField("window", allowed = listOf("ROLLING", "ANCHORED"))), "Whether the changes helped on later bars, each version with the reason for it, and the refused changes.", listOf("the rules of the change are fixed before the first test", "a version stays the same during its test", "only older bars choose a change", "stops before a reserved holdout"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("StudyBinaryContract", "Count the entry signals of a ready strategy as up/down binary contracts: strike at the next price, a fixed expiry, a fixed payout. Compares the share of won contracts with the share that the payout needs.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", required = true, maxLength = 64), intField("expiryBars", min = 1.0, max = 1440.0, required = true), numField("payoutPct", required = true, min = 1.0, max = 1000.0), numField("refundPct", min = 0.0, max = 99.0)), "Share of won contracts, the share that is needed, the mean result and the chance of it without an edge.", listOf("the payout comes from the owner, never from a guess", "one contract at a time", "a price at the strike is lost", "a missing price is left out", "stops before a reserved holdout"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("StudyPriceLevels", "Measure whether confirmed support and resistance levels of the visible series reverse or break the price more often than chance, and what goes with it.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, slippage, commission), "Shares of reversals against chance, features that held in both parts, a small model against fixed baselines.", listOf("levels count after their confirmation only", "later part and walk-forward tests come after the training data"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return INSUFFICIENT_DATA with the number of visits.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("StudyFormula", "Measure whether one formula goes with the next move of the visible series, and what is left of it when simpler causes are held equal.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("formula", required = true, maxLength = 300)), "Rank correlation in two parts, what explains it, and its strength in every regime.", listOf("typed formula language only", "stops before a reserved holdout", "no costs and no backtest"), 30_000, ToolResourceLimits(maxBars = 20_000), failureBehavior = "Return insufficient data.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("SearchFormulas", "Search for new formulas that go with the next move of the visible series. The search changes, crosses and fuses library formulas.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, intField("limit", min = 20.0, max = 240.0)), "Up to eight formulas that were checked on the later part, with the number that was tried.", listOf("only the earlier part guides the search", "stops before a reserved holdout", "no costs and no backtest"), 60_000, ToolResourceLimits(maxBars = 20_000), failureBehavior = "Return insufficient data.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("StudyMoves", "Study what came before large moves of the visible series. One bar in every horizon is a sample; a sample whose next horizon holds one of the largest moves is a case, and up to three ordinary samples of the same hour are its controls. Ten measurements of the past bars (compression, range, straightness, momentum, distance from the average, room to the high and low, inside bars, body, volume) are compared between cases and controls, and between large moves up and down. The earlier half finds with a correction for all tests; the later half confirms. A condition that held gets its rate on the later half, with a 95 % interval and the split into straight and choppy markets.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, intField("horizonBars", min = 1.0, max = 100.0), numField("largestPct", required = false, min = 0.5, max = 25.0)), "Every condition with its medians, corrected p-values, verdict and, when it held, its rate on the later half.", listOf("one sample in every horizon, so no two share a future", "controls of the same hour", "Benjamini-Hochberg on the earlier half, Holm on the later half", "stops before a reserved holdout", "an association is no cause"), 60_000, ToolResourceLimits(maxBars = 60_000), failureBehavior = "Return insufficient data.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("StudyPatterns", "Study patterns of the visible series. NAMED: 22 patterns with a name (double top, head and shoulders, triangle, flag, harmonic, structure break, sweep, order block, candle patterns), which of them came before a move, and which are there now with their corners. The other three need no name. REPEATING: earlier times like now, shapes that come back, how unusual the last bars are, changes of volatility. GROUPS: every window belongs to one of 8 kinds of shape, tested alone, in each market state, and for calm, usual and strong moves. TELLING: compares 100 shapes by what came after them and tests the best; this counts as 100 trials.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, intField("shapeBars", min = 8.0, max = 120.0), stringField("find", allowed = listOf("REPEATING", "GROUPS", "TELLING", "NAMED")), stringField("compare", allowed = listOf("SHAPE", "WARPED")), slippage.copy(required = false), commission), "What was found in the earlier part and whether it held in the later part, with a test against shifted copies.", listOf("a pattern counts at the bar that completed it", "the later part tests what the earlier part found", "stops before a reserved holdout", "no backtest"), 60_000, ToolResourceLimits(maxBars = 12_000), failureBehavior = "Return insufficient data.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("SimulateExecution", "Fill the orders of a ready strategy a second time in the event engine, with a delay between device and exchange, and compare with the candle backtest.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", required = true, maxLength = 64), slippage, commission, intField("delayMs", min = 0.0, max = 60000.0)), "Trades and net result of both engines, the difference of the fill prices, and bars in which the order of the prices is unknown.", listOf("fills come from bars, no order book is claimed", "no real orders", "stops before a reserved holdout"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("ForecastLevel", "Read what the level model that the owner chose for this market says about the latest visited support or resistance.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe), "Probability of a reversal, the chance without a model, and the log loss of the model on bars that no research had read.", listOf("only a model that beat fixed baselines on new bars", "closed bars only", "no trade signal"), 5_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return NO_FORECAST with the reason.", supportedDataSources = listOf(HIST)),
        ToolDescriptor("ForecastScenarios", "Read the chances that this market first moves up by one usual move, first moves down by one, or does neither within some bars, how well such forecasts held here, and how earlier filed forecasts came out. Use it for any question about what may come next. upChance and downChance file your own estimate, which later bars will judge; give them only when other results are your reason.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe, intField("ahead", required = true, min = 2.0, max = 100.0), numField("upChance", min = 0.0, max = 100.0), numField("downChance", min = 0.0, max = 100.0), stringField("reason", maxLength = 300)), "Two prices, the chances in percent against the usual ones, the test on earlier bars and the record of filed forecasts.", listOf("closed bars only", "a filed forecast is never changed", "an estimate that comes too late is not recorded", "no trade signal"), 30_000, ToolResourceLimits(maxBars = 7_000), failureBehavior = "Return the number of bars that it needs.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectPositioning", "Read how the large traders of the futures market stand, from the CFTC report that was public at the end of the visible series.", ToolPermission.MARKET_DATA_READ, listOf(symbol, timeframe), "Long, short and open contracts, the net share, and its rank among the reports of the past year.", listOf("a report counts from its publication on", "a description, no signal", "only after the owner switched it on"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return NO_REPORT with the reason.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunReplay", "Run a bounded replay strategy session on the visible prefix.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", required = true, maxLength = 64), slippage, commission, intField("bars", min = 60.0, max = 2000.0)), "State of the strategy after the last closed bar: signal, open position, closed trades, last events.", listOf("no future bars", "no real orders"), 30_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("EvaluateHypothesis", "Test one stored hypothesis on the visible market. Without an ID it lists the hypotheses.", ToolPermission.RESEARCH_EXECUTE, listOf(stringField("hypothesisId", maxLength = 96)), "The list, or a verdict with every criterion.", listOf("the criteria were fixed before any result", "each run counts as a trial", "stops before a reserved holdout"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return the reason why nothing ran.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectPaperPosition", "Read simulated paper positions and session state.", ToolPermission.PAPER_READ, listOf(stringField("symbol", maxLength = 24)), "Simulated position summary; never broker state.", listOf("simulated only"), 2_000, ToolResourceLimits(), failureBehavior = "Return no-session state.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RequestPaperEntry", "Request a simulated paper entry subject to deterministic Risk Engine veto.", ToolPermission.PAPER_REQUEST, listOf(symbol, stringField("direction", required = true, allowed = listOf("LONG", "SHORT")), numField("entry", required = true, min = 0.0000001), numField("stopLoss", required = true, min = 0.0000001), numField("takeProfit", required = true, min = 0.0000001), numField("quantity", min = 0.0000001)), "Risk-vetted simulated paper request; no real order is sent.", listOf("Risk Engine evaluation required", "BLOCKED/UNKNOWN never passes", "paper trading must be enabled by user"), 5_000, ToolResourceLimits(), failureBehavior = "Deny on risk veto or missing risk input.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "SIMULATED_PAPER_REQUEST"),
        ToolDescriptor("RequestPaperExit", "Close the open simulated position at the next open.", ToolPermission.PAPER_REQUEST, listOf(stringField("positionId", required = true, maxLength = 96), stringField("reason", maxLength = 200)), "What the simulated session does.", listOf("simulated positions only", "never offered to a model"), 5_000, ToolResourceLimits(), failureBehavior = "Return the reason, for example another position.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "SIMULATED_PAPER_REQUEST"),
        ToolDescriptor("RequestPaperCancellation", "Cancel a pending simulated paper entry.", ToolPermission.PAPER_REQUEST, listOf(stringField("orderId", required = true, maxLength = 96)), "What the simulated session does.", listOf("pending simulated orders only", "never offered to a model"), 3_000, ToolResourceLimits(), failureBehavior = "Return the reason, for example another order.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "SIMULATED_PAPER_REQUEST"),
        ToolDescriptor("InspectPortfolio", "Read what the open simulated positions risk together, or the live markets of the owner when fewer than two positions are open.", ToolPermission.RISK_READ, emptyList(), "Common daily volatility, the share of each market in it, how many unrelated markets carry the same risk, and the closest pair.", listOf("finished days only", "at least 60 days in common", "describes risk, promises no return"), 30_000, ToolResourceLimits(), failureBehavior = "Return NO_PORTFOLIO with the reason.", supportedDataSources = listOf(HIST)),
        ToolDescriptor("InspectRiskPolicy", "Read the deterministic risk policy and latest evaluation.", ToolPermission.RISK_READ, emptyList(), "Policy version and thresholds; read-only.", listOf("read-only; AI cannot modify risk policy"), 2_000, ToolResourceLimits(), failureBehavior = "Return policy read error.", supportedDataSources = allSources),
        ToolDescriptor("CompareTemplates", "Compare chart templates using existing template evaluation evidence.", ToolPermission.TEMPLATE_READ, listOf(symbol, timeframe), "Template comparison rows; never overwrites user templates.", listOf("read-only comparison", "user templates preserved"), 15_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return no-evaluation state.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("DrawOnChart", "Draw one named object on the visible chart. The owner can undo it. LEVEL: price1. NOTE: price1, time1. LINE, FIBONACCI: time1, price1, time2, price2. CHANNEL: a line and price3, its other side at time1. ZONE: time1, price1, price2. PATH: points, the corners of something observed. These end at the last closed bar. After it reach PROJECTION: price2 at time2, or points; draw several of them for several scenarios. LONG_IDEA, SHORT_IDEA: price1 entry, price2 stop, price3 target, time2 end; no order. RANGE: only time2; FOT calculates where the price stays in 80 % of the cases.", ToolPermission.CHART_PROPOSE, listOf(symbol, timeframe, stringField("kind", required = true, allowed = ChartDrawingTools.KINDS), stringField("time1", maxLength = 24), numField("price1", min = 0.0), stringField("time2", maxLength = 24), numField("price2", min = 0.0), numField("price3", min = 0.0), listField("points"), stringField("label", required = true, maxLength = 80)), "The ID of the drawing, and what FOT calculated for it.", listOf("times like 2026-01-31 14:00 UTC, points like 2026-01-31 14:00 @ 101.5", "observed objects end at the last closed bar", "what reaches into the future is drawn apart from observed prices and says so", "prices near the visible ones"), 25_000, ToolResourceLimits(), failureBehavior = "Return the reason why nothing was drawn.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "CHART_DRAWING"),
        ToolDescriptor("RemoveDrawing", "Remove one drawing that Master AI made. Drawings of the owner stay.", ToolPermission.CHART_PROPOSE, listOf(stringField("id", required = true, maxLength = 40)), "Whether the drawing was removed.", listOf("only drawings with an ID of Master AI"), 25_000, ToolResourceLimits(), failureBehavior = "Return the reason.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "CHART_DRAWING"),
        ToolDescriptor("OpenChart", "Open another market, another bar size or an earlier moment on the one chart. Every later call reads that chart. What you leave out stays. asOf hides every bar after a time in the past; latest shows the newest bars again.", ToolPermission.CHART_PROPOSE, listOf(stringField("market", maxLength = 120), stringField("barSize", allowed = timeframe.allowedValues), stringField("asOf", maxLength = 24), boolField(ChartControlTools.OWN_NAMES)), "What the chart shows now: market, bars, source and time.", listOf("at least one field", "only markets that FOT has or the owner added", "a time like 2026-01-31 14:00 UTC", "the owner can bring the own chart back"), 60_000, ToolResourceLimits(), failureBehavior = "Leave the chart as it was and return the reason.", supportedDataSources = allSources, sideEffect = "CHART_VIEW"),
        ToolDescriptor("ShowOnChart", "Choose what the owner sees on the chart; the data stay the same. from, to: the period that fills the chart. show, hide: layers, namely ${ChartControl.LAYERS.joinToString()}. smc_evidence holds breaks of structure (BOS, CHOCH), order blocks, gaps and liquidity sweeps. add, remove: indicators such as ema(50), rsi(14), my.name. view: a screen for one kind of data. template: a stored look.", ToolPermission.CHART_PROPOSE, listOf(stringField("from", maxLength = 24), stringField("to", maxLength = 24), listField("show"), listField("hide"), stringField("add", maxLength = 300), stringField("remove", maxLength = 300), stringField("view", allowed = ChartControl.VIEWS), stringField("template", maxLength = 96)), "The period, the layers, the indicators, the view and the template that are on the screen now.", listOf("at least one field", "times like 2026-01-31 14:00 UTC", "changes no data, no drawing and no stored template", "the owner can bring the own chart back"), 25_000, ToolResourceLimits(), failureBehavior = "Leave the chart as it was and return the reason.", supportedDataSources = allSources, sideEffect = "CHART_VIEW"),
        ToolDescriptor("UndoChart", "Take back your last OpenChart or ShowOnChart. A change that the owner made since then is never touched.", ToolPermission.CHART_PROPOSE, emptyList(), "What was taken back and what the chart shows now.", listOf("only changes of this tool caller", "refused when the owner changed the chart since then", "drawings are removed with RemoveDrawing"), 60_000, ToolResourceLimits(), failureBehavior = "Leave the chart as it was and return the reason.", supportedDataSources = allSources, sideEffect = "CHART_VIEW"),
        ToolDescriptor("ScanMarkets", "Read which of several markets meet one condition at their last closed bar. The condition is a formula, and a market meets it when the value is above 0, for example close > delay(ts_max(high, 20), 1). The chart stays. Without markets every market that FOT may name is read.", ToolPermission.INDICATOR_READ, listOf(timeframe, stringField("condition", required = true, maxLength = 400), stringField("barSize", allowed = timeframe.allowedValues), listField("markets"), boolField(ChartControlTools.OWN_NAMES), intField(ChartControlTools.AS_OF, min = 0.0)), "The markets that meet the condition now, for how many bars, and how often each met it before.", listOf("typed formula language only", "${MarketScan.MAX_MARKETS} markets at most", "closed bars only, in a replay none after its time", "says what is, not what comes next"), 90_000, ToolResourceLimits(maxBars = 1_000), failureBehavior = "Name each market without an answer and the reason.", supportedDataSources = allSources),
        ToolDescriptor("SaveFormula", "Store a formula under a name, so later studies can use it as my.name. An indicator has 2 to 4 lines: upper = ...; lower = .... FOT checks first that it reads no later bar and is new.", ToolPermission.ARTIFACT_WRITE, listOf(stringField("name", required = true, maxLength = 40), stringField("formula", required = true, maxLength = 600), stringField("purpose", required = true, maxLength = 200)), "The name and version of the formula.", listOf("typed formula language only", "one name for one calculation", "a stored formula proves nothing about later prices"), 5_000, ToolResourceLimits(), failureBehavior = "Return the reason why it was not stored.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "ARTIFACT"),
        ToolDescriptor("ProposeTemplateDraft", "Store a draft of a chart template that the owner can apply later: a chart type and a list of indicators.", ToolPermission.TEMPLATE_PROPOSE, listOf(stringField("name", required = true, maxLength = 40), stringField("indicators", required = true, maxLength = 300), stringField("chartType", allowed = com.fot.core.charts.engine.ChartType.entries.map { it.name }), stringField("baseTemplateId", maxLength = 96), stringField("rationale", required = true, maxLength = 500)), "The ID of the draft.", listOf("indicators like ema(50), rsi(14), my.name, or none", "changes no chart and no template"), 25_000, ToolResourceLimits(), failureBehavior = "Return the reason why it was not stored.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "PROPOSAL_ONLY"),
        ToolDescriptor("SearchKnowledge", "Search FOT's own research results and the installed knowledge packs.", ToolPermission.LEARNING_READ, listOf(stringField("query", required = true, maxLength = 200), stringField("subject", allowed = com.fot.core.p23.agent.knowledge.KnowledgeSubject.entries.map { it.name }), intField("limit", min = 1.0, max = 20.0)), "Ranked entries with evidence grade, sources, limits and contradictions.", listOf("read-only; leaves out what was not known at the last visible bar", "scores order results and are not probabilities"), 3_000, ToolResourceLimits(maxRecords = 20), failureBehavior = "Return an empty list.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectLearningHistory", "Read persisted learning records and experiment results.", ToolPermission.LEARNING_READ, listOf(stringField("section", maxLength = 64), intField("limit", min = 1.0, max = 200.0)), "Learning records with evidence refs.", listOf("read-only; counts from stored records only"), 3_000, ToolResourceLimits(maxRecords = 200), failureBehavior = "Return empty state.", supportedDataSources = listOf(SYNTH, HIST)),
    )
}
