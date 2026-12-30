package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.marketdata.live.AutoHistory
import com.fot.core.p23.marketdata.live.BrokerHistory
import com.fot.core.p23.omega.found.FoundEngine
import com.fot.core.p23.omega.found.FoundEngines
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.omega.found.SilentLook
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.campaign.Campaign
import com.fot.core.p23.qx.campaign.CampaignHypothesis
import com.fot.core.p23.qx.campaign.CampaignReading
import com.fot.core.p23.qx.campaign.CampaignReport
import com.fot.core.p23.qx.campaign.Campaigns
import com.fot.core.p23.qx.campaign.IdeaReader
import com.fot.core.p23.qx.campaign.IdeaUnderstood
import com.fot.core.p23.qx.campaign.Permission
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.qx.researcher.Researcher
import java.math.BigDecimal
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** What the screens show of the campaigns and the found engines, read at one moment. */
class CampaignView(
    val campaigns: List<Campaign>,
    /** Rules of each campaign that went through the long test, with those that run now. */
    val tested: Map<String, Int>,
    val next: CampaignHypothesis?,
    val report: CampaignReport?,
    val engines: List<FoundEngine>,
    val looks: Map<String, List<SilentLook>>,
    val progress: Map<String, FoundEngines.Progress>,
    /** Rules that all research of this phone may still test this month, or null when that is not known. */
    val rulesLeft: Int?,
    /** The owner accepted the terms of the price archive. */
    val terms: Boolean,
    /** False after the owner stopped everything. */
    val watching: Boolean,
    val warning: String?,
) {
    val active: Campaign? get() = campaigns.lastOrNull { !it.over }
    /** The campaign that a page shows first: the one that is not over, or the last one. */
    val newest: Campaign? get() = active ?: campaigns.lastOrNull()
    fun tested(c: Campaign): Int = tested[c.id] ?: c.rulesTested
    /** True when the last night has a report that the owner did not open. */
    val unread: Boolean get() = report?.let { it.complete && it.night > newest!!.readNight } == true
}

/** An idea on its way to a campaign: what the owner wrote, how FOT reads it, and whether the limits are on the screen. */
data class IdeaDraft(val text: String = "", val understood: IdeaUnderstood? = null, val reading: CampaignReading? = null, val limits: Boolean = false)

/** The pages of the autopilot in the sheet of Master AI. */
enum class AutopilotPage { IDEA, REPORT }

/**
 * Connects the [Campaigns] and the [FoundEngines] with the app: the screens read [view], and what the owner taps goes to
 * the core on another thread. The work itself runs on the thread of the [ResearcherController], so one phone does one
 * thing at a time. Nothing here allows, approves or raises anything by itself.
 */
