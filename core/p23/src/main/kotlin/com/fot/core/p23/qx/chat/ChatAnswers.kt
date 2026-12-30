package com.fot.core.p23.qx.chat

import com.fot.core.autonomous.live.FoundPlace
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Direction
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgeHit
import com.fot.core.p23.agent.knowledge.KnowledgeOrigin
import com.fot.core.p23.agent.knowledge.KnowledgeSearchResult
import com.fot.core.p23.marketdata.live.TradeFlow
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.marketdata.positions.PositionReading
import com.fot.core.p23.qx.QxBrainRegistry
import com.fot.core.p23.qx.QxMasterAuditState
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxRoleResult
import com.fot.core.p23.qx.QxRoleStatus
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.QxSourceKind
import com.fot.core.p23.qx.evolution.LevelAnswer
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.risk.PortfolioAnswer
import com.fot.core.p23.risk.PortfolioReading
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The language of an answer is the language of the question. */
enum class ChatLanguage {
    ENGLISH, KURDISH;

    companion object {
        fun of(text: String) = if (text.any { it in '\u0600'..'\u06FF' }) KURDISH else ENGLISH
    }
}

/**
 * Writes answers from results that FOT calculated or stored. Every sentence with a value has its
 * evidence line. No language model is involved. A probability is told only when it comes from a model
 * that the owner chose after it did better than chance on new bars.
 */
class ChatAnswers(private val language: ChatLanguage) {
    class Draft(val text: String, val source: String = "", val evidence: List<ChatEvidence> = emptyList(), val warnings: List<String> = emptyList(), val actions: List<ChatAction> = emptyList(), val missionId: String = "")

    private fun say(english: String, kurdish: String) = if (language == ChatLanguage.KURDISH) kurdish else english

    // ------------------------------------------------------------------ chart

