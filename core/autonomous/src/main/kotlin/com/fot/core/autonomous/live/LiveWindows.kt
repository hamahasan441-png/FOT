package com.fot.core.autonomous.live

import com.fot.core.autonomous.execution.FoldPlan
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.WalkForwardFoldResult
import com.fot.core.model.Candle
import java.util.Locale

/** Says where the windows of a walk-forward stand. Number 1 is the first window. */
internal class LiveWindows(private val candles: List<Candle>, private val count: Int, private val split: String) {
    private fun time(index: Int) = candles[index.coerceIn(candles.indices)].openTimeEpochMs

    private fun places(p: FoldPlan) = mapOf("window" to p.index + 1.0, "windows" to count.toDouble(), "trainFromMs" to time(p.trainStart).toDouble(), "trainToMs" to time(p.trainEnd).toDouble(),
        "checkFromMs" to time(p.validationStart).toDouble(), "checkToMs" to time(p.validationEnd).toDouble(), "testFromMs" to time(p.testStart).toDouble(), "testToMs" to time(p.testEnd).toDouble())

    private fun say(kind: ResearchEventKind, p: FoldPlan, text: String, more: Map<String, Double> = emptyMap()) = ResearchProbe.role(ResearchRole.VALIDATION) {
        ResearchProbe.current()?.emit(kind, "window-${p.index + 1}", time(p.trainStart), time(p.testEnd), text = text, values = places(p) + more)
    }

    fun started(p: FoldPlan, variants: Int) = say(ResearchEventKind.WALK_FORWARD_WINDOW_STARTED, p, "Trains $variants ${if (variants == 1) "version" else "versions"}. $split.")

    fun frozen(p: FoldPlan, version: String, score: Double) = say(ResearchEventKind.WALK_FORWARD_WINDOW_FROZEN, p, version, mapOf("score" to score))

    fun finished(r: WalkForwardFoldResult) = finished(r.plan, r.selectedVariant.orEmpty(), r.testReport?.metrics, r.validationReason)

    fun finished(p: FoldPlan, version: String, m: MetricsSnapshot?, untested: String) {
        say(ResearchEventKind.WALK_FORWARD_WINDOW_COMPLETED, p, if (m == null) untested else "$version: ${m.tradeCount} trades, ${String.format(Locale.ROOT, "%+.2f", m.netReturnPct)} % on bars that training did not see.",
            if (m == null) mapOf("tested" to 0.0) else mapOf("tested" to 1.0, "trades" to m.tradeCount.toDouble(), "returnPct" to m.netReturnPct))
    }
}
