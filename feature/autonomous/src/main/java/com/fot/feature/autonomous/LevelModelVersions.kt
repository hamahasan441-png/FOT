package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.common.noted
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.evolution.LevelModels
import kotlin.concurrent.thread

/** The trained level models of this phone, their tests on new bars, and the one in use for each market. */
class LevelModelVersions internal constructor(private val controller: AutonomousController, private val models: LevelModels?) {
    /** Null before [load], or when a record cannot be read. */
    var state: LevelModels.State? by mutableStateOf(null)
        private set
    var damaged: Boolean by mutableStateOf(false)
        private set
    private val job = ResearchJob(controller, "fot-models")
    val working: String? get() = job.working
    val note: Pair<String, String>? get() = job.note

    /** Reads files, so it does its work on another thread. */
    fun load() {
        if (models != null) thread(name = "fot-models", isDaemon = true) { read() }
    }

    private fun read() {
        val now = runCatching { models?.state() }.noted("Reading the prediction models").getOrNull()
        controller.publish { state = now; damaged = now == null }
    }

    fun test(modelId: String) = work(modelId) { it.test(modelId) }
    fun use(modelId: String) = work(modelId, readsHistory = false) { it.use(modelId) }
    fun goBack(modelId: String, symbol: String, timeframe: Timeframe) = work(modelId, readsHistory = false) { it.back(symbol, timeframe) }
    fun stopUsing(modelId: String, symbol: String, timeframe: Timeframe) = work(modelId, readsHistory = false) { it.stop(symbol, timeframe) }

    private fun work(id: String, readsHistory: Boolean = true, step: (LevelModels) -> LevelModels.Result) {
        val models = models ?: return
        job.run(id, readsHistory) {
            val got = step(models)
            read()
            when (got) {
                is LevelModels.Result.Done -> got.text
                is LevelModels.Result.Refused -> got.reason
            }
        }
    }
}