    fun chart(study: QxSnapshotStudy, topic: ChartTopic, knowledge: KnowledgeSearchResult? = null, forecast: LevelAnswer? = null, positions: PositionAnswer? = null, flow: ProviderResult<TradeFlow>? = null, market: LiveMarket? = null, share: (KnowledgeHit) -> String = { "" }): Draft {
        val review = study.review
        val report = review.report
        val kind = when (report.source.kind) {
            QxSourceKind.SYNTHETIC_DEMO -> say("demo prices, not a market", "نرخی نموونەیی، بازاڕی ڕاستەقینە نییە")
            QxSourceKind.DECLARED_HISTORICAL -> say("imported dataset", "داتای هاوردەکراو")
            QxSourceKind.EXCHANGE_CLOSED_BARS -> say("closed candles of the exchange", "مۆمی داخراوی بۆرسە")
            QxSourceKind.UNVERIFIED_LIVE -> say("source not verified", "سەرچاوە نەسەلمێنراوە")
        }
        val source = listOfNotNull("${report.symbol} ${report.timeframe.label}", kind, say("${report.visibleBars} closed bars", "${report.visibleBars} مۆمی داخراو").takeIf { report.visibleBars > 0 },
            report.lastClosedAtMs?.let { say("up to ${time(it)}", "تا ${time(it)}") }).joinToString(" · ")
        if (review.state != QxMasterAuditState.CONSISTENT) {
            return Draft(say("I cannot answer from this chart: ", "لەم چارتەوە ناتوانم وەڵام بدەمەوە: ") + (review.issues + report.reasons).joinToString(" "), source)
        }
        val roles = report.results.associateBy { it.roleId }
        val used = LinkedHashSet<String>()
        val text = ArrayList<String>()
        fun part(role: String, sentence: (QxRoleResult) -> String?) { roles[role]?.let { r -> sentence(r)?.let { used += role; text += it } } }

        fun trend() {
            part("B07") { r -> regime(value(r, "current"))?.let { now ->
                val before = regime(value(r, "previous"))
                say("The market is now in $now", "بازاڕ ئێستا: $now") + if (before != null && before != now) say(", one bar earlier in $before.", "، یەک مۆم پێشتر: $before.") else "."
            } }
            part("B02") { r -> if (r.status != QxRoleStatus.AVAILABLE) say("There are too few confirmed swings to name a structure.", "سوینگی پشتڕاستکراو کەمە، بۆیە پێکهاتەی بازاڕ دیار نییە.")
                else say("The swing structure is ${side(r.direction)}.", "پێکهاتەی سوینگەکان ${side(r.direction)}.") }
            part("B06") { r -> r.takeIf { it.status == QxRoleStatus.AVAILABLE }?.evidence?.firstOrNull()?.let { id -> when {
                id.startsWith("MTF_DIVERGENCE") -> say("The higher timeframe points the other way.", "تایمفرەیمی گەورەتر ئاڕاستەی پێچەوانەی هەیە.")
                id.startsWith("MTF_ALIGNED") -> say("The higher timeframe agrees.", "تایمفرەیمی گەورەتر هاوڕایە.")
                else -> say("The higher timeframe is mixed.", "تایمفرەیمی گەورەتر تێکەڵە.")
            } } }
        }
        fun levels() = part("B03") { r ->
            if (r.status != QxRoleStatus.AVAILABLE) say("There is no confirmed level near the price.", "هیچ ئاستێکی پشتڕاستکراو لە نزیک نرخ نییە.")
            else listOfNotNull(
                value(r, "support")?.let(::readable)?.let { say("Nearest support below: $it.", "نزیکترین پشتگیری لە خوارەوە: $it.") } ?: say("No confirmed support below the price.", "هیچ پشتگیرییەکی پشتڕاستکراو لە خوار نرخەوە نییە."),
                value(r, "resistance")?.let(::readable)?.let { say("Nearest resistance above: $it.", "نزیکترین بەرگری لە سەرەوە: $it.") } ?: say("No confirmed resistance above the price.", "هیچ بەرگرییەکی پشتڕاستکراو لە سەر نرخەوە نییە."),
            ).joinToString(" ")
        }
        fun risk() {
            part("B08") { r -> number(r, "One-bar log-return volatility estimate")?.let { say("One bar moves about ${percent(it)} (one standard deviation).", "یەک مۆم نزیکەی ${percent(it)} دەجووڵێت (یەک لادانی پێوانەیی).") } }
            part("B29") { r -> number(r, "Robust deviation")?.let { z ->
                if (z.abs() >= UNUSUAL) say("The last bar was unusual: ${short(z)} robust deviations.", "دوایین مۆم نائاسایی بوو: ${short(z)} لادان.")
                else say("The last bar was within the usual range.", "دوایین مۆم لە مەودای ئاساییدا بوو.")
            } }
        }
        fun sweeps() {
            part("B05") { r -> if (r.status == QxRoleStatus.AVAILABLE) say("The last bars contain a confirmed sweep of a swing level.", "لە دوایین مۆمەکاندا سویپێکی پشتڕاستکراوی ئاستێک هەیە.")
                else say("The last bars contain no confirmed sweep.", "لە دوایین مۆمەکاندا هیچ سویپێکی پشتڕاستکراو نییە.") }
        }
        /** The bars that a line rests on. A role without a value has no place. */
        fun places(role: String): List<FoundPlace> = when {
            market == null || roles[role]?.status != QxRoleStatus.AVAILABLE -> emptyList()
            role == "B03" -> study.levelPlaces(market)
            role == "B02" -> study.swingPlaces(market)
            else -> emptyList()
        }
        val extra = ArrayList<ChatEvidence>()
        when (topic) {
            ChartTopic.TREND -> trend()
            ChartTopic.LEVELS -> {
                levels()
                part("B02") { r -> say("The swing structure is ${side(r.direction)}.", "پێکهاتەی سوینگەکان ${side(r.direction)}.") }
                (forecast as? LevelAnswer.Open)?.let { f ->
                    val level = readable(f.level.toString())
                    val now = percent(BigDecimal(f.probability))
                    val chance = percent(BigDecimal(f.chance))
                    text += if (f.support) say("The price visited the support at $level ${f.barsAgo} bars ago. The level model that you use gives $now that it turns the price there. The chance without the model is $chance.",
                        "نرخ ${f.barsAgo} مۆم پێشتر گەیشتە پشتگیری $level. مۆدێلی ئاستەکان کە بەکاری دەهێنیت $now ئەگەر دەدات کە لەوێوە بگەڕێتەوە. بەبێ مۆدێل ئەگەرەکە $chance ە.")
                    else say("The price visited the resistance at $level ${f.barsAgo} bars ago. The level model that you use gives $now that it turns the price there. The chance without the model is $chance.",
                        "نرخ ${f.barsAgo} مۆم پێشتر گەیشتە بەرگری $level. مۆدێلی ئاستەکان کە بەکاری دەهێنیت $now ئەگەر دەدات کە لەوێوە بگەڕێتەوە. بەبێ مۆدێل ئەگەرەکە $chance ە.")
                    val losses = String.format(java.util.Locale.ROOT, "%.4f / %.4f / %.4f", f.test.lossModel, f.test.lossChance, f.test.lossAverage)
                    extra += ChatEvidence("", "level-model-${f.model.number}", say("Level model ${f.model.number}, tested on ${f.test.visits} visits that no research had read. Log loss of model / chance / average: $losses. Lower is better, costs are not included.",
                        "مۆدێلی ئاستی ${f.model.number}، لەسەر ${f.test.visits} سەردان تاقیکراوەتەوە کە هیچ توێژینەوەیەک نەیخوێندبووەوە. هەڵەی لۆگ بۆ مۆدێل / ئەگەر / تێکڕا: $losses. کەمتر باشترە و تێچوو لەگەڵ نییە."))
                }
            }
            ChartTopic.SWEEPS -> {
                sweeps()
                study.supportSweeps()?.let { s ->
                    text += say("In these bars the price fell below a confirmed swing low and closed above it ${s.events.size} times.", "لەم مۆمانەدا نرخ ${s.events.size} جار چووە خوار سوینگێکی نزم و لە سەرەوەی داخرا.")
                    val lines = s.outcomes.mapNotNull { o -> o.percent?.let { say("${o.bars} bars later: ${signed(it)} on average, ${o.samples} cases", "${o.bars} مۆم دواتر: بە تێکڕا ${signed(it)}، ${o.samples} حاڵەت") } }
                    if (lines.isNotEmpty()) extra += ChatEvidence("", "support-sweeps", lines.joinToString("; ") + say(". A count of past bars, not a tested rule.", ". ژماردنی مۆمەکانی پێشووە، یاسایەکی تاقیکراوە نییە."), places = market?.let { study.sweepPlaces(it, s) }.orEmpty())
                }
            }
            ChartTopic.RISK -> risk()
            ChartTopic.POSITIONS -> when (positions) {
                is PositionAnswer.Known -> { text += positions(positions.reading, report.symbol); extra += positionLine(positions.reading) }
                is PositionAnswer.None -> text += if (positions.off) say(positions.reason, "ڕاپۆرتی پۆزیشنەکان کوژاوەیە. لە ڕێکخستنەکان (Settings) بیکەرەوە.") else say("I cannot tell how large traders stand. ${positions.reason}", "ناتوانم بڵێم بازرگانە گەورەکان چۆن وەستاون. ${positions.reason}")
                null -> text += say("No positions report is connected.", "هیچ ڕاپۆرتێکی پۆزیشن نەبەستراوەتەوە.")
            }
            ChartTopic.FLOW -> if (flow is ProviderResult.Success) { text += flow(flow.value); extra += flowLines(flow.value) } else {
                text += say("Candles do not show who bought or sold, so I cannot tell delta, big trades or the order book from this chart.", "مۆم پیشان نادات کێ کڕی یان فرۆشتی، بۆیە لەم چارتەوە ناتوانم دەڵتا، مامەڵەی گەورە یان دەفتەری داواکاری بڵێم.")
                (flow as? ProviderResult.Failure)?.let { text += it.message }
            }
            ChartTopic.DATA -> part("B64") { say("The bars passed the quality check: no gap, no duplicate and no impossible price.", "مۆمەکان لە پشکنینی کوالێتی دەرچوون: نە بۆشایی، نە دووبارە، نە نرخی مەحاڵ.") }
            ChartTopic.DECISION -> { text += say("I do not tell you to buy or sell. FOT does research and simulated trading only.", "پێت ناڵێم بکڕە یان بفرۆشە. FOT تەنها توێژینەوە و مامەڵەی تاقیکاری دەکات."); trend(); levels(); risk() }
            ChartTopic.SUMMARY -> { trend(); levels(); risk() }
        }
        if (topic != ChartTopic.DATA) roles["B64"]?.let { used += "B64" }
        val lines = used.map { id -> ChatEvidence("", id, "${QxBrainRegistry.get(id)?.name ?: id}: " + roles.getValue(id).evidence.joinToString("; ", transform = ::readable).take(MAX_LINE), places = places(id)) } + extra
        val found = knowledge?.hits.orEmpty().take(CHART_KNOWLEDGE).map { entry(it, share(it)) }
        return Draft(text.joinToString(" "), source, number(lines.map { it.copy(share = it.text) } + found),
            if (report.source.kind == QxSourceKind.SYNTHETIC_DEMO) listOf(say("These are demo prices. They say nothing about a real market.", "ئەمە نرخی نموونەییە و هیچ دەربارەی بازاڕی ڕاستەقینە ناڵێت.")) else emptyList())
    }

