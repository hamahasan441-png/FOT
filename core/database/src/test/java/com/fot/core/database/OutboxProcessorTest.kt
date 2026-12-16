package com.fot.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.testing.TestListenableWorkerBuilder
import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.database.work.FotWorkManagerConfig
import com.fot.core.database.work.OutboxWorker
import com.fot.core.database.work.OutboxWorkerDependencies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class TestClock(var now: Long) : FotClock {
    override fun nowEpochMs(): Long = now
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OutboxProcessorTest {
    private lateinit var context: Context
    private lateinit var db: FotDatabase
    private lateinit var repository: RoomOutboxRepository
    private val clock = TestClock(1_000_000L)
    private val payload = """{"installId":"inst_0123456789abcdef0123456789abcdef"}"""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = FotDatabase.inMemory(context)
        var counter = 0
        repository = RoomOutboxRepository(db.outboxDao()) { "proc-${++counter}" }
    }

    @After
    fun tearDown() {
        OutboxWorkerDependencies.processorProvider = null
        db.close()
    }

    private var keyCounter = 0

    private suspend fun enqueue(maxAttempts: Int = 5): String =
        (repository.enqueue("REGISTER_INSTALLATION", payload, "key-${++keyCounter}", clock.now, maxAttempts) as FotResult.Success).value

    @Test
    fun processor_is_idle_when_empty_then_succeeds_and_retries_with_backoff() = runBlocking {
        var response: () -> FotResult<Unit> = { FotResult.Success(Unit) }
        var handled = 0
        val processor = OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { handled++; response() }),
            clock = clock,
        )
        assertEquals(ProcessOutcome.IDLE, processor.processNext())
        val id = enqueue()

        response = { FotResult.Failure(FotError("OFFLINE", "No network.", ErrorCategory.OFFLINE, retryable = true)) }
        assertEquals(ProcessOutcome.RETRY_SCHEDULED, processor.processNext())
        val afterFail = repository.getById(id)!!
        assertEquals(OutboxState.PENDING, afterFail.state)
        assertEquals(1, afterFail.attempts)
        assertEquals("OFFLINE", afterFail.lastErrorCode)
        assertEquals(clock.now + 30_000L, afterFail.nextAttemptAtEpochMs)

        // Not yet due: idle, handler not invoked again.
        assertEquals(ProcessOutcome.IDLE, processor.processNext())
        assertEquals(1, handled)

        clock.now += 30_000L
        response = { FotResult.Success(Unit) }
        assertEquals(ProcessOutcome.SUCCEEDED, processor.processNext())
        val done = repository.getById(id)!!
        assertEquals(OutboxState.SUCCEEDED, done.state)
        assertEquals(1, done.attempts)
        assertEquals(2, handled)
        assertEquals(ProcessOutcome.IDLE, processor.processNext())
    }

    @Test
    fun processor_marks_non_retryable_failure_and_missing_handler_as_failed() = runBlocking {
        val failingProcessor = OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { FotResult.Failure(FotError("VALIDATION_ERROR", "Invalid.", ErrorCategory.VALIDATION)) }),
            clock = clock,
        )
        val id = enqueue()
        assertEquals(ProcessOutcome.FAILED, failingProcessor.processNext())
        val item = repository.getById(id)!!
        assertEquals(OutboxState.FAILED, item.state)
        assertEquals(1, item.attempts)
        assertEquals("VALIDATION_ERROR", item.lastErrorCode)
        assertNull(item.nextAttemptAtEpochMs)

        val noHandlerProcessor = OutboxProcessor(repository = repository, handlers = emptyMap(), clock = clock)
        val id2 = enqueue()
        assertEquals(ProcessOutcome.FAILED, noHandlerProcessor.processNext())
        val item2 = repository.getById(id2)!!
        assertEquals(OutboxState.FAILED, item2.state)
        assertEquals("NO_HANDLER", item2.lastErrorCode)
    }

    @Test
    fun handler_exception_is_retryable_but_cancellation_releases_the_claim_without_an_attempt() = runBlocking {
        val id = enqueue()
        OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { throw IllegalStateException("boom") }),
            clock = clock,
        )
        assertEquals(ProcessOutcome.RETRY_SCHEDULED, OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { throw IllegalStateException("boom") }),
            clock = clock,
        ).processNext())
        val afterException = repository.getById(id)!!
        assertEquals(OutboxState.PENDING, afterException.state)
        assertEquals(1, afterException.attempts)
        assertEquals("HANDLER_EXCEPTION", afterException.lastErrorCode)

        clock.now += 30_000L
        val cancelledProcessor = OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { throw CancellationException("worker stopped") }),
            clock = clock,
        )
        val caught = runCatching { cancelledProcessor.processNext() }
        assertTrue(caught.exceptionOrNull() is CancellationException)
        val afterCancel = repository.getById(id)!!
        assertEquals("Claim must be released on cancellation", OutboxState.PENDING, afterCancel.state)
        assertEquals("Cancellation must not consume an attempt", 1, afterCancel.attempts)

        // Item can be processed again immediately.
        val successProcessor = OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { FotResult.Success(Unit) }),
            clock = clock,
        )
        assertEquals(ProcessOutcome.SUCCEEDED, successProcessor.processNext())
        assertEquals(OutboxState.SUCCEEDED, repository.getById(id)!!.state)
    }

    @Test
    fun processor_recovers_stale_claims_before_processing() = runBlocking {
        val id = enqueue()
        assertEquals(id, repository.claimReady(clock.now)!!.id)
        clock.now += 11 * 60_000L
        val processor = OutboxProcessor(
            repository = repository,
            handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { FotResult.Success(Unit) }),
            clock = clock,
        )
        assertEquals(ProcessOutcome.SUCCEEDED, processor.recoverAndProcessNext())
        val item = repository.getById(id)!!
        assertEquals(OutboxState.SUCCEEDED, item.state)
        assertEquals(1, item.attempts)
    }

    @Test
    fun worker_returns_success_idle_retry_and_failure_without_app_class_cast() = runBlocking {
        val id = enqueue()
        // Not wired -> terminal failure with diagnostic code.
        val unwired = TestListenableWorkerBuilder<OutboxWorker>(context).build()
        val unwiredResult = unwired.doWork()
        assertTrue(unwiredResult is ListenableWorker.Result.Failure)
        assertEquals("OUTBOX_PROCESSOR_NOT_WIRED", unwiredResult.outputData.getString(OutboxWorker.ERROR_KEY))

        // Retryable failure -> Result.retry().
        OutboxWorkerDependencies.processorProvider = {
            OutboxProcessor(
                repository = repository,
                handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler {
                    FotResult.Failure(FotError("OFFLINE", "offline", ErrorCategory.OFFLINE, retryable = true))
                }),
                clock = clock,
            )
        }
        val retryResult = TestListenableWorkerBuilder<OutboxWorker>(context).build().doWork()
        assertTrue(retryResult is ListenableWorker.Result.Retry)

        // Advance past backoff and process with a successful handler.
        clock.now += 30_000L
        OutboxWorkerDependencies.processorProvider = {
            OutboxProcessor(
                repository = repository,
                handlers = mapOf("REGISTER_INSTALLATION" to OutboxHandler { FotResult.Success(Unit) }),
                clock = clock,
            )
        }
        val successResult = TestListenableWorkerBuilder<OutboxWorker>(context).build().doWork()
        assertTrue(successResult is ListenableWorker.Result.Success)
        assertEquals(OutboxState.SUCCEEDED, repository.getById(id)!!.state)

        // Empty queue -> idle -> success.
        val idleResult = TestListenableWorkerBuilder<OutboxWorker>(context).build().doWork()
        assertTrue(idleResult is ListenableWorker.Result.Success)
        assertNotNull(FotWorkManagerConfig.configuration())
    }

    @Test
    fun work_manager_constraints_require_network() {
        val constraints = FotWorkManagerConfig.constraints()
        assertEquals(NetworkType.CONNECTED, constraints.requiredNetworkType)
        assertEquals(15L, OutboxWorker.PERIOD_MINUTES)
        assertEquals(30L, OutboxWorker.BACKOFF_SECONDS)
        assertEquals("outbox_error", OutboxWorker.ERROR_KEY)
        assertEquals("fot-outbox-flush", OutboxWorker.UNIQUE_PERIODIC_NAME)
    }
}
