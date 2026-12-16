package com.fot.core.database

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.common.SystemClock
import com.fot.core.database.dao.OutboxDao
import com.fot.core.database.entity.OutboxEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

enum class OutboxState { PENDING, IN_PROGRESS, SUCCEEDED, FAILED, CANCELLED }

/** Only non-trading, idempotent-safe operations may be queued. Orders are never outbox operations. */
enum class OutboxOperation(val wireName: String) {
    REGISTER_INSTALLATION("REGISTER_INSTALLATION"),
    REFRESH_REGISTRATION("REFRESH_REGISTRATION"),
    SYNC_NON_SECRET_PREFERENCE("SYNC_NON_SECRET_PREFERENCE");

    companion object {
        fun fromWire(value: String): OutboxOperation? = entries.firstOrNull { it.wireName == value }
    }
}

data class OutboxItem(
    val id: String,
    val idempotencyKey: String,
    val operation: String,
    val payloadJson: String,
    val state: OutboxState,
    val attempts: Int,
    val maxAttempts: Int,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val lastErrorCode: String?,
    val nextAttemptAtEpochMs: Long?,
)

fun OutboxEntity.toItem(): OutboxItem = OutboxItem(
    id = id,
    idempotencyKey = idempotencyKey,
    operation = operation,
    payloadJson = payloadJson,
    state = runCatching { OutboxState.valueOf(state) }.getOrDefault(OutboxState.FAILED),
    attempts = attempts,
    maxAttempts = maxAttempts,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    lastErrorCode = lastErrorCode,
    nextAttemptAtEpochMs = nextAttemptAtEpochMs,
)

/**
 * Hard safety boundary for background work. Any operation that looks like trading, ordering,
 * broker access or money movement is rejected before it can enter the outbox. Payloads that
 * look like credentials are rejected too: secrets never enter the outbox.
 */
object OutboxPolicy {
    const val MAX_PAYLOAD_CHARS = 4096
    const val MAX_KEY_LENGTH = 128

    private val FORBIDDEN_TOKENS = listOf(
        "ORDER", "TRADE", "EXECUTE", "BROKER", "SUBMIT", "WITHDRAW", "TRANSFER", "PAYMENT", "LIVE", "POSITION", "CLOSE",
    )
    private val SECRET_MARKERS = listOf(
        "bearer ", "api_key", "apikey", "password", "private key", "refresh_token", "device_token", "access_token", "-----begin",
    )

    fun isForbiddenOperation(operation: String): Boolean {
        val upper = operation.uppercase()
        return FORBIDDEN_TOKENS.any { upper.contains(it) }
    }

    fun validate(operation: String, payloadJson: String): FotError? {
        if (operation.isBlank() || isForbiddenOperation(operation)) {
            return FotError.policyBlocked(
                "Operation '$operation' is blocked by the Phase 2 no-trading boundary. Queued orders and broker actions are never created.",
            )
        }
        if (OutboxOperation.fromWire(operation) == null) {
            return FotError("UNSUPPORTED_OPERATION", "Queued operation '$operation' is not supported.", ErrorCategory.VALIDATION)
        }
        if (payloadJson.isBlank() || payloadJson.length > MAX_PAYLOAD_CHARS) {
            return FotError("INVALID_PAYLOAD", "Queued payload is empty or too large.", ErrorCategory.VALIDATION)
        }
        val lower = payloadJson.lowercase()
        if (SECRET_MARKERS.any { lower.contains(it) }) {
            return FotError.policyBlocked("Queued payload appears to contain credential material. Secrets never enter the outbox.")
        }
        return null
    }

    fun isValidIdempotencyKey(key: String): Boolean = key.isNotBlank() && key.length <= MAX_KEY_LENGTH && KEY_REGEX.matches(key)

    private val KEY_REGEX = Regex("^[A-Za-z0-9._:-]+$")
}

/** Durable outbox contract with idempotent enqueue, claim, backoff retry, cancellation and recovery. */
interface OutboxRepository {
    suspend fun enqueue(
        operation: String,
        payloadJson: String,
        idempotencyKey: String,
        nowEpochMs: Long,
        maxAttempts: Int = 5,
    ): FotResult<String>

    suspend fun observeAll(): Flow<List<OutboxItem>>
    suspend fun observeByState(state: OutboxState): Flow<List<OutboxItem>>
    suspend fun getById(id: String): OutboxItem?
    suspend fun counts(): Map<OutboxState, Int>
    suspend fun claimReady(nowEpochMs: Long, limit: Int = 1): OutboxItem?
    suspend fun releaseClaim(id: String, nowEpochMs: Long): FotResult<Unit>
    suspend fun markSucceeded(id: String, nowEpochMs: Long): FotResult<Unit>
    suspend fun markFailed(
        id: String,
        errorCode: String,
        retryable: Boolean,
        nowEpochMs: Long,
        baseBackoffMs: Long = DEFAULT_BASE_BACKOFF_MS,
        maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    ): FotResult<Unit>