    private fun flow(f: TradeFlow): String {
        val a = f.orderFlow.aggression
        val unit = f.instrument.symbol.removeSuffix(f.instrument.quoteCurrency)
        val minutes = (f.footprint.bars.sumOf { it.endMs - it.startMs } / 60_000L).toString()
        val m = f.bigTrade.metrics
        return listOfNotNull(
            if (f.footprint.bars.isEmpty()) say("No bar has all its trades yet.", "هێشتا هیچ مۆمێک هەموو مامەڵەکانی نییە.")
            else say("In the finished bars of the last $minutes minutes buyers took ${short(a.buyVolume)} $unit and sellers ${short(a.sellVolume)} $unit. The delta is ${short(a.netDelta)} $unit.",
                "لە مۆمە تەواوبووەکانی دوایین $minutes خولەکدا کڕیاران ${short(a.buyVolume)} $unit و فرۆشیاران ${short(a.sellVolume)} $unit یان برد. دەڵتا ${short(a.netDelta)} $unit ە."),
            f.footprint.bars.lastOrNull()?.let { b -> say("In the last ${f.timeframe.label} bar it was ${short(b.delta)} $unit.", "لە دوایین مۆمی ${f.timeframe.label} دا ${short(b.delta)} $unit بوو.") },
            f.bigTrade.threshold?.let { say("There were ${m.bigBuyCount} big buys and ${m.bigSellCount} big sells of at least ${short(it.threshold)} $unit.", "${m.bigBuyCount} کڕینی گەورە و ${m.bigSellCount} فرۆشتنی گەورە هەبوون، هەریەکەیان لانیکەم ${short(it.threshold)} $unit.") },
            f.profile.poc?.let { say("Most was traded near ${short(it, PRICE_DIGITS)}.", "زۆرترین مامەڵە لە نزیک ${short(it, PRICE_DIGITS)} کرا.") },
            f.dom.takeIf { it.available }?.let { say("The spread is ${short(it.spread!!)} (${short(BigDecimal(it.spreadBps!!))} of 10,000 parts of the price).", "سپرێد ${short(it.spread!!)} ە (${short(BigDecimal(it.spreadBps!!))} لە ١٠٬٠٠٠ بەشی نرخ).") },
            say("This tells what happened, not what comes. ${TradeFlow.PREDICTION_TEST}", "ئەمە دەڵێت چی ڕوویدا، نەک چی دێت. لە مامەڵە ڕاستەقینەکانی ٢٠٢٣ و ٢٠٢٤دا نرخ دوای ئەم نیشانانە لە هەڵدانی دراو زیاتر بەو ئاراستەیە نەڕۆیشت."),
        ).joinToString(" ")
    }

