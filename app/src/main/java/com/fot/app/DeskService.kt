package com.fot.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fot.feature.autonomous.DeskController
import java.text.DateFormat
import java.util.Date

/**
 * Keeps the paper desk going while the app is closed, with a notification that stays as long as it runs. It does
 * nothing between two candles: an alarm wakes the phone when the next one has ended. When Android ends the service
 * all the same, [DeskWorker] or the next start of the app takes the missed candles in, and no trade is lost.
 */
class DeskService : Service() {
    private val desk: DeskController by lazy { FotControllers.shared(applicationContext).autonomous.desk }
    private var following = false
    private var nextMs: Long? = null

    /** The owner can let the desk wait for the charger. */
    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = wake()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android wants the notification at once, whatever the reason for the start was.
        if (!show()) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == STOP) { desk.stopEverything(); end(); return START_NOT_STICKY }
        if (following) wake() else begin()
        return START_STICKY
    }

    private fun begin() {
        following = true
        ContextCompat.registerReceiver(this, power, IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        desk.whenOpen { wanted ->
            if (!wanted) end() else if (following) {
                val lock = lock()
                desk.follow { at -> if (following) { setAlarm(at); nextMs = at; show() }; lock.release() }
            }
        }
    }

    /** Looks for new candles. The phone stays awake until that is done. */
    private fun wake() {
        val lock = lock()
        desk.wake { lock.release() }
    }

    /** Held for one look, and never longer than [LOOK_MS]. Releasing it twice does no harm. */
    private fun lock(): PowerManager.WakeLock = getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fot:paper-desk").apply { setReferenceCounted(false); acquire(LOOK_MS) }

    private fun setAlarm(atMs: Long?) {
        val alarms = getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getService(this, 1, Intent(this, DeskService::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (atMs == null) alarms.cancel(intent) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, intent)
    }

    private fun end() {
        if (following) { following = false; desk.follow(null); unregisterReceiver(power) }
        setAlarm(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (following) { following = false; desk.follow(null); unregisterReceiver(power) }
        setAlarm(null)
        super.onDestroy()
    }

    /** False when Android does not allow the service now. The desk then goes on when the app is opened. */
    private fun show(): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION, notification(), type)
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "The desk cannot run in the background now", e)
        false
    }

    private fun notification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Paper desk", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while the paper desk runs with the app closed."; setShowBadge(false) },
        )
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 3, Intent(this, DeskService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val next = desk.waiting ?: nextMs?.let { "Next look at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))}" }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("FOT paper desk, simulated only")
            .setContentText(listOfNotNull(desk.line(), next).joinToString(" · "))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop everything", stop)
            .build()
    }

    companion object {
        const val STOP = "com.fot.app.desk.STOP"
        const val CHANNEL = "paper-desk"
        const val NOTIFICATION = 41
        private const val LOOK_MS = 3 * 60_000L
        private const val TAG = "FotDesk"

        /** Starts or ends the service. False when Android does not allow a start now, for example with the app closed. */
        fun run(context: Context, on: Boolean): Boolean {
            val intent = Intent(context, DeskService::class.java)
            return try {
                if (on) ContextCompat.startForegroundService(context, intent) else context.stopService(intent)
                true
            } catch (e: RuntimeException) {
                Log.w(TAG, "The desk cannot run in the background now", e)
                false
            }
        }
    }
}

/** After the phone was switched on, or the app was updated, the desk goes on if the owner had let it run in the background. */
class DeskStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val held = goAsync()
        FotControllers.shared(context.applicationContext).autonomous.desk.whenOpen { wanted ->
            if (wanted) DeskService.run(context.applicationContext, true)
            held.finish()
        }
    }
}
