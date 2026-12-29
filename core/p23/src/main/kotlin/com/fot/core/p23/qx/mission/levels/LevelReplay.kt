package com.fot.core.p23.qx.mission.levels

import com.fot.core.model.Candle
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.DAY
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

@Serializable
data class LevelTrade(
    val event: String, val direction: Int, val decisionMs: Long, val orderMs: Long,
    val entryMs: Long, val exitMs: Long, val entry: Double, val exit: Double,
    val stop: Double, val target: Double, val quantity: Double, val risk: Double,
    val gross: Double, val spread: Double, val slippage: Double, val fees: Double,
    val net: Double, val reason: String, val ambiguous: Boolean,
) {
    val r get() = net / risk
    val day get() = entryMs - entryMs % DAY
    init {
        require(risk > 0 && quantity > 0 && (gross + spread + slippage + fees + net + risk).isFinite())
        require(entryMs >= orderMs && exitMs >= entryMs && orderMs >= decisionMs)
        require(abs(gross - spread - slippage - fees - net) <= 1e-6 * maxOf(1.0, abs(gross), abs(net)))
    }
}

internal data class ReplayResult(val trades: List<LevelTrade>, val excluded: Map<String, Int>, val incomplete: Boolean)

/** One ledger for all controls and stress scenarios. Prices and spread are in quote currency per unit.
 * Market orders pay adverse slippage and round outwards. A protective limit never fills worse than its limit.
 * A decision at t can use only a quote timestamped at or after t + latency. A stale order expires after one bar.
 */