    private fun flowLines(f: TradeFlow): List<ChatEvidence> = listOfNotNull(
        ChatEvidence("", "trades-${f.instrument.symbol}-${f.asOfMs}", say("${f.trades} single trades of ${f.instrument.symbol} from Binance, ${time(f.sinceMs)} to ${time(f.asOfMs)}. The exchange states who took each price.",
            "${f.trades} مامەڵەی تاکی ${f.instrument.symbol} لە Binance، لە ${time(f.sinceMs)} تا ${time(f.asOfMs)}. بۆرسە خۆی دەڵێت کێ نرخەکەی برد.")),
        f.dom.takeIf { it.available }?.let { d -> ChatEvidence("", "book-${f.instrument.symbol}-${d.timestampMs}", say("Order book at ${time(d.timestampMs)}: bid ${d.bestBid!!.toPlainString()}, ask ${d.bestAsk!!.toPlainString()}.",
            "دەفتەری داواکاری لە ${time(d.timestampMs)}: کڕین ${d.bestBid!!.toPlainString()}، فرۆشتن ${d.bestAsk!!.toPlainString()}.")) },
    )

    private fun positions(r: PositionReading, symbol: String): String {
        val share = percent(BigDecimal(kotlin.math.abs(r.net)))
        val long = r.net >= 0
        return listOfNotNull(
            if (long) say("Large funds hold more long than short contracts in ${r.market.label} futures. The difference is $share of all open contracts.", "سندوقە گەورەکان لە فیوچەرزی ${r.market.label} گرێبەستی کڕینیان لە فرۆشتن زیاترە. جیاوازییەکە $share ی هەموو گرێبەستە کراوەکانە.")
            else say("Large funds hold more short than long contracts in ${r.market.label} futures. The difference is $share of all open contracts.", "سندوقە گەورەکان لە فیوچەرزی ${r.market.label} گرێبەستی فرۆشتنیان لە کڕین زیاترە. جیاوازییەکە $share ی هەموو گرێبەستە کراوەکانە."),
            if (r.market.inverse) say("The contract is in ${r.market.label}, so long means a bet on a lower $symbol.", "گرێبەستەکە بە ${r.market.label} ە، بۆیە کڕینی واتە چاوەڕوانی دابەزینی $symbol.") else null,
            r.before?.let { b -> if (r.net > b.net) say("They moved to the long side since the report before.", "لە ڕاپۆرتی پێشووەوە بەرەو کڕین چوون.") else if (r.net < b.net) say("They moved to the short side since the report before.", "لە ڕاپۆرتی پێشووەوە بەرەو فرۆشتن چوون.") else null },
            r.rank?.let { say("In ${percent(BigDecimal(it))} of the ${r.compared} reports of the past year they stood less long than now.", "لە ${percent(BigDecimal(it))} ی ${r.compared} ڕاپۆرتی ساڵی ڕابردوودا کەمتر لە ئێستا بەلای کڕیندا بوون.") },
            say("The report counts ${r.report.day} and was published at ${time(r.report.publishedAtMs)}.", "ڕاپۆرتەکە هی ${r.report.day} ە و لە ${time(r.report.publishedAtMs)} بڵاوکراوەتەوە."),
            if (r.old) say("A newer one is not known, so this may be outdated.", "نوێتری نەزانراوە، بۆیە لەوانەیە کۆن بێت.") else null,
            say("This describes who holds what. FOT found no reliable link with the price of the following week.", "ئەمە تەنها دەڵێت کێ چی هەیە. FOT هیچ پەیوەندییەکی جێی متمانەی لەگەڵ نرخی هەفتەی دواتر نەدۆزییەوە."),
        ).joinToString(" ")
    }

    private fun positionLine(r: PositionReading) = ChatEvidence("", "positions-${r.market.code}-${r.report.day}", say("CFTC report, ${r.market.holders} in ${r.market.label}: long ${r.report.longs}, short ${r.report.shorts}, open ${r.report.openInterest} contracts.",
        "ڕاپۆرتی CFTC، ${r.market.holders} لە ${r.market.label}: کڕین ${r.report.longs}، فرۆشتن ${r.report.shorts}، کراوە ${r.report.openInterest} گرێبەست."))

    fun otherMarket(shown: String, asked: String, action: ChatAction?): Draft = Draft(
        say("The chart shows $shown, not $asked.", "چارتەکە $shown پیشان دەدات، نەک $asked.") + " " +
            if (action == null) say("I have no chart for it. Import a dataset or add the instrument to the live candles under Research → Data.", "چارتێکم بۆی نییە. لە Research → Data داتایەک هاوردە بکە یان بازاڕەکە بۆ مۆمی زیندوو زیاد بکە.")
            else say("Open it and I answer from its bars.", "بیکەرەوە و لە مۆمەکانی خۆیەوە وەڵام دەدەمەوە."),
        actions = listOfNotNull(action),
    )

    fun openLabel(symbol: String) = say("Open $symbol and answer", "$symbol بکەرەوە و وەڵام بدەرەوە")

    fun opened(shown: String) = Draft(say("The chart now shows $shown.", "چارتەکە ئێستا $shown پیشان دەدات."))

    fun noBars(shown: String) = Draft(say("The chart of $shown has no candles yet. Ask again when they are there.", "چارتی $shown هێشتا مۆمی نییە. کاتێک هاتن دووبارە بپرسە."))

    // ------------------------------------------------------------------ several markets together

    fun portfolio(answer: PortfolioAnswer): Draft = when (answer) {
        is PortfolioAnswer.None -> Draft(say("I cannot tell what your markets risk together. ${answer.reason}", "ناتوانم بڵێم بازاڕەکانت پێکەوە چەند مەترسییان هەیە. ${answer.reason}"))
        is PortfolioAnswer.Known -> portfolio(answer.reading)
    }

