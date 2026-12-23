package com.fot.core.indicators.factor

/** What a factor needs from the data, apart from closed bars. */
enum class FactorNeed(val text: String) {
    TRADED_VOLUME("volume traded on an exchange"),
    VWAP("the traded value of every bar"),
    PANEL("several instruments on the same time axis"),
    PERPETUAL("the funding or the positions of a perpetual future"),
}

/** One formula of the library. [id] is the ID of the bundled Alpha Zoo catalog. */
class Factor(val id: String, val expression: FactorExpression) {
    val family: String get() = id.substringBefore('_')

    val needs: Set<FactorNeed> = buildSet {
        if (FactorField.VOLUME in expression.fields) add(FactorNeed.TRADED_VOLUME)
        if (FactorField.VWAP in expression.fields) add(FactorNeed.VWAP)
        if (expression.crossSectional) add(FactorNeed.PANEL)
        if (expression.fields.any { it.ofFutures }) add(FactorNeed.PERPETUAL)
    }
}

/**
 * The one registry of computable factors. Each is a formula in the language of [FactorExpression];
 * there is no other factor code.
 *
 * The formulas follow the implementations of HKUDS/Vibe-Trading at
 * ec6b67afcb0d5fd0f18d05ad55aadd3632888b2c (MIT) of Qlib158, Kakushadze's 101 Formulaic Alphas,
 * the GTJA 191 report and simple academic proxies. `FactorLibraryTest` compares every one with
 * values from that code. See the notices in the bundled `qx/zoo`. Only the `futures` family is from this app: the
 * plain level and the change of each value that an exchange publishes about a perpetual.
 *
 * Left out: formulas that need sector labels, a benchmark, factor returns or fundamentals, the
 * correlation-network factor, and GTJA 143, whose value grows with the length of the history.
 */
object FactorLibrary {
    /** A cross-section of fewer instruments is not ranked. */
    const val MIN_PANEL = 5

    private val texts: Map<String, String> by lazy {
        val map = LinkedHashMap<String, String>()
        for (line in FORMULAS.lineSequence()) if (line.isNotBlank()) {
            val (id, formula) = line.trim().split(": ", limit = 2)
            check(map.put(id, formula) == null) { "Repeated factor $id" }
        }
        for ((name, formula) in BAR) map["qlib158_$name"] = formula
        for ((name, formula) in ROLLING) for (n in WINDOWS) map["qlib158_$name$n"] = formula.replace("#", n.toString())
        for ((name, formula) in FUTURES) map["futures_$name"] = formula
        map
    }
    private val parsed = java.util.concurrent.ConcurrentHashMap<String, Factor>()

    val ids: Set<String> get() = texts.keys

    fun find(id: String): Factor? {
        val text = texts[id] ?: return null
        return parsed.getOrPut(id) {
            try { Factor(id, FactorExpression.parse(expand(text))) } catch (e: FactorSyntaxException) {
                throw IllegalStateException("$id: ${e.message}", e)
            }
        }
    }

    fun all(): List<Factor> = texts.keys.map { find(it)!! }

    /** IDs of other formulas that calculate exactly the same. */
    fun sameCalculation(id: String): List<String> {
        val print = find(id)?.expression?.fingerprint ?: return emptyList()
        return byFingerprint[print].orEmpty() - id
    }

    private val byFingerprint: Map<String, List<String>> by lazy {
        all().groupBy({ it.expression.fingerprint }, { it.id })
    }

    /**
     * Formulas that give the same signal although their normal forms differ: the order of a scaled value is the order of the
     * value, and a / (a + b) is 1 - b / (a + b). `FormulaValuesTest` compares the values of all pairs and finds no others.
     */
    private val EQUAL_VALUES = listOf(listOf("alpha101_029", "gtja191_157"), listOf("gtja191_049", "gtja191_050", "gtja191_051"))

    /** Formulas in groups that say the same: in a group one formula is another one times a number, plus a number. */
    val signals: List<List<Factor>> by lazy {
        val joined = EQUAL_VALUES.flatMap { group -> group.map { find(it)!!.expression.signalFingerprint to find(group[0])!!.expression.signalFingerprint } }.toMap()
        all().groupBy { f -> f.expression.signalFingerprint.let { joined[it] ?: it } }.values.toList()
    }
    private val signalOf: Map<String, List<Factor>> by lazy { signals.flatMap { group -> group.map { it.id to group } }.toMap() }

    /** IDs of other formulas that say the same, also when they are scaled, moved or turned around. */
    fun sameSignal(id: String): List<String> = signalOf[id].orEmpty().map { it.id } - id

    /** Replaces the shared parts written in capitals. ADV20 is the mean volume of 20 bars. */
    private fun expand(text: String): String {
        var result = text
        repeat(4) {
            result = PART.replace(result) { match ->
                val name = match.value
                if (name.startsWith("ADV")) "mean(volume, ${name.drop(3)})" else {
                    val digits = name.takeLastWhile { it.isDigit() }
                    "(" + (PARTS[name] ?: PARTS.getValue(name.dropLast(digits.length) + "#").replace("#", digits)) + ")"
                }
            }
        }
        return result
    }

    private val PART = Regex("[A-Z][A-Z0-9]*")
    private val WINDOWS = listOf(5, 10, 20, 30, 60)

