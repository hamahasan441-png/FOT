package com.fot.core.p23

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

/** Damage at any byte of a stored file. The store has a hash, so it also notices a changed digit. */
class StoreCrashTest {
    @Serializable
    private data class State(val entries: List<String> = emptyList(), val sum: Double = 0.0)

    @get:Rule val temp = TemporaryFolder()

    private fun store(file: File) = P23JsonStore(file, State.serializer(), nowMs = { 1L })
    private fun state(n: Int) = State((1..n).map { "توێژینەوە $it" }, n * 1.25)
    private fun saved(n: Int): File = File(temp.newFolder(), "store.json").also { f -> store(f).let { s -> for (i in 1..n) assertTrue(s.save(state(i))) } }

    private fun check(name: String, damaged: ByteArray) {
        val file = saved(4)
        file.writeBytes(damaged)
        val result = store(file).load() as? StoreLoadResult.Loaded ?: error("$name lost every state")
        // A change outside the stored content, such as the time of the save, leaves the last state readable.
        assertTrue("$name gave ${result.value}", result.value == state(3) && result.recoveredFromBackup || result.value == state(4))
        assertTrue(store(file).save(state(5)))
        assertEquals(state(5), (store(file).load() as StoreLoadResult.Loaded).value)
    }

    @Test fun aFileCutAtAnyByteGivesTheStateBeforeTheLastSave() {
        val whole = saved(4).readBytes()
        for (length in whole.indices) check("cut after $length bytes", whole.copyOf(length))
    }

    @Test fun aChangedByteNeverGivesAnotherState() {
        val whole = saved(4).readBytes()
        val random = Random(4)
        for (at in whole.indices) {
            var other = random.nextInt(95) + 32
            // A newer version number means a newer app, which is another case.
            if (whole[at].toInt() == other) other = '#'.code
            if (whole[at].toInt() == other || (whole[at].toInt() == '1'.code && at < 20)) continue
            check("byte $at", whole.copyOf().also { it[at] = other.toByte() })
        }
    }
}