    private fun portfolio(r: PortfolioReading): Draft {
        val top = r.holdings.first()
        val (a, b, link) = r.closest
        val n = r.holdings.size
        val bets = short(BigDecimal(r.bets).setScale(1, RoundingMode.HALF_UP))
        val text = listOfNotNull(
            if (r.held) say("Your $n open simulated positions carry the risk of about $bets unrelated ones.", "$n پۆزیشنە کراوە تاقیکارییەکەت مەترسیی نزیکەی $bets پۆزیشنی بێ پەیوەندییان هەیە.")
            else say("With the same amount in each, your $n live markets carry the risk of about $bets unrelated ones.", "ئەگەر لە هەریەکەیان هەمان بڕ هەبێت، $n بازاڕە زیندووەکەت مەترسیی نزیکەی $bets بازاڕی بێ پەیوەندییان هەیە."),
            say("On a usual day they move ${percent(BigDecimal(r.volatility))} of the capital together. If they were unrelated, it would be ${percent(BigDecimal(r.unrelated))}.", "لە ڕۆژێکی ئاساییدا پێکەوە ${percent(BigDecimal(r.volatility))} ی سەرمایە دەجووڵێن. ئەگەر پەیوەندییان نەبوایە، ${percent(BigDecimal(r.unrelated))} دەبوو."),
            say("The largest part of the risk, ${percent(BigDecimal(top.riskShare))}, comes from ${top.symbol}.", "زۆرترین بەشی مەترسی، ${percent(BigDecimal(top.riskShare))}، لە ${top.symbol} ەوەیە."),
            if (link >= 0) say("$a and $b are the closest pair, with a correlation of ${short(BigDecimal(link))}.", "$a و $b نزیکترین جووتن، بە هاوپەیوەندیی ${short(BigDecimal(link))}.")
            else say("$a and $b move most strongly against each other, with a correlation of ${short(BigDecimal(link))}.", "$a و $b بەهێزترین جووڵەی پێچەوانەیان هەیە، بە هاوپەیوەندیی ${short(BigDecimal(link))}."),
            if (r.worstDay < 0) say("The worst of these days would have cost ${percent(BigDecimal(-r.worstDay))}.", "خراپترینی ئەم ڕۆژانە ${percent(BigDecimal(-r.worstDay))} ی دەبرد.") else null,
            say("This is measured on ${r.days} past days and can change. It promises no gain.", "ئەمە لەسەر ${r.days} ڕۆژی ڕابردوو پێوراوە و دەگۆڕێت. بەڵێنی قازانج نادات."),
        ).joinToString(" ")
        return Draft(text, say("Daily candles of the exchange up to ${time(r.lastDayMs + 86_400_000L)}", "مۆمی ڕۆژانەی بۆرسە تا ${time(r.lastDayMs + 86_400_000L)}"), number(r.holdings.map { h ->
            ChatEvidence("", "portfolio-${h.symbol}-${r.lastDayMs}", say("${h.symbol}: ${percent(BigDecimal(h.weight))} of the capital, ${percent(BigDecimal(h.riskShare))} of the risk. For the same risk of its own in every market it would be ${percent(BigDecimal(h.evenWeight))}.",
                "${h.symbol}: ${percent(BigDecimal(h.weight))} ی سەرمایە، ${percent(BigDecimal(h.riskShare))} ی مەترسی. بۆ ئەوەی هەر بازاڕێک هەمان مەترسی خۆی هەبێت، دەبوو ${percent(BigDecimal(h.evenWeight))} بێت."))
        }))
    }

    fun chartFailed() = Draft(say("The analysis of the chart failed. Nothing was made up instead.", "شیکاری چارتەکە سەرکەوتوو نەبوو. هیچ شتێک لە جیاتی دروست نەکرا."))

    // ------------------------------------------------------------------ knowledge

    fun knowledge(result: KnowledgeSearchResult, share: (KnowledgeHit) -> String): Draft {
        val hits = result.hits.take(KNOWLEDGE_ENTRIES)
        if (hits.isEmpty()) return Draft(say("I found nothing about this in the knowledge of this phone, and I do not guess. Start a research, or ask in other words.", "لە زانیاری ئەم مۆبایلەدا هیچم لەسەر ئەمە نەدۆزییەوە و پێشبینیی ناکەم. توێژینەوەیەک دەست پێ بکە یان بە وشەی تر بپرسە."))
        val own = hits.count { it.origin == KnowledgeOrigin.OWN_RESEARCH }
        val best = hits.first()
        val text = say("I found ${result.matching} entries, ${if (own == 0) "none" else own.toString()} of the first ${hits.size} from own research. Best match: ${best.title}. ${best.text}",
            "${result.matching} تۆمارم دۆزییەوە؛ لە یەکەم ${hits.size}دا ${if (own == 0) "هیچیان" else "$own"} لە توێژینەوەی خۆمانەوەیە. نزیکترین: ${best.title}. ${best.text}")
        val warnings = hits.flatMap { h -> h.warnings.map { "${h.title}: $it" } }.distinct().take(4)
        return Draft(text, say("Knowledge of this phone", "زانیاری ئەم مۆبایلە"), number(hits.map { entry(it, share(it)) }), warnings)
    }

    private fun entry(hit: KnowledgeHit, share: String) = ChatEvidence("", hit.ref,
        (listOf("${hit.title} (${hit.evidence}): ${hit.text}", hit.limits) + hit.warnings).filter { it.isNotBlank() }.joinToString(" ").take(MAX_LINE), share.take(MAX_LINE))

    // ------------------------------------------------------------------ research