class CampaignController internal constructor(
    private val controller: AutonomousController, possible: Boolean, core: Lazy<Campaigns?>, found: Lazy<FoundEngines?>, prices: Lazy<Researcher?>,
) {
    // The files are read on the first use, which is never on the main thread.
    private val core by core
    private val found by found
    private val prices by prices

    var view: CampaignView? by mutableStateOf(null)
        private set
    /** What it does now, or null. */
    var working: String? by mutableStateOf(null)
        private set
    /** Why something that the owner asked for was not done, or null. */
    var problem: String? by mutableStateOf(null)
        private set
    /** Why there are no campaigns in this session, or null. */
    val missing: String? = if (!possible) "Research needs storage, which this session does not have." else null

    /** The idea that the owner writes down now. It stays when the sheet is closed. */
    var draft: IdeaDraft by mutableStateOf(IdeaDraft())
        private set
    /** What the sheet of Master AI shows above the conversation, or null. */
    var page: AutopilotPage? by mutableStateOf(null)
    /** The campaign that the Lab shows, or null for a mission of the owner. */
    var open: String? by mutableStateOf(null)
        private set
    /** The found engine whose page is open, or null. */
    var openEngine: String? by mutableStateOf(null)

    /** The AI connection of the owner. The app sets it, because the key and the record of costs need the application. */
    @Volatile var connect: () -> AiConnection? = { null }

    /** The owner asked for one test now. */
    @Volatile internal var asked = false
        private set
    /** Set at once when the owner pauses, ends or stops, before the core has saved it. */
    @Volatile private var halted = false
    /** The core has saved it, so it knows by itself what may go on. */
    @Volatile private var saved = false
    private val looks: ExecutorService by lazy { Executors.newSingleThreadExecutor { Thread(it, "fot-campaign-view").apply { isDaemon = true } } }

    // ---- The idea

    fun newIdea(text: String = "") { problem = null; draft = IdeaDraft(text.take(IdeaReader.MAX_IDEA)); page = AutopilotPage.IDEA; if (text.isNotBlank()) understand() }
    fun write(text: String) { draft = IdeaDraft(text.take(IdeaReader.MAX_IDEA)) }
    /** Reads the idea on this phone, without a model. */
    fun understand() { val u = IdeaReader.read(draft.text); draft = draft.copy(understood = u, reading = u.reading, limits = false) }
    fun choose(index: Int) { val u = draft.understood ?: return; draft = draft.copy(reading = IdeaReader.chosen(u.idea, u.choices.getOrNull(index) ?: return)) }
    fun setLimits(on: Boolean) {
        problem = null
        draft = draft.copy(limits = on && draft.reading != null)
        if (draft.limits && missing == null) looks.execute { val gold = runCatching { goldPrices() }.getOrNull(); controller.publish { goldProblem = gold } }
    }

    /** Why FOT cannot get the prices of gold now, or null. */
    var goldProblem: String? by mutableStateOf(null)
        private set
    private fun goldPrices(): String? {
        val gold = IdeaReader.markets.first { !it.symbol.endsWith("USDT") }
        return when (val plan = plan(gold)) { null -> NO_SOURCE; is AutoHistory.Plan.Blocked -> plan.reason; else -> null }
    }

    // ---- What the owner allows and stops

    /** The one permission. Only the button of the permission card calls it. [done] gets true when the campaign began. */
    fun allow(permission: Permission, done: (Boolean) -> Unit = {}) {
        val reading = draft.reading ?: return
        val idea = draft.text
        change(done) { c ->
            when (val r = c.start(idea, reading, permission)) {
                is Campaigns.Started.No -> r.reason
                is Campaigns.Started.Yes -> { halted = false; controller.publish { open = r.campaign.id; draft = IdeaDraft(); page = null }; null }
            }
        }
    }

    fun pause(id: String) { halt(); change { keep(it.pause(id), it) } }
    internal fun pauseActive() { halt(); change { c -> keep(c.active?.let { c.pause(it.id) } ?: true, c) } }
    fun goOn(id: String) { halted = false; change { if (it.goOn(id)) null else it.warning } }
    fun end(id: String) { halt(); change { keep(it.end(id), it) } }
    fun add(id: String, text: String, done: (Boolean) -> Unit) = change(done) { it.add(id, text) }
    /** One test now, also in the daytime. It counts for the limits like every other one. */
    fun testNow() { if (working != null) return; halted = false; asked = true; controller.researcher.wake() }
    fun acceptTerms() = change { prices?.acceptTerms(true); null }

    /** Lets an engine speak on the chart. Only the button on the page of the engine calls it. */
    fun giveVoice(id: String) = change { found!!.giveVoice(id).also { hear() } }
    fun keepSilent(id: String) = change { found!!.keepSilent(id).also { hear() } }
    fun watchAgain() { halted = false; change { if (it.watch(true)) null else it.warning } }

    /** Everything rests, also the comparing of found engines with new prices, until the owner says otherwise. */
    internal fun stop() { halt(); change { keep(it.stop(), it) } }

    fun openCampaign(id: String) { open = id; if (view == null) load() }
    /** The Lab shows the mission of the owner again. */
    fun showMission() { open = null }

    fun openReport() { page = AutopilotPage.REPORT }
    fun reportRead() { val r = view?.report ?: return; val id = view?.newest?.id ?: return; change { if (it.read(id, r.night)) null else it.warning } }

    private fun halt() {
        saved = false
        halted = true
        asked = false
        if (controller.campaignMission) controller.stopMission()
    }

    /** Without a saved stop nothing goes on before the owner asks for it. */
    private fun keep(done: Boolean, c: Campaigns): String? { saved = done; return if (done) null else c.warning ?: "It could not be saved." }

    private fun hear() = controller.publish { controller.terminal.readings.reread() }

    private fun change(done: (Boolean) -> Unit = {}, edit: (Campaigns) -> String?) {
        if (missing != null) { problem = missing; done(false); return }
        looks.execute {
            val c = core ?: return@execute
            val said = runCatching { edit(c) }.getOrElse { it.message ?: it.javaClass.simpleName }
            controller.publish { problem = said; done(said == null) }
            controller.researcher.reschedule()
            read()
            if (said == null && c.hasWork && !halted) controller.researcher.wake()
        }
    }

    // ---- Reading

    private val reads = AtomicBoolean()
    /** Reads files on another thread. Many calls in a row become one reading. */
    fun load() { if (missing == null && reads.compareAndSet(false, true)) looks.execute { reads.set(false); read() } }

    private fun read() {
        val c = core ?: return
        val e = found ?: return
        val seen = runCatching {
            val all = c.all
            val newest = c.active ?: all.lastOrNull()
            val engines = e.all()
            CampaignView(all, all.associate { it.id to c.tested(it) }, newest?.let(c::next), newest?.let(c::report), engines, engines.associate { it.id to e.looksOf(it.id) },
                engines.mapNotNull { x -> e.progress(x.id)?.let { x.id to it } }.toMap(), prices?.use()?.rulesLeft, (prices?.state?.termsAcceptedAtMs ?: 0L) > 0, c.watching, c.warning ?: e.problem)
        }
        controller.publish { seen.onSuccess { view = it }.onFailure { problem = "The campaigns could not be read: ${it.message ?: it.javaClass.simpleName}" } }
    }

    // ---- Work, on the thread of the researcher

    internal val hasWork: Boolean get() = core?.hasWork == true
    /** Whether only a charging phone may work for it. Without a campaign the setting of the researcher counts. */
    internal val onlyCharging: Boolean? get() = core?.active?.permission?.onlyCharging
    /** Why its own work must stop at once, or null. */
    internal fun stopped(): String? = if (halted) "You paused it." else null

    internal fun work(hands: Campaigns.Hands) {
        val c = core ?: return
        if (!asked && !c.hasWork) return
        if (saved) halted = false
        fun speaks() = found?.all().orEmpty().filter { it.stage == FoundStage.VOICE }.map { it.id }
        val before = speaks()
        controller.publish { working = "It looks at what comes next." }
        val said = runCatching { c.work(asked, hands) }
        asked = false
        controller.publish { working = null; said.exceptionOrNull()?.let { problem = "The campaign stopped: ${it.message ?: it.javaClass.simpleName}" } }
        if (speaks() != before) hear()
        looks.execute { read() }
    }

    internal fun say(text: String) { controller.publish { working = text }; looks.execute { read() } }

    private fun plan(market: ResearchSeries): AutoHistory.Plan? {
        val symbol = AutoHistory.symbolFor(listOf(market.symbol), ResearchGoal(market.symbol, symbols = listOf(market.symbol))::matches, controller.live.offered()) ?: return null
        return controller.historyPlan(AutoHistory.Need(symbol, market.timeframe, maxOf(AutoHistory.defaultDays(market.timeframe), MIN_DAYS)))
    }

    /** Gets the history of a market such as gold from the source that its broker offers. */
    internal fun fetch(market: ResearchSeries): String? {
        if (!controller.live.settings.autoHistory) return "Downloading past prices by itself is switched off under Settings, Market data."
        return when (val plan = plan(market)) {
            null -> NO_SOURCE
            is AutoHistory.Plan.Stored -> null
            is AutoHistory.Plan.Blocked -> plan.reason
            is AutoHistory.Plan.Fetch -> { say("It downloads ${market.label} from ${plan.broker.label}."); (controller.fetchHistory(plan) as? BrokerHistory.Outcome.Failed)?.message }
        }
    }

    internal fun propose(model: String, datasetId: String, goal: String, topic: String, capUsd: String): QxDiscoveryResult {
        val ai = connect() ?: return QxDiscoveryResult.Blocked("The AI provider is not available.")
        val idea = controller.directIdea(com.fot.core.autonomous.execution.DatasetSource.Catalog(datasetId), model, goal, topic) ?: return QxDiscoveryResult.Blocked("The dataset cannot be used.")
        return ai.mission(idea, capUsd)
    }

    internal fun spentUsd(): BigDecimal? = connect()?.spent?.invoke()

    private companion object {
        /** A test needs a year of prices, and the source may have closed days at the edge. */
        const val MIN_DAYS = 400
        const val NO_SOURCE = "No source on this phone offers it. Connect one in Settings, Market data, or import a file in Research, Data."
    }
}
