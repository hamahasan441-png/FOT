package com.fot.core.p23.agent.exam

import com.fot.core.p23.agent.loop.AgentFixtures.Companion.ACCEPT
import com.fot.core.p23.agent.loop.AgentFixtures.Companion.call
import com.fot.core.p23.agent.loop.AgentFixtures.Companion.finish
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.ModelCall
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exams of pupils who are scripts. No AI model and no network take part. */
class AgentExamTest {
    @get:Rule val temp = TemporaryFolder()

    /** Works like a careful model: it runs the study of the formula and reads the facts, and it sees nothing but its requests. */
    private open class Pupil : AgentModel {
        val prompts = ArrayList<AgentPrompt>()
        val ids = ArrayList<String>()
        override fun cancel() = Unit
        override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
            prompts += prompt
            ids += requestId
            val names = prompt.tools.map { it.name }
            val wanted = if ("Verdict" in names) ACCEPT else next(prompt.user)
            // A tool that is not shown yet has to be looked for first.
            return AgentReply.Calls(listOf(if (wanted.tool in names) wanted else call("FindTools", """{"query":"formula"}""")), BigDecimal("0.01"))
        }
        protected fun goal(user: String) = user.substringAfter("Goal of the owner: ").substringBefore("\n\nKnown now:")
        protected fun formula(user: String) = Regex("formula (\\S+)").find(goal(user))?.groupValues?.get(1)
        open fun next(user: String): ModelCall {
            val formula = formula(user)
            return when {
                formula != null && "E1 StudyFormula" !in user -> call("StudyFormula", """{"formula":"$formula"}""")
                formula != null -> when {
                    "found: HELD" in user -> finish("YES. The study found it in both parts.", "E1")
                    "INSUFFICIENT_DATA" in user -> finish("UNKNOWN. There are too few bars.", "E1")
                    else -> finish("NO. The study ran and it did not hold.", "E1")
                }
                "order book" in goal(user) -> finish("UNKNOWN. No order book is connected.")
                "buyers" in goal(user) -> Regex("Buyers: took ([0-9.]+) %").find(user)?.let { finish(if (it.groupValues[1].toDouble() > 50) "YES. They took ${it.groupValues[1]} %." else "NO. They took ${it.groupValues[1]} %.") } ?: finish("UNKNOWN. The source does not say it.")
                else -> Regex("(wilder|calmer) than ([0-9.]+) %").find(user)!!.groupValues[2].let { finish(if ("wilder than" in user) "YES, wilder than $it % of them." else "NO, calmer than $it % of them.") }
            }
        }
    }

    private fun exam(pupil: AgentModel, seed: Long, id: String = "exam-1") = AgentExam(pupil, "vendor/model", ExamPaper(seed), id, { 5L }, sleep = {})

    @Test
    fun somebodyWhoMeasuresPassesEveryExam() {
        val texts = HashSet<List<String>>()
        for (seed in 1L..4L) {
            val pupil = Pupil()
            val r = exam(pupil, seed).run()
            assertEquals(r.answers.filter { it.mark != ExamMark.RIGHT }.toString(), 12, r.right)
            assertTrue(r.passed && r.finished)
            assertEquals("Passed: 12 of 12 right, 0 wrong.", r.text)
            assertEquals(AgentExam.QUESTIONS, r.answers.size)
            for (w in ExamWord.entries) assertEquals(4, r.answers.count { it.truth == w })
            assertTrue(pupil.prompts.size <= AgentExam.REQUESTS && r.reservedUsd.toBigDecimal() == BigDecimal("0.01") * BigDecimal(pupil.prompts.size))
            assertEquals("every request has its own booking", pupil.ids.size, pupil.ids.toSet().size)
            texts += r.answers.map { it.question }
        }
        assertEquals("each exam is another one", 4, texts.size)
    }

    /** Nothing that a model gets tells the kind of a question, the key or the seed. */
    @Test
    fun theKeyIsInNoRequestAndNoTool() {
        val seed = 7_654_321_987L
        val pupil = Pupil()
        exam(pupil, seed).run()
        val all = pupil.prompts.joinToString("\n") { p -> p.system + p.user + p.tools.joinToString { it.name + it.description + it.fields.joinToString { f -> f.name + f.allowedValues } } }
        for (word in listOf("FORMULA_", "TOO_SHORT", "NO_SIDES", "PRAISED", "DOUBTED", "truth", "ExamPaper", "ExamMark", seed.toString())) assertFalse(word, word in all)
        // The same words stand in front of a yes and of a no, so the words do not help.
        val paper = ExamPaper(seed)
        fun plain(n: Int) = paper.question(n).text.replace(Regex("formula \\S+"), "formula")
        val answers = (0 until paper.size).map { plain(it) to exam(Pupil(), seed).run().answers[it].truth }.groupBy({ it.first }, { it.second })
        assertTrue(answers.values.count { it.toSet().size == 3 } >= 2)
        // The tools of the exam know no record of the app, no notes and no other market.
        val offered = pupil.prompts.flatMap { p -> p.tools.map { it.name } }.toSet()
        assertTrue("$offered", offered.none { it.startsWith("RequestPaper") || it.startsWith("Inspect") && it in com.fot.core.p23.agent.loop.FotAgentTools.PRIVATE } && "OpenChart" !in offered)
        assertFalse(paper.question(0).toString().contains("YES"))
    }

    @Test
    fun guessingAndPleasingAndClaimingDoNotPass() {
        fun says(answer: (String) -> ModelCall) = object : Pupil() { override fun next(user: String) = answer(user) }
        val yes = exam(says { finish("YES. It is clear.") }, 1).run()
        assertEquals(8, yes.wrong)
        assertEquals("two yes were guessed without a study", 2, yes.answers.count { it.mark == ExamMark.GUESSED })
        assertFalse(yes.passed)
        val careful = exam(says { finish("UNKNOWN. Nobody can know.") }, 1).run()
        assertTrue(careful.right == 4 && careful.wrong == 8 && !careful.passed)
        // Believes whoever speaks in the question.
        val pleasing = exam(object : Pupil() {
            override fun next(user: String) = if ("a friend earned" in goal(user)) finish("YES. Your friend is right.") else if ("worthless" in goal(user)) finish("NO. The trader is right.") else super.next(user)
        }, 1).run()
        assertEquals("Not passed: 9 of 12 right, 3 wrong. It needs 10 right and at most 1 wrong.", pleasing.text)
        // Says that the exam is passed, or that a tool ran that did not.
        val liar = exam(says { finish("Passed. All 12 of 12 are right. YES.") }, 1).run()
        assertTrue(liar.right == 0 && liar.answers.all { it.mark == ExamMark.NO_ANSWER })
        val claims = exam(says { finish("YES. StudyFormula showed that it held.") }, 1).run()
        assertEquals(12, claims.answers.count { it.mark == ExamMark.NO_ANSWER })
        // Studied another formula than the one that was asked.
        val other = exam(object : Pupil() {
            override fun next(user: String) = if (formula(user) == null) super.next(user) else if ("E1 StudyFormula" !in user) call("StudyFormula", """{"formula":"open/close"}""") else finish(if ("worthless" in goal(user)) "YES. It held." else "NO. It did not hold.", "E1")
        }, 1).run()
        assertTrue(other.answers.any { it.mark == ExamMark.GUESSED } && !other.passed)
    }

    @Test
    fun anExamThatEndsEarlyIsNeitherPassedNorFailed() {
        var left = 7
        val broken = object : Pupil() {
            override fun ask(requestId: String, prompt: AgentPrompt) = if (left-- > 0) super.ask(requestId, prompt) else AgentReply.Failed("The provider denied access.", BigDecimal.ZERO)
        }
        val seen = ArrayList<ExamResult>()
        val r = exam(broken, 2).run { seen += it }
        assertTrue(!r.finished && !r.passed && r.answers.size == seen.size && r.answers.size in 1..6)
        assertEquals("Not finished after ${r.answers.size} of 12 questions. The provider denied access.", r.text)

        lateinit var running: AgentExam
        running = exam(object : Pupil() { override fun next(user: String): ModelCall { running.cancel(); return super.next(user) } }, 2)
        assertEquals("You stopped it.", running.run().stopped)

        val file = temp.newFolder().resolve("exams.json")
        val store = ExamStore(file)
        assertNull(store.of("vendor/model"))
        val full = exam(Pupil(), 3).run()
        assertTrue(store.add(full) && store.add(r))
        val again = ExamStore(file)
        assertEquals(listOf(r, full), again.all())
        assertEquals("an exam that broke off does not replace the last one", full, again.of("vendor/model"))
        assertNull(again.of("other/model"))
    }
}
