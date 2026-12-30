package com.fot.core.p23.agent.factory

import com.fot.core.p23.agent.AgentToolCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtifactFactoryTest {
    @get:Rule val temp = TemporaryFolder()
    private fun factory(file: File? = null) = ArtifactFactory(file, { AgentToolCatalog.all }) { 5L }
    private fun ArtifactResult.stored() = (this as? ArtifactResult.Stored)?.artifact ?: throw AssertionError((this as ArtifactResult.Refused).reason)
    private fun ArtifactResult.reason() = (this as ArtifactResult.Refused).reason
    private val formula = "(close - mean(close, 17)) / std(close, 23) * delta(low, 3)"

    @Test fun aFormulaIsStoredOnceUsedByNameAndSurvivesARestart() {
        val file = temp.root.resolve("artifacts.json")
        val f = factory(file)
        val a = f.saveFormula("Stretch_low", formula, "How far the price is stretched", "vendor/model", "agent-1").stored()
        assertEquals("my.stretch_low@1", a.id)
        assertEquals(listOf("close", "low").toSet(), a.needs.toSet())
        assertTrue((f.saveFormula("stretch_low", formula, "again", "owner") as ArtifactResult.Stored).known)
        assertTrue("another name for the same calculation", f.saveFormula("other", "2 * ($formula)", "copy", "owner").reason().contains("my.stretch_low@1"))
        assertEquals("a calculation is found by what it does", "my.stretch_low@1", f.nameOf(com.fot.core.indicators.factor.FactorExpression.parse("-1 * ($formula)")))
        assertNull(f.nameOf(com.fot.core.indicators.factor.FactorExpression.parse("delta(close, 9)  / std(close, 23) * low")))
        val share = f.saveFormula("body_share", "(close - low) / (close - low + (high - open) * 2)", "Where the bar ended", "owner").stored()
        assertEquals("a / (a + b) is 1 - b / (a + b)", share.id, f.nameOf(com.fot.core.indicators.factor.FactorExpression.parse("(high - open) / ((high - open) + (close - low) / 2)")))
        assertTrue(f.saveFormula("rest_share", "(high - open) * 2 / (close - low + (high - open) * 2)", "copy", "owner").reason().contains(share.id))
        assertEquals("my.stretch_low@2", f.saveFormula("stretch_low", "delta(close, 9) / std(close, 23) * low", "second idea", "owner").stored().id)
        assertEquals(formula.replace(" ", ""), f.formula("my.stretch_low@1")!!.text.replace(" ", ""))
        assertTrue(f.retire("my.stretch_low@2"))

        val again = factory(file)
        assertNull(again.problem)
        assertEquals(f.all(), again.all())
        assertEquals("the retired version is no default any more", f.formula("my.stretch_low@1")!!.text, again.formula("my.stretch_low")!!.text)
        assertNotNull("it stays readable by its full ID", again.formula("my.stretch_low@2"))
        assertNull(again.formula("close"))
        assertEquals(setOf("vwap", "bought", "volume"), f.saveFormula("buyers", "delta(bought / volume, 5) * mean(vwap, 9) / vwap", "Buyers against the paid price", "owner").stored().needs.toSet())
    }

    @Test fun anIndicatorOfSeveralLinesIsOneThing() {
        val file = temp.root.resolve("artifacts.json")
        val f = factory(file)
        val band = "upper = mean(close, 20) + 2 * std(close, 20); lower = mean(close, 20) - 2 * std(close, 20)"
        val a = f.saveFormula("band", band, "Room around the average", "vendor/model", "agent-1").stored()
        assertEquals(ArtifactKind.INDICATOR to "my.band@1", a.kind to a.id)
        assertEquals(listOf("close"), a.needs)
        assertTrue(a.checks.toString(), "stands on the prices" in a.checks)
        assertTrue("stands in its own pane" in f.saveFormula("bodies", "body = close - open; size = high - low", "Bodies", "owner").stored().checks)
        assertTrue("another name for the same calculation", "my.band@1" in f.saveFormula("copy", "b = mean(close, 20) - 2 * std(close, 20); a = mean(close, 20) + 2 * std(close, 20)", "copy", "owner").reason())
        for ((text, why) in listOf("a = close; b = close - close + open - open" to "b: The formula always gives the same value", "a = close; b = delay(close, 200)" to "120 bars", "a = close; b = rank(close)" to "", "a = close; b" to "has no name"))
            assertTrue("$text: ${f.saveFormula("bad_one", text, "x", "owner").reason()}", why in f.saveFormula("bad_one", text, "x", "owner").reason())
        assertTrue("one name for one kind", "already the name" in f.saveFormula("band", formula, "x", "owner").reason())

        val again = factory(file)
        assertNull(again.problem)
        assertEquals(f.all(), again.all())
        assertEquals("a chart draws it whole", band, again.drawing("my.band"))
        assertEquals("a study reads one line", "mean(close, 20) - 2 * std(close, 20)", again.formula("my.band.lower")!!.text)
        assertNotNull(again.formula("my.band@1.upper"))
        for (id in listOf("my.band", "my.band.middle", "my.none.upper", "my.band.")) assertNull(id, again.formula(id))
        // A file that was changed outside of the app loses only what is wrong.
        val far = a.copy(name = "my.far_back", formula = "a = close; b = delay(close, 200)")
        write(file, a.copy(formula = band.replace("lower = mean(close", "lower = mean(open")), far.copy(hash = far.contentHash()), f.find("my.bodies")!!)
        assertEquals(listOf("my.bodies"), factory(file).all().map { it.name })
    }

    /** Somebody writes [items] into the file, with a right checksum of the file. */
    private fun write(file: File, vararg items: Artifact) {
        file.delete(); listOf(".bak1", ".bak2").forEach { File(file.path + it).delete() }
        val store = com.fot.core.p23.storage.P23JsonStore(file, kotlinx.serialization.json.JsonElement.serializer(), nowMs = { 1L })
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        assertTrue(store.save(kotlinx.serialization.json.JsonObject(mapOf("items" to json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Artifact.serializer()), items.toList())))))
    }

    @Test fun whatCannotBeTrustedIsRefused() {
        val f = factory()
        val library = com.fot.core.indicators.factor.FactorLibrary.all().first { !it.expression.crossSectional }
        assertTrue(f.saveFormula("copy_of", library.expression.text, "x", "owner").reason().contains(library.id))
        for ((text, why) in listOf("exec(close)" to "read", "close - close" to "same value", "delay(close, 200)" to "120 bars", "rank(close)" to "", "1 / 0" to "", "close + volume" to "price with volume")) assertTrue("$text: ${f.saveFormula("bad_one", text, "x", "owner").reason()}", why in f.saveFormula("bad_one", text, "x", "owner").reason())
        assertTrue(f.saveFormula("a b", formula, "x", "owner").reason().contains("name"))
        assertTrue(f.saveFormula("no_purpose", formula, " ", "owner").reason().contains("sentence"))

        fun steps(vararg s: ArtifactStep) = f.saveWorkflow("steps", s.toList(), "x", "owner")
        val ok = ArtifactStep("CalculateIndicator", mapOf("indicator" to "atr"))
        for ((step, why) in listOf(
            ArtifactStep("RequestPaperEntry", mapOf("direction" to "LONG")) to "cannot be a step", ArtifactStep("InspectPaperPosition") to "cannot be a step", ArtifactStep("DrawOnChart") to "cannot be a step",
            ArtifactStep("OpenChart", mapOf("market" to "COIN")) to "cannot be a step", ArtifactStep("ShowOnChart", mapOf("show" to "volume")) to "cannot be a step",
            ArtifactStep("SaveFormula") to "cannot be a step", ArtifactStep("Shell") to "cannot be a step", ArtifactStep("CalculateIndicator") to "needs 'indicator'",
            ArtifactStep("StudyPatterns", mapOf("shapeBars" to "500")) to "out of range", ArtifactStep("StudyPatterns", mapOf("shapeBars" to "NaN")) to "out of range", ArtifactStep("StudyPatterns", mapOf("compare" to "ANY")) to "not allowed",
            ArtifactStep("RunBacktest", mapOf("strategyId" to "x", "slippagePct" to "0")) to "cannot be set", ArtifactStep("GetMarketStructure", mapOf("symbol" to "X")) to "cannot be set",
        )) assertTrue("$step: ${steps(ok, step).reason()}", why in steps(ok, step).reason())
        assertTrue(steps().reason().contains("1 to 12"))
        assertTrue(steps(ok, ok).reason().contains("same"))
        assertTrue(f.all().isEmpty())
        assertEquals("my.steps@1", steps(ok).stored().id)
        assertTrue("one name, one kind", f.saveFormula("steps", formula, "x", "owner").reason().contains("something else"))
    }

    @Test fun stepsRejectFractionalLookbacksAndCannotBeChangedByAMutableCaller() {
        val f = factory()
        fun steps(args: Map<String, String>) = f.saveWorkflow("study", listOf(ArtifactStep("StudyPatterns", args)), "shape", "owner")
        assertTrue("integer" in steps(mapOf("shapeBars" to "8.5")).reason())
        val params = mutableMapOf("shapeBars" to "8")
        val item = steps(params).stored()
        params["shapeBars"] = "500"
        assertEquals("8", item.steps.single().args.getValue("shapeBars"))
        assertEquals(item.hash, item.contentHash())
        assertEquals(item, steps(mapOf("shapeBars" to "8")).stored())
    }

    @Test fun aChangedFileMeetsTheSameChecksAgain() {
        val file = temp.root.resolve("artifacts.json")
        val f = factory(file)
        f.saveWorkflow("look", listOf(ArtifactStep("GetMarketStructure")), "x", "owner").stored()
        f.saveWorkflow("measure", listOf(ArtifactStep("InspectVolatility")), "x", "owner").stored()
        // Another tool in the stored steps.
        val item = f.all().first { it.name == "my.look" }
        val bad = item.copy(steps = listOf(ArtifactStep("RequestPaperEntry")))
        write(file, bad, bad.copy(name = "my.rehashed", hash = bad.contentHash()), f.all().first { it.name == "my.measure" })
        val again = factory(file)
        assertEquals(listOf("my.measure@1"), again.all().map { it.id })
        assertTrue(again.problem!!.startsWith("2 stored items"))

        file.writeText("{"); listOf(".bak1", ".bak2").forEach { File(file.path + it).delete() }
        val broken = factory(file)
        assertNotNull(broken.problem)
        assertTrue(broken.saveWorkflow("new_one", listOf(ArtifactStep("GetMarketStructure")), "x", "owner").reason().contains("cannot be stored"))
    }
}
