package com.fot.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.database.entity.OutboxEntity

private class MutableClock(var now: Long) : FotClock {
    override fun nowEpochMs(): Long = now
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OutboxRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: FotDatabase
    private lateinit var repository: RoomOutboxRepository
    private var idCounter = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = FotDatabase.inMemory(context)
        repository = RoomOutboxRepository(db.outboxDao()) { "out-${++idCounter}" }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val validPayload = """{"installId":"inst_0123456789abcdef0123456789abcdef"}"""

    @Test
    fun enqueue_is_idempotent_by_key_and_persists_pending_item() = runBlocking {
        val first = repository.enqueue(OutboxOperation.REGISTER_INSTALLATION.wireName, validPayload, "register:inst_1", 1_000L)
        val second = repository.enqueue(OutboxOperation.REGISTER_INSTALLATION.wireName, validPayload, "register:inst_1", 2_000L)
        assertTrue(first is FotResult.Success)
        assertTrue(second is FotResult.Success)
        val firstId = (first as FotResult.Success).value
        assertEquals(firstId, (second as FotResult.Success).value)
        val items = repository.observeAll().first()
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals(OutboxState.PENDING, item.state)
        assertEquals(0, item.attempts)
        assertEquals(5, item.maxAttempts)
        assertEquals(1_000L, item.createdAtEpochMs)
        assertEquals(OutboxState.PENDING to 1, repository.counts().entries.first { it.key == OutboxState.PENDING }.toPair())
    }

    @Test
    fun database_unique_index_enforces_idempotency_even_for_direct_inserts() = runBlocking {
        val entity = OutboxEntity(
            id = "raw-1",
            idempotencyKey = "dup-key",
            operation = "REGISTER_INSTALLATION",
            payloadJson = validPayload,
            state = "PENDING",
            createdAtEpochMs = 1L,
            updatedAtEpochMs = 1L,
        )
        db.outboxDao().insert(entity)
        val duplicate = runCatching { db.outboxDao().insert(entity.copy(id = "raw-2")) }
        assertTrue(duplicate.isFailure)
        assertTrue(duplicate.exceptionOrNull() is SQLiteConstraintException)
    }

    @Test
    fun outbox_policy_blocks_orders_trading_broker_and_live_operations() = runBlocking {
        val forbidden = listOf(
            "SUBMIT_VIRTUAL_ORDER",
            "EXECUTE_TRADE",
            "BROKER_ORDER",
            "PLACE_ORDER",
            "WITHDRAW_FUNDS",
            "LIVE_EXECUTION",
            "CLOSE_POSITION",
            "transfer_money",
        )
        forbidden.forEach { operation ->
            assertTrue("$operation must be forbidden", OutboxPolicy.isForbiddenOperation(operation))
            val result = repository.enqueue(operation, validPayload, "key-${operation.lowercase()}", 1_000L)
            assertTrue(result is FotResult.Failure)
            val error = (result as FotResult.Failure).error
            assertEquals(ErrorCategory.BLOCKED_BY_POLICY, error.category)
            assertEquals("BLOCKED_BY_POLICY", error.code)
            assertFalse(error.retryable)
        }
        assertEquals(0, repository.observeAll().first().size)
        assertTrue(repository.counts().values.all { it == 0 })
        // The only operations that may enter the outbox contain no trading vocabulary.
        OutboxOperation.entries.forEach { op ->
            assertFalse("Operation ${op.wireName} must pass the policy gate", OutboxPolicy.isForbiddenOperation(op.wireName))
            assertNull(OutboxPolicy.validate(op.wireName, validPayload))
        }
    }

    @Test
    fun outbox_policy_rejects_unknown_operations_secret_payloads_and_bad_keys() {
        assertEquals("UNSUPPORTED_OPERATION", OutboxPolicy.validate("SYNC_WATCHLIST", validPayload)!!.code)
        assertEquals("INVALID_PAYLOAD", OutboxPolicy.validate("REGISTER_INSTALLATION", " ")!!.code)
        assertEquals("INVALID_PAYLOAD", OutboxPolicy.validate("REGISTER_INSTALLATION", "x".repeat(5000))!!.code)
        val secretPayloads = listOf(
            """{"authorization":"Bearer abc.def.ghi"}""",
            """{"api_key":"sk-live-1234567890"}""",
            """{"password":"hunter2"}""",
            """{"refresh_token":"ref_123"}""",
            """{"pem":"-----BEGIN PRIVATE KEY-----"}""",
        )
        secretPayloads.forEach { payload ->
            val error = OutboxPolicy.validate("REGISTER_INSTALLATION", payload)
            assertNotNull(error)
            assertEquals("BLOCKED_BY_POLICY", error!!.code)
        }
        assertFalse(OutboxPolicy.isValidIdempotencyKey(""))
        assertFalse(OutboxPolicy.isValidIdempotencyKey("has spaces"))
        assertFalse(OutboxPolicy.isValidIdempotencyKey("x".repeat(129)))
        assertTrue(OutboxPolicy.isValidIdempotencyKey("register:inst_1-2026.12"))
    }

