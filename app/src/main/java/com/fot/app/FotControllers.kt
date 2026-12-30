package com.fot.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import com.fot.core.p23.marketdata.live.BinanceStream
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.model.layout.LayoutStore
import com.fot.core.model.layout.LayoutStoreStatus
import com.fot.core.p23.backup.AppBackup
import com.fot.core.p23.backup.RestoreOutcome
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.BackupController
import com.fot.feature.autonomous.FirstMarket
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.SessionInVault
import com.fot.feature.autonomous.directConnection
import com.fot.feature.autonomous.readPhone
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File

/**
 * The controllers of the app, one set for the whole process. A new activity, for example after the
 * system language changed, finds the research that is running. Two sets would work on the same files.
 */
class FotControllers private constructor(context: Context, val layoutStore: LayoutStore, instrument: Instrument, timeframe: Timeframe) {
    private val dir = File(context.filesDir, "fot")
    /** Nothing of an earlier version or an earlier start is here. */
    private val newInstall = layoutStore.status == LayoutStoreStatus.CREATED && !File(dir, "p2.2").exists()

    /** Templates and drawings persist under files/fot/; the session in the layout store. */
    val terminal = TerminalController(filesDir = dir, layoutStore = layoutStore, initialInstrument = instrument, initialTimeframe = timeframe)

    /** Autonomous stores persist under files/fot/p2.2/. */
    val autonomous = AutonomousController(filesDir = dir, terminal = terminal, marketStream = { BinanceStream(it) }, siteSession = SessionInVault(context)).also {
        it.power.phone = { readPhone(context) }
        it.power.threadPriority = { Process.myTid().let { tid -> { nice -> Process.setThreadPriority(tid, nice) } } }
        terminal.readings.reader.rest = { it.power.pace.readingRest }
        it.power.finishLater = { needsNetwork -> MissionWork.schedule(context, needsNetwork) }
        it.power.scheduleStart = { id, time, network -> MissionWork.scheduleStart(context, id, time, network) }
        it.desk.keepRunning = { on ->
            DeskWork.schedule(context, on)
            DeskService.run(context, on)
        }
        it.eraseEverything = { context.getSystemService(ActivityManager::class.java).clearApplicationUserData() }
        it.alerts.post = { alert -> AlertPoster.post(context, alert) }
        it.alerts.schedule = { on -> AlertWork.schedule(context, on) }
        it.campaigns.connect = { directConnection(context, it) }
        it.researcher.schedule = { on, onlyCharging -> ResearcherWork.schedule(context, on, onlyCharging) }
    }

    /** Preferences of the institutional terminal persist in their own p2_3_1 file. */
    val institutional = InstitutionalTerminalController(filesDir = dir, terminal = terminal, layoutStore = layoutStore).also { autonomous.institutional = it }

    /** What the chart opens with on a new phone. */
    val firstMarket = FirstMarket(layoutStore, terminal, autonomous.live, newInstall)

    init {
        val outcome = (context.applicationContext as? FotApplication)?.restoreOutcome ?: RestoreOutcome.NONE
        autonomous.backups = BackupController(appBackup(context), BuildConfig.VERSION_CODE, autonomous, outcome) { restartApp(context) }
    }

    companion object {
        private var held: FotControllers? = null

        /** Main thread. The first call decides the instrument that a new terminal starts with. */
        @Synchronized
        fun shared(context: Context, instrument: Instrument = SyntheticFixtures.defaultInstrument, timeframe: Timeframe = Timeframe.H1): FotControllers {
            val app = context.applicationContext
            val store = LayoutStore.shared(LayoutStore.fileIn(File(app.filesDir, "fot")))
            return held?.takeIf { it.layoutStore === store } ?: FotControllers(app, store, instrument, timeframe).also { held = it }
        }
    }
}

internal fun appBackup(context: Context) = AppBackup(context.filesDir, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)

/** Ends the process and opens the app again. A restore needs it, because stored files are exchanged only at the start. */
private fun restartApp(context: Context) {
    val main = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
    if (main != null) context.startActivity(Intent.makeRestartActivityTask(main))
    Runtime.getRuntime().exit(0)
}
