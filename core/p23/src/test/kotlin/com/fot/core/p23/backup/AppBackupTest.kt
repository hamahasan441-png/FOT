package com.fot.core.p23.backup

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class AppBackupTest {
    @get:Rule val temp = TemporaryFolder()

    private fun phone(name: String) = temp.newFolder(name)
    private fun backup(root: File, code: Int = 6, free: Long = Long.MAX_VALUE) = AppBackup(root, code, "0.4.0", nowMs = { 1_797_292_800_000L }, freeBytes = { free })
    private fun File.put(path: String, text: String): File = File(this, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun File.text(path: String): String? = File(this, path).takeIf { it.isFile }?.readText()

    private fun filled(name: String, mark: String) = phone(name).apply {
        put("fot/drawings.json", "drawings $mark")
        put("fot/p2.2/experiments.json", "experiments $mark")
        put("fot/p2.2/qx-trials/registry.jsonl", "trial $mark\n")
        put("fot/datasets/v1/btc/records.csv", "prices $mark")
        put("datastore/fot_prefs.preferences_pb", "prefs $mark")
    }

    private fun AppBackup.bytes(prices: Boolean = true): ByteArray =
        ByteArrayOutputStream().also { val r = write(it, prices); assertTrue(r.toString(), r is BackupResult.Done) }.toByteArray()

    private fun names(zip: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(zip)).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
    private fun refused(r: BackupResult) = (r as BackupResult.Refused).message

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    /** The same archive with other bytes in one entry. */
    private fun changed(zip: ByteArray, name: String, bytes: ByteArray): ByteArray = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        zip(*generateSequence { z.nextEntry }.map { it.name to z.readBytes() }.map { (n, b) -> n to if (n == name) bytes else b }.toList().toTypedArray())
    }

    @Test
    fun `a new phone gets everything back after the next start`() {
        val file = backup(filled("old", "A")).bytes()
        val next = filled("next", "B")
        val b = backup(next)
        val prepared = b.prepare(ByteArrayInputStream(file)) as BackupResult.Done
        assertEquals(5, prepared.manifest.files.size)
        assertEquals("nothing changes before the owner agrees and the app starts again", "drawings B", next.text("fot/drawings.json"))
        assertTrue(b.agree())
        assertEquals("drawings B", next.text("fot/drawings.json"))

        assertEquals(RestoreOutcome.RESTORED, backup(next).finish())
        assertEquals("drawings A", next.text("fot/drawings.json"))
        assertEquals("experiments A", next.text("fot/p2.2/experiments.json"))
        assertEquals("prices A", next.text("fot/datasets/v1/btc/records.csv"))
        assertEquals("prefs A", next.text("datastore/fot_prefs.preferences_pb"))
        assertEquals("a restore happens once", RestoreOutcome.NONE, backup(next).finish())
        assertEquals("drawings A", next.text("fot/drawings.json"))
    }

    @Test
    fun `the owner can go back to the data from before a restore and forth again`() {
        val file = backup(filled("old", "A")).bytes()
        val next = filled("next", "B")
        fun restoreAgain() { backup(next).run { prepare(ByteArrayInputStream(file)); agree() }; backup(next).finish() }
        assertNull(backup(next).earlierBytes())
        assertFalse("there is nothing to go back to", backup(next).goBack())
        restoreAgain()
        assertTrue(backup(next).earlierBytes()!! > 0)

        assertTrue(backup(next).goBack())
        assertEquals(RestoreOutcome.RESTORED, backup(next).finish())
        assertEquals("drawings B", next.text("fot/drawings.json"))
        assertEquals("prices B", next.text("fot/datasets/v1/btc/records.csv"))
        assertTrue(backup(next).goBack())
        assertEquals(RestoreOutcome.RESTORED, backup(next).finish())
        assertEquals("drawings A", next.text("fot/drawings.json"))

        backup(next).deleteEarlier()
        assertNull(backup(next).earlierBytes())
        assertEquals("drawings A", next.text("fot/drawings.json"))
    }

    @Test
    fun `without price history the prices and the downloaded SDK of the phone stay`() {
        fun withQuotes(name: String, mark: String) = filled(name, mark).apply { put("fot/quotes/XAUUSD/day.bin", "quotes $mark") }
        val old = backup(withQuotes("old", "A"))
        assertTrue("with price history the quotes are in the file", "fot/quotes/XAUUSD/day.bin" in names(old.bytes()))
        val file = old.bytes(prices = false)
        assertFalse(names(file).any { "datasets" in it || "quotes" in it })
        val next = withQuotes("next", "B").apply { put("fot/p2.2/jforex/sdk/x.jar", "sdk") }
        backup(next).run { prepare(ByteArrayInputStream(file)); agree() }
        assertEquals(RestoreOutcome.RESTORED, backup(next).finish())
        assertEquals("drawings A", next.text("fot/drawings.json"))
        assertEquals("prices B", next.text("fot/datasets/v1/btc/records.csv"))
        assertEquals("quotes B", next.text("fot/quotes/XAUUSD/day.bin"))
        assertEquals("sdk", next.text("fot/p2.2/jforex/sdk/x.jar"))
        backup(next).goBack()
        backup(next).finish()
        assertEquals("drawings B", next.text("fot/drawings.json"))
        assertEquals("prices B", next.text("fot/datasets/v1/btc/records.csv"))
        assertEquals("quotes B", next.text("fot/quotes/XAUUSD/day.bin"))
        assertEquals("sdk", next.text("fot/p2.2/jforex/sdk/x.jar"))
    }

    @Test
    fun `keys and unfinished work are never in the file`() {
        val phone = filled("old", "A").apply {
            put("other/qx-openrouter.sealed", "sealed")
            put("fot/p2.2/jforex/home/login", "bank")
            put("fot/archive-download/BTCUSDT.zip.part", "part")
            put("fot/researcher-download/BTCUSDT-4h-2026-11.zip", "zip")
            put("fot/dataset-import/x.csv", "half")
            put("fot/datasets/v1/.staging-7/records.csv", "half")
            put("fot/p2.2/power.json.tmp-12", "half")
            put("fot/p2.2/master_ai_chat.json", "my key is sk-or-v1-0123456789abcdef0123456789abcdef")
            put("fot/p2.2/notes.json", "a risk-adjusted-return-of-the-market")
        }
        val out = ByteArrayOutputStream()
        val done = backup(phone).write(out, true) as BackupResult.Done
        assertEquals(listOf("fot/p2.2/master_ai_chat.json"), done.leftOut)
        assertEquals(
            listOf("fot/datasets/v1/btc/records.csv", "fot/drawings.json", "fot/p2.2/experiments.json", "fot/p2.2/notes.json", "fot/p2.2/qx-trials/registry.jsonl", "datastore/fot_prefs.preferences_pb", AppBackup.MANIFEST).sorted(),
            names(out.toByteArray()).sorted(),
        )
    }

    @Test
    fun `a file that is cut changed or strange is refused and the data stays`() {
        val file = backup(filled("old", "A")).bytes()
        val next = filled("next", "B")
        val b = backup(next)
        fun no(bytes: ByteArray): String {
            val said = refused(b.prepare(ByteArrayInputStream(bytes)))
            assertEquals("the check without storing says the same", said, refused(b.check(ByteArrayInputStream(bytes))))
            assertFalse("nothing is left to agree to", b.agree())
            assertEquals(RestoreOutcome.NONE, backup(next).finish())
            assertEquals("drawings B", next.text("fot/drawings.json"))
            return said
        }
        // After the list of files only the index of the ZIP follows, which holds nothing of the data.
        val whole = (0 until file.size - 4).first { i -> file[i] == 'P'.code.toByte() && file[i + 1] == 'K'.code.toByte() && file[i + 2] == 1.toByte() && file[i + 3] == 2.toByte() }
        for (cut in 0 until whole) assertTrue("cut at $cut of $whole", b.check(ByteArrayInputStream(file.copyOf(cut))) is BackupResult.Refused)
        assertEquals(b.check(ByteArrayInputStream(file)), b.check(ByteArrayInputStream(file.copyOf(whole))))
        for (part in 1..9) no(file.copyOf(whole * part / 10))
        assertTrue("is no backup" in no("hello".toByteArray()))
        assertTrue("is no backup" in no(ByteArray(0)))
        assertTrue("is no backup" in no(zip("a.txt" to byteArrayOf(1))))
        assertTrue("cut off" in no(zip("fot/a.json" to byteArrayOf(1))))
        assertTrue("damaged or was changed" in no(changed(file, "fot/drawings.json", "drawings C".toByteArray())))
        val manifest = ZipInputStream(ByteArrayInputStream(file)).use { z -> generateSequence { z.nextEntry }.first { it.name == AppBackup.MANIFEST }; z.readBytes().decodeToString() }
        assertTrue("newer FOT" in no(changed(file, AppBackup.MANIFEST, manifest.replace("\"format\":1", "\"format\":2").toByteArray())))
        assertTrue("is no backup" in no(changed(file, AppBackup.MANIFEST, manifest.replace(AppBackup.APP, "com.other").toByteArray())))
        assertTrue("damaged or was changed" in no(changed(file, AppBackup.MANIFEST, manifest.replace("fot/drawings.json", "fot/draw.json").toByteArray())))
        for (path in listOf("fot/../../evil", "/fot/x", "shared_prefs/x.xml", "fot-restore/agreed", "fot/p2.2/jforex/sdk/x.jar", "fot\\x")) {
            assertTrue(path, "is no backup" in no(zip(path to byteArrayOf(1), AppBackup.MANIFEST to manifest.toByteArray())))
        }
        assertFalse(File(next.parentFile, "evil").exists())
    }

    @Test
    fun `a backup that could not be restored is not called a backup`() {
        val onlyPrices = phone("prices").apply { put("fot/datasets/v1/btc/records.csv", "prices"); put("datastore/fot_prefs.preferences_pb", "prefs") }
        assertEquals("There is nothing to save yet except price history.", refused(backup(onlyPrices).write(ByteArrayOutputStream(), false)))
        assertEquals("There is nothing to save yet.", refused(backup(phone("empty")).write(ByteArrayOutputStream(), true)))
        assertTrue(backup(phone("next")).check(ByteArrayInputStream(backup(onlyPrices).bytes())) is BackupResult.Done)
    }

    @Test
    fun `a phone without room keeps its data`() {
        val file = backup(filled("old", "A")).bytes()
        val next = filled("next", "B")
        val b = backup(next, free = 200L * 1024 * 1024 + 10)
        assertTrue("not enough free storage" in refused(b.prepare(ByteArrayInputStream(file))))
        assertFalse(File(next, "fot-restore/new").exists())
        assertTrue(b.check(ByteArrayInputStream(file)) is BackupResult.Done)
    }

    @Test
    fun `a start that ended in the middle goes on at the next one`() {
        val file = backup(filled("old", "A")).bytes(prices = false)
        // The states that the renames of the exchange go through, one after the other.
        val steps = listOf<(File) -> Unit>(
            { File(it, "fot-restore/begun").createNewFile() },
            { File(it, "fot-restore/earlier").mkdirs() },
            { assertTrue(File(it, "fot").renameTo(File(it, "fot-restore/earlier/fot"))) },
            { assertTrue(File(it, "fot-restore/new/fot").renameTo(File(it, "fot"))) },
            { assertTrue(File(it, "fot-restore/earlier/fot/datasets").renameTo(File(it, "fot/datasets"))) },
            { assertTrue(File(it, "datastore").renameTo(File(it, "fot-restore/earlier/datastore"))) },
            { assertTrue(File(it, "fot-restore/new/datastore").renameTo(File(it, "datastore"))) },
        )
        for (n in 0..steps.size) {
            val next = filled("next$n", "B")
            backup(next).run { prepare(ByteArrayInputStream(file)); agree() }
            steps.take(n).forEach { it(next) }
            assertEquals("after $n steps", RestoreOutcome.RESTORED, backup(next).finish())
            assertEquals("after $n steps", "drawings A", next.text("fot/drawings.json"))
            assertEquals("after $n steps", "prices B", next.text("fot/datasets/v1/btc/records.csv"))
            assertEquals("after $n steps", "prefs A", next.text("datastore/fot_prefs.preferences_pb"))
            backup(next).goBack()
            assertEquals(RestoreOutcome.RESTORED, backup(next).finish())
            assertEquals("after $n steps the data from before is whole", listOf("drawings B", "experiments B", "prices B", "prefs B"),
                listOf("fot/drawings.json", "fot/p2.2/experiments.json", "fot/datasets/v1/btc/records.csv", "datastore/fot_prefs.preferences_pb").map { next.text(it) })
        }
    }

    @Test
    fun `a file that is written while the backup is made is whole or the backup says so`() {
        val phone = filled("old", "A")
        val store = P23JsonStore(File(phone, "fot/p2.2/busy.json"), String.serializer())
        store.save("start")
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val writer = kotlin.concurrent.thread { var n = 0; while (!stop.get()) { store.save("x".repeat(n++ % 5_000)); Thread.sleep(2) } }
        try {
            repeat(10) { round ->
                val out = ByteArrayOutputStream()
                val r = backup(phone).write(out, true)
                if (r is BackupResult.Refused) { assertTrue(r.message, "changing" in r.message); return@repeat }
                val next = phone("next$round")
                backup(next).run { assertTrue(prepare(ByteArrayInputStream(out.toByteArray())) is BackupResult.Done); agree() }
                backup(next).finish()
                assertTrue(P23JsonStore(File(next, "fot/p2.2/busy.json"), String.serializer()).load() is StoreLoadResult.Loaded)
            }
        } finally { stop.set(true); writer.join() }
    }

    @Test
    fun `a file that is gone for a moment does not end the backup`() {
        val phone = filled("old", "A")
        val copy = File(phone, "fot/p2.2/busy.json.bak1")
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        // As a store does it: the old copy is removed, and the new one is written.
        val writer = kotlin.concurrent.thread { while (!stop.get()) { copy.writeText("copy"); Thread.sleep(1); copy.delete(); Thread.sleep(0, 200_000) } }
        try {
            repeat(200) {
                val r = backup(phone).write(ByteArrayOutputStream(), false)
                assertTrue((r as? BackupResult.Refused)?.message.orEmpty(), r is BackupResult.Done || "changing" in (r as BackupResult.Refused).message)
            }
        } finally { stop.set(true); writer.join() }
    }

    @Test
    fun `a large file goes through and a full target is said`() {
        val phone = filled("old", "A")
        val large = ByteArray(17 * 1024 * 1024) { (it * 31 + it / 7).toByte() }
        File(phone, "fot/datasets/v1/btc/records.csv").writeBytes(large)
        val file = backup(phone).bytes()
        val next = phone("next")
        backup(next).run { assertNotNull(prepare(ByteArrayInputStream(file)) as BackupResult.Done); agree(); finish() }
        assertArrayEquals(large, File(next, "fot/datasets/v1/btc/records.csv").readBytes())
        assertEquals(large.size.toLong(), backup(phone).sizes().second)

        val full = object : OutputStream() { override fun write(b: Int) { throw IOException("No space left on device") } }
        assertTrue("No space left" in refused(backup(phone).write(full, true)))
    }

    @Test
    fun `a locked backup opens with its password only`() {
        val word = "correct horse battery".toCharArray()
        // Longer than one piece of a locked file, and too mixed to be made smaller.
        val long = ByteArray(200_000).also { java.util.Random(1).nextBytes(it) }
        val old = filled("old", "A").also { File(it, "fot/datasets/v1/btc/more.bin").writeBytes(long) }
        val file = ByteArrayOutputStream().also { assertTrue(backup(old).write(it, true, word) is BackupResult.Done) }.toByteArray()
        assertFalse("drawings" in String(file, Charsets.ISO_8859_1))
        val next = filled("next", "B")
        val b = backup(next)
        assertEquals(BackupResult.Locked(false), b.prepare(ByteArrayInputStream(file)))
        assertEquals(BackupResult.Locked(true), b.prepare(ByteArrayInputStream(file), "correct horse".toCharArray()))
        assertTrue("damaged" in refused(b.prepare(ByteArrayInputStream(file.copyOf(file.size - 1)), word)))
        assertFalse("nothing was unpacked", b.agree())
        assertEquals(6, (b.prepare(ByteArrayInputStream(file), word) as BackupResult.Done).manifest.files.size)
        assertTrue(b.agree())
        assertEquals(RestoreOutcome.RESTORED, backup(next).finish())
        assertEquals("drawings A", next.text("fot/drawings.json"))
        assertArrayEquals(long, File(next, "fot/datasets/v1/btc/more.bin").readBytes())
    }

    @Test
    fun `a text like a key of Google is left out too`() {
        val root = filled("phone", "A").apply { put("fot/p2.2/chat.json", "my key is AIza" + "b".repeat(35)) }
        val done = backup(root).write(ByteArrayOutputStream(), true) as BackupResult.Done
        assertEquals(listOf("fot/p2.2/chat.json"), done.leftOut)
    }
}
