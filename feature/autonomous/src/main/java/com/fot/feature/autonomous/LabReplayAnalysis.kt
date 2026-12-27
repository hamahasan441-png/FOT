package com.fot.feature.autonomous

import com.fot.core.autonomous.execution.SimulatedTrade
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val utc = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC)
internal fun replayUtc(ms: Long): String = utc.format(Instant.ofEpochMilli(ms)) + " UTC"
internal fun capital(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

/** Each sample depends only on the initial deposit and closes up to the sample. */
internal class ReplayCapital(private val initial: Double, private val equity: List<Double>) {
    private val peaks = DoubleArray(equity.size)
    private val worst = DoubleArray(equity.size)

    init {
        var peak = initial
        var maxFall = 0.0
        for (i in equity.indices) {
            peak = maxOf(peak, equity[i])
            maxFall = maxOf(maxFall, 100 * (1 - equity[i] / peak))
            peaks[i] = peak
            worst[i] = maxFall
        }
    }

    fun returnPct(at: Int) = 100 * (equity[at] / initial - 1)
    fun drawdownPct(at: Int) = 100 * (1 - equity[at] / peaks[at])
    fun maxDrawdownPct(at: Int) = worst[at]
}

/** Convert the plot coordinate with the same minimum column count as the candle renderer. */
internal fun replayHit(visible: IntRange, fraction: Float): Int? {
    if (fraction !in 0f..1f || visible.isEmpty()) return null
    val slots = maxOf(12, visible.last - visible.first + 1)
    val hit = visible.first + (fraction * slots).toInt().coerceAtMost(slots - 1)
    return hit.takeIf { it in visible }
}

/** Resolve the first bar on or after each event once, including simultaneous entries and exits. */
internal fun eventBars(times: LongArray, events: List<Long>): List<Int> = events.mapNotNull { ms ->
    val hit = times.binarySearch(ms)
    (if (hit < 0) hit.inv() else hit).takeIf { it in times.indices }
}.distinct().sorted()

internal fun jumpEvent(events: List<Int>, at: Int, last: Int, forward: Boolean): Int {
    val hit = events.binarySearch(at)
    val next = if (hit < 0) hit.inv() else hit + 1
    val previous = (if (hit < 0) hit.inv() else hit) - 1
    return if (forward) events.getOrNull(next) ?: last else events.getOrNull(previous) ?: 0
}

/** One bar every 400 ms at 1×. Batch bars at high speeds and never skip past the end. */
internal enum class ReplaySpeed(val label: String, val nanosPerBar: Long) {
    HALF("0.5×", 800_000_000), NORMAL("1×", 400_000_000), FIVE("5×", 80_000_000),
    TWENTY("20×", 20_000_000), HUNDRED("100×", 4_000_000);

    fun next() = entries[(ordinal + 1) % entries.size]
    fun position(start: Int, elapsedNanos: Long, last: Int) =
        (start + elapsedNanos.coerceAtLeast(0) / nanosPerBar).coerceAtMost(last.toLong()).toInt()
}

internal data class ReplayEntry(val price: Double, val filled: Double, val risk: Double)

/** The final average price and size may include partial fills from later bars. */
internal fun SimulatedTrade.entryAt(stamp: Long): ReplayEntry? {
    if (stamp < entryTimeMs) return null
    if (stamp >= exitTimeMs || fills.isEmpty()) return ReplayEntry(entryPrice, quantity, initialRiskAmount)
    var units = 0.0
    var value = 0.0
    for (fill in fills) {
        if (fill.side != "ENTRY" || fill.timeMs > stamp) continue
        units += fill.quantity
        value += fill.quantity * fill.price
    }
    return if (units > 0) ReplayEntry(value / units, units, units * riskPerUnit) else null
}

/** Build only the fields that the owner can know at this point in the simulation. */
internal fun SimulatedTrade.inspection(stamp: Long): List<Pair<String, String>> {
    val entry = entryAt(stamp) ?: return emptyList()
    return buildList {
        add("Entry" to replayUtc(entryTimeMs))
        add(direction.label to entry.price.toString())
        add("Filled quantity" to entry.filled.toString())
        add("Initial stop" to initialStopPrice.toString())
        add("Target" to targetPrice.toString())
        add("Initial risk" to capital(entry.risk))
        if (entryReason.isNotBlank()) add("Entry reason" to entryReason)
        if (stamp < exitTimeMs) {
            add("Status" to "Open")
            return@buildList
        }
        add("Exit" to replayUtc(exitTimeMs))
        add("Exit price" to exitPrice.toString())
        add("Exit reason" to exitReason)
        add("Bars held" to durationBars.toString())
        add("Gross P&L" to LabView.signed(grossPnl))
        add("Commission" to capital(commission))
        add("Spread" to capital(spreadCost))
        add("Slippage" to capital(slippageCost))
        add("Swap" to capital(swapCost))
        add("Total costs" to capital(totalCosts))
        add("Net P&L" to LabView.signed(netPnl))
        add("Risk multiple" to LabView.signed(rMultiple) + " R")
        if (ambiguousIntrabar) add("Intrabar assumption" to intrabarAssumption)
    }
}
