package com.fot.app

import android.content.Context
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.model.layout.LayoutStore
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.readPhone
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File

/**
 * The controllers of the app, one set for the whole process. A new activity, for example after the
 * system language changed, finds the research that is running. Two sets would work on the same files.
 */
class FotControllers private constructor(context: Context, val layoutStore: LayoutStore, instrument: Instrument, timeframe: Timeframe) {
    private val dir = File(context.filesDir, "fot")

    /** Templates and drawings persist under files/fot/; the session in the layout store. */
    val terminal = TerminalController(filesDir = dir, layoutStore = layoutStore, initialInstrument = instrument, initialTimeframe = timeframe)

    /** Autonomous stores persist under files/fot/p2.2/. */
    val autonomous = AutonomousController(filesDir = dir, terminal = terminal).also {
        it.power.phone = { readPhone(context) }
        it.power.finishLater = { needsNetwork -> MissionWork.schedule(context, needsNetwork) }
    }

    /** Preferences of the institutional terminal persist in their own p2_3_1 file. */
    val institutional = InstitutionalTerminalController(filesDir = dir, terminal = terminal, layoutStore = layoutStore).also { autonomous.institutional = it }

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
