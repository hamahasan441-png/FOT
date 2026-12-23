package com.fot.core.p23.qx.chat

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPromptTest {
    private val answer = ChatMessage(2, 0, false, "Nearest support below: 1980.5.", answers = 1, source = "XAUUSD 5m · 480 closed bars", evidence = listOf(
        ChatEvidence("E1", "B03", "Levels: support 1980.5", "Levels: support 1980.5"),
        ChatEvidence("E2", "claim:7", "A private note", ""),
        ChatEvidence("E3", "B08", "volatility 0.0012346", "volatility 0.0012346"),
    ))
    private fun prompt(question: String = "Where is support?") = checkNotNull(ChatPrompt.of("vendor/model", question, answer))
    private fun read(json: String) = prompt().read(json)
    private fun blocked(json: String) = (read(json) as ChatPrompt.Result.Blocked).reason

    @Test fun onlyShareableEvidenceLeavesThePhone() {
        val sent = prompt().request("id").messages.joinToString("\n") { it.content }
        assertTrue(sent.contains("E1: Levels: support 1980.5"))
        assertFalse(sent.contains("private note"))
        assertFalse(sent.contains("E2"))
        assertNull(ChatPrompt.of("vendor/model", "q", answer.copy(evidence = answer.evidence.filter { it.share.isEmpty() })))
    }

    @Test fun theLongestQuestionAndEvidenceStayWithinTheRequestLimits() {
        val line = "پشتگیری ".repeat(60)
        val many = answer.copy(source = "ب".repeat(400), evidence = (1..40).map { ChatEvidence("E$it", "x", line, line) })
        val text = checkNotNull(ChatPrompt.of("vendor/model", "ڕ".repeat(600), many)).request("id").messages.joinToString("\n") { it.content }
        assertTrue("${text.length}", text.length <= com.fot.core.p23.qx.QxDirectPolicy.MAX_TEXT)
        assertTrue("${text.toByteArray().size}", text.toByteArray().size + 32 <= 8192)
    }

    @Test fun anAnswerKeepsItsEvidenceAndNamesWhatIsMissing() {
        val r = read("""{"answer":"Support is at 1,980.5 and one bar moves about 0.0012.","cites":["E1","E3","E1"],"missing":"The order book."}""") as ChatPrompt.Result.Answered
        assertEquals(listOf("E1", "E3"), r.cited.map { it.id })
        assertEquals(listOf("Not in the evidence: The order book."), r.warnings)
    }

    @Test fun inventedNumbersAndMissingCitationsAreShownAsWarnings() {
        val r = read("""{"answer":"Support is at 1975 with 73 % strength.","cites":[],"missing":""}""") as ChatPrompt.Result.Answered
        assertEquals(2, r.warnings.size)
        assertTrue(r.warnings.last(), r.warnings.last().contains("1975") && r.warnings.last().contains("73"))
        val digits = read("""{"answer":"پشتگیری لە ١٩٨٠٫٥ە","cites":["E1"],"missing":""}""") as ChatPrompt.Result.Answered
        assertEquals(emptyList<String>(), digits.warnings)
    }

    @Test fun falseCitationsPromisesAndOtherFormsAreNotShown() {
        assertTrue(blocked("""{"answer":"Yes.","cites":["E2"],"missing":""}""").contains("does not exist"))
        assertTrue(blocked("""{"answer":"A guaranteed win.","cites":["E1"],"missing":""}""").contains("promised"))
        listOf("no json", "[]", """{"answer":"x"}""", """{"answer":"x","cites":["E1"],"missing":"","order":"buy"}""", """{"answer":5,"cites":[],"missing":""}""", """{"answer":"x","cites":"E1","missing":""}""")
            .forEach { assertTrue(it, blocked(it).contains("agreed form")) }
        assertTrue(blocked("""{"answer":" ","cites":[],"missing":""}""").contains("nothing"))
    }

    @Test fun numbersOfEveryScriptAreRead() =
        assertEquals(listOf("1200.5", "3.14", "25").map(::BigDecimal), ChatPrompt.numbers("1,200.5 and ٣٫١٤ and 25"))
}