    suspend fun cancel(id: String, reason: String, nowEpochMs: Long): FotResult<Unit>
    suspend fun recoverStale(nowEpochMs: Long, staleAfterMs: Long = DEFAULT_STALE_AFTER_MS): Int
    suspend fun pruneCompleted(olderThanEpochMs: Long): Int

    companion object {
        const val DEFAULT_BASE_BACKOFF_MS = 30_000L
        const val DEFAULT_MAX_BACKOFF_MS = 6 * 60 * 60 * 1000L
        const val DEFAULT_STALE_AFTER_MS = 10 * 60 * 1000L
    }
}

class RoomOutboxRepository(
    private val dao: OutboxDao,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) : OutboxRepository {

    override suspend fun enqueue(
        operation: String,
        payloadJson: String,
        idempotencyKey: String,
        nowEpochMs: Long,
        maxAttempts: Int,
    ): FotResult<String> {
        if (!OutboxPolicy.isValidIdempotencyKey(idempotencyKey)) {
            return FotResult.Failure(FotError("INVALID_IDEMPOTENCY_KEY", "Idempotency key is missing or has an invalid format.", ErrorCategory.VALIDATION))
        }
        if (maxAttempts !in 1..20) {
            return FotResult.Failure(FotError("INVALID_MAX_ATTEMPTS", "maxAttempts must be between 1 and 20.", ErrorCategory.VALIDATION))
        }
        OutboxPolicy.validate(operation, payloadJson)?.let { return FotResult.Failure(it) }
        dao.findByIdempotencyKey(idempotencyKey)?.let { existing -> return FotResult.Success(existing.id) }
        val id = idGenerator()
        val entity = OutboxEntity(
            id = id,
            idempotencyKey = idempotencyKey,
            operation = operation,
            payloadJson = payloadJson,
            state = OutboxState.PENDING.name,
            attempts = 0,
            maxAttempts = maxAttempts,
            createdAtEpochMs = nowEpochMs,
            updatedAtEpochMs = nowEpochMs,
            lastErrorCode = null,
            nextAttemptAtEpochMs = nowEpochMs,
        )
        return try {
            dao.insert(entity)
            FotResult.Success(id)
        } catch (constraint: android.database.sqlite.SQLiteConstraintException) {
            // Concurrent enqueue with the same idempotency key: return the winner.
            dao.findByIdempotencyKey(idempotencyKey)?.let { FotResult.Success(it.id) }
                ?: FotResult.Failure(FotError("OUTBOX_DUPLICATE_KEY", "Outbox idempotency conflict.", ErrorCategory.UNKNOWN))
        }
    }

    override suspend fun observeAll(): Flow<List<OutboxItem>> = dao.observeAll().map { list -> list.map { it.toItem() } }

    override suspend fun observeByState(state: OutboxState): Flow<List<OutboxItem>> =
        dao.observeByState(state.name).map { list -> list.map { it.toItem() } }

    override suspend fun getById(id: String): OutboxItem? = dao.getById(id)?.toItem()

    override suspend fun counts(): Map<OutboxState, Int> = OutboxState.entries.associateWith { dao.countByState(it.name) }

    override suspend fun claimReady(nowEpochMs: Long, limit: Int): OutboxItem? {
        if (limit <= 0) return null
        val candidates = dao.readyPending(nowEpochMs, limit)
        for (candidate in candidates) {
            if (dao.claim(candidate.id, nowEpochMs) == 1) {
                return candidate.copy(state = OutboxState.IN_PROGRESS.name, updatedAtEpochMs = nowEpochMs).toItem()
            }
        }
        return null
    }

    override suspend fun releaseClaim(id: String, nowEpochMs: Long): FotResult<Unit> =
        if (dao.releaseClaim(id, nowEpochMs) == 1) FotResult.Success(Unit)
        else FotResult.Failure(FotError("OUTBOX_NOT_IN_PROGRESS", "Outbox item is not currently claimed.", ErrorCategory.VALIDATION))

    override suspend fun markSucceeded(id: String, nowEpochMs: Long): FotResult<Unit> =
        if (dao.markSucceeded(id, nowEpochMs) == 1) FotResult.Success(Unit)
        else FotResult.Failure(FotError("OUTBOX_NOT_IN_PROGRESS", "Outbox item is not currently claimed.", ErrorCategory.VALIDATION))

    override suspend fun markFailed(
        id: String,
        errorCode: String,
        retryable: Boolean,
        nowEpochMs: Long,
        baseBackoffMs: Long,
        maxBackoffMs: Long,
    ): FotResult<Unit> {
        val item = dao.getById(id)?.toItem()
            ?: return FotResult.Failure(FotError("OUTBOX_NOT_FOUND", "Outbox item was not found.", ErrorCategory.NOT_FOUND))
        if (item.state != OutboxState.IN_PROGRESS) {
            return FotResult.Failure(FotError("OUTBOX_NOT_IN_PROGRESS", "Outbox item is not currently claimed.", ErrorCategory.VALIDATION))
        }
        val attemptsAfter = item.attempts + 1
        val safeCode = errorCode.uppercase().takeIf { Regex("^[A-Z0-9_]{1,48}$").matches(it) } ?: "UNKNOWN"
        val willRetry = retryable && attemptsAfter < item.maxAttempts
        val nextAttempt = if (willRetry) {
            val exponent = (attemptsAfter - 1).coerceIn(0, 20)
            val delay = (baseBackoffMs.coerceAtLeast(1L) shl exponent).coerceAtMost(maxBackoffMs.coerceAtLeast(baseBackoffMs.coerceAtLeast(1L)))
            nowEpochMs + delay
        } else {
            null
        }
        val updated = dao.updateAfterFailure(
            id = id,
            state = if (willRetry) OutboxState.PENDING.name else OutboxState.FAILED.name,
            attempts = attemptsAfter,
            now = nowEpochMs,
            errorCode = safeCode,
            nextAttemptAtEpochMs = nextAttempt,
        )
        return if (updated == 1) FotResult.Success(Unit)
        else FotResult.Failure(FotError("OUTBOX_NOT_IN_PROGRESS", "Outbox item is not currently claimed.", ErrorCategory.VALIDATION))
    }

    override suspend fun cancel(id: String, reason: String, nowEpochMs: Long): FotResult<Unit> {
        val item = dao.getById(id)
            ?: return FotResult.Failure(FotError("OUTBOX_NOT_FOUND", "Outbox item was not found.", ErrorCategory.NOT_FOUND))
        val safeReason = reason.uppercase().takeIf { Regex("^[A-Z0-9_]{1,48}$").matches(it) } ?: "CANCELLED"
        return if (dao.cancel(id, nowEpochMs, safeReason) == 1) FotResult.Success(Unit)
        else FotResult.Failure(
            FotError("OUTBOX_NOT_CANCELLABLE", "Outbox item in state ${item.state} cannot be cancelled.", ErrorCategory.VALIDATION),
        )
    }

    override suspend fun recoverStale(nowEpochMs: Long, staleAfterMs: Long): Int {
        val staleBefore = nowEpochMs - staleAfterMs.coerceAtLeast(1L)
        val failed = dao.failStaleExhausted(nowEpochMs, staleBefore)
        val released = dao.releaseStale(nowEpochMs, staleBefore)
        return failed + released
    }

    override suspend fun pruneCompleted(olderThanEpochMs: Long): Int = dao.pruneCompleted(olderThanEpochMs)
}

