package com.fot.core.model.layout

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** V5 N05: the layout store's format, integrity rules, bounds and concurrency. */
class N05LayoutStoreTest {
    private val dir: File = Files.createTempDirectory("fot-n05").toFile()
    private val file = File(dir, LayoutStore.FILE_NAME)
    private var clock = 1_000L

    @After
    fun cleanup() {
        LayoutStore.dropSharedInstances()
        dir.deleteRecursively()
    }

    private fun store() = LayoutStore(file, nowMs = { clock++ })

    private class Fake(override val owner: String, override val group: String, var values: Map<String, String>) : LayoutParticipant {
        var resets = 0
        override fun capture() = values
        override fun apply(values: Map<String, String>) { this.values = values }
        override fun reset() { resets++; values = emptyMap() }
    }

    @Test
    fun aMissingFileStartsEmptyAndTheFirstWriteCreatesSchemaOne() {
        val s = store()
        assertEquals(LayoutStoreStatus.CREATED, s.status)
        assertNull(s.notice)
        assertFalse(file.exists())
        assertTrue(s.putSection("terminal", mapOf("session" to "{}")))
        assertTrue(s.updateSession("research", "RESEARCH"))
        val text = file.readText()
        assertTrue(text, text.contains("\"schemaVersion\":1"))

        val reopened = store()
        assertEquals(LayoutStoreStatus.OK, reopened.status)
        assertEquals(mapOf("session" to "{}"), reopened.section("terminal"))
        assertEquals("research", reopened.session().route)
        assertEquals("RESEARCH", reopened.session().group)
    }

    @Test
    fun everyWriteKeepsThePreviousGoodFileAsBackupAndLeavesNoTempFiles() {
        val s = store()
        s.putSection("a", mapOf("k" to "1"))
        s.putSection("a", mapOf("k" to "2"))
        val bak = File(file.parentFile, file.name + ".bak")
        assertTrue(bak.isFile)
        assertTrue(bak.readText().contains("\"k\":\"1\""))
        assertTrue(file.readText().contains("\"k\":\"2\""))
        assertEquals(emptyList<String>(), file.parentFile.list()!!.filter { ".tmp" in it })
    }

    @Test
    fun aCorruptFileIsQuarantinedAndTheBackupIsRestored() {
        store().apply { putSection("a", mapOf("k" to "good")); putSection("a", mapOf("k" to "newer")) }
        file.writeText("{ this is not json")
        val s = store()
        assertEquals(LayoutStoreStatus.RECOVERED_FROM_BACKUP, s.status)
        assertEquals(mapOf("k" to "good"), s.section("a"))
        assertTrue(s.notice!!.contains("last good copy"))
        val q = s.quarantined.single()
        assertEquals("{ this is not json", q.readText())
        assertTrue(q.parentFile.name == "quarantine" && q.name.startsWith("layout_store.json.corrupt-"))
        // The restored copy was written back, so the next launch is clean.
        assertEquals(LayoutStoreStatus.OK, store().status)
    }

    @Test
    fun aCorruptFileWithoutAGoodBackupFallsBackToDefaults() {
        file.parentFile.mkdirs()
        file.writeText("[1,2,3]")
        val s = store()
        assertEquals(LayoutStoreStatus.QUARANTINED_DEFAULTS, s.status)
        assertNull(s.section("a"))
        assertTrue(s.notice!!.contains("moved aside"))
        assertEquals(1, s.quarantined.size)
        assertTrue("defaults stay writable", s.putSection("a", mapOf("k" to "v")))
        s.dismissNotice()
        assertNull(s.notice)
    }

    @Test
    fun anOversizedFileIsQuarantinedWithoutBeingParsed() {
        file.parentFile.mkdirs()
        file.writeText("{\"schemaVersion\":1,\"pad\":\"" + "x".repeat(4096) + "\"}")
        val s = LayoutStore(file, nowMs = { clock++ }, maxBytes = 1024)
        assertEquals(LayoutStoreStatus.QUARANTINED_DEFAULTS, s.status)
        assertTrue(s.notice!!.contains("over 1 KiB"))
    }

    @Test
    fun aNewerSchemaIsNeverOverwritten() {
        file.parentFile.mkdirs()
        val newer = "{\"schemaVersion\":7,\"sections\":{\"a\":{\"k\":\"from the future\"}}}"
        file.writeText(newer)
        val s = store()
        assertEquals(LayoutStoreStatus.NEWER_SCHEMA_READ_ONLY, s.status)
        assertTrue(s.readOnly)
        assertTrue(s.notice!!.contains("schema 7"))
        assertNull("a newer document is not half-read", s.section("a"))
        assertFalse(s.putSection("a", mapOf("k" to "old app")))
        assertFalse(s.updateSession("research", "RESEARCH"))
        assertEquals(LayoutSaveResult.READ_ONLY, s.saveLayout("TRADE", "Desk", overwrite = false))
        assertEquals(newer, file.readText())
        assertTrue(s.quarantined.isEmpty())
    }

    @Test
    fun boundsAreEnforcedOnSectionsNamesAndLayoutCount() {
        val s = store()
        assertFalse(s.putSection("big", mapOf("v" to "x".repeat(LayoutStore.MAX_VALUE_CHARS + 1))))
        assertNotNull(s.notice)
        assertNull(s.section("big"))
        assertEquals(LayoutSaveResult.INVALID_NAME, s.saveLayout("TRADE", "  ", overwrite = false))
        assertEquals(LayoutSaveResult.INVALID_NAME, s.saveLayout("TRADE", "x".repeat(LayoutStore.MAX_NAME_CHARS + 1), overwrite = false))
        assertEquals(LayoutSaveResult.INVALID_NAME, s.saveLayout("TRADE", "bad\nname", overwrite = false))
        repeat(LayoutStore.MAX_LAYOUTS_PER_GROUP) { i -> assertEquals(LayoutSaveResult.SAVED, s.saveLayout("TRADE", "L$i", overwrite = false)) }
        assertEquals(LayoutSaveResult.LIMIT, s.saveLayout("TRADE", "one more", overwrite = false))
        assertEquals("other groups have their own limit", LayoutSaveResult.SAVED, s.saveLayout("RESEARCH", "R", overwrite = false))
        assertEquals("replacing is allowed at the limit", LayoutSaveResult.OVERWRITTEN, s.saveLayout("TRADE", "L0", overwrite = true))
    }