    private fun understood(goal: ResearchGoal): String = listOfNotNull(
        say("market", "بازاڕ") + ": " + goal.market.ifEmpty { say("not named", "ناوی نەهێنراوە") },
        say("timeframe", "تایمفرەیم") + ": " + (goal.timeframe?.label ?: say("not named", "ناوی نەهێنراوە")),
        say("history", "ماوە") + ": " + (goal.days?.let { say("$it days", "$it ڕۆژ") } ?: say("all that is there", "هەموو ئەوەی هەیە")),
        say("topics", "بابەت") + ": " + goal.topics.joinToString { it.label.lowercase() },
        if (goal.onChart) say("at the end: the evidence on your chart", "لە کۆتاییدا: بەڵگەکان لەسەر چارتەکەت") else null,
    ).joinToString(" · ")

    fun researchStarted(goal: ResearchGoal, budget: MissionBudget, missionId: String) = Draft(
        say("The research has started. ", "توێژینەوەکە دەستی پێ کرد. ") + understood(goal) + ". " +
            say("At most ${budget.maxCandidates} rules and ${budget.maxMinutes} minutes. The last part of the data stays closed for one final test.", "زۆرترین ${budget.maxCandidates} یاسا و ${budget.maxMinutes} خولەک. دوایین بەشی داتا بۆ یەک تاقیکردنەوەی کۆتایی داخراو دەمێنێتەوە."),
        missionId = missionId,
    )

    fun researchQuestion(goal: ResearchGoal): Draft {
        val levels = com.fot.core.p23.qx.mission.levels.LevelRequest.suggested(goal)
        val message = if (levels) say(
            "Proposed XAUUSD M5 study. Predict bounce or break before the first touch, then test confirmation after costs. Review the feed, UTC dates and previous exposure. Nothing has started.",
            "پێشنیاری توێژینەوەی ⁦XAUUSD M5⁩. پێش یەکەم بەرکەوتن گەڕانەوە یان شکاندن هەڵدەسەنگێنین، دواتر کاریگەریی چاوەڕوانی پشتڕاستکردنەوە دوای خەرجی. سەرچاوە، بەروار و بەکارهێنانی پێشووی داتا بپشکنە. هێشتا هیچ کارێک دەستی پێ نەکردووە."
        ) else say("Proposed research · ", "پێشنیاری توێژینەوە · ") + understood(goal) +
            say(". Review the data and limits before starting.", ". پێش دەستپێکردن داتا و سنوورەکان بپشکنە.")
        return Draft(message, actions = listOf(ChatAction(ChatActionKind.START_RESEARCH,
            say("Review research plan", "پلانی توێژینەوە ببینە"), goal.text)))
    }

    fun deepResearchPlan(request: ResearchGoal, settings: MasterAiSettings): Draft {
        val goal = request.forMission()
        if (goal.symbols.isEmpty()) return Draft(say("Name a market for deep research, for example BTC/USD.",
            "بۆ توێژینەوەی قووڵ ناوی بازاڕ بنووسە، بۆ نموونە BTC/USD."))
        val days = goal.days
        val frame = requireNotNull(goal.timeframe)
        if (days != null && goal.symbols.any { InstrumentClassifier.classify(it) == AssetClass.CRYPTO }) {
            fun developmentBars(tf: Timeframe) = (days * 1440L / tf.minutes * (1 - MissionRunner.HOLDOUT_SHARE)).toInt()
            val bars = developmentBars(frame)
            val limit = QxResearchBridge.MAX_BARS
            if (bars > limit) {
                val alternative = Timeframe.entries.first { developmentBars(it) <= limit }.label
                return Draft(say("About $bars development bars exceed the $limit limit. Request $alternative or longer candles to keep $days days.",
                    "نزیکەی $bars کندڵ بۆ پەرەپێدان لە سنووری $limit زیاترە. بۆ پاراستنی $days ڕۆژ، $alternative یان تایمفرەیمێکی درێژتر داوا بکە."))
            }
        }
        val budget = settings.researchBudget(deep = true)
        val model = if (budget.aiProposals == 0) say("Local only", "تەنها لەسەر ئامێر")
            else "${settings.model} · ${budget.aiProposals} " + say("requests, phone cap", "داواکاری، سنووری مۆبایل") + " $${budget.aiCapUsd}"
        val plan = buildString {
            appendLine(say("Deep research plan", "پلانی توێژینەوەی قووڵ"))
            appendLine(understood(goal))
            if (request.timeframe == null) appendLine(say("Default interval: 1H. Send another interval to change it.",
                "تایمفرەیمی بنەڕەتی 1H ـە. بۆ گۆڕینی، تایمفرەیمەکە لە داواکارییەکەت بنووسە."))
            appendLine(say("Backtest and walk-forward on development data. Reserve the last part for one final test.",
                "Backtest و Walk-Forward لەسەر داتای پەرەپێدان. بەشی کۆتایی بۆ یەک تاقیکردنەوە دەپارێزرێت."))
            appendLine(say("Search up to ${budget.searchTrials} strategies, then up to ${budget.searchTrials / 4} refinements.",
                "تا ${budget.searchTrials} ستراتیژی و دواتر تا ${budget.searchTrials / 4} هەوڵی چاکسازی."))
            appendLine(say("Full tests: ${budget.maxCandidates} rules · ${budget.maxMinutes} min · ${budget.maxStorageMb} MB",
                "تاقیکردنەوەی تەواو: ${budget.maxCandidates} یاسا · ${budget.maxMinutes} خولەک · ${budget.maxStorageMb} MB"))
            append("AI · $model")
        }
        return Draft(plan, actions = listOf(ChatAction(ChatActionKind.START_RESEARCH,
            say("Confirm and start", "پشتڕاستی بکەوە و دەست پێ بکە"), goal.text)))
    }

