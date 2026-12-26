package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.MasterAiContent
import com.fot.feature.workspace.terminal.ChartRenderProbe
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.LocalLiveResearch
import com.fot.feature.workspace.terminal.LocalOpenMasterAi
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** The numbered marks of an answer: from the chart to the source and from the source to the chart (V5-DEC-15). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
class AnswerMarksUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()
    private lateinit var c: AutonomousController
    private val terminal get() = c.terminal
    private var opened = 0
    private var shownPlaces = 0

    /** The chart above and the conversation below, as on the phone with the sheet half open. */
    private fun start(dir: File = temp.newFolder(), still: Boolean = true) {
        c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        rule.setContent {
            FotTheme { FotWindowClassProvider(reduceMotionPreference = still) { CompositionLocalProvider(LocalOpenMasterAi provides { opened++ }, LocalLiveResearch provides c.research) {
                Column {
                    Box(Modifier.weight(1f)) { ChartTerminalScreen(controller = terminal) }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { MasterAiContent(c, onShowPlace = { shownPlaces++ }) }
                }
            } } }
        }
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }
    private fun ask(text: String = "Where are support and resistance?"): ChatMessage {
        rule.onNodeWithTag("chat_input").performScrollTo().performTextInput(text)
        tap("chat_send")
        waitUntil { !c.chat.busy && c.chat.messages.lastOrNull()?.fromOwner == false }
        return c.chat.messages.last()
    }

    private fun tap(tag: String) { rule.onNodeWithTag(tag).performScrollTo().performClick(); rule.waitForIdle() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun layer() = rule.onNodeWithTag("chart_answer_marks", useUnmergedTree = true).fetchSemanticsNode().config
    private fun names() = layer()[SemanticsProperties.ContentDescription].single().substringAfter(": ").split(", ")
    private fun chosen(id: String) = rule.onNodeWithTag("chat_evidence_line_$id").fetchSemanticsNode().config[SemanticsProperties.Selected]
    private fun draw(): List<Pair<Int, Offset>> {
        rule.runOnIdle { rule.activity.window.decorView.run { draw(Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))) } }
        return ChartRenderProbe.lastMarks
    }

    @Test
    fun aMarkOpensItsSourceAndTheSourceLeadsBack() {
        start()
        assertEquals("no answer, no marks", 0, count("chart_answer_marks") + count("chart_quick_marks"))
        val a = ask()
        val levels = a.evidence.first { it.ref == "B03" }
        val swings = a.evidence.first { it.ref == "B02" }
        assertTrue(levels.places.isNotEmpty() && swings.places.isNotEmpty())
        // Every mark has the number of a source that is in the answer, and stands on a bar of the chart that made the price.
        val number = levels.id.removePrefix("E").toInt()
        assertTrue("${names()}", names().any { it.startsWith("$number ") && it.substringAfter(' ') in setOf("Support", "Resistance") })
        val bars = terminal.candlesFor(0).associateBy { it.openTimeEpochMs }
        a.evidence.flatMap { it.places }.forEach { p -> assertTrue("${p.text} ${p.price}", bars.getValue(p.timeMs).let { it.low == p.price || it.high == p.price }) }

        ShellTestSupport.reading(rule, terminal)
        val drawn = draw()
        assertTrue("$drawn", drawn.isNotEmpty())
        val (first, at) = drawn.first()
        rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(at) }
        waitUntil { count("chat_evidence_line_E$first") == 1 && c.chat.messages.isNotEmpty() }
        assertEquals("the conversation comes to the front", 1, opened)
        rule.onNodeWithTag("chat_evidence_line_E$first").assertIsDisplayed()
        assertTrue(chosen("E$first"))
        assertNull("the tap is not a tap on a bar", terminal.crosshairForPane(0))

        // Far away from it, the source brings the chart back to the bars.
        rule.runOnIdle { terminal.panViewport(0, terminal.state.activePane(), terminal.candlesFor(0).size, -100_000) }
        val source = a.evidence.first { it.places.isNotEmpty() && it.id != "E$first" }
        val to = source.places.maxOf { it.timeMs }
        assertFalse(terminal.shownPeriod()!!.let { to in it.fromMs until it.toMs })
        tap("chat_evidence_show_${source.id}")
        assertTrue(terminal.shownPeriod()!!.let { to in it.fromMs until it.toMs })
        assertEquals(1, shownPlaces)
        assertTrue(chosen(source.id) && !chosen("E$first"))
        assertTrue(draw().any { "E${it.first}" == source.id })
    }

    @Test
    fun theOwnerTakesTheMarksAwayAndBringsThemBack() {
        start()
        ask()
        assertTrue(draw().isNotEmpty())
        tap("chart_quick_marks")
        assertEquals(0, count("chart_answer_marks"))
        tap("chart_quick_marks")
        assertEquals(1, count("chart_answer_marks"))
        tap("chat_clear")
        assertEquals("marks do not outlive their sources", 0, count("chart_answer_marks") + count("chart_quick_marks"))
    }

    @Test
    fun anEarlierTimeAndAnotherBarSizeShowNoMarks() {
        start()
        val a = ask()
        val source = a.evidence.first { it.places.isNotEmpty() }
        tap("chat_evidence_${a.id}")
        rule.runOnIdle { terminal.toggleReplay() }
        rule.waitForIdle()
        assertEquals("they were found with bars that are not known here", 0, count("chart_answer_marks") + count("chart_quick_marks"))
        tap("chat_evidence_show_${source.id}")
        assertEquals(0, shownPlaces)
        assertTrue(c.chat.notice, c.chat.notice!!.contains("end Practice"))
        rule.runOnIdle { terminal.exitReplay() }
        rule.waitForIdle()
        assertEquals(1, count("chart_answer_marks"))

        val before = terminal.state.activePane().timeframeLabel
        rule.runOnIdle { terminal.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = if (before == "4H") "1H" else "4H") }
        rule.waitForIdle()
        assertEquals("other bars", 0, count("chart_answer_marks"))
        tap("chat_evidence_show_${source.id}")
        assertEquals(before, terminal.state.activePane().timeframeLabel)
        assertEquals(1, count("chart_answer_marks"))
        assertNull(c.chat.notice)
    }

    @Test
    fun aStoredAnswerStillKnowsItsPlaces() {
        val dir = temp.newFolder()
        val first = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        first.chat.send("What is the trend?")
        val end = System.nanoTime() + 40_000_000_000L
        while (first.chat.busy || first.chat.messages.size < 2) { assertTrue(System.nanoTime() < end); ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        val file = File(dir, "").walkTopDown().first { it.name == "master_ai_chat.json" }
        while ("seenUntilMs" !in file.readText()) { assertTrue(System.nanoTime() < end); Thread.sleep(5) }
        start(dir)
        val a = c.chat.messages.last()
        assertEquals("the chart starts clean", 0, count("chart_answer_marks"))
        tap("chat_evidence_${a.id}")
        tap("chat_evidence_show_${a.evidence.first { it.places.isNotEmpty() }.id}")
        assertEquals(1, count("chart_answer_marks"))
    }

    @Test
    fun aCursorSetsNewMarksOnceAndTheirNamesAreReadAtOnce() {
        start(still = false)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("chat_input").performTextInput("Where are support and resistance?")
        rule.onNodeWithTag("chat_send").performScrollTo().performClick()
        val end = System.currentTimeMillis() + 40_000
        while (count("chart_answer_marks") == 0) { ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeByFrame(); assertTrue(System.currentTimeMillis() < end); Thread.sleep(5) }
        val all = names().size
        val early = draw().size
        assertTrue("$early of $all", early < all)
        rule.mainClock.advanceTimeBy(3_000)
        val late = draw().size
        assertTrue("$late", late > early)
        // The way of the cursor does not come again.
        rule.runOnIdle { terminal.marks.shown = false }
        rule.mainClock.advanceTimeBy(100)
        rule.runOnIdle { terminal.marks.shown = true }
        rule.mainClock.advanceTimeBy(32)
        assertEquals(late, draw().size)
    }

    @Test
    @Config(qualifiers = "w360dp-h1400dp-xhdpi")
    fun everythingFitsOnANarrowPhoneWithLargeText() {
        RuntimeEnvironment.setFontScale(1.3f)
        start()
        val a = ask()
        tap("chat_evidence_${a.id}")
        assertTrue(draw().isNotEmpty())
        val cut = a.evidence.filter { it.places.isNotEmpty() }.map { "chat_evidence_show_${it.id}" }.plus("chart_quick_marks").flatMap { tag ->
            rule.onAllNodes(hasText("", substring = true) and (hasAnyAncestor(hasTestTag(tag)) or hasTestTag(tag)), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
                val found = ArrayList<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
                tag.takeIf { found.any { it.multiParagraph.didExceedMaxLines || it.layoutInput.maxLines == 1 && it.multiParagraph.maxIntrinsicWidth > it.size.width + 1f } }
            }
        }
        assertEquals(emptyList<String>(), cut)
    }
}
