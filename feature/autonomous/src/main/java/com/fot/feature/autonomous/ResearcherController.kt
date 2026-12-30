package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.campaign.Campaigns
import com.fot.core.p23.qx.mission.MissionQuestion
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.qx.researcher.Researcher
import com.fot.core.p23.qx.researcher.ResearcherState
import com.fot.core.p23.qx.researcher.ResearcherUse
import com.fot.core.p23.qx.researcher.SelfCheck
import com.fot.core.p23.qx.researcher.Tally
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** What the screen shows of the researcher, read at one moment. */
class ResearcherView(val state: ResearcherState, val use: ResearcherUse?, val next: List<MissionQuestion>, val open: Int, val results: List<Pair<String, Tally>>, val checks: List<SelfCheck>, val warning: String?, val schoolQuestions: Int = 0)

/**
 * Lets the [Researcher] work on its own thread while the app is open or Android gives it time, and stops it when the
 * owner says so. Its own questions never ask an AI, so they cost no money. The campaign of the owner works on the same
 * thread and comes first; what that may cost is in its permission.
 */
class ResearcherController internal constructor(private val controller: AutonomousController, private val core: Researcher?, private val downloads: File, private val transport: () -> DownloadTransport) {
    var view: ResearcherView? by mutableStateOf(null)
        private set
    /** Why it does nothing now, or null. */
    var waiting: String? by mutableStateOf(null)
        private set
    /** What it does now, or null. */
    var working: String? by mutableStateOf(null)
        private set

    /** Asks Android for time at night, or ends that. Set by the app. */
    @Volatile var schedule: (on: Boolean, onlyCharging: Boolean) -> Unit = { _, _ -> }