internal class LevelReplay(
    private val request: LevelRequest, private val signals: List<Decision>, private val range: UtcRange,
    private val costFactor: Double = 1.0, private val extraDelay: Long = 0L,
    private val watch: LevelWatch? = null,
) {
    private val costs = request.costs
    private val tick = costs.tickSize
    private val half = costs.halfSpread
    private val slip = costs.slippagePct / 100 * costFactor
    private var lastTime = Long.MIN_VALUE
    private var cursor = 0
    private val trades = mutableListOf<LevelTrade>()
    private val excluded = linkedMapOf<String, Int>()
    private data class Position(
        val d: Decision, val entryTime: Long, val entry: Double, val stop: Double, val target: Double,
        val units: Double, val entryMid: Double, val entryHalf: Double, val exitBy: Long,
    )
    private var position: Position? = null
    private val delay = request.latencyMs + extraDelay
    val neededAt: Long get() = if (position != null) lastTime else signals.getOrNull(cursor)?.let { it.at + delay } ?: Long.MAX_VALUE

    init {
        require(costFactor.isFinite() && costFactor >= 0.0 && extraDelay >= 0)
        require(signals.zipWithNext().all { (a, b) -> a.at <= b.at })
    }

    private fun skip(reason: String) { excluded[reason] = (excluded[reason] ?: 0) + 1 }

    /** '+' buys at ask, '-' sells at bid. The mid is unchanged when a stress widens the spread. */
    private fun round(value: Double, side: Int): Double =
        tick * (if (side > 0) ceil(value / tick - 1e-8) else floor(value / tick + 1e-8))

    private fun market(mid: Double, h: Double, side: Int) = round((mid + side * h) * (1 + side * slip), side)

    private fun enter(d: Decision, at: Long, mid: Double, h: Double) {
        val sessionEnd = at - at % DAY + CLOSE
        if (d.at < range.from || at >= range.until || at >= d.at + delay + BAR || at / DAY != d.at / DAY) return skip("expired")
        if (at >= sessionEnd - BAR) return skip("session close")
        val s = d.sign
        val price = market(mid, h, s)
        val stop = round(price - s * d.atr, -s)
        val distance = abs(price - stop)
        val target = round(price + s * 1.5 * distance, s)
        if (distance <= 0.0 || minOf(price, stop, target) <= 0.0) return skip("invalid risk")
        val units = request.cashRisk / distance
        // Count the fill bar. A market exit is submitted after the twelfth close.
        val expiry = (at - at % BAR) + 12 * BAR
        watch?.opened(d, at, price, stop, target)
        position = Position(d, at, price, stop, target, units, mid, h, minOf(expiry, sessionEnd) + request.latencyMs)
    }

    private fun exit(p: Position, at: Long, mid: Double, h: Double, reason: String, ambiguous: Boolean = false) {
        val s = p.d.sign
        val exit = if (reason == "target") p.target else market(mid, h, -s)
        val gross = (mid - p.entryMid) * s * p.units
        val spread = (p.entryHalf + h) * p.units
        val slippage = ((p.entry - p.entryMid) * s - p.entryHalf + (mid - exit) * s - h) * p.units
        val financing = costs.swapPerBar * ((at - p.entryTime) / BAR) * p.units
        val fees = costs.commission(p.units, p.entry) + costs.commission(p.units, exit) + financing
        val net = (exit - p.entry) * s * p.units - fees
        trades += LevelTrade(p.d.id, s, p.d.at, p.d.at, p.entryTime, at, p.entry, exit, p.stop, p.target,
            p.units, abs(p.entry - p.stop) * p.units, gross, spread, slippage, fees, net, reason, ambiguous)
        watch?.closed(trades.last())
        position = null
    }

    private fun atOpen(t: Long, mid: Double, h: Double) {
        require(t >= lastTime && t in range && mid.isFinite() && h.isFinite() && h >= 0 && mid > h) { "Invalid or unordered execution stream." }
        lastTime = t
        val existing = position
        if (existing != null) {
            val s = existing.d.sign
            val executable = mid - s * h
            when {
                s * (executable - existing.stop) <= 0 -> exit(existing, t, mid, h, "stop")
                s * (executable - existing.target) >= 0 -> exit(existing, t, existing.target + s * h, h, "target")
                t >= existing.exitBy -> exit(existing, t, mid, h, if (existing.exitBy % DAY >= CLOSE) "session" else "time")
            }
        }
        while (cursor < signals.size && signals[cursor].at + delay <= t) {
            val d = signals[cursor++]
            if (existing != null || position != null) skip("position open or simultaneous") else enter(d, t, mid, h)
        }
        // A very wide spread may already breach the new stop.
        position?.takeIf { it.entryTime == t }?.let { p ->
            if (p.d.sign * (mid - p.stop) <= h) exit(p, t, mid, h, "stop")
        }
    }

    fun quote(at: Long, bid: Double, ask: Double) {
        require(request.prices == LevelPrices.QUOTES && bid > 0.0 && ask >= bid) { "A genuine uncrossed bid and ask are required." }
        atOpen(at, (ask + bid) / 2, (ask - bid) * 0.5 * costFactor)
    }

    fun bar(b: Candle) {
        require(request.prices != LevelPrices.QUOTES && b.openTimeEpochMs + BAR <= range.until)
        val offset = if (request.prices == LevelPrices.BID) half else 0.0
        val h = half * costFactor
        atOpen(b.openTimeEpochMs, b.open + offset, h)
        val p = position ?: return
        val s = p.d.sign
        val adverse = (if (s > 0) b.low else b.high) + offset - s * h
        val favourable = (if (s > 0) b.high else b.low) + offset - s * h
        val stopped = s * (adverse - p.stop) <= 0
        val hit = s * (favourable - p.target) >= 0
        // Intrabar time is unknown. The close is when the engine can first report the fill.
        when {
            stopped -> exit(p, b.openTimeEpochMs + BAR, p.stop + s * h, h, "stop", hit)
            hit -> exit(p, b.openTimeEpochMs + BAR, p.target + s * h, h, "target")
        }
    }

    fun finish(): ReplayResult {
        val reasons = excluded.toMutableMap()
        if (cursor < signals.size) reasons["no eligible price"] = signals.size - cursor
        if (position != null) reasons["position crosses boundary"] = 1
        return ReplayResult(trades.toList(), reasons, position != null || cursor < signals.size)
    }

    companion object {
        const val CLOSE = 20 * 3_600_000L + 55 * 60_000L
    }
}
