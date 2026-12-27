package com.fot.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fot.feature.autonomous.AlertKind
import com.fot.feature.autonomous.OwnerAlert
import com.fot.feature.autonomous.OwnerAlerts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Looks for new confirmed signals of the watched markets while the app is closed. It asks a market only when a bar has ended. */
class AlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val alerts = withContext(Dispatchers.Main) { FotControllers.shared(applicationContext).autonomous.alerts }
        CompletableDeferred<Unit>().also { done -> alerts.look { done.complete(Unit) } }.await()
        return Result.success()
    }
}

object AlertWork {
    const val NAME = "fot-alerts"

    fun request() = PeriodicWorkRequestBuilder<AlertWorker>(OwnerAlerts.MIN_MINUTES.toLong(), TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()

    fun schedule(context: Context, on: Boolean) {
        val work = WorkManager.getInstance(context)
        if (on) work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request()) else work.cancelUniqueWork(NAME)
    }
}

/** Shows the messages of [OwnerAlerts]. On a locked screen they say only that there is something new. */
internal object AlertPoster {
    const val SIGNALS = "signals"
    const val MISSIONS = "missions"
    const val NOTIFICATION = 42
    const val KIND = "com.fot.app.alert.KIND"
    const val ID = "com.fot.app.alert.ID"
    const val SYMBOL = "com.fot.app.alert.SYMBOL"
    const val TIMEFRAME = "com.fot.app.alert.TIMEFRAME"

    /** False when Android does not show it. */
    fun post(context: Context, alert: OwnerAlert): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val signal = alert.kind != AlertKind.MISSION
        val channel = if (signal) SIGNALS else MISSIONS
        if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, if (signal) "New signals" else "Finished research", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = if (signal) "Confirmed signals of the markets that you watch." else "Long research that ended while FOT was closed."
            },
        )
        // The ID of the alert makes each intent its own, so an older message still opens its own signal.
        val open = PendingIntent.getActivity(context, alert.id.hashCode(), Intent(context, MainActivity::class.java).setAction("alert:${alert.id}").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(KIND, alert.kind.name).putExtra(ID, alert.id).putExtra(SYMBOL, alert.symbol).putExtra(TIMEFRAME, alert.timeframe), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun builder() = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_launcher_monochrome).setContentIntent(open).setAutoCancel(true)
        val hidden: Notification = builder().setContentTitle(if (signal) "FOT has a new signal" else "FOT has finished research").build()
        val shown = builder().setContentTitle(alert.title).setContentText(alert.text).setStyle(NotificationCompat.BigTextStyle().bigText(alert.text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(hidden).setOnlyAlertOnce(true).build()
        // The same alert has the same tag, so Android can never show it twice.
        manager.notify(alert.id, NOTIFICATION, shown)
        return true
    }

    /** Hands a tapped message to the app. Whatever does not name a message of FOT is left alone. */
    fun tapped(intent: Intent?, alerts: OwnerAlerts) {
        val kind = AlertKind.entries.firstOrNull { it.name == intent?.getStringExtra(KIND) } ?: return
        alerts.open(kind, intent?.getStringExtra(ID) ?: return, intent.getStringExtra(SYMBOL).orEmpty(), intent.getStringExtra(TIMEFRAME).orEmpty())
        intent.removeExtra(KIND)
    }
}
