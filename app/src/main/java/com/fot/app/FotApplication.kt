package com.fot.app

import android.app.Application
import androidx.work.Configuration
import com.fot.core.database.work.FotWorkManagerConfig
import com.fot.core.database.work.OutboxWorkerDependencies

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
        container = DefaultAppContainer(this)
        OutboxWorkerDependencies.processorProvider = { container.outboxProcessor }
        container.bootstrap()
    }
}
