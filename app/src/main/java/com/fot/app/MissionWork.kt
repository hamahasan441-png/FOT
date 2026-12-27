package com.fot.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import androidx.work.WorkerParameters
import com.fot.feature.autonomous.directConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Keeps the app alive for a research mission that the owner started, and goes on with it when Android
 * ended the app. The mission itself runs in [FotControllers] and saves every step. Android gives a
 * worker about ten minutes and starts it again later; the mission then goes on where it was.
 */
class MissionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val research = withContext(Dispatchers.Main) { FotControllers.shared(applicationContext).autonomous }
        if (!research.power.rules.inBackground) return Result.success()
        inputData.getString(SCHEDULED_ID)?.let { id ->
            val start = withContext(Dispatchers.IO) { research.scheduledStart(id) } ?: return Result.success()
            if (start > System.currentTimeMillis()) return Result.retry()
        }
        val ask = directConnection(applicationContext, research).mission
        while (withContext(Dispatchers.IO) { research.resumeMission(ask) }) {
            // The phone needs a rest. Waiting here would only keep it awake.
            if (research.missionWaiting) return Result.retry()
            delay(CHECK_MS)
        }
        return Result.success()
    }

    companion object {
        const val SCHEDULED_ID = "scheduledMission"
        const val NAME = "fot-research-mission"
        const val CHECK_MS = 2_000L
        const val RETRY_MINUTES = 15L
    }
}

object MissionWork {
    fun request(needsNetwork: Boolean, id: String? = null, delayMs: Long = 0L) = OneTimeWorkRequestBuilder<MissionWorker>()
        .apply {
            if (id != null) {
                setInputData(workDataOf(MissionWorker.SCHEDULED_ID to id))
                setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            }
        }
        .setConstraints(
            Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true)
                .setRequiredNetworkType(if (needsNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build(),
        )
        .setBackoffCriteria(BackoffPolicy.LINEAR, MissionWorker.RETRY_MINUTES, TimeUnit.MINUTES)
        .build()

    fun scheduleStart(context: Context, id: String, atMs: Long, needsNetwork: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork("${MissionWorker.NAME}-$id", ExistingWorkPolicy.KEEP,
            request(needsNetwork, id, atMs - System.currentTimeMillis()))
    }

    fun schedule(context: Context, needsNetwork: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork(MissionWorker.NAME, ExistingWorkPolicy.KEEP, request(needsNetwork))
    }
}
