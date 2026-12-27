package com.fot.core.p23.benchmark

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.p23.omega.engine.ExitEngine
import com.fot.core.p23.omega.engine.atr
import com.fot.core.p23.quant.VolatilityForecast
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Judges the risk plan by the rules that docs/RISK_PLAN.md fixed before any number was seen. The first markets set the two
 * constants, and markets that no other measurement has read judge them. It is a measurement and no part of the app.
 */
internal object RiskPlanCheck {
    const val AHEAD = 20
    private const val KNOWN = 2_000
    private const val EVERY = 40
    const val MIN_CASES = 100
    private const val MONTH_MS = 30L * 86_400_000
    private val CURVE = (1..12).map { it * 0.25 }
    private val ASKED = listOf(0.5, 0.75, 1.0, 1.5, 2.0)

    /** One moment of a market: what was known at the close of a bar, and what the next [AHEAD] bars did. Distances are shares of the close. */
    class Case(val series: String, val atMs: Long, /** The stop of today. */ val range: Double, /** The forecast of the usual move. */ val usual: Double, val came: Double, val up: Double, val down: Double) {
        /** Share of the two sides on which the price reached [distance]. */
        fun touched(distance: Double): Double = ((if (up >= distance) 1.0 else 0.0) + (if (down >= distance) 1.0 else 0.0)) / 2
    }

    fun cases(s: MarketSeries): List<Case> {
        val bars = s.candles
        val step = s.timeframe.minutes * 60_000L
        val out = ArrayList<Case>()
        for (end in KNOWN until bars.size - AHEAD step EVERY) {
            val known = bars.subList(end - KNOWN, end)
            val v = VolatilityForecast.of(known, AHEAD, step) ?: continue
            val unit = atr(known).last()?.takeIf { it > 0 } ?: continue
            val close = known.last().close
            val next = bars.subList(end, end + AHEAD)
            val came = VolatilityForecast.sizes(bars.subList(end - 300, end + AHEAD)).takeLast(AHEAD).sum()
            if (!(came > 0)) continue
            out += Case("${s.symbol} ${s.timeframe.label}", known.last().openTimeEpochMs, ExitEngine.STOP_ATR * unit / close, v.sigma, came, next.maxOf { it.high } / close - 1, 1 - next.minOf { it.low } / close)
        }
        return out
    }

    /** The two constants, from the markets that may be learned from. */
    class Learned(val k: Double, /** Chance of a touch at each distance of [CURVE]. */ val curve: List<Double>) {
        fun chance(z: Double): Double = curve[CURVE.indexOf(z)]
    }

    fun learn(cases: List<Case>): Learned = Learned(exp(cases.sumOf { ln(it.range / it.usual) } / cases.size), CURVE.map { z -> cases.sumOf { it.touched(z * it.usual) } / cases.size })

    private fun f(v: Double, digits: Int = 3) = String.format(Locale.ROOT, "%.${digits}f", v)

