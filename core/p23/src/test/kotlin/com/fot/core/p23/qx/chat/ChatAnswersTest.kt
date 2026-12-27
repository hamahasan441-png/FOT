package com.fot.core.p23.qx.chat

import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgeSearchResult
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.marketdata.positions.PositionMarket
import com.fot.core.p23.marketdata.positions.PositionReading
import com.fot.core.p23.marketdata.positions.PositionReport
import com.fot.core.p23.qx.QxAnalysisRequest
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.QxSource
import com.fot.core.p23.qx.QxSourceKind
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.risk.HoldingRisk
import com.fot.core.p23.risk.PortfolioAnswer
import com.fot.core.p23.risk.PortfolioReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAnswersTest {
    private val start = 1_800_000_000_000L
    private val step = 300_000L
    private val waves = listOf(0.0, 1.0, 2.0, 1.0, 0.0, -1.0, -2.0, -1.0)
    private val bars = (0 until 160).map { i ->
        val p = 100.0 + waves[i % 8]
        Candle(start + i * step, p, p + 0.8, p - 0.5, p + 0.2, 10.0)
    }

    private fun study(kind: QxSourceKind, candles: List<Candle> = bars) = QxSnapshotStudy.inspect(QxAnalysisRequest("chat-test", "XAUUSD", Timeframe.M5,
        candles.last().openTimeEpochMs + step, QxSource("fixture", "test", kind, "test"), candles, extendedMarketEvidence = true))

    private fun answer(topic: ChartTopic, kind: QxSourceKind = QxSourceKind.EXCHANGE_CLOSED_BARS, language: ChatLanguage = ChatLanguage.ENGLISH) = ChatAnswers(language).chart(study(kind), topic)

    @Test fun deepResearchShowsTheActualWindowAndRefusesSilentTruncation() {
        val chat = ChatAnswers(ChatLanguage.ENGLISH)
        fun plan(request: String) = chat.deepResearchPlan(ResearchGoal.parse(request), MasterAiSettings())
        assertTrue(plan("Deep research for five years").actions.isEmpty())
        val minute = plan("Deep research BTC/USD M1 for five years")
        assertTrue(minute.actions.isEmpty())
        assertTrue(minute.text, "30m" in minute.text)
        val hourly = plan("Deep research BTC/USD for five years")
        assertTrue(hourly.text, "1H" in hourly.text)
        assertEquals(1, hourly.actions.size)
    }

    @Test fun deepSearchOnlyIncreasesLocalTrialsAndShowsTheLimitsBeforeConfirmation() {
        val settings = MasterAiSettings(model = "vendor/model", proposals = 2, limitUsd = "1.25", rules = 4, minutes = 30)
        val goal = ResearchGoal.parse("Deep research BTC/USD five years H1")
        val words = ChatAnswers(ChatLanguage.ENGLISH)
        val preview = words.deepResearchPlan(goal, settings)
        assertEquals(goal.text, preview.actions.single().argument)
        assertEquals(ChatActionKind.START_RESEARCH, preview.actions.single().kind)
        for (part in listOf("BTC/USD", "1825 days", "1000", "4 rules", "30 min", "Local only")) assertTrue(preview.text, part in preview.text)
        assertEquals(0, settings.researchBudget(true).aiProposals)
        val paid = settings.copy(answerAtOnce = true)
        assertEquals(paid.researchBudget(false).copy(searchTrials = 1000), paid.researchBudget(true))
        val updated = words.deepResearchPlan(goal, paid).text
        assertTrue(updated, "vendor/model" in updated && "1.25" in updated && "2 requests" in updated)
    }

    @Test fun everyTopicRestsOnNumberedEvidenceOfTheVisibleBars() {
        ChartTopic.entries.forEach { topic ->
            val a = answer(topic)
            assertTrue("$topic: ${a.text}", a.text.isNotBlank())
            assertTrue("$topic: ${a.source}", a.source.contains("160 closed bars") && a.source.contains("closed candles of the exchange"))
            assertTrue("$topic", a.evidence.isNotEmpty())
            assertEquals(a.evidence.indices.map { "E${it + 1}" }, a.evidence.map { it.id })
        }
    }

    @Test fun levelsAreTheOnesOfTheEngine() {
        val a = answer(ChartTopic.LEVELS)
        val price = bars.last().close
        val support = Regex("support below: ([0-9.]+[0-9])").find(a.text)?.groupValues?.get(1)?.toDouble()
        val resistance = Regex("resistance above: ([0-9.]+[0-9])").find(a.text)?.groupValues?.get(1)?.toDouble()
        assertTrue(a.text, support != null || resistance != null)
        assertTrue(a.text, support == null || support < price)
        assertTrue(a.text, resistance == null || resistance > price)
        val line = a.evidence.first { it.ref == "B03" }.text
        listOfNotNull(support, resistance).forEach { v -> assertTrue(line, ChatPrompt.numbers(line).any { it.toDouble() == v }) }
    }

    @Test fun aSourceKnowsTheBarsThatItRestsOn() {
        val market = LiveMarket("XAUUSD", "5m")
        fun of(topic: ChartTopic) = ChatAnswers(ChatLanguage.ENGLISH).chart(study(QxSourceKind.EXCHANGE_CLOSED_BARS), topic, market = market).evidence
        val byTime = bars.associateBy { it.openTimeEpochMs }
        val all = of(ChartTopic.LEVELS) + of(ChartTopic.SWEEPS)
        val levels = all.first { it.ref == "B03" }
        assertTrue(levels.places.isNotEmpty())
        // The place has the number that the line says, on the bar that made it.
        levels.places.forEach { p ->
            assertTrue(levels.text, ChatPrompt.numbers(levels.text).any { it.toDouble() == p.price })
            assertEquals(p.price, byTime.getValue(p.timeMs).let { if (p.text == "Support") it.low else it.high }, 0.0)
        }
        val swings = all.first { it.ref == "B02" }.places
        assertEquals(4, swings.size)
        swings.forEach { p -> assertEquals(p.price, byTime.getValue(p.timeMs).let { if (p.text == "Swing low") it.low else it.high }, 0.0) }
        all.filter { it.ref == "support-sweeps" }.flatMap { it.places }.forEach { p -> byTime.getValue(p.timeMs).let { assertTrue(it.low < p.price && it.close > p.price) } }
        assertTrue("nothing before the last bar that was read may show them", all.flatMap { it.places }.all { it.seenUntilMs == bars.last().openTimeEpochMs + step && it.market == market })
        assertTrue("a place needs a chart", answer(ChartTopic.LEVELS).evidence.all { it.places.isEmpty() })
    }

    @Test fun aResearchSaysBeforeItStartsThatItWillChangeTheChart() {
        fun asked(text: String, language: ChatLanguage) = ChatAnswers(language).researchQuestion(ResearchGoal.parse(text, listOf("XAUUSD"))).text
        assertTrue(asked("Gold M5: identify unknown patterns and show the evidence on my chart", ChatLanguage.ENGLISH).contains("topics: patterns · at the end: the evidence on your chart"))
        assertTrue(asked("Gold M5: identify unknown patterns and show the evidence on my chart", ChatLanguage.KURDISH).contains("لە کۆتاییدا: بەڵگەکان لەسەر چارتەکەت"))
        assertFalse(asked("Gold M5: identify unknown patterns", ChatLanguage.ENGLISH).contains("chart"))
    }

    @Test fun aDecisionQuestionGetsNoTradeAdviceAndCandlesShowNoOrderFlow() {
        assertTrue(answer(ChartTopic.DECISION).text.startsWith("I do not tell you to buy or sell."))
        assertTrue(answer(ChartTopic.FLOW).text.contains("cannot tell delta"))
    }

    @Test fun demoPricesCarryAWarningAndAnUnverifiedFeedGivesNoAnswer() {
        assertTrue(answer(ChartTopic.TREND, QxSourceKind.SYNTHETIC_DEMO).warnings.single().contains("demo prices"))
        assertTrue(answer(ChartTopic.TREND).warnings.isEmpty())
        val refused = answer(ChartTopic.TREND, QxSourceKind.UNVERIFIED_LIVE)
        assertTrue(refused.text, refused.text.startsWith("I cannot answer from this chart"))
        assertTrue(refused.evidence.isEmpty())
    }

    @Test fun aGapInTheBarsGivesNoAnswer() {
        val broken = ChatAnswers(ChatLanguage.ENGLISH).chart(study(QxSourceKind.EXCHANGE_CLOSED_BARS, bars.mapIndexed { i, b -> if (i == 80) b.copy(high = b.low - 1) else b }), ChartTopic.TREND)
        assertTrue(broken.text, broken.text.startsWith("I cannot answer from this chart"))
    }

    @Test fun theAnswerUsesTheLanguageOfTheQuestion() {
        assertEquals(ChatLanguage.KURDISH, ChatLanguage.of("ڕەوتی gold"))
        ChartTopic.entries.forEach { topic ->
            val text = answer(topic, language = ChatLanguage.KURDISH).text
            assertTrue("$topic: $text", ChatLanguage.of(text) == ChatLanguage.KURDISH)
            assertFalse("$topic: $text", Regex("\\b(the|is|bar|support)\\b").containsMatchIn(text))
        }
    }

    @Test fun positionsAreDescribedWithTheirDatesAndNoForecast() {
        val before = PositionReport("2026-12-08", 1_797_020_000_000L, 1_000, 300, 200)
        val week = PositionReport("2026-12-15", 1_797_625_000_000L, 1_000, 200, 450)
        fun ask(market: PositionMarket, language: ChatLanguage = ChatLanguage.ENGLISH, old: Boolean = false) =
            ChatAnswers(language).chart(study(QxSourceKind.EXCHANGE_CLOSED_BARS), ChartTopic.POSITIONS, positions = PositionAnswer.Known(PositionReading(market, week, before, 0.25, 52, old)))
        val gold = ask(PositionMarket.GOLD)
        listOf("more short than long contracts in gold", "25 % of all open", "moved to the short side", "In 25 % of the 52 reports of the past year", "counts 2026-12-15", "published at 2026-12-18", "no reliable link").forEach { assertTrue("$it: ${gold.text}", it in gold.text) }
        assertFalse(gold.text, "bet on a lower" in gold.text || "outdated" in gold.text)
        assertTrue(gold.evidence.toString(), gold.evidence.any { "long 200, short 450, open 1000" in it.text })
        assertTrue("a long yen is a short USDJPY", "bet on a lower XAUUSD" in ask(PositionMarket.YEN).text)
        assertTrue("outdated" in ask(PositionMarket.GOLD, old = true).text)
        assertTrue(ask(PositionMarket.GOLD, ChatLanguage.KURDISH).text.let { "2026-12-15" in it && "25 %" in it })
        val off = ChatAnswers(ChatLanguage.KURDISH).chart(study(QxSourceKind.EXCHANGE_CLOSED_BARS), ChartTopic.POSITIONS, positions = PositionAnswer.None("off", off = true))
        assertTrue(off.text, "Settings" in off.text)
    }

    @Test fun theCommonRiskIsToldWithTheShareOfEveryMarket() {
        val reading = PortfolioReading(1_797_552_000_000L, 90, held = false, holdings = listOf(HoldingRisk("ETHUSDT", 0.5, 0.04, 0.62, 0.4), HoldingRisk("BTCUSDT", 0.5, 0.027, 0.38, 0.6)),
            volatility = 0.0312, unrelated = 0.024, bets = 1.17, worstDay = -0.093, closest = Triple("BTCUSDT", "ETHUSDT", 0.8123))
        val a = ChatAnswers(ChatLanguage.ENGLISH).portfolio(PortfolioAnswer.Known(reading))
        listOf("your 2 live markets carry the risk of about 1.2 unrelated", "3.12 % of the capital", "it would be 2.4 %", "62 %, comes from ETHUSDT", "BTCUSDT and ETHUSDT are the closest pair, with a correlation of 0.812", "would have cost 9.3 %", "90 past days", "promises no gain")
            .forEach { assertTrue("$it: ${a.text}", it in a.text) }
        assertEquals(listOf("E1", "E2"), a.evidence.map { it.id })
        assertTrue(a.evidence[1].text, "BTCUSDT: 50 % of the capital, 38 % of the risk" in a.evidence[1].text && "60 %" in a.evidence[1].text)
        assertTrue("amounts of the owner stay on the phone", a.evidence.all { it.share.isEmpty() })
        assertTrue(ChatAnswers(ChatLanguage.KURDISH).portfolio(PortfolioAnswer.Known(reading)).text.let { "1.2" in it && "62 %" in it && "قازانج" in it })
        val none = ChatAnswers(ChatLanguage.ENGLISH).portfolio(PortfolioAnswer.None("It takes at least two different markets."))
        assertTrue(none.text, "at least two" in none.text && none.evidence.isEmpty())
    }

    @Test fun anEmptySearchIsSaidPlainly() {
        val a = ChatAnswers(ChatLanguage.ENGLISH).knowledge(KnowledgeSearchResult(emptyList(), 0, emptyMap())) { "" }
        assertTrue(a.text.contains("found nothing"))
        assertTrue(a.evidence.isEmpty())
    }

    @Test fun engineLinesBecomeReadable() =
        assertEquals("support 1.2346 confirmed 2027-01-15 08:00 UTC mtf aligned", ChatAnswers.readable("support=1.23456789 confirmedAtMs=1800000000000 MTF_ALIGNED"))
}
