package com.fot.core.p23.agent

import com.fot.core.model.Direction
import com.fot.core.p23.omega.engine.priceText
import com.fot.core.p23.omega.snrz.SnrzEngine
import com.fot.core.p23.omega.snrz.SnrzRequest
import com.fot.core.p23.omega.snrz.SnrzRoute
import com.fot.core.p23.omega.snrz.SnrzTrack
import com.fot.core.p23.omega.snrz.SnrzWords
import java.util.Locale

/** What SNRZ says about the market on the chart, in words. It is what the owner sees, and nothing of it is saved. */
internal object SnrzReadTool {
    const val NAME = "ReadSnrz"

    fun read(request: SnrzRequest): Map<String, String> {
        val scope = ToolExecutionScope.current()
        val report = checkNotNull(SnrzEngine.read(request.input()) { scope?.requireActive(); false })
        val pairs = SnrzRoute.entries.joinToString("\n") { r ->
            val v = report.routes[r]
            val name = "${r.analysis.label} with ${r.confirm.label}"
            if (v == null) "$name: no bars of one of its sizes" else "$name: ${SnrzWords.answer(v, v.running)}. ${v.words} ${v.signals.size} signals on these bars. ${SnrzTrack.of(v.signals).words}"
        }
        val running = report.routes.values.mapNotNull { it.running }.sortedByDescending { it.closedMs }
        val zones = report.frames.entries.joinToString("\n") { (f, v) ->
            val price = v.price ?: return@joinToString "${f.label}: no price"
            "${f.label}, trend ${when (v.trend) { Direction.LONG -> "up"; Direction.SHORT -> "down"; else -> "none" }}, ${v.bars} bars: " +
                v.zones.filter { it.topic != null && !it.spent }.sortedBy { it.away(price) }.take(ZONES).joinToString("; ") { "${if (it.side == Direction.LONG) "buy" else "sell"} ${it.name} ${priceText(it.low)} to ${priceText(it.high)}" }.ifEmpty { "no zone" }
        }
        return mapOf(
            "symbol" to report.symbol, "synthetic" to report.synthetic.toString(), "asOfMs" to report.asOfMs.toString(), "barSizes" to request.series.joinToString { it.timeframe.label },
            "running" to running.joinToString("\n") { s ->
                String.format(Locale.ROOT, "%s, %s with %s, confirmed at %d: entry %s, stop %s, first target %s, second target %s, strength %d of 100. %s", if (s.long) "buy" else "sell", s.route.analysis.label, s.route.confirm.label, s.closedMs,
                    priceText(s.entry), priceText(s.stopNow), if (s.firstMs == null) priceText(s.first) else "reached", priceText(s.second), s.strength, s.reasons.joinToString(" "))
            }.ifEmpty { "none" },
            "pairs" to pairs, "zones" to zones, "plan" to SnrzWords.PLAN, "strength" to SnrzWords.STRENGTH,
            "note" to "${SnrzWords.STANDING} Fixed rules, not a forecast and no advice. No order was made. The bars of every size are loaded only while the chart shows the layer snrz.",
        )
    }

    private const val ZONES = 4
}
