package com.fot.app

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.work.Configuration
import com.fot.core.autonomous.execution.PointInTimeGuard
import com.fot.core.common.format.EnumLabels
import com.fot.core.common.noted
import com.fot.core.database.work.FotWorkManagerConfig
import com.fot.core.database.work.OutboxWorkerDependencies
import com.fot.core.designsystem.perf.FotPerfTrace
import com.fot.core.p23.backup.RestoreOutcome
import java.io.File

/**
 * FOT application entry point. Owns the manual DI container and supplies WorkManager
 * configuration (network-connected outbox worker, exponential backoff, INFO logging).
 */
class FotApplication : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    /** What this start did with a backup that the owner chose to restore. */
    var restoreOutcome: RestoreOutcome = RestoreOutcome.NONE
        private set

    override val workManagerConfiguration: Configuration
        get() = FotWorkManagerConfig.configuration()

    override fun onCreate() {
        super.onCreate()
        // The model of the phone runs in a process of its own. It needs nothing of this app, and two processes must not write the same files.
        if (isModelProcess()) return
        // Before anything opens a stored file. A restore that fails must not keep the app from starting.
        restoreOutcome = runCatching { appBackup(this).finish() }.noted("Finishing the restore of a backup").getOrDefault(RestoreOutcome.FAILED)
        FotPerfTrace.enabled = BuildConfig.FOT_PERF_TRACING
        // V5 H02: sampled look-ahead checks run in debug builds only; release and benchmark builds skip them.
        PointInTimeGuard.enabled = BuildConfig.DEBUG
        // V5 D04: unmapped enum/identifier labels are logged once in debug builds (never in release).
        if (BuildConfig.DEBUG) EnumLabels.missingReporter = { id -> Log.d("FotLabels", "Unmapped label: $id") }
        container = DefaultAppContainer(this)
        OutboxWorkerDependencies.processorProvider = { container.outboxProcessor }
        container.bootstrap()
    }

    private fun isModelProcess(): Boolean =
        (if (Build.VERSION.SDK_INT >= 28) getProcessName() else runCatching { File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrDefault("")).endsWith(":phonemodel")
}
