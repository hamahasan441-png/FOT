package com.fot.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * The second line of the paper desk. Some phones end every app that is not open, also one with a notification.
 * About once an hour this takes the missed candles in and tries to start [DeskService] again.
 */
class DeskWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val desk = withContext(Dispatchers.Main) { FotControllers.shared(applicationContext).autonomous.desk }
        val wanted = CompletableDeferred<Boolean>().also { answer -> desk.whenOpen { answer.complete(it) } }.await()
        if (!wanted) return Result.success()
        if (!desk.followed) DeskService.run(applicationContext, true)
        CompletableDeferred<Unit>().also { done -> desk.wake { done.complete(Unit) } }.await()
        return Result.success()
    }
}

object DeskWork {
    const val NAME = "fot-paper-desk"

    fun request() = PeriodicWorkRequestBuilder<DeskWorker>(1, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(1, TimeUnit.HOURS)
        .build()

    fun schedule(context: Context, on: Boolean) {
        val work = WorkManager.getInstance(context)
        if (on) work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request()) else work.cancelUniqueWork(NAME)
    }
}