    /** True while it works, also between two missions. */
    @Volatile internal var busy = false
        private set
    /** The owner asked for one question now. */
    @Volatile private var asked = false
    @Volatile private var stopped = false
    /** The campaign works now, not the researcher. Both have their own switch and their own rule for the charger. */
    @Volatile private var forCampaign = false
    private val queued = AtomicBoolean()
    private val work: ExecutorService by lazy { thread("fot-researcher") }
    private val looks: ExecutorService by lazy { thread("fot-researcher-view") }
    private fun thread(name: String) = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }

    // ---- What the owner asks for

    fun switch(on: Boolean) {
        stopped = !on
        change { it.switch(on); if (on) wake() else pause() }
    }

    fun setSchool(name: String) = change { it.setSchool(name) }
    fun setOnlyCharging(on: Boolean) = change { it.setOnlyCharging(on) }
    fun acceptTerms(yes: Boolean) = change { it.acceptTerms(yes) }

    /** One question now, also in the daytime. It counts for the limits like every other one. */
    fun askNow() { if (!busy) { stopped = false; asked = true; wake() } }

    /** Stops the work at the next safe point and leaves the switch as it is. */
    fun pause() {
        stopped = true
        asked = false
        if (controller.researcherMission && !controller.campaignMission) controller.stopMission()
    }

    private fun change(edit: (Researcher) -> Unit) {
        val r = core ?: return
        looks.execute {
            edit(r)
            reschedule()
            read(r)
        }
    }

    // ---- Work

    /** A new start of the app, also after a restore on another phone. Reads files, so it leaves the main thread. */
    fun appStarted() {
        val r = core ?: return
        looks.execute {
            controller.campaigns.load()
            if (!r.state.on && !controller.campaigns.hasWork) return@execute
            reschedule()
            wake()
        }
    }

    /** Asks Android for the time that the researcher and the campaign need together, or gives it back. */
    internal fun reschedule() {
        val r = core ?: return
        val c = controller.campaigns
        val on = r.state.on || c.hasWork
        // One of them may work without the charger, so Android must not wait for it.
        val charging = (!r.state.on || r.state.onlyCharging) && (!c.hasWork || (c.onlyCharging ?: r.state.onlyCharging))
        controller.publish { schedule(on, charging) }
    }

    /** Reads files on another thread. */
    fun load() { core?.let { r -> looks.execute { read(r) } } }

    private fun read(r: Researcher) {
        val seen = runCatching {
            val book = r.book()
            ResearcherView(r.state, r.use(), book?.open.orEmpty().take(SHOWN), book?.open?.size ?: 0, book?.results.orEmpty(), r.checks(), r.warning,
                book?.open.orEmpty().count { it.kind == QuestionKind.SCHOOL })
        }
        controller.publish { seen.onSuccess { view = it }.onFailure { waiting = "Its records could not be read: ${it.message ?: it.javaClass.simpleName}" } }
    }

    /** Works as long as there is something to do. [done] is called in any case, also when it works already. */
    fun wake(done: () -> Unit = {}) {
        val r = core ?: return done()
        if (!queued.compareAndSet(false, true)) return done()
        work.execute {
            queued.set(false)
            val now = asked
            // The switch may have been set in the meantime.
            if (r.state.on && !now) stopped = false
            busy = true
            controller.publish { waiting = null }
            forCampaign = true
            try { controller.campaigns.work(hands) } finally { forCampaign = false }
            if (r.state.on || now) controller.publish { working = "It looks at its questions." }
            val said = runCatching { r.work(now, hands) }.getOrElse { "It stopped: ${it.message ?: it.javaClass.simpleName}" }
            if (now) asked = false
            busy = false
            controller.publish { working = null; waiting = said; controller.revision++ }
            looks.execute { read(r) }
            done()
        }
    }

    /** The owner may want it to work only while the phone charges. Null when nothing forbids it. */
    internal fun needsCharger(campaign: Boolean = forCampaign): String? {
        val own = core?.state?.onlyCharging == true
        val only = if (campaign) (controller.campaigns.onlyCharging ?: own) && !controller.campaigns.asked else own && !asked
        return if (only && !controller.power.phone().charging) "It works when the phone charges. This is your setting." else null
    }

    private fun halt(): String? = if (forCampaign) controller.campaigns.stopped() else if (stopped) "It was stopped by you." else null

    private val hands = object : Campaigns.Hands {
        override fun hold(): String? = when {
            halt() != null -> halt()
            else -> controller.power.hold() ?: needsCharger() ?: controller.otherResearch()?.let { "$it It goes on after that." }
        }

        override fun download(request: BinanceArchiveRequest): BinanceArchiveOutcome {
            say("It downloads ${request.symbol} ${request.timeframe.label}, ${request.fromMonth} to ${request.toMonth}.")
            val catalog = controller.datasetCatalog ?: return BinanceArchiveOutcome.Failed("STORAGE_DISABLED", "Research needs storage, which this session does not have.", false)
            return runCatching { BinanceArchive(downloads, catalog, transport()).run(request, { halt() != null || controller.power.hold() != null || needsCharger() != null }) {} }
                .getOrElse { BinanceArchiveOutcome.Failed("DOWNLOAD_FAILED", "The download stopped: ${it.message ?: it.javaClass.simpleName}.", true) }
        }

        override fun run(missionId: String) {
            say(if (forCampaign) "It tests the rules of its hypothesis." else "It tests the rules of its question. The steps are in the research mission below.")
            core?.let { r -> looks.execute { read(r) } }
            // The mission itself asks no AI, also not for a campaign, so there is no cost to agree to.
            controller.continueMission(missionId, { _, _ -> QxDiscoveryResult.Blocked("The researcher does not ask an AI.") }, byOwner = false)
            while (controller.missionActive && !controller.missionWaiting) Thread.sleep(POLL_MS)
        }

        override fun fetch(market: ResearchSeries): String? = controller.campaigns.fetch(market)
        override fun propose(model: String, datasetId: String, goal: String, topic: String, capUsd: String): QxDiscoveryResult { say("It asks the AI for the next hypothesis."); return controller.campaigns.propose(model, datasetId, goal, topic, capUsd) }
        override fun spentUsd(): java.math.BigDecimal? = controller.campaigns.spentUsd()

        override fun place(versionId: String): String? = controller.versionStore.find(versionId).let { if (it == null) "This version is not there any more." else controller.desk.place(it) }
        override fun losing(): Set<String> = controller.desk.losing()
        override fun end(versionId: String) = controller.desk.endVersion(versionId, "It lost more than luck explains")
    }

    private fun say(text: String) = if (forCampaign) controller.campaigns.say(text) else controller.publish { working = text }

    companion object {
        /** Questions on the screen, the next one included. */
        const val SHOWN = 6
        private const val POLL_MS = 200L
    }
}