    @Test
    fun namedLayoutsCaptureApplyAndAskBeforeOverwrite() {
        val s = store()
        val terminal = Fake("terminal", "TRADE", mapOf("session" to "A"))
        val inst = Fake("institutional", "TRADE", mapOf("workspace" to "FOOTPRINT"))
        val other = Fake("research", "RESEARCH", mapOf("x" to "1"))
        listOf(terminal, inst, other).forEach(s::register)

        assertEquals(LayoutSaveResult.SAVED, s.saveLayout("TRADE", "Desk", overwrite = false, extra = mapOf("_shell" to mapOf("route" to "terminal"))))
        val saved = s.layout("TRADE", "Desk")!!
        assertEquals(setOf("terminal", "institutional", "_shell"), saved.sections.keys)

        terminal.values = mapOf("session" to "B")
        assertEquals(LayoutSaveResult.EXISTS, s.saveLayout("TRADE", "Desk", overwrite = false))
        assertEquals("A", s.layout("TRADE", "Desk")!!.sections["terminal"]!!["session"])

        assertTrue(s.applyLayout("TRADE", "Desk"))
        assertEquals(mapOf("session" to "A"), terminal.values)
        assertEquals(mapOf("x" to "1"), other.values)
        assertFalse(s.applyLayout("TRADE", "Missing"))

        assertEquals(LayoutSaveResult.OVERWRITTEN, s.saveLayout("TRADE", "Desk", overwrite = true))
        assertEquals(listOf("Desk"), s.layouts("TRADE").map { it.name })
        assertTrue(s.deleteLayout("TRADE", "Desk"))
        assertTrue(s.layouts("TRADE").isEmpty())

        assertEquals(2, s.resetGroup("TRADE"))
        assertEquals(1, terminal.resets)
        assertEquals(0, other.resets)
        assertEquals(0, s.resetGroup("HOME"))
    }

    @Test
    fun aLegacyFileIsImportedOnceLoggedAndKeptAsABackup() {
        val legacy = File(dir, "p2_3_1/institutional_terminal.properties").apply { parentFile.mkdirs(); writeText("workspace=FOOTPRINT\n") }
        val s = store()
        assertTrue(s.migrateLegacy("institutional", legacy, mapOf("workspace" to "FOOTPRINT"), presets = 2))
        assertFalse(legacy.exists())
        val backup = File(legacy.parentFile, "institutional_terminal.properties" + LayoutStore.MIGRATED_SUFFIX)
        assertEquals("workspace=FOOTPRINT\n", backup.readText())
        val m = store().migrations().single()
        assertEquals("institutional_terminal.properties", m.source)
        assertEquals("institutional", m.section)
        assertEquals(1, m.items)
        assertEquals(2, m.presets)
        assertEquals(backup.name, m.backup)
        assertTrue(store().hasMigrated("institutional_terminal.properties"))
    }

    @Test
    fun concurrentWritersOnTheSharedInstanceLoseNothing() {
        val shared = LayoutStore.shared(file)
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        repeat(8) { t ->
            pool.execute {
                start.await()
                repeat(25) { i -> shared.putSection("owner$t", mapOf("i" to i.toString())) }
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        LayoutStore.dropSharedInstances()
        val reread = LayoutStore.shared(file)
        assertEquals(LayoutStoreStatus.OK, reread.status)
        repeat(8) { t -> assertEquals("owner$t", mapOf("i" to "24"), reread.section("owner$t")) }
        assertTrue("one instance per file", reread === LayoutStore.shared(File(file.path)))
    }

    @Test
    fun unchangedValuesDoNotRewriteTheFile() {
        val s = store()
        s.putSection("a", mapOf("k" to "v"))
        val before = file.lastModified() to file.readText()
        assertTrue(s.putSection("a", mapOf("k" to "v")))
        assertTrue(s.updateSession(null, null))
        assertEquals(before.second, file.readText())
    }

    /** Phase 11: a layout that was saved under a group of the earlier navigation stays usable. */
    @Test
    fun layoutsOfTheEarlierGroupsMoveToTheScreenThatShowsThemNow() {
        val old = store()
        val extra = mapOf("shell" to mapOf("route" to "x"))
        for ((group, name) in listOf("TRADE" to "Desk", "HOME" to "Desk", "INTELLIGENCE" to "AI", "STRATEGY" to "Lab", "PORTFOLIO_RISK" to "Lab", "RESEARCH" to "Lab")) {
            assertEquals(LayoutSaveResult.SAVED, old.saveLayout(group, name, overwrite = false, extra = extra))
        }
        val now = store()
        assertEquals(listOf("Desk", "Desk 2"), now.layouts("TRADE").map { it.name })
        assertEquals(listOf("AI"), now.layouts("MASTER_AI").map { it.name })
        assertEquals(listOf("Lab", "Lab 2", "Lab 3"), now.layouts("RESEARCH").map { it.name })
        assertTrue(now.layouts("HOME").isEmpty())
        assertEquals("nothing is lost", 6, listOf("TRADE", "MASTER_AI", "RESEARCH", "MEMORY").sumOf { now.layouts(it).size })
    }
}