    private val PARTS = mapOf(
        "PC" to "delay(close, 1)",
        "DC" to "delta(close, 1)",
        "RET" to "delta(close, 1) / delay(close, 1)",
        "MKT" to "RET - demean(RET)",
        "MID" to "(high + low) / 2",
        "TYPICAL" to "(high + low + close) / 3",
        "FLOW" to "((close - low) - (high - close)) / (high - low)",
        "SIGN3" to "sign(DC) + sign(delay(DC, 1)) + sign(delay(DC, 2))",
        "BEND" to "(delay(close, 20) - delay(close, 10)) / 10 - (delay(close, 10) - close) / 10",
        "TRUERANGE" to "max(max(high - low, abs(PC - high)), abs(PC - low))",
        "STOCH#" to "(close - ts_min(low, #)) / (ts_max(high, #) - ts_min(low, #)) * 100",
        "BELOWHIGH#" to "(ts_max(high, #) - close) / (ts_max(high, #) - ts_min(low, #)) * 100",
        "REACH" to "if(close > PC, close - min(low, PC), if(close < PC, close - max(high, PC), 0))",
        "SIGNEDVOL" to "if(close > PC, volume, if(close < PC, -1 * volume, 0))",
        "WIDERMOVE" to "max(abs(delta(high, 1)), abs(delta(low, 1)))",
        "UPMOVE" to "if(delta(high + low, 1) > 0, WIDERMOVE, 0)",
        "DOWNMOVE" to "if(delta(high + low, 1) < 0, WIDERMOVE, 0)",
        "OPENUP" to "if(open <= delay(open, 1), 0, max(high - open, delta(open, 1)))",
        "OPENDOWN" to "if(open >= delay(open, 1), 0, max(open - low, delta(open, 1)))",
        "OPENDROP" to "if(open < delay(open, 1), max(open - low, delta(open, 1)), 0)",
        "RSI#" to "sma(max(DC, 0), #, 1) / sma(abs(DC), #, 1) * 100",
        "LOGTREND" to "sma(sma(sma(log(close), 13, 2), 13, 2), 13, 2)",
        "TRUEPOS#" to "(close - sum(min(low, PC), #)) / sum(max(high, PC) - min(low, PC), #)",
        "DRIFT20" to "pow(close / delay(close, 19), 0.05) - 1",
        "EXCESS" to "RET - sma(RET, 61, 2)",
        "SQDIFF" to "(RET - DRIFT20) * (RET - DRIFT20)",
        // Directional movement as the report writes it: LD is the fall of the low, HD the rise of the high.
        // The report divides both sums by the true range, which cancels in the ratio.
        "LD" to "delay(low, 1) - low",
        "HD" to "high - delay(high, 1)",
        "DIP" to "sum(if(and(LD > 0, LD > HD), LD, 0), 14)",
        "DIM" to "sum(if(and(HD > 0, HD > LD), HD, 0), 14)",
        "DIRECTIONAL" to "abs(DIP - DIM) / (DIP + DIM) * 100",
        "HPC" to "abs(high - PC)",
        "LPC" to "abs(low - PC)",
        "HPL" to "abs(high - delay(low, 1))",
        "OPC" to "abs(PC - delay(open, 1)) / 4",
        "SWING" to "16 * (close - PC + (close - open) / 2 + PC - delay(open, 1)) / " +
            "if(and(HPC > LPC, HPC > HPL), HPC + LPC / 2 + OPC, if(and(LPC > HPL, LPC > HPC), LPC + HPC / 2 + OPC, HPL + OPC)) * max(HPC, LPC)",
    )

    private val FUTURES = mapOf(
        "funding" to "funding",
        "funding_move" to "funding - mean(funding, 60)",
        "interest_move" to "delta(open_interest, 20) / delay(open_interest, 20)",
        // Contracts that were opened or closed, in the direction in which the price went meanwhile.
        "interest_side" to "delta(open_interest, 20) / delay(open_interest, 20) * sign(delta(close, 20))",
        "turnover" to "mean(volume, 20) / mean(open_interest, 20)",
        "crowd" to "long_short",
        "crowd_move" to "long_short / mean(long_short, 60)",
        "top" to "top_long_short / long_short",
        "top_move" to "top_long_short / mean(top_long_short, 60)",
    )

    private val BAR = mapOf(
        "kmid" to "(close - open) / open",
        "klen" to "(high - low) / open",
        "kmid2" to "(close - open) / (high - low)",
        "kup" to "(high - max(open, close)) / open",
        "kup2" to "(high - max(open, close)) / (high - low)",
        "klow" to "(min(open, close) - low) / open",
        "klow2" to "(min(open, close) - low) / (high - low)",
        "ksft" to "(2 * close - high - low) / open",
        "ksft2" to "(2 * close - high - low) / (high - low)",
    )

    private val ROLLING = mapOf(
        "roc" to "delay(close, #) / close",
        "ma" to "mean(close, #) / close",
        "std" to "std(close, #) / close",
        "beta" to "slope(close, #) / close",
        "rsqr" to "rsqr(close, #)",
        "resi" to "resi(close, #) / close",
        "max" to "ts_max(high, #) / close",
        "min" to "ts_min(low, #) / close",
        "qtlu" to "quantile(close, #, 0.8) / close",
        "qtld" to "quantile(close, #, 0.2) / close",
        "rank" to "ts_rank(close, #)",
        "rsv" to "(close - ts_min(low, #)) / (ts_max(high, #) - ts_min(low, #))",
        "imax" to "ts_argmax(high, #) / #",
        "imin" to "ts_argmin(low, #) / #",
        "imxd" to "(ts_argmax(high, #) - ts_argmin(low, #)) / #",
        "cntp" to "mean(close > PC, #)",
        "cntn" to "mean(close < PC, #)",
        "cntd" to "mean(close > PC, #) - mean(close < PC, #)",
        "sump" to "sum(max(DC, 0), #) / sum(abs(DC), #)",
        "sumn" to "sum(max(-1 * DC, 0), #) / sum(abs(DC), #)",
        "sumd" to "(sum(max(DC, 0), #) - sum(max(-1 * DC, 0), #)) / sum(abs(DC), #)",
        "vma" to "mean(volume, #) / (volume + 1e-12)",
        "vstd" to "std(volume, #) / (volume + 1e-12)",
        "corr" to "corr(close, log(volume + 1), #)",
        "cord" to "corr(close / PC, log(volume / delay(volume, 1) + 1), #)",
        "wvma" to "std(abs(RET) * volume, #) / mean(abs(RET) * volume, #)",
        "vsump" to "sum(max(delta(volume, 1), 0), #) / sum(abs(delta(volume, 1)), #)",
        "vsumn" to "sum(max(-1 * delta(volume, 1), 0), #) / sum(abs(delta(volume, 1)), #)",
        "vsumd" to "(sum(max(delta(volume, 1), 0), #) - sum(max(-1 * delta(volume, 1), 0), #)) / sum(abs(delta(volume, 1)), #)",
    )

