package com.fot.core.autonomous.live

import com.fot.core.autonomous.live.ResearchEventKind.*

data class LiveTrade(val id: String, val long: Boolean, val entryMs: Long, val entry: Double, val stop: Double?, val target: Double?,
                     val exitMs: Long? = null, val exit: Double? = null, val r: Double? = null, val reason: String = "")

enum class WindowPhase(val label: String) { TRAINING("Training"), CHECK("Frozen"), TESTED("Tested"), NOT_TESTED("Not tested") }

data class LiveWindow(val number: Int, val count: Int, val trainFromMs: Long, val trainToMs: Long, val testFromMs: Long, val testToMs: Long,
                      val phase: WindowPhase, /** The version that is frozen for the test bars. */ val version: String = "", val text: String = "", val returnPct: Double? = null,
                      val netR: Double? = null, /** The rule was fixed before the test, so nothing is learned from the bars before the window. */ val fixed: Boolean = false) {
    val result get() = netR ?: returnPct
    val unit get() = if (netR != null) "R" else "%"
}

data class LiveTest(val id: String, val name: String, val fromMs: Long, val toMs: Long, val bars: Int, val startEquity: Double, val bar: Int = 0, val atMs: Long = fromMs,
                    val equity: List<Double> = listOf(startEquity), val drawdownPct: Double = 0.0, val done: Boolean = false,
                    val risk: List<Double> = emptyList(), val drawdownR: Double? = null) {
    val curve get() = risk.ifEmpty { equity }
    val start get() = if (risk.isNotEmpty()) 0.0 else startEquity
    val inRisk get() = risk.isNotEmpty()
    val returnPct: Double get() = (equity.last() / startEquity - 1) * 100
}

/** A running search for strategies. [scores] holds the t value of the newest tries, in their order. */
data class LiveSearch(val round: Int, val tried: Int, val planned: Int, val kept: Int, val best: Double?, val last: String, val scores: List<Double> = emptyList())

/** Something that was found at a place of the chart. */
data class LiveMark(val seq: Long, val kind: ResearchEventKind, val role: ResearchRole, val fromMs: Long, val toMs: Long, val price: Double?, val toPrice: Double?, val text: String)

data class LiveNote(val seq: Long, val atMs: Long, val role: ResearchRole, val kind: ResearchEventKind, val text: String)

enum class RunState { RUNNING, WAITING, DONE }

