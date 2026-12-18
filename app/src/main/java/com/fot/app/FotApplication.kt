package com.fot.app

import android.app.Application
import androidx.work.Configuration
import com.fot.core.autonomous.execution.PointInTimeGuard
import com.fot.core.database.work.FotWorkManagerConfig
import com.fot.core.database.work.OutboxWorkerDependencies
import com.fot.core.designsystem.perf.FotPerfTrace

/**
 * FOT application entry point. Owns the manual DI container and supplies WorkManager
 * configuration (network-connected outbox worker, exponential backoff, INFO logging).
 */
class FotApplication : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = FotWorkManagerConfig.configuration()

    override fun onCreate() {
        super.onCreate()
        FotPerfTrace.enabled = BuildConfig.FOT_PERF_TRACING
        // V5 H02: sampled look-ahead checks run in debug builds only; release and benchmark builds skip them.
        PointInTimeGuard.enabled = BuildConfig.DEBUG
        container = DefaultAppContainer(this)
        OutboxWorkerDependencies.processorProvider = { container.outboxProcessor }
        container.bootstrap()
    }
}