    private const val FORMULAS = """
academic_bab: zscore(-1 * cov(RET, MKT, 252) / cov(MKT, MKT, 252))
academic_carhart_mom: zscore((delay(close, 21) - delay(close, 252)) / delay(close, 252))
academic_cma: zscore(-1 * delta(log(mean(volume, 60) + 1), 60))
academic_high52w: zscore(close / ts_max(close, 252))
academic_hml: zscore(-1 * (close / delay(close, 252) - 1))
academic_illiq: zscore(mean(abs(RET) / (close * volume), 21))
academic_mkt_rf: zscore(close / delay(close, 21) - 1)
academic_retskew: zscore(-1 * skew(RET, 60))
academic_rmw: zscore(-1 * std(RET, 60))
academic_smb: zscore(-1 * log(mean(volume * close, 60) + 1))
academic_strev: zscore(-1 * (close / delay(close, 21) - 1))
alpha101_001: rank(ts_argmax(pow(if(RET < 0, std(RET, 20), close), 2), 5)) - 0.5
alpha101_002: -1 * corr(rank(delta(log(volume), 2)), rank((close - open) / open), 6)
alpha101_003: -1 * corr(rank(open), rank(volume), 10)
alpha101_004: -1 * ts_rank(rank(low), 9)
alpha101_005: rank(open - mean(vwap, 10)) * (-1 * abs(rank(close - vwap)))
alpha101_006: -1 * corr(open, volume, 10)
alpha101_007: if(ADV20 < volume, -1 * ts_rank(abs(delta(close, 7)), 60) * sign(delta(close, 7)), -1)
alpha101_008: -1 * rank(delta(sum(open, 5) * sum(RET, 5), 10))
alpha101_009: if(ts_min(DC, 5) > 0, DC, if(ts_max(DC, 5) < 0, DC, -1 * DC))
alpha101_010: rank(if(ts_min(DC, 4) > 0, DC, if(ts_max(DC, 4) < 0, DC, -1 * DC)))
alpha101_011: (rank(ts_max(vwap - close, 3)) + rank(ts_min(vwap - close, 3))) * rank(delta(volume, 3))
alpha101_012: sign(delta(volume, 1)) * (-1 * delta(close, 1))
alpha101_013: -1 * rank(cov(rank(close), rank(volume), 5))
alpha101_014: -1 * rank(delta(RET, 3)) * corr(open, volume, 10)
alpha101_015: -1 * sum(rank(corr(rank(high), rank(volume), 3)), 3)
alpha101_016: -1 * rank(cov(rank(high), rank(volume), 5))
alpha101_017: -1 * rank(ts_rank(close, 10)) * rank(delta(DC, 1)) * rank(ts_rank(volume / ADV20, 5))
alpha101_018: -1 * rank(std(abs(close - open), 5) + (close - open) + corr(close, open, 10))
alpha101_019: -1 * sign(close - delay(close, 7) + delta(close, 7)) * (1 + rank(1 + sum(RET, 250)))
alpha101_020: -1 * rank(open - delay(high, 1)) * rank(open - PC) * rank(open - delay(low, 1))
alpha101_021: if(mean(close, 8) + std(close, 8) < mean(close, 2), -1, if(mean(close, 2) < mean(close, 8) - std(close, 8), 1, if(volume / ADV20 >= 1, 1, -1)))
alpha101_022: -1 * (delta(corr(high, volume, 5), 5) * rank(std(close, 20)))
alpha101_023: if(mean(high, 20) < high, -1 * delta(high, 2), 0)
alpha101_024: if(delta(mean(close, 100), 100) / delay(close, 100) <= 0.05, -1 * (close - ts_min(close, 100)), -1 * delta(close, 3))
alpha101_025: rank(-1 * RET * ADV20 * vwap * (high - close))
alpha101_026: -1 * ts_max(corr(ts_rank(volume, 5), ts_rank(high, 5), 5), 3)
alpha101_027: if(rank(sum(corr(rank(volume), rank(vwap), 6), 2) / 2) > 0.5, -1, 1)
alpha101_028: scale(corr(ADV20, low, 5) + MID - close)
alpha101_029: ts_min(rank(rank(scale(log(ts_min(rank(rank(-1 * rank(delta(close, 5)))), 2))))), 5) + ts_rank(delay(-1 * RET, 6), 5)
alpha101_030: (1 - rank(SIGN3)) * sum(volume, 5) / sum(volume, 20)
alpha101_031: rank(rank(rank(decay(-1 * rank(rank(delta(close, 10))), 10)))) + rank(-1 * delta(close, 3)) + sign(scale(corr(ADV20, low, 12)))
alpha101_032: scale(mean(close, 7) - close) + 20 * scale(corr(vwap, delay(close, 5), 230))
alpha101_033: rank(-1 * (1 - open / close))
alpha101_034: rank(1 - rank(std(RET, 2) / std(RET, 5)) + (1 - rank(DC)))
alpha101_035: ts_rank(volume, 32) * (1 - ts_rank(close + high - low, 16)) * (1 - ts_rank(RET, 32))
alpha101_036: 2.21 * rank(corr(close - open, delay(volume, 1), 15)) + 0.7 * rank(open - close) + 0.73 * rank(ts_rank(delay(-1 * RET, 6), 5)) + rank(abs(corr(vwap, ADV20, 6))) + 0.6 * rank((mean(close, 200) - open) * (close - open))
alpha101_037: rank(corr(delay(open - close, 1), close, 200)) + rank(open - close)
alpha101_038: -1 * rank(ts_rank(close, 10)) * rank(close / open)
alpha101_039: -1 * rank(delta(close, 7) * (1 - rank(decay(volume / ADV20, 9)))) * (1 + rank(sum(RET, 250)))
alpha101_040: -1 * rank(std(high, 10)) * corr(high, volume, 10)
alpha101_041: pow(high * low, 0.5) - vwap
alpha101_042: rank(vwap - close) / rank(vwap + close)
alpha101_043: ts_rank(volume / ADV20, 20) * ts_rank(-1 * delta(close, 7), 8)
alpha101_044: -1 * corr(high, rank(volume), 5)
alpha101_045: -1 * (rank(mean(delay(close, 5), 20)) * corr(close, volume, 2) * rank(corr(sum(close, 5), sum(close, 20), 2)))
alpha101_046: if(BEND > 0.25, -1, if(BEND < 0, 1, -1 * DC))
alpha101_047: rank(1 / close) * volume / ADV20 * (high * rank(high - close) / mean(high, 5)) - rank(vwap - delay(vwap, 5))
alpha101_049: if(BEND < -0.1, 1, -1 * DC)
alpha101_050: -1 * ts_max(rank(corr(rank(volume), rank(vwap), 5)), 5)
alpha101_051: if(BEND < -0.05, 1, -1 * DC)
alpha101_052: (-1 * ts_min(low, 5) + delay(ts_min(low, 5), 5)) * rank((sum(RET, 240) - sum(RET, 20)) / 220) * ts_rank(volume, 5)
alpha101_053: -1 * delta(((close - low) - (high - close)) / (close - low), 9)
alpha101_054: -1 * ((low - close) * pow(open / close, 5)) / (low - high)
alpha101_055: -1 * corr(rank((close - ts_min(low, 12)) / (ts_max(high, 12) - ts_min(low, 12))), rank(volume), 6)
alpha101_056: -1 * rank(sum(RET, 10) / sum(sum(RET, 2), 3)) * rank(RET)
alpha101_057: -1 * (close - vwap) / decay(rank(ts_argmax(close, 30)), 2)
alpha101_060: -1 * (2 * scale(rank(FLOW * volume)) - scale(rank(ts_argmax(close, 10))))
alpha101_061: rank(vwap - ts_min(vwap, 16)) < rank(corr(vwap, ADV180, 18))
alpha101_062: -1 * (rank(corr(vwap, sum(ADV20, 22), 10)) < rank(rank(open) + rank(open) < rank(MID) + rank(high)))
alpha101_064: -1 * (rank(corr(sum(open * 0.178404 + low * 0.821596, 13), sum(ADV120, 13), 17)) < rank(delta(MID * 0.178404 + vwap * 0.821596, 4)))
alpha101_065: -1 * (rank(corr(open * 0.00817205 + vwap * 0.99182795, sum(ADV60, 9), 6)) < rank(open - ts_min(open, 14)))
alpha101_066: -1 * (rank(decay(delta(vwap, 4), 7)) + ts_rank(decay((low * 0.96633 + low * 0.03367 - vwap) / (open - MID), 11), 7))
alpha101_068: -1 * (ts_rank(corr(rank(high), rank(ADV15), 9), 14) < rank(delta(close * 0.518371 + low * 0.481629, 1)))
alpha101_071: max(ts_rank(decay(corr(ts_rank(close, 3), ts_rank(ADV180, 12), 18), 4), 16), ts_rank(decay(pow(rank(low + open - (vwap + vwap)), 2), 16), 4))
alpha101_072: rank(decay(corr(MID, ADV40, 9), 10)) / rank(decay(corr(ts_rank(vwap, 4), ts_rank(volume, 19), 7), 3))
alpha101_073: -1 * max(rank(decay(delta(vwap, 5), 3)), ts_rank(decay(-1 * delta(open * 0.147155 + low * 0.852845, 2) / (open * 0.147155 + low * 0.852845), 3), 17))
alpha101_074: -1 * (rank(corr(close, sum(ADV30, 37), 15)) < rank(corr(rank(high * 0.0261661 + vwap * 0.9738339), rank(volume), 11)))
alpha101_075: rank(corr(vwap, volume, 4)) < rank(corr(rank(low), rank(ADV50), 12))
alpha101_077: min(rank(decay(MID + high - (vwap + high), 20)), rank(decay(corr(MID, ADV40, 3), 6)))
alpha101_078: rank(corr(sum(low * 0.352233 + vwap * 0.647767, 20), sum(ADV40, 20), 7)) * rank(corr(rank(vwap), rank(volume), 6))
alpha101_081: -1 * (rank(sum(log(rank(pow(rank(corr(vwap, sum(ADV10, 50), 8)), 4))), 15)) < rank(corr(rank(vwap), rank(volume), 5)))
alpha101_083: rank(delay((high - low) / mean(close, 5), 2)) * rank(rank(volume)) / ((high - low) / mean(close, 5) / (vwap - close))
alpha101_084: pow(ts_rank(vwap - ts_max(vwap, 15), 21), delta(close, 5))
alpha101_085: rank(corr(high * 0.876703 + close * 0.123297, ADV30, 10)) * rank(corr(ts_rank(MID, 4), ts_rank(volume, 10), 7))
alpha101_086: -1 * (ts_rank(corr(close, sum(ADV20, 15), 6), 20) < rank(open + close - (vwap + open)))
alpha101_088: min(rank(decay(rank(open) + rank(low) - (rank(high) + rank(close)), 8)), ts_rank(decay(corr(ts_rank(close, 8), ts_rank(ADV60, 20), 8), 7), 3))
alpha101_092: min(ts_rank(decay(MID + close < low + open, 15), 19), ts_rank(decay(corr(rank(low), rank(ADV30), 8), 7), 7))
alpha101_094: -1 * rank(vwap - ts_min(vwap, 12)) * ts_rank(corr(ts_rank(vwap, 20), ts_rank(ADV60, 4), 18), 3)
alpha101_095: rank(open - ts_min(open, 13)) < ts_rank(pow(rank(corr(sum(MID, 19), sum(ADV40, 19), 13)), 5), 12)
alpha101_096: -1 * max(ts_rank(decay(corr(rank(vwap), rank(volume), 4), 4), 8), ts_rank(decay(ts_argmax(corr(ts_rank(close, 7), ts_rank(ADV60, 4), 4), 13), 14), 13))
alpha101_098: rank(decay(corr(vwap, sum(ADV5, 26), 5), 7)) - rank(decay(ts_rank(ts_argmin(corr(rank(open), rank(ADV15), 21), 9), 7), 8))
alpha101_099: -1 * (rank(corr(sum(MID, 20), sum(ADV60, 20), 9)) < rank(corr(low, volume, 6)))
alpha101_101: (close - open) / (high - low + 0.001)
gtja191_001: -1 * corr(rank(delta(log(volume), 1)), rank((close - open) / open), 6)
gtja191_002: -1 * delta(FLOW, 1)
gtja191_003: sum(REACH, 6)
gtja191_004: if(mean(close, 8) + std(close, 8) < mean(close, 2), -1, if(mean(close, 2) < mean(close, 8) - std(close, 8), 1, if(volume / ADV20 > 1, 1, -1)))
gtja191_005: -1 * ts_max(corr(ts_rank(volume, 5), ts_rank(high, 5), 5), 3)
gtja191_006: -1 * rank(sign(delta(open * 0.85 + high * 0.15, 4)))
gtja191_007: (rank(ts_max(vwap - close, 3)) + rank(ts_min(vwap - close, 3))) * rank(delta(volume, 3))
gtja191_008: -1 * rank(delta(MID * 0.2 + vwap * 0.8, 4))
gtja191_009: sma(delta(MID, 1) * ((high - low) / volume), 7, 2)
gtja191_010: rank(ts_max(pow(if(RET < 0, std(RET, 20), close), 2), 5))
gtja191_011: sum(FLOW * volume, 6)
gtja191_012: rank(open - mean(vwap, 10)) * (-1 * rank(abs(close - vwap)))
gtja191_013: pow(high * low, 0.5) - vwap
gtja191_014: delta(close, 5)
gtja191_015: open / PC - 1
gtja191_016: -1 * ts_max(rank(corr(rank(volume), rank(vwap), 5)), 5)
gtja191_017: pow(rank(vwap - ts_max(vwap, 15)), delta(close, 5))
gtja191_018: close / delay(close, 5)
gtja191_019: if(close < delay(close, 5), delta(close, 5) / delay(close, 5), if(close > delay(close, 5), delta(close, 5) / close, 0))
gtja191_020: (close / delay(close, 6) - 1) * 100
gtja191_021: slope(mean(close, 6), 6)
gtja191_022: sma(delta(close / mean(close, 6) - 1, 3), 12, 1)
gtja191_023: sma(if(close > PC, std(close, 20), 0), 20, 1) / (sma(if(close > PC, std(close, 20), 0), 20, 1) + sma(if(close <= PC, std(close, 20), 0), 20, 1)) * 100
gtja191_024: sma(delta(close, 5), 5, 1)
gtja191_025: -1 * rank(delta(close, 7) * (1 - rank(decay(volume / ADV20, 9)))) * (1 + rank(sum(RET, 250)))
gtja191_026: mean(close, 7) - close + corr(vwap, delay(close, 5), 230)
gtja191_027: gwma((close / delay(close, 3) - 1) * 100 + (close / delay(close, 6) - 1) * 100, 12)
gtja191_028: 3 * sma(STOCH9, 3, 1) - 2 * sma(sma(STOCH9, 3, 1), 3, 1)
gtja191_029: (close / delay(close, 6) - 1) * volume
gtja191_031: (close / mean(close, 12) - 1) * 100
gtja191_032: -1 * sum(rank(corr(rank(high), rank(volume), 3)), 3)
gtja191_033: (-1 * ts_min(low, 5) + delay(ts_min(low, 5), 5)) * rank((sum(RET, 240) - sum(RET, 20)) / 220) * ts_rank(volume, 5)
gtja191_034: mean(close, 12) / close
gtja191_035: -1 * min(rank(decay(delta(open, 1), 15)), rank(decay(corr(volume, open * 0.65 + open * 0.35, 17), 7)))
gtja191_036: rank(sum(corr(rank(volume), rank(vwap), 6), 2))
gtja191_037: -1 * rank(delta(sum(open, 5) * sum(RET, 5), 10))
gtja191_038: if(mean(high, 20) < high, -1 * delta(high, 2), 0)
gtja191_039: -1 * (rank(decay(delta(close, 2), 8)) - rank(decay(corr(vwap * 0.3 + open * 0.7, sum(ADV180, 37), 14), 12)))
gtja191_040: sum(if(close > PC, volume, 0), 26) / sum(if(close <= PC, volume, 0), 26) * 100
gtja191_041: -1 * rank(ts_max(delta(vwap, 3), 5))
gtja191_042: -1 * rank(std(high, 10)) * corr(high, volume, 10)
gtja191_043: sum(SIGNEDVOL, 6)
gtja191_044: ts_rank(decay(corr(low, ADV10, 7), 6), 4) + ts_rank(decay(delta(vwap, 3), 10), 15)
gtja191_045: rank(delta(close * 0.6 + open * 0.4, 1)) * rank(corr(vwap, ADV150, 15))
gtja191_046: (mean(close, 3) + mean(close, 6) + mean(close, 12) + mean(close, 24)) / (4 * close)
gtja191_047: sma(BELOWHIGH6, 9, 1)
gtja191_048: -1 * rank(SIGN3) * (sum(volume, 5) / sum(volume, 20))
gtja191_049: sum(DOWNMOVE, 12) / (sum(DOWNMOVE, 12) + sum(UPMOVE, 12))
gtja191_050: sum(UPMOVE, 12) / (sum(DOWNMOVE, 12) + sum(UPMOVE, 12)) - sum(DOWNMOVE, 12) / (sum(DOWNMOVE, 12) + sum(UPMOVE, 12))
gtja191_051: sum(UPMOVE, 12) / (sum(DOWNMOVE, 12) + sum(UPMOVE, 12))
gtja191_052: sum(max(high - delay(TYPICAL, 1), 0), 26) / sum(max(delay(TYPICAL, 1) - low, 0), 26) * 100
gtja191_053: mean(close > PC, 12) * 100
gtja191_054: -1 * rank(std(abs(close - open), 10) + (close - open) + corr(close, open, 10))
gtja191_055: sum(SWING, 20)
gtja191_056: rank(open - ts_min(open, 12)) < rank(pow(rank(corr(sum(MID, 19), sum(ADV40, 19), 13)), 5))
gtja191_057: sma(STOCH9, 3, 1)
gtja191_058: mean(close > PC, 20) * 100
gtja191_059: sum(REACH, 20)
gtja191_060: sum(FLOW * volume, 20)
gtja191_061: -1 * max(rank(decay(delta(vwap, 1), 12)), rank(decay(rank(corr(low, ADV80, 8)), 17)))
gtja191_062: -1 * corr(high, rank(volume), 5)
gtja191_063: sma(max(DC, 0), 6, 1) / sma(abs(DC), 6, 1) * 100
gtja191_064: -1 * max(rank(decay(corr(rank(vwap), rank(volume), 4), 4)), rank(decay(ts_max(corr(rank(close), rank(ADV60), 4), 13), 14)))
gtja191_065: mean(close, 6) / close
gtja191_066: (close / mean(close, 6) - 1) * 100
gtja191_067: sma(max(DC, 0), 24, 1) / sma(abs(DC), 24, 1) * 100
gtja191_068: sma(delta(MID, 1) * ((high - low) / volume), 15, 2)
gtja191_069: (sum(OPENUP, 20) - sum(OPENDOWN, 20)) / max(sum(OPENUP, 20), sum(OPENDOWN, 20))
gtja191_070: std(vwap * volume, 6)
gtja191_071: (close / mean(close, 24) - 1) * 100
gtja191_072: sma(BELOWHIGH6, 15, 1)
gtja191_073: -1 * (ts_rank(decay(decay(corr(close, volume, 10), 16), 4), 5) - rank(decay(corr(vwap, ADV30, 4), 3)))
gtja191_074: rank(corr(sum(low * 0.35 + vwap * 0.65, 20), sum(ADV40, 20), 7)) + rank(corr(rank(vwap), rank(volume), 6))
gtja191_075: sum(and(close > open, delta(close - demean(close), 1) < 0), 50) / sum(delta(close - demean(close), 1) < 0, 50)
gtja191_076: std(abs(RET) / volume, 20) / mean(abs(RET) / volume, 20)
gtja191_077: min(rank(decay(MID + high - (vwap + high), 20)), rank(decay(corr(MID, ADV40, 3), 6)))
gtja191_078: (TYPICAL - mean(TYPICAL, 12)) / (0.015 * mean(abs(close - mean(TYPICAL, 12)), 12))
gtja191_079: sma(max(DC, 0), 12, 1) / sma(abs(DC), 12, 1) * 100
gtja191_080: (volume / delay(volume, 5) - 1) * 100
gtja191_081: sma(volume, 21, 2)
gtja191_082: sma(BELOWHIGH6, 20, 1)
gtja191_083: -1 * rank(cov(rank(high), rank(volume), 5))
gtja191_084: sum(SIGNEDVOL, 20)
gtja191_085: ts_rank(volume / ADV20, 20) * ts_rank(-1 * delta(close, 7), 8)
gtja191_086: if(BEND > 0.25, -1, if(BEND < 0, 1, -1 * DC))
gtja191_087: -1 * (rank(decay(delta(vwap, 4), 7)) + ts_rank(decay((low * 0.9 + low * 0.1 - vwap) / (open - MID), 11), 7))
gtja191_088: (close / delay(close, 20) - 1) * 100
gtja191_089: 2 * (sma(close, 13, 2) - sma(close, 27, 2) - sma(sma(close, 13, 2) - sma(close, 27, 2), 10, 2))
gtja191_090: -1 * rank(corr(rank(vwap), rank(volume), 5))
gtja191_091: -1 * rank(close - ts_max(close, 5)) * rank(corr(ADV40, low, 5))
gtja191_092: -1 * max(rank(decay(delta(close * 0.35 + vwap * 0.65, 2), 3)), ts_rank(decay(abs(corr(ADV180, close, 13)), 5), 15))
gtja191_093: sum(OPENDROP, 20)
gtja191_094: sum(SIGNEDVOL, 30)
gtja191_095: std(vwap * volume, 20)
gtja191_096: sma(sma(STOCH9, 3, 1), 3, 1)
gtja191_097: std(volume, 10)
gtja191_098: if(delta(mean(close, 100), 100) / delay(close, 100) <= 0.05, -1 * (close - ts_min(close, 100)), -1 * delta(close, 3))
gtja191_099: -1 * rank(cov(rank(close), rank(volume), 5))
gtja191_100: std(volume, 20)
gtja191_101: -1 * (rank(corr(close, sum(ADV30, 37), 15)) < rank(corr(rank(high * 0.1 + vwap * 0.9), rank(volume), 11)))
gtja191_102: sma(max(delta(volume, 1), 0), 6, 1) / sma(abs(delta(volume, 1)), 6, 1) * 100
gtja191_103: (1 + ts_argmin(low, 20)) / 20 * 100
gtja191_104: -1 * (delta(corr(high, volume, 5), 5) * rank(std(close, 20)))
gtja191_105: -1 * corr(rank(open), rank(volume), 10)
gtja191_106: delta(close, 20)
gtja191_107: -1 * rank(open - delay(high, 1)) * rank(open - PC) * rank(open - delay(low, 1))
gtja191_108: -1 * pow(rank(high - ts_min(high, 2)), rank(corr(vwap, ADV120, 6)))
gtja191_109: sma(high - low, 10, 2) / sma(sma(high - low, 10, 2), 10, 2)
gtja191_110: sum(max(high - PC, 0), 20) / sum(max(PC - low, 0), 20) * 100
gtja191_111: sma(FLOW * volume, 11, 2) - sma(FLOW * volume, 4, 2)
gtja191_112: (sum(max(DC, 0), 12) - sum(max(-1 * DC, 0), 12)) / (sum(max(DC, 0), 12) + sum(max(-1 * DC, 0), 12)) * 100
gtja191_113: -1 * (rank(mean(delay(close, 5), 20)) * corr(close, volume, 2) * rank(corr(sum(close, 5), sum(close, 20), 2)))
gtja191_114: rank(delay((high - low) / mean(close, 5), 2)) * rank(rank(volume)) / ((high - low) / mean(close, 5) / (vwap - close))
gtja191_115: pow(rank(corr(high * 0.9 + close * 0.1, ADV30, 10)), rank(corr(ts_rank(MID, 4), ts_rank(volume, 10), 7)))
gtja191_116: slope(close, 20)
gtja191_117: ts_rank(volume, 32) * (1 - ts_rank(close + high - low, 16)) * (1 - ts_rank(RET, 32))
gtja191_118: sum(high - open, 20) / sum(open - low, 20) * 100
gtja191_119: rank(decay(corr(vwap, sum(ADV5, 26), 5), 7)) - rank(decay(ts_rank(ts_min(corr(rank(open), rank(ADV15), 21), 9), 7), 8))
gtja191_120: rank(vwap - close) / rank(vwap + close)
gtja191_121: -1 * pow(rank(vwap - ts_min(vwap, 12)), ts_rank(corr(ts_rank(vwap, 20), ts_rank(ADV60, 2), 18), 3))
gtja191_122: delta(LOGTREND, 1) / delay(LOGTREND, 1)
gtja191_123: -1 * (rank(corr(sum(MID, 20), sum(ADV60, 20), 9)) < rank(corr(low, volume, 6)))
gtja191_124: (close - vwap) / decay(rank(ts_max(close, 30)), 2)
gtja191_125: rank(decay(corr(vwap, ADV80, 17), 20)) / rank(decay(delta(close * 0.5 + vwap * 0.5, 3), 16))
gtja191_126: TYPICAL
gtja191_127: 100 * pow(mean((close / ts_max(close, 12) - 1) * (close / ts_max(close, 12) - 1), 12), 0.5)
gtja191_128: 100 - 100 / (1 + sum(if(TYPICAL > delay(TYPICAL, 1), TYPICAL * volume, 0), 14) / sum(if(TYPICAL < delay(TYPICAL, 1), TYPICAL * volume, 0), 14))
gtja191_129: sum(max(-1 * DC, 0), 12)
gtja191_130: rank(decay(corr(MID, ADV40, 9), 10)) / rank(decay(corr(rank(vwap), rank(volume), 7), 3))
gtja191_131: pow(rank(delta(vwap, 1)), ts_rank(corr(close, ADV50, 18), 18))
gtja191_132: mean(vwap * volume, 20)
gtja191_133: (1 + ts_argmax(high, 20)) / 20 * 100 - (1 + ts_argmin(low, 20)) / 20 * 100
gtja191_134: (close / delay(close, 12) - 1) * volume
gtja191_135: sma(delay(close / delay(close, 20), 1), 20, 1)
gtja191_136: -1 * rank(delta(RET, 3)) * corr(open, volume, 10)
gtja191_137: SWING
gtja191_138: -1 * (rank(decay(delta(low * 0.7 + vwap * 0.3, 3), 20)) - ts_rank(decay(ts_rank(corr(ts_rank(low, 8), ts_rank(ADV60, 17), 5), 19), 16), 7))
gtja191_139: -1 * corr(open, volume, 10)
gtja191_140: min(rank(decay(rank(open) + rank(low) - (rank(high) + rank(close)), 8)), ts_rank(decay(corr(ts_rank(close, 8), ts_rank(ADV60, 20), 8), 7), 3))
gtja191_141: -1 * rank(corr(rank(high), rank(ADV15), 9))
gtja191_142: -1 * rank(ts_rank(close, 10)) * rank(delta(DC, 1)) * rank(ts_rank(volume / ADV20, 5))
gtja191_144: sum(if(DC < 0, abs(RET) / (vwap * volume), 0), 20) / sum(DC < 0, 20)
gtja191_145: (ADV9 - ADV26) / ADV12 * 100
gtja191_146: mean(EXCESS, 20) * EXCESS / sma(EXCESS * EXCESS, 60, 2)
gtja191_147: slope(mean(close, 12), 12)
gtja191_148: -1 * (rank(corr(open, sum(ADV60, 9), 6)) < rank(open - ts_min(open, 14)))
gtja191_150: TYPICAL * volume
gtja191_151: sma(delta(close, 20), 20, 1)
gtja191_152: sma(mean(delay(sma(delay(close / delay(close, 9), 1), 9, 1), 1), 12) - mean(delay(sma(delay(close / delay(close, 9), 1), 9, 1), 1), 26), 9, 1)
gtja191_153: (mean(close, 3) + mean(close, 6) + mean(close, 12) + mean(close, 24)) / 4
gtja191_154: -1 * (vwap - ts_min(vwap, 16) < corr(vwap, ADV180, 18))
gtja191_155: sma(volume, 13, 2) - sma(volume, 27, 2) - sma(sma(volume, 13, 2) - sma(volume, 27, 2), 10, 2)
gtja191_156: -1 * max(rank(decay(delta(vwap, 5), 3)), rank(decay(-1 * delta(open * 0.15 + low * 0.85, 2) / (open * 0.15 + low * 0.85), 3)))
gtja191_157: ts_min(rank(rank(log(ts_min(rank(rank(-1 * rank(delta(close, 5)))), 2)))), 5) + ts_rank(delay(-1 * RET, 6), 5)
gtja191_158: (high - sma(close, 15, 2) - (low - sma(close, 15, 2))) / close
gtja191_159: (TRUEPOS6 * 288 + TRUEPOS12 * 144 + TRUEPOS24 * 72) / 504 * 100
gtja191_160: sma(std(close, 20) * (close <= PC), 20, 1)
gtja191_161: mean(TRUERANGE, 12)
gtja191_162: (RSI12 - ts_min(RSI12, 12)) / (ts_max(RSI12, 12) - ts_min(RSI12, 12))
gtja191_163: rank(-1 * RET * ADV20 * vwap * (high - close))
gtja191_164: sma((1 / if(DC > 0, DC, 1) - ts_min(1 / if(DC > 0, DC, 1), 12)) / (high - low) * 100, 13, 2)
gtja191_165: (ts_max(sum(close - mean(close, 48), 48), 48) - ts_min(sum(close - mean(close, 48), 48), 48)) / std(close, 48)
gtja191_166: -20 * pow(19, 1.5) * sum(RET - mean(RET, 20), 20) / (342 * pow(sum(RET * RET, 20), 1.5))
gtja191_167: sum(max(DC, 0), 12)
gtja191_168: -1 * volume / ADV20
gtja191_169: sma(mean(delay(sma(DC, 9, 1), 1), 12) - mean(delay(sma(DC, 9, 1), 1), 26), 10, 1)
gtja191_170: rank(1 / close) * volume / ADV20 * (high * rank(high - close) / mean(high, 5)) - rank(vwap - delay(vwap, 5))
gtja191_171: -1 * ((low - close) * pow(open / close, 5)) / (close - high)
gtja191_172: mean(DIRECTIONAL, 6)
gtja191_173: 3 * sma(close, 13, 2) - 2 * sma(sma(close, 13, 2), 13, 2) + LOGTREND
gtja191_174: sma(std(close, 20) * (close > PC), 20, 1)
gtja191_175: mean(TRUERANGE, 6)
gtja191_176: corr(rank((close - ts_min(low, 12)) / (ts_max(high, 12) - ts_min(low, 12))), rank(volume), 6)
gtja191_177: (1 + ts_argmax(high, 20)) / 20 * 100
gtja191_178: RET * volume
gtja191_179: rank(corr(vwap, volume, 4)) * rank(corr(rank(low), rank(ADV50), 12))
gtja191_180: if(ADV20 < volume, -1 * ts_rank(abs(delta(close, 7)), 60) * sign(delta(close, 7)), -1 * volume)
gtja191_183: (ts_max(sum(close - mean(close, 24), 24), 24) - ts_min(sum(close - mean(close, 24), 24), 24)) / std(close, 24)
gtja191_184: rank(corr(delay(open - close, 1), close, 200)) + rank(open - close)
gtja191_185: rank(-1 * pow(1 - open / close, 2) * sign(1 - open / close))
gtja191_186: (mean(DIRECTIONAL, 6) + delay(mean(DIRECTIONAL, 6), 6)) / 2
gtja191_187: sum(OPENUP, 20)
gtja191_188: (high - low - sma(high - low, 11, 2)) / sma(high - low, 11, 2) * 100
gtja191_189: mean(abs(close - mean(close, 6)), 6)
gtja191_190: log((sum(RET > DRIFT20, 20) - 1) * sum(if(RET < DRIFT20, SQDIFF, 0), 20) / (sum(RET < DRIFT20, 20) * sum(if(RET > DRIFT20, SQDIFF, 0), 20)))
gtja191_191: corr(ADV20, low, 5) + MID - close
"""
}
