package com.fot.core.autonomous

import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateRepository
import com.fot.core.charts.template.TemplateOutcome
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TemplateHardeningTest {
    private fun repo(): ChartTemplateRepository =
        ChartTemplateRepository(File(P22TestFixtures.tempDir("fot-template-hardening"), "chart_templates.json")) { P22TestFixtures.AS_OF }

    private fun craftedJson(repo: ChartTemplateRepository, id: String, isBuiltIn: Boolean): String {
        val base = repo.builtIns().first()
        val json = Json { encodeDefaults = true }
        return json.encodeToString(ChartTemplate.serializer(), base.copy(id = id, name = "Crafted $id", isBuiltIn = isBuiltIn))
    }

    @Test fun imported_template_cannot_become_builtin_or_use_reserved_namespaces() {
        val repo = repo()
        val builtInCount = repo.builtIns().size
        assertEquals(5, builtInCount)

        // Crafted JSON with a non-conflicting builtin-looking id and isBuiltIn=true.
        val fakeBuiltIn = repo.importTemplate(craftedJson(repo, "builtin.fake", isBuiltIn = true))
        assertTrue(fakeBuiltIn is TemplateOutcome.Ok)
        val imported = (fakeBuiltIn as TemplateOutcome.Ok).value
        assertFalse("imported template must never be built-in", imported.isBuiltIn)
        assertTrue("builtin namespace must be renamed to user namespace", imported.id.startsWith("user."))
        assertEquals(builtInCount, repo.builtIns().size)
        assertTrue(repo.userTemplates().any { it.id == imported.id })
        // It behaves like a user template: editable and deletable.
        assertTrue(repo.delete(imported.id, confirmed = true) is TemplateOutcome.Ok)

        // Crafted user id with isBuiltIn=true must also be forced to user.
        val forcedUser = repo.importTemplate(craftedJson(repo, "user.crafted", isBuiltIn = true))
        assertTrue(forcedUser is TemplateOutcome.Ok)
        val user = (forcedUser as TemplateOutcome.Ok).value
        assertEquals("user.crafted", user.id)
        assertFalse(user.isBuiltIn)
        assertEquals(builtInCount, repo.builtIns().size)

        // Reserved AI draft namespace is rejected.
        val reserved = repo.importTemplate(craftedJson(repo, "ai.draft.evil", isBuiltIn = false))
        assertTrue(reserved is TemplateOutcome.Error)
        assertEquals("RESERVED_ID", (reserved as TemplateOutcome.Error).code)

        // save() cannot create a new built-in template.
        val json = Json { encodeDefaults = true }
        val base = repo.builtIns().first()
        val saveAttempt = repo.save(base.copy(id = "builtin.injected", name = "Injected", isBuiltIn = true))
        assertTrue(saveAttempt is TemplateOutcome.Error)
        assertEquals("BUILTIN_READ_ONLY", (saveAttempt as TemplateOutcome.Error).code)
        assertEquals(builtInCount, repo.builtIns().size)
        assertNotNull(repo.find("builtin.clean_price_action"))
        assertTrue(json.encodeToString(ChartTemplate.serializer(), base).isNotBlank())

        // User templates cannot be promoted to built-in through save().
        val existingUser = (repo.importTemplate(craftedJson(repo, "user.persisted", isBuiltIn = false)) as TemplateOutcome.Ok).value
        val promoteAttempt = repo.save(existingUser.copy(isBuiltIn = true))
        assertTrue(promoteAttempt is TemplateOutcome.Error)
        assertEquals("BUILTIN_READ_ONLY", (promoteAttempt as TemplateOutcome.Error).code)
        assertFalse(repo.find("user.persisted")!!.isBuiltIn)
        assertEquals(builtInCount, repo.builtIns().size)

        // User templates cannot be saved inside the reserved builtin.* or ai.draft.* namespaces.
        val builtinNamespaceAttempt = repo.save(existingUser.copy(id = "builtin.other_fake"))
        assertTrue(builtinNamespaceAttempt is TemplateOutcome.Error)
        assertEquals("BUILTIN_READ_ONLY", (builtinNamespaceAttempt as TemplateOutcome.Error).code)
        assertNull(repo.find("builtin.other_fake"))
        val draftNamespaceAttempt = repo.save(existingUser.copy(id = "ai.draft.saved"))
        assertTrue(draftNamespaceAttempt is TemplateOutcome.Error)
        assertEquals("RESERVED_ID", (draftNamespaceAttempt as TemplateOutcome.Error).code)
        assertNull(repo.find("ai.draft.saved"))

        // Legitimate built-in edits still work and stay built-in.
        val editedBuiltIn = repo.save(repo.find("builtin.clean_price_action")!!.copy(name = "Clean Price Action Edited"))
        assertTrue(editedBuiltIn is TemplateOutcome.Ok)
        assertTrue((editedBuiltIn as TemplateOutcome.Ok).value.isBuiltIn)
        assertEquals(builtInCount, repo.builtIns().size)
    }

    @Test fun imported_builtin_looking_template_is_preserved_as_user_template_with_history() {
        val dir = P22TestFixtures.tempDir("fot-template-os-hardening")
        val repo = ChartTemplateRepository(File(dir, "chart_templates.json")) { P22TestFixtures.AS_OF }
        val imported = (repo.importTemplate(craftedJson(repo, "builtin.fake", isBuiltIn = true)) as TemplateOutcome.Ok).value
        val os = TemplateOsService(repo, File(dir, "template_os.json")) { P22TestFixtures.AS_OF }
        val userCountBefore = os.userTemplates().size
        assertTrue(os.userTemplates().any { it.id == imported.id })
        assertFalse(os.builtIns().any { it.id == imported.id })

        val edited = os.edit(imported.id, "Renamed by user") { it.copy(name = "Renamed by user") }
        assertTrue(edited is TemplateOutcome.Ok)
        assertEquals("Renamed by user", os.find(imported.id)!!.name)
        assertTrue(os.versions(imported.id).isNotEmpty())
        assertTrue(os.undoLastChange(imported.id) is TemplateOutcome.Ok)
        assertEquals(imported.name, os.find(imported.id)!!.name)

        // Restoring built-in defaults must not remove or overwrite the imported user template.
        os.restoreDefaults()
        assertNotNull(os.find(imported.id))
        assertEquals(userCountBefore, os.userTemplates().size)
        assertEquals(5, os.builtIns().size)
        assertTrue(os.delete(imported.id, confirmed = true) is TemplateOutcome.Ok)
        assertTrue(os.undoLastChange(imported.id) is TemplateOutcome.Ok)
        assertNotNull(os.find(imported.id))
        assertTrue(os.lastLoadWarning == null)
    }

    @Test fun templateOsRecoversUserTemplateFromHistoryAfterTemplateFileCorruption() {
        val dir = P22TestFixtures.tempDir("fot-template-recovery")
        val repoFile = File(dir, "chart_templates.json")
        val osFile = File(dir, "template_os.json")
        val repo = ChartTemplateRepository(repoFile) { P22TestFixtures.AS_OF }
        val os = TemplateOsService(repo, osFile) { P22TestFixtures.AS_OF }
        val created = (os.create("Recover Me", "Personal", "builtin.quant_flow") as TemplateOutcome.Ok).value
        val edited = os.edit(created.id, "Set 200 bars") { it.copy(chart = it.chart.copy(visibleHistoryBars = 200)) }
        assertTrue(edited is TemplateOutcome.Ok)
        val expected = repo.find(created.id)!!
        val builtInsBefore = repo.builtIns().associateBy { it.id }
        val corruptText = "corrupt template file"
        repoFile.writeText(corruptText)

        val repoReloaded = ChartTemplateRepository(repoFile) { P22TestFixtures.AS_OF }
        assertNotNull(repoReloaded.lastBackupPath)
        assertTrue(File(repoReloaded.lastBackupPath!!).exists())
        assertEquals(corruptText, File(repoReloaded.lastBackupPath!!).readText())
        assertTrue(repoReloaded.userTemplates().isEmpty())
        val osReloaded = TemplateOsService(repoReloaded, osFile) { P22TestFixtures.AS_OF }
        assertNotNull(osReloaded.lastLoadWarning)
        assertTrue(osReloaded.lastLoadWarning!!.contains("Recovered user template"))
        assertEquals(expected, repoReloaded.find(created.id))
        assertEquals(200, repoReloaded.find(created.id)!!.chart.visibleHistoryBars)
        assertEquals(5, repoReloaded.builtIns().size)
        assertEquals(builtInsBefore.keys, repoReloaded.builtIns().map { it.id }.toSet())
        builtInsBefore.forEach { (id, builtin) -> assertEquals(builtin, repoReloaded.find(id)) }
        assertTrue(osReloaded.versions(created.id).isNotEmpty())
        assertTrue(repoFile.readText().contains("user.recover_me"))
        dir.deleteRecursively()
    }

    @Test fun deletedUserTemplateIsNotResurrectedOnRestartAndCanStillBeUndone() {
        val dir = P22TestFixtures.tempDir("fot-template-delete-restart")
        val repoFile = File(dir, "chart_templates.json")
        val osFile = File(dir, "template_os.json")
        val repo = ChartTemplateRepository(repoFile) { P22TestFixtures.AS_OF }
        val os = TemplateOsService(repo, osFile) { P22TestFixtures.AS_OF }
        val created = (os.create("Delete Me Persistently", "User-owned", "builtin.quant_flow") as TemplateOutcome.Ok).value
        assertTrue(os.edit(created.id, "Edit before delete") { it.copy(description = "Edited") } is TemplateOutcome.Ok)
        assertTrue(os.delete(created.id, confirmed = true) is TemplateOutcome.Ok)
        assertNull(repo.find(created.id))

        // A restart must honor the user's delete. History remains available for an explicit undo.
        val repoReloaded = ChartTemplateRepository(repoFile) { P22TestFixtures.AS_OF }
        val osReloaded = TemplateOsService(repoReloaded, osFile) { P22TestFixtures.AS_OF }
        assertNull("deleted template must stay deleted after restart", osReloaded.find(created.id))
        assertTrue(osReloaded.lastLoadWarning.orEmpty().contains("Recovered user template '${created.id}'").not())
        assertTrue(osReloaded.versions(created.id).any { it.source == "DELETE" })
        assertTrue(osReloaded.undoLastChange(created.id) is TemplateOutcome.Ok)
        assertNotNull(osReloaded.find(created.id))
        assertTrue(osReloaded.find(created.id)!!.isBuiltIn.not())
        dir.deleteRecursively()
    }

    @Test fun templateOsHistoryWriteFailureRollsBackTemplateEditAndReturnsError() {
        val dir = P22TestFixtures.tempDir("fot-template-os-writefail")
        val repoFile = File(dir, "chart_templates.json")
        val osFile = File(dir, "template_os.json")
        val repo = ChartTemplateRepository(repoFile) { P22TestFixtures.AS_OF }
        val os = TemplateOsService(repo, osFile) { P22TestFixtures.AS_OF }
        val created = (os.create("Stable Personal", "Keep me", "builtin.quant_flow") as TemplateOutcome.Ok).value
        val before = repo.find(created.id)!!
        val versionsBefore = os.versions(created.id).size

        // Block the Template OS temporary file path while the template repository remains writable.
        val tempBlocker = File(dir, "template_os.json.tmp")
        assertTrue(tempBlocker.mkdirs())
        assertTrue(File(tempBlocker, "block").createNewFile())
        val editAttempt = os.edit(created.id, "Should fail") { it.copy(name = "Changed Name") }
        assertTrue(editAttempt is TemplateOutcome.Error)
        assertEquals("PERSIST_FAILED", (editAttempt as TemplateOutcome.Error).code)
        assertEquals(before, repo.find(created.id))
        assertEquals(versionsBefore, os.versions(created.id).size)

        val deleteAttempt = os.delete(created.id, confirmed = true)
        assertTrue(deleteAttempt is TemplateOutcome.Error)
        assertNotNull(repo.find(created.id))
        assertEquals(before, repo.find(created.id))
        assertEquals(versionsBefore, os.versions(created.id).size)
        tempBlocker.deleteRecursively()
        dir.deleteRecursively()
    }
}
