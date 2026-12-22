package com.fot.core.database.work

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.fot.core.database.OutboxProcessor
import com.fot.core.database.ProcessOutcome
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Application-level wiring for background work. The app sets [processorProvider] in
 * Application.onCreate; no Context cast to an app class is needed inside this module.
 */
object OutboxWorkerDependencies {
    @Volatile
    var processorProvider: ((Context) -> OutboxProcessor)? = null
}

/**
 * WorkManager worker that processes at most one outbox item per run. Only safe, non-trading
 * operations can exist in the outbox (enforced by OutboxPolicy), so reconnect never triggers
 * order execution. Retryable failures use WorkManager exponential backoff; terminal failures end
 * the run and remain visible in diagnostics.
 */
class OutboxWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val processor = OutboxWorkerDependencies.processorProvider?.invoke(applicationContext)
            ?: return Result.failure(workDataOf(ERROR_KEY to "OUTBOX_PROCESSOR_NOT_WIRED"))
        return try {
            when (processor.recoverAndProcessNext()) {
                ProcessOutcome.IDLE, ProcessOutcome.SUCCEEDED, ProcessOutcome.FAILED -> Result.success()
                ProcessOutcome.RETRY_SCHEDULED -> Result.retry()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Result.retry()
        }
    }

    companion object {
        const val ERROR_KEY = "outbox_error"
        const val UNIQUE_PERIODIC_NAME = "fot-outbox-flush"
        const val UNIQUE_IMMEDIATE_NAME = "fot-outbox-flush-once"
        const val PERIOD_MINUTES = 15L
        const val BACKOFF_SECONDS = 30L
    }
}

/** WorkManager configuration requirement: network-connected, exponential backoff starting at 30s. */
object FotWorkManagerConfig {
    fun configuration(): Configuration = Configuration.Builder()
        .setMinimumLoggingLevel(Log.INFO)
        .build()

    fun constraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()
}

/** Schedules the outbox flush. Periodic work is unique and KEEP so re-scheduling is harmless. */
class OutboxWorkScheduler(private val context: Context) {
    fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<OutboxWorker>(OutboxWorker.PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(FotWorkManagerConfig.constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, OutboxWorker.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            OutboxWorker.UNIQUE_PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueImmediate() {
        val request = OneTimeWorkRequestBuilder<OutboxWorker>()
            .setConstraints(FotWorkManagerConfig.constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, OutboxWorker.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            OutboxWorker.UNIQUE_IMMEDIATE_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /**
     * Without an approved backend nothing new enters the outbox while the app is closed, so a run every
     * 15 minutes only wakes the phone. An item that must be tried again keeps its own retry.
     */
    fun stopPeriodic() {
        WorkManager.getInstance(context).cancelUniqueWork(OutboxWorker.UNIQUE_PERIODIC_NAME)
    }

    fun cancelAll() {
        WorkManager.getInstance(context).cancelUniqueWork(OutboxWorker.UNIQUE_PERIODIC_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(OutboxWorker.UNIQUE_IMMEDIATE_NAME)
    }
}