/** What the running research looks like now. Everything in it comes from events of the engines. */
data class LiveScene(
    val runId: String,
    val title: String = "",
    val state: RunState = RunState.RUNNING,
    val message: String = "",
    val market: LiveMarket? = null,
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val stage: String = "",
    val window: LiveWindow? = null,
    /** Windows of this walk-forward that are over, the oldest first. */
    val windows: List<LiveWindow> = emptyList(),
    val test: LiveTest? = null,
    val trades: List<LiveTrade> = emptyList(),
    val closed: Int = 0,
    val wins: Int = 0,
    val totalR: Double = 0.0,
    val marks: List<LiveMark> = emptyList(),
    val notes: List<LiveNote> = emptyList(),
    /** All tests that ran, also the ones that are not drawn. */
    val tests: Long = 0,
    /** Null until this run searches for strategies. */
    val search: LiveSearch? = null,
) {
    operator fun plus(e: ResearchEvent): LiveScene {
        if (e.kind == RESEARCH_STARTED) return LiveScene(e.runId, e.text, market = e.market, fromMs = e.fromMs, toMs = e.toMs).noted(e)
        val at = copy(market = e.market ?: market)
        val next = when (e.kind) {
            RESEARCH_WAITING -> at.copy(state = RunState.WAITING, message = e.text)
            RESEARCH_COMPLETED -> at.copy(state = RunState.DONE, message = e.text, stage = "", window = null)
            STAGE_STARTED -> at.copy(state = RunState.RUNNING, message = "", stage = e.text)
            DATASET_VALIDATED -> at.copy(fromMs = e.fromMs, toMs = e.toMs)
            WALK_FORWARD_WINDOW_STARTED -> {
                val w = window(e, if (e.values["fixed"] == 1.0) WindowPhase.CHECK else WindowPhase.TRAINING)
                if (w.number <= (windows.lastOrNull()?.number ?: 0)) at.copy(window = w, windows = emptyList()).withoutTrades() else if (windows.isEmpty()) at.copy(window = w).withoutTrades() else at.copy(window = w)
            }
            WALK_FORWARD_WINDOW_FROZEN -> at.copy(window = window(e, WindowPhase.CHECK).copy(version = e.text))
            WALK_FORWARD_WINDOW_COMPLETED -> {
                val w = window(e, if (e.values["tested"] == 1.0) WindowPhase.TESTED else WindowPhase.NOT_TESTED).copy(version = window?.version.orEmpty(), text = e.text, returnPct = e.values["returnPct"], netR = e.values["netR"])
                at.copy(window = null, windows = (windows + w).takeLast(MAX_WINDOWS))
            }
            BACKTEST_STARTED -> (if (window == null) at.withoutTrades().copy(windows = emptyList()) else at)
                .copy(test = LiveTest(e.subject, e.text, e.fromMs ?: 0, e.toMs ?: 0, e.values["bars"]?.toInt() ?: 0, e.values["equity"] ?: 1.0,
                    risk = listOfNotNull(e.values["netR"]), drawdownR = e.values["drawdownR"]))
            BARS_TESTED -> if (test?.id != e.subject) at else at.copy(test = test.copy(bar = e.values["bar"]?.toInt() ?: test.bar, atMs = e.fromMs ?: test.atMs,
                equity = e.values["equity"]?.let { thin(test.equity + it) } ?: test.equity,
                drawdownPct = e.values["drawdownPct"] ?: test.drawdownPct).point(e))
            TRADE_OPENED -> at.copy(trades = (trades + LiveTrade(e.subject, e.values["side"] != -1.0, e.fromMs ?: 0, e.price ?: 0.0, e.values["stop"], e.values["target"])).takeLast(MAX_TRADES))
            TRADE_CLOSED -> {
                val r = e.values["r"] ?: 0.0
                val open = trades.lastOrNull { it.id == e.subject }
                val done = LiveTrade(e.subject, e.values["side"] != -1.0, e.fromMs ?: 0, e.price ?: 0.0, open?.stop, open?.target, e.toMs, e.toPrice, r, e.text)
                at.copy(test = test?.point(e), trades = (trades.filterNot { it.id == e.subject } + done).takeLast(MAX_TRADES), closed = closed + 1, wins = wins + if (r > 0) 1 else 0, totalR = totalR + r)
            }
            BACKTEST_COMPLETED -> at.copy(// A trade that was still open closes with the last bar, so the end of the curve is known only now.
                test = test?.takeIf { it.id == e.subject }?.let { it.copy(done = true, equity = it.equity.dropLast(1) + (e.values["equity"] ?: it.equity.last())).point(e) } ?: test, tests = e.values["tests"]?.toLong() ?: tests)
            STRATEGY_TRIED -> {
                val round = e.values["round"]?.toInt() ?: 1
                val before = search?.takeIf { it.round == round }
                val t = e.values["t"]
                at.copy(search = LiveSearch(round, e.values["number"]?.toInt() ?: ((before?.tried ?: 0) + 1), e.values["planned"]?.toInt() ?: 0, (before?.kept ?: 0) + if (e.values["kept"] == 1.0) 1 else 0,
                    listOfNotNull(before?.best, t).maxOrNull(), e.text, (before?.scores.orEmpty() + listOfNotNull(t)).takeLast(MAX_SCORES)))
            }
            PATTERN_DETECTED, FAILURE_DETECTED, FORMULA_CREATED, DRAWING_CREATED, DRAWING_UPDATED ->
                if (e.fromMs == null || e.price == null) at else at.copy(marks = (marks.filterNot { it.kind == e.kind && it.fromMs == e.fromMs && it.text == e.text } +
                    LiveMark(e.seq, e.kind, e.role, e.fromMs, e.toMs ?: e.fromMs, e.price, e.toPrice, e.text)).takeLast(MAX_MARKS))
            else -> at
        }
        return if (e.kind.flow || e.text.isEmpty()) next else next.noted(e)
    }

    private fun LiveTest.point(e: ResearchEvent): LiveTest {
        val value = e.values["netR"] ?: return this
        if (!inRisk || e.subject != id && !e.subject.startsWith("$id/")) return this
        return copy(risk = thin(risk + value), drawdownR = maxOf(drawdownR ?: 0.0, e.values["drawdownR"] ?: 0.0))
    }

    private fun noted(e: ResearchEvent) = copy(notes = (notes + LiveNote(e.seq, e.atMs, e.role, e.kind, e.text)).takeLast(MAX_NOTES))
    private fun withoutTrades() = copy(trades = emptyList(), closed = 0, wins = 0, totalR = 0.0)
    private fun window(e: ResearchEvent, phase: WindowPhase): LiveWindow {
        fun ms(key: String) = e.values[key]?.toLong() ?: 0L
        return LiveWindow(e.values["window"]?.toInt() ?: 1, e.values["windows"]?.toInt() ?: 1, ms("trainFromMs"), ms("trainToMs"), ms("testFromMs"), ms("testToMs"), phase, fixed = e.values["fixed"] == 1.0)
    }

    companion object {
        const val MAX_TRADES = 300
        const val MAX_MARKS = 40
        const val MAX_NOTES = 60
        const val MAX_WINDOWS = 60
        const val MAX_EQUITY = 240
        const val MAX_SCORES = 200

        /** Halves the points when there are too many, so the whole curve stays in view. The first and the last one stay. */
        internal fun thin(points: List<Double>): List<Double> = if (points.size <= MAX_EQUITY) points else points.filterIndexed { i, _ -> i % 2 == 0 || i == points.lastIndex }

        /** The scene of the newest run after [events], or null when nothing ran. */
        fun after(before: LiveScene?, events: List<ResearchEvent>): LiveScene? = events.fold(before) { scene, e ->
            (if (scene == null || scene.runId != e.runId) LiveScene(e.runId, market = e.market) else scene) + e
        }
    }
}
