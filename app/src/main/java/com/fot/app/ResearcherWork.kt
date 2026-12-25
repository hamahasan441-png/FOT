package com.fot.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Wakes the researcher about once an hour. It decides by itself whether it is night and what is left of its limits.
 * Android gives a worker about ten minutes. A mission that needs longer is finished by [MissionWorker] or in the next hour.
 */
class ResearcherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val researcher = withContext(Dispatchers.Main) { FotControllers.shared(applicationContext).autonomous.researcher }
        CompletableDeferred<Unit>().also { done -> researcher.wake { done.complete(Unit) } }.await()
        return Result.success()
    }
}

object ResearcherWork {
    const val NAME = "fot-researcher"

    fun request(onlyCharging: Boolean) = PeriodicWorkRequestBuilder<ResearcherWorker>(1, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).setRequiresCharging(onlyCharging).build())
        .build()

    fun schedule(context: Context, on: Boolean, onlyCharging: Boolean) {
        val work = WorkManager.getInstance(context)
        if (on) work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request(onlyCharging)) else work.cancelUniqueWork(NAME)
    }
}
