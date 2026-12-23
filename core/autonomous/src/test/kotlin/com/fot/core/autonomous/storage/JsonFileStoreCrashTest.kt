package com.fot.core.autonomous.storage

import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What is left when the app or the phone stops at any moment of a save. */
class JsonFileStoreCrashTest {
    @Serializable
    private data class State(val schemaVersion: Int = 1, val entries: List<String> = emptyList())

    @get:Rule val temp = TemporaryFolder()

    private fun store(file: File) = JsonFileStore(file, State.serializer(), { it.schemaVersion == 1 })
    private fun state(n: Int) = State(entries = (1..n).map { "تاقیکردنەوە $it" })
    private fun saved(n: Int): File = File(temp.newFolder(), "store.json").also { f -> store(f).let { s -> for (i in 1..n) assertTrue(s.save(state(i))) } }

    @Test fun aFileCutAtAnyByteGivesTheStateBeforeTheLastSave() {
        val whole = saved(4).readBytes()
        for (length in whole.indices) {
            val file = saved(4)
            file.writeBytes(whole.copyOf(length))
            val s = store(file)
            assertEquals("cut after $length bytes", state(3), s.load { State() })
            assertTrue(s.recovered && s.lastLoadWarning!!.contains("before the last save"))
            assertEquals("the damaged file is kept", length.toLong(), file.parentFile.listFiles()!!.single { ".corrupt-" in it.name }.length())
            // The damaged file does not replace the good state that is left.
            assertTrue(s.save(state(5)))
            file.writeText("{")
            assertEquals(state(3), store(file).load { State() })
        }
    }

    @Test fun aSaveThatStopsBetweenItsStepsLosesNothingThatWasSaved() {
        val half = saved(4)
        File(half.path + ".tmp").writeText("{\"schemaVersion\":1,\"ent")
        store(half).let { s -> assertEquals(state(4), s.load { State() }); assertNull(s.lastLoadWarning) }

        val renamed = saved(4)
        assertTrue(renamed.renameTo(File(renamed.path + ".bak").also { it.delete() }))
        store(renamed).let { s ->
            assertTrue(s.exists)
            assertEquals(state(4), s.load { State() })
            assertTrue(s.recovered)
            assertNotNull(s.lastLoadWarning)
            assertTrue(s.save(state(5)))
        }
        store(renamed).let { s -> assertEquals(state(5), s.load { State() }); assertFalse(s.recovered) }
    }

    @Test fun withoutAnyReadableStateTheStoreIsEmptyAndSaysSo() {
        val file = saved(4)
        file.writeText("")
        File(file.path + ".bak").writeText("nothing")
        val s = store(file)
        assertEquals(State(), s.load { State() })
        assertFalse(s.recovered)
        assertTrue(s.lastLoadWarning!!.contains("defaults used"))
    }

    /** A newer app wrote the file. Its data is no damage, so the older state must not come back over it. */
    @Test fun aNewerFileIsNotReplacedByTheOlderState() {
        val file = saved(4)
        file.writeText("{\"schemaVersion\":2,\"entries\":[\"new\"]}")
        val s = store(file)
        assertEquals(State(), s.load { State() })
        assertFalse(s.recovered || s.save(state(5)))
        assertTrue(file.readText().contains("new"))
    }
}