/** Outcome of one outbox processing step. */
enum class ProcessOutcome { IDLE, SUCCEEDED, RETRY_SCHEDULED, FAILED }

/** Handler for one outbox operation. Must be idempotent; may be invoked again after recovery. */
fun interface OutboxHandler {
    suspend fun handle(item: OutboxItem): FotResult<Unit>
}

/**
 * Single-step outbox processor. Claims one ready item, runs its handler and records the result
 * with backoff. On coroutine cancellation during handling, the claim is released so another run
 * can retry it later; the attempt counter is not consumed by cancellation.
 */
class OutboxProcessor(
    private val repository: OutboxRepository,
    private val handlers: Map<String, OutboxHandler>,
    private val clock: FotClock = SystemClock,
) {
    suspend fun processNext(): ProcessOutcome {
        val item = repository.claimReady(clock.nowEpochMs(), 1) ?: return ProcessOutcome.IDLE
        val handler = handlers[item.operation]
        if (handler == null) {
            repository.markFailed(item.id, "NO_HANDLER", retryable = false, nowEpochMs = clock.nowEpochMs())
            return ProcessOutcome.FAILED
        }
        return try {
            when (val result = handler.handle(item)) {
                is FotResult.Success -> {
                    repository.markSucceeded(item.id, clock.nowEpochMs())
                    ProcessOutcome.SUCCEEDED
                }
                is FotResult.Failure -> {
                    repository.markFailed(item.id, result.error.code, result.error.retryable, clock.nowEpochMs())
                    if (result.error.retryable) ProcessOutcome.RETRY_SCHEDULED else ProcessOutcome.FAILED
                }
            }
        } catch (cancelled: CancellationException) {
            repository.releaseClaim(item.id, clock.nowEpochMs())
            throw cancelled
        } catch (t: Throwable) {
            repository.markFailed(item.id, "HANDLER_EXCEPTION", retryable = true, nowEpochMs = clock.nowEpochMs())
            ProcessOutcome.RETRY_SCHEDULED
        }
    }

    /** Housekeeping before processing: recovers items stuck IN_PROGRESS after a process death. */
    suspend fun recoverAndProcessNext(): ProcessOutcome {
        repository.recoverStale(clock.nowEpochMs())
        return processNext()
    }
}
