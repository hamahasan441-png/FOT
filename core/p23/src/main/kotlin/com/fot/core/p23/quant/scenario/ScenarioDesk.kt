package com.fot.core.p23.quant.scenario

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import kotlin.math.ceil

/** What [ScenarioDesk.ask] found, and what of it was written down. */
class ScenarioAnswer(
    val reading: ScenarioReading,
    val bars: Int,
    /** The forecast of FOT went into the record now, or stood there already. */
    val filed: Boolean,
    /** Why it did not, or empty. */
    val notFiled: String,
    /** What became of the own estimate of the caller, or null when there was none. */
    val estimate: String?,
    /** The chances are worth more than the usual ones: they were on earlier bars here, and the record of FOT does not speak against it. */
    val knows: Boolean,
) {
    /** What may be shown: the usual chances when nobody knows more. */
    val chances: ScenarioChances get() = if (knows) reading.chances else reading.usual
}

/** The estimate of somebody other than the model, in chances from 0 to 1. */
class ScenarioEstimate(val author: String, val up: Double, val down: Double, val reason: String)

/** Makes forecasts and files those that nobody can know the answer of yet. */
class ScenarioDesk(val ledger: ForecastLedger, private val nowMs: () -> Long) {
    /**
     * Reads [series] [ahead] bars ahead. [history] gives the same market with at least so many bars before the end of
     * [series], when there are more than [series] holds. Bars after [series] are never read, so a replay stays blind.
     */
    fun ask(series: MarketSeries, ahead: Int, estimate: ScenarioEstimate? = null, history: (MarketSeries, Int) -> List<Candle> = { s, _ -> s.candles }, write: (() -> Unit) -> Unit = { it() }): ScenarioAnswer {
        require(ahead in ScenarioModel.MIN_AHEAD..ScenarioModel.MAX_AHEAD) { "It looks ${ScenarioModel.MIN_AHEAD} to ${ScenarioModel.MAX_AHEAD} bars ahead." }
        val step = series.timeframe.minutes * 60_000L
        val now = nowMs()
        val shown = if (series.isSynthetic) series.candles else series.candles.dropLastWhile { it.openTimeEpochMs + step > now }
        val last = shown.lastOrNull() ?: error("The chart has no closed bar.")
        val needed = ScenarioModel.needs(ahead)
        val bars = (if (shown.size >= WANTED) shown else history(series.copy(candles = shown), maxOf(WANTED, needed)).takeWhile { it.openTimeEpochMs <= last.openTimeEpochMs })
            .let { if (it.size > shown.size && it.last().openTimeEpochMs == last.openTimeEpochMs) it else shown }
        val reading = ScenarioModel.read(bars, ahead, step) ?: error("This needs $needed closed bars for $ahead bars ahead and has ${bars.size}. Ask for fewer bars ahead or use a longer history.")
        val end = last.openTimeEpochMs + step
        val notNow = when {
            series.isSynthetic -> "Demo prices are not recorded."
            series.datasetId != null || now !in end until end + step -> "Only a forecast from the newest bar of a live market is recorded. The answer of this one may be known already."
            else -> ""
        }
        var filed = false
        var problem = notNow
        var said: String? = null
        if (notNow.isEmpty()) write {
            fun file(author: String, chances: ScenarioChances, reason: String) = ledger.file(author, series.symbol, series.timeframe.label, series.feedId, step, reading, chances, reason)
            fun known(author: String) = ledger.all().any { it.author == author && it.symbol == series.symbol && it.timeframe == series.timeframe.label && it.feedId == series.feedId && it.lastBarMs == last.openTimeEpochMs && it.ahead == ahead }
            filed = file(ForecastLedger.FOT, reading.chances, "") != null || known(ForecastLedger.FOT)
            if (!filed) problem = ledger.problem ?: "The record could not be written."
            if (estimate != null) said = lateBy(now - end, step, ahead)?.let { "NOT_RECORDED: $it" }
                ?: chances(estimate).let { if (file(estimate.author, it, estimate.reason) != null) "RECORDED" else if (known(estimate.author)) "NOT_RECORDED: there is one for this bar already. The first one counts." else "NOT_RECORDED: ${ledger.problem}" }
        }
        return ScenarioAnswer(reading, bars.size, filed, if (filed) "" else problem, said ?: estimate?.let { "NOT_RECORDED: $notNow" },
            reading.check.knows && ledger.tracks().none { it.author == ForecastLedger.FOT && it.refuted })
    }

    /** Somebody who sees the running bar knows a part of the answer. The model of FOT reads closed bars only and has no such limit. */
    private fun lateBy(passed: Long, step: Long, ahead: Int): String? {
        val least = ceil(passed / (step * MAX_SEEN)).toInt()
        return if (ahead >= least) null else "too much of the running bar has been seen. " +
            if (least <= ScenarioModel.MAX_AHEAD) "Ask at least $least bars ahead, or right after a bar ends." else "Ask right after a bar ends."
    }

    private fun chances(e: ScenarioEstimate): ScenarioChances {
        require(e.up >= 0 && e.down >= 0 && e.up + e.down <= 1) { "The two chances have to be 0 or more and at most 100 % together." }
        // Nobody is certain, and a certain and wrong forecast would have a penalty without end.
        val raw = listOf(e.up, e.down, 1 - e.up - e.down).map { it.coerceAtLeast(LEAST) }
        return ScenarioChances(raw[0] / raw.sum(), raw[1] / raw.sum(), raw[2] / raw.sum())
    }

    companion object {
        /** So many bars are asked for when there are more. */
        const val WANTED = 5_000
        /** Part of the time ahead that may be over when somebody gives an own estimate. */
        const val MAX_SEEN = 0.01
        const val LEAST = 0.01
    }
}