    fun researchRefused(reason: String) = Draft(say("The research did not start. ", "توێژینەوەکە دەستی پێ نەکرد. ") + reason)

    /** Another mission works, so this one got a place in the queue. */
    fun researchQueued(goal: ResearchGoal, budget: MissionBudget, missionId: String) = Draft(
        say("It starts by itself after the research that is running now. ", "دوای ئەو توێژینەوەیەی ئێستا کار دەکات خۆی دەست پێ دەکات. ") + understood(goal) + ". " +
            say("At most ${budget.maxCandidates} rules and ${budget.maxMinutes} minutes.", "زۆرترین ${budget.maxCandidates} یاسا و ${budget.maxMinutes} خولەک."),
        missionId = missionId,
    )

    fun noMission() = Draft(say("No research is open. Write what to find out, for example: Research one year of Gold M5 data and find why support levels break.", "هیچ توێژینەوەیەک کراوە نییە. بنووسە چی بدۆزرێتەوە، بۆ نموونە: لە یەک ساڵی زێڕ M5 بکۆڵەرەوە بۆچی پشتگیرییەکان دەشکێن."))

    private fun completedResearch(m: ResearchMission): String {
        if (language == ChatLanguage.ENGLISH) return MissionReport.conclusion(m)
        val rule = m.selectedRule ?: return if (m.candidates.any { it.state == CandidateState.TESTED })
            "هیچ یاسایەک هەموو پشکنینەکانی تێنەپەڕاند." else "هیچ یاسایەک تاقی نەکرایەوە."
        val final = m.holdout ?: return "یاسای ${rule.number} پشکنینەکانی پەرەپێدانی تێپەڕاند. بۆ پشتڕاستکردنەوە داتای نوێ پێویستە."
        val decision = when (final.outcome) {
            HoldoutOutcome.CONFIRMED -> "یاسای ${rule.number} لە تاقیکردنەوەی کۆتاییدا پشتڕاست کرایەوە."
            HoldoutOutcome.NOT_CONFIRMED -> "یاسای ${rule.number} لە تاقیکردنەوەی کۆتاییدا سەرکەوتوو نەبوو."
            HoldoutOutcome.UNCERTAIN -> "بەڵگەکان بۆ بڕیاردان لەسەر یاسای ${rule.number} بەس نین."
            HoldoutOutcome.OPENED -> return "تاقیکردنەوەی کۆتایی یاسای ${rule.number} هێشتا تەواو نەبووە."
        }
        val net = final.netReturnPct?.let { " گەڕانەوە دوای خەرجی ${signed(it)}." }.orEmpty()
        return "$decision ${final.trades} مامەڵە.$net"
    }

    fun mission(m: ResearchMission, running: Boolean): Draft {
        if (m.levelRequest != null) {
            val report = com.fot.core.p23.qx.mission.levels.LevelReport
            val v = m.levelRun?.validation
            val summary = report.snapshot(m)
            val text = if (language == ChatLanguage.ENGLISH) summary else buildString {
                append("توێژینەوەی ⁦${m.goal.market} M5⁩ · ")
                append(when {
                    m.waitsForOwner -> "چاوەڕێی ڕەزامەندیی تۆیە"
                    m.queued -> "لە ڕیزدایە"
                    m.state == MissionState.WAITS -> "چاوەڕێی سەرچاوەی مۆبایلە"
                    m.state == MissionState.PAUSED -> "وەستێنراوە"
                    m.state == MissionState.CANCELLED -> "هەڵوەشێنراوەتەوە"
                    running -> "لە جێبەجێکردندایە"
                    m.state == MissionState.COMPLETE && m.levelRun?.final?.passed == true -> "هەڵسەنگاندنی مێژوویی تێپەڕی. هیچ ڕێسایەک چالاک نەکرا."
                    m.state == MissionState.COMPLETE -> "سوودێکی باوەڕپێکراو نەسەلمێنرا."
                    else -> "چاوەڕێی داتا یان بڕیاری تۆیە"
                })
                append(" · ${m.usedMs / 1000} چرکە · ${m.aiRequests} داواکاریی مۆدێل")
                m.levelRun?.let { append(" · ${it.receipts.size}/${it.plan.schedule.folds.size} پەنجەرە") }
                if (m.holdout == null) append(" · بەشی کۆتایی داخراوە.")
                if (m.levelRun?.plan?.synthetic == true) append(" داتای دەستکرد.")
            }
            val facts = listOf(summary, m.goal.text, m.log.lastOrNull()?.summary.orEmpty()) + v?.failures.orEmpty()
            return Draft(text, "mission:${m.id}", facts.filter { it.isNotBlank() }.distinct().take(10).mapIndexed { i, fact ->
                ChatEvidence("E${i + 1}", "mission:${m.id}", fact)
            }, missionId = m.id)
        }
        if (m.waitsForOwner || m.queued) return Draft(if (m.waitsForOwner)
            say("This proposal awaits your Start Research action.", "ئەم پێشنیارە چاوەڕێی دەستپێکردنە لەلایەن تۆوە.")
            else say("This mission is queued.", "ئەم توێژینەوەیە لە ڕیزدایە."), missionId = m.id)
        val done = m.log.size
        val text = when {
            m.state == MissionState.COMPLETE -> completedResearch(m)
            running -> say("Step ${done + 1}: ${m.nextStep?.label.orEmpty()}.", "هەنگاوی ${done + 1}: ${m.nextStep?.label.orEmpty()}.")
            m.state == MissionState.CANCELLED -> say("This research was cancelled.", "ئەم توێژینەوەیە هەڵوەشێنراوەتەوە.")
            else -> say("The research is waiting after $done steps.", "توێژینەوەکە دوای $done هەنگاو وەستاوە.") + if (m.message.isEmpty()) "" else " ${m.message}"
        }
        return Draft(text, m.goal.text.take(120), missionId = m.id)
    }

