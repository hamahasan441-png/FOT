package com.fot.core.p23.qx.chat

import com.fot.core.p23.qx.mission.ResearchGoal

/** What the owner can ask about the bars that the chart shows. */
enum class ChartTopic { SUMMARY, TREND, LEVELS, SWEEPS, RISK, FLOW, POSITIONS, DATA, DECISION }

enum class MissionCommand { STATUS, PAUSE, CONTINUE, CANCEL }

sealed interface ChatIntent {
    /** A research instruction. [clear] is false when the text could also mean something else; then the owner confirms it. */
    data class Research(val goal: ResearchGoal, val clear: Boolean) : ChatIntent
    data class Mission(val command: MissionCommand) : ChatIntent
    data class OpenChart(val market: ResearchGoal) : ChatIntent
    data class Chart(val topic: ChartTopic, val market: ResearchGoal) : ChatIntent
    data object Portfolio : ChatIntent
    data object Knowledge : ChatIntent
    data object Help : ChatIntent
}

/**
 * Decides what a sentence in English or Sorani asks for. Fixed rules, no model: the same sentence
 * always leads to the same work, also without a network.
 */
object ChatRouter {
    private val polite = Regex("^(?:please|can you|could you|would you|i want you to|i want to|let us|let's|تکایە|دەتوانیت|دەتوانی|دەمەوێت|دەمەوێ)\\s+")
    private val questionStart = setOf("what", "why", "how", "which", "who", "when", "where", "is", "are", "was", "did", "does", "do", "has", "have", "will", "should",
        "چی", "بۆچی", "چۆن", "کام", "کامە", "ئایا", "کەی", "لەکوێ", "چەند")
    private val researchVerbs = setOf("research", "investigate", "discover", "study", "develop", "explore")
    private val researchPhrases = listOf("find out", "find a strategy", "build a strategy", "create a strategy", "test whether")
    private val researchKurdish = listOf("بپشکنە", "بکۆڵەرەوە", "بکۆڵرەوە", "توێژینەوە بکە", "توێژینەوە لە", "لێکۆڵینەوە بکە", "لێکۆڵینەوە لە", "بدۆزەرەوە", "بدۆزەوە", "ستراتیژی دروست بکە", "ستراتیژییەک دروست بکە", "گەشە بدە", "گەشەپێبدە")
    private val pause = setOf("pause", "stop", "halt", "ڕابگرە", "رابگرە", "بوەستێنە", "بوەستە")
    private val goOn = setOf("continue", "resume", "بەردەوام", "بەردەوامبە")
    private val cancel = setOf("cancel", "abort", "هەڵبوەشێنەوە", "هەڵبوەشێنەرەوە", "هەڵیبوەشێنەوە", "هەڵیبوەشێنەرەوە", "هەڵیوەشێنەوە")
    /** Words beside a command that do not change what it is about. "Stop loss" and "cancel the order" are no commands for a research. */
    private val beside = setOf("the", "this", "my", "it", "now", "research", "mission", "experiment", "search", "for", "good", "with", "please",
        "ئەم", "توێژینەوە", "توێژینەوەکە", "توێژینەوەیە", "لێکۆڵینەوە", "لێکۆڵینەوەکە", "لێکۆڵینەوەیە", "کارەکە", "بە", "لە", "یەکجاری", "ئێستا", "تکایە")
    private val here = listOf("the chart", "this chart", "right now", "market now", "چارتەکە", "چارتەوە", "ئێستا")
    private val status = listOf("status", "progress", "how far", "پێشکەوتن", "گەیشتووە", "گەیشتوویت")
    private val show = setOf("show", "open", "switch", "پیشان", "پیشانم", "نیشان", "نیشانم", "بکەرەوە", "بگۆڕە")
    private val help = setOf("help", "یارمەتی")
    private val general = listOf("why do ", "why does ", "how do ", "how does ", "what is a ", "what is an ", "what are the reasons", "known", "knowledge", "learned", "learnt", "did you learn", "explain", "define", "meaning",
        "result", "زانیاری", "فێر", "چییە", "واتای", "ئەنجام", "بەڵگە", "دەزانیت", "دەزانی")
    private val portfolio = listOf("portfolio", "move together", "moving together", "correlat", "diversif", "same bet", "پۆرتفۆلیۆ", "پۆرتفۆڵیۆ", "پێکەوە دەجووڵ", "پێکەوە دەجوڵ", "هاوجووڵە")
    private val definitions = listOf("what is a ", "what is an ", "what does ", "define", "meaning", "explain", "known", "learned", "learnt", "واتای")
    private val topics = listOf(
        ChartTopic.POSITIONS to listOf("positioning", "positioned", "sentiment", "hedge fund", "funds", "large traders", "speculators", "cot report", "commitments of traders", "سندوقی", "سندووقی", "بازرگانە گەورەکان", "هەستی بازاڕ", "پۆزیشنی گەورە"),
        ChartTopic.SWEEPS to listOf("sweep", "liquidity", "stop hunt", "سویپ", "لیکویدیتی"),
        ChartTopic.LEVELS to listOf("support", "resistance", "level", "s/r", "ئاست", "پشتگیری", "بەرگری", "سەپۆرت"),
        ChartTopic.TREND to listOf("trend", "direction", "bullish", "bearish", "regime", "structure", "ڕەوت", "ئاڕاستە", "ترێند"),
        ChartTopic.RISK to listOf("risk", "volatil", "unusual", "مەترسی", "ڕیسک"),
        ChartTopic.FLOW to listOf("delta", "order flow", "order book", "spread", "big trade", "footprint", "imbalance", "absorption", "volume", "cvd", "دەڵتا", "دێڵتا", "قەبارە", "سپرێد", "مامەڵەی گەورە", "دەفتەری داواکاری"),
        ChartTopic.DECISION to listOf("buy", "sell", "trade now", "entry", "decision", "should i", "بکڕم", "بفرۆشم", "بڕیار"),
        ChartTopic.DATA to listOf("data", "quality", "source", "داتا"),
        ChartTopic.SUMMARY to listOf("chart", "analyse", "analyze", "analysis", "right now", "market now", "شیکاری", "چارت", "ئێستا"),
    )