    /** S1, S2 and N on markets that were never read. [even] judges the even stop of section 3, the second try, instead of the steady one. */
    fun judge(cases: List<Case>, l: Learned, even: Boolean = false) {
        val name = if (even) "even stop" else "steady stop"
        val sure = if (even) 2.5 else 2.0
        val stop: (Case) -> Double = if (even) { c -> sqrt(c.range * l.k * c.usual) } else { c -> l.k * c.usual }
        // S1
        val gains = ArrayList<Pair<Case, Double>>()
        var better = 0
        val bySeries = cases.groupBy { it.series }
        for ((series, own) in bySeries) {
            fun loss(by: (Case) -> Double): List<Double> { val x = own.map { it.came / by(it).let { d -> d * d } }; val mean = x.average(); return x.map { (it / mean).let { r -> r - ln(r) - 1 } } }
            val old = loss { it.range }; val new = loss(stop)
            val gain = old.zip(new) { a, b -> a - b }
            gains += own.zip(gain)
            if (gain.average() > 0) better++
            println("  S1 ${series.padEnd(13)} ${own.size} cases, loss ${f(old.average())} -> ${f(new.average())}, ${f(100 * gain.average() / old.average(), 1)} % smaller, t ${f(VolatilityForecast.sure(gain.toDoubleArray()), 1)}")
        }
        val t = SignalTrust.clustered(gains.map { it.second }, null, gains.map { it.first.atMs / MONTH_MS })
        val s1 = better >= 0.75 * bySeries.size && t > sure
        println("  S1 ${if (s1) "PASSES" else "FAILS"}: smaller in $better of ${bySeries.size} series, t ${f(t, 1)} by months, ${gains.size} cases")

        // S2: the thirds are cut inside each series, because every market has its own usual ratio.
        val frames = cases.groupBy { it.series.substringAfterLast(' ') }
        var s2 = true
        var n = true
        for ((frame, all) in frames) {
            val thirds = all.groupBy { it.series }.values.flatMap { own -> own.sortedBy { it.usual / it.range }.let { o -> o.mapIndexed { i, c -> c to (3 * i / o.size) } } }
            fun gap(by: (Case) -> Double): Pair<List<Double>, Double> {
                val rate = (0..2).map { g -> thirds.filter { it.second == g }.let { x -> x.sumOf { it.first.touched(by(it.first)) } / x.size } }
                return rate to abs(rate[2] - rate[0])
            }
            val (oldRates, old) = gap { it.range }; val (newRates, new) = gap(stop)
            if (new >= old) s2 = false
            println("  S2 $frame: two average ranges touched in ${oldRates.joinToString(" / ") { f(100 * it, 1) }} %, gap ${f(100 * old, 1)}; $name ${newRates.joinToString(" / ") { f(100 * it, 1) }} %, gap ${f(100 * new, 1)} (calm / middle / wild)")
            for (z in ASKED) {
                val said = l.chance(z); val came = all.sumOf { it.touched(z * it.usual) } / all.size
                if (abs(said - came) > 0.05) n = false
                println("  N  $frame: $z usual moves, said ${f(100 * said, 1)} %, came ${f(100 * came, 1)} % in ${all.size} cases")
            }
        }
        println("  S2 ${if (s2) "PASSES" else "FAILS"}\n  N  ${if (n) "PASSES" else "FAILS"}")
    }

    /** C1 and C2: the signals whose costs take more than [limit] of the risk. */
    fun refuse(signals: List<SignalTrust.Case>, limit: Double) {
        val out = signals.filter { it.cost > limit }; val kept = signals.filter { it.cost <= limit }
        fun month(c: SignalTrust.Case) = c.fromMs / MONTH_MS
        println("  ${signals.size} signals, ${out.size} refused, ${kept.size} kept")
        if (out.size < 30 || kept.size < 30) return println("  C1 and C2 cannot be judged with so few.")
        val t1 = SignalTrust.clustered(out.map { it.afterCosts }, null, out.map(::month))
        val t2 = SignalTrust.clustered(signals.map { it.afterCosts }, signals.map { if (it.cost <= limit) 1.0 else 0.0 }, signals.map(::month))
        for ((name, x) in listOf("refused" to out, "kept" to kept)) println("  ${name.padEnd(8)} before costs ${f(x.map { it.result }.average())}, costs ${f(x.map { it.cost }.average())}, after costs ${f(x.map { it.afterCosts }.average())}, sum ${f(x.sumOf { it.afterCosts }, 0)} R")
        println("  C1 ${if (out.map { it.afterCosts }.average() < 0 && t1 < -2) "PASSES" else "FAILS"}: refused after costs t ${f(t1, 1)}")
        println("  C2 ${if (t2 > 2) "PASSES" else "FAILS"}: kept against refused t ${f(t2, 1)}, before costs t ${f(SignalTrust.clustered(signals.map { it.result }, signals.map { if (it.cost <= limit) 1.0 else 0.0 }, signals.map(::month)), 1)}")
    }

    fun tell(l: Learned) = println("  k ${f(l.k, 4)}\n  curve ${CURVE.zip(l.curve).joinToString { (z, p) -> "$z ${f(p, 4)}" }}")

    fun keep(file: File, cases: List<Case>) = file.writeText(cases.joinToString("\n") { listOf(it.series, it.atMs, it.range, it.usual, it.came, it.up, it.down).joinToString(",") })
    fun kept(file: File): List<Case> = file.readLines().filter(String::isNotBlank).map { x -> x.split(',').let { v -> Case(v[0], v[1].toLong(), v[2].toDouble(), v[3].toDouble(), v[4].toDouble(), v[5].toDouble(), v[6].toDouble()) } }
}