    @Test
    fun enqueue_rejects_invalid_arguments() = runBlocking {
        assertEquals("INVALID_IDEMPOTENCY_KEY", (repository.enqueue("REGISTER_INSTALLATION", validPayload, "bad key", 1L) as FotResult.Failure).error.code)
        assertEquals("INVALID_MAX_ATTEMPTS", (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-1", 1L, maxAttempts = 0) as FotResult.Failure).error.code)
        assertEquals("INVALID_MAX_ATTEMPTS", (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-1", 1L, maxAttempts = 21) as FotResult.Failure).error.code)
        assertEquals(0, repository.observeAll().first().size)
    }

    @Test
    fun claim_succeed_and_backoff_retry_until_success() = runBlocking {
        val id = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-a", 1_000L) as FotResult.Success).value
        val claimed = repository.claimReady(1_000L)
        assertNotNull(claimed)
        assertEquals(id, claimed!!.id)
        assertEquals(OutboxState.IN_PROGRESS, claimed.state)
        assertNull("Second claim must not return an in-progress item", repository.claimReady(1_000L))
        assertEquals(OutboxState.IN_PROGRESS, repository.getById(id)!!.state)

        // Retryable failure: attempts=1, backoff = 30s.
        assertTrue(repository.markFailed(id, "OFFLINE", retryable = true, nowEpochMs = 1_000L) is FotResult.Success)
        val afterFirst = repository.getById(id)!!
        assertEquals(OutboxState.PENDING, afterFirst.state)
        assertEquals(1, afterFirst.attempts)
        assertEquals("OFFLINE", afterFirst.lastErrorCode)
        assertEquals(1_000L + 30_000L, afterFirst.nextAttemptAtEpochMs)
        assertNull("Backoff has not elapsed", repository.claimReady(1_000L + 29_999L))
        val secondClaim = repository.claimReady(1_000L + 30_000L)!!
        assertEquals(OutboxState.IN_PROGRESS, secondClaim.state)

        // Retryable failure again: attempts=2, backoff doubles to 60s.
        repository.markFailed(id, "TIMEOUT", retryable = true, nowEpochMs = 31_000L + 0L)
        val afterSecond = repository.getById(id)!!
        assertEquals(OutboxState.PENDING, afterSecond.state)
        assertEquals(2, afterSecond.attempts)
        assertEquals(31_000L + 60_000L, afterSecond.nextAttemptAtEpochMs)
        assertNull(repository.claimReady(31_000L + 59_000L))
        repository.claimReady(31_000L + 60_000L)!!

        // Success clears error and keeps attempt count.
        assertTrue(repository.markSucceeded(id, 95_000L) is FotResult.Success)
        val done = repository.getById(id)!!
        assertEquals(OutboxState.SUCCEEDED, done.state)
        assertEquals(2, done.attempts)
        assertNull(done.lastErrorCode)
        assertNull(done.nextAttemptAtEpochMs)
        assertEquals(OutboxState.SUCCEEDED, repository.observeByState(OutboxState.SUCCEEDED).first().single().state)
        assertEquals("OUTBOX_NOT_IN_PROGRESS", (repository.markSucceeded(id, 96_000L) as FotResult.Failure).error.code)
    }

    @Test
    fun non_retryable_failure_is_terminal_and_retry_exhaustion_marks_failed() = runBlocking {
        val idA = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-a", 1_000L) as FotResult.Success).value
        repository.claimReady(1_000L)
        repository.markFailed(idA, "VALIDATION_ERROR", retryable = false, nowEpochMs = 2_000L)
        val failedA = repository.getById(idA)!!
        assertEquals(OutboxState.FAILED, failedA.state)
        assertEquals(1, failedA.attempts)
        assertEquals("VALIDATION_ERROR", failedA.lastErrorCode)
        assertNull(failedA.nextAttemptAtEpochMs)

        val idB = (repository.enqueue("REFRESH_REGISTRATION", validPayload, "key-b", 2_000L, maxAttempts = 2) as FotResult.Success).value
        repository.claimReady(2_000L)
        repository.markFailed(idB, "rate_limited", retryable = true, nowEpochMs = 2_000L)
        assertEquals(OutboxState.PENDING, repository.getById(idB)!!.state)
        repository.claimReady(2_000L + 30_000L)
        repository.markFailed(idB, "rate_limited", retryable = true, nowEpochMs = 32_000L)
        val failedB = repository.getById(idB)!!
        assertEquals(OutboxState.FAILED, failedB.state)
        assertEquals(2, failedB.attempts)
        assertEquals("RATE_LIMITED", failedB.lastErrorCode)
        assertNull(failedB.nextAttemptAtEpochMs)
        assertEquals(0, repository.counts().getValue(OutboxState.PENDING))
    }

    @Test
    fun backoff_is_capped_at_maximum() = runBlocking {
        val id = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-cap", 1_000L, maxAttempts = 20) as FotResult.Success).value
        repository.claimReady(1_000L)
        var now = 1_000L
        var lastDelay = 0L
        repeat(10) {
            repository.markFailed(id, "OFFLINE", retryable = true, nowEpochMs = now, baseBackoffMs = 10_000L, maxBackoffMs = 60_000L)
            val item = repository.getById(id)!!
            val delay = item.nextAttemptAtEpochMs!! - now
            lastDelay = delay
            now = item.nextAttemptAtEpochMs!!
            repository.claimReady(now)
        }
        assertEquals(60_000L, lastDelay)
    }

    @Test
    fun cancel_is_allowed_only_for_pending_or_failed_items() = runBlocking {
        val pendingId = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-p", 1_000L) as FotResult.Success).value
        assertTrue(repository.cancel(pendingId, "user_cancelled", 2_000L) is FotResult.Success)
        val cancelled = repository.getById(pendingId)!!
        assertEquals(OutboxState.CANCELLED, cancelled.state)
        assertEquals("USER_CANCELLED", cancelled.lastErrorCode)
        val again = repository.cancel(pendingId, "again", 3_000L)
        assertTrue(again is FotResult.Failure)
        assertEquals("OUTBOX_NOT_CANCELLABLE", (again as FotResult.Failure).error.code)
        assertEquals("OUTBOX_NOT_FOUND", (repository.cancel("missing", "x", 1L) as FotResult.Failure).error.code)

        val runningId = (repository.enqueue("REFRESH_REGISTRATION", validPayload, "key-r", 1_000L) as FotResult.Success).value
        repository.claimReady(1_000L)
        assertTrue(repository.cancel(runningId, "too_late", 2_000L) is FotResult.Failure)
    }

    @Test
    fun stale_in_progress_items_recover_or_fail_when_exhausted() = runBlocking {
        val id = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-stale", 1_000L, maxAttempts = 3) as FotResult.Success).value
        repository.claimReady(1_000L)
        assertEquals(OutboxState.IN_PROGRESS, repository.getById(id)!!.state)
        assertEquals(0, repository.recoverStale(1_000L + 5 * 60_000L, staleAfterMs = 10 * 60_000L))
        val now = 1_000L + 11 * 60_000L
        assertEquals(1, repository.recoverStale(now, staleAfterMs = 10 * 60_000L))
        val recovered = repository.getById(id)!!
        assertEquals(OutboxState.PENDING, recovered.state)
        assertEquals(1, recovered.attempts)
        assertEquals(now, recovered.nextAttemptAtEpochMs)

        // Exhausted item fails instead of looping forever.
        val exhausted = (repository.enqueue("REFRESH_REGISTRATION", validPayload, "key-exhaust", 1_000L, maxAttempts = 1) as FotResult.Success).value
        repository.claimReady(1_000L)
        assertEquals(1, repository.recoverStale(1_000L + 11 * 60_000L, staleAfterMs = 10 * 60_000L))
        val failed = repository.getById(exhausted)!!
        assertEquals(OutboxState.FAILED, failed.state)
        assertEquals("STALE_IN_PROGRESS", failed.lastErrorCode)
        assertNull(failed.nextAttemptAtEpochMs)
    }

    @Test
    fun prune_removes_only_old_completed_items() = runBlocking {
        val oldId = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-old", 1_000L) as FotResult.Success).value
        repository.claimReady(1_000L)
        repository.markSucceeded(oldId, 1_000L)
        val keepId = (repository.enqueue("REGISTER_INSTALLATION", validPayload, "key-keep", 100_000_000L) as FotResult.Success).value
        repository.claimReady(100_000_000L)
        repository.markSucceeded(keepId, 100_000_000L)
        val pendingId = (repository.enqueue("REFRESH_REGISTRATION", validPayload, "key-pending", 1_000L) as FotResult.Success).value
        assertEquals(1, repository.pruneCompleted(olderThanEpochMs = 50_000_000L))
        assertNotNull(repository.getById(keepId))
        assertNotNull(repository.getById(pendingId))
        assertEquals(0, repository.getById(oldId)?.let { 1 } ?: 0)
        assertNotEquals(oldId, keepId)
    }
}