    fun plain(text: String): String = text.trim().lowercase().replace("\u200c", "").replace('ي', 'ی').replace('ك', 'ک').replace(Regex("\\s+"), " ")

    /** [known] are the instruments of the chart and of the datasets. */
    fun route(text: String, known: Collection<String> = emptyList()): ChatIntent {
        var s = plain(text)
        while (true) s = polite.replace(s, "").takeIf { it != s } ?: break
        val words = s.split(Regex("[^\\p{L}\\p{N}/]+")).filter { it.isNotEmpty() }
        val first = words.firstOrNull() ?: return ChatIntent.Help
        val question = first in questionStart || s.endsWith('?') || s.endsWith('؟')
        if (words.size <= 2 && first in help) return ChatIntent.Help
        if (!question) listOf(cancel to MissionCommand.CANCEL, pause to MissionCommand.PAUSE, goOn to MissionCommand.CONTINUE)
            .firstOrNull { (verbs, _) -> words.any { it in verbs } && words.all { it in verbs || it in beside } }?.let { return ChatIntent.Mission(it.second) }
        if (listOf("what are you testing", "what is being tested", "why did the branch fail", "why did it fail",
                "what remains", "how much did you use", "when does the data end", "research evidence", "mission evidence",
                "چی تاقی دەکەیتەوە", "بۆچی شکستی هێنا", "چی ماوە", "بەڵگەی توێژینەوە", "ئەنجامی توێژینەوە").any { it in s })
            return ChatIntent.Mission(MissionCommand.STATUS)
        if (words.size <= 8 && status.any { it in s }) return ChatIntent.Mission(MissionCommand.STATUS)

        val goal = ResearchGoal.parse(text, known)
        val named = goal.symbols.isNotEmpty()
        if (com.fot.core.p23.qx.mission.levels.LevelRequest.suggested(goal) &&
            ("بپشکنە" in s || "test whether" in s || "investigate" in s || "study" in s || "research" in s))
            return ChatIntent.Research(goal, clear = !question)
        if (!question && goal.deepResearch) return ChatIntent.Research(goal, clear = false)
        if (first in researchVerbs || researchPhrases.any { s.startsWith(it) }) return ChatIntent.Research(goal, clear = named)
        if (!question && researchKurdish.any { it in s }) return ChatIntent.Research(goal, clear = named)
        if (words.any { it in show } && !question && (named || goal.timeframe != null)) return ChatIntent.OpenChart(goal)
        if (!question && words.size >= 4 && (words.any { it in researchVerbs } || researchPhrases.any { it in s })) return ChatIntent.Research(goal, clear = false)

        if (portfolio.any { it in s } && definitions.none { it in s }) return ChatIntent.Portfolio
        val topic = topics.firstOrNull { (_, marks) -> marks.any { it in s } }?.first
        if (topic == null || general.any { it in s } && here.none { it in s }) return ChatIntent.Knowledge
        return ChatIntent.Chart(topic, goal)
    }
}
