package com.fot.core.autonomous

import com.fot.core.autonomous.evolution.OwnStrategies
import com.fot.core.autonomous.evolution.StrategyFile
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.model.OwnerApproval
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TestReportRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class OwnStrategiesTest {
    @get:Rule val temp = TemporaryFolder()
    private val strategy = StrategyCatalog.examples().first()
    private fun refused(text: String) = (StrategyFile.read(text) as StrategyFile.Read.Refused).reason

    @Test
    fun whatTheOwnerBuiltIsThereAfterARestartUntilItIsDeleted() {
        val file = File(temp.root, OwnStrategies.FILE_NAME)
        val mine = OwnStrategies(file)
        assertNull(mine.add(strategy))
        assertNotNull("nothing is replaced", mine.add(strategy.copy(name = "Another")))
        assertEquals(listOf(strategy), OwnStrategies(file).all())
        assertNull(OwnStrategies(file).delete(strategy.id))
        assertTrue(OwnStrategies(file).all().isEmpty())
    }

    @Test
    fun whatThisVersionCannotRunIsSaidAndStaysInTheFile() {
        val file = File(temp.root, OwnStrategies.FILE_NAME)
        OwnStrategies(file).add(strategy)
        file.writeText(file.readText().replaceFirst("\"maxOpenPositions\":${strategy.riskRequirements.maxOpenPositions}", "\"maxOpenPositions\":0"))
        val mine = OwnStrategies(file)
        assertTrue(mine.all().isEmpty())
        assertTrue("${mine.problem}", strategy.name in mine.problem!!)
        assertNull(mine.add(strategy.copy(id = "another")))
        assertTrue("\"maxOpenPositions\":0" in file.readText())
        assertEquals(listOf("another"), OwnStrategies(file).all().map { it.id })
    }

    @Test
    fun aDamagedFileIsSaidAndKept() {
        val file = File(temp.root, OwnStrategies.FILE_NAME).apply { writeText("{\"strategies\": [") }
        val mine = OwnStrategies(file)
        assertTrue(mine.all().isEmpty())
        assertNotNull(mine.problem)
        assertTrue(temp.root.listFiles()!!.any { ".corrupt-" in it.name })
    }

    @Test
    fun everyStrategyOfTheCatalogComesBackFromItsFile() {
        for (s in StrategyCatalog.examples()) {
            val back = (StrategyFile.read(StrategyFile.write(s)) as StrategyFile.Read.Ok).strategy
            assertEquals(s.copy(lifecycle = StrategyLifecycle.DRAFT, testReports = emptyList(), riskValidation = null, ownerApproval = null, rollbackVersionId = null), back)
        }
    }

    @Test
    fun aFileBringsRulesAndNoProof() {
        val text = StrategyFile.write(strategy)
        // Somebody writes an approval into the file by hand.
        val claimed = text.replaceFirst("\"lifecycle\": \"DRAFT\"", "\"lifecycle\": \"PROMOTED\"")
            .replaceFirst("\"testReports\": []", "\"testReports\": [{\"reportId\": \"r\", \"kind\": \"BACKTEST\", \"generatedAtEpochMs\": 1, \"summary\": \"fine\"}]")
            .replaceFirst("\"ownerApproval\": null", "\"ownerApproval\": {\"approverId\": \"me\", \"approvedAtEpochMs\": 1, \"reference\": \"x\"}")
        assertTrue(claimed.contains("PROMOTED") && claimed.contains("approverId") && claimed.contains("reportId"))
        val read = (StrategyFile.read(claimed) as StrategyFile.Read.Ok).strategy
        assertEquals(StrategyLifecycle.DRAFT, read.lifecycle)
        assertEquals(emptyList<TestReportRef>(), read.testReports)
        assertEquals(null as OwnerApproval?, read.ownerApproval)
    }

    @Test
    fun aWrongFileIsRefusedWithAReason() {
        val text = StrategyFile.write(strategy)
        assertTrue("damaged" in refused(text.take(text.length / 2)))
        assertTrue("no strategy file" in refused("[]"))
        assertTrue("no strategy file" in refused(text.replace("fot-strategy", "something")))
        assertTrue("newer" in refused(text.replace("\"formatVersion\": 1", "\"formatVersion\": 2")))
        assertTrue("not allowed" in refused(text.replace("\"id\": \"${strategy.id}\"", "\"id\": \"../../x\"")))
        assertTrue("nested" in refused("[".repeat(100_000)))
        assertTrue("larger" in refused(" ".repeat(StrategyFile.MAX_CHARS + 1)))
        assertEquals("not more than needed is read", true, StrategyFile.text(ByteArrayInputStream(ByteArray(5_000_000) { 32 })).length < StrategyFile.MAX_CHARS + 10_000)
        // A rule that looks at later bars.
        val ahead = Regex("\"offset\": 0").replaceFirst(text, "\"offset\": -1")
        assertTrue(ahead != text)
        assertTrue(refused(ahead), "no lookahead" in refused(ahead))
    }
}
