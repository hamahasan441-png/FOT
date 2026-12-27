package com.fot.core.p23.qx.chat

import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRouterTest {
    private fun route(text: String) = ChatRouter.route(text, listOf("XAUUSD", "BTCUSDT"))
    private fun topic(text: String) = (route(text) as ChatIntent.Chart).topic
    private fun command(text: String) = (route(text) as ChatIntent.Mission).command

    @Test fun deepResearchIsReviewedEvenWithAnExplicitMarket() {
        for (request in listOf("Deep Research BTC/USD five years", "پێنج ساڵ داتای BTC/USD توێژینەوەی قووڵ بکە")) {
            val intent = route(request) as ChatIntent.Research
            assertFalse(intent.clear)
            assertTrue(intent.goal.deepResearch)
            assertEquals(1825, intent.goal.days)
        }
        assertFalse(route("What is deep research?") is ChatIntent.Research)
    }

    @Test fun questionsAboutTheChartFindTheirTopicInBothLanguages() {
        assertEquals(ChartTopic.TREND, topic("What is the trend?"))
        assertEquals(ChartTopic.TREND, topic("ڕەوتی بازاڕ چییە لە چارتەکە؟"))
        assertEquals(ChartTopic.LEVELS, topic("Where are support and resistance?"))
        assertEquals(ChartTopic.LEVELS, topic("پشتگیری لەکوێیە؟"))
        assertEquals(ChartTopic.SWEEPS, topic("Was there a liquidity sweep?"))
        assertEquals(ChartTopic.RISK, topic("How volatile is it?"))
        assertEquals(ChartTopic.FLOW, topic("Show me big trades"))
        assertEquals(ChartTopic.POSITIONS, topic("How are hedge funds positioned in gold?"))
        assertEquals(ChartTopic.POSITIONS, topic("What is the sentiment of XAUUSD?"))
        assertEquals(ChartTopic.POSITIONS, topic("سندوقی گەورە لە زێڕ چی دەکەن؟"))
        assertEquals(ChatIntent.Knowledge, route("What is known about sentiment?"))
        listOf("Do my markets move together?", "How do BTCUSDT and ETHUSDT correlate?", "What is the risk of my portfolio?", "بازاڕەکانم پێکەوە دەجووڵێن؟", "مەترسی پۆرتفۆلیۆکەم چەندە؟")
            .forEach { assertEquals(it, ChatIntent.Portfolio, route(it)) }
        listOf("What is a portfolio?", "Explain correlation").forEach { assertEquals(it, ChatIntent.Knowledge, route(it)) }
        assertEquals(ChartTopic.DECISION, topic("Should I buy now?"))
        assertEquals(ChartTopic.DECISION, topic("ئێستا بکڕم؟"))
        assertEquals(ChartTopic.SUMMARY, topic("Analyse the chart"))
    }

    @Test fun aNamedMarketStaysWithTheQuestion() {
        val gold = route("What is the trend of gold on M15?") as ChatIntent.Chart
        assertTrue(gold.market.matches("XAUUSD"))
        assertEquals(Timeframe.M15, gold.market.timeframe)
        assertTrue((route("Open the BTCUSDT chart") as ChatIntent.OpenChart).market.matches("BTCUSDT"))
    }

    @Test fun knowledgeQuestionsAreNotAnsweredFromTheChart() {
        listOf("What is known about gold?", "Why do support levels break?", "What is a liquidity sweep?", "سویپ چییە؟", "Something without a known word").forEach {
            assertEquals(it, ChatIntent.Knowledge, route(it))
        }
    }

    @Test fun onlyAnInstructionStartsAResearch() {
        val clear = route("Research one year of Gold M5 data and find why support breaks") as ChatIntent.Research
        assertTrue(clear.clear)
        assertEquals(365, clear.goal.days)
        assertTrue((route("تکایە لە یەک ساڵی زێڕ M5 بکۆڵەرەوە بۆچی پشتگیری دەشکێت") as ChatIntent.Research).clear)
        assertFalse("no market is named", (route("Research why support breaks") as ChatIntent.Research).clear)
        assertFalse("the verb is not the instruction", (route("My notes say to study gold trends") as ChatIntent.Research).clear)
        listOf("Show research results", "What did the research find?", "Did you research gold?", "How do I develop a strategy?", "ئەنجامی توێژینەوەکە چییە؟").forEach {
            assertFalse(it, route(it) is ChatIntent.Research)
        }
    }

    @Test fun commandsNeedACommandAndNothingElse() {
        assertEquals(MissionCommand.PAUSE, command("Pause"))
        assertEquals(MissionCommand.PAUSE, command("please stop the research"))
        assertEquals(MissionCommand.PAUSE, command("توێژینەوەکە ڕابگرە"))
        assertEquals(MissionCommand.CONTINUE, command("بەردەوام بە"))
        assertEquals(MissionCommand.CANCEL, command("Cancel this research"))
        assertEquals(MissionCommand.STATUS, command("How far is the research?"))
        listOf("stop loss 2 percent", "Trend continue or reverse", "cancel my order", "Should I stop?").forEach { assertFalse(it, route(it) is ChatIntent.Mission) }
        assertEquals(ChatIntent.Help, route("help"))
        assertEquals(ChatIntent.Help, route("   "))
    }
}