    fun pausing(m: ResearchMission) = Draft(say("It stops at the next safe point. Everything until then is saved.", "لە خاڵی سەلامەتی داهاتوودا دەوەستێت. هەموو شتێک تا ئەوکات پاشەکەوت دەکرێت."), missionId = m.id)

    fun continuing(m: ResearchMission) = Draft(say("The research goes on where it was.", "توێژینەوەکە لەو شوێنەوە بەردەوام دەبێت کە بوو."), missionId = m.id)

    fun confirmCancel(m: ResearchMission, running: Boolean) = Draft(
        if (running) say("Pause it first. A cancelled research cannot go on.", "سەرەتا ڕایبگرە. توێژینەوەی هەڵوەشاوە ناتوانێت بەردەوام بێت.")
        else say("Cancel this research for good? It cannot go on afterwards.", "ئەم توێژینەوەیە بە یەکجاری هەڵبوەشێنمەوە؟ دواتر ناتوانێت بەردەوام بێت."),
        actions = if (running) emptyList() else listOf(ChatAction(ChatActionKind.CANCEL_MISSION, say("Cancel for good", "بە یەکجاری هەڵیبوەشێنەوە"), m.id)), missionId = m.id,
    )

    fun help() = Draft(say(
        "I can read the open chart (trend, support and resistance, sweeps, volatility), search the knowledge of this phone, open a chart, and start, pause, continue or cancel a research. I answer from calculations and stored results and show the evidence.",
        "دەتوانم چارتی کراوە بخوێنمەوە (ڕەوت، پشتگیری و بەرگری، سویپ، جووڵە)، لە زانیاری ئەم مۆبایلەدا بگەڕێم، چارتێک بکەمەوە، و توێژینەوە دەست پێ بکەم، ڕابگرم، بەردەوام بکەم یان هەڵبوەشێنمەوە. وەڵامەکانم لە ژماردن و ئەنجامی پاشەکەوتکراوەوەن و بەڵگەکە پیشان دەدەم."))

    // ------------------------------------------------------------------ words and numbers

    private fun side(d: Direction) = when (d) {
        Direction.LONG -> say("rising", "بەرەو سەرەوەیە")
        Direction.SHORT -> say("falling", "بەرەو خوارەوەیە")
        Direction.NEUTRAL -> say("without direction", "بێ ئاڕاستەیە")
    }

    private fun regime(name: String?): String? = when (name) {
        null, "UNKNOWN" -> null
        "TRENDING_UP" -> say("a rising trend", "ڕەوتی بەرزبوونەوە")
        "TRENDING_DOWN" -> say("a falling trend", "ڕەوتی دابەزین")
        "RANGE" -> say("a range", "مەودایەکی تەسک")
        "HIGH_VOLATILITY" -> say("high volatility", "جووڵەی زۆر")
        "LOW_VOLATILITY" -> say("low volatility", "جووڵەی کەم")
        "BREAKOUT" -> say("a breakout", "شکاندن بەرەو سەرەوە")
        "BREAKDOWN" -> say("a breakdown", "شکاندن بەرەو خوارەوە")
        "TRANSITION" -> say("a transition", "گۆڕانی ڕەوت")
        else -> name.lowercase().replace('_', ' ')
    }

    companion object {
        private const val MAX_LINE = 480
        private const val CHART_KNOWLEDGE = 2
        private const val KNOWLEDGE_ENTRIES = 5
        private val UNUSUAL = BigDecimal("3")
        private val clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

        fun time(ms: Long): String = clock.format(Instant.ofEpochMilli(ms))

        private fun number(lines: List<ChatEvidence>) = lines.mapIndexed { i, e -> e.copy(id = "E${i + 1}") }

        private fun value(r: QxRoleResult, name: String): String? = r.evidence.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.substringBefore(';')

        private fun number(r: QxRoleResult, name: String): BigDecimal? = value(r, name)?.toBigDecimalOrNull()

        private const val PRICE_DIGITS = 7
        private fun short(v: BigDecimal, digits: Int = 3): String = v.round(MathContext(digits, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()

        private fun percent(v: BigDecimal): String = short(v.movePointRight(2)) + " %"

        private fun signed(v: Double): String = BigDecimal(v).let { (if (it.signum() > 0) "+" else "") + short(it) + " %" }

        /** An evidence line of an engine for a person: times as UTC, long fractions rounded, rule names as words. */
        internal fun readable(line: String): String = line
            .replace(Regex("AtMs=(\\d{12,14})")) { " " + time(it.groupValues[1].toLong()) }
            .replace(Regex("-?\\d+\\.\\d{6,}(?:E-?\\d+)?")) { it.value.toBigDecimal().round(MathContext(5, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString() }
            .replace(Regex("\\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\\b")) { it.value.lowercase().replace('_', ' ') }
            .replace(Regex("(?<=[a-zA-Z])=(?=\\S)"), " ")
    }
}
