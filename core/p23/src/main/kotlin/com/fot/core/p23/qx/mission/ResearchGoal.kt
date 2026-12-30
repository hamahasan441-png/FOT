package com.fot.core.p23.qx.mission

import com.fot.core.common.format.plainDigits
import com.fot.core.model.AssetClass
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.researcher.SchoolLibrary
import com.fot.core.p23.marketdata.live.Brokers
import com.fot.core.p23.qx.QxRecipeFamily
import kotlinx.serialization.Serializable

/** What a mission looks at. Every topic has its own studies and rules. */
@Serializable
enum class MissionTopic(val label: String) {
    LEVELS("Support and resistance"), TREND("Trend"), REVERSION("Return to the mean"), FACTORS("Factors"), PATTERNS("Patterns"),
    /** Strategies that a search builds from parts. */
    STRATEGIES("Search for strategies"),
    /** What comes before large moves, against ordinary ones. */
    MOVES("Conditions before large moves");

    companion object {
        fun of(family: QxRecipeFamily): MissionTopic = when (family) {
            QxRecipeFamily.EMA_CROSS, QxRecipeFamily.EMA_RSI_CONFIRM -> TREND
            QxRecipeFamily.RSI_REVERSION -> REVERSION
            QxRecipeFamily.FACTOR_SCORE -> FACTORS
            QxRecipeFamily.LEVEL_BOUNCE -> LEVELS
            QxRecipeFamily.DNA -> STRATEGIES
        }
    }
}

