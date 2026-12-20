package com.fot.core.charts.drawing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** V5 C03: evidence references on drawings, drawings schema 2 and the schema-1 migration. */
class DrawingEvidenceMigrationTest {
    private fun dir(): File = Files.createTempDirectory("c03-drawings").toFile()

    // A schema-1 file exactly as the pre-C03 store wrote it (no evidenceRef key).
    private val v1Json = """{"schemaVersion":1,"groups":{"EURUSD|1H":[{"id":"d1","tool":"TEXT_ANNOTATION","anchors":[{"timeMs":1700000000000,"price":1.0850}],""" +
        """"style":{"colorToken":"primary","lineWidth":2.0,"fillAlpha":0.12,"fontSizeSp":12.0},"label":"note","locked":false,"hidden":false,"groupKey":"EURUSD|1H",""" +
        """"fibLevels":[0.0,0.236,0.382,0.5,0.618,0.786,1.0,1.272,1.618],"createdAtEpochMs":1,"updatedAtEpochMs":2}]}}"""

    @Test
    fun schemaOneFileLoadsAndMigratesOnFirstWrite() {
        val file = File(dir(), "drawings.json").apply { writeText(v1Json) }
        val store = FileDrawingStore(file)
        assertEquals(1, store.storedSchemaVersion())
        val loaded = store.loadGroup("EURUSD|1H")
        assertEquals(1, loaded.size)
        assertEquals("note", loaded[0].label)
        assertNull(loaded[0].evidenceRef)
        assertNull(store.lastLoadWarning)

        val linked = loaded[0].copy(evidenceRef = EvidenceRef(EvidenceKind.RUN_CARD, "run-42", "EURUSD|1H|demo", "fp2:abc"))
        assertTrue(store.saveGroup("EURUSD|1H", listOf(linked)))
        assertEquals(DrawingFile.SCHEMA_VERSION, store.storedSchemaVersion())
        val backup = File(file.parentFile, file.name + FileDrawingStore.LEGACY_BACKUP_SUFFIX)
        assertTrue("schema-1 original kept", backup.exists())
        assertEquals(v1Json, backup.readText())

        // Survives a restart (a new store instance over the same file).
        val reopened = FileDrawingStore(file).loadGroup("EURUSD|1H")
        assertEquals(linked, reopened.single())
        assertEquals(EvidenceKind.RUN_CARD, reopened.single().evidenceRef?.kind)
    }

    @Test
    fun newerSchemaIsRejectedWithAWarning() {
        val file = File(dir(), "drawings.json").apply { writeText(v1Json.replace("\"schemaVersion\":1", "\"schemaVersion\":3")) }
        val store = FileDrawingStore(file)
        assertTrue(store.loadGroups().isEmpty())
        assertTrue(store.lastLoadWarning.orEmpty().contains("unreadable"))
    }

    @Test
    fun invalidReferencesFailValidation() {
        val base = DrawingObject("x", DrawingTool.TEXT_ANNOTATION, listOf(DrawingAnchor(1L, 1.0)))
        assertTrue(DrawingValidator.validate(base.copy(evidenceRef = EvidenceRef(EvidenceKind.EXPERIMENT, "exp-1"))).isEmpty())
        assertFalse(DrawingValidator.validate(base.copy(evidenceRef = EvidenceRef(EvidenceKind.EXPERIMENT, " "))).isEmpty())
        assertFalse(DrawingValidator.validate(base.copy(evidenceRef = EvidenceRef(EvidenceKind.EXPERIMENT, "a".repeat(500)))).isEmpty())
    }

    @Test
    fun danglingReferenceAndFingerprintMismatchNeverThrow() {
        val ref = EvidenceRef(EvidenceKind.LEDGER_CLAIM, "kl-1", "XAUUSD|15m|demo", "fp2:old")
        val missing = EvidenceResolution.resolve(ref, EvidenceResolver.NONE, "fp2:old")
        assertTrue(missing is EvidenceResolution.NotFound)
        assertEquals("Reference not found", (missing as EvidenceResolution.NotFound).message)

        val throwing = EvidenceResolver { _, _ -> error("store offline") }
        assertTrue(EvidenceResolution.resolve(ref, throwing, null) is EvidenceResolution.NotFound)

        val resolver = EvidenceResolver { kind, id -> if (id == "kl-1") EvidenceDetail(kind, id, "Claim", listOf("Tier" to "T3")) else null }
        val same = EvidenceResolution.resolve(ref, resolver, "fp2:old") as EvidenceResolution.Found
        assertFalse(same.datasetChanged)
        val changed = EvidenceResolution.resolve(ref, resolver, "fp2:reimported") as EvidenceResolution.Found
        assertTrue(changed.datasetChanged)
        assertTrue(changed.notice.orEmpty().startsWith("Dataset changed"))
        // Unknown current fingerprint is not reported as a change.
        assertFalse((EvidenceResolution.resolve(ref, resolver, null) as EvidenceResolution.Found).datasetChanged)
    }
}
