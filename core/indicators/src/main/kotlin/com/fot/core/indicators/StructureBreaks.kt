package com.fot.core.indicators

import com.fot.core.model.Candle

/** The last candle against a move that later closed beyond a swing. It is known from bar [knownAt] on. */
class OrderBlock internal constructor(val index: Int, val low: Double, val high: Double, val rising: Boolean, val knownAt: Int)

/**
 * Closes beyond the last confirmed swing. A break in the direction of the last one continues the structure, and one
 * against it is a turn. Bar t uses the bars 0..t only, and each swing is broken once.
 */
object StructureBreaks {
    const val SIDE_BARS = 5
    private const val MAX_BACK = 40

    class Bar internal constructor(
        val index: Int,
        /** 1 for a close above the last swing high, -1 for one below the last swing low, otherwise 0. */
        val broke: Int,
        /** The break goes against the one before it. */
        val turn: Boolean,
        /** The first return to an order block whose bar closes on the side it came from. */
        val risingVisit: OrderBlock?, val fallingVisit: OrderBlock?,
    )

    fun walk(candles: List<Candle>, side: Int = SIDE_BARS, maxAge: Int = SwingLevels.MAX_AGE, onBar: (Bar) -> Unit) {
        val found = SwingLevels.pivots(candles, side, side)
        val blocks = ArrayList<OrderBlock>()
        var next = 0
        var high: Pivot? = null
        var low: Pivot? = null
        var last = 0
        for (t in candles.indices) {
            val bar = candles[t]
            var rising: OrderBlock? = null
            var falling: OrderBlock? = null
            blocks.removeAll { t - it.index > maxAge }
            val used = ArrayList<OrderBlock>()
            for (b in blocks) {
                if (!(if (b.rising) bar.low <= b.high else bar.high >= b.low)) continue
                used += b
                val holds = if (b.rising) bar.close >= b.low else bar.close <= b.high
                if (holds) { if (b.rising) rising = b else falling = b }
            }
            blocks.removeAll(used)
            val up = high?.let { bar.close > it.price } == true
            val down = low?.let { bar.close < it.price } == true
            // A close cannot be above the last high and below the last low unless the swings lie the wrong way round, and then neither tells anything.
            val broke = if (up == down) 0 else if (up) 1 else -1
            val turn = broke != 0 && last == -broke
            if (broke != 0) {
                val from = maxOf(0, t - MAX_BACK)
                (t - 1 downTo from).firstOrNull { i -> if (up) candles[i].close < candles[i].open else candles[i].close > candles[i].open }
                    ?.let { i -> OrderBlock(i, candles[i].low, candles[i].high, up, t) }
                    // The bar of the break must have left the candle behind.
                    ?.takeIf { if (up) bar.low > it.high else bar.high < it.low }?.let(blocks::add)
                last = broke
            }
            if (up) high = null
            if (down) low = null
            while (next < found.size && found[next].confirmedAt <= t) { val p = found[next++]; if (p.isHigh) high = p else low = p }
            onBar(Bar(t, broke, turn, rising, falling))
        }
    }
}

private val STRUCTURE_PARAMS = listOf(p("side", "Bars on each side of a swing", StructureBreaks.SIDE_BARS.toDouble(), 2.0, 50.0))

internal object StructureShiftIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "structure_shift", name = "Structure Breaks", category = IndicatorCategory.TREND,
        description = "1 on a bar that closes beyond the last confirmed swing. A break against the last one is a turn, any other one a continuation.",
        params = STRUCTURE_PARAMS,
        outputs = listOf("continued_up" to "Break upwards", "continued_down" to "Break downwards", "turned_up" to "Turn upwards", "turned_down" to "Turn downwards").map { (k, l) -> outSpec(k, l, IndicatorPane.SEPARATE_PANE) },
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 2 * StructureBreaks.SIDE_BARS,
        missingDataBehavior = "Null during the first bars, before any swing can be confirmed.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 2 * params.getValue("side").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val side = params.getValue("side").toInt()
        val lines = List(4) { Num.arr(input.candles.size) }
        StructureBreaks.walk(input.candles, side) { b -> if (b.index >= 2 * side) {
            lines.forEach { it[b.index] = 0.0 }
            if (b.broke != 0) lines[(if (b.turn) 2 else 0) + (if (b.broke > 0) 0 else 1)][b.index] = 1.0
        } }
        return rawResult(metadata, params, input.candles.size, metadata.outputs.mapIndexed { i, o -> o.key to lines[i] })
    }
}

internal object OrderBlockIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "order_block", name = "Order Block Visits", category = IndicatorCategory.TREND,
        description = "1 on the first return to the last candle against a move that closed beyond a swing, when the bar closes on the side it came from.",
        params = STRUCTURE_PARAMS,
        outputs = listOf(outSpec("rising", "Visit from above", IndicatorPane.SEPARATE_PANE), outSpec("falling", "Visit from below", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 2 * StructureBreaks.SIDE_BARS,
        missingDataBehavior = "Null during the first bars, before any swing can be confirmed.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 2 * params.getValue("side").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val side = params.getValue("side").toInt()
        val rising = Num.arr(input.candles.size)
        val falling = Num.arr(input.candles.size)
        StructureBreaks.walk(input.candles, side) { b -> if (b.index >= 2 * side) {
            rising[b.index] = if (b.risingVisit != null) 1.0 else 0.0
            falling[b.index] = if (b.fallingVisit != null) 1.0 else 0.0
        } }
        return rawResult(metadata, params, input.candles.size, listOf("rising" to rising, "falling" to falling))
    }
}