/** The instruction of the owner, as far as FOT can read it without a model. Nothing is guessed. */
@Serializable
data class ResearchGoal(
    val text: String,
    /** The name that the owner used, such as "gold", or empty. */
    val market: String = "",
    /** Symbols that mean this market. A longer symbol such as XAUUSD matches the beginning XAU. */
    val symbols: List<String> = emptyList(),
    val timeframe: Timeframe? = null,
    /** Length of history in days, or null when the text names none. */
    val days: Int? = null,
    val topics: List<MissionTopic> = MissionTopic.entries,
    /** The owner wants to see the evidence on the chart when the research is complete. */
    val onChart: Boolean = false,
    /** The first and the last time that the owner chose in the form, or null for all of the history. */
    val fromMs: Long? = null,
    val toMs: Long? = null,
) {
    val deepResearch: Boolean get() = deepWords.containsMatchIn(text)

    /** Text missions and chat previews share the same defaults. Dataset forms set their own timeframe. */
    fun forMission(): ResearchGoal = if (deepResearch) copy(
        timeframe = timeframe ?: Timeframe.H1,
        topics = MissionTopic.entries,
    ) else this

    fun matches(instrument: String): Boolean {
        val name = plain(instrument.substringAfterLast(':'))
        val bank = Brokers.dukascopy(name)
        // NAS100, US100 and USATECH.IDXUSD are one index of Dukascopy.
        return symbols.any { symbol ->
            when {
                name == symbol -> true
                bank != null && Brokers.dukascopy(symbol) == bank -> true
                !name.startsWith(symbol) -> false
                // BTC/USD must never select BTC/USDT or BTC/USDC by prefix.
                InstrumentClassifier.classify(name) == AssetClass.CRYPTO -> InstrumentClassifier.isCoin(symbol)
                else -> InstrumentClassifier.classify(name) != AssetClass.UNKNOWN
            }
        }
    }

    companion object {
        const val MAX_TEXT = 600
        private val names: Map<String, List<String>> = buildMap {
            listOf("gold", "گۆڵد", "زێڕ", "زێر", "ئاڵتوون").forEach { put(it, listOf("XAU", "GOLD")) }
            listOf("silver", "زیو").forEach { put(it, listOf("XAG", "SILVER")) }
            listOf("platinum", "پلاتین").forEach { put(it, listOf("XPT", "PLATINUM")) }
            put("copper", listOf("XCU", "COPPER"))
            listOf("bitcoin", "بیتکۆین").forEach { put(it, listOf("BTC", "XBT")) }
            listOf("ethereum", "ئیسریۆم").forEach { put(it, listOf("ETH")) }
        }
        private val topicWords = mapOf(
            MissionTopic.LEVELS to listOf("support", "resistance", "level", "s/r", "ئاست", "پشتگیری", "بەرگری"),
            MissionTopic.TREND to listOf("trend", "momentum", "moving average", "ڕەوت", "ترێند"),
            MissionTopic.REVERSION to listOf("reversion", "revert", "oversold", "overbought", "گەڕانەوە بۆ ناوەند"),
            MissionTopic.FACTORS to listOf("factor", "formula", "alpha", "indicator", "فاکتەر", "فۆرمول", "ئیندیکەیتەر", "ئیندیکاتۆر", "نیشاندەر"),
            MissionTopic.PATTERNS to listOf("pattern", "shape", "harmonic", "double top", "double bottom", "head and shoulders", "triangle", "engulfing", "order block", "fair value gap",
                "نموونە", "پاتێرن", "پاترن", "پاتەرن", "هارمۆنیک"),
            // "Strategy" alone says nothing about the topic: every goal is about one.
            MissionTopic.MOVES to listOf("large move", "big move", "major move", "large movement", "big movement", "major movement", "precede", "before a move", "before moves",
                "volatility expansion", "expansion", "breakout", "spike", "explosive", "جووڵەی گەورە"),
            MissionTopic.STRATEGIES to listOf("strategy search", "search for strategies", "strategy dna", "evolve", "evolution", "گەشەپێدانی ستراتیژ"),
        )
        private val chartWords = listOf("on my chart", "on the chart", "to my chart", "to the chart", "in my chart", "سەر چارت", "چارتەکەم")
        /** "For example" in Sorani holds the word for a pattern. */
        private val forExample = Regex("(بۆ|وەک|وەکو) نموونە")
        private const val MINUTE = "(?:m|min|minutes?|خولەکی?)"
        private const val HOUR = "(?:h|hours?|کاتژمێری?|سەعاتی?)"
        private val counts = mapOf("a" to 1, "an" to 1, "one" to 1, "last" to 1, "past" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "nine" to 9, "twelve" to 12,
            "یەک" to 1, "دوو" to 2, "سێ" to 3, "چوار" to 4, "پێنج" to 5, "شەش" to 6, "نۆ" to 9, "دوانزە" to 12)
        private val count = "(\\d+|${counts.keys.joinToString("|")})"
        private val units = listOf("(?:years?|ساڵی?)" to 365, "(?:months?|مانگی?)" to 30, "(?:weeks?|هەفتەی?)" to 7, "(?:days?|ڕۆژی?)" to 1)
        private const val START = "(?<![\\p{L}\\p{N}])"
        private const val END = "(?![\\p{L}\\p{N}])"

        private val deepWords = Regex("${START}(?:deep[ -]research|توێژینەوەی قووڵ|لێکۆڵینەوەی قووڵ)$END", RegexOption.IGNORE_CASE)

        internal fun plain(symbol: String) = symbol.uppercase().filter { it.isLetterOrDigit() }

        /** [known] are the instruments of the catalog: their exact names are understood too. */
        fun parse(text: String, known: Collection<String> = emptyList()): ResearchGoal {
            val clean = plainDigits(text.trim())
            val lower = clean.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace(Regex("\\s+"), " ")
            val (market, symbols) = market(clean, lower, known)
            val said = lower.replace(forExample, "")
            val topics = topicWords.filterValues { words -> words.any { it in said } }.keys.toList()
            val scope = if (SchoolLibrary.requested(lower).isNotEmpty())
                (topics + MissionTopic.STRATEGIES).distinct() else topics.ifEmpty { MissionTopic.entries }
            return ResearchGoal(text.trim().take(MAX_TEXT), market, symbols, timeframe(lower), days(lower), scope, chartWords.any { it in lower })
        }

        private fun market(text: String, lower: String, known: Collection<String>): Pair<String, List<String>> {
            val tokens = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}/:._-]*").findAll(text).map { it.value.trimEnd('.', ':', '-', '_', '/') }.toList()
            // An exact name comes first: "gold XAUUSD" means that symbol.
            for (t in tokens) {
                val name = plain(t.substringAfterLast(':'))
                if (name.length >= 3 && (known.any { plain(it) == name } || (InstrumentClassifier.classify(t) != AssetClass.UNKNOWN && names.keys.none { it == t.lowercase() } &&
                        // Short words of a sentence can be names of coins: near, link, dot.
                        (name.length >= 6 || t == t.uppercase())))) return t to listOf(name)
            }
            val word = names.keys.mapNotNull { n -> Regex(START + Regex.escape(n) + if (n[0] < '\u0080') END else "").find(lower)?.let { n to it.range.first } }.minByOrNull { it.second }?.first ?: return "" to emptyList()
            return word to names.getValue(word)
        }

        private fun timeframe(lower: String): Timeframe? {
            fun of(minutes: Int) = Timeframe.entries.firstOrNull { it.minutes == minutes }
            Regex("$START([mhd])(\\d{1,2})$END").find(lower)?.let { m ->
                val n = m.groupValues[2].toInt()
                of(when (m.groupValues[1]) { "m" -> n; "h" -> n * 60; else -> n * 1440 })?.let { return it }
            }
            Regex("$START(\\d{1,2})[ -]?$MINUTE$END").find(lower)?.let { m -> of(m.groupValues[1].toInt())?.let { return it } }
            Regex("$START(\\d{1,2})[ -]?$HOUR$END").find(lower)?.let { m -> of(m.groupValues[1].toInt() * 60)?.let { return it } }
            if (Regex("${START}یەک[ -]?$HOUR$END").containsMatchIn(lower)) return Timeframe.H1
            return when {
                Regex("$START(?:hourly|1d|daily|ڕۆژانە)$END").find(lower) == null -> null
                "hourly" in lower -> Timeframe.H1
                else -> Timeframe.D1
            }
        }

        private fun days(lower: String): Int? {
            for ((unit, days) in units) {
                Regex("$START$count[ -]?$unit$END").find(lower)?.let { m ->
                    val n = m.groupValues[1].let { counts[it] ?: it.toIntOrNull() } ?: return null
                    return (n.toLong() * days).takeIf { it in 1..3_650 }?.toInt()
                }
            }
            return when {
                Regex("${START}ساڵێک").find(lower) != null -> 365
                Regex("${START}مانگێک").find(lower) != null -> 30
                else -> null
            }
        }
    }
}
